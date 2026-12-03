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
