package app.mg4dash.showroom

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Themes
import app.mg4dash.ui.caps
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import app.mg4dash.ui.put

/**
 * The Vehicle page's centre (redesign "Showroom", 26/11): the driver's car, in three-quarter view or in profile with
 * its mirror image, the tyre pressures hung under the wheels. A touch on the car changes the view, a long press opens
 * "Colours and style".
 */
@SuppressLint("ViewConstructor")
class CarStage(context: Context, private val kit: Kit, private val look: CarLook, private val onStyle: () -> Unit) : FrameLayout(context) {
    val car = CarImage(context)
    internal val plug = PlugAnimation(car, dashScale = 1f)
    /** The lamps over the car (27/11): daytime strips always, lit with the lights on in the dark theme. */
    val lights = HeadLights(context).apply { dark = !app.mg4dash.ui.Themes.isLight(context); car = this@CarStage.car }
    /** The indicators, stop lights and turning wheels, as on the home's car card (#182, the owner 07/12). */
    val motion = CarMotion(context).apply { picture = { car.picture }; settled = { car.settled }; config = { car.shown }; appear = { car.appear() }; mirror = car; car.followers.add(this) }
    /** The gear engaged, top right (27/11), with the parking brake telltale in P; hidden while unreadable. */
    private val gearView = GearView(context, kit)
    private val gearBox = kit.column().apply {
        gravity = Gravity.END; visibility = View.GONE
        addView(kit.text(context.getString(R.string.sr_gear).caps(context), 17f, R.color.text_title).apply { titleSpacing = .1f; isSingleLine = true },
            kit.lp(-2, -2).apply { gravity = Gravity.END })
        addView(gearView, kit.lp(-2, -2, t = 2))
    }

    /** The gear read (1 = P, 2 = R, 3 = N, 4 = D); anything else or null hides the block. */
    fun showGear(raw: Int?) {
        val g = raw?.takeIf { it in 1..4 }
        gearView.gear = g
        gearBox.visibility = if (g != null) View.VISIBLE else View.GONE
    }
    internal val title = kit.text("", 17f, R.color.text_title).apply { titleSpacing = .1f; isSingleLine = true }
    internal val name = kit.text("", 20f, R.color.text_sub).apply { isSingleLine = true }
    /** The model and the paint's name, above the car: moved and shown with it, both lines in the same frame (07/12). */
    internal val head = kit.column()
    val front = TyreLabel(context.getString(R.string.sr_front_tyres))
    val rear = TyreLabel(context.getString(R.string.sr_rear_tyres))
    private val hint = kit.text(context.getString(R.string.sr_touch_hint) + "   |   " + context.getString(R.string.sr_long_hint), 17f, R.color.text_sub).apply {
        // Theme colours: the light theme's text was on a background of its own colour (26/11)
        background = GradientDrawable().apply { setColor(Themes.color(context, R.color.panel_raised)); corners(context, kit.dp(20).toFloat()); edge(context, 1, Themes.color(context, R.color.panel_border)) }
        setPadding(kit.dp(16), kit.dp(8), kit.dp(16), kit.dp(8))
        setOnClickListener { onStyle() }
    }

    private class TyreSide(val view: LinearLayout, val pressure: TextView, val detail: TextView, val status: TextView)

    inner class TyreLabel(t: String) {
        val view: LinearLayout = kit.column().apply { gravity = Gravity.CENTER_HORIZONTAL }
        private val left = side()
        private val right = side()
        private var wheelX = 0f

        init {
            view.addView(kit.text(t.caps(context), 17f, R.color.text_title).apply { titleSpacing = .1f }, kit.lp(-2, -2))
            val r = kit.row()
            r.addView(left.view, kit.lp(-2, -2))
            r.addView(View(context).apply { setBackgroundColor(Themes.color(context, R.color.panel_border)) }, kit.lp(1, kit.dp(38), l = 16, r = 16))
            r.addView(right.view, kit.lp(-2, -2))
            view.addView(r, kit.lp(-2, -2, t = 5))
            view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignUnderWheel() }
        }

