package com.example.autoreply

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import androidx.core.app.NotificationManagerCompat
import com.example.data.AiTone
import com.example.data.AppLanguage
import com.example.data.GenderOption
import com.example.data.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class ReplyAudienceMode(
    val swLabel: String,
    val swDesc: String,
) {
    ALL(
        swLabel = "Jibu Wote",
        swDesc = "AI atajibu kila mtu anayetuma ujumbe (ukiondoa magroup kama umewasha).",
    ),
    ONLY_SELECTED(
        swLabel = "Watu Maalum Tu",
        swDesc = "AI atajibu watu uliowachagua hapa chini pekee — wengine wote watapuuzwa.",
    ),
    EXCEPT_BLOCKED(
        swLabel = "Usijibu Hawa",
        swDesc = "AI atajibu kila mtu isipokuwa watu uliowazuia hapa chini.",
    );

    companion object {
        fun fromStored(raw: String?): ReplyAudienceMode =
            entries.firstOrNull { it.name == raw } ?: ALL
    }
}

data class ObservedSender(
    val name: String,
    val channel: String,
    val lastSeenMs: Long,
)

data class AutoReplySettings(
    val masterEnabled: Boolean = false,
    val whatsappEnabled: Boolean = true,
    val smsEnabled: Boolean = true,
    val ignoreGroups: Boolean = true,
    val cooldownSeconds: Int = 5,
    val customRule: String = "",
    val audienceMode: ReplyAudienceMode = ReplyAudienceMode.ALL,
    val allowedSenders: List<String> = emptyList(),
    val blockedSenders: List<String> = emptyList(),
)

data class ThreadMessage(
    val isFromMe: Boolean,
    val text: String,
    val timestampMs: Long,
)

data class AutoReplyLogEntry(
    val id: String,
    val channel: String,
    val sender: String,
    val incomingText: String,
    val replyText: String,
    val success: Boolean,
    val errorNote: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
)

object AutoReplyPreferences {
    private const val PREFS_NAME = "denchat_autoreply_prefs"
    private const val THREAD_PREFS_NAME = "denchat_autoreply_threads"
    private const val KEY_MASTER = "master_enabled"
    private const val KEY_WHATSAPP = "whatsapp_enabled"
    private const val KEY_SMS = "sms_enabled"
    private const val KEY_IGNORE_GROUPS = "ignore_groups"
    private const val KEY_COOLDOWN_SEC = "cooldown_seconds"
    private const val KEY_CUSTOM_RULE = "custom_rule"
    private const val KEY_AUDIENCE_MODE = "audience_mode"
    private const val KEY_ALLOWED_SENDERS_JSON = "allowed_senders_json"
    private const val KEY_BLOCKED_SENDERS_JSON = "blocked_senders_json"
    private const val KEY_OBSERVED_SENDERS_JSON = "observed_senders_json"

    private const val KEY_PROFILE_NAME = "cached_profile_name"
    private const val KEY_PROFILE_USER_GENDER = "cached_profile_user_gender"
    private const val KEY_PROFILE_AI_GENDER = "cached_profile_ai_gender"
    private const val KEY_PROFILE_TONE = "cached_profile_tone"
    private const val KEY_PROFILE_LANG = "cached_profile_lang"
    private const val KEY_PROFILE_NOTE = "cached_profile_note"

    private const val KEY_LOGS_JSON = "reply_logs_json"
    private const val KEY_SHARE_DOWNLOAD_URL = "share_download_url"
    private const val KEY_ACCESS_REVOKED = "access_revoked"
    private const val MAX_LOGS = 25
    private const val MAX_THREAD_MESSAGES = 16
    private const val MAX_OBSERVED_SENDERS = 30

    val WHATSAPP_PACKAGES = setOf(
        "com.whatsapp",
        "com.whatsapp.w4b",
    )

    private val KNOWN_SMS_PACKAGES = setOf(
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "com.miui.mms",
        "com.oneplus.mms",
        "com.coloros.mms",
        "com.transsion.mms",
        "com.sonyericsson.conversations",
        "com.htc.sense.mms",
    )

