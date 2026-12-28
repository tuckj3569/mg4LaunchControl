package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The 3D launcher's look and its small parts: smoked glass over the dark studio, white cards over the light one, electric blue for what is on. */
internal object Better {
    const val BLUE = 0xFF1E88E5.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    /** The launcher in its light look: set as it is made, before anything of it (it is made again when the look changes). */
    @Volatile var light = false
    private fun of(dark: Long, day: Long) = (if (light) day else dark).toInt()

    val TEAL get() = of(0xFF2CE5D5, 0xFF00857A)
    val COOL get() = of(0xFF4A86E8, 0xFF1F63CF)
    val WARM get() = of(0xFFE05252, 0xFFC62F2F)
    val AMBER get() = of(0xFFFFA63D, 0xFFB85C00)
    val PILL get() = of(0xD8161C26, 0xE6FFFFFF)
    val CARD get() = of(0xE0151B24, 0xF2FFFFFF)
    val TILE get() = of(0xC8212936, 0xFFE8ECF1)
    val EDGE get() = of(0x24FFFFFF, 0x1F101820)
    val TEXT get() = of(0xFFF4F6F9, 0xFF10161E)
    val SUB get() = of(0xFFAAB4C0, 0xFF52606F)
    /** What is empty of a bar or a dot not lit. */
    val OFF get() = of(0x3DFFFFFF, 0x38101820)
    /** A button waiting for its second touch. */
    val ASK get() = of(0xFFFFB454, 0xFFA85200)

    /** The bar at the bottom and what is left around it, the bar at the top, a drawer's width, dp. */
    const val BAR_H = 78
    const val BAR_GAP = 12
    const val TOP_H = 92
    const val SIDE = 24
    /** Over the car: nothing is in the middle of the top bar. */
    const val CAR_TOP = 22
    const val DRAWER_W = 460
    const val WIDGET_W = 360
    const val WIDGET_H = 420

    val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun shape(c: Context, fill: Int, radiusDp: Int, edge: Int = EDGE, edgeDp: Float = 1f) = GradientDrawable().apply {
        val d = c.resources.displayMetrics.density
        setColor(fill); cornerRadius = radiusDp * d
        if (edge != 0) setStroke(maxOf(1, (edgeDp * d).toInt()), edge)
    }

    fun faded(color: Int, alpha: Int) = (color and 0xFFFFFF) or (alpha shl 24)

    fun text(c: Context, words: CharSequence, sp: Float, color: Int = TEXT, medium: Boolean = false) = TextView(c).apply {
        text = words; textSize = sp; setTextColor(color); includeFontPadding = false; maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        if (medium) typeface = MEDIUM
    }

    fun icon(c: Context, res: Int, tint: Int = TEXT) = ImageView(c).apply {
        setImageResource(res); scaleType = ImageView.ScaleType.FIT_CENTER; setColorFilter(tint)
    }

    /** Shown or gone by its transparency and a small slide only: nothing is laid out again. */
    fun fade(v: View, show: Boolean, animate: Boolean, dx: Float = 0f, dy: Float = 0f) {
        v.animate().cancel()
        if (!animate) {
            v.alpha = if (show) 1f else 0f; v.translationX = 0f; v.translationY = 0f
            v.visibility = if (show) View.VISIBLE else View.GONE
            return
        }
        if (show) {
            if (v.visibility != View.VISIBLE) { v.alpha = 0f; v.translationX = dx; v.translationY = dy; v.visibility = View.VISIBLE }
            v.animate().alpha(1f).translationX(0f).translationY(0f).setDuration(260L).setInterpolator(DecelerateInterpolator(2f)).withEndAction(null).start()
        } else if (v.visibility == View.VISIBLE) {
            v.animate().alpha(0f).translationX(dx * .6f).translationY(dy * .6f).setDuration(180L)
                .withEndAction { v.visibility = View.GONE; v.translationX = 0f; v.translationY = 0f }.start()
        }
    }

    private const val HOLD_MS = 450L
    private const val REPEAT_MS = 300L

    /** [action] at the press, then again while held (true: the press itself), as fast as the car follows. */
    @SuppressLint("ClickableViewAccessibility")
    fun holdToRepeat(v: View, action: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        val again = object : Runnable {
            override fun run() {
                if (!v.isShown || !v.isPressed) return
                action(false)
                main.postDelayed(this, REPEAT_MS)
            }
        }
        v.setOnTouchListener { view, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true; action(true)
                    main.removeCallbacks(again); main.postDelayed(again, HOLD_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { view.isPressed = false; main.removeCallbacks(again) }
            }
            true
        }
    }
}

