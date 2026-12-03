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
    private const val KEY_LANGUAGE_CHOSEN = "language_chosen"
    private const val KEY_LANGUAGE_DETECTED = "language_detected"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_BUDGET = "monthly_budget"

    const val LANG_BN = "bn"
    const val LANG_EN = "en"

    /** Theme choices: follow the device (default), always light, always dark. */
    const val THEME_SYSTEM = 0
    const val THEME_LIGHT = 1
    const val THEME_DARK = 2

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

    /** App language ("bn" or "en"). English until first-run detection runs. */
    fun language(): String = prefs.getString(KEY_LANGUAGE, LANG_EN) ?: LANG_EN

    /** True once the user has picked a language in the app themselves. */
    fun hasChosenLanguage(): Boolean = prefs.getBoolean(KEY_LANGUAGE_CHOSEN, false)

    /** True once first-run region detection has produced a language. */
    fun hasDetectedLanguage(): Boolean = prefs.getBoolean(KEY_LANGUAGE_DETECTED, false)

    /** Stores the user's explicit language choice. */
    fun setLanguage(lang: String) {
        prefs.edit()
            .putString(KEY_LANGUAGE, lang)
            .putBoolean(KEY_LANGUAGE_CHOSEN, true)
            .putBoolean(KEY_LANGUAGE_DETECTED, true)
            .apply()
    }

    /** Stores the first-run detected language (not a user choice). */
    fun setDetectedLanguage(lang: String) {
        prefs.edit()
            .putString(KEY_LANGUAGE, lang)
            .putBoolean(KEY_LANGUAGE_DETECTED, true)
            .apply()
    }

    fun isBengali(): Boolean = language() == LANG_BN

    // ---------- Theme ----------

    /** One of THEME_SYSTEM / THEME_LIGHT / THEME_DARK. Default: follow device. */
    fun themeMode(): Int = prefs.getInt(KEY_THEME_MODE, THEME_SYSTEM)

    fun setThemeMode(mode: Int) {
        prefs.edit().putInt(KEY_THEME_MODE, mode).apply()
    }

    // ---------- Monthly budget ----------

    /** Monthly expense budget in taka; 0 means "not set". */
    fun budget(): Double = prefs.getFloat(KEY_BUDGET, 0f).toDouble()

    fun setBudget(amount: Double) {
        prefs.edit().putFloat(KEY_BUDGET, amount.toFloat()).apply()
    }
}
