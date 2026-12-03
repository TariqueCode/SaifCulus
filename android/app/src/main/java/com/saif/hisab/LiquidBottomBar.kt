package com.saif.hisab

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Premium bottom navigation: a floating translucent "glass" pill bar with a
 * raised center add button and a liquid selection indicator. When the
 * selection moves, the pill behind the active item stretches horizontally
 * while travelling (like a drop of water sliding along the bar) and then
 * sloshes — a damped squash-and-stretch wobble with a slight rock — as it
 * settles, like water finding its level. Dragging a finger across the bar
 * pulls the liquid along: it follows the finger, elongating with drag
 * distance and velocity and thinning slightly, and on release it flows to
 * the nearest tab, gathers back into a droplet and wobbles. A glossy top
 * highlight and a hairline stroke give the bar its glass look. All colors
 * resolve from the active theme, so it follows every color theme and the
 * light/dark mode.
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
    private val onContainerColor = context.themeColor(
        com.google.android.material.R.attr.colorOnPrimaryContainer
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

    // Wobble: a damped squash-and-stretch oscillation layered on top of the
    // travel scales (the two never write the same fields — onDraw multiplies
    // them), plus a slight rotation, so the droplet sloshes like water when
    // it lands. The tapped icon gets its own jelly bounce.
    private var wobbleScaleX = 1f
    private var wobbleScaleY = 1f
    private var wobbleRotation = 0f
    private var wobbleAnimator: ValueAnimator? = null
    private var iconAnimator: ValueAnimator? = null

    // Drag: the liquid follows the finger and stretches like pulled water;
    // on release it gathers at the nearest tab.
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var dragging = false
    private var lastDragX = 0f
    private var lastDragTime = 0L
    private var dragVelocity = 0f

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
            setColorFilter(onPrimaryColor)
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
                } else {
                    // Tapping the current tab still makes the water react.
                    startWobble()
                    startIconJelly(tabIndex)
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
            // The selected item sits ON the primary-container pill, so its
            // content uses the matching on-container color (readable in
            // every theme and mode); unselected items use the muted tone.
            val color = if (active) onContainerColor else mutedColor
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
        wobbleAnimator?.cancel()
        resetWobble()
        iconAnimator?.cancel()
        iconViews.forEach { it.scaleX = 1f; it.scaleY = 1f }
        animationToken++
        if (!animate || indicatorCenterX < 0f || width == 0) {
            indicatorCenterX = target
            indicatorScaleX = 1f
            indicatorScaleY = 1f
            invalidate()
            return
        }
        val from = indicatorCenterX
        val fromScaleX = indicatorScaleX
        val fromScaleY = indicatorScaleY
        val token = animationToken
        travelAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 430
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                indicatorCenterX = from + (target - from) * t
                // The droplet stretches as it travels (or, when gathering
                // after a drag, contracts from its stretched shape), thins
                // vertically a touch, and returns to shape on arrival.
                val stretch = sin(t * PI).toFloat()
                val baseX = fromScaleX + (1f - fromScaleX) * t
                val baseY = fromScaleY + (1f - fromScaleY) * t
                indicatorScaleX = baseX + (baseX * 0.38f) * stretch * (1f - t * 0.35f)
                indicatorScaleY = baseY - 0.10f * stretch
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (token != animationToken) return
                    indicatorScaleX = 1f
                    indicatorScaleY = 1f
                    invalidate()
                    // Landed: the water sloshes and the icon bounces.
                    startWobble()
                    startIconJelly(selectedTab)
                }
            })
            start()
        }
    }

    /**
     * The liquid settle: a damped squash-and-stretch oscillation (~750ms).
     * scaleX and scaleY move in opposite phase and the pill rocks by under
     * two degrees, decaying like water finding its level. Restarts cleanly:
     * any running wobble is cancelled and its transforms reset first.
     */
    private fun startWobble() {
        wobbleAnimator?.cancel()
        resetWobble()
        val token = animationToken
        wobbleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 750
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { anim ->
                if (token != animationToken) return@addUpdateListener
                val t = anim.animatedValue as Float
                val envelope = exp(-4.0 * t)
                val osc = sin(t * 2.0 * PI * 2.3)
                val oscShifted = sin(t * 2.0 * PI * 2.3 - 1.1)
                wobbleScaleX = 1f + (0.16 * envelope * osc).toFloat()
                wobbleScaleY = 1f - (0.12 * envelope * osc).toFloat()
                wobbleRotation = (1.8 * envelope * oscShifted).toFloat()
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (token != animationToken) return
                    resetWobble()
                    invalidate()
                }

                override fun onAnimationCancel(animation: android.animation.Animator) {
                    resetWobble()
                }
            })
            start()
        }
    }

    private fun resetWobble() {
        wobbleScaleX = 1f
        wobbleScaleY = 1f
        wobbleRotation = 0f
    }

    /** Small jelly bounce on one tab's icon (damped, ~650ms). */
    private fun startIconJelly(tabIndex: Int) {
        iconAnimator?.cancel()
        iconViews.forEach { it.scaleX = 1f; it.scaleY = 1f }
        val icon = iconViews.getOrNull(tabIndex) ?: return
        val token = animationToken
        iconAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 650
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { anim ->
                if (token != animationToken) return@addUpdateListener
                val t = anim.animatedValue as Float
                val d = exp(-4.5 * t) * sin(t * 2.0 * PI * 2.2)
                icon.scaleX = 1f + (0.22 * d).toFloat()
                icon.scaleY = 1f - (0.16 * d).toFloat()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    icon.scaleX = 1f
                    icon.scaleY = 1f
                }

                override fun onAnimationCancel(animation: android.animation.Animator) {
                    icon.scaleX = 1f
                    icon.scaleY = 1f
                }
            })
            start()
        }
    }

    // ---------- Drag: the liquid follows the finger ----------

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x
                touchDownY = ev.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - touchDownX
                val dy = ev.y - touchDownY
                if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                    dragging = true
                    beginDrag(ev.x)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) {
                updateDrag(ev.x)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                endDrag()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun beginDrag(x: Float) {
        // Take over from any running animation; the liquid is in the
        // finger's hand now.
        travelAnimator?.cancel()
        wobbleAnimator?.cancel()
        resetWobble()
        iconAnimator?.cancel()
        iconViews.forEach { it.scaleX = 1f; it.scaleY = 1f }
        animationToken++
        parent?.requestDisallowInterceptTouchEvent(true)
        lastDragX = x
        lastDragTime = android.os.SystemClock.uptimeMillis()
        dragVelocity = 0f
        if (indicatorCenterX < 0f) {
            indicatorCenterX = slotCenterX(tabs[selectedTab].slot)
        }
    }

    private fun updateDrag(x: Float) {
        val now = android.os.SystemClock.uptimeMillis()
        val dt = max(1L, now - lastDragTime)
        val instantV = (x - lastDragX) / dt.toFloat()
        dragVelocity = dragVelocity * 0.7f + instantV * 0.3f
        lastDragX = x
        lastDragTime = now

        val firstCenter = slotCenterX(tabs.first().slot)
        val lastCenter = slotCenterX(tabs.last().slot)
        indicatorCenterX = x.coerceIn(min(firstCenter, lastCenter), max(firstCenter, lastCenter))

        // Stretch like pulled water: grows with the distance from the
        // anchor (the selected item) and with flick velocity, and thins
        // slightly as it elongates.
        val anchor = slotCenterX(tabs[selectedTab].slot)
        val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT
        val distFactor = min(1f, abs(indicatorCenterX - anchor) / (slotWidth * 1.6f))
        val velFactor = min(1f, abs(dragVelocity) / 2.2f)
        val stretch = max(distFactor, velFactor * 0.85f)
        indicatorScaleX = 1f + 0.55f * stretch
        indicatorScaleY = 1f - 0.13f * stretch
        invalidate()
    }

    private fun endDrag() {
        parent?.requestDisallowInterceptTouchEvent(false)
        // Pool at the nearest tab.
        val nearest = tabs.indices.minByOrNull {
            abs(indicatorCenterX - slotCenterX(tabs[it].slot))
        } ?: selectedTab
        if (nearest != selectedTab) {
            selectTab(nearest, animate = true)
            onTabSelected?.invoke(nearest)
        } else {
            // Same tab: flow back and gather there.
            animateIndicator(animate = true)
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

        // Liquid indicator pill behind the selected item. Travel stretch
        // and wobble slosh compose multiplicatively; the wobble also rocks
        // the pill a degree or two around its center.
        if (indicatorCenterX >= 0f) {
            val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT.toFloat()
            val pillW = slotWidth * 0.80f * indicatorScaleX * wobbleScaleX
            val pillH = dp(46) * indicatorScaleY * wobbleScaleY
            val centerY = (top + bottom) / 2f
            val pill = RectF(
                indicatorCenterX - pillW / 2f, centerY - pillH / 2f,
                indicatorCenterX + pillW / 2f, centerY + pillH / 2f
            )
            val rotated = wobbleRotation != 0f
            if (rotated) {
                canvas.save()
                canvas.rotate(wobbleRotation, indicatorCenterX, centerY)
            }
            canvas.drawRoundRect(pill, pillH / 2f, pillH / 2f, indicatorPaint)
            if (rotated) canvas.restore()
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
