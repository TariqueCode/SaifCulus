package com.saif.hisab

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import com.saif.hisab.data.MonthData
import java.io.File
import java.io.FileOutputStream
import java.time.YearMonth
import java.util.Locale

/**
 * Builds shareable monthly statements: CSV (plain spreadsheet text) and a
 * formatted PDF rendered with the built-in [PdfDocument] — no extra library.
 * All labels, category names and numbers go through the app's localization.
 */
object StatementExporter {

    // Print colors: readable on paper; the title takes the ACTIVE color
    // theme's primary (light scheme) since 3.2.14.
    private val PRINT_GREEN: Int
        get() = when (Session.colorTheme()) {
            Session.COLOR_RED -> Color.rgb(193, 42, 31)
            Session.COLOR_BLUE -> Color.rgb(10, 133, 131)
            Session.COLOR_GREEN -> Color.rgb(34, 129, 66)
            Session.COLOR_YELLOW -> Color.rgb(150, 110, 4)
            Session.COLOR_PINK -> Color.rgb(184, 20, 86)
            Session.COLOR_PURPLE -> Color.rgb(90, 46, 194)
            Session.COLOR_GLASS -> Color.rgb(14, 126, 166)
            else -> Color.rgb(11, 126, 212)
        }
    private val PRINT_DARK = Color.rgb(26, 28, 27)
    private val PRINT_GRAY = Color.rgb(90, 98, 94)
    private val PRINT_ROW_ALT = Color.rgb(238, 244, 240)
    private val PRINT_INCOME = Color.rgb(27, 122, 51)
    private val PRINT_EXPENSE = Color.rgb(198, 40, 40)
    private val PRINT_WHITE = Color.WHITE

    // ---------- CSV ----------

    fun buildCsv(context: Context, month: YearMonth, data: MonthData): File {
        val sb = StringBuilder()
        sb.append(
            listOf(
                context.getString(R.string.col_date),
                context.getString(R.string.col_category),
                context.getString(R.string.col_note),
                context.getString(R.string.col_type),
                context.getString(R.string.col_amount)
            ).joinToString(",") { csvCell(it) }
        ).append('\n')
        for (txn in data.transactions) {
            val typeLabel = context.getString(
                if (txn.type == "income") R.string.type_income else R.string.type_expense
            )
            val signed = if (txn.type == "income") txn.amount else -txn.amount
            sb.append(
                listOf(
                    txn.date,
                    context.localizedCategoryName(txn.category),
                    txn.note.orEmpty(),
                    typeLabel,
                    String.format(Locale.US, "%.2f", signed)
                ).joinToString(",") { csvCell(it) }
            ).append('\n')
        }
        val file = exportFile(context, month, "csv")
        file.writeText(sb.toString(), Charsets.UTF_8)
        return file
    }

    private fun csvCell(value: String): String =
        if (value.contains(',') || value.contains('"') || value.contains('\n')) {
            "\"" + value.replace("\"", "\"\"") + "\""
        } else {
            value
        }

    // ---------- PDF ----------

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MARGIN = 40f
    private const val CONTENT_R = PAGE_W - MARGIN // 555
    private const val BOTTOM_LIMIT = 780f
    private const val FOOTER_Y = 812f
    private const val ROW_H = 17f
    private const val TABLE_HEADER_H = 20f

    // Column x positions.
    private const val COL_DATE = MARGIN
    private const val COL_CATEGORY = 118f
    private const val COL_NOTE = 240f
    private const val NOTE_MAX_W = 180f

