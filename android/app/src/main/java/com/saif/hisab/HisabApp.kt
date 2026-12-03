package com.saif.hisab

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.saif.hisab.data.HisabDatabase
import com.saif.hisab.data.HisabRepository

class HisabApp : Application() {

    lateinit var repository: HisabRepository
        private set

    override fun onCreate() {
        super.onCreate()
        Session.init(this)
        ApiClient.init(this)

        val db = HisabDatabase.getInstance(this)
        repository = HisabRepository(db.transactionDao())

        // Apply the language the user picked in the app (stored in SharedPreferences).
        // AppCompatDelegate persists it too and recreates activities on change.
        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags(Session.language())
        )
    }
}
