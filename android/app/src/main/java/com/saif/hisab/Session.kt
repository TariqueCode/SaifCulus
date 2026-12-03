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
    private const val KEY_CREATED_AT = "created_at"
    private const val KEY_GUEST_ENTERED = "guest_entered"
    private const val KEY_LAST_SYNC = "last_sync"
    private const val KEY_LANGUAGE = "language"
    private const val KEY_LANGUAGE_CHOSEN = "language_chosen"
    private const val KEY_LANGUAGE_DETECTED = "language_detected"
    // v3 language flags. These use NEW key names on purpose: no v1/v2 install
    // has them, so every upgrade reads them as "not set" and gets the one-time
    // region detection on first v3 launch — even though those versions already
    // persisted a language value (the v2 detection was skipped for upgraders
    // because it keyed off values the old versions had already written).
    private const val KEY_USER_CHOSEN_LANGUAGE = "user_chosen_language"
    private const val KEY_REGION_DETECTED = "region_detected_v3"
    // 3.2.3 language flag. The v3 flag above could be poisoned: the old
    // background IP lookup marked detection "done" even when it stored
    // English (foreign-geolocated egress IP, raced lookup), and
    // HisabApp.resolveLanguage then never ran detection again for anyone
    // who hadn't personally chosen a language. This fresh key reads
    // "not set" on every existing install, so the one-time detection
    // re-runs once for all non-choosers under the fixed rules.
    private const val KEY_REGION_DETECTED_V323 = "region_detected_v323"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_COLOR_THEME = "color_theme"
    private const val KEY_BUDGET = "monthly_budget"

    const val LANG_BN = "bn"
    const val LANG_EN = "en"

    /** Theme choices: follow the device (default), always light, always dark. */
    const val THEME_SYSTEM = 0
    const val THEME_LIGHT = 1
    const val THEME_DARK = 2

    /** Color themes (independent of the light/dark mode). Emerald = default. */
    const val COLOR_EMERALD = 0
    const val COLOR_RED = 1
    /** Picker label is "Teal" since 3.2.3 (was Blue — it duplicated the
     *  azure brand default). Constant name/key kept so saved prefs work. */
    const val COLOR_BLUE = 2
    const val COLOR_GREEN = 3
    const val COLOR_YELLOW = 4
    const val COLOR_PINK = 5
    const val COLOR_PURPLE = 6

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

    /** Account creation timestamp ("YYYY-MM-DD HH:MM:SS") from the server
     *  profile; null until the first successful profile fetch. */
    fun memberSince(): String? = prefs.getString(KEY_CREATED_AT, null)

    /**
     * Caches the server profile (profile.php) into the session: display name
     * and username are refreshed from the server copy, and the member-since
     * timestamp is remembered for the profile screen.
     */
    fun saveProfile(name: String?, username: String?, createdAt: String?) {
        val edit = prefs.edit()
        if (!name.isNullOrEmpty()) edit.putString(KEY_NAME, name)
        if (!username.isNullOrEmpty()) edit.putString(KEY_USERNAME, username)
        if (!createdAt.isNullOrEmpty()) edit.putString(KEY_CREATED_AT, createdAt)
        edit.apply()
    }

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
            .remove(KEY_CREATED_AT)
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
            .putBoolean(KEY_USER_CHOSEN_LANGUAGE, true)
            .apply()
    }

    /**
     * True only when the user has explicitly picked a language in the app
     * (v3 flag — upgrades from v1/v2 read false even if a language value was
     * inherited). An explicit choice permanently stops auto-detection.
     */
    fun hasUserChosenLanguage(): Boolean =
        prefs.getBoolean(KEY_USER_CHOSEN_LANGUAGE, false)

    /** True once the one-time v3 region detection has produced a result. */
    fun hasRegionDetected(): Boolean = prefs.getBoolean(KEY_REGION_DETECTED, false)

    /** Records that the one-time v3 region detection has finished. */
    fun markRegionDetected() {
        prefs.edit().putBoolean(KEY_REGION_DETECTED, true).apply()
    }

    /** True once the one-time 3.2.3 region detection has produced a result. */
    fun hasRegionDetectedV323(): Boolean =
        prefs.getBoolean(KEY_REGION_DETECTED_V323, false)

    /** Records that the one-time 3.2.3 region detection has finished.
     *  Also sets the legacy v3 flag so the two never disagree. */
    fun markRegionDetectedV323() {
        prefs.edit()
            .putBoolean(KEY_REGION_DETECTED_V323, true)
            .putBoolean(KEY_REGION_DETECTED, true)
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

    // ---------- Color theme ----------

    /** One of COLOR_EMERALD … COLOR_PURPLE. Default: COLOR_EMERALD (the
     *  brand theme, shown in the picker as "SaifCulus"; the constant name is
     *  kept so saved preferences keep working). */
    fun colorTheme(): Int = prefs.getInt(KEY_COLOR_THEME, COLOR_EMERALD)

    fun setColorTheme(color: Int) {
        prefs.edit().putInt(KEY_COLOR_THEME, color).apply()
    }

    // ---------- Monthly budget ----------

    /** Monthly expense budget in taka; 0 means "not set". */
    fun budget(): Double = prefs.getFloat(KEY_BUDGET, 0f).toDouble()

    fun setBudget(amount: Double) {
        prefs.edit().putFloat(KEY_BUDGET, amount.toFloat()).apply()
    }
}
