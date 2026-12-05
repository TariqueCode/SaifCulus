package com.saif.hisab

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * In-app updater (v3.2.17): the app downloads its own APK with the system
 * DownloadManager and opens the system installer when the download
 * finishes — no browser round-trip, the user never leaves the app.
 *
 * Honest platform limit: Android never lets an app silently install an
 * APK. After the download the system installer opens by itself and the
 * user taps "Install" once; the first time, Android also asks once to
 * allow SaifCulus to install apps from this source (unknown-sources
 * permission). Both are one-tap system screens, not ours.
 */
object UpdateDownloader {

    /** Stable direct link to the current APK (the admin portal refreshes this file). */
    const val DIRECT_APK_URL = "https://culus.saif.info.bd/download/saifculus.apk"

    const val NO_DOWNLOAD_ID = -1L

    fun apkFileName(code: Int): String = "saifculus-$code.apk"

    fun apkFile(context: Context, code: Int): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), apkFileName(code))

    /** True once the user allowed "install unknown apps" for SaifCulus (API 26+). */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** Opens the system screen where the user grants the install permission once. */
    fun openUnknownSourcesSettings(context: Context) {
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            // Very old/custom ROMs may not have the screen; fall back to the
            // generic settings page.
            try {
                context.startActivity(
                    Intent(Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (ignored: Exception) {
            }
        }
    }

    /**
     * Enqueues the APK download. Returns the DownloadManager id, or null
     * when the download could not start (no DownloadManager on the device).
     */
    fun startDownload(context: Context, apkUrl: String, code: Int, name: String): Long? {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return null
        // A stale file from an earlier attempt must not be mistaken for the
        // new one.
        runCatching { apkFile(context, code).delete() }
        val request = DownloadManager.Request(Uri.parse(apkUrl)).apply {
            setTitle(context.getString(R.string.update_downloading_title))
            setDescription(name)
            setMimeType("application/vnd.android.package-archive")
            setAllowedOverMetered(true)
            setAllowedOverRoaming(true)
            setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
            setDestinationInExternalFilesDir(
                context, Environment.DIRECTORY_DOWNLOADS, apkFileName(code)
            )
        }
        return try {
            val id = dm.enqueue(request)
            Session.setPendingDownload(id, code, name, apkUrl)
            id
        } catch (e: Exception) {
            null
        }
    }

    fun cancelDownload(context: Context, id: Long) {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
        runCatching { dm.remove(id) }
        if (Session.pendingDownloadId() == id) Session.clearPendingDownload()
    }

    /** DownloadManager status for [id], or null when unknown. */
    fun queryStatus(context: Context, id: Long): DownloadStatus? {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return null
        val cursor = dm.query(DownloadManager.Query().setFilterById(id)) ?: return null
        return cursor.use {
            if (!it.moveToFirst()) {
                null
            } else {
                val status = it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                DownloadStatus(status, done, total)
            }
        }
    }

    data class DownloadStatus(val status: Int, val downloadedBytes: Long, val totalBytes: Long) {
        val progressPercent: Int
            get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt() else -1
        val isSuccessful: Boolean get() = status == DownloadManager.STATUS_SUCCESSFUL
        val isFailed: Boolean get() = status == DownloadManager.STATUS_FAILED
    }

    /**
     * Opens the system installer for the downloaded APK. Returns false when
     * the file is not there (caller should re-download).
     */
    fun installApk(context: Context, code: Int): Boolean {
        val file = apkFile(context, code)
        if (!file.exists() || file.length() <= 0) return false
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return try {
            context.startActivity(intent)
            Session.setPendingInstall(false)
            Session.clearPendingDownload()
            true
        } catch (e: Exception) {
            false
        }
    }
}
