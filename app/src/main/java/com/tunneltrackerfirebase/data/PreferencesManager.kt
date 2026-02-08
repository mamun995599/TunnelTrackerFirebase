package com.tunneltrackerfirebase.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class PreferencesManager(context: Context) {

    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "tunnel_tracker_firebase_prefs",
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    companion object {
        private const val KEY_FIREBASE_URL = "firebase_url"
        private const val KEY_SETUP_COMPLETE = "setup_complete"
        private const val KEY_LAST_URL = "last_url"
        private const val KEY_CUSTOM_PATH = "custom_path"
    }

    fun saveFirebaseUrl(url: String) {
        prefs.edit().putString(KEY_FIREBASE_URL, url).apply()
    }

    fun getFirebaseUrl(): String? {
        return prefs.getString(KEY_FIREBASE_URL, null)
    }

    fun setSetupComplete(complete: Boolean) {
        prefs.edit().putBoolean(KEY_SETUP_COMPLETE, complete).apply()
    }

    fun isSetupComplete(): Boolean {
        val url = getFirebaseUrl()
        val complete = prefs.getBoolean(KEY_SETUP_COMPLETE, false)
        return complete && url != null && url.isNotBlank()
    }

    fun saveLastUrl(url: String) {
        prefs.edit().putString(KEY_LAST_URL, url).apply()
    }

    fun getLastUrl(): String? {
        return prefs.getString(KEY_LAST_URL, null)
    }

    fun saveCustomPath(path: String) {
        prefs.edit().putString(KEY_CUSTOM_PATH, path).apply()
    }

    fun getCustomPath(): String? {
        return prefs.getString(KEY_CUSTOM_PATH, null)
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}