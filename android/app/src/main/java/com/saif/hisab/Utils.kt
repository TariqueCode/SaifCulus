package com.saif.hisab

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.NumberFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Bengali month names, index 0 = January. */
val bengaliMonths = listOf(
    "জানুয়ারি", "ফেব্রুয়ারি", "মার্চ", "এপ্রিল", "মে", "জুন",
    "জুলাই", "আগস্ট", "সেপ্টেম্বর", "অক্টোবর", "নভেম্বর", "ডিসেম্বর"
)

/** Short Bengali month names for the chart axis, index 0 = January. */
val bengaliMonthsShort = listOf(
    "জানু", "ফেব্রু", "মার্চ", "এপ্রি", "মে", "জুন",
    "জুলা", "আগ", "সেপ্ট", "অক্টো", "নভে", "ডিসে"
)

private val bengaliDigits = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')

/** Converts Latin digits in a string to Bengali digits (used for dates). */
fun String.toBengaliDigits(): String {
    val sb = StringBuilder(this.length)
    for (ch in this) {
        sb.append(if (ch in '0'..'9') bengaliDigits[ch - '0'] else ch)
    }
    return sb.toString()
}

/**
 * Formats an amount as ৳ with lakh-style grouping, e.g. ৳1,25,000.00.
 * In Bengali mode the digits are rendered as Bengali digits.
 */
fun Double.formatMoney(): String {
    val nf = NumberFormat.getNumberInstance(Locale("en", "IN"))
    nf.minimumFractionDigits = 2
    nf.maximumFractionDigits = 2
    val formatted = "৳" + nf.format(this)
    return if (Session.isBengali()) formatted.toBengaliDigits() else formatted
}

val apiDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")

private val englishDateFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)

/** "2026-12-05" -> "৫ ডিসেম্বর ২০২৬" (bn) or "5 December 2026" (en) */
fun String.prettyDate(): String {
    return try {
        val d = LocalDate.parse(this, apiDateFormatter)
        if (Session.isBengali()) {
            "${d.dayOfMonth} ${bengaliMonths[d.monthValue - 1]} ${d.year}".toBengaliDigits()
        } else {
            d.format(englishDateFormatter)
        }
    } catch (e: Exception) {
        this
    }
}

/** Display form of a LocalDate for the date field, localized like [prettyDate]. */
fun LocalDate.pretty(): String =
    if (Session.isBengali()) {
        "$dayOfMonth ${bengaliMonths[monthValue - 1]} $year".toBengaliDigits()
    } else {
        format(englishDateFormatter)
    }

/** "December 2026" (en) or "ডিসেম্বর ২০২৬" (bn) for the dashboard month label. */
fun YearMonth.label(): String =
    if (Session.isBengali()) {
        "${bengaliMonths[monthValue - 1]} $year".toBengaliDigits()
    } else {
        format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    }

/** Applies the current language's digit style to an arbitrary display string. */
fun String.localizedDigits(): String =
    if (Session.isBengali()) toBengaliDigits() else this

/** Resolves a theme attribute (e.g. a Material color attr) to a color int. */
fun android.content.Context.themeColor(attr: Int): Int {
    val typed = android.util.TypedValue()
    return if (theme.resolveAttribute(attr, typed, true)) {
        typed.data
    } else {
        androidx.core.content.ContextCompat.getColor(this, R.color.text_secondary)
    }
}

/** Short axis label for the chart: "Dec" (en) or "ডিসে" (bn). */
fun YearMonth.shortLabel(): String =
    if (Session.isBengali()) {
        bengaliMonthsShort[monthValue - 1]
    } else {
        format(DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH))
    }

/**
 * Display name for a stored category. Transactions store the category name in
 * the language that was active when they were entered; the built-in defaults
 * are mapped (by position in the localized arrays) to the *current* language,
 * so lists never show the other language's defaults after a switch. Custom
 * categories and unknown names pass through unchanged.
 */
fun android.content.Context.localizedCategoryName(name: String): String {
    val incomeNow = resources.getStringArray(R.array.categories_income)
    val expenseNow = resources.getStringArray(R.array.categories_expense)
    if (name in incomeNow || name in expenseNow) return name

    val otherLang = if (Session.isBengali()) "en" else "bn"
    return try {
        val config = android.content.res.Configuration(resources.configuration)
        config.setLocale(Locale(otherLang))
        val other = createConfigurationContext(config).resources
        val incomeOther = other.getStringArray(R.array.categories_income)
        val expenseOther = other.getStringArray(R.array.categories_expense)
        val incomeIndex = incomeOther.indexOf(name)
        if (incomeIndex >= 0 && incomeIndex < incomeNow.size) return incomeNow[incomeIndex]
        val expenseIndex = expenseOther.indexOf(name)
        if (expenseIndex >= 0 && expenseIndex < expenseNow.size) return expenseNow[expenseIndex]
        name
    } catch (e: Exception) {
        name
    }
}

