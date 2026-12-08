package com.example.autoreply

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.os.BundleCompat
import com.example.data.DenChatAiService
import com.example.data.EmojiMirrorHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

class DenChatNotificationListenerService : NotificationListenerService() {

    companion object {
        private const val TAG = "DenChatAutoReply"
        private const val MAX_MEDIA_DIMENSION_PX = 512
        private val SELF_LABEL_SET = setOf("you", "me", "wewe", "mimi")
    }

    private data class ExtractedMessage(
        val threadMessage: ThreadMessage,
        val mediaUri: Uri? = null,
        val mediaMimeType: String? = null,
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val aiService by lazy { DenChatAiService() }
    private val replyMutex = Mutex()
    private val lastReplyBySender = ConcurrentHashMap<String, Long>()
    private val lastProcessedByThread = ConcurrentHashMap<String, Pair<String, Long>>()
    private val processedMessageFingerprints = ConcurrentHashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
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
        if (!settings.masterEnabled || AutoReplyPreferences.isAccessRevoked(this)) return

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

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val hasStyleMedia = style?.messages?.any { it.dataUri != null } == true

        if (sender.isBlank() || (fallbackText.isBlank() && !hasStyleMedia)) return
        if (fallbackText.isNotBlank() && isSystemSummaryText(sender, fallbackText)) return

        val isGroupConversation = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        } else {
            false
        }
        val looksLikeGroupTitle = channelLabel == "WhatsApp" && sender.contains(":")
        if (settings.ignoreGroups && (isGroupConversation || looksLikeGroupTitle)) {
            return
        }

        // Record sender so user can easily allow/block them with one tap inside AutoReplyScreen
        AutoReplyPreferences.recordObservedSender(this, sender, channelLabel)

        val threadKey = "${sbn.packageName}|$sender"
        val extractedFromNotif = extractThreadMessagesFromNotification(
            style = style,
            extras = extras,
            contactSender = sender,
            fallbackText = fallbackText.ifBlank { "[Sticker / Picha]" },
            postTime = sbn.postTime,
        )

        // Merge observed messages (including user's own typed messages visible in MessagingStyle)
        val mergedThread = AutoReplyPreferences.mergeThreadMessages(
            context = this,
            threadKey = threadKey,
            incomingMessages = extractedFromNotif.map { it.threadMessage },
        )

        // If the newest message in the notification was sent by the user himself, never auto-reply to self!
        val latestExtracted = extractedFromNotif.lastOrNull()
        if (latestExtracted != null && latestExtracted.threadMessage.isFromMe) {
            return
        }

        if (!AutoReplyPreferences.shouldReplyToSender(settings, sender)) {
            Log.d(TAG, "Skipping auto-reply for $sender due to audience filter (${settings.audienceMode}).")
            return
        }

        val messageText = latestExtracted?.threadMessage?.text
            ?: fallbackText.ifBlank { "[Sticker / Picha]" }

        val replyAction = findReplyAction(notification) ?: return
        val remoteInputs = replyAction.remoteInputs ?: return
        if (remoteInputs.isEmpty()) return

        val now = System.currentTimeMillis()
        val mediaUriKey = latestExtracted?.mediaUri?.toString().orEmpty()
        val msgTimestamp = latestExtracted?.threadMessage?.timestampMs ?: 0L
        val fingerprint = "$threadKey|$messageText|$mediaUriKey|$msgTimestamp"
        if (processedMessageFingerprints.putIfAbsent(fingerprint, now) != null) return
        if (processedMessageFingerprints.size > 150) {
            val cutoff = now - 5 * 60_000L
            processedMessageFingerprints.entries.removeIf { it.value < cutoff }
        }

        val lastHandled = lastProcessedByThread[threadKey]
        if (lastHandled != null && lastHandled.first == messageText && (now - lastHandled.second) < 20_000L) {
            return
        }

        val cooldownMs = settings.cooldownSeconds * 1000L
        val previousReply = lastReplyBySender[threadKey]
        if (previousReply != null && now - previousReply < cooldownMs) {
            return
        }
        lastReplyBySender[threadKey] = now
        lastProcessedByThread[threadKey] = messageText to now

        val profile = AutoReplyPreferences.loadActiveProfile(this)
        val isStickerOrMedia = latestExtracted?.mediaUri != null ||
            EmojiMirrorHelper.isStickerPlaceholderText(messageText)

        // Extract picture/sticker Bitmap synchronously while notification is active
        val mediaBitmap = extractNotificationMediaBitmap(
            extras = extras,
            mediaUri = latestExtracted?.mediaUri,
            mediaMimeType = latestExtracted?.mediaMimeType,
        )

