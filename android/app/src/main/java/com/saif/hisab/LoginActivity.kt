package com.saif.hisab

import android.animation.ObjectAnimator
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText

class LoginActivity : BaseActivity() {

    private lateinit var etUsername: TextInputEditText
    private lateinit var etPassword: TextInputEditText
    private lateinit var btnLogin: Button
    private lateinit var pbLogin: ProgressBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Auto-login: a saved token goes straight to the dashboard. A returning
        // guest does too — unless the dashboard's Login button sent us here
        // explicitly (EXTRA_FORCE_LOGIN).
        val forced = intent.getBooleanExtra(EXTRA_FORCE_LOGIN, false)
        if (Session.isLoggedIn() || (Session.hasEnteredGuest() && !forced)) {
            goToMain()
            return
        }

        setContentView(R.layout.activity_login)

        // Pulsing brand logo (gentle scale in/out, like the old animated
        // vector's pulse).
        val ivLogo: ImageView = findViewById(R.id.ivLogo)
        for (property in listOf(View.SCALE_X, View.SCALE_Y)) {
            ObjectAnimator.ofFloat(ivLogo, property, 1f, 1.045f).apply {
                duration = 950
                repeatMode = ObjectAnimator.REVERSE
                repeatCount = ObjectAnimator.INFINITE
                start()
            }
        }

        // Language switcher (বাংলা / English). The initial check() below is
        // programmatic setup, NOT a user choice: the listener is only
        // registered after it, and additionally ignores every event until
        // setup has finished, so a setup/state-restore dispatch can never
        // be recorded as the user picking a language (which would stop
        // region auto-detection for good). BaseActivity.switchLanguage
        // has a second, central guard for the same thing.
        val toggleLanguage: MaterialButtonToggleGroup = findViewById(R.id.toggleLanguage)
        toggleLanguage.check(
            if (Session.isBengali()) R.id.btnLangBn else R.id.btnLangEn
        )
        var languageSetupDone = false
        toggleLanguage.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked && languageSetupDone) {
                switchLanguage(
                    if (checkedId == R.id.btnLangBn) Session.LANG_BN else Session.LANG_EN
                )
            }
        }
        languageSetupDone = true

        // Mode button (Device → Light → Dark cycle) in the top row.
        bindModeCycleButton(findViewById(R.id.btnMode))

        etUsername = findViewById(R.id.etUsername)
        etPassword = findViewById(R.id.etPassword)
        btnLogin = findViewById(R.id.btnLogin)
        pbLogin = findViewById(R.id.pbLogin)
        val tvRegister: TextView = findViewById(R.id.tvRegister)
        val btnGuest: Button = findViewById(R.id.btnGuest)

        btnLogin.setOnClickListener { doLogin() }
        tvRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
        btnGuest.setOnClickListener {
            // Guest mode: straight to the dashboard, everything stays on-device.
            Session.setGuestEntered(true)
            goToMain()
        }
    }

    private fun doLogin() {
        val username = etUsername.text?.toString()?.trim().orEmpty()
        val password = etPassword.text?.toString().orEmpty()
        if (username.isEmpty() || password.isEmpty()) {
            toast(getString(R.string.login_empty_fields))
            return
        }
        setLoading(true)
        ApiClient.login(username, password) { ok, json, error ->
            runOnUiThread {
                setLoading(false)
                if (ok && json != null) {
                    val token = json.optString("token", "")
                    val name = json.optString("name", username)
                    if (token.isNotEmpty()) {
                        Session.save(token, name, username)
                        // Cache the server profile (member-since + avatar)
                        // in the background; failures are silent.
                        fetchAndCacheProfile()
                        toast(getString(R.string.welcome_user, name))
                        // MainActivity syncs on start: any guest data on this
                        // device uploads and merges into the account by uuid.
                        goToMain()
                    } else {
                        toast(getString(R.string.login_failed))
                    }
                } else {
                    toast(error ?: getString(R.string.login_failed))
                }
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        pbLogin.visibility = if (loading) View.VISIBLE else View.GONE
        btnLogin.isEnabled = !loading
    }

    private fun goToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** Set when the login screen is opened deliberately (e.g. from the
         *  dashboard in guest mode) so it doesn't bounce straight back. */
        const val EXTRA_FORCE_LOGIN = "force_login"
    }
}
