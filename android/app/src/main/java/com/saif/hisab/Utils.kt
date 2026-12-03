package com.saif.hisab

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
