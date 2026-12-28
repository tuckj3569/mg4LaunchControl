package app.mg4dash.ui

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dScene
import app.mg4dash.showroom.Car3dShot
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarStage
import app.mg4dash.showroom.PlugState

/** The car on the launcher: at home, behind the tyres' figures, see-through beside the charge, and parked with its climate kept. */
internal enum class HeroView { PAGE, HOME, TYRES, ENERGY, KEEPER }

/**
 * The 3D Vehicle page's whole screen behind everything else: the 3D car on a surface of its own behind the window, and the car's picture
 * ([CarStage], or [xray] on the Energy page) in the same place when that cannot be drawn or takes more than [WAIT_3D_MS].
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HeroStage(private val a: AppCompatActivity, kit: Kit, private val look: CarLook, private val style: () -> Unit,
    /** The see-through car of the Energy page, and its own picture. */
    private val xray: View? = null,
    /** Elevated cabin camera preset for the 3D Climate page. */
    private val climate: Boolean = false,
    /** Long-press action on the 3D car (null disables haptic + long-press). */
    private val onLongPress: (() -> Unit)? = style) : FrameLayout(a) {
    internal val car3d = Car3dView(a, onTop = false, xray = xray != null)
    /** Over the 3D car until it shows: the studio's colour, and the car's picture once that one is late. */
    internal val fallback = FrameLayout(a)
    internal val picture: CarStage by lazy { CarStage(a, kit, look) { style() } }
    private val still: View get() = xray ?: picture
    /** The finger on the car: over its half of the screen only. */
    internal val touch = View(a)
    /** 3D-projected floating pins over the car, positioned by [Car3dView.onCamera]. */
    internal val overlay = FrameLayout(a)

    internal var zoneLeft = 0
        private set
    internal var zoneWidth = 0
        private set
    internal var topRoom = 0
        private set
    internal var bottomRoom = 0
        private set
    private var side = if (xray != null) HeroSide.KEEPER else HeroSide.DRIVE
    /** Dynamic rear-chase drift framing for the 3-panel Gauges cockpit. */
    internal var driftMode = false
        set(v) {
            if (field == v) return
            field = v
            car3d.driftChase = v
            aim(true)
        }
    /** Continuous 60 fps shader morph between solid paint (false) and glowing X-ray battery/motor (true). */
    internal var xrayMode = false
        set(v) {
            if (field == v) return
            field = v
            car3d.xrayMode = v
        }
    /** Which of the launcher's views the car is in; set by [pose], [PAGE][HeroView.PAGE] on the other 3D pages. */
    internal var view = HeroView.PAGE
        private set

    /** The view and the side to show, for the next [place]. */
    internal fun pose(to: HeroView, from: HeroSide) { view = to; side = from }

    private var swept = false
    private var waited = false
    private val wait = Runnable { waited = true; choose() }

    init {
        fallback.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.BLACK or GLOW, Color.BLACK or BASE))
        if (xray == null) picture.pictureOnly()
        still.visibility = View.INVISIBLE
        addView(car3d, LayoutParams(-1, -1))
        fallback.addView(still, LayoutParams(-1, -1))
        addView(fallback, LayoutParams(-1, -1))
        addView(touch, LayoutParams(0, -1))
        addView(overlay, LayoutParams(-1, -1))
        car3d.onShowing = { choose() }
        car3d.backdrop = Car3dShot.Backdrop(BASE, GLOW)
        touch.setOnTouchListener(object : OnTouchListener {
            private val gestures = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    // Turned by hand: back; else its other side
                    if (!car3d.straighten()) face(if (side == HeroSide.DRIVE) HeroSide.KEEPER else HeroSide.DRIVE)
                    return true
                }
                override fun onScroll(from: MotionEvent?, to: MotionEvent, dx: Float, dy: Float): Boolean {
                    if (!car3d.showing) return false
                    car3d.turn(-dx, -dy)
                    return true
                }
                override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                    if (!car3d.showing) return false
                    car3d.fling(vx, vy)
                    return true
                }
                override fun onLongPress(e: MotionEvent) {
                    val act = onLongPress ?: return
                    touch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    act()
                }
            })
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                return gestures.onTouchEvent(e)
            }
        })
        repaint()
    }

    /** Paint, roof and version as now chosen. */
    internal fun repaint() {
        if (xray == null) picture.refresh()
        car3d.paint(look, false)
    }

    /** The car turned to show this side. */
    internal fun face(to: HeroSide) { side = to; aim(true) }

    /** The car's room: [left] and [width] across, [top] above it (top switcher pill), [bottom] under it (status pill). */
    internal fun place(left: Int, width: Int, bottom: Int, animate: Boolean, top: Int = 0) {
        zoneLeft = left; zoneWidth = width; topRoom = top; bottomRoom = bottom
        (touch.layoutParams as LayoutParams).let { if (it.width != width || it.leftMargin != left) { it.width = width; it.leftMargin = left; touch.layoutParams = it } }
        (still.layoutParams as LayoutParams).let { if (it.width != width) { it.width = width; it.leftMargin = 0; still.layoutParams = it } }
        still.animate().cancel()
        if (animate) still.animate().translationX(left.toFloat()).setDuration(GLIDE_MS).start() else still.translationX = left.toFloat()
        aim(animate)
    }

    private fun camera(w: Float, h: Float): Car3dCamera {
        val cx = zoneLeft + zoneWidth / 2f; val room = (h - topRoom - bottomRoom).coerceAtLeast(100f)
        val cy = topRoom + room * .54f
        val camera = when {
            view == HeroView.HOME -> if (side == HeroSide.DRIVE) Car3dCamera::heroHome else Car3dCamera::heroRear
            view == HeroView.TYRES -> if (side == HeroSide.DRIVE) Car3dCamera::heroClimateFront else Car3dCamera::heroClimateRear
            view == HeroView.ENERGY -> if (side == HeroSide.DRIVE) Car3dCamera::heroEnergy else Car3dCamera::xrayFront
            view == HeroView.KEEPER -> if (side == HeroSide.DRIVE) Car3dCamera::heroFront else Car3dCamera::heroRear
            xray != null -> if (side == HeroSide.DRIVE) Car3dCamera::xrayFront else Car3dCamera::xrayRear
            climate -> if (side == HeroSide.DRIVE) Car3dCamera::heroClimateFront else Car3dCamera::heroClimateRear
            driftMode -> if (side == HeroSide.KEEPER) Car3dCamera::heroDriftFront else Car3dCamera::heroDriftRear
            else -> if (side == HeroSide.DRIVE) Car3dCamera::heroFront else Car3dCamera::heroRear
        }
        return camera(cx, cy, zoneWidth * .94f, room)
    }

    private fun aim(animate: Boolean) {
        if (width <= 0 || height <= 0 || zoneWidth <= 0) return
        val to = camera(width.toFloat(), height.toFloat())
        if (!swept) { swept = true; car3d.sweepHero(to) } else car3d.placeHero(to, animate)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        aim(false)
    }

    /** The 3D car, else the studio's colour for a moment, then the picture. */
    private fun choose() {
        removeCallbacks(wait)
        if (car3d.showing) {
            waited = false
            fallback.animate().alpha(0f).setDuration(180).withEndAction { if (car3d.showing) fallback.visibility = View.GONE }.start()
            if (xray == null) picture.still()
            return
        }
        fallback.animate().cancel(); fallback.alpha = 1f; fallback.visibility = View.VISIBLE
        val late = car3d.failed || waited
        still.visibility = if (late) View.VISIBLE else View.INVISIBLE
        if (!late && isAttachedToWindow) postDelayed(wait, WAIT_3D_MS)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); choose() }
    override fun onDetachedFromWindow() { removeCallbacks(wait); super.onDetachedFromWindow() }

    internal fun follow(speedKmh: Float?, reverse: Boolean, signal: CarMotion.Signal, braking: Boolean) {
        car3d.follow(speedKmh, reverse, signal, braking)
        if (xray == null && picture.visibility == View.VISIBLE && !car3d.showing) picture.follow(speedKmh, reverse, signal, braking)
    }

    internal fun lit(on: Boolean) { car3d.lightsOn = on; if (xray == null) picture.lights.lightsOn = on }
    internal fun windows(now: List<Float?>) { car3d.windows(now); if (xray == null) picture.car.showWindows(now[0], now[2]) }
    internal fun doors(now: List<Boolean?>) = car3d.doors(now)
    internal fun steer(angleRad: Float?) = car3d.steer(angleRad)
    internal fun climate(cabin: Car3dShot.Cabin?) = car3d.climate(cabin)
    internal fun plugged(state: PlugState) { if (state.connected != null) car3d.plug(state); if (xray == null) picture.plug.update(state) }
    internal fun still() { car3d.still(); if (xray == null) picture.still() }

    internal companion object {
        /** The studio, darkest away from the car. */
        private const val BASE = 0x05080B
        private const val GLOW = 0x1D262D
        const val WAIT_3D_MS = 2_500L
        const val GLIDE_MS = 420L
    }
}
