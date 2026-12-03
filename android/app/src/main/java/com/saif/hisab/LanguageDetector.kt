package com.saif.hisab

import android.content.Context
import android.telephony.TelephonyManager
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.TimeZone

/**
 * First-run language detection. Bengali is chosen when the user appears to be
 * in Bangladesh or a Bengali-speaking region (West Bengal, Assam, Tripura…);
 * otherwise English. Everything here is best-effort and silent on failure.
 */
object LanguageDetector {

    /**
     * Local signals only (no network). Returns [Session.LANG_BN] when any
     * signal points to a Bengali-speaking region, or null when nothing does.
     * Any ONE strong Bangladesh signal is enough: Bengali locale language,
     * a Bangladesh locale country, a BD SIM/network country, or the Dhaka
     * timezone.
     */
    fun detectLocal(context: Context): String? {
        // Device locale language is Bengali (covers West Bengal / Assam /
        // Tripura users whose phone language is Bengali, and Bangladesh).
        if (Locale.getDefault().language == "bn") return Session.LANG_BN

        // Locale country is Bangladesh even when the language is English —
        // the very common "English (Bangladesh)" / en-BD device setup, which
        // the language check above cannot see. (Missing before 3.2.3.)
        if (Locale.getDefault().country.equals("BD", ignoreCase = true)) {
            return Session.LANG_BN
        }

        try {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            if (tm != null) {
                if (tm.simCountryIso.equals("bd", ignoreCase = true)) return Session.LANG_BN
                if (tm.networkCountryIso.equals("bd", ignoreCase = true)) return Session.LANG_BN
            }
        } catch (e: Exception) {
            // No telephony (tablet / permission quirks) — fall through.
        }

        // Dhaka timezone ("Asia/Dacca" is the same zone's legacy name and
        // is what some devices/tzdata still report).
        val tzId = TimeZone.getDefault().id
        if (tzId == "Asia/Dhaka" || tzId == "Asia/Dacca") return Session.LANG_BN

        return null
    }

    /**
     * Best-effort IP country lookup ("BD", "IN", …). Blocking — call from a
     * background thread. Returns null on any failure or timeout.
     */
    fun fetchIpCountry(): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL("https://ipapi.co/country/").openConnection()
                as HttpURLConnection).apply {
                connectTimeout = 3000
                readTimeout = 3000
                requestMethod = "GET"
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val code = connection.inputStream.bufferedReader().use { it.readText() }
                .trim().uppercase(Locale.US)
            code.takeIf { it.length == 2 }
        } catch (e: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }
}
