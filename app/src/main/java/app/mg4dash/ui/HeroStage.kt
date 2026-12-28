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
import app.mg4dash.showroom.PlugState

/** The car on the launcher: at home and its three other views there, on a route, and one for each drawer. PAGE: the other 3D pages. */
internal enum class HeroView { PAGE, HOME, CRUISE, WHEEL, LAUNCH, ROUTE, CAR, TYRES, APPS, ENERGY, KEEPER, MEDIA }

/**
 * The whole screen behind everything else: the 3D car on a surface of its own behind the window, and the empty studio until it shows, or
 * when it cannot be drawn.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HeroStage(private val a: AppCompatActivity, kit: Kit, private val look: CarLook, private val style: () -> Unit,
    /** The see-through car of the Energy page. */
    private val xray: Boolean = false,
    /** Elevated cabin camera preset for the 3D Climate page. */
    private val climate: Boolean = false,
    /** Long-press action on the 3D car (null disables haptic + long-press). */
    private val onLongPress: (() -> Unit)? = style) : FrameLayout(a) {
    private val light = Themes.isLight(a)
    private val base = if (light) BASE_LIGHT else BASE
    private val glow = if (light) GLOW_LIGHT else GLOW
    internal val car3d = Car3dView(a, onTop = false, xray = xray)
    /** Over the 3D car until it shows: the studio's colour. */
    internal val fallback = View(a)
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
    private var side = if (xray) HeroSide.KEEPER else HeroSide.DRIVE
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
    internal fun pose(to: HeroView, from: HeroSide) { view = to; side = from; car3d.launch = to == HeroView.LAUNCH || to == HeroView.ROUTE }

    /** How close the next turn is, 0 far to 1 there: the route's view follows it, unless the car is being turned by hand. */
    internal var near = 0f
        set(v) { if (field != v) { field = v; if (view == HeroView.ROUTE && !car3d.turned) aim(true) } }

    /** A touch on the car as it stands; false: it shows its other side. */
    internal var onTap: (() -> Boolean)? = null

    private var swept = false
    /** The view last gone to: into the route's at once, slowly within it. */
    private var was = HeroView.PAGE

    init {
        fallback.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.BLACK or glow, Color.BLACK or base))
        addView(car3d, LayoutParams(-1, -1))
        addView(fallback, LayoutParams(-1, -1))
        addView(touch, LayoutParams(0, -1))
        addView(overlay, LayoutParams(-1, -1))
        car3d.onShowing = { choose() }
        car3d.backdrop = Car3dShot.Backdrop(base, glow)
        touch.setOnTouchListener(object : OnTouchListener {
            private val gestures = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    // Turned by hand: back; else its next view, or its other side
                    if (!car3d.straighten() && onTap?.invoke() != true) face(if (side == HeroSide.DRIVE) HeroSide.KEEPER else HeroSide.DRIVE)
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

    /** Paint and roof as now chosen. */
    internal fun repaint() = car3d.paint(look, light)

    /** The car turned to show this side. */
    internal fun face(to: HeroSide) { side = to; aim(true) }

    /** The car's room: [left] and [width] across, [top] above it (top switcher pill), [bottom] under it (status pill). */
    internal fun place(left: Int, width: Int, bottom: Int, animate: Boolean, top: Int = 0) {
        zoneLeft = left; zoneWidth = width; topRoom = top; bottomRoom = bottom
        (touch.layoutParams as LayoutParams).let { if (it.width != width || it.leftMargin != left) { it.width = width; it.leftMargin = left; touch.layoutParams = it } }
        aim(animate)
    }

    private fun camera(w: Float, h: Float): Car3dCamera {
        val cx = zoneLeft + zoneWidth / 2f; val room = (h - topRoom - bottomRoom).coerceAtLeast(100f)
        val cy = topRoom + room * .54f
        car3d.calm = view == HeroView.ROUTE && was == HeroView.ROUTE; was = view
        if (view == HeroView.ROUTE) { car3d.room = null; return Car3dCamera.heroRoute(cx, cy, room, near) }
        val camera = when {
            view == HeroView.HOME -> if (side == HeroSide.DRIVE) Car3dCamera::heroHome else Car3dCamera::heroRear
            view == HeroView.CRUISE -> Car3dCamera::heroCruise
            view == HeroView.WHEEL -> Car3dCamera::heroWheel
            view == HeroView.LAUNCH -> Car3dCamera::heroLaunch
            view == HeroView.CAR -> if (side == HeroSide.DRIVE) Car3dCamera::heroFront else Car3dCamera::heroRear
            view == HeroView.APPS -> if (side == HeroSide.DRIVE) Car3dCamera::heroApps else Car3dCamera::heroRear
            view == HeroView.MEDIA -> if (side == HeroSide.DRIVE) Car3dCamera::heroMedia else Car3dCamera::heroRear
            view == HeroView.TYRES -> if (side == HeroSide.DRIVE) Car3dCamera::heroClimateFront else Car3dCamera::heroClimateRear
            view == HeroView.ENERGY -> if (side == HeroSide.DRIVE) Car3dCamera::heroEnergy else Car3dCamera::xrayFront
            view == HeroView.KEEPER -> if (side == HeroSide.DRIVE) Car3dCamera::heroCabin else Car3dCamera::heroRear
            xray -> if (side == HeroSide.DRIVE) Car3dCamera::xrayFront else Car3dCamera::xrayRear
            climate -> if (side == HeroSide.DRIVE) Car3dCamera::heroClimateFront else Car3dCamera::heroClimateRear
            driftMode -> if (side == HeroSide.KEEPER) Car3dCamera::heroDriftFront else Car3dCamera::heroDriftRear
            else -> if (side == HeroSide.DRIVE) Car3dCamera::heroFront else Car3dCamera::heroRear
        }
        val c = camera(cx, cy, zoneWidth * .94f, room)
        // The launcher's: as large as its room lets it be, a little left round it; a wheel alone is larger than that
        val r = if (view == HeroView.PAGE || view == HeroView.WHEEL) null else { val pad = 12 * resources.displayMetrics.density
            android.graphics.RectF(zoneLeft + pad, topRoom.toFloat(), zoneLeft + zoneWidth - pad, h - bottomRoom - pad) }
        car3d.room = r
        return if (r == null) c else c.fit(r.left, r.top, r.right, r.bottom)
    }

    /** The leftmost [shape] shows on the road in the route's view, once there, pixels. */
    internal fun routeLeft(shape: NavGlyph.Shape): Float {
        val room = (height - topRoom - bottomRoom).coerceAtLeast(100).toFloat()
        return app.mg4dash.showroom.Car3dWay(shape).left(Car3dCamera.heroRoute(zoneLeft + zoneWidth / 2f, topRoom + room * .54f, room, near), app.mg4dash.showroom.Car3dWay.shift(near))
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

    /** The 3D car, else the studio's colour. */
    private fun choose() {
        if (car3d.showing) {
            fallback.animate().alpha(0f).setDuration(180).withEndAction { if (car3d.showing) fallback.visibility = View.GONE }.start()
            return
        }
        fallback.animate().cancel(); fallback.alpha = 1f; fallback.visibility = View.VISIBLE
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); choose() }

    internal fun follow(speedKmh: Float?, reverse: Boolean, signal: CarMotion.Signal, braking: Boolean) = car3d.follow(speedKmh, reverse, signal, braking)

    internal fun lit(on: Boolean) { car3d.lightsOn = on }
    internal fun windows(now: List<Float?>) = car3d.windows(now)
    internal fun doors(now: List<Boolean?>) = car3d.doors(now)
    internal fun steer(angleRad: Float?) = car3d.steer(angleRad)
    internal fun climate(cabin: Car3dShot.Cabin?) = car3d.climate(cabin)
    internal fun plugged(state: PlugState) { if (state.connected != null) car3d.plug(state) }
    internal fun still() = car3d.still()

    internal companion object {
        /** The studio, darkest away from the car. */
        private const val BASE = 0x05080B
        private const val GLOW = 0x1D262D
        /** By day: a white room, greyer away from the car. */
        private const val BASE_LIGHT = 0xC6CDD5
        private const val GLOW_LIGHT = 0xFAFBFC
    }
}
