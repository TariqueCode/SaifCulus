package com.saif.hisab

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.saif.hisab.data.HisabRepository

/**
 * Base for all activities: applies the Purno-font theme when the app language
 * is Bengali (before the content view is created) and exposes shared helpers.
 */
abstract class BaseActivity : AppCompatActivity() {

    protected val repository: HisabRepository
        get() = (application as HisabApp).repository

    override fun onCreate(savedInstanceState: Bundle?) {
        if (Session.isBengali()) {
            setTheme(R.style.Theme_SaifCulus_Bn)
        }
        super.onCreate(savedInstanceState)
    }

    /**
     * Switches the app language. The choice is saved in SharedPreferences and
     * handed to AppCompatDelegate, which recreates running activities so the
     * new language (and the Purno theme, for Bengali) applies everywhere,
     * immediately.
     */
    protected fun switchLanguage(lang: String) {
        if (Session.language() == lang && Session.hasChosenLanguage()) return
        Session.setLanguage(lang)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
    }

    /**
     * Switches the theme mode (device / light / dark). AppCompatDelegate
     * recreates running activities so the new palette applies everywhere.
     */
    protected fun switchThemeMode(mode: Int) {
        if (Session.themeMode() == mode) return
        Session.setThemeMode(mode)
        AppCompatDelegate.setDefaultNightMode(HisabApp.nightModeFor(mode))
    }
}
