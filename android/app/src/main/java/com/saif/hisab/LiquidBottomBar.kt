package com.saif.hisab

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Premium bottom navigation: a floating translucent "glass" pill bar with a
 * raised center add button and a liquid selection indicator.
 *
 * The indicator is a real liquid blob, not a sliding rounded rect: its
 * outline is a closed smooth curve through 14 anchor points distributed
 * around the pill's perimeter, and every anchor rides on its own damped
 * spring with neighbour coupling, so disturbances travel around the outline
 * as waves — the surface of the "water" itself warps and ripples. The blob's
 * center rides on an underdamped spring, so a selection change flings it to
 * the target with a slight overshoot; while it moves fast it elongates along
 * the travel direction with a pinched waist (goo), and on landing the impact
 * injects a ripple impulse into the anchors that sloshes around the outline
 * for ~0.8s before the droplet is calm. Dragging pulls the water with the
 * finger — the leading edge bulges, the trailing edge necks in — and on
 * release it flings, gathers at the nearest tab and ripple-settles. A soft
 * gloss highlight that lags behind the motion and a lighter inner edge sell
 * the glass/water material. Physics runs inside onDraw (SystemClock deltas,
 * sub-stepped) only while something is awake; at rest the view is fully
 * static. All colors resolve from the active theme, so it follows every
 * color theme and the light/dark mode.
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
    private val blobEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = ColorUtils.setAlphaComponent(
            ColorUtils.blendARGB(containerColor, Color.WHITE, 0.38f), 90
        )
    }
    private val barPath = Path()
    private val blobPath = Path()
    private val barRect = RectF()

    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()

    private var selectedTab = 0
    private var animationToken = 0
    private var iconAnimator: ValueAnimator? = null

    // ---------- Liquid blob state ----------
    //
    // Center: an underdamped spring (position/velocity/target). Shape: the
    // capsule's scale, smoothed toward a target derived from speed (travel
    // goo) or from the drag stretch. Outline: ANCHOR_COUNT springs around
    // the perimeter with neighbour coupling so ripples travel like waves on
    // water. The physics loop runs inside onDraw while [awake]; when every
    // spring settles the loop stops and the view draws nothing new.

    private var blobCx = -1f
    private var centerVel = 0f // px/s
    private var springTarget = -1f
    private var springActive = false
    private var pendingSettleFx = false

    private var shapeScaleX = 1f
    private var shapeScaleY = 1f
    private var dirSign = 1f // last significant horizontal travel direction
    private var glossLag = 0f // px, gloss highlight parallax offset

    private val anchorOff = FloatArray(ANCHOR_COUNT)
    private val anchorVel = FloatArray(ANCHOR_COUNT)
    private val anchorBase = FloatArray(4) // x, y, nx, ny scratch
    private val blobPts = Array(ANCHOR_COUNT) { FloatArray(2) }

    private var awake = false
    private var lastFrameMs = 0L

    // Drag: the liquid follows the finger and stretches like pulled water;
    // on release it flings to the nearest tab and gathers there.
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var dragging = false
    private var lastDragX = 0f
    private var lastDragTime = 0L
    private var dragVelocity = 0f // px/ms, smoothed
    private var dragTargetScaleX = 1f
    private var dragTargetScaleY = 1f
    private var lastDragNearest = -1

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
                    ripple(0.9f)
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
        if (tab == selectedTab && blobCx >= 0f) return
        selectTab(tab, animate)
    }

    fun selectedTab(): Int = selectedTab

    private fun selectTab(tab: Int, animate: Boolean) {
        selectedTab = tab
        updateItemColors()
        cancelIconJelly()
        animationToken++
        if (!animate || width == 0 || blobCx < 0f) {
            // Snap: everything calm and centred on the tab.
            springActive = false
            pendingSettleFx = false
            centerVel = 0f
            if (width > 0) blobCx = slotCenterX(tabs[tab].slot)
            springTarget = blobCx
            shapeScaleX = 1f
            shapeScaleY = 1f
            anchorOff.fill(0f)
            anchorVel.fill(0f)
            awake = false
            invalidate()
            return
        }
        springTarget = slotCenterX(tabs[tab].slot)
        springActive = true
        pendingSettleFx = true
        wake()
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

    // ---------- Liquid physics ----------

    private fun wake() {
        if (!awake) {
            awake = true
            lastFrameMs = 0L
        }
        invalidate()
    }

    /**
     * Injects a ripple into the outline: each anchor gets a velocity kick
     * whose sign alternates twice around the perimeter (a standing wave that
     * the neighbour coupling then sends travelling), plus a small uniform
     * outward "breath". The damped anchor springs slosh it away over ~0.8s.
     */
    private fun ripple(strength: Float) {
        val kick = 82f * density * strength
        val breath = 30f * density * strength
        for (i in 0 until ANCHOR_COUNT) {
            val phase = i * (2.0 * PI * 2.0 / ANCHOR_COUNT)
            anchorVel[i] += (sin(phase) * kick).toFloat() + breath
        }
        wake()
    }

    private fun effectiveVel(): Float = when {
        dragging -> dragVelocity * 1000f
        springActive -> centerVel
        else -> 0f
    }

    private fun stepPhysics(dtMs: Long) {
        val dt = dtMs.coerceIn(1L, 50L) / 1000f
        val steps = max(1, (dt / 0.008f).toInt() + 1)
        val h = dt / steps
        repeat(steps) { stepOnce(h) }

        // Center spring arrival: snap, then the landing ripple + fx fire.
        if (springActive &&
            abs(blobCx - springTarget) < 0.5f && abs(centerVel) < 14f
        ) {
            blobCx = springTarget
            centerVel = 0f
            springActive = false
            if (pendingSettleFx) {
                pendingSettleFx = false
                ripple(1f)
                startIconJelly(selectedTab)
                tick()
            }
        }
        // Anchor rest state: zero out numerical dust so the loop can stop.
        var anchorsRest = true
        for (i in 0 until ANCHOR_COUNT) {
            if (abs(anchorOff[i]) > 0.05f || abs(anchorVel[i]) > 0.8f) {
                anchorsRest = false
                break
            }
        }
        if (anchorsRest) {
            anchorOff.fill(0f)
            anchorVel.fill(0f)
        }
        // Gloss parallax: the highlight lags behind the motion.
        val vel = effectiveVel()
        val glossTarget = (vel * -0.010f).coerceIn(-14f * density, 14f * density)
        glossLag += (glossTarget - glossLag) * min(1f, dt * 10f)
        if (abs(vel) > 40f) dirSign = if (vel > 0f) 1f else -1f
    }

    private fun stepOnce(h: Float) {
        // Center spring (underdamped: flings, overshoots a touch, settles).
        if (springActive && !dragging) {
            val accel = -CENTER_K * (blobCx - springTarget) - CENTER_C * centerVel
            centerVel = (centerVel + accel * h).coerceIn(-3600f, 3600f)
            blobCx += centerVel * h
        }
        // Shape scale: goo from speed while travelling, drag stretch while
        // dragging; smoothed so the body never pops.
        val targetSX: Float
        val targetSY: Float
        if (dragging) {
            targetSX = dragTargetScaleX
            targetSY = dragTargetScaleY
        } else {
            val speed = abs(effectiveVel())
            val goo = min(0.40f, speed * 0.00013f)
            targetSX = 1f + goo
            targetSY = 1f - goo * 0.35f
        }
        val blend = min(1f, h * 18f)
        shapeScaleX += (targetSX - shapeScaleX) * blend
        shapeScaleY += (targetSY - shapeScaleY) * blend

        // Anchor springs with neighbour coupling (waves travel the rim).
        val maxOff = dp(46) * 0.45f
        val prev = anchorOff.copyOf()
        for (i in 0 until ANCHOR_COUNT) {
            val left = prev[(i + ANCHOR_COUNT - 1) % ANCHOR_COUNT]
            val right = prev[(i + 1) % ANCHOR_COUNT]
            val lap = left + right - 2f * prev[i]
            val accel = -ANCHOR_K * prev[i] - ANCHOR_C * anchorVel[i] +
                ANCHOR_COUPLING * lap
            anchorVel[i] = (anchorVel[i] + accel * h).coerceIn(-3200f, 3200f)
        }
        for (i in 0 until ANCHOR_COUNT) {
            anchorOff[i] = (anchorOff[i] + anchorVel[i] * h).coerceIn(-maxOff, maxOff)
        }
    }

    private fun physicsSettled(): Boolean {
        if (dragging || springActive) return false
        for (i in 0 until ANCHOR_COUNT) {
            if (anchorOff[i] != 0f || anchorVel[i] != 0f) return false
        }
        return true
    }

    private fun tick() {
        try {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {
            // Haptics are a garnish; never let them break the bar.
        }
    }

    /** Small jelly bounce on one tab's icon (damped, ~650ms). */
    private fun startIconJelly(tabIndex: Int) {
        cancelIconJelly()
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

    private fun cancelIconJelly() {
        iconAnimator?.cancel()
        iconAnimator = null
        iconViews.forEach { it.scaleX = 1f; it.scaleY = 1f }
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
        // Take over from any running motion; the liquid is in the
        // finger's hand now.
        springActive = false
        pendingSettleFx = false
        centerVel = 0f
        cancelIconJelly()
        animationToken++
        parent?.requestDisallowInterceptTouchEvent(true)
        lastDragX = x
        lastDragTime = SystemClock.uptimeMillis()
        dragVelocity = 0f
        dragTargetScaleX = shapeScaleX
        dragTargetScaleY = shapeScaleY
        if (blobCx < 0f) {
            blobCx = slotCenterX(tabs[selectedTab].slot)
        }
        lastDragNearest = nearestTab(blobCx)
        wake()
    }

    private fun updateDrag(x: Float) {
        val now = SystemClock.uptimeMillis()
        val dt = max(1L, now - lastDragTime)
        val instantV = (x - lastDragX) / dt.toFloat()
        dragVelocity = dragVelocity * 0.7f + instantV * 0.3f
        lastDragX = x
        lastDragTime = now

        val firstCenter = slotCenterX(tabs.first().slot)
        val lastCenter = slotCenterX(tabs.last().slot)
        blobCx = x.coerceIn(min(firstCenter, lastCenter), max(firstCenter, lastCenter))

        // Stretch like pulled water: grows with the distance from the
        // anchor (the selected item) and with flick velocity, and thins
        // slightly as it elongates.
        val anchor = slotCenterX(tabs[selectedTab].slot)
        val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT
        val distFactor = min(1f, abs(blobCx - anchor) / (slotWidth * 1.6f))
        val velFactor = min(1f, abs(dragVelocity) / 2.2f)
        val stretch = max(distFactor, velFactor * 0.85f)
        dragTargetScaleX = 1f + 0.55f * stretch
        dragTargetScaleY = 1f - 0.13f * stretch

        // A soft tick each time the droplet's center passes a tab center.
        val nearest = nearestTab(blobCx)
        if (nearest != lastDragNearest) {
            lastDragNearest = nearest
            tick()
        }
        invalidate()
    }

    private fun endDrag() {
        parent?.requestDisallowInterceptTouchEvent(false)
        // Fling with the finger's momentum; the spring pools the water at
        // the nearest tab, overshoots a touch, then ripple-settles.
        val nearest = nearestTab(blobCx)
        centerVel = (dragVelocity * 1000f).coerceIn(-3500f, 3500f)
        if (nearest != selectedTab) {
            selectedTab = nearest
            updateItemColors()
            onTabSelected?.invoke(nearest)
        }
        springTarget = slotCenterX(tabs[nearest].slot)
        springActive = true
        pendingSettleFx = true
        wake()
    }

    private fun nearestTab(x: Float): Int =
        tabs.indices.minByOrNull { abs(x - slotCenterX(tabs[it].slot)) } ?: selectedTab

    // ---------- Layout ----------

    private fun slotCenterX(slot: Int): Float {
        val barWidth = width - 2f * dp(BAR_SIDE)
        val slotWidth = barWidth / SLOT_COUNT
        return dp(BAR_SIDE) + slotWidth * (slot + 0.5f)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (blobCx < 0f && width > 0) {
            blobCx = slotCenterX(tabs[selectedTab].slot)
            springTarget = blobCx
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && blobCx >= 0f && !awake) {
            blobCx = slotCenterX(tabs[selectedTab].slot)
            springTarget = blobCx
        }
    }

    override fun onDetachedFromWindow() {
        awake = false
        cancelIconJelly()
        super.onDetachedFromWindow()
    }

    // ---------- Drawing ----------

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0) return

        // Physics lives in the draw loop: step with the real frame delta,
        // draw, and keep the loop alive only while something is awake.
        if (awake) {
            val now = SystemClock.uptimeMillis()
            val dt = if (lastFrameMs == 0L) 16L else now - lastFrameMs
            lastFrameMs = now
            stepPhysics(dt)
        }

        drawBar(canvas)
        if (blobCx >= 0f) drawBlob(canvas)

        if (awake) {
            if (physicsSettled()) {
                awake = false
                lastFrameMs = 0L
            } else {
                invalidate()
            }
        }
    }

    private fun drawBar(canvas: Canvas) {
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
    }

    /**
     * Builds the blob outline for the current state: anchor base points on
     * the (possibly goo-stretched) capsule, displaced along their normals by
     * the anchor springs plus the directional shaping — leading edge bulges
     * with the motion, trailing edge necks in, top/bottom cave into a waist —
     * then smoothed into one continuous curve with midpoint quadratic
     * Béziers, so the outline is never a rigid rectangle.
     */
    private fun buildBlobPath(centerY: Float) {
        val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT.toFloat()
        val w = slotWidth * 0.80f * shapeScaleX
        val h = dp(46) * shapeScaleY
        val halfW = w / 2f
        val halfH = h / 2f
        val r = halfH
        val stretchAmt = shapeScaleX - 1f
        for (i in 0 until ANCHOR_COUNT) {
            capsulePoint(i.toFloat() / ANCHOR_COUNT, halfW, halfH, anchorBase)
            val nx = anchorBase[2]
            val ny = anchorBase[3]
            val lead = nx * dirSign
            val bulge = stretchAmt * r *
                (0.55f * max(0f, lead) + 0.42f * min(0f, lead))
            val waist = -stretchAmt * r * 0.30f * ny * ny
            val off = anchorOff[i] + bulge + waist
            blobPts[i][0] = blobCx + anchorBase[0] + nx * off
            blobPts[i][1] = centerY + anchorBase[1] + ny * off
        }
        blobPath.reset()
        var mx = (blobPts[ANCHOR_COUNT - 1][0] + blobPts[0][0]) / 2f
        var my = (blobPts[ANCHOR_COUNT - 1][1] + blobPts[0][1]) / 2f
        blobPath.moveTo(mx, my)
        for (i in 0 until ANCHOR_COUNT) {
            val n = (i + 1) % ANCHOR_COUNT
            mx = (blobPts[i][0] + blobPts[n][0]) / 2f
            my = (blobPts[i][1] + blobPts[n][1]) / 2f
            blobPath.quadTo(blobPts[i][0], blobPts[i][1], mx, my)
        }
        blobPath.closePath()
    }

    /** Point + outward normal on a capsule perimeter at arc fraction [s]. */
    private fun capsulePoint(s: Float, halfW: Float, halfH: Float, out: FloatArray) {
        val r = halfH
        val a = max(0f, halfW - r)
        val straight = 2f * a
        val arc = PI.toFloat() * r
        val perim = 2f * straight + 2f * arc
        var d = s * perim
        when {
            d < straight -> {
                out[0] = -a + d; out[1] = -r; out[2] = 0f; out[3] = -1f
            }
            d < straight + arc -> {
                val th = -PI / 2 + (d - straight) / r
                val c = cos(th).toFloat()
                val sn = sin(th).toFloat()
                out[0] = a + r * c; out[1] = r * sn; out[2] = c; out[3] = sn
            }
            d < 2f * straight + arc -> {
                d -= straight + arc
                out[0] = a - d; out[1] = r; out[2] = 0f; out[3] = 1f
            }
            else -> {
                val th = PI / 2 + (d - 2f * straight - arc) / r
                val c = cos(th).toFloat()
                val sn = sin(th).toFloat()
                out[0] = -a + r * c; out[1] = r * sn; out[2] = c; out[3] = sn
            }
        }
    }

    private fun drawBlob(canvas: Canvas) {
        val top = dp(BAR_TOP).toFloat()
        val bottom = top + dp(BAR_H)
        val centerY = (top + bottom) / 2f
        buildBlobPath(centerY)

        // Body: the theme's primary-container color, as before.
        canvas.drawPath(blobPath, indicatorPaint)

        val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT.toFloat()
        val w = slotWidth * 0.80f * shapeScaleX
        val h = dp(46) * shapeScaleY

        canvas.save()
        canvas.clipPath(blobPath)
        // Soft gloss: a radial highlight near the top-left that lags a
        // little against the direction of travel (parallax).
        val glossCx = blobCx - w * 0.20f + glossLag
        val glossCy = centerY - h * 0.26f
        val glossR = w * 0.46f
        glossPaint.setShader(
            RadialGradient(
                glossCx, glossCy, glossR,
                ColorUtils.setAlphaComponent(Color.WHITE, 48),
                ColorUtils.setAlphaComponent(Color.WHITE, 0),
                Shader.TileMode.CLAMP
            )
        )
        canvas.drawCircle(glossCx, glossCy, glossR, glossPaint)
        glossPaint.setShader(null)
        // Subtle lighter inner edge (the stroke is clipped to the blob, so
        // only its inner half shows — a ~1dp bright rim inside the water).
        canvas.drawPath(blobPath, blobEdgePaint)
        canvas.restore()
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

        // Liquid physics tuning.
        private const val ANCHOR_COUNT = 14 // springs around the outline
        private const val ANCHOR_K = 210f // anchor spring stiffness
        private const val ANCHOR_C = 8.5f // anchor damping (underdamped)
        private const val ANCHOR_COUPLING = 90f // rim wave propagation
        private const val CENTER_K = 120f // center spring stiffness
        private const val CENTER_C = 16.2f // center damping (slight overshoot)
    }
}
