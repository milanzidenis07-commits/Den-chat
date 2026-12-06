package com.example.ui

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.UserProfile
import com.example.ui.components.GenderSelectorCards
import com.example.ui.components.LanguageSelectorRow
import com.example.ui.components.PersonaAvatar
import com.example.ui.components.ToneSelectorRow

@Composable
fun PersonaStudioScreen(
    viewModel: DenChatViewModel,
    profile: UserProfile,
    onSignOutClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBusy by viewModel.isBusy.collectAsStateWithLifecycle()
    val codeLookupState by viewModel.codeLookupState.collectAsStateWithLifecycle()

    var displayName by remember(profile.displayName) { mutableStateOf(profile.displayName) }
    var userGender by remember(profile.userGender) { mutableStateOf(profile.resolvedUserGender()) }
    var aiGender by remember(profile.aiCompanionGender) { mutableStateOf(profile.resolvedAiGender()) }
    var aiTone by remember(profile.aiTone) { mutableStateOf(profile.resolvedTone()) }
    var language by remember(profile.language) { mutableStateOf(profile.resolvedLanguage()) }
    var customNote by remember(profile.customPersonaNote) { mutableStateOf(profile.customPersonaNote) }

    var newCodeInput by remember { mutableStateOf("") }

    LaunchedEffect(codeLookupState) {
        val found = (codeLookupState as? CodeLookupState.Found)?.inviteCode
        if (found != null) {
            userGender = found.resolvedTargetGender()
            aiGender = found.resolvedAiGender()
            aiTone = found.resolvedTone()
            language = found.resolvedLanguage()
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 620.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header Summary Card
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PersonaAvatar(gender = userGender, size = 56.dp)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Studio ya Muhusika",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Code inayotumika: ${profile.activatedCode}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // Persona Customization Form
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
                        value = displayName,
                        onValueChange = { displayName = it },
                        label = { Text("Jina lako (Nickname)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("Jinsia yako / Muhusika (User Gender)", style = MaterialTheme.typography.labelLarge)
                    GenderSelectorCards(selected = userGender, onSelect = { userGender = it })

                    Text("Muhusika wa AI (AI Voice)", style = MaterialTheme.typography.labelLarge)
                    GenderSelectorCards(selected = aiGender, onSelect = { aiGender = it })

                    Text("Mtindo wa Majibu", style = MaterialTheme.typography.labelLarge)
                    ToneSelectorRow(selected = aiTone, onSelect = { aiTone = it })

                    Text("Lugha", style = MaterialTheme.typography.labelLarge)
                    LanguageSelectorRow(selected = language, onSelect = { language = it })

                    OutlinedTextField(
                        value = customNote,
                        onValueChange = { customNote = it },
                        label = { Text("Maelekezo ya ziada kwa AI") },
                        placeholder = { Text("Mfano: Nijibu kwa uchangamfu na heshima") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Button(
                        onClick = {
                            viewModel.updatePersona(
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
                            .height(52.dp)
                            .testTag("save_persona_button"),
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Hifadhi Muhusika", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Apply Another Invite Code on this Phone
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                        )
                        Text(
                            text = "Tumia Code Mpya Kwenye Simu Hii",
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    Text(
                        text = "Umepewa code mpya yenye muhusika mwingine? Iweke hapa chini ili kui-apply mara moja.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = newCodeInput,
                            onValueChange = {
                                newCodeInput = it.uppercase()
                                if (codeLookupState !is CodeLookupState.Idle) {
                                    viewModel.resetCodeLookup()
                                }
                            },
                            placeholder = { Text("DEN-XXXX-XXXX") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("persona_apply_code_input"),
                        )
                        OutlinedButton(
                            onClick = { viewModel.lookupInviteCode(newCodeInput) },
                            enabled = newCodeInput.trim().length >= 6 && codeLookupState !is CodeLookupState.Loading,
                            modifier = Modifier.height(54.dp),
                        ) {
                            Text("Hakiki")
                        }
                    }

                    if (codeLookupState is CodeLookupState.Error) {
                        Text(
                            text = (codeLookupState as CodeLookupState.Error).message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    val foundInvite = (codeLookupState as? CodeLookupState.Found)?.inviteCode
                    AnimatedVisibility(visible = foundInvite != null) {
                        if (foundInvite != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                shape = MaterialTheme.shapes.medium,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Text(
                                        text = "Code Imepatikana: ${foundInvite.recipientLabel} (${foundInvite.resolvedTargetGender().swLabel})",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                    Button(
                                        onClick = {
                                            viewModel.redeemInviteCode(
                                                inviteCode = foundInvite,
                                                displayName = displayName,
                                                chosenGender = foundInvite.resolvedTargetGender(),
                                                chosenAiGender = foundInvite.resolvedAiGender(),
                                                chosenTone = foundInvite.resolvedTone(),
                                                chosenLanguage = foundInvite.resolvedLanguage(),
                                                customNote = customNote,
                                                profileExists = true,
                                                onApplied = { newCodeInput = "" },
                                            )
                                        },
                                        enabled = !isBusy,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Apply Code Hii Sasa")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            OutlinedButton(
                onClick = onSignOutClick,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("sign_out_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Toka Kwenye Akaunti (Sign Out)")
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
