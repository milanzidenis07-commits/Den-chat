package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.security.ensureValidAppCheckToken
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

class DenChatAiService {

    companion object {
        private const val TAG = "DenChatAiService"
        private const val PRIMARY_MODEL = "gemini-3.5-flash-lite"
        private const val FALLBACK_MODEL = "gemini-4-hydrogen"
        private const val VISION_PRIMARY_MODEL = "gemini-4-hydrogen"
        private const val VISION_FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 18_000L
        private const val FALLBACK_TIMEOUT_MS = 30_000L
        private const val VISION_PRIMARY_TIMEOUT_MS = 25_000L
        private const val VISION_FALLBACK_TIMEOUT_MS = 35_000L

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
        val visionPrimary: GenerativeModel,
        val visionFallback: GenerativeModel,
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
            visionPrimary = createModel(VISION_PRIMARY_MODEL, ThinkingLevel.LOW, instruction),
            visionFallback = createModel(VISION_FALLBACK_MODEL, ThinkingLevel.MINIMAL, instruction),
        )
        cachedModels = created
        return created
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (generateSequence<Throwable>(e) { it.cause }.any { it is java.io.IOException }) {
            return !isAppCheckError(e)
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

    private fun isAppCheckError(e: Throwable): Boolean =
        generateSequence(e) { it.cause }
            .any { cause ->
                val msg = cause.message.orEmpty().lowercase()
                "app check" in msg || "appcheck" in msg
            }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (GenerativeModel) -> T,
    ): T {
        val appContext = FirebaseApp.getInstance().applicationContext
        val preflight = ensureValidAppCheckToken(appContext, forceRefresh = false)
        if (!preflight.isValid) {
            throw IllegalStateException("App Check imeshindikana (${preflight.detail}). Hakikisha mtandao upo kisha ufungue DEN CHAT mara moja.")
        }

        return try {
            runPrimaryThenFallback(primary, fallback, primaryTimeoutMs, fallbackTimeoutMs, block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isAppCheckError(e)) throw e
            Log.w(TAG, "App Check token error; reinstalling provider & forcing JWT refresh", e)
            val refreshed = ensureValidAppCheckToken(appContext, forceRefresh = true)
            if (!refreshed.isValid) {
                throw IllegalStateException("App Check imeshindikana kusasishwa (${refreshed.detail}).")
            }
            delay(350L)
            runPrimaryThenFallback(primary, fallback, primaryTimeoutMs, fallbackTimeoutMs, block)
        }
    }

