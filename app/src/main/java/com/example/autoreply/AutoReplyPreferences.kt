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

data class AutoReplySettings(
    val masterEnabled: Boolean = false,
    val whatsappEnabled: Boolean = true,
    val smsEnabled: Boolean = true,
    val ignoreGroups: Boolean = true,
    val cooldownSeconds: Int = 5,
    val customRule: String = "",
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

    private const val KEY_PROFILE_NAME = "cached_profile_name"
    private const val KEY_PROFILE_USER_GENDER = "cached_profile_user_gender"
    private const val KEY_PROFILE_AI_GENDER = "cached_profile_ai_gender"
    private const val KEY_PROFILE_TONE = "cached_profile_tone"
    private const val KEY_PROFILE_LANG = "cached_profile_lang"
    private const val KEY_PROFILE_NOTE = "cached_profile_note"

    private const val KEY_LOGS_JSON = "reply_logs_json"
    private const val KEY_SHARE_DOWNLOAD_URL = "share_download_url"
    private const val MAX_LOGS = 25
    private const val MAX_THREAD_MESSAGES = 16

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
                    _logsFlow.value = readLogs(context)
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

    fun readSettings(context: Context): AutoReplySettings {
        val p = prefs(context)
        return AutoReplySettings(
            masterEnabled = p.getBoolean(KEY_MASTER, false),
            whatsappEnabled = p.getBoolean(KEY_WHATSAPP, true),
            smsEnabled = p.getBoolean(KEY_SMS, true),
            ignoreGroups = p.getBoolean(KEY_IGNORE_GROUPS, true),
            cooldownSeconds = p.getInt(KEY_COOLDOWN_SEC, 5).coerceIn(3, 120),
            customRule = p.getString(KEY_CUSTOM_RULE, "").orEmpty(),
        )
    }

    fun updateSettings(context: Context, transform: (AutoReplySettings) -> AutoReplySettings) {
        ensureInitialized(context)
        val next = transform(readSettings(context))
        prefs(context).edit()
            .putBoolean(KEY_MASTER, next.masterEnabled)
            .putBoolean(KEY_WHATSAPP, next.whatsappEnabled)
            .putBoolean(KEY_SMS, next.smsEnabled)
            .putBoolean(KEY_IGNORE_GROUPS, next.ignoreGroups)
            .putInt(KEY_COOLDOWN_SEC, next.cooldownSeconds.coerceIn(3, 120))
            .putString(KEY_CUSTOM_RULE, next.customRule)
            .apply()
        _settingsFlow.value = next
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
