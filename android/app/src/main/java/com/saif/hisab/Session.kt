package com.saif.hisab

import android.content.Context
import android.content.SharedPreferences

/**
 * App preferences in SharedPreferences: login session (token + user info),
 * guest-mode flag, cloud-sync watermark and the in-app language.
 */
object Session {
    private const val PREFS_NAME = "hisab_prefs"
    private const val KEY_TOKEN = "token"
    private const val KEY_NAME = "name"
    private const val KEY_USERNAME = "username"
    private const val KEY_GUEST_ENTERED = "guest_entered"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_LANGUAGE = "language"

    const val LANG_BN = "bn"
    const val LANG_EN = "en"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    // ---------- Auth session ----------

    fun save(token: String, name: String, username: String) {
        prefs.edit()
            .putString(KEY_TOKEN, token)
            .putString(KEY_NAME, name)
            .putString(KEY_USERNAME, username)
            .apply()
    }

    fun token(): String? = prefs.getString(KEY_TOKEN, null)

    fun displayName(): String? = prefs.getString(KEY_NAME, null)

    fun username(): String? = prefs.getString(KEY_USERNAME, null)

    fun isLoggedIn(): Boolean = !token().isNullOrEmpty()

    /**
     * Logs out: removes only the auth keys and the sync watermark (a different
     * account must re-sync from scratch). Local Room data and the chosen
     * language are kept.
     */
    fun clear() {
        prefs.edit()
            .remove(KEY_TOKEN)
            .remove(KEY_NAME)
            .remove(KEY_USERNAME)
            .remove(KEY_LAST_SYNC)
            .remove(KEY_GUEST_ENTERED)
            .apply()
    }

    // ---------- Guest mode ----------

    fun setGuestEntered(entered: Boolean) {
        prefs.edit().putBoolean(KEY_GUEST_ENTERED, entered).apply()
    }

    fun hasEnteredGuest(): Boolean = prefs.getBoolean(KEY_GUEST_ENTERED, false)

    // ---------- Sync ----------

    fun lastSync(): String? = prefs.getString(KEY_LAST_SYNC, null)?.takeIf { it.isNotEmpty() }

    fun setLastSync(serverTime: String) {
        prefs.edit().putString(KEY_LAST_SYNC, serverTime).apply()
    }

    // ---------- Language ----------

    /** App language ("bn" or "en"). Defaults to Bengali, the app's original language. */
    fun language(): String = prefs.getString(KEY_LANGUAGE, LANG_BN) ?: LANG_BN

    fun setLanguage(lang: String) {
        prefs.edit().putString(KEY_LANGUAGE, lang).apply()
    }

    fun isBengali(): Boolean = language() == LANG_BN
}