// ---------- Profile avatar (local cache of the account photo) ----------

/** Local cache file for the signed-in user's profile photo (JPEG, 512×512). */
fun Context.profileAvatarFile(): File = File(filesDir, "profile_avatar.jpg")

/** Decoded cached profile photo, or null when none is stored / unreadable. */
fun Context.profileAvatarBitmap(): Bitmap? {
    val file = profileAvatarFile()
    if (!file.exists() || file.length() == 0L) return null
    return try {
        BitmapFactory.decodeFile(file.absolutePath)
    } catch (e: Exception) {
        null
    }
}

/** Base64 (NO_WRAP) of the cached profile photo, or null when none is stored. */
fun Context.profileAvatarBase64(): String? {
    val file = profileAvatarFile()
    if (!file.exists() || file.length() == 0L) return null
    return try {
        Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }
}

/** Writes JPEG bytes as the cached profile photo. Returns true on success. */
fun Context.saveProfileAvatar(jpeg: ByteArray): Boolean {
    return try {
        profileAvatarFile().writeBytes(jpeg)
        true
    } catch (e: Exception) {
        false
    }
}

/**
 * Prepares a picked image as the profile photo: decodes it, center-crops it
 * to a square, scales it to 512×512 and JPEG-encodes it (quality 85).
 * Returns the JPEG bytes, or null when the image cannot be read.
 */
fun Context.encodeProfileAvatar(source: Uri): ByteArray? {
    return try {
        val original = contentResolver.openInputStream(source)?.use { input ->
            BitmapFactory.decodeStream(input)
        } ?: return null
        val side = minOf(original.width, original.height)
        val cropped = Bitmap.createBitmap(
            original,
            (original.width - side) / 2,
            (original.height - side) / 2,
            side,
            side
        )
        val scaled = Bitmap.createScaledBitmap(cropped, 512, 512, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        out.toByteArray()
    } catch (e: Exception) {
        null
    }
}

/** First letter shown in an initial-letter avatar (name, else username). */
fun avatarInitial(): String {
    val initial = Session.displayName()?.trim()?.firstOrNull()
        ?: Session.username()?.trim()?.firstOrNull()
        ?: 'S'
    return initial.uppercaseChar().toString()
}

/**
 * Binds the three-layer avatar used by the top bar, the Settings account
 * card and the profile header: the cached photo when one exists, otherwise
 * the user's initial letter, otherwise (guest) the person icon. Exactly one
 * of the three views is left visible. The photo view must be a circle-clipped
 * ImageView (bg_avatar_circle background + clipToOutline).
 */
fun Context.bindAvatarViews(photo: ImageView, initial: TextView, guest: ImageView) {
    val bitmap = if (Session.isLoggedIn()) profileAvatarBitmap() else null
    when {
        bitmap != null -> {
            photo.setImageBitmap(bitmap)
            photo.visibility = View.VISIBLE
            initial.visibility = View.GONE
            guest.visibility = View.GONE
        }
        Session.isLoggedIn() -> {
            initial.text = avatarInitial()
            photo.visibility = View.GONE
            initial.visibility = View.VISIBLE
            guest.visibility = View.GONE
        }
        else -> {
            photo.visibility = View.GONE
            initial.visibility = View.GONE
            guest.visibility = View.VISIBLE
        }
    }
}

/**
 * Fetches the server profile in the background and caches it locally: name /
 * username / member-since go into Session, and the server avatar replaces
 * the cached photo when it differs. All failures are silent (the app stays
 * fully offline-first). [onDone] runs on the callback (background) thread.
 */
fun Context.fetchAndCacheProfile(onDone: () -> Unit = {}) {
    val token = Session.token()
    if (token.isNullOrEmpty()) {
        onDone()
        return
    }
    ApiClient.getProfile(token) { ok, json, _ ->
        if (ok && json != null) {
            Session.saveProfile(
                json.optString("name", ""),
                json.optString("username", ""),
                json.optString("created_at", "")
            )
            val serverAvatar = if (json.isNull("avatar")) {
                null
            } else {
                json.optString("avatar", "").takeIf { it.isNotEmpty() }
            }
            if (serverAvatar != null && serverAvatar != profileAvatarBase64()) {
                try {
                    val bytes = Base64.decode(serverAvatar, Base64.DEFAULT)
                    saveProfileAvatar(bytes)
                } catch (e: Exception) {
                    // Undecodable avatar: keep the local copy.
                }
            }
        }
        onDone()
    }
}
