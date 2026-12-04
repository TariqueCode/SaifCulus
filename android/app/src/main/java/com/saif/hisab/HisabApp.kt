package com.saif.hisab

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.saif.hisab.data.HisabDatabase
import com.saif.hisab.data.HisabRepository
import kotlin.concurrent.thread

class HisabApp : Application() {

    lateinit var repository: HisabRepository
        private set

    override fun onCreate() {
        super.onCreate()
        Session.init(this)
        ApiClient.init(this)
        DailyReminder.createChannel(this)

        // Anti-tamper signature self-check. Inert unless this is an
        // official (owner-keystore) build; when it fails, SplashActivity
        // and BaseActivity funnel everything to TamperActivity before any
        // UI or data work happens.
        SignatureGuard.evaluate(this)

        // PIN app lock bookkeeping: remember when the app goes fully to
        // the background, and re-lock on return after the grace period.
        registerActivityLifecycleCallbacks(AppLockCallbacks)

        val db = HisabDatabase.getInstance(this)
        repository = HisabRepository(db.transactionDao(), db.categoryDao(), db.recurringDao())

        // Theme: default is "follow device"; the user's choice is applied here
        // and re-applied whenever they change it in the app.
        AppCompatDelegate.setDefaultNightMode(nightModeFor(Session.themeMode()))

        resolveLanguage()
    }

    /**
     * Applies the app language.
     *
     * An explicit in-app language choice always wins and permanently stops
     * auto-detection. Otherwise the region detection runs once and its
     * result is applied — including for upgrades: versions before v3
     * persisted a language value without ever recording an explicit user
     * choice, so detection keys off two flags instead of the stored value:
     * "user explicitly chose" and "region detection already ran".
     *
     * 3.2.3: the "already ran" flag is the NEW region_detected_v323 key.
     * The v3 flag could be poisoned — the old background IP lookup marked
     * detection done even when it stored English (e.g. an egress IP that
     * geolocates outside Bangladesh), after which detection never ran
     * again and non-choosers were stuck on English (the owner's "I am in
     * Bangladesh but the app still opens in English" report). The fresh
     * flag reads "not set" on every existing install, so detection re-runs
     * exactly once for everyone who never personally chose a language.
     *
     * Timing contract (v3.1): the LOCAL signals (Bengali locale language,
     * Bangladesh locale country, BD SIM/network country, Asia/Dhaka
     * timezone) are evaluated synchronously here in onCreate — before any
     * activity exists — and the result is applied immediately, in the same
     * first session. Local signals alone are enough for Bangladesh; the IP
     * lookup is only a fallback for devices with no local signal at all.
     * It still runs in the background and only STORES its result (marking
     * detection done); the stored language takes effect on the next cold
     * start via the branches above. It must never call applyLocales
     * mid-session: doing so recreated activities under a language the
     * already-created screens had not read, leaving e.g. the login
     * screen's language toggle showing Bengali while its strings still
     * rendered in English. If the IP lookup cannot complete (offline),
     * detection is left unmarked and retried on the next launch.
     */
    private fun resolveLanguage() {
        // A personal choice is final — never overridden, never re-detected.
        if (Session.hasUserChosenLanguage()) {
            applyLocales(Session.language())
            return
        }
        // The fixed (3.2.3) detection already produced a result: use it.
        if (Session.hasRegionDetectedV323()) {
            applyLocales(Session.language())
            return
        }
        // Fresh install, or an upgrade whose owner never personally chose
        // a language: (re-)run the one-time detection now, even if the
        // legacy v3 flag claims it already ran.
        val local = LanguageDetector.detectLocal(this)
        if (local != null) {
            Session.setDetectedLanguage(local)
            Session.markRegionDetectedV323()
            applyLocales(local)
            return
        }
        // No local signal: keep the stored language for this session
        // (English on a fresh install — never blocks the UI). The
        // background IP lookup can still positively identify Bangladesh,
        // but its result is stored only — applied on the next cold start.
        applyLocales(Session.language())
        thread(name = "lang-ip-detect") {
            val country = LanguageDetector.fetchIpCountry()
            if (country != null) {
                val lang = if (country == "BD") Session.LANG_BN else Session.LANG_EN
                Session.setDetectedLanguage(lang)
                Session.markRegionDetectedV323()
                // Deliberately NO applyLocales() here: a mid-session locale
                // swap desyncs visible screens (toggle state vs strings).
            }
            // country == null: lookup failed — stay unmarked, retry next launch.
        }
    }

    private fun applyLocales(lang: String) {
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
    }

    companion object {
        /** Maps a Session theme constant to an AppCompatDelegate night mode. */
        fun nightModeFor(themeMode: Int): Int = when (themeMode) {
            Session.THEME_LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            Session.THEME_DARK -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
    }
}

/**
 * Tracks whole-app foreground/background transitions for the PIN lock.
 *
 * When the last visible activity stops, the background timestamp is set.
 * When the first activity starts again: if the app spent longer than
 * [AppLock.RELOCK_AFTER_MS] away, the process re-locks and the starting
 * activity immediately hands over to LockActivity (resume mode). A lock
 * that was never completed (user backed out of the lock screen) also
 * re-launches on the next foreground start, however soon — the timestamp
 * is consumed exactly once either way.
 */
private object AppLockCallbacks : Application.ActivityLifecycleCallbacks {

    private var startedCount = 0

    override fun onActivityStarted(activity: android.app.Activity) {
        startedCount++
        if (activity is LockActivity || activity is TamperActivity) return
        val wentBackgroundAt = AppLock.backgroundedAt
        if (wentBackgroundAt <= 0L) return
        AppLock.backgroundedAt = 0L
        if (SignatureGuard.isBlocked()) return
        val elapsed = System.currentTimeMillis() - wentBackgroundAt
        if (elapsed > AppLock.RELOCK_AFTER_MS) {
            AppLock.onLocked()
        }
        if (AppLock.isLocked() && !AppLock.lockLaunchInFlight) {
            AppLock.lockLaunchInFlight = true
            activity.startActivity(
                android.content.Intent(activity, LockActivity::class.java)
                    .putExtra(LockActivity.EXTRA_RESUME, true)
            )
        }
    }

    override fun onActivityStopped(activity: android.app.Activity) {
        startedCount--
        if (startedCount <= 0) {
            startedCount = 0
            AppLock.backgroundedAt = System.currentTimeMillis()
        }
    }

    override fun onActivityCreated(
        activity: android.app.Activity,
        savedInstanceState: android.os.Bundle?
    ) = Unit

    override fun onActivityResumed(activity: android.app.Activity) = Unit
    override fun onActivityPaused(activity: android.app.Activity) = Unit
    override fun onActivitySaveInstanceState(
        activity: android.app.Activity,
        outState: android.os.Bundle
    ) = Unit

    override fun onActivityDestroyed(activity: android.app.Activity) = Unit
}
