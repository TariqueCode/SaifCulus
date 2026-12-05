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

    // PIN app lock: only a salted SHA-256 hash of the PIN is ever stored,
    // together with its random salt and the on/off flag — never the PIN.
    private const val KEY_PIN_SALT = "pin_salt"
    private const val KEY_PIN_HASH = "pin_hash"
    private const val KEY_PIN_ENABLED = "pin_enabled"
    private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"

    // In-app update check: last check timestamp + the version code the
    // user already dismissed (so each version is offered at most once).
    private const val KEY_UPDATE_LAST_CHECK = "update_last_check"
    private const val KEY_UPDATE_DISMISSED = "update_dismissed_code"
    private const val KEY_UPDATE_DL_ID = "update_dl_id"
    private const val KEY_UPDATE_DL_CODE = "update_dl_code"
    private const val KEY_UPDATE_DL_NAME = "update_dl_name"
    private const val KEY_UPDATE_DL_URL = "update_dl_url"
    private const val KEY_UPDATE_PENDING_DL = "update_pending_dl"
    private const val KEY_UPDATE_PENDING_INSTALL = "update_pending_install"
    private const val KEY_REMINDER_ENABLED = "reminder_enabled"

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
    /** Glass (v3.2.14): translucent aqua "water" theme. */
    const val COLOR_GLASS = 7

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

    /** One of COLOR_EMERALD … COLOR_GLASS. Default: COLOR_EMERALD (the
     *  azure brand theme, shown in the picker as "Blue" since 3.2.14; the
     *  constant name is kept so saved preferences keep working). */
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

    // ---------- PIN app lock ----------

    /** True once a PIN has been set (a salted hash exists). */
    fun hasPin(): Boolean = !prefs.getString(KEY_PIN_HASH, null).isNullOrEmpty()

    /** Whether the app-lock feature is switched on. */
    fun pinEnabled(): Boolean = prefs.getBoolean(KEY_PIN_ENABLED, false)

    fun setPinEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_PIN_ENABLED, enabled).apply()
    }

    /**
     * Stores a new PIN as a salted SHA-256 hash: a fresh 16-byte random
     * salt per PIN, hash = SHA-256(salt ‖ PIN). The PIN itself is never
     * persisted anywhere.
     */
    fun setPin(pin: String) {
        val salt = ByteArray(16)
        java.security.SecureRandom().nextBytes(salt)
        prefs.edit()
            .putString(KEY_PIN_SALT, android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .putString(KEY_PIN_HASH, hashPin(salt, pin))
            .apply()
    }

    /** Constant-shape verification: recomputes the salted hash and compares. */
    fun verifyPin(pin: String): Boolean {
        val saltB64 = prefs.getString(KEY_PIN_SALT, null) ?: return false
        val expected = prefs.getString(KEY_PIN_HASH, null) ?: return false
        val salt = try {
            android.util.Base64.decode(saltB64, android.util.Base64.NO_WRAP)
        } catch (e: Exception) {
            return false
        }
        val actual = hashPin(salt, pin)
        return java.security.MessageDigest.isEqual(
            actual.toByteArray(Charsets.UTF_8),
            expected.toByteArray(Charsets.UTF_8)
        )
    }

    /** Removes the PIN entirely (hash, salt and the enabled flag). */
    fun clearPin() {
        prefs.edit()
            .remove(KEY_PIN_SALT)
            .remove(KEY_PIN_HASH)
            .remove(KEY_PIN_ENABLED)
            .remove(KEY_BIOMETRIC_ENABLED)
            .apply()
    }

    // ---------- Biometric unlock (companion to the PIN lock) ----------

    /**
     * Whether fingerprint/face unlock is offered on the lock screen. Only
     * meaningful while the PIN lock is on; stored separately so the user's
     * preference survives PIN changes. Prompt-only authentication is used
     * (no KeyStore binding), so this flag is all the state there is.
     */
    fun biometricEnabled(): Boolean = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false)

    // ---------- Daily reminder (v3.2.10) ----------

    fun reminderEnabled(): Boolean = prefs.getBoolean(KEY_REMINDER_ENABLED, false)

    fun setReminderEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDER_ENABLED, enabled).apply()
    }

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
    }

    private fun hashPin(salt: ByteArray, pin: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        digest.update(salt)
        val hash = digest.digest(pin.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }

    // ---------- In-app update check ----------

    /** Wall-clock time of the last update check (0 = never). */
    fun lastUpdateCheck(): Long = prefs.getLong(KEY_UPDATE_LAST_CHECK, 0L)

    fun setLastUpdateCheck(timeMs: Long) {
        prefs.edit().putLong(KEY_UPDATE_LAST_CHECK, timeMs).apply()
    }

    /** Version code whose update offer the user already dismissed (0 = none). */
    fun dismissedUpdateCode(): Int = prefs.getInt(KEY_UPDATE_DISMISSED, 0)

    fun setDismissedUpdateCode(code: Int) {
        prefs.edit().putInt(KEY_UPDATE_DISMISSED, code).apply()
    }

    // --- In-app updater state (v3.2.17) ---

    /** DownloadManager id of the in-flight/finished update download (-1 = none). */
    fun pendingDownloadId(): Long = prefs.getLong(KEY_UPDATE_DL_ID, UpdateDownloader.NO_DOWNLOAD_ID)

    fun pendingDownloadCode(): Int = prefs.getInt(KEY_UPDATE_DL_CODE, 0)

    fun pendingDownloadName(): String = prefs.getString(KEY_UPDATE_DL_NAME, "") ?: ""

    fun pendingDownloadUrl(): String = prefs.getString(KEY_UPDATE_DL_URL, "") ?: ""

    /** True while a download is waiting for the install permission to be granted. */
    fun pendingDownload(): Boolean = prefs.getBoolean(KEY_UPDATE_PENDING_DL, false)

    /** True while an install is waiting for the install permission to be granted. */
    fun pendingInstall(): Boolean = prefs.getBoolean(KEY_UPDATE_PENDING_INSTALL, false)

    fun setPendingDownload(id: Long, code: Int, name: String, url: String) {
        prefs.edit()
            .putLong(KEY_UPDATE_DL_ID, id)
            .putInt(KEY_UPDATE_DL_CODE, code)
            .putString(KEY_UPDATE_DL_NAME, name)
            .putString(KEY_UPDATE_DL_URL, url)
            .apply()
    }

    /** Remember a download request to start once the permission is granted. */
    fun setPendingDownloadRequest(code: Int, name: String, url: String) {
        prefs.edit()
            .putInt(KEY_UPDATE_DL_CODE, code)
            .putString(KEY_UPDATE_DL_NAME, name)
            .putString(KEY_UPDATE_DL_URL, url)
            .putBoolean(KEY_UPDATE_PENDING_DL, true)
            .apply()
    }

    fun setPendingDownload(pending: Boolean) {
        prefs.edit().putBoolean(KEY_UPDATE_PENDING_DL, pending).apply()
    }

    fun setPendingInstall(pending: Boolean) {
        prefs.edit().putBoolean(KEY_UPDATE_PENDING_INSTALL, pending).apply()
    }

    fun clearPendingDownload() {
        prefs.edit()
            .remove(KEY_UPDATE_DL_ID)
            .remove(KEY_UPDATE_DL_CODE)
            .remove(KEY_UPDATE_DL_NAME)
            .remove(KEY_UPDATE_DL_URL)
            .putBoolean(KEY_UPDATE_PENDING_DL, false)
            .apply()
    }
}
