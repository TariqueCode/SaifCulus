package com.saif.hisab

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.sin

/**
 * Premium bottom navigation: a floating translucent "glass" pill bar with a
 * raised center add button and a liquid selection indicator. When the
 * selection moves, the pill behind the active item stretches horizontally
 * while travelling (like a drop of water sliding along the bar) and settles
 * with a small droplet bounce. A glossy top highlight and a hairline stroke
 * give the bar its glass look. All colors resolve from the active theme, so
 * it follows every color theme and the light/dark mode.
 */
class LiquidBottomBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private data class TabDef(val iconRes: Int, val labelRes: Int, val slot: Int)

    private val tabs = listOf(
        TabDef(R.drawable.ic_home, R.string.nav_home, 0),
        TabDef(R.drawable.ic_list, R.string.nav_transactions, 1),
        TabDef(R.drawable.ic_chart, R.string.nav_stats, 3),
        TabDef(R.drawable.ic_settings, R.string.nav_settings, 4)
    )

    /** Called when the user taps a tab (not on programmatic selection). */
    var onTabSelected: ((Int) -> Unit)? = null

    /** Called when the raised center add button is tapped. */
    var onAddClicked: (() -> Unit)? = null

    private val density = resources.displayMetrics.density

    private val primaryColor = context.themeColor(
        com.google.android.material.R.attr.colorPrimary
    )
    private val containerColor = context.themeColor(
        com.google.android.material.R.attr.colorPrimaryContainer
    )
    private val surfaceColor = context.themeColor(
        com.google.android.material.R.attr.colorSurface
    )
    private val onSurfaceColor = context.themeColor(
        com.google.android.material.R.attr.colorOnSurface
    )
    private val mutedColor = context.themeColor(
        com.google.android.material.R.attr.colorOnSurfaceVariant
    )
    private val onPrimaryColor = context.themeColor(
        com.google.android.material.R.attr.colorOnPrimary
    )

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val indicatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = containerColor
    }
    private val barPath = Path()
    private val barRect = RectF()

    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()

    private var selectedTab = 0
    private var indicatorCenterX = -1f
    private var indicatorScaleX = 1f
    private var indicatorScaleY = 1f
    private var travelAnimator: ValueAnimator? = null
    private var animationToken = 0

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        // Row of 5 slots over the bar: 4 tab items + a center spacer that
        // leaves room for the raised add button.
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(BAR_H)).apply {
                topMargin = dp(BAR_TOP)
                leftMargin = dp(BAR_SIDE)
                rightMargin = dp(BAR_SIDE)
            }
        }
        for (slot in 0 until SLOT_COUNT) {
            if (slot == CENTER_SLOT) {
                row.addView(
                    View(context),
                    LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                )
            } else {
                val tabIndex = tabs.indexOfFirst { it.slot == slot }
                row.addView(createItem(tabIndex, tabs[tabIndex]))
            }
        }
        addView(row)

        // Raised center add button.
        val addButton = ImageView(context).apply {
            layoutParams = LayoutParams(dp(ADD_SIZE), dp(ADD_SIZE)).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = dp(ADD_TOP)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(primaryColor)
                setStroke(dp(3), surfaceColor)
            }
            setImageResource(R.drawable.ic_add)
            setColorFilter(Color.WHITE)
            setPadding(dp(15), dp(15), dp(15), dp(15))
            elevation = 6f * density
            contentDescription = context.getString(R.string.add_transaction)
            isClickable = true
            isFocusable = true
            setOnClickListener { onAddClicked?.invoke() }
        }
        addView(addButton)

        updateItemColors()
    }

    private fun createItem(tabIndex: Int, tab: TabDef): LinearLayout {
        val item = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                0, LayoutParams.MATCH_PARENT, 1f
            )
            isClickable = true
            isFocusable = true
            val typed = android.util.TypedValue()
            if (context.theme.resolveAttribute(
                    android.R.attr.selectableItemBackgroundBorderless, typed, true
                )
            ) {
                background = ContextCompat.getDrawable(context, typed.resourceId)
            }
            setOnClickListener {
                if (tabIndex != selectedTab) {
                    selectTab(tabIndex, animate = true)
                    onTabSelected?.invoke(tabIndex)
                }
            }
        }
        val icon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
            setImageResource(tab.iconRes)
            contentDescription = context.getString(tab.labelRes)
        }
        val label = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2) }
            text = context.getString(tab.labelRes)
            textSize = 11f
            maxLines = 1
        }
        item.addView(icon)
        item.addView(label)
        iconViews.add(icon)
        labelViews.add(label)
        return item
    }

    /** Selects a tab programmatically (no callback). */
    fun setSelected(tab: Int, animate: Boolean) {
        if (tab == selectedTab && indicatorCenterX >= 0f) return
        selectTab(tab, animate)
    }

    fun selectedTab(): Int = selectedTab

    private fun selectTab(tab: Int, animate: Boolean) {
        selectedTab = tab
        updateItemColors()
        animateIndicator(animate)
    }

    private fun updateItemColors() {
        tabs.forEachIndexed { index, _ ->
            val active = index == selectedTab
            val color = if (active) primaryColor else mutedColor
            iconViews[index].setColorFilter(color)
            labelViews[index].setTextColor(color)
            labelViews[index].setTypeface(
                null, if (active) Typeface.BOLD else Typeface.NORMAL
            )
        }
    }

    // ---------- Liquid indicator ----------

    private fun slotCenterX(slot: Int): Float {
        val barWidth = width - 2f * dp(BAR_SIDE)
        val slotWidth = barWidth / SLOT_COUNT
        return dp(BAR_SIDE) + slotWidth * (slot + 0.5f)
    }

    private fun animateIndicator(animate: Boolean) {
        val target = slotCenterX(tabs[selectedTab].slot)
        travelAnimator?.cancel()
        animationToken++
        if (!animate || indicatorCenterX < 0f || width == 0) {
            indicatorCenterX = target
            indicatorScaleX = 1f
            indicatorScaleY = 1f
            invalidate()
            return
        }
        val from = indicatorCenterX
        val token = animationToken
        travelAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 430
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                indicatorCenterX = from + (target - from) * t
                // The droplet stretches as it travels, thins vertically a
                // touch, and returns to shape on arrival.
                val stretch = sin(t * PI).toFloat()
                indicatorScaleX = 1f + 0.38f * stretch
                indicatorScaleY = 1f - 0.10f * stretch
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (token != animationToken) return
                    // Small settle bounce, like a drop finding its level.
                    ValueAnimator.ofFloat(1f, 1.07f, 1f).apply {
                        duration = 200
                        addUpdateListener { anim ->
                            val v = anim.animatedValue as Float
                            indicatorScaleX = v
                            indicatorScaleY = 1f - (v - 1f) * 0.5f
                            invalidate()
                        }
                        start()
                    }
                }
            })
            start()
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (indicatorCenterX < 0f && width > 0) {
            indicatorCenterX = slotCenterX(tabs[selectedTab].slot)
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && indicatorCenterX >= 0f) {
            indicatorCenterX = slotCenterX(tabs[selectedTab].slot)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0) return

        val top = dp(BAR_TOP).toFloat()
        val bottom = top + dp(BAR_H)
        barRect.set(dp(BAR_SIDE).toFloat(), top, width - dp(BAR_SIDE).toFloat(), bottom)
        val radius = dp(BAR_H) / 2f
        barPath.reset()
        barPath.addRoundRect(barRect, radius, radius, Path.Direction.CW)

        // Glass body: theme surface, nearly opaque.
        barPaint.color = ColorUtils.setAlphaComponent(surfaceColor, 242)
        canvas.drawPath(barPath, barPaint)

        // Glossy highlight across the top of the glass.
        glossPaint.setShader(
            LinearGradient(
                0f, barRect.top, 0f, barRect.top + barRect.height() * 0.55f,
                ColorUtils.setAlphaComponent(onSurfaceColor, 30),
                ColorUtils.setAlphaComponent(onSurfaceColor, 0),
                Shader.TileMode.CLAMP
            )
        )
        canvas.save()
        canvas.clipPath(barPath)
        canvas.drawRect(barRect, glossPaint)
        canvas.restore()
        glossPaint.setShader(null)

        // Hairline edge.
        strokePaint.color = ColorUtils.setAlphaComponent(onSurfaceColor, 34)
        canvas.drawPath(barPath, strokePaint)

        // Liquid indicator pill behind the selected item.
        if (indicatorCenterX >= 0f) {
            val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT.toFloat()
            val pillW = slotWidth * 0.80f * indicatorScaleX
            val pillH = dp(46) * indicatorScaleY
            val centerY = (top + bottom) / 2f
            val pill = RectF(
                indicatorCenterX - pillW / 2f, centerY - pillH / 2f,
                indicatorCenterX + pillW / 2f, centerY + pillH / 2f
            )
            canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, indicatorPaint)
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    companion object {
        private const val SLOT_COUNT = 5
        private const val CENTER_SLOT = 2
        private const val BAR_SIDE = 16 // dp, bar inset from the view edges
        private const val BAR_TOP = 24 // dp, bar offset from the view top
        private const val BAR_H = 60 // dp, bar height
        private const val ADD_SIZE = 56 // dp, center add button size
        private const val ADD_TOP = 0 // dp, add button top margin
    }
}
