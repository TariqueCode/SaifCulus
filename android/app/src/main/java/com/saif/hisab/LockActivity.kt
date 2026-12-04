package com.saif.hisab

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import android.widget.TextView
import com.google.android.material.button.MaterialButton

/**
 * PIN lock screen. Shown on cold start (via SplashActivity) when the app
 * lock is enabled, and again (resume mode) when the app returns from more
 * than 5 minutes in the background (via HisabApp's lifecycle callbacks).
 *
 * Cold-start mode routes onward after a successful unlock, exactly like
 * the splash does; resume mode simply finishes, revealing the screen the
 * user was on. There is no way past this screen without the correct PIN —
 * the only recovery from a forgotten PIN is clearing the app data.
 */
class LockActivity : BaseActivity() {

    private lateinit var dots: List<View>
    private lateinit var tvLockError: TextView
    private lateinit var btnUnlock: MaterialButton
    private val entered = StringBuilder()

    private val resumeMode: Boolean
        get() = intent.getBooleanExtra(EXTRA_RESUME, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // The signature check still runs first: a tampered official copy
        // never reaches the lock screen (BaseActivity already redirects,
        // but the lock is a security surface — check again explicitly).
        if (SignatureGuard.isBlocked()) {
            startActivity(Intent(this, TamperActivity::class.java))
            finish()
            return
        }
        // Nothing to unlock (PIN removed/disabled meanwhile): pass through.
        if (!AppLock.isArmed()) {
            AppLock.onUnlocked()
            passThrough()
            return
        }

        setContentView(R.layout.activity_lock)

        dots = listOf(
            findViewById(R.id.dot1), findViewById(R.id.dot2), findViewById(R.id.dot3),
            findViewById(R.id.dot4), findViewById(R.id.dot5), findViewById(R.id.dot6)
        )
        tvLockError = findViewById(R.id.tvLockError)
        btnUnlock = findViewById(R.id.btnUnlock)

        val keyIds = mapOf(
            R.id.key1 to "1", R.id.key2 to "2", R.id.key3 to "3",
            R.id.key4 to "4", R.id.key5 to "5", R.id.key6 to "6",
            R.id.key7 to "7", R.id.key8 to "8", R.id.key9 to "9",
            R.id.key0 to "0"
        )
        for ((id, digit) in keyIds) {
            findViewById<MaterialButton>(id).setOnClickListener { appendDigit(digit) }
        }
        findViewById<MaterialButton>(R.id.keyBack).setOnClickListener {
            if (entered.isNotEmpty()) {
                entered.deleteCharAt(entered.length - 1)
                refreshDots()
            }
        }
        btnUnlock.setOnClickListener { tryUnlock() }
        refreshDots()

        setupBiometric()
    }

    // ---------- Biometric unlock (fingerprint / face) ----------

    private var biometricPromptShown = false

    /**
     * When the user enabled biometric unlock and this device can
     * authenticate, the biometric button appears and the prompt is shown
     * once automatically. Prompt-only authentication (no KeyStore crypto
     * object): enrolling a new fingerprint later can never break this.
     */
    private fun setupBiometric() {
        if (!Session.biometricEnabled()) return
        val authenticators = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
        val canAuth = androidx.biometric.BiometricManager.from(this)
            .canAuthenticate(authenticators) ==
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
        if (!canAuth) return
        val btnBiometric = findViewById<MaterialButton>(R.id.btnBiometric)
        btnBiometric.visibility = View.VISIBLE
        btnBiometric.setOnClickListener { showBiometricPrompt() }
        if (!biometricPromptShown) {
            biometricPromptShown = true
            showBiometricPrompt()
        }
    }

    private fun showBiometricPrompt() {
        val authenticators = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
        val prompt = androidx.biometric.BiometricPrompt(
            this,
            androidx.core.content.ContextCompat.getMainExecutor(this),
            object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(
                    result: androidx.biometric.BiometricPrompt.AuthenticationResult
                ) {
                    // Exactly like a correct PIN.
                    AppLock.onUnlocked()
                    passThrough()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    when (errorCode) {
                        androidx.biometric.BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                        androidx.biometric.BiometricPrompt.ERROR_USER_CANCELED,
                        androidx.biometric.BiometricPrompt.ERROR_CANCELED -> {
                            // "Use PIN" (or a plain dismissal): stay on the
                            // PIN pad without scolding the user.
                        }
                        else -> {
                            tvLockError.setText(R.string.biometric_failed)
                            tvLockError.visibility = View.VISIBLE
                        }
                    }
                }

                override fun onAuthenticationFailed() {
                    // Not recognized: the prompt itself stays up for a
                    // retry; nothing to do here.
                }
            }
        )
        val promptInfo = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.biometric_prompt_title))
            .setSubtitle(getString(R.string.lock_subtitle))
            .setNegativeButtonText(getString(R.string.biometric_use_pin))
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(promptInfo)
    }

    private fun appendDigit(digit: String) {
        if (entered.length >= MAX_PIN_LENGTH) return
        entered.append(digit)
        tvLockError.visibility = View.GONE
        refreshDots()
    }

    private fun refreshDots() {
        dots.forEachIndexed { index, dot ->
            dot.setBackgroundResource(
                if (index < entered.length) R.drawable.bg_pin_dot_filled
                else R.drawable.bg_pin_dot_empty
            )
        }
        btnUnlock.isEnabled = entered.length >= MIN_PIN_LENGTH
    }

    private fun tryUnlock() {
        if (Session.verifyPin(entered.toString())) {
            AppLock.onUnlocked()
            passThrough()
        } else {
            entered.clear()
            refreshDots()
            tvLockError.visibility = View.VISIBLE
            findViewById<View>(R.id.layoutDots).startAnimation(
                AnimationUtils.loadAnimation(this, R.anim.shake)
            )
        }
    }

    /** Leaves the lock screen in the direction the entry mode requires. */
    private fun passThrough() {
        if (resumeMode) {
            finish()
        } else {
            val target = if (Session.isLoggedIn()) {
                MainActivity::class.java
            } else {
                LoginActivity::class.java
            }
            startActivity(Intent(this, target))
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // No way around the lock: send the whole task to the background.
        moveTaskToBack(true)
    }

    override fun onDestroy() {
        // If the lock screen goes away without an unlock, the next
        // foreground start must be free to launch it again.
        if (!AppLock.unlocked) AppLock.lockLaunchInFlight = false
        super.onDestroy()
    }

    companion object {
        /** True when the lock was raised over an already-running session. */
        const val EXTRA_RESUME = "extra_resume_lock"
        private const val MIN_PIN_LENGTH = 4
        private const val MAX_PIN_LENGTH = 6
    }
}
