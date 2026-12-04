package com.saif.hisab

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * Welcome/splash screen: the brand logo on the fixed navy gradient, shown
 * briefly at launch, then routes on — straight to the dashboard when a
 * session token is saved, otherwise to the login screen (which itself
 * bounces returning guests to the dashboard).
 */
class SplashActivity : BaseActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var routed = false

    private val routeRunnable = Runnable { route() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Anti-tamper first (official builds): a re-signed copy stops here,
        // before the splash, the PIN lock, or any data work. (BaseActivity
        // also guards, but the splash is the launcher entry — be explicit.)
        if (SignatureGuard.isBlocked()) {
            startActivity(Intent(this, TamperActivity::class.java))
            finish()
            return
        }

        setContentView(R.layout.activity_splash)

        // Theme-tinted splash (v3.2.14): a deep gradient of the ACTIVE
        // color theme instead of the old fixed navy.
        val status = ContextCompat.getColor(this, statusColorRes(Session.colorTheme()))
        val splashGrad = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                status,
                androidx.core.graphics.ColorUtils.blendARGB(
                    status,
                    themeColor(com.google.android.material.R.attr.colorPrimary),
                    0.45f
                )
            )
        )
        (findViewById<View>(android.R.id.content) as ViewGroup)
            .getChildAt(0)?.background = splashGrad

        // Gentle entrance: the logo scales up slightly while fading in.
        val ivLogo: ImageView = findViewById(R.id.ivSplashLogo)
        ivLogo.alpha = 0f
        ivLogo.scaleX = 0.92f
        ivLogo.scaleY = 0.92f
        ivLogo.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(600)
            .start()

        val tvVersion: TextView = findViewById(R.id.tvSplashVersion)
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
        tvVersion.text = getString(R.string.version_label, versionName)

        handler.postDelayed(routeRunnable, SPLASH_DELAY_MS)
    }

    private fun route() {
        if (routed || isFinishing || isDestroyed) return
        routed = true
        // PIN app lock (cold start): the lock screen comes before the app;
        // after a successful unlock it routes onward exactly like this.
        if (AppLock.isLocked()) {
            startActivity(Intent(this, LockActivity::class.java))
            finish()
            return
        }
        val target = if (Session.isLoggedIn()) {
            MainActivity::class.java
        } else {
            LoginActivity::class.java
        }
        startActivity(Intent(this, target))
        finish()
    }

    override fun onDestroy() {
        // Never route from a destroyed splash (e.g. the user backed out).
        handler.removeCallbacks(routeRunnable)
        super.onDestroy()
    }

    companion object {
        private const val SPLASH_DELAY_MS = 1400L
    }
}
