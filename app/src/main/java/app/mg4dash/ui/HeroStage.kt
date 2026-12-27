package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.Car3dCamera
import app.mg4dash.showroom.Car3dScene
import app.mg4dash.showroom.Car3dShot
import app.mg4dash.showroom.Car3dView
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.CarStage
import app.mg4dash.showroom.PlugState
import app.mg4dash.showroom.StyleWindow

/**
 * MG4 Hero's whole screen behind everything else: the 3D car on a surface of its own behind the window, and the car's picture
 * ([CarStage]) in the same place when that cannot be drawn or takes more than [WAIT_3D_MS].
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class HeroStage(private val a: AppCompatActivity) : FrameLayout(a) {
    private val kit = Kit(a)
    private val look = CarLook(a)
    private val light = Themes.isLight(a)
    internal val car3d = Car3dView(a, onTop = false)
    /** Over the 3D car until it shows: the studio's colour, and the car's picture once that one is late. */
    internal val fallback = FrameLayout(a)
    internal val picture = CarStage(a, kit, look) { style() }
    /** The finger on the car: over its half of the screen only. */
    internal val touch = View(a)

    /** The car was touched or let go: what is laid over it goes and comes back. */
    internal var onDrag: (Boolean) -> Unit = {}

    private var side = HeroSide.DRIVE
    private var zoneLeft = 0
    private var zoneWidth = 0
    private var bottomRoom = 0
    private var swept = false
    private var waited = false
    private val wait = Runnable { waited = true; choose() }

    init {
        fallback.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(opaque(glow()), opaque(base())))
        picture.pictureOnly()
        picture.visibility = View.INVISIBLE
        addView(car3d, LayoutParams(-1, -1))
        fallback.addView(picture, LayoutParams(-1, -1))
        addView(fallback, LayoutParams(-1, -1))
        addView(touch, LayoutParams(0, -1))
        car3d.onShowing = { choose() }
        car3d.backdrop = Car3dShot.Backdrop(base(), glow())
        touch.setOnTouchListener(object : OnTouchListener {
            private val gestures = GestureDetector(a, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent) = true
                override fun onSingleTapUp(e: MotionEvent): Boolean {
                    if (!car3d.straighten()) a.startActivity(Intent(a, VehicleActivity::class.java))
                    return true
                }
                override fun onScroll(from: MotionEvent?, to: MotionEvent, dx: Float, dy: Float): Boolean {
                    if (!car3d.showing) return false
                    onDrag(true)
                    car3d.turn(-dx, -dy)
                    return true
                }
                override fun onLongPress(e: MotionEvent) { touch.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); style() }
            })
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) onDrag(false)
                return gestures.onTouchEvent(e)
            }
        })
        repaint()
    }

    private fun base() = if (light) 0xD9DEE6 else 0x05070B
    private fun glow() = if (light) 0xF6F8FB else 0x1A2332
    private fun opaque(rgb: Int) = rgb or Color.BLACK

    /** The studio's light takes a little of [accent]. */
    internal fun tone(accent: Int) {
        val part = if (light) .06f else .10f
        fun mix(shift: Int) = ((glow() shr shift and 255) * (1 - part) + (accent shr shift and 255) * part).toInt() shl shift
        val to = mix(16) or mix(8) or mix(0)
        if (car3d.backdrop?.glow != to) car3d.backdrop = Car3dShot.Backdrop(base(), to)
    }

    private fun style() = StyleWindow.show(a, look) { repaint() }

    /** Paint, roof and version as now chosen. */
    internal fun repaint() {
        picture.refresh()
        car3d.paint(look, light)
    }

    /**
     * The car's half: [left] and [width] across, [bottom] left free under it (a bar over the floor). [animate] glides the car there,
     * turning it to this [to] side's view.
     */
    internal fun place(to: HeroSide, left: Int, width: Int, bottom: Int, animate: Boolean) {
        side = to; zoneLeft = left; zoneWidth = width; bottomRoom = bottom
        (touch.layoutParams as LayoutParams).let { if (it.width != width || it.leftMargin != left) { it.width = width; it.leftMargin = left; touch.layoutParams = it } }
        (picture.layoutParams as LayoutParams).let { if (it.width != width) { it.width = width; it.leftMargin = 0; picture.layoutParams = it } }
        picture.animate().cancel()
        if (animate) picture.animate().translationX(left.toFloat()).setDuration(GLIDE_MS).start() else picture.translationX = left.toFloat()
        aim(animate)
    }

    private fun camera(w: Float, h: Float): Car3dCamera {
        val cx = zoneLeft + zoneWidth / 2f; val room = h - bottomRoom
        val cy = room * .56f
        return if (side == HeroSide.DRIVE) Car3dCamera.heroDrive(cx, cy, zoneWidth * .94f, room) else Car3dCamera.heroKeeper(cx, cy, zoneWidth * .94f, room)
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
            picture.still()
            return
        }
        fallback.animate().cancel(); fallback.alpha = 1f; fallback.visibility = View.VISIBLE
        val late = car3d.failed || waited
        picture.visibility = if (late) View.VISIBLE else View.INVISIBLE
        if (!late && isAttachedToWindow) postDelayed(wait, WAIT_3D_MS)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); choose() }
    override fun onDetachedFromWindow() { removeCallbacks(wait); super.onDetachedFromWindow() }

    internal fun follow(speedKmh: Float?, reverse: Boolean, signal: CarMotion.Signal, braking: Boolean) {
        car3d.follow(speedKmh, reverse, signal, braking)
        if (picture.visibility == View.VISIBLE && !car3d.showing) picture.follow(speedKmh, reverse, signal, braking)
    }

    internal fun lit(on: Boolean) { car3d.lightsOn = on; picture.lit(on) }
    internal fun windows(now: List<Float?>) { car3d.windows(now); picture.windows(now) }
    internal fun plugged(state: PlugState) { if (state.connected != null) car3d.plug(state); picture.plugged(state) }
    internal fun still() { car3d.still(); picture.still() }

    internal companion object {
        const val WAIT_3D_MS = 2_500L
        const val GLIDE_MS = 420L
    }
}
