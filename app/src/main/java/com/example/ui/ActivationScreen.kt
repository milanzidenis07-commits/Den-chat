package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AiTone
import com.example.data.AppLanguage
import com.example.data.GenderOption
import com.example.ui.components.GenderSelectorCards
import com.example.ui.components.LanguageSelectorRow
import com.example.ui.components.PersonaAvatar
import com.example.ui.components.ToneSelectorRow

@Composable
fun ActivationScreen(
    viewModel: DenChatViewModel,
    onSignOutClick: () -> Unit,
    profileExists: Boolean = false,
) {
    val codeLookupState by viewModel.codeLookupState.collectAsStateWithLifecycle()
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()

    // Owners can jump straight into Owner Setup or test an invite code; recipients redeem a code.
    var useOwnerQuickSetup by remember(viewModel.isVerifiedOwner) {
        mutableStateOf(viewModel.isVerifiedOwner)
    }

    var codeInput by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf(viewModel.userDisplayNameHint.ifBlank { "" }) }
    var userGender by remember {
        mutableStateOf(if (viewModel.isVerifiedOwner) GenderOption.MALE else GenderOption.FEMALE)
    }
    var aiGender by remember {
        mutableStateOf(if (viewModel.isVerifiedOwner) GenderOption.FEMALE else GenderOption.MALE)
    }
    var aiTone by remember { mutableStateOf(AiTone.WARM) }
    var language by remember { mutableStateOf(AppLanguage.MIX) }
    var customNote by remember { mutableStateOf("") }

    // Apply preset persona values as soon as a valid invite code is found
    LaunchedEffect(codeLookupState) {
        val found = (codeLookupState as? CodeLookupState.Found)?.inviteCode
        if (found != null) {
            userGender = found.resolvedTargetGender()
            aiGender = found.resolvedAiGender()
            aiTone = found.resolvedTone()
            language = found.resolvedLanguage()
            if (displayName.isBlank() && found.recipientLabel.isNotBlank()) {
                displayName = found.recipientLabel
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.surface,
                    )
                )
            )
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp)
                .widthIn(max = 580.dp)
                .align(Alignment.TopCenter),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "DEN CHAT",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = if (viewModel.isVerifiedOwner) {
                            "Usanidi wa Mmiliki (Owner)"
                        } else {
                            "Washa DEN CHAT kwa Code"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = onSignOutClick,
                    modifier = Modifier.testTag("activation_sign_out_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Logout,
                        contentDescription = stringResource(id = R.string.cd_sign_out),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (statusBanner != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = statusBanner.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            if (viewModel.isVerifiedOwner) {
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = useOwnerQuickSetup,
                        onClick = { useOwnerQuickSetup = true },
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    ) {
                        Text("Owner Setup")
                    }
                    SegmentedButton(
                        selected = !useOwnerQuickSetup,
                        onClick = { useOwnerQuickSetup = false },
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    ) {
                        Text("Tumia Code")
                    }
                }
            }

            if (useOwnerQuickSetup && viewModel.isVerifiedOwner) {
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Weka Muhusika Wako wa Mwanzo",
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }
                        Text(
                            text = "Chagua jinsia yako na mtindo wa AI. Baada ya hapo utaweza pia kutengeneza code za mialiko kwa ajili ya watu wengine (mfano mwanamke au mwanaume).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedTextField(
                            value = displayName,
                            onValueChange = { displayName = it },
                            label = { Text("Jina lako (Nickname)") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("owner_display_name_input"),
                        )

                        Text("Wewe ni nani? (User Gender)", style = MaterialTheme.typography.labelLarge)
                        GenderSelectorCards(selected = userGender, onSelect = { userGender = it })

                        Text("Muhusika wa AI (AI Persona)", style = MaterialTheme.typography.labelLarge)
                        GenderSelectorCards(selected = aiGender, onSelect = { aiGender = it })

                        Text("Mtindo wa Majibu (Tone)", style = MaterialTheme.typography.labelLarge)
                        ToneSelectorRow(selected = aiTone, onSelect = { aiTone = it })

                        Text("Lugha ya Chat", style = MaterialTheme.typography.labelLarge)
                        LanguageSelectorRow(selected = language, onSelect = { language = it })

                        OutlinedTextField(
                            value = customNote,
                            onValueChange = { customNote = it },
                            label = { Text("Maelekezo ya ziada (Hiari)") },
                            placeholder = { Text("Mfano: Niite kaka na jibu kwa heshima") },
                            maxLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Button(
                            onClick = {
                                viewModel.setupOwnerProfile(
                                    displayName = displayName,
                                    userGender = userGender,
                                    aiCompanionGender = aiGender,
                                    aiTone = aiTone,
                                    language = language,
                                    customNote = customNote,
                                )
                            },
                            enabled = !isBusy,
                            shape = MaterialTheme.shapes.large,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .testTag("start_owner_chat_button"),
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Text(
                                    text = "Anza Kutumia DEN CHAT",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                )
                            }
                        }
                    }
                }
            } else {
                // Invite Code Redemption Card
                Card(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Ingiza Code Kutoka kwa Mmiliki",
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }

                        Text(
                            text = "Andika code uliyopewa (mfano DEN-XXXX-XXXX) ili kuapply muhusika na mipangilio ya AI kwenye simu yako.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = {
                                codeInput = it.uppercase()
                                if (codeLookupState !is CodeLookupState.Idle) {
                                    viewModel.resetCodeLookup()
                                }
                            },
                            label = { Text("Code ya Mwaliko") },
                            placeholder = { Text("DEN-XXXX-XXXX") },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = MaterialTheme.typography.labelSmall.fontFamily
                            ),
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.Characters,
                                imeAction = ImeAction.Done,
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { viewModel.lookupInviteCode(codeInput) }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("invite_code_input"),
                        )

                        OutlinedButton(
                            onClick = { viewModel.lookupInviteCode(codeInput) },
                            enabled = codeInput.trim().length >= 6 && codeLookupState !is CodeLookupState.Loading,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("verify_code_button"),
                        ) {
                            if (codeLookupState is CodeLookupState.Loading) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Inahakiki...")
                            } else {
                                Text("Hakiki Code")
                            }
                        }

                        if (codeLookupState is CodeLookupState.Error) {
                            Surface(
                                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = (codeLookupState as CodeLookupState.Error).message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }

                        val foundInvite = (codeLookupState as? CodeLookupState.Found)?.inviteCode
                        AnimatedVisibility(visible = foundInvite != null) {
                            if (foundInvite != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                        shape = MaterialTheme.shapes.medium,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            PersonaAvatar(gender = foundInvite.resolvedTargetGender(), size = 48.dp)
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.CheckCircle,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.secondary,
                                                        modifier = Modifier.size(16.dp),
                                                    )
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Text(
                                                        text = "Code Imekubaliwa (${foundInvite.recipientLabel})",
                                                        style = MaterialTheme.typography.titleMedium,
                                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                                    )
                                                }
                                                Text(
                                                    text = "Muhusika: ${foundInvite.resolvedTargetGender().swLabel} • AI: ${foundInvite.resolvedAiGender().swLabel} • ${foundInvite.resolvedTone().swLabel}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                                                )
                                            }
                                        }
                                    }

                                    OutlinedTextField(
                                        value = displayName,
                                        onValueChange = { displayName = it },
                                        label = { Text("Jina lako kwenye Chat") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )

                                    if (foundInvite.allowCustomGender) {
                                        Text("Badili au Thibitisha Muhusika Wako", style = MaterialTheme.typography.labelLarge)
                                        GenderSelectorCards(selected = userGender, onSelect = { userGender = it })

                                        Text("Muhusika wa AI", style = MaterialTheme.typography.labelLarge)
                                        GenderSelectorCards(selected = aiGender, onSelect = { aiGender = it })
                                    } else {
                                        Text(
                                            text = "Mmiliki amepanga muhusika wa code hii moja kwa moja: ${foundInvite.resolvedTargetGender().shortBadge}.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }

                                    Button(
                                        onClick = {
                                            viewModel.redeemInviteCode(
                                                inviteCode = foundInvite,
                                                displayName = displayName,
                                                chosenGender = userGender,
                                                chosenAiGender = aiGender,
                                                chosenTone = aiTone,
                                                chosenLanguage = language,
                                                customNote = customNote,
                                                profileExists = profileExists,
                                            )
                                        },
                                        enabled = !isBusy,
                                        shape = MaterialTheme.shapes.large,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(54.dp)
                                            .testTag("apply_code_button"),
                                    ) {
                                        if (isBusy) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                color = MaterialTheme.colorScheme.onPrimary,
                                                strokeWidth = 2.dp,
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.LockOpen,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text("Apply Code & Anza Kuchat")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
