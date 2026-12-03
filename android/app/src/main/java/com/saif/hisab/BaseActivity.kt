package com.saif.hisab

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.saif.hisab.data.HisabRepository

/**
 * Base for all activities: applies the user's color theme (with the
 * Purno-font variant when the app language is Bengali) before the content
 * view is created, and exposes shared helpers.
 */
abstract class BaseActivity : AppCompatActivity() {

    protected val repository: HisabRepository
        get() = (application as HisabApp).repository

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(themeStyleRes(Session.colorTheme(), Session.isBengali()))
        super.onCreate(savedInstanceState)
    }

    /** Style resource for a color theme × language (font) combination. */
    private fun themeStyleRes(colorTheme: Int, bengali: Boolean): Int = when (colorTheme) {
        Session.COLOR_RED ->
            if (bengali) R.style.Theme_SaifCulus_Red_Bn else R.style.Theme_SaifCulus_Red
        Session.COLOR_BLUE ->
            if (bengali) R.style.Theme_SaifCulus_Blue_Bn else R.style.Theme_SaifCulus_Blue
        Session.COLOR_GREEN ->
            if (bengali) R.style.Theme_SaifCulus_Green_Bn else R.style.Theme_SaifCulus_Green
        Session.COLOR_YELLOW ->
            if (bengali) R.style.Theme_SaifCulus_Yellow_Bn else R.style.Theme_SaifCulus_Yellow
        Session.COLOR_PINK ->
            if (bengali) R.style.Theme_SaifCulus_Pink_Bn else R.style.Theme_SaifCulus_Pink
        Session.COLOR_PURPLE ->
            if (bengali) R.style.Theme_SaifCulus_Purple_Bn else R.style.Theme_SaifCulus_Purple
        else ->
            if (bengali) R.style.Theme_SaifCulus_Bn else R.style.Theme_SaifCulus
    }

    /**
     * Switches the app language. The choice is saved as an explicit user
     * choice (which permanently stops region auto-detection) and handed to
     * AppCompatDelegate, which recreates running activities so the new
     * language (and the Purno theme, for Bengali) applies everywhere,
     * immediately.
     */
    protected fun switchLanguage(lang: String) {
        if (Session.language() == lang && Session.hasUserChosenLanguage()) return
        Session.setLanguage(lang)
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))
    }

    /**
     * Switches the light/dark MODE (device / light / dark) — separate from
     * the color theme. AppCompatDelegate recreates running activities so the
     * new palette applies everywhere.
     */
    protected fun switchThemeMode(mode: Int) {
        if (Session.themeMode() == mode) return
        Session.setThemeMode(mode)
        AppCompatDelegate.setDefaultNightMode(HisabApp.nightModeFor(mode))
    }

    /** Switches the COLOR theme; the activity is recreated with the new palette. */
    protected fun switchColorTheme(color: Int) {
        if (Session.colorTheme() == color) return
        Session.setColorTheme(color)
        recreate()
    }
}
