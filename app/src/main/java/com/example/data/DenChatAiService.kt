package com.example.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

class DenChatAiService {

    companion object {
        private const val TAG = "DenChatAiService"
        private const val PRIMARY_MODEL = "gemini-3.5-flash-lite"
        private const val FALLBACK_MODEL = "gemini-4-hydrogen"
        private const val PRIMARY_TIMEOUT_MS = 18_000L
        private const val FALLBACK_TIMEOUT_MS = 30_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded",
        )
    }

    private data class ModelPair(
        val personaKey: String,
        val primary: GenerativeModel,
        val fallback: GenerativeModel,
    )

    private var cachedModels: ModelPair? = null

    private fun buildPersonaKey(profile: UserProfile): String =
        listOf(
            profile.displayName,
            profile.userGender,
            profile.aiCompanionGender,
            profile.aiTone,
            profile.language,
            profile.customPersonaNote,
        ).joinToString("|")

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        systemInstructionText: String,
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = content {
            text(systemInstructionText)
        }
    )

    private fun getModelsForProfile(profile: UserProfile): ModelPair {
        val key = buildPersonaKey(profile)
        val existing = cachedModels
        if (existing != null && existing.personaKey == key) {
            return existing
        }
        val instruction = GenderPersonaPromptBuilder.buildSystemInstruction(profile)
        val created = ModelPair(
            personaKey = key,
            primary = createModel(PRIMARY_MODEL, ThinkingLevel.MINIMAL, instruction),
            fallback = createModel(FALLBACK_MODEL, ThinkingLevel.LOW, instruction),
        )
        cachedModels = created
        return created
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun sendMessageStream(
        profile: UserProfile,
        historyMessages: List<ChatMessage>,
        userMessage: String,
        onStreamChunk: (String) -> Unit,
    ): String {
        val models = getModelsForProfile(profile)
        val recentHistory: List<Content> = historyMessages
            .takeLast(12)
            .filter { it.text.isNotBlank() }
            .map { msg ->
                val role = if (msg.resolvedSender() == MessageSender.USER) "user" else "model"
                content(role) { text(msg.text) }
            }

        return runWithFallback(models.primary, models.fallback) { model ->
            val chat = model.startChat(history = recentHistory)
            val accumulatedText = StringBuilder()
            chat.sendMessageStream(userMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulatedText.append(delta)
                    onStreamChunk(accumulatedText.toString())
                }
            }
            accumulatedText.toString().trim()
        }
    }

    suspend fun generateQuickAutoReply(
        profile: UserProfile,
        channelLabel: String,
        senderName: String,
        incomingMessage: String,
        extraRule: String,
    ): String {
        val models = getModelsForProfile(profile)
        val ruleLine = if (extraRule.isNotBlank()) {
            "Maagizo maalum ya mtumiaji: ${extraRule.trim()}"
        } else {
            "Jibu kwa heshima, uhalisia, na ufupi (sentensi 1-2 zinazofaa kwa $channelLabel)."
        }
        val prompt = """
            Huu ni ujumbe unaoingia kwenye $channelLabel kutoka kwa "$senderName".
            Msaidie ${profile.displayName.ifBlank { "mtumiaji" }} kumjibu moja kwa moja bila kusema wewe ni AI isipokuwa akiuliza.
            $ruleLine
            Ujumbe wa $senderName: "$incomingMessage"
            Andika jibu la moja kwa moja pekee (bila alama za nukuu).
        """.trimIndent()

        return runWithFallback(models.primary, models.fallback) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString().trim()
        }
    }
}
