package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AiTone
import com.example.data.AppLanguage
import com.example.data.ChatMessage
import com.example.data.DenChatAiService
import com.example.data.DenChatRepository
import com.example.data.GenderOption
import com.example.data.InviteCode
import com.example.data.InviteStatus
import com.example.data.MessageSender
import com.example.data.UserProfile
import com.example.data.UserRole
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

sealed interface CodeLookupState {
    data object Idle : CodeLookupState
    data object Loading : CodeLookupState
    data class Found(val inviteCode: InviteCode) : CodeLookupState
    data class Error(val message: String) : CodeLookupState
}

class DenChatViewModel(
    private val repository: DenChatRepository,
    private val aiService: DenChatAiService,
    val currentUserId: String,
    val userDisplayNameHint: String,
    val isVerifiedOwner: Boolean,
) : ViewModel() {

    companion object {
        private const val TAG = "DenChatVM"
        private const val STOP_TIMEOUT_MS = 5000L
    }

    val profileState: StateFlow<UiState<UserProfile?>> =
        repository.observeUserProfile(currentUserId)
            .map<UserProfile?, UiState<UserProfile?>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreException(error)
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing profile", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load profile"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading,
            )

    val messagesState: StateFlow<UiState<List<ChatMessage>>> =
        repository.observeMessages(currentUserId)
            .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
            .catch { error ->
                val firestoreError = unwrapFirestoreException(error)
                if (firestoreError == null && error is CancellationException) throw error
                val rootError = firestoreError ?: error
                Log.w(TAG, "Error observing messages", rootError)
                emit(UiState.Error(rootError.message ?: "Failed to load messages"))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading,
            )

    val inviteCodesState: StateFlow<UiState<List<InviteCode>>> =
        if (isVerifiedOwner) {
            repository.observeMyInviteCodes(currentUserId)
                .map<List<InviteCode>, UiState<List<InviteCode>>> { UiState.Success(it) }
                .catch { error ->
                    val firestoreError = unwrapFirestoreException(error)
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing invite codes", rootError)
                    emit(UiState.Error(rootError.message ?: "Failed to load invite codes"))
                }
                .stateIn(
                    scope = viewModelScope,
                    started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                    initialValue = UiState.Loading,
                )
        } else {
            MutableStateFlow(UiState.Success(emptyList()))
        }

    private val _isAiGenerating = MutableStateFlow(false)
    val isAiGenerating: StateFlow<Boolean> = _isAiGenerating.asStateFlow()

    private val _streamingReplyText = MutableStateFlow("")
    val streamingReplyText: StateFlow<String> = _streamingReplyText.asStateFlow()

    private val _aiError = MutableStateFlow<String?>(null)
    val aiError: StateFlow<String?> = _aiError.asStateFlow()

    private val _codeLookupState = MutableStateFlow<CodeLookupState>(CodeLookupState.Idle)
    val codeLookupState: StateFlow<CodeLookupState> = _codeLookupState.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isQuickReplyGenerating = MutableStateFlow(false)
    val isQuickReplyGenerating: StateFlow<Boolean> = _isQuickReplyGenerating.asStateFlow()

    private val _quickReplyDraft = MutableStateFlow("")
    val quickReplyDraft: StateFlow<String> = _quickReplyDraft.asStateFlow()

    private val _quickReplyError = MutableStateFlow<String?>(null)
    val quickReplyError: StateFlow<String?> = _quickReplyError.asStateFlow()

    private fun unwrapFirestoreException(error: Throwable): FirebaseFirestoreException? =
        generateSequence(error) { it.cause }
            .filterIsInstance<FirebaseFirestoreException>()
            .firstOrNull()

    fun dismissBanner() {
        _statusBanner.value = null
    }

    fun dismissAiError() {
        _aiError.value = null
    }

    fun resetCodeLookup() {
        _codeLookupState.value = CodeLookupState.Idle
    }

    fun setupOwnerProfile(
        displayName: String,
        userGender: GenderOption,
        aiCompanionGender: GenderOption,
        aiTone: AiTone,
        language: AppLanguage,
        customNote: String,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createOwnerProfile(
                userId = currentUserId,
                displayName = displayName,
                userGender = userGender,
                aiCompanionGender = aiCompanionGender,
                aiTone = aiTone,
                language = language,
                customPersonaNote = customNote,
            )
            _isBusy.value = false
            result.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Imeshindikana kuhifadhi wasifu."
            }
        }
    }

    fun lookupInviteCode(rawCode: String) {
        viewModelScope.launch {
            _codeLookupState.value = CodeLookupState.Loading
            val result = repository.lookupInviteCode(rawCode)
            _codeLookupState.value = result.fold(
                onSuccess = { CodeLookupState.Found(it) },
                onFailure = { CodeLookupState.Error(it.message ?: "Code haikupatikana.") },
            )
        }
    }

    fun redeemInviteCode(
        inviteCode: InviteCode,
        displayName: String,
        chosenGender: GenderOption,
        chosenAiGender: GenderOption,
        chosenTone: AiTone,
        chosenLanguage: AppLanguage,
        customNote: String,
        profileExists: Boolean,
        onApplied: () -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.redeemAndApplyCode(
                userId = currentUserId,
                inviteCode = inviteCode,
                displayName = displayName,
                chosenGender = chosenGender,
                chosenAiGender = chosenAiGender,
                chosenTone = chosenTone,
                chosenLanguage = chosenLanguage,
                customPersonaNote = customNote,
                profileExists = profileExists,
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _codeLookupState.value = CodeLookupState.Idle
                    _statusBanner.value = "Code '${inviteCode.code}' imetumika! Muhusika: ${chosenGender.swLabel}."
                    onApplied()
                },
                onFailure = {
                    _statusBanner.value = it.localizedMessage ?: "Imeshindikana kutumia code."
                }
            )
        }
    }

    fun updatePersona(
        displayName: String,
        userGender: GenderOption,
        aiCompanionGender: GenderOption,
        aiTone: AiTone,
        language: AppLanguage,
        customNote: String,
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.updatePersonaPreferences(
                userId = currentUserId,
                displayName = displayName,
                userGender = userGender,
                aiCompanionGender = aiCompanionGender,
                aiTone = aiTone,
                language = language,
                customPersonaNote = customNote,
            )
            _isBusy.value = false
            result.fold(
                onSuccess = {
                    _statusBanner.value = "Muhusika amesasishwa: ${userGender.swLabel}!"
                },
                onFailure = {
                    _statusBanner.value = it.localizedMessage ?: "Imeshindikana kusasisha muhusika."
                }
            )
        }
    }

    fun sendChatMessage(rawText: String, activeProfile: UserProfile) {
        val text = rawText.trim()
        if (text.isBlank() || _isAiGenerating.value) return

        viewModelScope.launch {
            _aiError.value = null
            _isAiGenerating.value = true
            _streamingReplyText.value = ""

            val existingMessages = (messagesState.value as? UiState.Success)?.data ?: emptyList()

            val saveUserDeferred = async {
                repository.saveChatMessage(
                    userId = currentUserId,
                    sender = MessageSender.USER,
                    text = text,
                    userGender = activeProfile.resolvedUserGender(),
                    aiCompanionGender = activeProfile.resolvedAiGender(),
                )
            }

            try {
                val fullReply = aiService.sendMessageStream(
                    profile = activeProfile,
                    historyMessages = existingMessages,
                    userMessage = text,
                    onStreamChunk = { partial ->
                        _streamingReplyText.value = partial
                    }
                )
                val saveUserResult = saveUserDeferred.await()
                if (saveUserResult.isFailure) {
                    Log.w(TAG, "User message save failed", saveUserResult.exceptionOrNull())
                }
                if (fullReply.isNotBlank()) {
                    val saveAiResult = repository.saveChatMessage(
                        userId = currentUserId,
                        sender = MessageSender.AI,
                        text = fullReply,
                        userGender = activeProfile.resolvedUserGender(),
                        aiCompanionGender = activeProfile.resolvedAiGender(),
                    )
                    if (saveAiResult.isFailure) {
                        _aiError.value = saveAiResult.exceptionOrNull()?.localizedMessage
                            ?: "Jibu limepokelewa lakini halikuhifadhiwa."
                    }
                } else {
                    _aiError.value = "AI hakurudisha jibu. Jaribu tena."
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI generation timed out", e)
                _aiError.value = "Muda umeisha (Timeout). Tafadhali jaribu tena."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI generation failed", e)
                _aiError.value = e.localizedMessage ?: "Hitilafu imetokea wakati wa kujibu."
            } finally {
                _streamingReplyText.value = ""
                _isAiGenerating.value = false
            }
        }
    }

    fun updateQuickReplyDraft(text: String) {
        _quickReplyDraft.value = text
    }

    fun dismissQuickReplyError() {
        _quickReplyError.value = null
    }

    fun generateQuickReply(
        profile: UserProfile,
        channelLabel: String,
        senderName: String,
        incomingMessage: String,
        customRule: String,
        onGenerated: (String) -> Unit = {},
    ) {
        val cleanedMsg = incomingMessage.trim()
        if (cleanedMsg.isBlank() || _isQuickReplyGenerating.value) return

        viewModelScope.launch {
            _quickReplyError.value = null
            _isQuickReplyGenerating.value = true
            try {
                val reply = aiService.generateQuickAutoReply(
                    profile = profile,
                    channelLabel = channelLabel,
                    senderName = senderName.trim().ifBlank { "Rafiki" },
                    incomingMessage = cleanedMsg,
                    extraRule = customRule,
                )
                if (reply.isNotBlank()) {
                    _quickReplyDraft.value = reply
                    onGenerated(reply)
                } else {
                    _quickReplyError.value = "AI hakurudisha jibu. Jaribu tena."
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Quick reply timed out", e)
                _quickReplyError.value = "Muda umeisha (Timeout). Jaribu tena."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Quick reply failed", e)
                _quickReplyError.value = e.localizedMessage ?: "Imeshindikana kutengeneza jibu."
            } finally {
                _isQuickReplyGenerating.value = false
            }
        }
    }

    fun clearChatHistory() {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.clearChatHistory(currentUserId)
            _isBusy.value = false
            result.fold(
                onSuccess = { _statusBanner.value = "Mazungumzo yamefutwa." },
                onFailure = { _statusBanner.value = it.localizedMessage ?: "Imeshindikana kufuta." }
            )
        }
    }

    fun generateInviteCode(
        customCode: String?,
        recipientLabel: String,
        targetGender: GenderOption,
        aiCompanionGender: GenderOption,
        aiTone: AiTone,
        language: AppLanguage,
        allowCustomGender: Boolean,
        maxUses: Long,
        onGenerated: (String) -> Unit = {},
    ) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = repository.createInviteCode(
                userId = currentUserId,
                customCode = customCode,
                recipientLabel = recipientLabel,
                targetGender = targetGender,
                aiCompanionGender = aiCompanionGender,
                aiTone = aiTone,
                language = language,
                allowCustomGender = allowCustomGender,
                maxUses = maxUses,
            )
            _isBusy.value = false
            result.fold(
                onSuccess = { code ->
                    _statusBanner.value = "Code '$code' imeundwa kwa ajili ya ${targetGender.swLabel}!"
                    onGenerated(code)
                },
                onFailure = {
                    _statusBanner.value = it.localizedMessage ?: "Imeshindikana kuunda code."
                }
            )
        }
    }

    fun toggleInviteStatus(inviteCode: InviteCode) {
        val nextStatus = when (inviteCode.resolvedStatus()) {
            InviteStatus.ACTIVE -> InviteStatus.REVOKED
            InviteStatus.REVOKED -> InviteStatus.ACTIVE
            InviteStatus.REDEEMED -> return
        }
        viewModelScope.launch {
            val result = repository.updateInviteCodeStatus(inviteCode.code, nextStatus)
            result.onFailure {
                _statusBanner.value = it.localizedMessage ?: "Imeshindikana kubadili hali ya code."
            }
        }
    }

    fun canManageCodes(profile: UserProfile?): Boolean =
        isVerifiedOwner || profile?.resolvedRole() == UserRole.OWNER
}
