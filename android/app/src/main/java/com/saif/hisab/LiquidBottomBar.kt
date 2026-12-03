package com.saif.hisab

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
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
 * Premium bottom navigation: a floating glass pill bar with a raised center
 * add button and a liquid selection indicator that behaves like a droplet
 * of water.
 *
 * Touch model — the droplet follows the fingertip:
 *  - FREE DRAG: while the user drags anywhere on the bar, the droplet's
 *    center is driven by a fast, slightly underdamped spring toward the
 *    finger's x (continuous — it can sit anywhere along the bar, not just
 *    on tab centers). It leans and stretches into the direction of motion,
 *    its trailing side lags and necks, and quick wiggles inject a slosh
 *    into the outline springs so the surface ripples like real water. It
 *    also drifts a little toward the finger's y and squashes slightly
 *    under the press, and it contracts toward a round droplet shape
 *    (~1.15× as wide as tall) while held.
 *  - STOP POINTS = THE OPTIONS: on release the droplet flows with the
 *    finger's leftover momentum to the NEAREST tab center — the only
 *    places it is ever allowed to rest — overshoots a touch, ripple-
 *    settles, expands back into the tab's pill, and that tab becomes the
 *    selection.
 *  - TAP: a tap sends the droplet flowing to the tapped tab (goo stretch
 *    while travelling); tapping the current tab ripples it. A press that
 *    starts and ends on the raised center + button clicks it — drags that
 *    begin on the button are never stolen.
 *
 * Look — glassy, in the logo's language: the droplet is filled with a
 * diagonal gradient from the theme's primary to its secondary (azure →
 * lime in the brand theme), carries a soft drop shadow, a specular gloss
 * that lags behind the motion, and a light rim along its top edge; the
 * selected icon and label sit on it in white with a faint shadow. The
 * track is a glassy vertical gradient (surfaceVariant → surface) with a
 * top inner highlight, a hairline edge and a soft outer shadow.
 *
 * Shape: the outline is a closed smooth curve through 14 anchor springs
 * around the perimeter with neighbour coupling, so waves travel the rim.
 * Physics runs inside onDraw (SystemClock deltas, sub-stepped) only while
 * something is awake; at rest every spring is provably zeroed and the view
 * is fully static. All colors resolve from the active theme, so it follows
 * every color theme and the light/dark mode.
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
    private val secondaryColor = context.themeColor(
        com.google.android.material.R.attr.colorSecondary
    )
    private val surfaceColor = context.themeColor(
        com.google.android.material.R.attr.colorSurface
    )
    private val surfaceVariantColor = context.themeColor(
        com.google.android.material.R.attr.colorSurfaceVariant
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
        color = primaryColor
    }
    /** Light rim along the droplet's top edge (shader set per draw). */
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    /** Soft blurred dark copies, drawn offset, read as drop shadows. */
    private val blobShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(Color.BLACK, 64)
        maskFilter = BlurMaskFilter(5f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val barShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ColorUtils.setAlphaComponent(Color.BLACK, 46)
        maskFilter = BlurMaskFilter(6f * density, BlurMaskFilter.Blur.NORMAL)
    }
    private val barPath = Path()
    private val blobPath = Path()
    private val barRect = RectF()

    private val iconViews = mutableListOf<ImageView>()
    private val labelViews = mutableListOf<TextView>()
    private var addButton: ImageView? = null

    private var selectedTab = 0
    private var animationToken = 0
    private var iconAnimator: ValueAnimator? = null

    // ---------- Liquid state ----------
    //
    // Center: one spring-driven position with two drivers — a travel spring
    // (tap / programmatic / release fling toward a stop point) and a follow
    // spring (while dragging, chasing the fingertip). Width morphs between
    // the tab pill and a round droplet; height squashes under press and
    // speed. Outline: ANCHOR_COUNT springs around the perimeter with
    // neighbour coupling so ripples travel like waves on water, plus a
    // slosh term fed by the center's acceleration. The physics loop runs
    // inside onDraw while [awake]; when everything settles it stops.

    private var blobCx = -1f
    private var centerVel = 0f // px/s
    private var prevCenterVel = 0f // px/s, for the slosh acceleration term
    private var springTarget = -1f
    private var springActive = false
    private var pendingSettleFx = false

    private var followTargetX = -1f // fingertip x while dragging
    private var fingerY = 0f // fingertip y while dragging
    private var blobCyOff = 0f // droplet's smoothed vertical drift, px
    private var morphW = -1f // droplet base width, px (droplet <-> pill)
    private var shapeScaleY = 1f
    private var dirSign = 1f // last significant horizontal travel direction
    private var glossLag = 0f // px, gloss highlight parallax offset

    private val anchorOff = FloatArray(ANCHOR_COUNT)
    private val anchorVel = FloatArray(ANCHOR_COUNT)
    private val anchorBase = FloatArray(4) // x, y, nx, ny scratch
    private val blobPts = Array(ANCHOR_COUNT) { FloatArray(2) }

    private var awake = false
    private var lastFrameMs = 0L

    // Drag bookkeeping.
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var downOnAdd = false
    private var dragging = false
    private var lastDragX = 0f
    private var lastDragTime = 0L
    private var dragVelocity = 0f // px/ms, smoothed (release fling)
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
        val addBtn = ImageView(context).apply {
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
        addButton = addBtn
        addView(addBtn)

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
            prevCenterVel = 0f
            if (width > 0) {
                blobCx = slotCenterX(tabs[tab].slot)
                morphW = pillWidth()
            }
            springTarget = blobCx
            blobCyOff = 0f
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

    /**
     * Colors the tab contents. The visually active tab — the selection, or
     * during a drag the tab currently under the droplet — sits ON the
     * gradient droplet, so its icon and label render in the theme's
     * on-primary white with a faint label shadow for contrast; the rest
     * use the muted tone on the track.
     */
    private fun updateItemColors(override: Int = -1) {
        val activeIndex = if (override in tabs.indices) override else selectedTab
        tabs.forEachIndexed { index, _ ->
            val active = index == activeIndex
            val color = if (active) onPrimaryColor else mutedColor
            iconViews[index].setColorFilter(color)
            val label = labelViews[index]
            label.setTextColor(color)
            label.setTypeface(
                null, if (active) Typeface.BOLD else Typeface.NORMAL
            )
            if (active) {
                label.setShadowLayer(
                    3f, 0f, 1f * density, Color.argb(70, 0, 0, 0)
                )
            } else {
                label.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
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

    private fun effectiveVel(): Float =
        if (dragging || springActive) centerVel else 0f

    /** Speed-based elongation of the travelling droplet (the "goo"). */
    private fun gooFactor(): Float = min(0.5f, abs(effectiveVel()) * 0.00014f)

    private fun pillWidth(): Float {
        val slotWidth = (width - 2f * dp(BAR_SIDE)) / SLOT_COUNT.toFloat()
        return slotWidth * 0.80f
    }

    /** Where the droplet's base width wants to be right now. */
    private fun morphTargetW(): Float =
        if (dragging) dp(46) * DROPLET_W_RATIO else pillWidth()

    private fun barCenterY(): Float = dp(BAR_TOP) + dp(BAR_H) / 2f

    private fun stepPhysics(dtMs: Long) {
        val dt = dtMs.coerceIn(1L, 50L) / 1000f
        val steps = max(1, (dt / 0.008f).toInt() + 1)
        val h = dt / steps
        repeat(steps) { stepOnce(h) }

        // Travel spring arrival: snap, then the landing ripple + fx fire.
        if (!dragging && springActive &&
            abs(blobCx - springTarget) < 0.5f && abs(centerVel) < 14f
        ) {
            blobCx = springTarget
            centerVel = 0f
            prevCenterVel = 0f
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
        prevCenterVel = centerVel
        // Center motion. While dragging, a fast slightly underdamped follow
        // spring chases the fingertip — the droplet is pushed, never glued:
        // it lags a hair, leans into the motion and overshoots a touch when
        // the finger stops. Otherwise the travel spring runs to the stop
        // point (the target tab center).
        when {
            dragging -> {
                val accel = -FOLLOW_K * (blobCx - followTargetX) -
                    FOLLOW_C * centerVel
                centerVel = (centerVel + accel * h).coerceIn(-4500f, 4500f)
                blobCx += centerVel * h
            }
            springActive -> {
                val accel = -CENTER_K * (blobCx - springTarget) -
                    CENTER_C * centerVel
                centerVel = (centerVel + accel * h).coerceIn(-3600f, 3600f)
                blobCx += centerVel * h
            }
        }
        // Slosh: the center's acceleration throws the "water" against the
        // trailing rim — accelerating right piles the surface up on the
        // left, braking throws it forward — so quick finger wiggles make
        // the outline slosh instead of sliding rigidly.
        val accelX = if (h > 0f) (centerVel - prevCenterVel) / h else 0f
        if ((dragging || springActive) && accelX != 0f) {
            for (i in 0 until ANCHOR_COUNT) {
                val nx = sin(i * (2.0 * PI / ANCHOR_COUNT)).toFloat()
                anchorVel[i] += (-accelX * SLOSH * nx * h).toFloat()
            }
        }

        // Width morph: a round droplet while held in the finger, the tab's
        // pill once it settles. Height: a slight squash under the press,
        // thinning a little more as the goo stretches at speed.
        if (morphW < 0f) morphW = morphTargetW()
        morphW += (morphTargetW() - morphW) * min(1f, h * 9f)
        val goo = gooFactor()
        val targetSY = if (dragging) {
            0.94f - goo * 0.22f
        } else {
            1f - goo * 0.35f
        }
        shapeScaleY += (targetSY - shapeScaleY) * min(1f, h * 14f)

        // Vertical drift: the droplet leans a little toward the finger's y
        // while dragged (a fraction of the offset from the bar's center,
        // clamped to a few dp) and floats back to center on release.
        val cyTarget = if (dragging) {
            ((fingerY - barCenterY()) * 0.28f)
                .coerceIn(-5f * density, 5f * density)
        } else {
            0f
        }
        blobCyOff += (cyTarget - blobCyOff) * min(1f, h * 12f)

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
        if (abs(blobCyOff) > 0.05f) return false
        if (morphW >= 0f && abs(morphW - morphTargetW()) > 0.5f) return false
        if (abs(shapeScaleY - 1f) > 0.002f) return false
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

    // ---------- Drag: the droplet follows the fingertip ----------

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x
                touchDownY = ev.y
                dragging = false
                // A gesture that starts on the raised + button belongs to
                // the button: never steal it for a droplet drag, so a press
                // that starts and ends on it still clicks.
                val btn = addButton
                downOnAdd = btn != null &&
                    ev.x >= btn.left && ev.x <= btn.right &&
                    ev.y >= btn.top && ev.y <= btn.bottom
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - touchDownX
                val dy = ev.y - touchDownY
                if (!downOnAdd && !dragging &&
                    abs(dx) > touchSlop && abs(dx) > abs(dy)
                ) {
                    dragging = true
                    beginDrag(ev.x, ev.y)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                downOnAdd = false
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) {
                updateDrag(ev.x, ev.y)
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

    private fun beginDrag(x: Float, y: Float) {
        // Take over from any running motion; the liquid is in the
        // finger's hand now.
        springActive = false
        pendingSettleFx = false
        centerVel = 0f
        prevCenterVel = 0f
        cancelIconJelly()
        animationToken++
        parent?.requestDisallowInterceptTouchEvent(true)
        lastDragX = x
        lastDragTime = SystemClock.uptimeMillis()
        dragVelocity = 0f
        if (blobCx < 0f) {
            blobCx = slotCenterX(tabs[selectedTab].slot)
        }
        if (morphW < 0f) morphW = pillWidth()
        followTargetX = clampToBar(x)
        fingerY = y
        lastDragNearest = nearestTab(blobCx)
        updateItemColors(lastDragNearest)
        wake()
    }

    private fun updateDrag(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val dt = max(1L, now - lastDragTime)
        val instantV = (x - lastDragX) / dt.toFloat()
        dragVelocity = dragVelocity * 0.7f + instantV * 0.3f
        lastDragX = x
        lastDragTime = now

        // The fingertip leads; the follow spring in stepOnce pulls the
        // droplet after it, continuously, anywhere along the bar.
        followTargetX = clampToBar(x)
        fingerY = y

        // A soft tick — and the tab under the droplet lights up — each
        // time the droplet's center passes a tab center.
        val nearest = nearestTab(blobCx)
        if (nearest != lastDragNearest) {
            lastDragNearest = nearest
            tick()
            updateItemColors(nearest)
        }
        invalidate()
    }

    private fun endDrag() {
        parent?.requestDisallowInterceptTouchEvent(false)
        // The stop points are the options: flow with the finger's leftover
        // momentum to the nearest tab center, overshoot a touch, expand
        // back into its pill and ripple-settle there. It never rests
        // between tabs.
        val nearest = nearestTab(blobCx)
        centerVel = ((centerVel + dragVelocity * 1000f) / 2f)
            .coerceIn(-3500f, 3500f)
        if (nearest != selectedTab) {
            selectedTab = nearest
            onTabSelected?.invoke(nearest)
        }
        updateItemColors()
        springTarget = slotCenterX(tabs[nearest].slot)
        springActive = true
        pendingSettleFx = true
        wake()
    }

    /** The droplet may roam the whole inner bar, first to last tab center. */
    private fun clampToBar(x: Float): Float {
        val firstCenter = slotCenterX(tabs.first().slot)
        val lastCenter = slotCenterX(tabs.last().slot)
        return x.coerceIn(min(firstCenter, lastCenter), max(firstCenter, lastCenter))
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
        if (width > 0) {
            if (blobCx < 0f) {
                blobCx = slotCenterX(tabs[selectedTab].slot)
                springTarget = blobCx
                invalidate()
            }
            if (morphW < 0f) morphW = pillWidth()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && blobCx >= 0f && !awake) {
            blobCx = slotCenterX(tabs[selectedTab].slot)
            springTarget = blobCx
            morphW = pillWidth()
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

        // Soft outer shadow: a blurred dark copy of the track, offset down.
        canvas.save()
        canvas.translate(0f, 3f * density)
        canvas.drawPath(barPath, barShadowPaint)
        canvas.restore()

        // Glass body: a subtle vertical gradient, surfaceVariant at the
        // top easing into surface at the bottom, nearly opaque.
        barPaint.setShader(
            LinearGradient(
                0f, barRect.top, 0f, barRect.bottom,
                ColorUtils.setAlphaComponent(surfaceVariantColor, 245),
                ColorUtils.setAlphaComponent(surfaceColor, 245),
                Shader.TileMode.CLAMP
            )
        )
        canvas.drawPath(barPath, barPaint)
        barPaint.setShader(null)

        // Top inner highlight: a light band fading down from the top edge.
        glossPaint.setShader(
            LinearGradient(
                0f, barRect.top, 0f, barRect.top + barRect.height() * 0.55f,
                ColorUtils.setAlphaComponent(Color.WHITE, 34),
                ColorUtils.setAlphaComponent(Color.WHITE, 0),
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

    private fun blobWidth(): Float {
        if (morphW < 0f) morphW = morphTargetW()
        return morphW * (1f + gooFactor())
    }

    private fun blobHeight(): Float = dp(46) * shapeScaleY

    /**
     * Builds the blob outline for the current state: anchor base points on
     * the (possibly goo-stretched) capsule, displaced along their normals
     * by the anchor springs plus the directional shaping — leading edge
     * bulges with the motion, trailing edge necks in, top/bottom cave into
     * a waist — then smoothed into one continuous curve with midpoint
     * quadratic Béziers, so the outline is never a rigid rectangle.
     */
    private fun buildBlobPath(centerY: Float) {
        val w = blobWidth()
        val h = blobHeight()
        val halfW = w / 2f
        val halfH = h / 2f
        val r = halfH
        val stretchAmt = gooFactor()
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
        blobPath.close()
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
        val centerY = barCenterY() + blobCyOff
        buildBlobPath(centerY)

        val w = blobWidth()
        val h = blobHeight()

        // Soft drop shadow: a blurred dark copy of the droplet, offset down.
        canvas.save()
        canvas.translate(0f, 2.5f * density)
        canvas.drawPath(blobPath, blobShadowPaint)
        canvas.restore()

        // Body: a diagonal gradient in the logo's language — the theme's
        // primary melting into its secondary (azure → lime in the brand
        // theme) — drawn inside the blob outline.
        indicatorPaint.setShader(
            LinearGradient(
                blobCx - w / 2f, centerY - h / 2f,
                blobCx + w / 2f, centerY + h / 2f,
                primaryColor, secondaryColor,
                Shader.TileMode.CLAMP
            )
        )
        canvas.drawPath(blobPath, indicatorPaint)
        indicatorPaint.setShader(null)

        canvas.save()
        canvas.clipPath(blobPath)
        // Specular gloss: a radial highlight near the top-left that lags a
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
        // Light rim along the top edge: a stroke clipped to the blob (only
        // its inner half shows) whose gradient fades from a bright top
        // edge to nothing by mid-height.
        rimPaint.setShader(
            LinearGradient(
                0f, centerY - h / 2f, 0f, centerY + h * 0.10f,
                ColorUtils.setAlphaComponent(Color.WHITE, 130),
                ColorUtils.setAlphaComponent(Color.WHITE, 0),
                Shader.TileMode.CLAMP
            )
        )
        canvas.drawPath(blobPath, rimPaint)
        rimPaint.setShader(null)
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
        private const val CENTER_K = 120f // travel spring stiffness
        private const val CENTER_C = 16.2f // travel damping (slight overshoot)
        private const val FOLLOW_K = 380f // fingertip follow spring stiffness
        private const val FOLLOW_C = 30f // follow damping (slightly underdamped)
        private const val SLOSH = 0.05f // center acceleration -> rim slosh
        private const val DROPLET_W_RATIO = 1.15f // held droplet width : height
    }
}
