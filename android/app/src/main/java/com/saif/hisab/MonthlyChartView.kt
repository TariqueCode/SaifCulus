package com.saif.hisab

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat

/**
 * Lightweight last-6-months income vs expense bar chart, drawn on Canvas —
 * no chart library. Colors come from the theme-aware color resources, so it
 * looks right in both light and dark mode. Safe with empty/all-zero data.
 */
class MonthlyChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var bars: List<MonthBar> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density

    // Income bars follow the active color theme's primary color; expense
    // bars keep the semantic expense color.
    private val incomePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = attrColor(com.google.android.material.R.attr.colorPrimary)
        style = Paint.Style.FILL
    }
    private val expensePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.expense)
        style = Paint.Style.FILL
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.outline)
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        alpha = 120
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = attrColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
        textSize = 11f * resources.displayMetrics.scaledDensity
        textAlign = Paint.Align.CENTER
    }

    private fun attrColor(attr: Int): Int {
        val typed = TypedValue()
        return if (context.theme.resolveAttribute(attr, typed, true)) typed.data
        else ContextCompat.getColor(context, R.color.text_secondary)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (bars.isEmpty()) return

        val labelHeight = 18f * density
        val topPad = 6f * density
        val chartBottom = height - labelHeight
        val chartHeight = chartBottom - topPad
        if (chartHeight <= 0 || width <= 0) return

        // Grid lines at 0 / 50% / 100%.
        for (fraction in listOf(0f, 0.5f, 1f)) {
            val y = chartBottom - chartHeight * fraction
            canvas.drawLine(0f, y, width.toFloat(), y, gridPaint)
        }

        val maxValue = bars.maxOf { maxOf(it.income, it.expense) }
        val scaleMax = if (maxValue > 0) maxValue else 1.0

        val groupWidth = width.toFloat() / bars.size
        val barWidth = groupWidth * 0.26f
        val gap = groupWidth * 0.06f
        val corner = 3f * density

        bars.forEachIndexed { index, bar ->
            val centerX = groupWidth * index + groupWidth / 2f
            val incomeH = (chartHeight * (bar.income / scaleMax)).toFloat()
            val expenseH = (chartHeight * (bar.expense / scaleMax)).toFloat()

            val incomeLeft = centerX - gap / 2f - barWidth
            if (incomeH > 0f) {
                canvas.drawRoundRect(
                    incomeLeft, chartBottom - incomeH, incomeLeft + barWidth, chartBottom,
                    corner, corner, incomePaint
                )
            }
            val expenseLeft = centerX + gap / 2f
            if (expenseH > 0f) {
                canvas.drawRoundRect(
                    expenseLeft, chartBottom - expenseH, expenseLeft + barWidth, chartBottom,
                    corner, corner, expensePaint
                )
            }

            canvas.drawText(bar.label, centerX, height - 4f * density, labelPaint)
        }
    }
}