    fun buildPdf(context: Context, month: YearMonth, data: MonthData): File {
        val typeface = loadTypeface(context, bold = false)
        val typefaceBold = loadTypeface(context, bold = true)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_GREEN; textSize = 20f; setTypeface(typefaceBold)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_GRAY; textSize = 12f; setTypeface(typeface)
        }
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_DARK; textSize = 12.5f; setTypeface(typefaceBold)
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_DARK; textSize = 10.5f; setTypeface(typeface)
        }
        val bodyBold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_DARK; textSize = 10.5f; setTypeface(typefaceBold)
        }
        val headerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_WHITE; textSize = 10.5f; setTypeface(typefaceBold)
        }
        val headerFill = Paint().apply { color = PRINT_GREEN; style = Paint.Style.FILL }
        val altFill = Paint().apply { color = PRINT_ROW_ALT; style = Paint.Style.FILL }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PRINT_GRAY; textSize = 9f; setTypeface(typeface)
            textAlign = Paint.Align.CENTER
        }

        val rows = data.transactions
        val categoryLines = if (data.categories.isEmpty()) 1 else data.categories.size
        val totalPages = simulatePages(rows.size, categoryLines)

        val doc = PdfDocument()
        var index = 0
        var pageNumber = 1
        while (true) {
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pageNumber).create()
            val page = doc.startPage(pageInfo)
            val canvas = page.canvas

            var rowsStartY: Float
            if (pageNumber == 1) {
                // Header: brand emblem + app name + statement title.
                BitmapFactory.decodeResource(context.resources, R.drawable.logo_emblem)
                    ?.let { logo ->
                        // Emblem aspect ≈ 1.38:1 — 48pt wide, centered
                        // vertically in the header band (36..84).
                        val logoH = 48f * logo.height.toFloat() / logo.width.toFloat()
                        val top = 36f + (48f - logoH) / 2f
                        canvas.drawBitmap(
                            logo, null,
                            RectF(MARGIN, top, MARGIN + 48f, top + logoH),
                            null
                        )
                    }
                canvas.drawText(context.getString(R.string.app_name), 100f, 62f, titlePaint)
                canvas.drawText(
                    context.getString(R.string.statement_title, month.label()),
                    100f, 82f, subtitlePaint
                )

                // Summary block.
                var y = 118f
                val summary = listOf(
                    context.getString(R.string.balance_label) to data.totalBalance.formatMoney(),
                    context.getString(R.string.month_income_label) to data.income.formatMoney(),
                    context.getString(R.string.month_expense_label) to data.expense.formatMoney()
                )
                for ((label, value) in summary) {
                    canvas.drawText(label, MARGIN, y, bodyPaint)
                    drawRight(canvas, value, y, bodyBold)
                    y += 16f
                }

                // Category totals.
                y += 10f
                canvas.drawText(context.getString(R.string.category_summary_title), MARGIN, y, sectionPaint)
                y += 18f
                if (data.categories.isEmpty()) {
                    canvas.drawText(context.getString(R.string.no_data_month), MARGIN, y, bodyPaint)
                    y += 15f
                } else {
                    for (row in data.categories) {
                        canvas.drawText(
                            fitText(bodyPaint, context.localizedCategoryName(row.category), 380f),
                            MARGIN, y, bodyPaint
                        )
                        val signed = (if (row.type == "income") "+ " else "- ") +
                            row.total.formatMoney()
                        drawRight(canvas, signed, y, bodyPaint)
                        y += 15f
                    }
                }

                // Table.
                y += 14f
                drawTableHeader(canvas, y, headerFill, headerTextPaint, context)
                rowsStartY = y + TABLE_HEADER_H + 12f
            } else {
                drawTableHeader(canvas, 48f, headerFill, headerTextPaint, context)
                rowsStartY = 48f + TABLE_HEADER_H + 12f
            }

            var rowOnPage = 0
            var y = rowsStartY
            while (index < rows.size && y <= BOTTOM_LIMIT) {
                val txn = rows[index]
                if (rowOnPage % 2 == 1) {
                    canvas.drawRect(MARGIN, y - 12f, CONTENT_R, y - 12f + ROW_H, altFill)
                }
                canvas.drawText(txn.date.prettyDate(), COL_DATE, y, bodyPaint)
                canvas.drawText(
                    fitText(bodyPaint, context.localizedCategoryName(txn.category), 115f),
                    COL_CATEGORY, y, bodyPaint
                )
                canvas.drawText(
                    fitText(bodyPaint, txn.note.orEmpty(), NOTE_MAX_W),
                    COL_NOTE, y, bodyPaint
                )
                val amountPaint = Paint(bodyBold).apply {
                    color = if (txn.type == "income") PRINT_INCOME else PRINT_EXPENSE
                }
                val signed = (if (txn.type == "income") "+ " else "- ") +
                    txn.amount.formatMoney()
                drawRight(canvas, signed, y, amountPaint)
                y += ROW_H
                index++
                rowOnPage++
            }

            canvas.drawText(
                context.getString(R.string.pdf_page, pageNumber, totalPages),
                PAGE_W / 2f, FOOTER_Y, footerPaint
            )
            doc.finishPage(page)
            if (index >= rows.size) break
            pageNumber++
        }

        val file = exportFile(context, month, "pdf")
        FileOutputStream(file).use { out -> doc.writeTo(out) }
        doc.close()
        return file
    }

    /**
     * Replicates the page-1 layout math so the footer can print
     * "Page X of Y" before the pages are drawn.
     */
    private fun simulatePages(rowCount: Int, categoryLines: Int): Int {
        var y = 118f + 3 * 16f // summary block
        y += 10f + 18f // categories title
        y += categoryLines * 15f
        y += 14f + TABLE_HEADER_H + 12f // table header + first row baseline
        val firstPageRows = maxOf(0, ((BOTTOM_LIMIT - y) / ROW_H).toInt() + 1)
        if (rowCount <= firstPageRows) return 1
        val laterRowsStart = 48f + TABLE_HEADER_H + 12f
        val laterPageRows = maxOf(1, ((BOTTOM_LIMIT - laterRowsStart) / ROW_H).toInt() + 1)
        val remaining = rowCount - firstPageRows
        return 1 + (remaining + laterPageRows - 1) / laterPageRows
    }

    private fun drawTableHeader(
        canvas: android.graphics.Canvas,
        top: Float,
        fill: Paint,
        textPaint: Paint,
        context: Context
    ) {
        canvas.drawRect(MARGIN, top, CONTENT_R, top + TABLE_HEADER_H, fill)
        val baseline = top + 14f
        canvas.drawText(context.getString(R.string.col_date), COL_DATE, baseline, textPaint)
        canvas.drawText(context.getString(R.string.col_category), COL_CATEGORY, baseline, textPaint)
        canvas.drawText(context.getString(R.string.col_note), COL_NOTE, baseline, textPaint)
        val amount = context.getString(R.string.col_amount)
        canvas.drawText(amount, CONTENT_R - textPaint.measureText(amount), baseline, textPaint)
    }

    private fun drawRight(canvas: android.graphics.Canvas, text: String, y: Float, paint: Paint) {
        canvas.drawText(text, CONTENT_R - paint.measureText(text), y, paint)
    }

    private fun fitText(paint: Paint, text: String, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        var trimmed = text
        while (trimmed.isNotEmpty() && paint.measureText("$trimmed…") > maxWidth) {
            trimmed = trimmed.dropLast(1)
        }
        return "$trimmed…"
    }

    /**
     * The bundled Purno typeface when Bengali is active (so Bengali prints
     * correctly); the platform sans otherwise.
     */
    private fun loadTypeface(context: Context, bold: Boolean): Typeface {
        if (Session.isBengali()) {
            try {
                val font = context.resources.getFont(
                    if (bold) R.font.purno_bold else R.font.purno_regular
                )
                if (font != null) return font
            } catch (e: Exception) {
                // Fall through to the platform default.
            }
        }
        return if (bold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.SANS_SERIF
    }

    private fun exportFile(context: Context, month: YearMonth, extension: String): File {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        return File(dir, "saifculus-statement-$month.$extension")
    }
}
