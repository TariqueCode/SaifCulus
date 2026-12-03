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
     * Applies the stored language. On the very first launch (no user choice
     * and no earlier detection) the language is detected from the region:
     * local signals first; if none match, a best-effort IP country lookup on
     * a background thread (the UI is never blocked — English is applied
     * provisionally and Bengali replaces it if the lookup returns "BD").
     */
    private fun resolveLanguage() {
        if (Session.hasChosenLanguage() || Session.hasDetectedLanguage()) {
            applyLocales(Session.language())
            return
        }
        val local = LanguageDetector.detectLocal(this)
        if (local != null) {
            Session.setDetectedLanguage(local)
            applyLocales(local)
            return
        }
        Session.setDetectedLanguage(Session.LANG_EN)
        applyLocales(Session.LANG_EN)
        thread(name = "lang-ip-detect") {
            if (LanguageDetector.fetchIpCountry() == "BD") {
                Session.setDetectedLanguage(Session.LANG_BN)
                applyLocales(Session.LANG_BN)
            }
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
