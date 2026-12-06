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
import androidx.core.app.Person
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
        private val SELF_LABEL_SET = setOf("you", "me", "wewe", "mimi")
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
        val fallbackText = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString()?.trim().orEmpty()

        if (sender.isBlank() || fallbackText.isBlank()) return
        if (isSystemSummaryText(sender, fallbackText)) return

        val isGroupConversation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        } else {
            false
        }
        val looksLikeGroupTitle = channelLabel == "WhatsApp" && sender.contains(":")
        if (settings.ignoreGroups && (isGroupConversation || looksLikeGroupTitle)) {
            return
        }

        val threadKey = "${sbn.packageName}|$sender"
        val extractedFromNotif = extractThreadMessagesFromNotification(
            notification = notification,
            extras = extras,
            contactSender = sender,
            fallbackText = fallbackText,
            postTime = sbn.postTime,
        )

        // Merge observed messages (including user's own typed messages visible in MessagingStyle)
        val mergedThread = AutoReplyPreferences.mergeThreadMessages(
            context = this,
            threadKey = threadKey,
            incomingMessages = extractedFromNotif,
        )

        // If the newest message in the notification was sent by the user himself, never auto-reply to self!
        val latestExtracted = extractedFromNotif.lastOrNull()
        if (latestExtracted != null && latestExtracted.isFromMe) {
            return
        }

        val messageText = latestExtracted?.text ?: fallbackText

        val replyAction = findReplyAction(notification) ?: return
        val remoteInputs = replyAction.remoteInputs ?: return
        if (remoteInputs.isEmpty()) return

        val now = System.currentTimeMillis()
        val fingerprint = "$threadKey|$messageText|${sbn.postTime}"
        if (processedMessageFingerprints.putIfAbsent(fingerprint, now) != null) return
        if (processedMessageFingerprints.size > 150) {
            val cutoff = now - 5 * 60_000L
            processedMessageFingerprints.entries.removeIf { it.value < cutoff }
        }

        val cooldownMs = settings.cooldownSeconds * 1000L
        val previousReply = lastReplyBySender[threadKey]
        if (previousReply != null && now - previousReply < cooldownMs) {
            return
        }
        lastReplyBySender[threadKey] = now

        val profile = AutoReplyPreferences.loadActiveProfile(this)

        // Pass preceding turns as conversation history so Gemini continues the exact story
        val historyTurns: List<Pair<Boolean, String>> = mergedThread
            .let { list ->
                if (list.isNotEmpty() && !list.last().isFromMe && list.last().text == messageText) {
                    list.dropLast(1)
                } else {
                    list
                }
            }
            .map { it.isFromMe to it.text }

        serviceScope.launch {
            try {
                val aiReply = aiService.generateQuickAutoReply(
                    profile = profile,
                    channelLabel = channelLabel,
                    senderName = sender,
                    conversationHistory = historyTurns,
                    latestIncomingMessage = messageText,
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

                AutoReplyPreferences.appendMessageToThread(
                    context = this@DenChatNotificationListenerService,
                    threadKey = threadKey,
                    message = ThreadMessage(
                        isFromMe = true,
                        text = aiReply,
                        timestampMs = System.currentTimeMillis(),
                    ),
                )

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

    private fun extractThreadMessagesFromNotification(
        notification: Notification,
        extras: Bundle,
        contactSender: String,
        fallbackText: String,
        postTime: Long,
    ): List<ThreadMessage> {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        if (style != null) {
            val allStyled = (style.historicMessages + style.messages)
                .filter { !it.text.isNullOrBlank() }
                .sortedBy { it.timestamp }

            if (allStyled.isNotEmpty()) {
                val selfUser = style.user
                val hasAnyRemotePerson = allStyled.any { msg ->
                    val p = msg.person
                    p != null && !isSelfPerson(p, selfUser)
                }
                return allStyled.mapNotNull { msg ->
                    val body = msg.text?.toString()?.trim().orEmpty()
                    if (body.isBlank() || isSystemSummaryText(contactSender, body)) {
                        return@mapNotNull null
                    }
                    val p = msg.person
                    val isFromMe = when {
                        p != null -> isSelfPerson(p, selfUser)
                        hasAnyRemotePerson -> true // Android MessagingStyle uses null Person for local user
                        else -> false
                    }
                    ThreadMessage(
                        isFromMe = isFromMe,
                        text = body,
                        timestampMs = if (msg.timestamp > 0L) msg.timestamp else postTime,
                    )
                }
            }
        }

        // Fallback: InboxStyle text lines if MessagingStyle isn't attached
        val textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
        if (!textLines.isNullOrEmpty()) {
            val parsedLines = textLines.mapIndexedNotNull { idx, cs ->
                val rawLine = cs?.toString()?.trim().orEmpty()
                if (rawLine.isBlank() || isSystemSummaryText(contactSender, rawLine)) {
                    return@mapIndexedNotNull null
                }
                val colonIdx = rawLine.indexOf(':')
                if (colonIdx in 1..28) {
                    val prefix = rawLine.substring(0, colonIdx).trim()
                    val body = rawLine.substring(colonIdx + 1).trim()
                    if (body.isBlank()) return@mapIndexedNotNull null
                    val isFromMe = prefix.lowercase() in SELF_LABEL_SET
                    ThreadMessage(
                        isFromMe = isFromMe,
                        text = body,
                        timestampMs = postTime - ((textLines.size - 1 - idx) * 100L),
                    )
                } else {
                    ThreadMessage(
                        isFromMe = false,
                        text = rawLine,
                        timestampMs = postTime - ((textLines.size - 1 - idx) * 100L),
                    )
                }
            }
            if (parsedLines.isNotEmpty()) return parsedLines
        }

        return listOf(
            ThreadMessage(
                isFromMe = false,
                text = fallbackText,
                timestampMs = postTime,
            )
        )
    }

    private fun isSelfPerson(person: Person, selfUser: Person?): Boolean {
        val personName = person.name?.toString()?.trim().orEmpty()
        if (personName.lowercase() in SELF_LABEL_SET) return true
        if (selfUser != null) {
            if (!person.key.isNullOrBlank() && person.key == selfUser.key) return true
            val selfName = selfUser.name?.toString()?.trim().orEmpty()
            if (personName.isNotEmpty() && personName.equals(selfName, ignoreCase = true)) {
                return true
            }
        }
        return false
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
