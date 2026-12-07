package com.example.ui.components

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.People
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.example.autoreply.AutoReplyPreferences
import com.example.autoreply.AutoReplySettings
import com.example.autoreply.ObservedSender
import com.example.autoreply.ReplyAudienceMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutoReplyAudienceCard(
    settings: AutoReplySettings,
    observedSenders: List<ObservedSender>,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var senderDraft by remember { mutableStateOf("") }

    val isWhitelistMode = settings.audienceMode == ReplyAudienceMode.ONLY_SELECTED
    val activeList = if (isWhitelistMode) settings.allowedSenders else settings.blockedSenders

    fun addSenderToActiveMode(rawName: String) {
        val clean = rawName.trim()
        if (clean.isEmpty()) return
        if (isWhitelistMode) {
            AutoReplyPreferences.addAllowedSender(context, clean)
            onShowMessage("$clean ameongezwa kwenye orodha ya wanaojibiwa.")
        } else {
            AutoReplyPreferences.addBlockedSender(context, clean)
            onShowMessage("$clean ameongezwa kwenye orodha ya wasiojibiwa.")
        }
    }

    val contactPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickContact()
    ) { uri: Uri? ->
        if (uri != null) {
            val pickedName = resolvePickedContactName(context, uri)
            if (!pickedName.isNullOrBlank()) {
                addSenderToActiveMode(pickedName)
            } else {
                onShowMessage("Imeshindikana kusoma jina la contact. Liandike hapo chini.")
            }
        }
    }

    Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier.fillMaxWidth(),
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
                    imageVector = Icons.Rounded.People,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column {
                    Text(
                        text = "Chagua Watu wa Kujibu",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = settings.audienceMode.swDesc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ReplyAudienceMode.entries.forEach { mode ->
                    val selected = settings.audienceMode == mode
                    val icon = when (mode) {
                        ReplyAudienceMode.ALL -> Icons.Rounded.People
                        ReplyAudienceMode.ONLY_SELECTED -> Icons.Rounded.VerifiedUser
                        ReplyAudienceMode.EXCEPT_BLOCKED -> Icons.Rounded.Block
                    }
                    FilterChip(
                        selected = selected,
                        onClick = {
                            AutoReplyPreferences.updateSettings(context) {
                                it.copy(audienceMode = mode)
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        label = { Text(mode.swLabel) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (mode == ReplyAudienceMode.EXCEPT_BLOCKED) {
                                MaterialTheme.colorScheme.errorContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                        ),
                        modifier = Modifier.testTag("audience_mode_${mode.name.lowercase()}"),
                    )
                }
            }

            AnimatedVisibility(visible = settings.audienceMode != ReplyAudienceMode.ALL) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = senderDraft,
                            onValueChange = { senderDraft = it },
                            label = {
                                Text(
                                    if (isWhitelistMode) "Jina au namba ya kujibu" else "Jina au namba ya kuzuia"
                                )
                            },
                            placeholder = { Text("Mf. My Love, Reggy, 0762...") },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    if (senderDraft.isNotBlank()) {
                                        addSenderToActiveMode(senderDraft)
                                        senderDraft = ""
                                    }
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("audience_sender_input"),
                        )

                        Button(
                            onClick = {
                                addSenderToActiveMode(senderDraft)
                                senderDraft = ""
                            },
                            enabled = senderDraft.isNotBlank(),
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("add_audience_sender_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PersonAdd,
                                contentDescription = "Ongeza mtu",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            try {
                                contactPickerLauncher.launch(null)
                            } catch (_: Exception) {
                                onShowMessage("Imeshindikana kufungua Contacts. Andika jina hapo juu.")
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("pick_contact_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Contacts,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Chagua Kutoka Kwenye Simu (Contacts)")
                    }

                    // Active Selected / Blocked List
                    Text(
                        text = if (isWhitelistMode) {
                            "Watu Wanaojibiwa (${activeList.size})"
                        } else {
                            "Watu Waliokatazwa Kujibiwa (${activeList.size})"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isWhitelistMode) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                    )

                    if (activeList.isEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (isWhitelistMode) {
                                    "Bado hujaongeza mtu yeyote. AI hatajibu mtu yeyote mpaka uongeze angalau jina moja."
                                } else {
                                    "Bado hujaongeza mtu wa kumzuia. AI atajibu wote mpaka utakapoongeza majina."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    } else {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            activeList.forEach { name ->
                                InputChip(
                                    selected = true,
                                    onClick = {
                                        if (isWhitelistMode) {
                                            AutoReplyPreferences.removeAllowedSender(context, name)
                                        } else {
                                            AutoReplyPreferences.removeBlockedSender(context, name)
                                        }
                                    },
                                    label = { Text(name) },
                                    trailingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Ondoa $name",
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    colors = InputChipDefaults.inputChipColors(
                                        selectedContainerColor = if (isWhitelistMode) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.errorContainer
                                        },
                                    ),
                                )
                            }
                        }
                    }

                    // Quick pick from recent WhatsApp / SMS senders
                    if (observedSenders.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Text(
                            text = "Watu Walioonekana Hivi Karibuni (Gusa Kuchagua)",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            observedSenders.forEach { observed ->
                                val alreadyAdded = activeList.any {
                                    AutoReplyPreferences.senderMatches(it, observed.name)
                                }
                                FilterChip(
                                    selected = alreadyAdded,
                                    onClick = {
                                        if (alreadyAdded) {
                                            if (isWhitelistMode) {
                                                AutoReplyPreferences.removeAllowedSender(context, observed.name)
                                            } else {
                                                AutoReplyPreferences.removeBlockedSender(context, observed.name)
                                            }
                                        } else {
                                            addSenderToActiveMode(observed.name)
                                        }
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = if (alreadyAdded) Icons.Rounded.Check else Icons.Rounded.Add,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = {
                                        Text("${observed.name} • ${observed.channel}")
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolvePickedContactName(context: Context, contactUri: Uri): String? {
    return try {
        context.contentResolver.query(
            contactUri,
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME),
            null,
            null,
            null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                if (idx >= 0) cursor.getString(idx)?.trim() else null
            } else {
                null
            }
        }
    } catch (_: SecurityException) {
        null
    } catch (_: Exception) {
        null
    }
}
