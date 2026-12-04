package com.saif.hisab

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.google.android.material.button.MaterialButton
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
        // Anti-tamper guard (official builds only): a copy with a wrong
        // signature never reaches any real screen — everything funnels to
        // the block screen. TamperActivity itself is exempt (it IS the
        // block screen), and the guard is inert in fallback/debug builds.
        if (this !is TamperActivity && SignatureGuard.isBlocked()) {
            startActivity(
                android.content.Intent(this, TamperActivity::class.java)
                    .addFlags(
                        android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                            android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                    )
            )
            finish()
        }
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
        Session.COLOR_GLASS ->
            if (bengali) R.style.Theme_SaifCulus_Glass_Bn else R.style.Theme_SaifCulus_Glass
        else ->
            if (bengali) R.style.Theme_SaifCulus_Bn else R.style.Theme_SaifCulus
    }

    /** Color resource of the active theme's deepest shade (status tone). */
    protected fun statusColorRes(colorTheme: Int): Int = when (colorTheme) {
        Session.COLOR_RED -> R.color.red_status
        Session.COLOR_BLUE -> R.color.blue_status
        Session.COLOR_GREEN -> R.color.green_status
        Session.COLOR_YELLOW -> R.color.yellow_status
        Session.COLOR_PINK -> R.color.pink_status
        Session.COLOR_PURPLE -> R.color.purple_status
        Session.COLOR_GLASS -> R.color.glass_status
        else -> R.color.primary_dark
    }

    /** Resolves a Material theme attribute (e.g. colorPrimary) to a color int. */
    protected fun themeColor(attrRes: Int): Int {
        val tv = android.util.TypedValue()
        theme.resolveAttribute(attrRes, tv, true)
        return tv.data
    }

    /**
     * Switches the app language. The choice is saved as an explicit user
     * choice (which permanently stops region auto-detection) and handed to
     * AppCompatDelegate, which recreates running activities so the new
     * language (and the Purno theme, for Bengali) applies everywhere,
     * immediately.
     *
     * Guard: a request for the ALREADY-ACTIVE language is never recorded
     * as a user choice. Toggle groups dispatch checked events not only for
     * genuine taps but also during programmatic setup and view-state
     * restoration, always carrying the current language — letting one of
     * those through would persist "user chose English" on a device whose
     * owner never touched the toggle, permanently disabling region
     * auto-detection (a root cause of the "stuck on English" bug fixed in
     * 3.2.3). A genuine user pick always CHANGES the selection (tapping
     * the already-checked button in a single-selection group is a no-op),
     * so real choices are unaffected by this guard.
     */
    protected fun switchLanguage(lang: String) {
        if (Session.language() == lang) return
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

    /**
     * Wires a compact mode button (used on the login/register top row): the
     * button shows the current mode's icon + localized label and cycles
     * Device → Light → Dark → Device on each tap. The label is refreshed
     * immediately on tap as well as in onCreate, so it stays correct even
     * when the night-mode change itself does not recreate the activity
     * (e.g. Device vs Light while the device is already in light mode).
     */
    protected fun bindModeCycleButton(button: MaterialButton) {
        fun labelFor(mode: Int): String = getString(
            when (mode) {
                Session.THEME_LIGHT -> R.string.mode_light
                Session.THEME_DARK -> R.string.mode_dark
                else -> R.string.mode_device
            }
        )
        button.text = labelFor(Session.themeMode())
        button.setOnClickListener {
            val next = when (Session.themeMode()) {
                Session.THEME_SYSTEM -> Session.THEME_LIGHT
                Session.THEME_LIGHT -> Session.THEME_DARK
                else -> Session.THEME_SYSTEM
            }
            switchThemeMode(next)
            button.text = labelFor(next)
        }
    }
}