        private fun side(): TyreSide {
            val col = kit.column().apply { gravity = Gravity.CENTER_HORIZONTAL }
            val pressure = kit.text("—", 28f, light = true)
            val detail = kit.text("", 20f, R.color.text_sub)
            val status = kit.text("", 17f).apply { minLines = 1; visibility = View.INVISIBLE }
            // Each reading contributes its own width even when the status is empty.
            col.addView(pressure, kit.lp(-2, -2))
            col.addView(detail, kit.lp(-2, -2))
            col.addView(status, kit.lp(-2, -2, t = 2))
            return TyreSide(col, pressure, detail, status)
        }

        internal fun set(leftSide: Boolean, pressure: String, detail: String, status: TyreStatus) {
            val tyre = if (leftSide) left else right
            tyre.pressure.put(pressure)
            tyre.detail.put(detail)
            tyre.status.put(status.label?.let(context::getString))
            tyre.status.visibility = if (status.label == null) View.INVISIBLE else View.VISIBLE
            val light = Themes.isLight(context)
            val color = TyreStatus.color(status, light, Themes.color(context, R.color.text_value), Themes.color(context, R.color.accent_danger))
            tyre.pressure.setTextColor(color)
            tyre.status.setTextColor(color)
        }

        fun place(x: Float, y: Float) {
            wheelX = x
            view.translationY = y
            alignUnderWheel()
        }

