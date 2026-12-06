package com.example.security

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.tasks.await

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
                        Log.d(TAG, "RecaptchaAppCheckProviderFactory installed for physical device.")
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

suspend fun refreshAppCheckToken(forceRefresh: Boolean = true): Boolean {
    return try {
        val tokenResult = FirebaseAppCheck.getInstance()
            .getAppCheckToken(forceRefresh)
            .await()
        tokenResult.token.isNotBlank()
    } catch (e: Exception) {
        Log.w(TAG, "App Check token refresh failed: ${e.message}", e)
        false
    }
}
