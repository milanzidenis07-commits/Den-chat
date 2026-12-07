package com.example.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.GroupOff
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.autoreply.AutoReplyLogEntry
import com.example.autoreply.AutoReplyPreferences
import com.example.autoreply.AutoReplySettings
import com.example.autoreply.ReplyAudienceMode
import com.example.data.UserProfile
import com.example.ui.components.AutoReplyAudienceCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoReplyScreen(
    profile: UserProfile,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val settings by AutoReplyPreferences.observeSettings(context)
        .collectAsStateWithLifecycle(initialValue = AutoReplyPreferences.readSettings(context))
    val logs by AutoReplyPreferences.observeLogs(context)
        .collectAsStateWithLifecycle(initialValue = AutoReplyPreferences.readLogs(context))
    val observedSenders by AutoReplyPreferences.observeObservedSenders(context)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var hasListenerAccess by remember {
        mutableStateOf(AutoReplyPreferences.isNotificationListenerEnabled(context))
    }
    var ruleDraft by remember(settings.customRule) { mutableStateOf(settings.customRule) }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasListenerAccess = AutoReplyPreferences.isNotificationListenerEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.NotificationsActive,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
                Column {
                    Text(
                        text = "Auto-Reply: WhatsApp & SMS",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = "Inaendeleza story kama binadamu kwa kusoma jumbe zilizopita (pamoja na zako) kwa mtindo wa ${profile.resolvedTone().swLabel}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Step 1: Android Notification Access Connection Card
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (hasListenerAccess) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                ),
                colors = CardDefaults.cardColors(
                    containerColor = if (hasListenerAccess) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = if (hasListenerAccess) {
                                Icons.Rounded.CheckCircle
                            } else {
                                Icons.Rounded.WarningAmber
                            },
                            contentDescription = null,
                            tint = if (hasListenerAccess) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                        )
                        Text(
                            text = if (hasListenerAccess) {
                                "Ruhusa ya Notification Imewashwa"
                            } else {
                                "Hatua ya 1: Ruhusu Notification Access"
                            },
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    Text(
                        text = if (hasListenerAccess) {
                            "DEN CHAT imeunganishwa na Notification za simu. Washa swichi ya Auto-Reply hapo chini ili ianze kujibu WhatsApp na SMS yenyewe."
                        } else {
                            "1. Bonyeza 'Fungua Settings za Simu' hapo chini.\n" +
                                "2. Chagua DEN CHAT kisha washa 'Allow notification access'.\n" +
                                "3. Kama imefungwa rangi ya kijivu (Restricted setting), bonyeza 'App Info' > nukta 3 juu kulia > 'Allow restricted settings', kisha rudi uiwashe."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Button(
                            onClick = { AutoReplyPreferences.openNotificationListenerSettings(context) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("open_notification_settings_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (hasListenerAccess) "Settings za Notification" else "Fungua Settings za Simu",
                            )
                        }

                        if (!hasListenerAccess) {
                            OutlinedButton(
                                onClick = {
                                    val appInfoIntent = Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", context.packageName, null)
                                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(appInfoIntent)
                                },
                                modifier = Modifier.testTag("open_app_info_button"),
                            ) {
                                Text("App Info")
                            }
                        }
                    }
                }
            }

            // Step 2: Master & Channel Toggles
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AutoReplyToggleRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Washa Auto-Reply Kiotomatiki",
                        subtitle = if (hasListenerAccess) {
                            "AI atajibu ujumbe unaoingia papo hapo."
                        } else {
                            "Washa pia ruhusa ya Notification Access hapo juu."
                        },
                        checked = settings.masterEnabled,
                        onCheckedChange = { enabled ->
                            AutoReplyPreferences.updateSettings(context) {
                                it.copy(masterEnabled = enabled)
                            }
                            if (enabled && !hasListenerAccess) {
                                onShowMessage("Kumbuka kuwasha DEN CHAT kwenye Notification Settings.")
                            }
                        },
                        testTag = "autoreply_master_switch",
                    )

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    AutoReplyToggleRow(
                        icon = Icons.Rounded.Forum,
                        title = "WhatsApp & WhatsApp Business",
                        subtitle = "Jibu chat zinazoingia kutoka WhatsApp moja kwa moja.",
                        checked = settings.whatsappEnabled,
                        onCheckedChange = { enabled ->
                            AutoReplyPreferences.updateSettings(context) {
                                it.copy(whatsappEnabled = enabled)
                            }
                        },
                        testTag = "autoreply_whatsapp_switch",
                    )

                    AutoReplyToggleRow(
                        icon = Icons.Rounded.Sms,
                        title = "SMS / Ujumbe wa Kawaida",
                        subtitle = "Jibu SMS zinazoingia kwenye Messages / SMS app.",
                        checked = settings.smsEnabled,
                        onCheckedChange = { enabled ->
                            AutoReplyPreferences.updateSettings(context) {
                                it.copy(smsEnabled = enabled)
                            }
                        },
                        testTag = "autoreply_sms_switch",
                    )

                    AutoReplyToggleRow(
                        icon = Icons.Rounded.GroupOff,
                        title = "Puuza Magroup (Ignore Groups)",
                        subtitle = "Jibu message za mtu binafsi pekee, usijibu kwenye magroup.",
                        checked = settings.ignoreGroups,
                        onCheckedChange = { enabled ->
                            AutoReplyPreferences.updateSettings(context) {
                                it.copy(ignoreGroups = enabled)
                            }
                        },
                        testTag = "autoreply_ignore_groups_switch",
                    )
                }
            }

            // Step 2b: Choose Who AI Replies To / Ignores
            AutoReplyAudienceCard(
                settings = settings,
                observedSenders = observedSenders,
                onShowMessage = onShowMessage,
            )

            // Step 3: Cooldown & Custom Auto-Reply Rule
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = "Muda wa Kusubiri Kati ya Majibu (Cooldown)",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Zuia kujibu mtu yuleyule mfululizo ndani ya sekunde chache.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(5, 10, 15, 30).forEach { sec ->
                            FilterChip(
                                selected = settings.cooldownSeconds == sec,
                                onClick = {
                                    AutoReplyPreferences.updateSettings(context) {
                                        it.copy(cooldownSeconds = sec)
                                    }
                                },
                                label = { Text("${sec}s") },
                            )
                        }
                    }

                    OutlinedTextField(
                        value = ruleDraft,
                        onValueChange = { ruleDraft = it },
                        label = { Text("Maagizo ya Auto-Reply (Hiari)") },
                        placeholder = {
                            Text("Mfano: Waambie nipo kwenye kikao, nitawapigia baadaye.")
                        },
                        minLines = 2,
                        maxLines = 4,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("autoreply_custom_rule_input"),
                    )

                    Button(
                        onClick = {
                            AutoReplyPreferences.updateSettings(context) {
                                it.copy(customRule = ruleDraft.trim())
                            }
                            onShowMessage("Maagizo ya Auto-Reply yamehifadhiwa!")
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("save_autoreply_rule_button"),
                    ) {
                        Text("Hifadhi Maagizo ya Auto-Reply")
                    }
                }
            }

            // Recent Auto-Reply Activity Log
            Card(
                shape = MaterialTheme.shapes.large,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MarkChatUnread,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                            Text(
                                text = "Majibu ya Hivi Karibuni (${logs.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        if (logs.isNotEmpty()) {
                            IconButton(
                                onClick = { AutoReplyPreferences.clearLogs(context) },
                                modifier = Modifier.testTag("clear_autoreply_logs_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Futa historia ya Auto-Reply",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (logs.isEmpty()) {
                        Text(
                            text = "Bado hakuna ujumbe wa WhatsApp au SMS uliojibiwa. Washa Notification Access na Master Switch hapo juu kisha subiri ujumbe uingie.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        logs.forEach { entry ->
                            AutoReplyLogCard(
                                entry = entry,
                                settings = settings,
                                onToggleSenderRule = { sender ->
                                    if (settings.audienceMode == ReplyAudienceMode.ONLY_SELECTED) {
                                        val isAllowed = settings.allowedSenders.any {
                                            AutoReplyPreferences.senderMatches(it, sender)
                                        }
                                        if (isAllowed) {
                                            AutoReplyPreferences.removeAllowedSender(context, sender)
                                            onShowMessage("$sender ameondolewa kwenye orodha ya kujibiwa.")
                                        } else {
                                            AutoReplyPreferences.addAllowedSender(context, sender)
                                            onShowMessage("$sender ataendelea kujibiwa na AI.")
                                        }
                                    } else {
                                        val isBlocked = settings.blockedSenders.any {
                                            AutoReplyPreferences.senderMatches(it, sender)
                                        }
                                        if (isBlocked) {
                                            AutoReplyPreferences.removeBlockedSender(context, sender)
                                            onShowMessage("$sender ameruhusiwa kujibiwa tena.")
                                        } else {
                                            if (settings.audienceMode == ReplyAudienceMode.ALL) {
                                                AutoReplyPreferences.updateSettings(context) {
                                                    it.copy(audienceMode = ReplyAudienceMode.EXCEPT_BLOCKED)
                                                }
                                            }
                                            AutoReplyPreferences.addBlockedSender(context, sender)
                                            onShowMessage("$sender hatajibiwa na AI tena.")
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun AutoReplyToggleRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag),
        )
    }
}

@Composable
private fun AutoReplyLogCard(
    entry: AutoReplyLogEntry,
    settings: AutoReplySettings,
    onToggleSenderRule: (String) -> Unit,
) {
    val timeLabel = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    val isWhitelist = settings.audienceMode == ReplyAudienceMode.ONLY_SELECTED
    val isInRuleList = if (isWhitelist) {
        settings.allowedSenders.any { AutoReplyPreferences.senderMatches(it, entry.sender) }
    } else {
        settings.blockedSenders.any { AutoReplyPreferences.senderMatches(it, entry.sender) }
    }
    val actionLabel = when {
        isWhitelist && isInRuleList -> "Anajibiwa ✓"
        isWhitelist -> "Ruhusu"
        isInRuleList -> "Amezuiwa"
        else -> "Usijibu"
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(
            width = 1.dp,
            color = if (entry.success) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                MaterialTheme.colorScheme.error.copy(alpha = 0.5f)
            }
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(50),
                    ) {
                        Text(
                            text = entry.channel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    Text(
                        text = entry.sender,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (entry.sender.isNotBlank()) {
                        Surface(
                            onClick = { onToggleSenderRule(entry.sender) },
                            shape = RoundedCornerShape(50),
                            color = if (!isWhitelist && isInRuleList) {
                                MaterialTheme.colorScheme.errorContainer
                            } else if (isWhitelist && isInRuleList) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.testTag("log_toggle_sender_${entry.id}"),
                        ) {
                            Text(
                                text = actionLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!isWhitelist && isInRuleList) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else if (isWhitelist && isInRuleList) {
                                    MaterialTheme.colorScheme.onSecondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                text = "Aliandika: \"${entry.incomingText}\"",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (entry.success) {
                Text(
                    text = "DEN AI alijibu: \"${entry.replyText}\"",
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.secondary,
                )
            } else {
                Text(
                    text = "Hitilafu: ${entry.errorNote}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}
