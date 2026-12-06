package com.example.data

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

enum class GenderOption(
    val swLabel: String,
    val enLabel: String,
    val shortBadge: String,
) {
    MALE("Mwanaume", "Male", "Mwanaume • Male"),
    FEMALE("Mwanamke", "Female", "Mwanamke • Female"),
    NEUTRAL("Kawaida", "Neutral", "Neutral");

    companion object {
        fun fromRaw(raw: String?): GenderOption =
            entries.firstOrNull { it.name == raw } ?: NEUTRAL
    }
}

enum class AiTone(
    val swLabel: String,
    val enLabel: String,
    val description: String,
) {
    WARM("Mkarimu & Rafiki", "Warm Friend", "Friendly, empathetic & relatable"),
    MENTOR("Mshauri Mkuu", "Pro Mentor", "Focused, insightful & constructive"),
    PLAYFUL("Mcheshi", "Playful & Witty", "Lighthearted, fun & expressive"),
    CALM("Mpole & Mtulivu", "Calm & Gentle", "Soothing, thoughtful & respectful");

    companion object {
        fun fromRaw(raw: String?): AiTone =
            entries.firstOrNull { it.name == raw } ?: WARM
    }
}

enum class AppLanguage(
    val swLabel: String,
    val enLabel: String,
) {
    SW("Kiswahili", "Swahili"),
    EN("English", "English"),
    MIX("Kiswahili + English", "Bilingual Mix");

    companion object {
        fun fromRaw(raw: String?): AppLanguage =
            entries.firstOrNull { it.name == raw } ?: MIX
    }
}

enum class MessageSender {
    USER,
    AI;

    companion object {
        fun fromRaw(raw: String?): MessageSender =
            entries.firstOrNull { it.name == raw } ?: AI
    }
}

enum class UserRole {
    OWNER,
    MEMBER;

    companion object {
        fun fromRaw(raw: String?): UserRole =
            entries.firstOrNull { it.name == raw } ?: MEMBER
    }
}

enum class InviteStatus(val label: String) {
    ACTIVE("Active"),
    REDEEMED("Redeemed"),
    REVOKED("Revoked");

    companion object {
        fun fromRaw(raw: String?): InviteStatus =
            entries.firstOrNull { it.name == raw } ?: ACTIVE
    }
}

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val userGender: String = GenderOption.NEUTRAL.name,
    val aiCompanionGender: String = GenderOption.NEUTRAL.name,
    val aiTone: String = AiTone.WARM.name,
    val language: String = AppLanguage.MIX.name,
    val customPersonaNote: String = "",
    val activatedCode: String = "",
    val role: String = UserRole.MEMBER.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedUserGender(): GenderOption = GenderOption.fromRaw(userGender)
    fun resolvedAiGender(): GenderOption = GenderOption.fromRaw(aiCompanionGender)
    fun resolvedTone(): AiTone = AiTone.fromRaw(aiTone)
    fun resolvedLanguage(): AppLanguage = AppLanguage.fromRaw(language)
    fun resolvedRole(): UserRole = UserRole.fromRaw(role)
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val sender: String = MessageSender.USER.name,
    val text: String = "",
    val userGenderSnapshot: String = GenderOption.NEUTRAL.name,
    val aiCompanionGenderSnapshot: String = GenderOption.NEUTRAL.name,
    @ServerTimestamp val createdAt: Timestamp? = null,
) {
    fun resolvedSender(): MessageSender = MessageSender.fromRaw(sender)
    fun resolvedUserGender(): GenderOption = GenderOption.fromRaw(userGenderSnapshot)
}

@Keep
@IgnoreExtraProperties
data class InviteCode(
    @DocumentId val id: String = "",
    val code: String = "",
    val creatorUid: String = "",
    val recipientLabel: String = "",
    val targetGender: String = GenderOption.FEMALE.name,
    val aiCompanionGender: String = GenderOption.MALE.name,
    val aiTone: String = AiTone.WARM.name,
    val language: String = AppLanguage.MIX.name,
    val allowCustomGender: Boolean = true,
    val status: String = InviteStatus.ACTIVE.name,
    val maxUses: Long = 1L,
    val usedCount: Long = 0L,
    val redeemedByUid: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedTargetGender(): GenderOption = GenderOption.fromRaw(targetGender)
    fun resolvedAiGender(): GenderOption = GenderOption.fromRaw(aiCompanionGender)
    fun resolvedTone(): AiTone = AiTone.fromRaw(aiTone)
    fun resolvedLanguage(): AppLanguage = AppLanguage.fromRaw(language)
    fun resolvedStatus(): InviteStatus = InviteStatus.fromRaw(status)
}
