package com.example.security

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val META_PREFS_NAME = "denchat_appcheck_meta"
private const val META_INTENT_TOKEN_SET = "intent_debug_token_set"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

data class AppCheckTokenStatus(
    val isValid: Boolean,
    val detail: String,
)

private val appCheckLock = Any()
@Volatile
private var providerInstalled = false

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

private fun isValidAppCheckJwt(token: String): Boolean {
    if (token.isBlank() || token.length < 80) return false
    val parts = token.split('.')
    if (parts.size != 3 || parts.any { it.isBlank() }) return false
    return decodeAppCheckDummyError(token) == null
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

suspend fun ensureValidAppCheckToken(
    context: Context,
    forceRefresh: Boolean = false,
): AppCheckTokenStatus {
    val appContext = context.applicationContext ?: context
    configureAppCheck(appContext, null, forceReinstall = false)

    var lastError = "Tokeni haikupatikana"
    val attempts = listOf(
        forceRefresh to 0L,
        true to 750L,
        true to 1400L,
    )

    for ((index, attempt) in attempts.withIndex()) {
        val (shouldForceRefresh, delayBeforeMs) = attempt
        if (index > 0) {
            configureAppCheck(appContext, null, forceReinstall = true)
            delay(delayBeforeMs)
        }
        try {
            val result = FirebaseAppCheck.getInstance()
                .getAppCheckToken(shouldForceRefresh)
                .await()
            val token = result.token
            if (isValidAppCheckJwt(token)) {
                return AppCheckTokenStatus(isValid = true, detail = "OK")
            }
            val dummyErr = decodeAppCheckDummyError(token)
            lastError = if (dummyErr != null) {
                "SDK error: $dummyErr"
            } else {
                "Tokeni si JWT halali (len=${token.length})"
            }
            Log.w(TAG, "App Check attempt #${index + 1} returned non-JWT token: $lastError")
        } catch (e: Exception) {
            lastError = e.localizedMessage ?: e.javaClass.simpleName
            Log.w(TAG, "App Check attempt #${index + 1} threw: $lastError", e)
        }
    }

    return AppCheckTokenStatus(isValid = false, detail = lastError)
}

suspend fun refreshAppCheckToken(forceRefresh: Boolean = true): Boolean {
    return try {
        val appContext = FirebaseApp.getInstance().applicationContext
        ensureValidAppCheckToken(appContext, forceRefresh = forceRefresh).isValid
    } catch (e: Exception) {
        Log.w(TAG, "App Check token refresh failed: ${e.message}", e)
        false
    }
}