        private fun alignUnderWheel() {
            val maxX = (this@CarStage.width - view.width).coerceAtLeast(0).toFloat()
            view.translationX = (wheelX - view.width / 2f).coerceIn(0f, maxX)
        }
    }

    // ── The car in 3D instead of its picture (Settings › Car, off by default) ──

    private var three: Car3dView? = null
    /** The 3D car, when chosen. */
    internal val car3d: Car3dView? get() = three
    /** The picture is the one seen: always without the 3D car, and until or unless that one can be drawn. */
    internal var pictureShown = true
        private set
    /** The car is turned by hand: what is drawn on the page for the picture's two views no longer goes with it. */
    internal val turned: Boolean get() = !pictureShown && three?.turned == true
    /** [pictureShown] or [turned] changed. */
    internal var onCar: (() -> Unit)? = null
    /** Something of the same window is over the car: its surface, above the whole window, goes meanwhile. */
    internal var covered = false
        set(v) { if (field != v) { field = v; three?.let { if (!it.failed) it.visibility = if (v) View.INVISIBLE else View.VISIBLE }; choose() } }
    /** The page is not on the screen, or the screen is off: there is no surface then, and the 3D car is not waited for. */
    internal var away = false
        set(v) { if (field != v) { field = v; waitedFor = false; if (three != null) choose() } }
    private var plugNow: PlugState? = null
    private val waited = Runnable { waitedFor = true; choose() }
    private var waitedFor = false

    internal fun use3d(on: Boolean) {
        if (on == (three != null)) return
        if (on) {
            val v = Car3dView(context)
            v.onShowing = { if (it) { removeCallbacks(waited); waitedFor = false }; choose() }
            v.onTurned = ::choose
            v.lightsOn = lights.lightsOn
            v.visibility = if (covered) View.INVISIBLE else View.VISIBLE
            three = v
            addView(v, indexOfChild(motion) + 1, LayoutParams(-1, -1))
            plugNow?.let(v::plug)
        } else { three?.let { it.onShowing = null; it.onTurned = null; removeView(it) }; three = null; removeCallbacks(waited); waitedFor = false }
        if (width > 0) place()
        choose()
    }

    /** The picture or the 3D car. Nothing for a moment while the 3D one is made ready, then the picture if it is late. */
    private fun choose() {
        val v = three
        val picture = v == null || v.failed || covered || (!v.showing && waitedFor)
        removeCallbacks(waited)
        if (v != null && !v.showing && !picture && !away) postDelayed(waited, WAIT_3D_MS)
        if (picture != pictureShown) {
            pictureShown = picture
            for (layer in listOf(car, lights, motion)) layer.visibility = if (picture) View.VISIBLE else View.INVISIBLE
            // Whichever is not seen stands still, and costs nothing
            if (picture) { v?.still(); plugNow?.let(plug::update) } else { motion.stop(); plug.stop() }
        }
        labels()
        onCar?.invoke()
    }

    /** The tyres' labels and the title with the car; the tyres' only where its wheels are. */
    private fun labels(a: Float = car.appear()) {
        val seen = if (pictureShown) a else if (three?.showing == true) 1f else 0f
        head.alpha = seen
        for (l in listOf(front, rear)) l.view.alpha = if (turned) 0f else seen
    }

    /** What the car does, for the one that is seen. */
    internal fun follow(speedKmh: Float?, reverse: Boolean, signal: CarMotion.Signal, braking: Boolean) {
        if (pictureShown) { motion.setBrake(braking); motion.setSignal(signal); motion.setMotion(speedKmh, reverse) }
        else three?.follow(speedKmh, reverse, signal, braking)
    }

    internal fun still() { motion.stop(); three?.still() }
    internal fun lit(on: Boolean) { lights.lightsOn = on; three?.lightsOn = on }
    /** The windows' opening, front left, front right, rear left, rear right; the picture has the left ones only. */
    internal fun windows(now: List<Float?>) { car.showWindows(now[0], now[2]); three?.windows(now) }

    internal fun plugged(state: PlugState) {
        if (state.connected != null) plugNow = state
        if (pictureShown) plug.update(state)
        plugNow?.let { three?.plug(it) }
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = car.box.contains(e.x, e.y)
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            // Turned by hand: back to the view it was turned from
            if (!pictureShown && three?.straighten() == true) return true
            look.threeQuarter = !look.threeQuarter; refresh(); return true
        }
        override fun onScroll(from: MotionEvent?, to: MotionEvent, dx: Float, dy: Float): Boolean {
            if (pictureShown) return false
            parent?.requestDisallowInterceptTouchEvent(true)
            three?.turn(-dx, -dy)
            return true
        }
        override fun onLongPress(e: MotionEvent) { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS); onStyle() }
    })

    init {
        clipChildren = true
        addView(car, LayoutParams(-1, -1))
        addView(lights, LayoutParams(-1, -1))
        addView(motion, LayoutParams(-1, -1))
        car.onPainted = { motion.pictureChanged(); plug.pictureChanged() }
        // The tyre labels with the car, never before it (07/12): hidden while it is painted, appearing with it
        car.onAppear = ::labels
        front.view.alpha = 0f; rear.view.alpha = 0f; head.alpha = 0f
        head.addView(title); head.addView(name, kit.lp(-2, -2, t = 5))
        addView(head, LayoutParams(-1, -2))
        addView(gearBox, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = kit.dp(4); rightMargin = kit.dp(8) })
        addView(front.view, LayoutParams(-2, -2))
        addView(rear.view, LayoutParams(-2, -2))
        addView(hint, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = kit.dp(12) })
    }

    /** In a simple pane the gear and tyres have their own space outside the picture. */
    private var pictureOnly = false
    internal fun pictureOnly() {
        pictureOnly = true
        listOf(head, front.view, rear.view, gearBox, hint).forEach { it.visibility = View.GONE }
    }

    /** The doors and windows' column (Vehicle page), right of the car; the car is centred in the room left of it. */
    var openings: View? = null
        private set

    fun mountOpenings(v: View) {
        openings = v
        // 112 dp from the top, under the gear block; the view keeps 14 dp above its button for the halo
        addView(v, LayoutParams(kit.dp(OpeningsColumn.WIDTH_DP.toInt()), -2, Gravity.TOP or Gravity.END).apply { topMargin = kit.dp(98) })
        requestLayout(); place()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || super.onTouchEvent(event)

    /** The car changed (view, paint, version): placed and painted again. */
    fun refresh() {
        title.text = "MG4 ${look.version.label}".caps(context)
        name.text = look.name(context)
        requestLayout(); place()
        three?.paint(look, car.light)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (changed) place()
    }

    /** The car's width on the stage for this view, as [place] works it out. */
    private fun carWidth(q: Boolean): Float {
        val w = width.toFloat()
        val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
        val m = PaintShop.meta(context).getValue(view)
        fun g(key: String) = m.anchors.getJSONObject(key).getJSONArray("ground").getDouble(1).toFloat()
        val sw = w / 956f
        val unit = if (q) 1196f / m.w else 952f / m.w
        val groundAt1 = (if (q) 42f - 78f * unit else 58f) + maxOf(g("front"), g("rear")) * unit
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        front.view.measure(unspec, unspec); hint.measure(unspec, unspec)
        val below = if (pictureOnly) 0 else front.view.measuredHeight - kit.dp(16) + kit.dp(8) + hint.measuredHeight + kit.dp(12)
        val sh = (height - below - (if (pictureOnly) 0 else app.mg4dash.ui.Dock.bottomRoomPx(context))) / (groundAt1 + 40f)
        val s = app.mg4dash.ui.Dock.CAR_SCALE * if (height > 0 && sh > 0f) minOf(sw, sh) else sw
        return if (q) 1196f * s else 952f * s
    }

    private fun place() {
        val w = width.toFloat(); if (w <= 0f) return
        val q = look.threeQuarter
        // The other view painted ahead, so switching between three-quarter and profile is immediate (07/12)
        val other = if (q) PaintShop.View.SIDE else PaintShop.View.Q34
        car.preload(look.config(other), carWidth(!q).toInt())
        val view = if (q) PaintShop.View.Q34 else PaintShop.View.SIDE
        val m = PaintShop.meta(context).getValue(view)
        val an = m.anchors
        fun pt(key: String, part: String, i: Int) = an.getJSONObject(key).getJSONArray(part).getDouble(i).toFloat()
        // Sized by the width, and by the height: with the bottom dock the stage is shorter and the tyre
        // pressures ran under the hint (#141). Everything down to the tyres' top is proportional to s.
        val sw = w / 956f
        val unit = if (q) 1196f / m.w else 952f / m.w
        val groundAt1 = (if (q) 42f - 78f * unit else 58f) + maxOf(pt("front", "ground", 1), pt("rear", "ground", 1)) * unit
        val unspec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        front.view.measure(unspec, unspec); hint.measure(unspec, unspec)
        val below = if (pictureOnly) 0 else front.view.measuredHeight - kit.dp(16) + kit.dp(8) + hint.measuredHeight + kit.dp(12)
        // As with the bottom dock whatever the bar (27/11); with the side bar the car comes down by half the rest
        val sh = (height - below - (if (pictureOnly) 0 else app.mg4dash.ui.Dock.bottomRoomPx(context))) / (groundAt1 + 40f)
        val s = app.mg4dash.ui.Dock.CAR_SCALE * if (height > 0 && sh > 0f) minOf(sw, sh) else sw
        val dy = if (height > 0) ((height - below - s * (groundAt1 + 40f)) / 2f).coerceAtLeast(0f) else 0f
        // Placed as in the mock-up (a 956 px wide stage): the three-quarter car is bigger and goes beyond the sides
        val cw = if (q) 1196f * s else 952f * s
        val k = cw / m.w
        // The doors and windows' column on the right: the car centred in the room left of it (28/11)
        val shift = openings?.let { kit.dp(OpeningsColumn.WIDTH_DP.toInt()) / 2f } ?: 0f
        val cx = (if (q) (w - 1606f * k) / 2 else (w - cw) / 2) - shift
        val top = (if (q) 42f * s - 78f * k else 58f * s) + dy
        car.box.set(cx, top, cx + cw, top + cw * m.h / m.w)
        lights.box.set(car.box); lights.threeQuarter = q; lights.invalidate()
        motion.box.set(car.box); motion.threeQuarter = q; motion.invalidate()
        three?.place(q, car.box.left, car.box.top, cw, w / 2 - shift)
        val fx = cx + pt("front", "c", 0) * k
        val rx = minOf(w - 104f * s, cx + pt("rear", "c", 0) * k)
        val gF = top + pt("front", "ground", 1) * k
        val gR = top + pt("rear", "ground", 1) * k
        car.groundY = gF
        car.reflection = !q
        car.show(look.config(view), cw.toInt())
        // Title: left in three-quarter view (the car's roof is on the right), centred in profile
        head.gravity = if (q) Gravity.START else Gravity.CENTER_HORIZONTAL
        title.gravity = head.gravity   // the title fills the column: its text is placed like the name
        (head.layoutParams as LayoutParams).apply { gravity = if (q) Gravity.START or Gravity.TOP else Gravity.CENTER_HORIZONTAL or Gravity.TOP; topMargin = kit.dp(4); leftMargin = if (q) kit.dp(8) else 0 }
        val labelOffset = 40f * s - kit.dp(16)
        front.place(fx, gF + labelOffset)
        rear.place(rx, gR + labelOffset)
        car.invalidate()
    }

    private companion object {
        /** The 3D car is on the screen well before this; if not, the picture. */
        const val WAIT_3D_MS = 2_500L
    }
}