/** A drawer's button: its picture, its name, blue (or [active]) when on. */
internal class BetterTile(
    private val c: Context, icon: Int, name: CharSequence, private val active: Int = Better.BLUE, wide: Boolean = false, iconDp: Int = 28,
    sp: Float = 16f, lines: Int = 2, onClick: () -> Unit,
) {
    private val k = Kit(c)
    private val image = Better.icon(c, icon)
    private val label = Better.text(c, name, sp, medium = true).apply {
        gravity = if (wide) Gravity.START else Gravity.CENTER; maxLines = lines
    }
    private var iconNow = icon
    var on = false
        private set
    val said: CharSequence get() = label.text
    val view: LinearLayout = (if (wide) k.row() else k.column()).apply {
        gravity = if (wide) Gravity.CENTER_VERTICAL else Gravity.CENTER
        isClickable = true; isFocusable = true
        val side = if (wide) 16 else 4
        setPadding(k.dp(side), k.dp(4), k.dp(side), k.dp(4))
        if (icon != 0) addView(image, k.lp(k.dp(iconDp), k.dp(iconDp)))
        addView(label, if (wide) k.lp(0, -2, 1f, l = 12) else k.lp(-1, -2, t = if (icon != 0) 6 else 0))
        setOnClickListener { onClick() }
    }

    init { paint(false) }

    fun paint(on: Boolean, name: CharSequence? = null, icon: Int? = null, asking: Boolean = false) {
        this.on = on
        if (name != null && label.text.toString() != name.toString()) label.text = name
        if (icon != null && icon != iconNow) { iconNow = icon; image.setImageResource(icon) }
        view.contentDescription = label.text
        view.isSelected = on
        view.background = when {
            asking -> Better.shape(c, Better.faded(Better.ASK, 0x26), 14, Better.ASK)
            on -> Better.shape(c, active, 14, 0x55FFFFFF)
            else -> Better.shape(c, Better.TILE, 14)
        }
        val fg = if (asking) Better.ASK else if (on) Better.WHITE else Better.TEXT
        image.setColorFilter(fg); label.setTextColor(fg)
    }

    fun enabled(yes: Boolean) { view.isEnabled = yes; view.alpha = if (yes) 1f else .4f }
}

/** One of several, side by side. */
internal class BetterChoice(private val c: Context, choices: List<Pair<Int, CharSequence>>, sp: Float = 16f, pick: (Int) -> Unit) {
    private val k = Kit(c)
    internal val tiles = choices.mapIndexed { i, (icon, name) -> BetterTile(c, icon, name, sp = sp, iconDp = 26) { pick(i) } }
    val view: LinearLayout = k.row().apply {
        isBaselineAligned = false
        tiles.forEachIndexed { i, t -> addView(t.view, k.lp(0, -1, 1f, l = if (i > 0) 6 else 0)) }
    }
    var chosen = -1
        set(v) { field = v; tiles.forEachIndexed { i, t -> t.paint(i == v) } }
}

/** A thick bar followed by the finger, from 0 to 1. */
@SuppressLint("ViewConstructor")
internal class BetterSlider(c: Context, private val moved: (Float, Boolean) -> Unit) : View(c) {
    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    var held = false
        private set
    var value = 0f
        set(v) { val n = v.coerceIn(0f, 1f); if (n != field) { field = n; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val h = 12 * d; val r = height / 2f - 2 * d; val y = height / 2f
        box.set(0f, y - h / 2, width.toFloat(), y + h / 2)
        paint.color = Better.OFF; canvas.drawRoundRect(box, h / 2, h / 2, paint)
        val knob = minOf(r, 14 * d); val x = knob + (width - 2 * knob) * value
        box.right = x
        paint.color = Better.BLUE; canvas.drawRoundRect(box, h / 2, h / 2, paint)
        if (Better.light) { paint.color = Better.OFF; canvas.drawCircle(x, y, knob + 1.5f * d, paint) }
        paint.color = Better.WHITE; canvas.drawCircle(x, y, knob, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val knob = 14 * d
        fun at() = ((e.x - knob) / (width - 2 * knob)).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = true; parent?.requestDisallowInterceptTouchEvent(true); value = at(); moved(value, false) }
            MotionEvent.ACTION_MOVE -> { value = at(); moved(value, false) }
            MotionEvent.ACTION_UP -> { value = at(); held = false; moved(value, true) }
            MotionEvent.ACTION_CANCEL -> { held = false; moved(value, true) }
        }
        return true
    }
}