    private val _settingsFlow = MutableStateFlow(AutoReplySettings())
    private val _logsFlow = MutableStateFlow<List<AutoReplyLogEntry>>(emptyList())
    private val _observedSendersFlow = MutableStateFlow<List<ObservedSender>>(emptyList())
    @Volatile
    private var initialized = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun threadPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(THREAD_PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureInitialized(context: Context) {
        if (!initialized) {
            synchronized(this) {
                if (!initialized) {
                    _settingsFlow.value = readSettings(context)
                    val logs = readLogs(context)
                    _logsFlow.value = logs
                    _observedSendersFlow.value = readObservedSendersInternal(context, logs)
                    initialized = true
                }
            }
        }
    }

    fun observeSettings(context: Context): Flow<AutoReplySettings> {
        ensureInitialized(context)
        return _settingsFlow.asStateFlow()
    }

    fun observeLogs(context: Context): Flow<List<AutoReplyLogEntry>> {
        ensureInitialized(context)
        return _logsFlow.asStateFlow()
    }

    fun observeObservedSenders(context: Context): Flow<List<ObservedSender>> {
        ensureInitialized(context)
        return _observedSendersFlow.asStateFlow()
    }

    private fun readStringList(p: SharedPreferences, key: String): List<String> {
        val raw = p.getString(key, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val value = array.optString(i).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeStringList(editor: SharedPreferences.Editor, key: String, items: List<String>) {
        val array = JSONArray()
        items.forEach { array.put(it) }
        editor.putString(key, array.toString())
    }

    fun readSettings(context: Context): AutoReplySettings {
        val p = prefs(context)
        return AutoReplySettings(
            masterEnabled = p.getBoolean(KEY_MASTER, false),
            whatsappEnabled = p.getBoolean(KEY_WHATSAPP, true),
            smsEnabled = p.getBoolean(KEY_SMS, true),
            ignoreGroups = p.getBoolean(KEY_IGNORE_GROUPS, true),
            cooldownSeconds = p.getInt(KEY_COOLDOWN_SEC, 5).coerceIn(3, 120),
            customRule = p.getString(KEY_CUSTOM_RULE, "").orEmpty(),
            audienceMode = ReplyAudienceMode.fromStored(p.getString(KEY_AUDIENCE_MODE, null)),
            allowedSenders = readStringList(p, KEY_ALLOWED_SENDERS_JSON),
            blockedSenders = readStringList(p, KEY_BLOCKED_SENDERS_JSON),
        )
    }

    @Synchronized
    fun updateSettings(context: Context, transform: (AutoReplySettings) -> AutoReplySettings) {
        ensureInitialized(context)
        val next = transform(readSettings(context))
        val editor = prefs(context).edit()
            .putBoolean(KEY_MASTER, next.masterEnabled)
            .putBoolean(KEY_WHATSAPP, next.whatsappEnabled)
            .putBoolean(KEY_SMS, next.smsEnabled)
            .putBoolean(KEY_IGNORE_GROUPS, next.ignoreGroups)
            .putInt(KEY_COOLDOWN_SEC, next.cooldownSeconds.coerceIn(3, 120))
            .putString(KEY_CUSTOM_RULE, next.customRule)
            .putString(KEY_AUDIENCE_MODE, next.audienceMode.name)
        writeStringList(editor, KEY_ALLOWED_SENDERS_JSON, next.allowedSenders)
        writeStringList(editor, KEY_BLOCKED_SENDERS_JSON, next.blockedSenders)
        editor.apply()
        _settingsFlow.value = next
    }

    private fun stripBidiAndWhitespace(raw: String): String =
        raw.filter { Character.getType(it) != Character.FORMAT.toInt() }
            .replace('\u00A0', ' ')
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun normalizeSenderName(raw: String): String =
        stripBidiAndWhitespace(raw).lowercase()

    private fun extractPhoneDigits(raw: String): String =
        raw.filter { it.isDigit() }

    private fun isPhoneLike(raw: String): Boolean {
        val cleaned = stripBidiAndWhitespace(raw)
        val digits = extractPhoneDigits(cleaned)
        if (digits.length < 7) return false
        val nonDigitAllowed = cleaned.all { it.isDigit() || it == '+' || it == '-' || it == ' ' || it == '(' || it == ')' }
        return nonDigitAllowed
    }

    fun senderMatches(ruleEntry: String, incomingSender: String): Boolean {
        val normEntry = normalizeSenderName(ruleEntry)
        val normIncoming = normalizeSenderName(incomingSender)
        if (normEntry.isEmpty() || normIncoming.isEmpty()) return false
        if (normEntry == normIncoming) return true

        if (isPhoneLike(ruleEntry) && isPhoneLike(incomingSender)) {
            val d1 = extractPhoneDigits(ruleEntry)
            val d2 = extractPhoneDigits(incomingSender)
            if (d1 == d2) return true
            if (d1.length >= 9 && d2.length >= 9 && d1.takeLast(9) == d2.takeLast(9)) {
                return true
            }
        }
        return false
    }

    fun shouldReplyToSender(settings: AutoReplySettings, sender: String): Boolean {
        val cleanSender = stripBidiAndWhitespace(sender)
        if (cleanSender.isBlank()) return false
        return when (settings.audienceMode) {
            ReplyAudienceMode.ALL -> true
            ReplyAudienceMode.ONLY_SELECTED ->
                settings.allowedSenders.any { entry -> senderMatches(entry, cleanSender) }
            ReplyAudienceMode.EXCEPT_BLOCKED ->
                settings.blockedSenders.none { entry -> senderMatches(entry, cleanSender) }
        }
    }

    fun addAllowedSender(context: Context, rawName: String) {
        val clean = stripBidiAndWhitespace(rawName)
        if (clean.isEmpty()) return
        updateSettings(context) { current ->
            val updatedAllowed = if (current.allowedSenders.any { senderMatches(it, clean) }) {
                current.allowedSenders
            } else {
                current.allowedSenders + clean
            }
            val updatedBlocked = current.blockedSenders.filterNot { senderMatches(it, clean) }
            current.copy(
                allowedSenders = updatedAllowed,
                blockedSenders = updatedBlocked,
            )
        }
    }

    fun removeAllowedSender(context: Context, name: String) {
        updateSettings(context) { current ->
            current.copy(
                allowedSenders = current.allowedSenders.filterNot { senderMatches(it, name) }
            )
        }
    }

    fun addBlockedSender(context: Context, rawName: String) {
        val clean = stripBidiAndWhitespace(rawName)
        if (clean.isEmpty()) return
        updateSettings(context) { current ->
            val updatedBlocked = if (current.blockedSenders.any { senderMatches(it, clean) }) {
                current.blockedSenders
            } else {
                current.blockedSenders + clean
            }
            val updatedAllowed = current.allowedSenders.filterNot { senderMatches(it, clean) }
            current.copy(
                blockedSenders = updatedBlocked,
                allowedSenders = updatedAllowed,
            )
        }
    }

    fun removeBlockedSender(context: Context, name: String) {
        updateSettings(context) { current ->
            current.copy(
                blockedSenders = current.blockedSenders.filterNot { senderMatches(it, name) }
            )
        }
    }

    private fun readObservedSendersInternal(
        context: Context,
        fallbackLogs: List<AutoReplyLogEntry> = emptyList(),
    ): List<ObservedSender> {
        val raw = prefs(context).getString(KEY_OBSERVED_SENDERS_JSON, null)
        val parsed = if (raw != null) {
            try {
                val array = JSONArray(raw)
                buildList {
                    for (i in 0 until array.length()) {
                        val obj = array.optJSONObject(i) ?: continue
                        val name = obj.optString("name").trim()
                        if (name.isNotEmpty()) {
                            add(
                                ObservedSender(
                                    name = name,
                                    channel = obj.optString("channel", "Chat"),
                                    lastSeenMs = obj.optLong("lastSeenMs", 0L),
                                )
                            )
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        if (parsed.isNotEmpty() || fallbackLogs.isEmpty()) return parsed

        val seeded = mutableListOf<ObservedSender>()
        for (log in fallbackLogs) {
            val clean = log.sender.trim()
            if (clean.isNotEmpty() && seeded.none { senderMatches(it.name, clean) }) {
                seeded.add(
                    ObservedSender(
                        name = clean,
                        channel = log.channel.ifBlank { "Chat" },
                        lastSeenMs = log.timestampMs,
                    )
                )
            }
        }
        return seeded.take(MAX_OBSERVED_SENDERS)
    }

    @Synchronized
    fun recordObservedSender(context: Context, rawSender: String, channel: String) {
        ensureInitialized(context)
        val clean = stripBidiAndWhitespace(rawSender)
        if (clean.isEmpty()) return
        val existing = _observedSendersFlow.value
        val updated = (listOf(
            ObservedSender(
                name = clean,
                channel = channel,
                lastSeenMs = System.currentTimeMillis(),
            )
        ) + existing.filterNot { senderMatches(it.name, clean) })
            .take(MAX_OBSERVED_SENDERS)

        val array = JSONArray()
        updated.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("name", item.name)
                    put("channel", item.channel)
                    put("lastSeenMs", item.lastSeenMs)
                }
            )
        }
        prefs(context).edit().putString(KEY_OBSERVED_SENDERS_JSON, array.toString()).apply()
        _observedSendersFlow.value = updated
    }

    fun saveActiveProfile(context: Context, profile: UserProfile) {
        prefs(context).edit()
            .putString(KEY_PROFILE_NAME, profile.displayName)
            .putString(KEY_PROFILE_USER_GENDER, profile.userGender)
            .putString(KEY_PROFILE_AI_GENDER, profile.aiCompanionGender)
            .putString(KEY_PROFILE_TONE, profile.aiTone)
            .putString(KEY_PROFILE_LANG, profile.language)
            .putString(KEY_PROFILE_NOTE, profile.customPersonaNote)
            .apply()
    }

    fun loadActiveProfile(context: Context): UserProfile {
        val p = prefs(context)
        return UserProfile(
            displayName = p.getString(KEY_PROFILE_NAME, "Denis").orEmpty(),
            userGender = p.getString(KEY_PROFILE_USER_GENDER, GenderOption.MALE.name)
                ?: GenderOption.MALE.name,
            aiCompanionGender = p.getString(KEY_PROFILE_AI_GENDER, GenderOption.MALE.name)
                ?: GenderOption.MALE.name,
            aiTone = p.getString(KEY_PROFILE_TONE, AiTone.WARM.name) ?: AiTone.WARM.name,
            language = p.getString(KEY_PROFILE_LANG, AppLanguage.MIX.name)
                ?: AppLanguage.MIX.name,
            customPersonaNote = p.getString(KEY_PROFILE_NOTE, "").orEmpty(),
        )
    }

    fun getShareDownloadUrl(context: Context): String =
        prefs(context).getString(KEY_SHARE_DOWNLOAD_URL, "").orEmpty()

    fun saveShareDownloadUrl(context: Context, url: String) {
        prefs(context).edit()
            .putString(KEY_SHARE_DOWNLOAD_URL, url.trim())
            .apply()
    }

    fun isAccessRevoked(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ACCESS_REVOKED, false)

    fun setAccessRevoked(context: Context, revoked: Boolean) {
        prefs(context).edit()
            .putBoolean(KEY_ACCESS_REVOKED, revoked)
            .apply()
    }

    fun loadThread(context: Context, threadKey: String): List<ThreadMessage> {
        val raw = threadPrefs(context).getString(threadKey, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val text = obj.optString("text").trim()
                    if (text.isNotEmpty()) {
                        add(
                            ThreadMessage(
                                isFromMe = obj.optBoolean("isFromMe", false),
                                text = text,
                                timestampMs = obj.optLong("timestampMs", 0L),
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun mergeThreadMessages(
        context: Context,
        threadKey: String,
        incomingMessages: List<ThreadMessage>,
    ): List<ThreadMessage> {
        val existing = loadThread(context, threadKey)
        val merged = existing.toMutableList()
        for (item in incomingMessages) {
            val cleanText = item.text.trim()
            if (cleanText.isBlank()) continue
            val isDup = merged.any { prev ->
                prev.text == cleanText &&
                    (prev.timestampMs == item.timestampMs || kotlin.math.abs(prev.timestampMs - item.timestampMs) < 10_000L)
            }
            if (!isDup) {
                merged.add(item.copy(text = cleanText))
            }
        }
        val trimmed = merged
            .sortedBy { it.timestampMs }
            .takeLast(MAX_THREAD_MESSAGES)
        saveThreadList(context, threadKey, trimmed)
        return trimmed
    }

    @Synchronized
    fun appendMessageToThread(
        context: Context,
        threadKey: String,
        message: ThreadMessage,
    ) {
        mergeThreadMessages(context, threadKey, listOf(message))
    }

    private fun saveThreadList(
        context: Context,
        threadKey: String,
        messages: List<ThreadMessage>,
    ) {
        val array = JSONArray()
        messages.forEach { msg ->
            array.put(
                JSONObject().apply {
                    put("isFromMe", msg.isFromMe)
                    put("text", msg.text)
                    put("timestampMs", msg.timestampMs)
                }
            )
        }
        threadPrefs(context).edit().putString(threadKey, array.toString()).apply()
    }

    fun readLogs(context: Context): List<AutoReplyLogEntry> {
        val raw = prefs(context).getString(KEY_LOGS_JSON, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(
                        AutoReplyLogEntry(
                            id = obj.optString("id"),
                            channel = obj.optString("channel"),
                            sender = obj.optString("sender"),
                            incomingText = obj.optString("incomingText"),
                            replyText = obj.optString("replyText"),
                            success = obj.optBoolean("success", false),
                            errorNote = obj.optString("errorNote"),
                            timestampMs = obj.optLong("timestampMs", 0L),
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun appendLog(context: Context, entry: AutoReplyLogEntry) {
        ensureInitialized(context)
        val updated = (listOf(entry) + readLogs(context)).take(MAX_LOGS)
        val array = JSONArray()
        updated.forEach { item ->
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("channel", item.channel)
                    put("sender", item.sender)
                    put("incomingText", item.incomingText)
                    put("replyText", item.replyText)
                    put("success", item.success)
                    put("errorNote", item.errorNote)
                    put("timestampMs", item.timestampMs)
                }
            )
        }
        prefs(context).edit().putString(KEY_LOGS_JSON, array.toString()).apply()
        _logsFlow.value = updated
    }

    @Synchronized
    fun clearLogs(context: Context) {
        ensureInitialized(context)
        prefs(context).edit().remove(KEY_LOGS_JSON).apply()
        threadPrefs(context).edit().clear().apply()
        _logsFlow.value = emptyList()
    }

    fun isSmsPackage(context: Context, pkg: String): Boolean {
        if (pkg in KNOWN_SMS_PACKAGES) return true
        val defaultSms = try {
            Telephony.Sms.getDefaultSmsPackage(context)
        } catch (_: Exception) {
            null
        }
        return defaultSms != null && pkg == defaultSms
    }

    fun isNotificationListenerEnabled(context: Context): Boolean =
        NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

    fun openNotificationListenerSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val detailIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).apply {
                putExtra(
                    Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    ComponentName(context, DenChatNotificationListenerService::class.java).flattenToString()
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(detailIntent)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall back to the general Notification Access settings page
            }
        }
        val fallbackIntent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(fallbackIntent)
    }
}
