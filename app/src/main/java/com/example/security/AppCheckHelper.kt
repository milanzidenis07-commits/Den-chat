package com.example.security

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val META_PREFS_NAME = "denchat_appcheck_meta"
private const val META_INTENT_TOKEN_SET = "intent_debug_token_set"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val TOKEN_EXPIRY_SAFETY_MARGIN_MS = 15_000L

data class AppCheckTokenStatus(
    val isValid: Boolean,
    val detail: String,
    val expiresAtMs: Long? = null,
)

private val appCheckLock = Any()
private val checkMutex = Mutex()

@Volatile
private var providerInstalled = false

private val _appCheckStatusFlow = MutableStateFlow<AppCheckTokenStatus?>(null)
val appCheckStatusFlow: StateFlow<AppCheckTokenStatus?> = _appCheckStatusFlow.asStateFlow()

private fun resolveRecaptchaSiteKey(context: Context): String? {
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    if (resId == 0) return null
    return context.getString(resId).takeIf { it.isNotBlank() }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    synchronized(appCheckLock) {
        try {
            val appContext = context.applicationContext ?: context
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }

            val debugToken = if (BuildConfig.DEBUG) intent?.getStringExtra(DEBUG_TOKEN_EXTRA) else null
            if (providerInstalled && debugToken.isNullOrEmpty()) {
                return
            }

            val appCheck = FirebaseAppCheck.getInstance()
            appCheck.setTokenAutoRefreshEnabled(true)

            if (BuildConfig.DEBUG) {
                val persistenceKey = FirebaseApp.getInstance().persistenceKey
                val debugPrefs = appContext.getSharedPreferences(
                    "$DEBUG_STORE_PREFIX$persistenceKey",
                    Context.MODE_PRIVATE
                )
                val metaPrefs = appContext.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)

                if (!debugToken.isNullOrEmpty()) {
                    debugPrefs.edit()
                        .putString(DEBUG_SECRET_KEY, debugToken)
                        .commit()
                    metaPrefs.edit()
                        .putBoolean(META_INTENT_TOKEN_SET, true)
                        .commit()
                    appCheck.installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    providerInstalled = true
                    Log.d(TAG, "DebugAppCheckProviderFactory installed from Intent debug token.")
                } else if (
                    metaPrefs.getBoolean(META_INTENT_TOKEN_SET, false) &&
                    !debugPrefs.getString(DEBUG_SECRET_KEY, null).isNullOrEmpty()
                ) {
                    appCheck.installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    providerInstalled = true
                    Log.d(TAG, "DebugAppCheckProviderFactory installed from persisted harness token.")
                } else {
                    val siteKey = resolveRecaptchaSiteKey(appContext)
                    if (siteKey != null) {
                        appCheck.installAppCheckProviderFactory(
                            RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                        )
                        providerInstalled = true
                        Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                    } else {
                        appCheck.installAppCheckProviderFactory(
                            DebugAppCheckProviderFactory.getInstance()
                        )
                        providerInstalled = true
                        Log.w(TAG, "No debug token or recaptcha_site_key; using DebugAppCheckProviderFactory.")
                    }
                }
            } else {
                val siteKey = resolveRecaptchaSiteKey(appContext)
                if (siteKey != null) {
                    appCheck.installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    providerInstalled = true
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
                } else {
                    Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Firebase App Check", e)
        }
    }
}

fun markAppCheckHealthy() {
    _appCheckStatusFlow.value = AppCheckTokenStatus(
        isValid = true,
        detail = "Ulinzi wa AI uko tayari",
    )
}

fun reportAppCheckIssue(detail: String) {
    _appCheckStatusFlow.value = AppCheckTokenStatus(
        isValid = false,
        detail = detail,
    )
}

private fun parseJwtExpirationMs(token: String): Long? {
    val parts = token.split('.')
    if (parts.size != 3) return null
    return try {
        val payloadJson = String(
            Base64.decode(parts[1], Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            Charsets.UTF_8,
        )
        val expSec = JSONObject(payloadJson).optLong("exp", 0L)
        if (expSec > 0L) expSec * 1000L else null
    } catch (_: Exception) {
        null
    }
}

private fun isValidAppCheckJwt(token: String): Boolean {
    if (token.isBlank() || token.length < 80) return false
    val parts = token.split('.')
    if (parts.size != 3 || parts.any { it.isBlank() }) return false
    if (decodeAppCheckDummyError(token) != null) return false
    val expMs = parseJwtExpirationMs(token)
    if (expMs != null && expMs <= System.currentTimeMillis() + TOKEN_EXPIRY_SAFETY_MARGIN_MS) {
        return false
    }
    return true
}

private fun decodeAppCheckDummyError(token: String): String? {
    if (token.isBlank() || token.count { it == '.' } >= 2) return null
    return try {
        val decoded = String(
            Base64.decode(token, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            Charsets.UTF_8,
        )
        if (decoded.trim().startsWith("{")) {
            val json = JSONObject(decoded)
            json.optString("error").takeIf { it.isNotBlank() } ?: decoded
        } else {
            null
        }
    } catch (_: Exception) {
        null
    }
}

private fun isNetworkReady(context: Context): Boolean {
    return try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: SecurityException) {
        true
    } catch (_: Exception) {
        true
    }
}

private fun formatAppCheckErrorDetail(rawError: String): String {
    val lower = rawError.lowercase()
    return when {
        "too many attempts" in lower || "too many requests" in lower || "429" in lower ->
            "Google reCAPTCHA ilipata maombi mengi awali (Too many attempts). Subiri kidogo bila kubofya tena mfululizo."
        "network" in lower || "timeout" in lower || "timed out" in lower || "unable to resolve" in lower ->
            "Mtandao haupo imara kwa muda huu (Network Error)."
        else -> rawError.ifBlank { "Uthibitisho wa App Check umeshindikana." }
    }
}

/**
 * Performs a single non-forced check using Firebase SDK's native token cache.
 * Never installs loops or forced refreshes that can trigger Google rate limits.
 */
suspend fun checkAppCheckHealth(context: Context): AppCheckTokenStatus = checkMutex.withLock {
    val appContext = context.applicationContext ?: context
    configureAppCheck(appContext, null)

    if (!isNetworkReady(appContext)) {
        val status = AppCheckTokenStatus(
            isValid = false,
            detail = "Hakuna intaneti sasa hivi. Washa Wi-Fi au Data kisha ujaribu.",
        )
        _appCheckStatusFlow.value = status
        return@withLock status
    }

    return@withLock try {
        val result = FirebaseAppCheck.getInstance()
            .getAppCheckToken(false)
            .await()
        val token = result.token
        if (isValidAppCheckJwt(token)) {
            val status = AppCheckTokenStatus(
                isValid = true,
                detail = "Ulinzi wa AI uko tayari",
                expiresAtMs = parseJwtExpirationMs(token),
            )
            _appCheckStatusFlow.value = status
            status
        } else {
            val raw = decodeAppCheckDummyError(token) ?: "Tokeni si halali"
            val status = AppCheckTokenStatus(
                isValid = false,
                detail = formatAppCheckErrorDetail(raw),
            )
            _appCheckStatusFlow.value = status
            status
        }
    } catch (e: Exception) {
        val raw = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        val status = AppCheckTokenStatus(
            isValid = false,
            detail = formatAppCheckErrorDetail(raw),
        )
        _appCheckStatusFlow.value = status
        status
    }
}
