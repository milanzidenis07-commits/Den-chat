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

    private fun buildPersonaKey(profile: UserProfile, timeContext: LocalTimeContext): String =
        listOf(
            profile.displayName,
            profile.userGender,
            profile.aiCompanionGender,
            profile.aiTone,
            profile.language,
            profile.customPersonaNote,
            timeContext.dayNameSw,
            timeContext.clock24h,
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
        val timeContext = GenderPersonaPromptBuilder.currentLocalTimeContext()
        val key = buildPersonaKey(profile, timeContext)
        val existing = cachedModels
        if (existing != null && existing.personaKey == key) {
            return existing
        }
        val instruction = GenderPersonaPromptBuilder.buildSystemInstruction(profile, timeContext)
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

    private fun buildAutoReplyInstruction(
        profile: UserProfile,
        channelLabel: String,
        senderName: String,
        extraRule: String,
        timeContext: LocalTimeContext,
    ): String {
        val ownerName = profile.displayName.ifBlank { "Mimi" }
        val ownerGenderHint = when (profile.resolvedUserGender()) {
            GenderOption.MALE -> "Wewe ni mwanaume ($ownerName)."
            GenderOption.FEMALE -> "Wewe ni mwanamke ($ownerName)."
            GenderOption.NEUTRAL -> "Jina lako ni $ownerName."
        }
        val toneHint = when (profile.resolvedTone()) {
            AiTone.WARM -> "Kuwa mchangamfu, wa kawaida, na mwenye urafiki wa kweli kama unavyopiga story na mtu wako."
            AiTone.MENTOR -> "Kuwa makini, mshauri mzuri, na mwenye hoja zilizo wazi lakini bado mwenye urafiki."
            AiTone.PLAYFUL -> "Kuwa mcheshi, mwepesi wa utani mzuri, na mchangamfu."
            AiTone.CALM -> "Kuwa mtulivu, mpole, na mwenye maneno ya busara."
        }
        val langHint = when (profile.resolvedLanguage()) {
            AppLanguage.SW -> "Tumia Kiswahili halisi cha mtaani/kawaida cha Tanzania (sio cha kiofisi au roboti)."
            AppLanguage.EN -> "Reply in natural, casual everyday English like normal texting."
            AppLanguage.MIX -> "Fuata lugha anayotumia mwenzako (Kiswahili cha kawaida au mchanganyiko wa Kiswahili na Kiingereza kama watu wanavyochat WhatsApp)."
        }
        val customNote = profile.customPersonaNote.trim()
        val extra = extraRule.trim()

        return """
            Unafanya kazi kama $ownerName ukichat moja kwa moja kwenye $channelLabel na "$senderName".
            $ownerGenderHint

            MUDA HALISI SASA HIVI KWENYE SIMU YAKO:
            - ${timeContext.summaryLine}
            - Tumia uelewa wa muda huu kiasili kama binadamu (mfano: usiseme "usiku mwema" mchana, au "habari za asubuhi" jioni; jibu kulingana na hali halisi ya ${timeContext.periodSw.lowercase()}, lakini usilazimishe kutaja saa kila meseji kama hakuna ulazima).

            MUHIMU SANA (Zingatia kanuni hizi):
            1. USIITE watu "kaka", "dada", au "ndugu" ovyo isipokuwa mazungumzo yenyewe yameanza hivyo au unamjua wazi. Kwa kawaida tumia jina lake ("$senderName") au ongea naye moja kwa moja bila majina ya heshima yasiyoendana na muktadha.
            2. USIANZE na salamu tena ("Habari", "Mambo", "Za asubuhi") kama tayari mlishasalimiana au kuna jumbe zilizopita kwenye mazungumzo! Angalia historia ya jumbe zilizopita (pamoja na zile alizotype $ownerName mwenyewe) kisha ENDELEZA story kutoka pale mlipoishia.
            3. Piga story kama binadamu halisi anayechat WhatsApp/SMS: itikia alichosema, toa maoni mafupi yanayovutia, au uliza swali dogo la kuendeleza mazungumzo. Usijibu kama roboti au huduma kwa wateja.
            4. Usiseme kamwe wewe ni AI au DEN CHAT.
            5. Mtindo: $toneHint
            6. Lugha: $langHint
            7. Andika jibu fupi la kawaida la chat (sentensi 1 hadi 3), moja kwa moja bila alama za nukuu.
            ${if (customNote.isNotEmpty()) "Wasifu wako wa ziada: $customNote" else ""}
            ${if (extra.isNotEmpty()) "Maagizo maalum ya sasa: $extra" else ""}
        """.trimIndent()
    }

    suspend fun generateQuickAutoReply(
        profile: UserProfile,
        channelLabel: String,
        senderName: String,
        conversationHistory: List<Pair<Boolean, String>>,
        latestIncomingMessage: String,
        extraRule: String,
    ): String {
        val timeContext = GenderPersonaPromptBuilder.currentLocalTimeContext()
        val instruction = buildAutoReplyInstruction(
            profile = profile,
            channelLabel = channelLabel,
            senderName = senderName,
            extraRule = extraRule,
            timeContext = timeContext,
        )
        val primary = createModel(PRIMARY_MODEL, ThinkingLevel.MINIMAL, instruction)
        val fallback = createModel(FALLBACK_MODEL, ThinkingLevel.LOW, instruction)

        // Build multi-turn history: "user" = messages from contact, "model" = messages typed by user/AI
        val historyContents: List<Content> = conversationHistory
            .takeLast(14)
            .filter { it.second.isNotBlank() }
            .map { (isFromMe, text) ->
                val role = if (isFromMe) "model" else "user"
                content(role) { text(text) }
            }

        return runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = historyContents)
            val buffer = StringBuilder()
            chat.sendMessageStream(latestIncomingMessage).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString().trim().removeSurrounding("\"")
        }
    }
}
