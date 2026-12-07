package com.example.security

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val META_PREFS_NAME = "denchat_appcheck_meta"
private const val META_INTENT_TOKEN_SET = "intent_debug_token_set"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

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
            // Disable background auto-refresh timers so idle NotificationListenerService
            // never polls reCAPTCHA in the background when no messages are being sent.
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

fun isNetworkReady(context: Context): Boolean {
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

fun isAppCheckOrAttestationError(error: Throwable): Boolean =
    generateSequence(error) { it.cause }
        .any { cause ->
            val msg = cause.message.orEmpty().lowercase()
            "app check" in msg ||
                "appcheck" in msg ||
                "attestation" in msg ||
                "too many attempts" in msg ||
                Regex("\\b403\\b").containsMatchIn(msg)
        }

fun formatAiFailureMessage(context: Context, error: Throwable): String {
    val appContext = context.applicationContext ?: context
    if (!isNetworkReady(appContext)) {
        return "Hakuna intaneti sasa hivi. Washa Wi-Fi au Data kisha ujaribu."
    }

    val messages = generateSequence(error) { it.cause }
        .mapNotNull { it.message?.trim()?.takeIf { msg -> msg.isNotEmpty() } }
        .toList()
    val combinedLower = messages.joinToString(" | ").lowercase()
    val primaryMsg = messages.firstOrNull().orEmpty()

    return when {
        "app attestation failed" in combinedLower ||
            ("403" in combinedLower && "attestation" in combinedLower) ->
            "Uthibitisho wa App Check umekataliwa na seva (403 App attestation failed)."

        "too many attempts" in combinedLower || "too many requests" in combinedLower ->
            "Uthibitisho wa Google umezuiwa kwa muda (Too many attempts). Subiri dakika 1–2 bila kutuma meseji kisha ujaribu tena."

        "app check" in combinedLower || "appcheck" in combinedLower || Regex("\\b403\\b").containsMatchIn(combinedLower) ->
            "Uthibitisho wa App Check umeshindikana: ${primaryMsg.ifBlank { "HTTP 403" }}"

        generateSequence(error) { it.cause }.any { it is java.io.IOException } ||
            "unable to resolve" in combinedLower ||
            "network" in combinedLower ||
            "timeout" in combinedLower ||
            "timed out" in combinedLower ->
            "Mtandao haupo imara kwa muda huu (Network Error). Jaribu tena."

        else -> primaryMsg.ifBlank { "Hitilafu imetokea wakati wa kujibu." }
    }
}
