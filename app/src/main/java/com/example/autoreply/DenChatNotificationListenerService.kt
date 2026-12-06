package com.example.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.data.DenChatAiService
import com.example.security.configureAppCheck
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DenChatNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "DenChatAutoReply"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val aiService by lazy { DenChatAiService() }
    private val lastReplyBySender = ConcurrentHashMap<String, Long>()
    private val processedMessageFingerprints = ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        configureAppCheck(this, null)
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if (notification.category == Notification.CATEGORY_CALL) return

        val settings = AutoReplyPreferences.readSettings(this)
        if (!settings.masterEnabled) return

        val channelLabel = when {
            sbn.packageName in AutoReplyPreferences.WHATSAPP_PACKAGES -> {
                if (!settings.whatsappEnabled) return
                "WhatsApp"
            }
            AutoReplyPreferences.isSmsPackage(this, sbn.packageName) -> {
                if (!settings.smsEnabled) return
                "SMS"
            }
            else -> return
        }

        val extras = notification.extras ?: return
        val sender = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val messageText = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()

        if (sender.isBlank() || messageText.isBlank()) return
        if (isSystemSummaryText(sender, messageText)) return

        val isGroupConversation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        } else {
            false
        }
        val looksLikeGroupTitle = channelLabel == "WhatsApp" && sender.contains(":")
        if (settings.ignoreGroups && (isGroupConversation || looksLikeGroupTitle)) {
            return
        }

        val replyAction = findReplyAction(notification) ?: return
        val remoteInputs = replyAction.remoteInputs ?: return
        if (remoteInputs.isEmpty()) return

        val now = System.currentTimeMillis()
        val fingerprint = "${sbn.packageName}|$sender|$messageText|${sbn.postTime}"
        if (processedMessageFingerprints.putIfAbsent(fingerprint, now) != null) return
        if (processedMessageFingerprints.size > 150) {
            val cutoff = now - 5 * 60_000L
            processedMessageFingerprints.entries.removeIf { it.value < cutoff }
        }

        val senderKey = "${sbn.packageName}|$sender"
        val cooldownMs = settings.cooldownSeconds * 1000L
        val previousReply = lastReplyBySender[senderKey]
        if (previousReply != null && now - previousReply < cooldownMs) {
            return
        }
        lastReplyBySender[senderKey] = now

        val profile = AutoReplyPreferences.loadActiveProfile(this)

        serviceScope.launch {
            try {
                val aiReply = aiService.generateQuickAutoReply(
                    profile = profile,
                    channelLabel = channelLabel,
                    senderName = sender,
                    incomingMessage = messageText,
                    extraRule = settings.customRule,
                )
                if (aiReply.isBlank()) {
                    AutoReplyPreferences.appendLog(
                        this@DenChatNotificationListenerService,
                        AutoReplyLogEntry(
                            id = UUID.randomUUID().toString(),
                            channel = channelLabel,
                            sender = sender,
                            incomingText = messageText,
                            replyText = "",
                            success = false,
                            errorNote = "AI hakurudisha jibu.",
                        )
                    )
                    return@launch
                }

                val replyIntent = Intent()
                val bundle = Bundle()
                for (input in remoteInputs) {
                    bundle.putCharSequence(input.resultKey, aiReply)
                }
                RemoteInput.addResultsToIntent(remoteInputs, replyIntent, bundle)
                replyAction.actionIntent.send(this@DenChatNotificationListenerService, 0, replyIntent)

                AutoReplyPreferences.appendLog(
                    this@DenChatNotificationListenerService,
                    AutoReplyLogEntry(
                        id = UUID.randomUUID().toString(),
                        channel = channelLabel,
                        sender = sender,
                        incomingText = messageText,
                        replyText = aiReply,
                        success = true,
                    )
                )
            } catch (e: Exception) {
                Log.e(TAG, "Auto-reply failed for $channelLabel ($sender)", e)
                AutoReplyPreferences.appendLog(
                    this@DenChatNotificationListenerService,
                    AutoReplyLogEntry(
                        id = UUID.randomUUID().toString(),
                        channel = channelLabel,
                        sender = sender,
                        incomingText = messageText,
                        replyText = "",
                        success = false,
                        errorNote = e.localizedMessage ?: "Imeshindikana kutuma jibu.",
                    )
                )
            }
        }
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val directReply = notification.actions
            ?.firstOrNull { action ->
                action.remoteInputs?.isNotEmpty() == true && action.actionIntent != null
            }
        if (directReply != null) return directReply

        val wearableAction = NotificationCompat.WearableExtender(notification).actions
            .firstOrNull { action ->
                action.remoteInputs?.isNotEmpty() == true && action.actionIntent != null
            } ?: return null

        val remoteInputs = wearableAction.remoteInputs
            ?.map { compatInput ->
                RemoteInput.Builder(compatInput.resultKey)
                    .setLabel(compatInput.label)
                    .build()
            }
            ?.toTypedArray()
            ?: return null

        val builder = Notification.Action.Builder(null, wearableAction.title, wearableAction.actionIntent)
        remoteInputs.forEach { builder.addRemoteInput(it) }
        return builder.build()
    }

    private fun isSystemSummaryText(sender: String, message: String): Boolean {
        val lowerMsg = message.lowercase()
        val lowerSender = sender.lowercase()
        return lowerMsg.contains("checking for new messages") ||
            (lowerMsg.contains("new messages") && lowerMsg.contains("chats")) ||
            (lowerSender == "whatsapp" && lowerMsg.contains("messages from"))
    }
}
