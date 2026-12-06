package com.example.security

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.delay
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
private const val META_RATE_LIMITED_UNTIL_MS = "rate_limited_until_ms"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private const val RATE_LIMIT_COOLDOWN_MS = 45_000L
private const val TOKEN_EXPIRY_SAFETY_MARGIN_MS = 15_000L

data class AppCheckTokenStatus(
    val isValid: Boolean,
    val detail: String,
    val expiresAtMs: Long? = null,
)

private val appCheckLock = Any()
private val tokenMutex = Mutex()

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

fun configureAppCheck(context: Context, intent: Intent?, forceReinstall: Boolean = false) {
    synchronized(appCheckLock) {
        try {
            val appContext = context.applicationContext ?: context
            if (FirebaseApp.getApps(appContext).isEmpty()) {
                FirebaseApp.initializeApp(appContext)
            }

            val debugToken = if (BuildConfig.DEBUG) intent?.getStringExtra(DEBUG_TOKEN_EXTRA) else null
            if (providerInstalled && !forceReinstall && debugToken.isNullOrEmpty()) {
                return
            }

            val appCheck = FirebaseAppCheck.getInstance()
            appCheck.setTokenAutoRefreshEnabled(false)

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
                        Log.d(TAG, "RecaptchaAppCheckProviderFactory installed for physical device (force=$forceReinstall).")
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
                    Log.d(TAG, "RecaptchaAppCheckProviderFactory installed (force=$forceReinstall).")
                } else {
                    Log.e(TAG, "recaptcha_site_key string resource not found or blank in package.")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Firebase App Check", e)
        }
    }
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

private fun isRateLimitMessage(message: String): Boolean {
    val lower = message.lowercase()
    return "too many attempts" in lower ||
        "too many requests" in lower ||
        "rate limit" in lower ||
        "429" in lower
}

private fun isNetworkErrorMessage(message: String): Boolean {
    val lower = message.lowercase()
    return "network" in lower ||
        "timeout" in lower ||
        "timed out" in lower ||
        "unable to resolve host" in lower ||
        "failed to connect" in lower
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

private suspend fun waitForNetworkReady(context: Context, maxWaitMs: Long = 3_500L): Boolean {
    if (isNetworkReady(context)) return true
    val deadline = System.currentTimeMillis() + maxWaitMs
    while (System.currentTimeMillis() < deadline) {
        delay(350L)
        if (isNetworkReady(context)) return true
    }
    return isNetworkReady(context)
}

private suspend fun fetchSingleAppCheckAttempt(forceRefresh: Boolean): Result<AppCheckTokenStatus> {
    return try {
        val result = FirebaseAppCheck.getInstance()
            .getAppCheckToken(forceRefresh)
            .await()
        val token = result.token
        if (isValidAppCheckJwt(token)) {
            Result.success(
                AppCheckTokenStatus(
                    isValid = true,
                    detail = "Ulinzi wa AI uko tayari",
                    expiresAtMs = parseJwtExpirationMs(token),
                )
            )
        } else {
            val dummyErr = decodeAppCheckDummyError(token)
            val detail = if (dummyErr != null) {
                "SDK error: $dummyErr"
            } else {
                "Tokeni si JWT halali (len=${token.length})"
            }
            Result.failure(IllegalStateException(detail))
        }
    } catch (e: Exception) {
        val msg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
        Result.failure(IllegalStateException(msg, e))
    }
}

suspend fun ensureValidAppCheckToken(
    context: Context,
    forceRefresh: Boolean = false,
): AppCheckTokenStatus = tokenMutex.withLock {
    val appContext = context.applicationContext ?: context
    configureAppCheck(appContext, null, forceReinstall = false)

    val metaPrefs = appContext.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()

    // 1. Always try cached/non-forced token first so we never burn reCAPTCHA quota unnecessarily
    if (!forceRefresh) {
        val cachedAttempt = fetchSingleAppCheckAttempt(forceRefresh = false)
        cachedAttempt.getOrNull()?.let { validStatus ->
            metaPrefs.edit().remove(META_RATE_LIMITED_UNTIL_MS).apply()
            _appCheckStatusFlow.value = validStatus
            return@withLock validStatus
        }

        val errMsg = cachedAttempt.exceptionOrNull()?.message.orEmpty()
        if (isRateLimitMessage(errMsg)) {
            val until = now + RATE_LIMIT_COOLDOWN_MS
            metaPrefs.edit().putLong(META_RATE_LIMITED_UNTIL_MS, until).apply()
            val status = AppCheckTokenStatus(
                isValid = false,
                detail = "reCAPTCHA imepumzika kwa muda (Too many attempts). Subiri ~dakika 1.",
            )
            _appCheckStatusFlow.value = status
            return@withLock status
        }
    }

    // 2. Respect active rate-limit cooldown without hammering reCAPTCHA
    val rateLimitedUntil = metaPrefs.getLong(META_RATE_LIMITED_UNTIL_MS, 0L)
    if (now < rateLimitedUntil) {
        val fallbackCached = fetchSingleAppCheckAttempt(forceRefresh = false).getOrNull()
        if (fallbackCached != null) {
            metaPrefs.edit().remove(META_RATE_LIMITED_UNTIL_MS).apply()
            _appCheckStatusFlow.value = fallbackCached
            return@withLock fallbackCached
        }
        val waitSec = ((rateLimitedUntil - now) / 1000L).coerceAtLeast(1L)
        val status = AppCheckTokenStatus(
            isValid = false,
            detail = "reCAPTCHA inasubiri kupoa (${waitSec}s) baada ya maombi mengi.",
        )
        _appCheckStatusFlow.value = status
        return@withLock status
    }

    // 3. Ensure network is actually up before sending a live token request
    if (!waitForNetworkReady(appContext, maxWaitMs = 3_500L)) {
        val status = AppCheckTokenStatus(
            isValid = false,
            detail = "Hakuna intaneti thabiti sasa hivi (Network offline).",
        )
        _appCheckStatusFlow.value = status
        return@withLock status
    }

    // 4. Perform a single calm recovery attempt without rapid multi-reinstall loops
    if (forceRefresh) {
        val directRefresh = fetchSingleAppCheckAttempt(forceRefresh = true)
        directRefresh.getOrNull()?.let { validStatus ->
            metaPrefs.edit().remove(META_RATE_LIMITED_UNTIL_MS).apply()
            _appCheckStatusFlow.value = validStatus
            return@withLock validStatus
        }
        val refreshErr = directRefresh.exceptionOrNull()?.message.orEmpty()
        if (isRateLimitMessage(refreshErr)) {
            metaPrefs.edit().putLong(META_RATE_LIMITED_UNTIL_MS, System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS).apply()
            val status = AppCheckTokenStatus(
                isValid = false,
                detail = "reCAPTCHA imepumzika kwa muda (Too many attempts). Subiri ~dakika 1.",
            )
            _appCheckStatusFlow.value = status
            return@withLock status
        }
        if (!isNetworkErrorMessage(refreshErr)) {
            configureAppCheck(appContext, null, forceReinstall = true)
            delay(800L)
            val afterReinstall = fetchSingleAppCheckAttempt(forceRefresh = true)
            afterReinstall.getOrNull()?.let { validStatus ->
                metaPrefs.edit().remove(META_RATE_LIMITED_UNTIL_MS).apply()
                _appCheckStatusFlow.value = validStatus
                return@withLock validStatus
            }
            val finalErr = afterReinstall.exceptionOrNull()?.message ?: refreshErr
            if (isRateLimitMessage(finalErr)) {
                metaPrefs.edit().putLong(META_RATE_LIMITED_UNTIL_MS, System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS).apply()
            }
            val status = AppCheckTokenStatus(isValid = false, detail = finalErr)
            _appCheckStatusFlow.value = status
            return@withLock status
        }
        val status = AppCheckTokenStatus(isValid = false, detail = refreshErr)
        _appCheckStatusFlow.value = status
        return@withLock status
    }

    // Non-forced initial path failed due to transient network or stuck SDK state: wait gently & try ONCE
    delay(1_500L)
    if (!isNetworkReady(appContext)) {
        val status = AppCheckTokenStatus(
            isValid = false,
            detail = "Mtandao unasuasua (Network Error). Jaribu tena mtandao ukitulia.",
        )
        _appCheckStatusFlow.value = status
        return@withLock status
    }

    val retryAttempt = fetchSingleAppCheckAttempt(forceRefresh = false)
    retryAttempt.getOrNull()?.let { validStatus ->
        metaPrefs.edit().remove(META_RATE_LIMITED_UNTIL_MS).apply()
        _appCheckStatusFlow.value = validStatus
        return@withLock validStatus
    }

    val retryErr = retryAttempt.exceptionOrNull()?.message ?: "Imeshindikana kuthibitisha App Check."
    if (isRateLimitMessage(retryErr)) {
        metaPrefs.edit().putLong(META_RATE_LIMITED_UNTIL_MS, System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS).apply()
    }
    val finalStatus = AppCheckTokenStatus(isValid = false, detail = retryErr)
    _appCheckStatusFlow.value = finalStatus
    return@withLock finalStatus
}

suspend fun refreshAppCheckToken(forceRefresh: Boolean = false): Boolean {
    return try {
        val appContext = FirebaseApp.getInstance().applicationContext
        ensureValidAppCheckToken(appContext, forceRefresh = forceRefresh).isValid
    } catch (e: Exception) {
        Log.w(TAG, "App Check token refresh failed: ${e.message}", e)
        false
    }
}
