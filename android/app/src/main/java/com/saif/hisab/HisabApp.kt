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

        val db = HisabDatabase.getInstance(this)
        repository = HisabRepository(db.transactionDao(), db.categoryDao())

        // Theme: default is "follow device"; the user's choice is applied here
        // and re-applied whenever they change it in the app.
        AppCompatDelegate.setDefaultNightMode(nightModeFor(Session.themeMode()))

        resolveLanguage()
    }

    /**
     * Applies the app language.
     *
     * An explicit in-app language choice always wins and permanently stops
     * auto-detection. Otherwise, on the FIRST v3 launch the region detection
     * runs once and its result is applied — crucially this also happens for
     * upgrades from v1/v2: those versions persisted a language value without
     * ever recording an explicit user choice, and v2's detection keyed off
     * that inherited state, so it never fired for upgraders (the owner's
     * "language was supposed to become Bengali by IP, but it didn't" bug).
     * v3 keys the decision off two new flags instead: "user explicitly chose"
     * and "region detection already ran".
     *
     * Timing contract (v3.1): the LOCAL signals (Bengali locale, BD
     * SIM/network country, Asia/Dhaka timezone, IN + Bengali) are evaluated
     * synchronously here in onCreate — before any activity exists — and the
     * result is applied immediately. The IP country lookup still runs in the
     * background, but it only STORES its result (and marks detection done);
     * the stored language takes effect on the next cold start via the first
     * branch above. It must never call applyLocales mid-session: doing so
     * recreated activities under a language the already-created screens had
     * not read, leaving e.g. the login screen's language toggle showing
     * Bengali while its strings still rendered in English. If the IP lookup
     * cannot complete (offline), detection is left unmarked and the local
     * check is retried on the next launch.
     */
    private fun resolveLanguage() {
        if (Session.hasUserChosenLanguage() || Session.hasRegionDetected()) {
            applyLocales(Session.language())
            return
        }
        val local = LanguageDetector.detectLocal(this)
        if (local != null) {
            Session.setDetectedLanguage(local)
            Session.markRegionDetected()
            applyLocales(local)
            return
        }
        // No local signal: English for this session (never blocks the UI).
        // The background IP lookup can still positively identify Bangladesh,
        // but its result is stored only — applied on the next cold start.
        applyLocales(Session.LANG_EN)
        thread(name = "lang-ip-detect") {
            val country = LanguageDetector.fetchIpCountry()
            if (country != null) {
                val lang = if (country == "BD") Session.LANG_BN else Session.LANG_EN
                Session.setDetectedLanguage(lang)
                Session.markRegionDetected()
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
