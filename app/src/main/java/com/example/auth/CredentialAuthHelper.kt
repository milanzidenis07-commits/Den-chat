package com.example.auth

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.R
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.Companion.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
import com.google.firebase.Firebase
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private const val AUTH_TAG = "Auth"
private const val EXPECTED_FIREBASE_SHA1 = "69:E4:01:B2:A5:B9:99:EC:D5:0D:7C:FF:EA:6E:73:7E:CF:F7:66:E1"

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Suppress("DEPRECATION")
fun getAppSigningSha1(context: Context): String? {
    return try {
        val pkgName = context.packageName
        val sigs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = context.packageManager.getPackageInfo(
                pkgName,
                PackageManager.GET_SIGNING_CERTIFICATES
            )
            val signingInfo = info.signingInfo ?: return null
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            context.packageManager.getPackageInfo(pkgName, PackageManager.GET_SIGNATURES).signatures
        }
        val certBytes = sigs?.firstOrNull()?.toByteArray() ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest(certBytes)
        digest.joinToString(":") { byte -> "%02X".format(byte) }
    } catch (e: Exception) {
        Log.w(AUTH_TAG, "Unable to read signing SHA-1", e)
        null
    }
}

fun attemptAutoSignIn(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onUnauthenticated: () -> Unit,
    scope: CoroutineScope,
): Job? {
    if (Firebase.auth.currentUser != null) {
        onAuthSuccess()
        return null
    }
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onUnauthenticated()
        return null
    }
    val credentialContext: Context = context.findActivity() ?: context
    val googleIdOption = GetGoogleIdOption.Builder()
        .setFilterByAuthorizedAccounts(true)
        .setServerClientId(clientId)
        .setAutoSelectEnabled(true)
        .build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(googleIdOption)
        .build()

    return scope.launch {
        try {
            val result = credentialManager.getCredential(credentialContext, request)
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onUnauthenticated()
            }
        } catch (_: Exception) {
            onUnauthenticated()
        }
    }
}

fun onGoogleSignInClicked(
    context: Context,
    credentialManager: CredentialManager,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
    onAuthCancelled: (String) -> Unit = {},
) {
    val clientId = try {
        context.getString(R.string.default_web_client_id)
    } catch (_: Exception) {
        onAuthError("Mpangilio wa Google Sign-In haupo (default_web_client_id).")
        return
    }
    val activityContext = context.findActivity()
    if (activityContext == null) {
        onAuthError("Activity context inahitajika ili kuingia na Google.")
        return
    }

    val signInOption = GetSignInWithGoogleOption.Builder(serverClientId = clientId).build()
    val request = GetCredentialRequest.Builder()
        .addCredentialOption(signInOption)
        .build()

    scope.launch {
        val currentSha1 = getAppSigningSha1(activityContext)
        val shaMismatch = currentSha1 != null && !currentSha1.equals(EXPECTED_FIREBASE_SHA1, ignoreCase = true)

        try {
            val result = credentialManager.getCredential(activityContext, request)
            val cred = result.credential
            if (cred is CustomCredential && cred.type == TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                val token = GoogleIdTokenCredential.createFrom(cred.data).idToken
                Firebase.auth.signInWithCredential(GoogleAuthProvider.getCredential(token, null)).await()
                onAuthSuccess()
            } else {
                onAuthError("Aina ya kitambulisho haikutambuliwa.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: GetCredentialCancellationException) {
            val rawMsg = e.message.orEmpty()
            Log.w(AUTH_TAG, "Google Sign-In cancelled/dismissed: $rawMsg (SHA1=$currentSha1)", e)

            val looksLikeConfigOrBlock = shaMismatch ||
                "28444" in rawMsg ||
                "16" in rawMsg ||
                "developer" in rawMsg.lowercase() ||
                "blocked" in rawMsg.lowercase()

            if (looksLikeConfigOrBlock) {
                // Automatic fallback to Firebase Google OAuth web flow when Credential Manager is blocked or SHA-1 differs
                val fallbackStarted = tryGoogleWebOAuth(activityContext, onAuthSuccess, onAuthError)
                if (fallbackStarted) return@launch
            }

            val detail = buildString {
                if (shaMismatch && currentSha1 != null) {
                    append("APK ina SHA-1 tofauti ($currentSha1). ")
                }
                if (rawMsg.isNotBlank()) {
                    append("Maelezo: $rawMsg")
                }
            }.trim()
            onAuthCancelled(detail)
        } catch (e: NoCredentialException) {
            Log.w(AUTH_TAG, "No Google credential available: ${e.message}", e)
            val fallbackStarted = tryGoogleWebOAuth(activityContext, onAuthSuccess, onAuthError)
            if (!fallbackStarted) {
                onAuthError("Hakuna akaunti ya Google iliyojibu kwenye Credential Manager. Tumia kitufe cha Njia Mbadala hapo chini.")
            }
        } catch (e: GetCredentialException) {
            Log.e(AUTH_TAG, "CredentialManager error (${e.type}): ${e.message}", e)
            val fallbackStarted = tryGoogleWebOAuth(activityContext, onAuthSuccess, onAuthError)
            if (!fallbackStarted) {
                onAuthError(e.localizedMessage ?: "Imeshindikana kuthibitisha akaunti (${e.type}).")
            }
        } catch (e: Exception) {
            Log.e(AUTH_TAG, "Google Sign-In failed", e)
            onAuthError(e.localizedMessage ?: "Imeshindikana kuingia. Jaribu tena.")
        }
    }
}

fun onGoogleWebSignInClicked(
    context: Context,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
    scope: CoroutineScope,
) {
    val activityContext = context.findActivity()
    if (activityContext == null) {
        onAuthError("Activity context inahitajika ili kuingia.")
        return
    }
    scope.launch {
        tryGoogleWebOAuth(activityContext, onAuthSuccess, onAuthError)
    }
}

private suspend fun tryGoogleWebOAuth(
    activity: Activity,
    onAuthSuccess: () -> Unit,
    onAuthError: (String) -> Unit,
): Boolean {
    return try {
        val provider = OAuthProvider.newBuilder("google.com")
            .addCustomParameter("prompt", "select_account")
            .build()
        val pendingTask = Firebase.auth.pendingAuthResult
        if (pendingTask != null) {
            pendingTask.await()
        } else {
            Firebase.auth.startActivityForSignInWithProvider(activity, provider).await()
        }
        onAuthSuccess()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.e(AUTH_TAG, "Google Web OAuth fallback failed: ${e.message}", e)
        onAuthError(e.localizedMessage ?: "Kuingia kwa Google kupitia browser kumeshindikana.")
        false
    }
}

fun signOut(
    credentialManager: CredentialManager,
    scope: CoroutineScope,
    onSignOutComplete: () -> Unit = {},
) {
    scope.launch {
        withContext(NonCancellable) {
            try {
                credentialManager.clearCredentialState(ClearCredentialStateRequest())
            } catch (e: Exception) {
                Log.w(AUTH_TAG, "Failed to clear credential state: ${e.message}")
            } finally {
                Firebase.auth.signOut()
                onSignOutComplete()
            }
        }
    }
}
