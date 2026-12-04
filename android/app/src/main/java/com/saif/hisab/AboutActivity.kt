package com.saif.hisab

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton

/**
 * About screen: what SaifCulus is, who built it (the developer identity
 * from https://saif.info.bd), and the app's usage rules & policy. Reached
 * from the "About" row in the Settings tab. All text comes from string
 * resources, so the screen follows the app language like every other.
 */
class AboutActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_about)

        findViewById<MaterialToolbar>(R.id.toolbarAbout)
            .setNavigationOnClickListener { finish() }

        // Live version string from the installed package (shows 3.2.7).
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (e: Exception) {
            ""
        }
        findViewById<TextView>(R.id.tvAboutVersion).text =
            getString(R.string.version_label, versionName)

        findViewById<MaterialButton>(R.id.btnDevWebsite).setOnClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(DEVELOPER_WEBSITE)))
            } catch (e: Exception) {
                // No browser installed: nothing sensible to fall back to.
            }
        }
    }

    companion object {
        const val DEVELOPER_WEBSITE = "https://saif.info.bd"
    }
}
