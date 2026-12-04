package com.saif.hisab

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import com.google.android.material.button.MaterialButton

/**
 * Full-screen block shown when an official build detects that the running
 * copy's signature does not match the developer's key (Phase 3 anti-tamper).
 * No app UI or data is reachable from here: the only actions are downloading
 * the official app from the website, or closing the app.
 *
 * Extends BaseActivity for the usual theme/language handling; BaseActivity's
 * guard explicitly exempts this activity so it can actually be shown.
 */
class TamperActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_tamper)

        findViewById<MaterialButton>(R.id.btnTamperDownload).setOnClickListener {
            try {
                startActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(WEBSITE_URL))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (e: Exception) {
                // No browser available: the Close button still works.
            }
        }
        findViewById<MaterialButton>(R.id.btnTamperClose).setOnClickListener {
            finishAffinity()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Back must not slip past the block into the app; just leave.
        finishAffinity()
    }

    companion object {
        const val WEBSITE_URL = "https://culus.saif.info.bd"
    }
}
