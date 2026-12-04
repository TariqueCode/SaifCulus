package com.saif.hisab

import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest

/**
 * Anti-tamper signature self-check.
 *
 * Official builds (BuildConfig.OFFICIAL_BUILD — set only when the owner
 * keystore signed the build) verify at startup that the running copy is
 * still signed with the developer's Tarique key. A copy whose signature was
 * stripped, replaced or faked fails the check and is blocked by
 * [TamperActivity] before any UI or data work happens.
 *
 * The certificate is read from the APK FILE itself (see [ApkSign]) rather
 * than from PackageManager: signature-killer tools (MT/NP Manager, Lucky
 * Patcher) spoof PackageManager's answer, but they cannot change the
 * certificate bytes physically stored in the file. PackageManager is only
 * a fallback for when the file cannot be parsed at all.
 *
 * Fallback/debug builds skip the check entirely (isBlocked stays false), so
 * our own unsigned-CI test builds are never bricked.
 */
object SignatureGuard {

    /** SHA-256 of the Tarique signing certificate (lowercase hex, no colons). */
    const val EXPECTED_CERT_SHA256 =
        "811c3f75c8e571a1f2362442294bafc8827309ecf0d59b045bc15beb40e7ca36"

    @Volatile
    private var cachedCertSha256: String? = null

    @Volatile
    private var evaluated = false

    @Volatile
    private var blocked = false

    /**
     * The running app's own signing-certificate SHA-256 (lowercase hex), or
     * an empty string when it cannot be read. Computed once and cached;
     * also used as the X-App-Sig header value on API requests.
     */
    fun signingCertSha256(context: Context): String {
        cachedCertSha256?.let { return it }
        // The APK file is the ground truth (signature killers spoof
        // PackageManager, not the file); PackageManager is the fallback.
        val result = ApkSign.apkCertSha256(context)?.takeIf { it.isNotEmpty() }
            ?: computeCertSha256(context)
        cachedCertSha256 = result
        return result
    }

    private fun computeCertSha256(context: Context): String {
        return try {
            val pm = context.packageManager
            val signatures: List<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signingInfo = info.signingInfo ?: return ""
                // apkContentsSigners = the certificate(s) this APK is
                // actually signed with right now (not rotation history).
                signingInfo.apkContentsSigners?.toList().orEmpty()
            } else {
                @Suppress("DEPRECATION")
                val info = pm.getPackageInfo(
                    context.packageName,
                    PackageManager.GET_SIGNATURES
                )
                @Suppress("DEPRECATION")
                info.signatures?.toList().orEmpty()
            }
            val first = signatures.firstOrNull() ?: return ""
            val digest = MessageDigest.getInstance("SHA-256").digest(first.toByteArray())
            digest.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            ""
        }
    }

    /**
     * Runs the check once (called from HisabApp.onCreate). Only official
     * builds can ever become blocked; in fallback builds this is a no-op.
     */
    fun evaluate(context: Context) {
        if (evaluated) return
        evaluated = true
        if (!BuildConfig.OFFICIAL_BUILD) {
            blocked = false
            return
        }
        val actual = signingCertSha256(context)
        blocked = !actual.equals(EXPECTED_CERT_SHA256, ignoreCase = true)
    }

    /** True when this copy must be blocked (official build, wrong signature). */
    fun isBlocked(): Boolean = blocked
}
