package com.saif.hisab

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
import android.view.VelocityTracker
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Premium bottom navigation: a floating glass pill bar with a raised center
 * add button and a liquid selection indicator that behaves like a droplet
 * of water.
 *
 * Touch model — the droplet follows the fingertip, and every motion is
 * emergent: nothing is keyframed, so no two gestures ever move it the
 * same way twice.
 *  - REAL INPUT: a VelocityTracker samples the actual gesture; velocity,
 *    acceleration and jerk estimated from the event history drive the
 *    physics. A fast flick, a slow push, a sudden stop and a direction
 *    reversal each produce a different, physically plausible response.
 *  - TWO-LAYER MASS: an inner core chases the fingertip (or the target
 *    tab) on a stiff spring; the visible surface follows the core on a
 *    softer, underdamped spring of its own. When the finger stops or
 *    reverses, the surface keeps travelling a beat and sloshes back —
 *    the momentum of water inside the droplet.
 *  - SURFACE WAVES: on top of the rim anchor springs, wave modes 2, 3
 *    and 4 ring around the perimeter at their own frequencies and
 *    damping rates, excited continuously by the core's acceleration
 *    (and by the finger's measured jerk while in contact). They
 *    interfere and ring down at their own rates, so the settle ripple's
 *    phase and amplitude always come from the gesture that caused it —
 *    there is no canned impulse anywhere: a tap excites the water from
 *    the measured press point and release velocity, a landing rings
 *    with whatever energy the travel actually carried.
 *  - FREE DRAG: while the user drags anywhere on the bar, the core
 *    chases the finger's x (continuous — the droplet can sit anywhere
 *    along the bar, not just on tab centers). The body stretches along
 *    the instantaneous velocity vector — diagonal nudges tilt it
 *    diagonally — the trailing side lags and necks, and the surface
 *    breathes almost imperceptibly while held. It also drifts a little
 *    toward the finger's y and squashes slightly under the press, and
 *    it contracts toward a round droplet shape (~1.15× as wide as tall)
 *    while held.
 *  - STOP POINTS = THE OPTIONS: on release the core flows with the
 *    finger's leftover momentum to the NEAREST tab center — the only
 *    places the droplet is ever allowed to rest — the surface sloshes
 *    in after it, expands back into the tab's pill, and that tab
 *    becomes the selection.
 *  - TAP: a tap sends the droplet flowing to the tapped tab (goo stretch
 *    while travelling); tapping the current tab makes the water react
 *    from the actual press. A press that starts and ends on the raised
 *    center + button clicks it — drags that begin on the button are
 *    never stolen.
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
 * around the perimeter with neighbour coupling, so waves travel the rim,
 * plus the modal wave field described above. Physics runs inside onDraw
 * (SystemClock deltas, sub-stepped) only while something is awake; at rest
 * every spring and mode is provably zeroed and the view is fully static.
 * All colors resolve from the active theme, so it follows every color
 * theme and the light/dark mode.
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

    // ---------- Liquid state ----------
    //
    // Two-layer mass. The CORE is an invisible driver: a stiff spring
    // chases the fingertip while dragging, or the target tab's stop point
    // while travelling. The visible SURFACE (blobCx / blobCyOff and their
    // velocities) follows the core on a softer, underdamped spring, so it
    // keeps travelling a beat after the core stops and sloshes back —
    // secondary motion, like water's momentum inside a droplet.
    //
    // The rim is ANCHOR_COUNT springs with neighbour coupling (waves
    // travel the rim), fed by a slosh term from the surface's
    // acceleration, PLUS three modal wave oscillators (modes 2, 3, 4 —
    // each a cos/sin quadrature pair with its own frequency and damping)
    // excited continuously by the core's acceleration and, while the
    // finger is in contact, by the finger's measured acceleration/jerk.
    // The modes interfere and ring down at their own rates; nothing about
    // a settle is prescribed, so no two settles look alike.
    //
    // Width morphs between the tab pill and a round droplet; height
    // squashes under press and speed. The physics loop runs inside
    // onDraw while [awake]; when everything settles it stops.

    // Core (driver) layer.
    private var coreX = -1f
    private var coreVel = 0f // px/s
    private var prevCoreVel = 0f // px/s
    private var prevCoreAccelX = 0f // px/s^2
    private var coreJerkX = 0f // px/s^3, smoothed
    private var peakCoreSpeed = 0f // px/s, fastest this travel has moved

    // Surface (visible) layer: blobCx is the droplet's drawn center x.
    private var blobCx = -1f
    private var centerVel = 0f // px/s, surface velocity x
    private var prevCenterVel = 0f // px/s, for the slosh acceleration term
    private var surfYVel = 0f // px/s, surface velocity y (of the y drift)
    private var prevSurfYVel = 0f // px/s
    private var springTarget = -1f
    private var springActive = false
    private var pendingSettleFx = false

    private var followTargetX = -1f // fingertip x while dragging
    private var fingerY = 0f // fingertip y while dragging
    private var blobCyOff = 0f // droplet's vertical drift from bar center, px
    private var morphW = -1f // droplet base width, px (droplet <-> pill)
    private var shapeScaleY = 1f
    private var velDirX = 1f // smoothed unit vector of the surface velocity
    private var velDirY = 0f
    private var glossLag = 0f // px, gloss highlight parallax offset

    private val anchorOff = FloatArray(ANCHOR_COUNT)
    private val anchorVel = FloatArray(ANCHOR_COUNT)
    private val anchorBase = FloatArray(4) // x, y, nx, ny scratch
    private val blobPts = Array(ANCHOR_COUNT) { FloatArray(2) }

    // Modal wave field: modes 2, 3, 4; per mode a (cos, sin) quadrature
    // pair of amplitudes (px) and their velocities (px/s).
    private val modeAmp = Array(MODE_COUNT) { FloatArray(2) }
    private val modeVel = Array(MODE_COUNT) { FloatArray(2) }

    // Icon jelly as a physics oscillator (kicked by measured energy, not
    // a fixed animation curve): dimensionless deflection + velocity.
    private var jellyTab = -1
    private var jellyAmp = 0f
    private var jellyVel = 0f

    private var awake = false
    private var lastFrameMs = 0L

    // Finger kinematics, measured from the real event stream through a
    // VelocityTracker: velocity directly, acceleration and jerk by
    // differencing successive velocity samples (smoothed, capped).
    private var velocityTracker: VelocityTracker? = null
    private var fingerVelX = 0f // px/s
    private var fingerVelY = 0f // px/s
    private var fingerAccX = 0f // px/s^2
    private var fingerAccY = 0f // px/s^2
    private var fingerJerkX = 0f // px/s^3
    private var fingerJerkY = 0f // px/s^3
    private var prevFingerVelX = 0f
    private var prevFingerVelY = 0f
    private var prevFingerAccX = 0f
    private var prevFingerAccY = 0f
    private var lastVelSampleMs = 0L
    // Last press point + the tracker's speed at release: a tap on the
    // current tab excites the water from these measured values.
    private var lastPressX = 0f
    private var lastPressY = 0f
    private var lastReleaseSpeed = 0f // px/s

    // Drag bookkeeping.
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var downOnAdd = false
    private var dragging = false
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
                    // Tapping the current tab still makes the water react —
                    // excited by the measured press, not a canned ripple.
                    exciteFromPress(tabIndex)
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
        if (!animate || width == 0 || blobCx < 0f) {
            // Snap: everything calm and centred on the tab.
            springActive = false
            pendingSettleFx = false
            centerVel = 0f
            prevCenterVel = 0f
            coreVel = 0f
            prevCoreVel = 0f
            prevCoreAccelX = 0f
            coreJerkX = 0f
            surfYVel = 0f
            prevSurfYVel = 0f
            if (width > 0) {
                blobCx = slotCenterX(tabs[tab].slot)
                morphW = pillWidth()
            }
            coreX = blobCx
            springTarget = blobCx
            blobCyOff = 0f
            shapeScaleY = 1f
            anchorOff.fill(0f)
            anchorVel.fill(0f)
            for (m in 0 until MODE_COUNT) {
                modeAmp[m].fill(0f)
                modeVel[m].fill(0f)
            }
            awake = false
            invalidate()
            return
        }
        springTarget = slotCenterX(tabs[tab].slot)
        springActive = true
        pendingSettleFx = true
        peakCoreSpeed = 0f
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
     * A tap on the current tab: the water is excited by the MEASURED press
     * — where the finger actually landed relative to the droplet's center
     * and how fast it was moving at release (VelocityTracker). Pressing
     * the droplet's edge pushes the surface away from the press point and
     * nudges the whole droplet; pressing dead center mostly rings the
     * higher modes. The phases come from the press angle and the
     * amplitudes from the press geometry and speed, so every tap lands
     * differently. No fixed pattern is injected.
     */
    private fun exciteFromPress(tabIndex: Int) {
        val dx = lastPressX - blobCx
        val dy = lastPressY - (barCenterY() + blobCyOff)
        val dist = hypot(dx, dy)
        if (dist < 1f || blobCx < 0f) return
        val ang = atan2(dy, dx)
        // Energy budget from the real press: release speed plus how far
        // off-center the finger landed (a press at the rim displaces far
        // more water than one at the middle).
        val energy = (lastReleaseSpeed * 0.10f + dist * 1.5f)
            .coerceIn(0f, 240f)
        if (energy <= 0f) return
        for (idx in 0 until MODE_COUNT) {
            val m = idx + 2
            val w = MODE_PRESS_W[idx]
            modeVel[idx][0] += (-cos(m * ang) * energy * w).toFloat()
            modeVel[idx][1] += (-sin(m * ang) * energy * w).toFloat()
        }
        // The rim itself is pushed away from the press point.
        val ux = (dx / dist).toFloat()
        val uy = (dy / dist).toFloat()
        val rimKick = energy * 0.55f
        for (i in 0 until ANCHOR_COUNT) {
            val th = i * (2.0 * PI / ANCHOR_COUNT)
            val proj = (ux * cos(th) + uy * sin(th)).toFloat()
            anchorVel[i] -= proj * rimKick
        }
        // And the bulk of the droplet recoils slightly from the press.
        centerVel -= ux * energy * 0.35f
        surfYVel -= uy * energy * 0.35f
        kickIconJelly(tabIndex, (energy / 240f).coerceIn(0.3f, 1f))
        wake()
    }

    /** Surface speed (px/s) — the visible layer's true velocity vector. */
    private fun surfaceSpeed(): Float = hypot(centerVel, surfYVel)

    /** Speed-based elongation of the travelling droplet (the "goo"). */
    private fun gooFactor(): Float = min(0.5f, surfaceSpeed() * 0.00014f)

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

        // Core arrival at the stop point: snap the (invisible) core only.
        // The surface is NOT snapped — it sloshes in after the core on its
        // own spring, and the wave modes keep whatever energy the travel
        // actually gave them. That is the landing ripple: emergent, never
        // prescribed. The only discrete effects are the haptic tick and
        // the icon jelly, whose strength scales with the fastest speed
        // this travel really reached.
        if (!dragging && springActive &&
            abs(coreX - springTarget) < 0.5f && abs(coreVel) < 14f
        ) {
            coreX = springTarget
            coreVel = 0f
            prevCoreVel = 0f
            springActive = false
            if (pendingSettleFx) {
                pendingSettleFx = false
                val strength = (peakCoreSpeed / 1500f).coerceIn(0.35f, 1.2f)
                kickIconJelly(selectedTab, strength)
                tick()
            }
            peakCoreSpeed = 0f
        }
        // Rest states: zero out numerical dust so the loop can stop.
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
        var modesRest = true
        for (idx in 0 until MODE_COUNT) {
            if (abs(modeAmp[idx][0]) > 0.06f || abs(modeAmp[idx][1]) > 0.06f ||
                abs(modeVel[idx][0]) > 1.2f || abs(modeVel[idx][1]) > 1.2f
            ) {
                modesRest = false
                break
            }
        }
        if (modesRest) {
            for (idx in 0 until MODE_COUNT) {
                modeAmp[idx].fill(0f)
                modeVel[idx].fill(0f)
            }
        }
        // Surface-to-core rest: once both are barely moving and nearly
        // coincident, park the surface exactly on the core (= the tab).
        if (!dragging && !springActive &&
            abs(blobCx - coreX) < 0.3f && abs(centerVel) < 8f
        ) {
            blobCx = coreX
            centerVel = 0f
            prevCenterVel = 0f
        }
        if (!dragging && abs(blobCyOff) < 0.05f && abs(surfYVel) < 2.5f) {
            blobCyOff = 0f
            surfYVel = 0f
            prevSurfYVel = 0f
        }
        if (jellyTab >= 0 && abs(jellyAmp) < 0.004f && abs(jellyVel) < 0.05f) {
            jellyAmp = 0f
            jellyVel = 0f
            iconViews.getOrNull(jellyTab)?.let {
                it.scaleX = 1f
                it.scaleY = 1f
            }
            jellyTab = -1
        }
        // Gloss parallax: the highlight lags behind the motion.
        val glossTarget = (centerVel * -0.010f)
            .coerceIn(-14f * density, 14f * density)
        glossLag += (glossTarget - glossLag) * min(1f, dt * 10f)
        // Deformation direction: the smoothed unit vector of the surface
        // velocity, so diagonal motion stretches the droplet diagonally.
        val speed = surfaceSpeed()
        if (speed > 30f) {
            val inv = 1f / speed
            velDirX += (centerVel * inv - velDirX) * min(1f, dt * 14f)
            velDirY += (surfYVel * inv - velDirY) * min(1f, dt * 14f)
        }
    }

    private fun stepOnce(h: Float) {
        prevCenterVel = centerVel
        prevCoreVel = coreVel
        prevSurfYVel = surfYVel

        // ---- Core (driver) layer ----
        // While dragging, a stiff spring chases the fingertip — the core
        // is pushed, never glued: it lags a hair and overshoots a touch
        // when the finger stops. Otherwise the travel spring runs it to
        // the stop point (the target tab center).
        when {
            dragging -> {
                val accel = -CORE_FOLLOW_K * (coreX - followTargetX) -
                    CORE_FOLLOW_C * coreVel
                coreVel = (coreVel + accel * h).coerceIn(-4500f, 4500f)
                coreX += coreVel * h
            }
            springActive -> {
                val accel = -CORE_TRAVEL_K * (coreX - springTarget) -
                    CORE_TRAVEL_C * coreVel
                coreVel = (coreVel + accel * h).coerceIn(-3600f, 3600f)
                coreX += coreVel * h
                peakCoreSpeed = max(peakCoreSpeed, abs(coreVel))
            }
            else -> coreVel = 0f
        }
        val coreAccelX = if (h > 0f) (coreVel - prevCoreVel) / h else 0f
        if (h > 0f) {
            val rawJerk = (coreAccelX - prevCoreAccelX) / h
            coreJerkX += (rawJerk - coreJerkX) * 0.30f
        }
        prevCoreAccelX = coreAccelX

        // ---- Surface (visible) layer ----
        // Follows the core on a softer, underdamped spring: this lag and
        // overshoot is the droplet's own momentum, independent of the rim.
        val surfAccelX = -SURF_K * (blobCx - coreX) - SURF_C * centerVel
        centerVel = (centerVel + surfAccelX * h).coerceIn(-4500f, 4500f)
        blobCx += centerVel * h
        val surfAccelMeasX = if (h > 0f) (centerVel - prevCenterVel) / h else 0f

        // Vertical: the surface's y drift is a spring too (toward the
        // finger's y while dragged — a fraction of the offset from the
        // bar's center, clamped to a few dp — and back to center on
        // release), so vertical nudges slosh with the same secondary
        // motion instead of sliding on a fixed lerp.
        val cyTarget = if (dragging) {
            ((fingerY - barCenterY()) * 0.28f)
                .coerceIn(-5f * density, 5f * density)
        } else {
            0f
        }
        val surfAccelY = -SURF_K * (blobCyOff - cyTarget) - SURF_C * surfYVel
        surfYVel = (surfYVel + surfAccelY * h).coerceIn(-2500f, 2500f)
        blobCyOff += surfYVel * h
        val surfAccelMeasY = if (h > 0f) (surfYVel - prevSurfYVel) / h else 0f

        // ---- Modal wave field ----
        // Excited continuously by the driving acceleration: horizontally
        // the core's acceleration, vertically the surface-Y spring's,
        // plus — while the finger is in contact — the finger's own
        // measured acceleration and jerk straight from the event stream.
        // A directional input at angle θa couples into mode m at phase
        // m·θa (the standard ring-coupling), with a sign that piles the
        // water up against the acceleration. Jerk feeds the higher modes
        // more, so sharp transients ring the fine ripple. The modes then
        // ring down at their own frequencies and damping, interfering —
        // the settle pattern is whatever the gesture left in them.
        val ax = coreAccelX + if (dragging) fingerAccX * 0.6f else 0f
        val ay = surfAccelMeasY + if (dragging) fingerAccY * 0.6f else 0f
        val jx = coreJerkX + if (dragging) fingerJerkX else 0f
        val jy = if (dragging) fingerJerkY else 0f
        for (idx in 0 until MODE_COUNT) {
            val m = idx + 2
            val ex = ax + jx * MODE_JERK_W[idx]
            val ey = ay + jy * MODE_JERK_W[idx]
            val mag = hypot(ex, ey)
            if (mag > 1f) {
                val tha = atan2(ey, ex)
                val fx = (-MODE_EXCITE[idx] * mag * cos(m * tha)).toFloat()
                val fy = (-MODE_EXCITE[idx] * mag * sin(m * tha)).toFloat()
                modeVel[idx][0] = (modeVel[idx][0] +
                    (-MODE_K[idx] * modeAmp[idx][0] -
                        MODE_C[idx] * modeVel[idx][0] + fx) * h)
                    .coerceIn(-MODE_MAX_VEL, MODE_MAX_VEL)
                modeVel[idx][1] = (modeVel[idx][1] +
                    (-MODE_K[idx] * modeAmp[idx][1] -
                        MODE_C[idx] * modeVel[idx][1] + fy) * h)
                    .coerceIn(-MODE_MAX_VEL, MODE_MAX_VEL)
            } else {
                modeVel[idx][0] = (modeVel[idx][0] +
                    (-MODE_K[idx] * modeAmp[idx][0] -
                        MODE_C[idx] * modeVel[idx][0]) * h)
                    .coerceIn(-MODE_MAX_VEL, MODE_MAX_VEL)
                modeVel[idx][1] = (modeVel[idx][1] +
                    (-MODE_K[idx] * modeAmp[idx][1] -
                        MODE_C[idx] * modeVel[idx][1]) * h)
                    .coerceIn(-MODE_MAX_VEL, MODE_MAX_VEL)
            }
            modeAmp[idx][0] = (modeAmp[idx][0] + modeVel[idx][0] * h)
                .coerceIn(-MODE_MAX_AMP, MODE_MAX_AMP)
            modeAmp[idx][1] = (modeAmp[idx][1] + modeVel[idx][1] * h)
                .coerceIn(-MODE_MAX_AMP, MODE_MAX_AMP)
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

        // Slosh: the surface's acceleration throws the "water" against
        // the trailing rim — accelerating right piles the surface up on
        // the left, braking throws it forward — projected on each
        // anchor's true normal, so diagonal shoves slosh diagonally.
        if (surfAccelMeasX != 0f || surfAccelMeasY != 0f) {
            val halfW = blobWidth() / 2f
            val halfH = blobHeight() / 2f
            for (i in 0 until ANCHOR_COUNT) {
                capsulePoint(i.toFloat() / ANCHOR_COUNT, halfW, halfH, anchorBase)
                val proj = surfAccelMeasX * anchorBase[2] +
                    surfAccelMeasY * anchorBase[3]
                anchorVel[i] += (-proj * SLOSH * h).toFloat()
            }
        }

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

        // Icon jelly: a small underdamped oscillator in the physics loop,
        // kicked by measured energy (arrival speed / press energy), so
        // its bounce is as big as the gesture that caused it — and no
        // bigger. Applies the anisotropic squash-and-stretch to the icon.
        if (jellyTab >= 0) {
            jellyVel += (-JELLY_K * jellyAmp - JELLY_C * jellyVel) * h
            jellyAmp = (jellyAmp + jellyVel * h).coerceIn(-1.2f, 1.2f)
            iconViews.getOrNull(jellyTab)?.let {
                it.scaleX = 1f + 0.22f * jellyAmp
                it.scaleY = 1f - 0.16f * jellyAmp
            }
        }
    }

    private fun physicsSettled(): Boolean {
        if (dragging || springActive) return false
        // Surface must be parked exactly on the core (stepPhysics zeroes
        // it once it is close and slow) with no residual velocity.
        if (blobCx != coreX || centerVel != 0f) return false
        if (blobCyOff != 0f || surfYVel != 0f) return false
        for (i in 0 until ANCHOR_COUNT) {
            if (anchorOff[i] != 0f || anchorVel[i] != 0f) return false
        }
        for (idx in 0 until MODE_COUNT) {
            if (modeAmp[idx][0] != 0f || modeAmp[idx][1] != 0f ||
                modeVel[idx][0] != 0f || modeVel[idx][1] != 0f
            ) {
                return false
            }
        }
        if (jellyTab >= 0 || jellyAmp != 0f || jellyVel != 0f) return false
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

    /**
     * Kicks the icon jelly oscillator (integrated in stepOnce) with an
     * energy the caller measured from the real gesture — arrival speed or
     * press energy — so the bounce is never a fixed-size canned effect.
     */
    private fun kickIconJelly(tabIndex: Int, strength: Float) {
        if (tabIndex !in iconViews.indices) return
        if (jellyTab != tabIndex) {
            cancelIconJelly()
            jellyTab = tabIndex
            jellyAmp = 0f
            jellyVel = 0f
        }
        jellyVel += 7.5f * strength
        wake()
    }

    private fun cancelIconJelly() {
        jellyTab = -1
        jellyAmp = 0f
        jellyVel = 0f
        iconViews.forEach { it.scaleX = 1f; it.scaleY = 1f }
    }

    // ---------- Drag: the droplet follows the fingertip ----------

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x
                touchDownY = ev.y
                lastPressX = ev.x
                lastPressY = ev.y
                dragging = false
                // Start measuring this gesture's real kinematics.
                if (velocityTracker == null) {
                    velocityTracker = VelocityTracker.obtain()
                } else {
                    velocityTracker?.clear()
                }
                velocityTracker?.addMovement(ev)
                resetFingerKinematics()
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
                    // This event is re-delivered to onTouchEvent, which
                    // adds it to the tracker — don't double-count it here.
                    return true
                }
                velocityTracker?.addMovement(ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) {
                    // A tap: record how fast the finger was moving at
                    // release — a same-tab tap excites the water from it.
                    velocityTracker?.addMovement(ev)
                    velocityTracker?.computeCurrentVelocity(1000)
                    lastReleaseSpeed = hypot(
                        velocityTracker?.xVelocity ?: 0f,
                        velocityTracker?.yVelocity ?: 0f
                    )
                }
                recycleTracker()
                dragging = false
                downOnAdd = false
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (dragging) {
                velocityTracker?.addMovement(ev)
                updateDrag(ev.x, ev.y)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                velocityTracker?.addMovement(ev)
                dragging = false
                endDrag()
                recycleTracker()
                return true
            }
        }
        return super.onTouchEvent(ev)
    }

    private fun recycleTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun resetFingerKinematics() {
        fingerVelX = 0f
        fingerVelY = 0f
        fingerAccX = 0f
        fingerAccY = 0f
        fingerJerkX = 0f
        fingerJerkY = 0f
        prevFingerVelX = 0f
        prevFingerVelY = 0f
        prevFingerAccX = 0f
        prevFingerAccY = 0f
        lastVelSampleMs = 0L
    }

    /**
     * Estimates the finger's acceleration and jerk from the tracker's
     * velocity history: each drag move refreshes the velocity, and the
     * differences between successive samples (smoothed, capped against
     * tracker noise) become the acceleration and jerk that excite the
     * wave modes. Sudden stops and reversals show up here as large,
     * signed transients — exactly what makes the water answer a flick
     * differently from a slow push.
     */
    private fun sampleFingerKinematics() {
        val tracker = velocityTracker ?: return
        tracker.computeCurrentVelocity(1000)
        prevFingerVelX = fingerVelX
        prevFingerVelY = fingerVelY
        prevFingerAccX = fingerAccX
        prevFingerAccY = fingerAccY
        fingerVelX = tracker.xVelocity
        fingerVelY = tracker.yVelocity
        val now = SystemClock.uptimeMillis()
        val prevMs = lastVelSampleMs
        lastVelSampleMs = now
        if (prevMs == 0L) return // first sample: no history to differ yet
        val dtMs = now - prevMs
        if (dtMs < 4L) return
        val dt = dtMs / 1000f
        val rawAccX = ((fingerVelX - prevFingerVelX) / dt)
            .coerceIn(-60000f, 60000f)
        val rawAccY = ((fingerVelY - prevFingerVelY) / dt)
            .coerceIn(-60000f, 60000f)
        fingerAccX += (rawAccX - fingerAccX) * 0.45f
        fingerAccY += (rawAccY - fingerAccY) * 0.45f
        val rawJerkX = ((fingerAccX - prevFingerAccX) / dt)
            .coerceIn(-2500000f, 2500000f)
        val rawJerkY = ((fingerAccY - prevFingerAccY) / dt)
            .coerceIn(-2500000f, 2500000f)
        fingerJerkX += (rawJerkX - fingerJerkX) * 0.40f
        fingerJerkY += (rawJerkY - fingerJerkY) * 0.40f
    }

    private fun beginDrag(x: Float, y: Float) {
        // Take over from any running motion; the liquid is in the
        // finger's hand now. The surface keeps whatever motion it already
        // had (grabbing moving water doesn't freeze it); the core re-syncs
        // to the surface and starts chasing the fingertip from there.
        springActive = false
        pendingSettleFx = false
        peakCoreSpeed = 0f
        cancelIconJelly()
        parent?.requestDisallowInterceptTouchEvent(true)
        if (blobCx < 0f) {
            blobCx = slotCenterX(tabs[selectedTab].slot)
        }
        coreX = blobCx
        coreVel = centerVel
        prevCoreVel = coreVel
        if (morphW < 0f) morphW = pillWidth()
        followTargetX = clampToBar(x)
        fingerY = y
        lastDragNearest = nearestTab(blobCx)
        updateItemColors(lastDragNearest)
        wake()
    }

    private fun updateDrag(x: Float, y: Float) {
        // Measure this gesture's real kinematics (velocity, acceleration,
        // jerk) from the tracker history — they excite the wave modes in
        // stepOnce, so the water answers the finger's actual motion.
        sampleFingerKinematics()

        // The fingertip leads; the core's follow spring in stepOnce pulls
        // it after the finger, and the surface sloshes after the core,
        // continuously, anywhere along the bar.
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
        // The stop points are the options: the core flows with the
        // finger's measured leftover momentum (the tracker's release
        // velocity, not a synthetic blend) to the nearest tab center, and
        // the surface sloshes in after it, expanding back into its pill.
        // It never rests between tabs.
        val nearest = nearestTab(blobCx)
        val tracker = velocityTracker
        if (tracker != null) {
            tracker.computeCurrentVelocity(1000)
            coreVel = tracker.xVelocity.coerceIn(-3500f, 3500f)
            lastReleaseSpeed = hypot(tracker.xVelocity, tracker.yVelocity)
        } else {
            coreVel = coreVel.coerceIn(-3500f, 3500f)
        }
        resetFingerKinematics()
        if (nearest != selectedTab) {
            selectedTab = nearest
            onTabSelected?.invoke(nearest)
        }
        updateItemColors()
        springTarget = slotCenterX(tabs[nearest].slot)
        springActive = true
        pendingSettleFx = true
        peakCoreSpeed = 0f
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
                coreX = blobCx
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
            coreX = blobCx
            springTarget = blobCx
            morphW = pillWidth()
        }
    }

    override fun onDetachedFromWindow() {
        awake = false
        cancelIconJelly()
        recycleTracker()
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
     * by, in order: the anchor springs; the directional shaping — the
     * edge facing along the surface's instantaneous velocity vector
     * bulges, the trailing edge necks in, the flanks cave into a waist,
     * so diagonal motion stretches the droplet diagonally; the modal
     * wave field (modes 2, 3, 4 evaluated at each anchor's normal angle);
     * and, only while the droplet is held in the finger, an almost
     * imperceptible slow breathing so the surface never looks frozen
     * mid-gesture. Then the points are smoothed into one continuous curve
     * with midpoint quadratic Béziers — never a rigid rectangle.
     */
    private fun buildBlobPath(centerY: Float) {
        val w = blobWidth()
        val h = blobHeight()
        val halfW = w / 2f
        val halfH = h / 2f
        val r = halfH
        val stretchAmt = gooFactor()
        // Micro-life while held: two incommensurate slow sines (0.31 Hz
        // and ~0.44 Hz) sum to an aperiodic breath of under 1% of the
        // radius. Gated on the drag itself — untouched, it is exactly 0.
        val breath = if (dragging) {
            val t = SystemClock.uptimeMillis() / 1000.0
            (r * BREATH_AMP *
                (sin(2.0 * PI * 0.31 * t) +
                    0.6 * sin(2.0 * PI * 0.438 * t + 1.7))).toFloat()
        } else {
            0f
        }
        for (i in 0 until ANCHOR_COUNT) {
            capsulePoint(i.toFloat() / ANCHOR_COUNT, halfW, halfH, anchorBase)
            val nx = anchorBase[2]
            val ny = anchorBase[3]
            val lead = nx * velDirX + ny * velDirY
            val bulge = stretchAmt * r *
                (0.55f * max(0f, lead) + 0.42f * min(0f, lead))
            val perp = -nx * velDirY + ny * velDirX
            val waist = -stretchAmt * r * 0.30f * perp * perp
            val theta = atan2(ny, nx)
            var wave = 0f
            for (idx in 0 until MODE_COUNT) {
                val m = idx + 2
                wave += (modeAmp[idx][0] * cos(m * theta) +
                    modeAmp[idx][1] * sin(m * theta)).toFloat()
            }
            val off = anchorOff[i] + bulge + waist + wave + breath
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
        private const val SLOSH = 0.05f // surface acceleration -> rim slosh

        // Two-layer mass: the core (driver) is stiff; the surface that
        // follows it is softer and clearly underdamped (secondary motion).
        private const val CORE_FOLLOW_K = 1200f // core chasing the fingertip
        private const val CORE_FOLLOW_C = 58f // (zeta ~0.84)
        private const val CORE_TRAVEL_K = 210f // core running to a stop point
        private const val CORE_TRAVEL_C = 22f // (zeta ~0.76, slight overshoot)
        private const val SURF_K = 380f // surface following the core
        private const val SURF_C = 21f // (zeta ~0.54, visible slosh-back)

        // Modal wave field: modes 2, 3, 4 at ~1.55 / 2.6 / 3.8 Hz, each
        // damping a little faster than the one below it, excited by the
        // driving acceleration (EXCITE) with jerk weighted toward the
        // higher modes (JERK_W, seconds of equivalent acceleration).
        private const val MODE_COUNT = 3
        private val MODE_K = floatArrayOf(95f, 260f, 560f)
        private val MODE_C = floatArrayOf(2.7f, 3.4f, 6.6f)
        private val MODE_EXCITE = floatArrayOf(0.020f, 0.013f, 0.008f)
        private val MODE_JERK_W = floatArrayOf(0.004f, 0.010f, 0.018f)
        private val MODE_PRESS_W = floatArrayOf(1.0f, 0.65f, 0.4f)
        private const val MODE_MAX_AMP = 6.5f // px per quadrature coefficient
        private const val MODE_MAX_VEL = 340f // px/s per quadrature coefficient

        // Icon jelly oscillator (energy-kicked, integrated in stepOnce).
        private const val JELLY_K = 170f
        private const val JELLY_C = 8f // underdamped, ~0.7s of visible ring

        private const val BREATH_AMP = 0.006f // held-breath, fraction of radius
        private const val DROPLET_W_RATIO = 1.15f // held droplet width : height
    }
}
