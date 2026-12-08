package com.example.data

import android.content.Context
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.SecureRandom

class DenChatRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth,
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    companion object {
        const val OWNER_EMAIL = "milanzidenis07@gmail.com"
        private val VALID_CODE_REGEX = Regex("^[A-Z0-9\\-]{6,24}$")
        private const val CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val random = SecureRandom()

        fun normalizeCode(raw: String): String =
            raw.trim().uppercase().replace(" ", "")

        fun isValidCodeFormat(code: String): Boolean =
            VALID_CODE_REGEX.matches(code)

        fun generateRandomCode(): String {
            val part1 = (1..4).map { CODE_CHARS[random.nextInt(CODE_CHARS.length)] }.joinToString("")
            val part2 = (1..4).map { CODE_CHARS[random.nextInt(CODE_CHARS.length)] }.joinToString("")
            return "DEN-$part1-$part2"
        }
    }

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("User must be signed in with Google before accessing Firestore.")

    fun isCurrentUserOwner(): Boolean {
        val user = auth.currentUser ?: return false
        return user.email.equals(OWNER_EMAIL, ignoreCase = true) && user.isEmailVerified
    }

    fun observeUserProfile(userId: String): Flow<UserProfile?> = flow {
        val path = "users/$userId"
        emitAll(
            db.collection("users").document(userId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(
                            UserProfile::class.java,
                            DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                        )
                    } else {
                        null
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeMessages(userId: String): Flow<List<ChatMessage>> = flow {
        val path = "users/$userId/messages"
        emitAll(
            db.collection("users").document(userId).collection("messages")
                .orderBy("createdAt", Query.Direction.ASCENDING)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        ChatMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    )
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeMyInviteCodes(userId: String): Flow<List<InviteCode>> = flow {
        val path = "invite_codes"
        emitAll(
            db.collection("invite_codes")
                .whereEqualTo("creatorUid", userId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(
                        InviteCode::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
                    ).sortedByDescending { it.createdAt?.seconds ?: 0L }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser?.uid == userId) {
                        handleFirestoreError(exceptionToLog, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeInviteCodeStatus(rawCode: String): Flow<InviteStatus> = flow {
        val code = normalizeCode(rawCode)
        if (code == "OWNER" || !isValidCodeFormat(code)) {
            emit(InviteStatus.ACTIVE)
            return@flow
        }
        val path = "invite_codes/$code"
        emitAll(
            db.collection("invite_codes").document(code)
                .snapshots()
                .map { snapshot ->
                    if (!snapshot.exists()) {
                        InviteStatus.REVOKED
                    } else {
                        InviteStatus.fromRaw(snapshot.getString("status"))
                    }
                }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val exceptionToLog = firestoreError ?: (error as? Exception)
                    if (exceptionToLog != null && auth.currentUser != null) {
                        handleFirestoreError(exceptionToLog, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun createOwnerProfile(
        userId: String,
        displayName: String,
        userGender: GenderOption,
        aiCompanionGender: GenderOption,
        aiTone: AiTone,
        language: AppLanguage,
        customPersonaNote: String,
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val cleanName = displayName.trim().ifBlank { "Denis" }.take(60)
            val cleanNote = customPersonaNote.trim().take(300)

            val payload = mutableMapOf<String, Any>(
                "userId" to uid,
                "displayName" to cleanName,
                "userGender" to userGender.name,
                "aiCompanionGender" to aiCompanionGender.name,
                "aiTone" to aiTone.name,
                "language" to language.name,
                "activatedCode" to "OWNER",
                "role" to UserRole.OWNER.name,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            if (cleanNote.isNotEmpty()) {
                payload["customPersonaNote"] = cleanNote
            }
            db.collection("users").document(uid).set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun lookupInviteCode(rawCode: String): Result<InviteCode> {
        val code = normalizeCode(rawCode)
        if (!isValidCodeFormat(code)) {
            return Result.failure(
                IllegalArgumentException("Code si sahihi. Tumia herufi kubwa, namba na '-' (angalau herufi 6).")
            )
        }
        val path = "invite_codes/$code"
        return try {
            requireUserId()
            val snapshot = db.collection("invite_codes").document(code).get().await()
            if (!snapshot.exists()) {
                return Result.failure(IllegalStateException("Code '$code' haikupatikana. Hakikisha umeandika vizuri."))
            }
            val invite = snapshot.toObject(
                InviteCode::class.java,
                DocumentSnapshot.ServerTimestampBehavior.ESTIMATE
            ) ?: return Result.failure(IllegalStateException("Imeshindikana kusoma taarifa za code."))

            if (invite.resolvedStatus() == InviteStatus.REVOKED) {
                return Result.failure(IllegalStateException("Code hii imefungwa na mmiliki (Revoked)."))
            }
            if (invite.resolvedStatus() == InviteStatus.REDEEMED || invite.usedCount >= invite.maxUses) {
                return Result.failure(IllegalStateException("Code hii imeshatumika kikamilifu."))
            }
            Result.success(invite)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.GET, path)
            Result.failure(e)
        }
    }

    suspend fun redeemAndApplyCode(
        userId: String,
        inviteCode: InviteCode,
        displayName: String,
        chosenGender: GenderOption,
        chosenAiGender: GenderOption,
        chosenTone: AiTone,
        chosenLanguage: AppLanguage,
        customPersonaNote: String,
        profileExists: Boolean,
    ): Result<Unit> {
        val codeId = normalizeCode(inviteCode.code)
        val path = "invite_codes/$codeId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(isValidCodeFormat(codeId)) { "Invalid invite code format." }

            val cleanName = displayName.trim().ifBlank { inviteCode.recipientLabel.ifBlank { "Rafiki" } }.take(60)
            val cleanNote = customPersonaNote.trim().take(300)
            val effectiveUserGender = if (inviteCode.allowCustomGender) chosenGender else inviteCode.resolvedTargetGender()
            val effectiveAiGender = if (inviteCode.allowCustomGender) chosenAiGender else inviteCode.resolvedAiGender()
            val effectiveTone = if (inviteCode.allowCustomGender) chosenTone else inviteCode.resolvedTone()
            val effectiveLanguage = if (inviteCode.allowCustomGender) chosenLanguage else inviteCode.resolvedLanguage()

            val nextUsedCount = inviteCode.usedCount + 1L
            val nextStatus = if (nextUsedCount >= inviteCode.maxUses) {
                InviteStatus.REDEEMED.name
            } else {
                InviteStatus.ACTIVE.name
            }

            val codeRef = db.collection("invite_codes").document(codeId)
            val userRef = db.collection("users").document(uid)

            db.runBatch { batch ->
                batch.update(
                    codeRef,
                    mapOf(
                        "usedCount" to FieldValue.increment(1L),
                        "status" to nextStatus,
                        "redeemedByUid" to uid,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                )

                if (profileExists) {
                    batch.update(
                        userRef,
                        mapOf(
                            "displayName" to cleanName,
                            "userGender" to effectiveUserGender.name,
                            "aiCompanionGender" to effectiveAiGender.name,
                            "aiTone" to effectiveTone.name,
                            "language" to effectiveLanguage.name,
                            "customPersonaNote" to cleanNote,
                            "activatedCode" to codeId,
                            "updatedAt" to FieldValue.serverTimestamp(),
                        )
                    )
                } else {
                    val role = if (isCurrentUserOwner()) UserRole.OWNER.name else UserRole.MEMBER.name
                    val createPayload = mutableMapOf<String, Any>(
                        "userId" to uid,
                        "displayName" to cleanName,
                        "userGender" to effectiveUserGender.name,
                        "aiCompanionGender" to effectiveAiGender.name,
                        "aiTone" to effectiveTone.name,
                        "language" to effectiveLanguage.name,
                        "activatedCode" to codeId,
                        "role" to role,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    )
                    if (cleanNote.isNotEmpty()) {
                        createPayload["customPersonaNote"] = cleanNote
                    }
                    batch.set(userRef, createPayload)
                }
            }.await()

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun updatePersonaPreferences(
        userId: String,
        displayName: String,
        userGender: GenderOption,
        aiCompanionGender: GenderOption,
        aiTone: AiTone,
        language: AppLanguage,
        customPersonaNote: String,
    ): Result<Unit> {
        val path = "users/$userId"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val cleanName = displayName.trim().ifBlank { "Rafiki" }.take(60)
            val cleanNote = customPersonaNote.trim().take(300)

            db.collection("users").document(uid).update(
                mapOf(
                    "displayName" to cleanName,
                    "userGender" to userGender.name,
                    "aiCompanionGender" to aiCompanionGender.name,
                    "aiTone" to aiTone.name,
                    "language" to language.name,
                    "customPersonaNote" to cleanNote,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun saveChatMessage(
        userId: String,
        sender: MessageSender,
        text: String,
        userGender: GenderOption,
        aiCompanionGender: GenderOption,
    ): Result<Unit> {
        val docRef = db.collection("users").document(userId).collection("messages").document()
        val path = docRef.path
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val trimmed = text.trim().take(12000)
            require(trimmed.isNotEmpty()) { "Message cannot be empty." }

            val payload = mapOf(
                "userId" to uid,
                "sender" to sender.name,
                "text" to trimmed,
                "userGenderSnapshot" to userGender.name,
                "aiCompanionGenderSnapshot" to aiCompanionGender.name,
                "createdAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun clearChatHistory(userId: String): Result<Unit> {
        val path = "users/$userId/messages"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            val snapshot = db.collection("users").document(uid).collection("messages").get().await()
            if (!snapshot.isEmpty) {
                snapshot.documents.chunked(400).forEach { chunk ->
                    db.runBatch { batch ->
                        chunk.forEach { doc -> batch.delete(doc.reference) }
                    }.await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun createInviteCode(
        userId: String,
        customCode: String?,
        recipientLabel: String,
        targetGender: GenderOption,
        aiCompanionGender: GenderOption,
        aiTone: AiTone,
        language: AppLanguage,
        allowCustomGender: Boolean,
        maxUses: Long,
    ): Result<String> {
        val code = if (customCode.isNullOrBlank()) {
            generateRandomCode()
        } else {
            normalizeCode(customCode)
        }
        val path = "invite_codes/$code"
        return try {
            val uid = requireUserId()
            check(uid == userId) { "Signed-in user changed; refusing cross-user write." }
            require(isValidCodeFormat(code)) {
                "Code lazima iwe herufi kubwa/namba na '-' (herufi 6 hadi 24)."
            }
            val cleanLabel = recipientLabel.trim().ifBlank { "Mgeni" }.take(40)
            val clampedMaxUses = maxUses.coerceIn(1L, 50L)

            val docRef = db.collection("invite_codes").document(code)
            val existingDoc = docRef.get().await()
            if (existingDoc.exists()) {
                return Result.failure(IllegalStateException("Code '$code' tayari ipo. Jaribu nyingine."))
            }

            val payload = mapOf(
                "code" to code,
                "creatorUid" to uid,
                "recipientLabel" to cleanLabel,
                "targetGender" to targetGender.name,
                "aiCompanionGender" to aiCompanionGender.name,
                "aiTone" to aiTone.name,
                "language" to language.name,
                "allowCustomGender" to allowCustomGender,
                "status" to InviteStatus.ACTIVE.name,
                "maxUses" to clampedMaxUses,
                "usedCount" to 0L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp(),
            )
            docRef.set(payload).await()
            Result.success(code)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateInviteCodeStatus(codeId: String, newStatus: InviteStatus): Result<Unit> {
        val normalized = normalizeCode(codeId)
        val path = "invite_codes/$normalized"
        return try {
            requireUserId()
            db.collection("invite_codes").document(normalized).update(
                mapOf(
                    "status" to newStatus.name,
                    "updatedAt" to FieldValue.serverTimestamp(),
                )
            ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }
}
