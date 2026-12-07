package com.example.data

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class DenChatAiService {

    companion object {
        private const val TAG = "DenChatAiService"
        private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
        private const val PRIMARY_MODEL = "gemini-3.5-flash-lite"
        private const val FALLBACK_MODEL = "gemini-4-hydrogen"
        private const val VISION_PRIMARY_MODEL = "gemini-4-hydrogen"
        private const val VISION_FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val THINKING_MINIMAL = "MINIMAL"
        private const val THINKING_LOW = "LOW"
        private const val PRIMARY_TIMEOUT_MS = 18_000L
        private const val FALLBACK_TIMEOUT_MS = 30_000L
        private const val VISION_PRIMARY_TIMEOUT_MS = 25_000L
        private const val VISION_FALLBACK_TIMEOUT_MS = 35_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }

    private class GeminiApiKeyMissingException(message: String) : IllegalStateException(message)

    private class GeminiHttpException(
        val statusCode: Int,
        val rawMessage: String,
    ) : IllegalStateException("HTTP $statusCode: $rawMessage")

    private data class ContentTurn(
        val role: String,
        val text: String,
        val bitmap: Bitmap? = null,
    )

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    private fun requireGeminiApiKey(): String {
        val key = BuildConfig.GEMINI_API_KEY.trim()
        if (key.isBlank() || key == "YOUR_GEMINI_API_KEY") {
            throw GeminiApiKeyMissingException(
                "GEMINI_API_KEY haijawekwa. Weka key yako kwenye Secrets panel ya AI Studio (au GitHub Secrets) kisha ujenge upya."
            )
        }
        return key
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is GeminiApiKeyMissingException) return false
        if (e is IOException) return true
        if (e is GeminiHttpException) {
            return e.statusCode == 404 || e.statusCode == 429 || e.statusCode == 503 || e.statusCode == 504
        }
        return false
    }

    private fun formatFriendlyError(e: Exception): String {
        return when (e) {
            is GeminiApiKeyMissingException -> e.message.orEmpty()
            is GeminiHttpException -> {
                val lower = e.rawMessage.lowercase()
                when {
                    e.statusCode == 401 || e.statusCode == 403 || "api key not valid" in lower ->
                        "GEMINI_API_KEY si sahihi au imefungiwa (${e.statusCode}). Hakikisha key yako iko sawa."
                    e.statusCode == 429 || "quota" in lower || "resource_exhausted" in lower ->
                        "Kiwango cha maombi ya Gemini API kimejaa kwa muda (429 Quota). Subiri kidogo kisha ujaribu tena."
                    e.statusCode in 500..599 ->
                        "Huduma ya Gemini ina msongamano kwa sasa (${e.statusCode}). Jaribu tena baada ya sekunde chache."
                    else -> e.rawMessage.ifBlank { "Hitilafu ya Gemini API (${e.statusCode})." }
                }
            }
            is IOException ->
                "Mtandao haupo imara au umekatika (Network Error). Angalia Wi-Fi/Data kisha ujaribu tena."
            else -> e.localizedMessage ?: "Hitilafu imetokea wakati wa kujibu."
        }
    }

    private suspend fun <T> runWithFallback(
        primaryModel: String,
        primaryThinking: String,
        fallbackModel: String,
        fallbackThinking: String,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (modelName: String, thinkingLevel: String) -> T,
    ): T {
        val lastPrimaryError: Exception? = try {
            return withTimeout(primaryTimeoutMs) { block(primaryModel, primaryThinking) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model $primaryModel timed out after ${primaryTimeoutMs}ms; falling back", e)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                Log.e(TAG, "Non-transient failure on primary model $primaryModel", e)
                throw IllegalStateException(formatFriendlyError(e), e)
            }
            Log.w(TAG, "Primary model $primaryModel hit transient error; falling back", e)
            e
        }

        return try {
            withTimeout(fallbackTimeoutMs) { block(fallbackModel, fallbackThinking) }
        } catch (e: TimeoutCancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val bestError = if (lastPrimaryError is GeminiHttpException && lastPrimaryError.statusCode == 429) {
                lastPrimaryError
            } else {
                e
            }
            Log.e(TAG, "Fallback model $fallbackModel failed", bestError)
            throw IllegalStateException(formatFriendlyError(bestError), bestError)
        }
    }

    private fun encodeBitmapAsJpegBase64(bitmap: Bitmap): String {
        val stream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, stream)
        return Base64.encodeToString(stream.toByteArray(), Base64.NO_WRAP)
    }

    private fun buildRequestJson(
        systemInstruction: String,
        turns: List<ContentTurn>,
        thinkingLevel: String,
    ): String {
        val root = JSONObject()
        root.put(
            "systemInstruction",
            JSONObject().put(
                "parts",
                JSONArray().put(JSONObject().put("text", systemInstruction))
            )
        )

        val contentsArray = JSONArray()
        for (turn in turns) {
            val partsArray = JSONArray()
            if (turn.bitmap != null) {
                val base64Image = encodeBitmapAsJpegBase64(turn.bitmap)
                partsArray.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", base64Image)
                    )
                )
            }
            if (turn.text.isNotEmpty()) {
                partsArray.put(JSONObject().put("text", turn.text))
            }
            contentsArray.put(
                JSONObject()
                    .put("role", turn.role)
                    .put("parts", partsArray)
            )
        }
        root.put("contents", contentsArray)

        root.put(
            "generationConfig",
            JSONObject().put(
                "thinkingConfig",
                JSONObject().put("thinkingLevel", thinkingLevel)
            )
        )
        return root.toString()
    }

    private suspend fun streamGenerateContent(
        apiKey: String,
        modelName: String,
        thinkingLevel: String,
        systemInstruction: String,
        turns: List<ContentTurn>,
        onAccumulatedText: (String) -> Unit,
    ): String {
        val payloadJson = buildRequestJson(
            systemInstruction = systemInstruction,
            turns = turns,
            thinkingLevel = thinkingLevel,
        )
        val request = Request.Builder()
            .url("$GEMINI_API_BASE/$modelName:streamGenerateContent?alt=sse")
            .addHeader("x-goog-api-key", apiKey)
            .addHeader("Content-Type", "application/json; charset=utf-8")
            .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val call = httpClient.newCall(request)
        val cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion {
            call.cancel()
        }

        return try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val rawErr = response.body?.string().orEmpty()
                        val parsedMsg = extractApiErrorMessage(rawErr)
                        throw GeminiHttpException(response.code, parsedMsg)
                    }

                    val body = response.body ?: throw IOException("Empty response body from Gemini API")
                    val accumulated = StringBuilder()
                    BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)).use { reader ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val line = reader.readLine() ?: break
                            if (!line.startsWith("data:")) continue
                            val dataPayload = line.removePrefix("data:").trim()
                            if (dataPayload.isEmpty() || dataPayload == "[DONE]") continue

                            val delta = extractTextDeltaFromSseJson(dataPayload)
                            if (delta.isNotEmpty()) {
                                accumulated.append(delta)
                                onAccumulatedText(accumulated.toString())
                            }
                        }
                    }
                    accumulated.toString()
                }
            }
        } finally {
            cancellationHandle?.dispose()
        }
    }

    private fun extractApiErrorMessage(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return try {
            val root = JSONObject(rawBody)
            root.optJSONObject("error")?.optString("message").orEmpty().ifBlank { rawBody.take(240) }
        } catch (_: Exception) {
            rawBody.take(240)
        }
    }

    private fun extractTextDeltaFromSseJson(jsonString: String): String {
        return try {
            val root = JSONObject(jsonString)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val content = candidates.optJSONObject(0)?.optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val part = parts.optJSONObject(i) ?: continue
                if (part.optBoolean("thought", false)) continue
                val text = part.optString("text", "")
                if (text.isNotEmpty()) {
                    sb.append(text)
                }
            }
            sb.toString()
        } catch (_: Exception) {
            ""
        }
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
        val apiKey = requireGeminiApiKey()
        val timeContext = GenderPersonaPromptBuilder.currentLocalTimeContext()
        val systemInstruction = GenderPersonaPromptBuilder.buildSystemInstruction(profile, timeContext)

        val recentHistory = historyMessages
            .takeLast(12)
            .filter { it.text.isNotBlank() }
            .map { msg ->
                val role = if (msg.resolvedSender() == MessageSender.USER) "user" else "model"
                ContentTurn(role = role, text = msg.text)
            }

        val senderHasEmoji = EmojiMirrorHelper.hasUserTypedEmoji(userMessage)
        val emojiSample = EmojiMirrorHelper.extractEmojis(userMessage)
        val emojiDirective = emojiDirectiveText(senderHasEmoji, emojiSample)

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

        val allTurns = recentHistory + ContentTurn(
            role = "user",
            text = bodyPrompt,
            bitmap = mediaBitmap,
        )

        val primary = if (mediaBitmap != null) VISION_PRIMARY_MODEL else PRIMARY_MODEL
        val primaryThinking = if (mediaBitmap != null) THINKING_LOW else THINKING_MINIMAL
        val fallback = if (mediaBitmap != null) VISION_FALLBACK_MODEL else FALLBACK_MODEL
        val fallbackThinking = if (mediaBitmap != null) THINKING_MINIMAL else THINKING_LOW
        val pTimeout = if (mediaBitmap != null) VISION_PRIMARY_TIMEOUT_MS else PRIMARY_TIMEOUT_MS
        val fTimeout = if (mediaBitmap != null) VISION_FALLBACK_TIMEOUT_MS else FALLBACK_TIMEOUT_MS

        val rawReply = runWithFallback(
            primaryModel = primary,
            primaryThinking = primaryThinking,
            fallbackModel = fallback,
            fallbackThinking = fallbackThinking,
            primaryTimeoutMs = pTimeout,
            fallbackTimeoutMs = fTimeout,
        ) { modelName, thinkingLevel ->
            streamGenerateContent(
                apiKey = apiKey,
                modelName = modelName,
                thinkingLevel = thinkingLevel,
                systemInstruction = systemInstruction,
                turns = allTurns,
                onAccumulatedText = { accumulated ->
                    onStreamChunk(
                        EmojiMirrorHelper.enforceEmojiMirror(
                            reply = accumulated,
                            allowEmojis = senderHasEmoji,
                        )
                    )
                }
            )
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
        val apiKey = requireGeminiApiKey()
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

        val historyTurns = conversationHistory
            .takeLast(14)
            .filter { it.second.isNotBlank() }
            .map { (isFromMe, text) ->
                val role = if (isFromMe) "model" else "user"
                ContentTurn(role = role, text = text)
            }

        val promptText = when {
            mediaBitmap != null && EmojiMirrorHelper.isStickerPlaceholderText(latestIncomingMessage) ->
                "Nimetuma sticker hii (angalia picha). Jibu kutokana na maudhui yake."
            mediaBitmap != null ->
                "Nimetuma picha/sticker hii pamoja na ujumbe: $latestIncomingMessage"
            else ->
                latestIncomingMessage
        }

        val allTurns = historyTurns + ContentTurn(
            role = "user",
            text = promptText,
            bitmap = mediaBitmap,
        )

        val primaryModelName = if (mediaBitmap != null) VISION_PRIMARY_MODEL else PRIMARY_MODEL
        val primaryThinking = if (mediaBitmap != null) THINKING_LOW else THINKING_MINIMAL
        val fallbackModelName = if (mediaBitmap != null) VISION_FALLBACK_MODEL else FALLBACK_MODEL
        val fallbackThinking = if (mediaBitmap != null) THINKING_MINIMAL else THINKING_LOW
        val pTimeout = if (mediaBitmap != null) VISION_PRIMARY_TIMEOUT_MS else PRIMARY_TIMEOUT_MS
        val fTimeout = if (mediaBitmap != null) VISION_FALLBACK_TIMEOUT_MS else FALLBACK_TIMEOUT_MS

        val rawReply = runWithFallback(
            primaryModel = primaryModelName,
            primaryThinking = primaryThinking,
            fallbackModel = fallbackModelName,
            fallbackThinking = fallbackThinking,
            primaryTimeoutMs = pTimeout,
            fallbackTimeoutMs = fTimeout,
        ) { modelName, thinkingLevel ->
            streamGenerateContent(
                apiKey = apiKey,
                modelName = modelName,
                thinkingLevel = thinkingLevel,
                systemInstruction = instruction,
                turns = allTurns,
                onAccumulatedText = { /* Auto-reply sends complete reply */ },
            ).trim().removeSurrounding("\"")
        }

        return EmojiMirrorHelper.enforceEmojiMirror(rawReply, allowEmojis = senderHasEmoji)
    }
}