        val logIncomingLabel = if (mediaBitmap != null && EmojiMirrorHelper.isStickerPlaceholderText(messageText)) {
            "💟 Sticker (ilifunguliwa)"
        } else {
            messageText
        }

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
            replyMutex.withLock {
                try {
                    val aiReply = aiService.generateQuickAutoReply(
                        profile = profile,
                        channelLabel = channelLabel,
                        senderName = sender,
                        conversationHistory = historyTurns,
                        latestIncomingMessage = messageText,
                        extraRule = settings.customRule,
                        mediaBitmap = mediaBitmap,
                        isStickerOrMedia = isStickerOrMedia,
                    )
                    if (aiReply.isBlank()) {
                        AutoReplyPreferences.appendLog(
                            this@DenChatNotificationListenerService,
                            AutoReplyLogEntry(
                                id = UUID.randomUUID().toString(),
                                channel = channelLabel,
                                sender = sender,
                                incomingText = logIncomingLabel,
                                replyText = "",
                                success = false,
                                errorNote = "AI hakurudisha jibu.",
                            )
                        )
                        return@withLock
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
                            incomingText = logIncomingLabel,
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
                            incomingText = logIncomingLabel,
                            replyText = "",
                            success = false,
                            errorNote = e.localizedMessage ?: "Imeshindikana kutuma jibu.",
                        )
                    )
                }
            }
        }
    }

    private fun extractNotificationMediaBitmap(
        extras: Bundle,
        mediaUri: Uri?,
        mediaMimeType: String?,
    ): Bitmap? {
        if (mediaUri != null && (mediaMimeType == null || mediaMimeType.startsWith("image/"))) {
            decodeScaledBitmapFromUri(mediaUri)?.let { return it }
        }
        val extraPicture = BundleCompat.getParcelable(extras, Notification.EXTRA_PICTURE, Bitmap::class.java)
        if (extraPicture != null) {
            return scaleDownBitmap(extraPicture)
        }
        return null
    }

    private fun decodeScaledBitmapFromUri(uri: Uri): Bitmap? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val source = ImageDecoder.createSource(contentResolver, uri)
                ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val width = info.size.width
                    val height = info.size.height
                    val longest = max(width, height)
                    if (longest > MAX_MEDIA_DIMENSION_PX) {
                        val scale = MAX_MEDIA_DIMENSION_PX.toFloat() / longest.toFloat()
                        decoder.setTargetSize(
                            (width * scale).roundToInt().coerceAtLeast(1),
                            (height * scale).roundToInt().coerceAtLeast(1),
                        )
                    }
                }
            } else {
                contentResolver.openInputStream(uri)?.use { stream ->
                    BitmapFactory.decodeStream(stream)?.let { scaleDownBitmap(it) }
                }
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "No URI permission to open notification sticker/media: $uri", se)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode notification sticker/media URI: $uri", e)
            null
        }
    }

    private fun scaleDownBitmap(bitmap: Bitmap): Bitmap {
        val longest = max(bitmap.width, bitmap.height)
        if (longest <= MAX_MEDIA_DIMENSION_PX) return bitmap
        val scale = MAX_MEDIA_DIMENSION_PX.toFloat() / longest.toFloat()
        val w = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val h = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private fun extractThreadMessagesFromNotification(
        style: NotificationCompat.MessagingStyle?,
        extras: Bundle,
        contactSender: String,
        fallbackText: String,
        postTime: Long,
    ): List<ExtractedMessage> {
        if (style != null) {
            val allStyled = (style.historicMessages + style.messages)
                .filter { !it.text.isNullOrBlank() || it.dataUri != null }
                .sortedBy { it.timestamp }

            if (allStyled.isNotEmpty()) {
                val selfUser = style.user
                val hasAnyRemotePerson = allStyled.any { msg ->
                    val p = msg.person
                    p != null && !isSelfPerson(p, selfUser)
                }
                return allStyled.mapNotNull { msg ->
                    val rawText = msg.text?.toString()?.trim().orEmpty()
                    val body = when {
                        rawText.isNotEmpty() -> rawText
                        msg.dataUri != null -> "[Sticker / Picha]"
                        else -> ""
                    }
                    if (body.isBlank() || isSystemSummaryText(contactSender, body)) {
                        return@mapNotNull null
                    }
                    val p = msg.person
                    val isFromMe = when {
                        p != null -> isSelfPerson(p, selfUser)
                        hasAnyRemotePerson -> true // Android MessagingStyle uses null Person for local user
                        else -> false
                    }
                    ExtractedMessage(
                        threadMessage = ThreadMessage(
                            isFromMe = isFromMe,
                            text = body,
                            timestampMs = if (msg.timestamp > 0L) msg.timestamp else postTime,
                        ),
                        mediaUri = msg.dataUri,
                        mediaMimeType = msg.dataMimeType,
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
                    ExtractedMessage(
                        threadMessage = ThreadMessage(
                            isFromMe = isFromMe,
                            text = body,
                            timestampMs = postTime - ((textLines.size - 1 - idx) * 100L),
                        )
                    )
                } else {
                    ExtractedMessage(
                        threadMessage = ThreadMessage(
                            isFromMe = false,
                            text = rawLine,
                            timestampMs = postTime - ((textLines.size - 1 - idx) * 100L),
                        )
                    )
                }
            }
            if (parsedLines.isNotEmpty()) return parsedLines
        }

        return listOf(
            ExtractedMessage(
                threadMessage = ThreadMessage(
                    isFromMe = false,
                    text = fallbackText,
                    timestampMs = postTime,
                )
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
            (lowerSender == "whatsapp" && lowerMsg.contains("messages from")) ||
            lowerMsg.contains("missed voice call") ||
            lowerMsg.contains("missed video call") ||
            lowerMsg.contains("simu iliyokosa") ||
            lowerMsg.contains("waiting for this message") ||
            lowerMsg.contains("this message was deleted") ||
            lowerMsg.contains("ujumbe huu ulifutwa")
    }
}