    private suspend fun <T> runPrimaryThenFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        block: suspend (GenerativeModel) -> T,
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${primaryTimeoutMs}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback) }
    }

    private fun emojiDirectiveText(senderHasEmoji: Boolean, sampleEmojis: String): String =
        if (senderHasEmoji) {
            "EMOJI RULE: Mtumaji AMETUMIA emoji ($sampleEmojis). Tumia emoji 1 hadi 2 zinazoendana kiasili na hisia za mazungumzo."
        } else {
            "EMOJI RULE: Mtumaji HAJATUMIA emoji yoyote kwenye ujumbe huu. USIWEKE emoji yoyote kwenye jibu lako (andika maandishi matupu tu)."
        }

    suspend fun sendMessageStream(
        profile: UserProfile,
        historyMessages: List<ChatMessage>,
        userMessage: String,
        mediaBitmap: Bitmap? = null,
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

        val senderHasEmoji = EmojiMirrorHelper.hasUserTypedEmoji(userMessage)
        val emojiSample = EmojiMirrorHelper.extractEmojis(userMessage)
        val emojiDirective = emojiDirectiveText(senderHasEmoji, emojiSample)

        val outgoingContent = content("user") {
            if (mediaBitmap != null) {
                image(mediaBitmap)
            }
            val bodyPrompt = buildString {
                if (mediaBitmap != null) {
                    appendLine("Mtumiaji ametuma STICKER au PICHA hii. Ifungue, itafsiri kulingana na maudhui yake (sura, vitendo, hisia, au maandishi yaliyoandikwa juu yake), na ujibu kiasili kulingana na muhusika wako.")
                    if (userMessage.isNotBlank()) {
                        appendLine("Ujumbe wa ziada kutoka kwa mtumiaji: $userMessage")
                    }
                } else {
                    appendLine(userMessage)
                }
                append("[$emojiDirective]")
            }.trim()
            text(bodyPrompt)
        }

        val primary = if (mediaBitmap != null) models.visionPrimary else models.primary
        val fallback = if (mediaBitmap != null) models.visionFallback else models.fallback
        val pTimeout = if (mediaBitmap != null) VISION_PRIMARY_TIMEOUT_MS else PRIMARY_TIMEOUT_MS
        val fTimeout = if (mediaBitmap != null) VISION_FALLBACK_TIMEOUT_MS else FALLBACK_TIMEOUT_MS

        val rawReply = runWithFallback(primary, fallback, pTimeout, fTimeout) { model ->
            val chat = model.startChat(history = recentHistory)
            val accumulatedText = StringBuilder()
            chat.sendMessageStream(outgoingContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulatedText.append(delta)
                    onStreamChunk(
                        EmojiMirrorHelper.enforceEmojiMirror(
                            reply = accumulatedText.toString(),
                            allowEmojis = senderHasEmoji,
                        )
                    )
                }
            }
            accumulatedText.toString()
        }
        return EmojiMirrorHelper.enforceEmojiMirror(rawReply, allowEmojis = senderHasEmoji)
    }

    private fun buildAutoReplyInstruction(
        profile: UserProfile,
        channelLabel: String,
        senderName: String,
        extraRule: String,
        timeContext: LocalTimeContext,
        senderHasEmoji: Boolean,
        sampleEmojis: String,
        hasVisualStickerOrMedia: Boolean,
        isStickerHintOnly: Boolean,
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

        val stickerDirective = when {
            hasVisualStickerOrMedia -> """
                TAFSIRI YA STICKER / PICHA (MUHIMU):
                - Umepewa picha halisi ya Sticker au Picha aliyotuma "$senderName".
                - Iangalie kwa makini: tazama sura, vitendo, meme, hisia (furaha, kicheko, hasira, mahaba, utani, kejeli, shukrani) au maandishi yaliyoandikwa ndani ya sticker hiyo.
                - Jibu moja kwa moja kulingana na maudhui halisi ya sticker hiyo na mtiririko wa story yenu ya awali! Usiandike "naona umetuma sticker" kama roboti — itikia ujumbe wa sticker yenyewe kama binadamu halisi.
            """.trimIndent()
            isStickerHintOnly -> """
                TAARIFA YA STICKER:
                - "$senderName" ametuma sticker/media bila maelezo mengi. Itikia kwa uchangamfu kulingana na mazungumzo yenu yaliyopita kama mtu anayepiga story kawaida.
            """.trimIndent()
            else -> ""
        }

        val emojiRuleLine = if (senderHasEmoji) {
            "8. EMOJI: Mwenzako AMETUMIA emoji ($sampleEmojis) kwenye meseji hii, hivyo weka emoji 1 hadi 2 zinazoendana na jibu lako."
        } else {
            "8. EMOJI: Mwenzako HAJATUMIA emoji kwenye meseji hii. USIWEKE emoji yoyote kabisa kwenye jibu lako."
        }

        return """
            Unafanya kazi kama $ownerName ukichat moja kwa moja kwenye $channelLabel na "$senderName".
            $ownerGenderHint

            MUDA HALISI SASA HIVI KWENYE SIMU YAKO:
            - ${timeContext.summaryLine}
            - Tumia uelewa wa muda huu kiasili kama binadamu (mfano: usiseme "usiku mwema" mchana, au "habari za asubuhi" jioni; jibu kulingana na hali halisi ya ${timeContext.periodSw.lowercase()}, lakini usilazimishe kutaja saa kila meseji kama hakuna ulazima).

            $stickerDirective

            MUHIMU SANA (Zingatia kanuni hizi):
            1. USIITE watu "kaka", "dada", au "ndugu" ovyo isipokuwa mazungumzo yenyewe yameanza hivyo au unamjua wazi. Kwa kawaida tumia jina lake ("$senderName") au ongea naye moja kwa moja bila majina ya heshima yasiyoendana na muktadha.
            2. USIANZE na salamu tena ("Habari", "Mambo", "Za asubuhi") kama tayari mlishasalimiana au kuna jumbe zilizopita kwenye mazungumzo! Angalia historia ya jumbe zilizopita (pamoja na zile alizotype $ownerName mwenyewe) kisha ENDELEZA story kutoka pale mlipoishia.
            3. Piga story kama binadamu halisi anayechat WhatsApp/SMS: itikia alichosema, toa maoni mafupi yanayovutia, au uliza swali dogo la kuendeleza mazungumzo. Usijibu kama roboti au huduma kwa wateja.
            4. Usiseme kamwe wewe ni AI au DEN CHAT.
            5. Mtindo: $toneHint
            6. Lugha: $langHint
            7. Andika jibu fupi la kawaida la chat (sentensi 1 hadi 3), moja kwa moja bila alama za nukuu.
            $emojiRuleLine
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
        mediaBitmap: Bitmap? = null,
        isStickerOrMedia: Boolean = false,
    ): String {
        val timeContext = GenderPersonaPromptBuilder.currentLocalTimeContext()
        val senderHasEmoji = EmojiMirrorHelper.hasUserTypedEmoji(latestIncomingMessage)
        val sampleEmojis = EmojiMirrorHelper.extractEmojis(latestIncomingMessage)

        val instruction = buildAutoReplyInstruction(
            profile = profile,
            channelLabel = channelLabel,
            senderName = senderName,
            extraRule = extraRule,
            timeContext = timeContext,
            senderHasEmoji = senderHasEmoji,
            sampleEmojis = sampleEmojis,
            hasVisualStickerOrMedia = mediaBitmap != null,
            isStickerHintOnly = isStickerOrMedia && mediaBitmap == null,
        )

        val primaryModelName = if (mediaBitmap != null) VISION_PRIMARY_MODEL else PRIMARY_MODEL
        val primaryThinking = if (mediaBitmap != null) ThinkingLevel.LOW else ThinkingLevel.MINIMAL
        val fallbackModelName = if (mediaBitmap != null) VISION_FALLBACK_MODEL else FALLBACK_MODEL
        val fallbackThinking = if (mediaBitmap != null) ThinkingLevel.MINIMAL else ThinkingLevel.LOW

        val primary = createModel(primaryModelName, primaryThinking, instruction)
        val fallback = createModel(fallbackModelName, fallbackThinking, instruction)

        val historyContents: List<Content> = conversationHistory
            .takeLast(14)
            .filter { it.second.isNotBlank() }
            .map { (isFromMe, text) ->
                val role = if (isFromMe) "model" else "user"
                content(role) { text(text) }
            }

        val incomingContent = content("user") {
            if (mediaBitmap != null) {
                image(mediaBitmap)
            }
            val promptText = when {
                mediaBitmap != null && EmojiMirrorHelper.isStickerPlaceholderText(latestIncomingMessage) ->
                    "Nimetuma sticker hii (angalia picha). Jibu kutokana na maudhui yake."
                mediaBitmap != null ->
                    "Nimetuma picha/sticker hii pamoja na ujumbe: $latestIncomingMessage"
                else ->
                    latestIncomingMessage
            }
            text(promptText)
        }

        val pTimeout = if (mediaBitmap != null) VISION_PRIMARY_TIMEOUT_MS else PRIMARY_TIMEOUT_MS
        val fTimeout = if (mediaBitmap != null) VISION_FALLBACK_TIMEOUT_MS else FALLBACK_TIMEOUT_MS

        val rawReply = runWithFallback(primary, fallback, pTimeout, fTimeout) { model ->
            val chat = model.startChat(history = historyContents)
            val buffer = StringBuilder()
            chat.sendMessageStream(incomingContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString().trim().removeSurrounding("\"")
        }

        return EmojiMirrorHelper.enforceEmojiMirror(rawReply, allowEmojis = senderHasEmoji)
    }
}
