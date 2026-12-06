package com.example.ui

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AiTone
import com.example.data.AppLanguage
import com.example.data.GenderOption
import com.example.data.InviteCode
import com.example.data.InviteStatus
import com.example.ui.components.GenderSelectorCards
import com.example.ui.components.LanguageSelectorRow
import com.example.ui.components.PersonaAvatar
import com.example.ui.components.ToneSelectorRow
import com.example.ui.theme.ErrorCoral
import com.example.ui.theme.SuccessMint

@Composable
fun InviteCodesScreen(
    viewModel: DenChatViewModel,
    onCodeCopied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val codesState by viewModel.inviteCodesState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var recipientLabel by remember { mutableStateOf("") }
    var customCode by remember { mutableStateOf("") }
    var targetGender by remember { mutableStateOf(GenderOption.FEMALE) }
    var aiCompanionGender by remember { mutableStateOf(GenderOption.MALE) }
    var aiTone by remember { mutableStateOf(AiTone.WARM) }
    var language by remember { mutableStateOf(AppLanguage.MIX) }
    var allowCustomGender by remember { mutableStateOf(true) }
    var maxUses by remember { mutableLongStateOf(1L) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 640.dp)
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "Tengeneza Code ya Mwaliko",
                    style = MaterialTheme.typography.headlineSmall,
                )
                Text(
                    text = "Unda code yenye muhusika (mfano Mwanamke au Mwanaume) kisha umtumie mtu aweze kui-apply kwenye simu yake.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        OutlinedTextField(
                            value = recipientLabel,
                            onValueChange = { recipientLabel = it },
                            label = { Text("Jina la Mpokeaji (mfano: Asha)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("code_recipient_input"),
                        )

                        OutlinedTextField(
                            value = customCode,
                            onValueChange = { customCode = it.uppercase() },
                            label = { Text("Code Maalum (Hiari — acha wazi ijiunde)") },
                            placeholder = { Text("DEN-ASHA-01") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Text("Muhusika wa Mtumiaji (Gender ya Mpokeaji)", style = MaterialTheme.typography.labelLarge)
                        GenderSelectorCards(selected = targetGender, onSelect = { targetGender = it })

                        Text("Sauti / Muhusika wa AI", style = MaterialTheme.typography.labelLarge)
                        GenderSelectorCards(selected = aiCompanionGender, onSelect = { aiCompanionGender = it })

                        Text("Mtindo wa AI", style = MaterialTheme.typography.labelLarge)
                        ToneSelectorRow(selected = aiTone, onSelect = { aiTone = it })

                        Text("Lugha", style = MaterialTheme.typography.labelLarge)
                        LanguageSelectorRow(selected = language, onSelect = { language = it })

                        Text("Idadi ya Matumizi (Max Uses)", style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1L, 3L, 5L, 10L).forEach { count ->
                                FilterChip(
                                    selected = maxUses == count,
                                    onClick = { maxUses = count },
                                    label = { Text("$count") },
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Mruhusu abadili jinsia mwenyewe",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                Text(
                                    text = "Akizimwa, atatumia muhusika uliyemchagulia tu.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = allowCustomGender,
                                onCheckedChange = { allowCustomGender = it },
                            )
                        }

                        Button(
                            onClick = {
                                viewModel.generateInviteCode(
                                    customCode = customCode.ifBlank { null },
                                    recipientLabel = recipientLabel,
                                    targetGender = targetGender,
                                    aiCompanionGender = aiCompanionGender,
                                    aiTone = aiTone,
                                    language = language,
                                    allowCustomGender = allowCustomGender,
                                    maxUses = maxUses,
                                    onGenerated = {
                                        recipientLabel = ""
                                        customCode = ""
                                    },
                                )
                            },
                            enabled = !isBusy,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("generate_code_button"),
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Tengeneza Code", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Code Zilizotengenezwa",
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }

        when (val state = codesState) {
            is UiState.Loading -> {
                item {
                    CircularProgressIndicator(modifier = Modifier.padding(24.dp))
                }
            }
            is UiState.Error -> {
                item {
                    Text(
                        text = state.message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            is UiState.Success -> {
                if (state.data.isEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .padding(horizontal = 16.dp),
                        ) {
                            Text(
                                text = "Bado hujatengeneza code. Tengeneza hapo juu kisha umshirikishe rafiki au mwingine!",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(18.dp),
                            )
                        }
                    }
                } else {
                    items(state.data, key = { it.code }) { invite ->
                        InviteCodeCard(
                            invite = invite,
                            onCopy = {
                                clipboard.setText(AnnotatedString(invite.code))
                                onCodeCopied("Code '${invite.code}' imenakiliwa!")
                            },
                            onShare = {
                                val shareMessage =
                                    "Karibu DEN CHAT! Tumia code hii kwenye simu yako kuwasha AI inayojibu kulingana na muhusika (${invite.resolvedTargetGender().swLabel}): ${invite.code}"
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    action = Intent.ACTION_SEND
                                    putExtra(Intent.EXTRA_TEXT, shareMessage)
                                    type = "text/plain"
                                }
                                context.startActivity(Intent.createChooser(sendIntent, "Tuma Code ya DEN CHAT"))
                            },
                            onToggleStatus = { viewModel.toggleInviteStatus(invite) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 640.dp)
                                .padding(horizontal = 16.dp),
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun InviteCodeCard(
    invite: InviteCode,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onToggleStatus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = invite.resolvedStatus()
    val statusColor = when (status) {
        InviteStatus.ACTIVE -> SuccessMint
        InviteStatus.REDEEMED -> MaterialTheme.colorScheme.primary
        InviteStatus.REVOKED -> ErrorCoral
    }

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PersonaAvatar(gender = invite.resolvedTargetGender(), size = 40.dp)
                    Column {
                        Text(
                            text = invite.code,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = MaterialTheme.typography.labelSmall.fontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "${invite.recipientLabel} • ${invite.resolvedTargetGender().swLabel}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Surface(
                    color = statusColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = "${status.label} (${invite.usedCount}/${invite.maxUses})",
                        style = MaterialTheme.typography.labelSmall,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "AI: ${invite.resolvedAiGender().swLabel} • ${invite.resolvedTone().swLabel}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onCopy) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(id = R.string.cd_copy_code),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = onShare) {
                        Icon(
                            imageVector = Icons.Rounded.Share,
                            contentDescription = stringResource(id = R.string.cd_share_code),
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    if (status != InviteStatus.REDEEMED) {
                        IconButton(onClick = onToggleStatus) {
                            Icon(
                                imageVector = if (status == InviteStatus.ACTIVE) {
                                    Icons.Rounded.Block
                                } else {
                                    Icons.Rounded.CheckCircle
                                },
                                contentDescription = if (status == InviteStatus.ACTIVE) "Funga Code" else "Washa Code",
                                tint = if (status == InviteStatus.ACTIVE) ErrorCoral else SuccessMint,
                            )
                        }
                    }
                }
            }
        }
    }
}
