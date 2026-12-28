package app.mg4dash.ui

import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs

/**
 * Right of the car: what is playing, or a live gauge. A swipe up or down goes from one to the other; a swipe across changes the track, or
 * the gauge.
 */
internal class BetterRightWidget(private val a: AppCompatActivity, private val openSources: () -> Unit) {
    private val k = Kit(a)
    private val prefs = Prefs(a)

    // ── What is playing ──

    internal val art = RoundArt().apply {
        isClickable = true; isFocusable = true; contentDescription = a.getString(R.string.better_media_open)
        setOnClickListener { openSources() }
    }
    internal val title = Better.text(a, "", 22f, medium = true).apply { gravity = Gravity.CENTER }
    private val artist = Better.text(a, "", 15f, Better.SUB).apply { gravity = Gravity.CENTER }
    private val previous = key(R.drawable.ic_prev, R.string.cd_prev) { MediaHub.previous() }
    private val next = key(R.drawable.ic_next, R.string.cd_next) { MediaHub.next() }
    internal val play = key(R.drawable.ic_play, R.string.hero_play) { MediaHub.playPause() }.apply {
        setColorFilter(0xFF10151C.toInt())
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFFFFFFFF.toInt()) }
        val p = k.dp(20); setPadding(p, p, p, p)
    }

    private fun key(icon: Int, name: Int, onClick: () -> Unit) = Better.icon(a, icon).apply {
        val p = k.dp(16); setPadding(p, p, p, p)
        isClickable = true; isFocusable = true; contentDescription = a.getString(name)
        setOnClickListener { onClick() }
    }

    private val media = k.column().apply {
        gravity = Gravity.CENTER
        addView(art, k.lp(k.dp(168), k.dp(168)))
        addView(title, k.lp(-1, -2, t = 16, l = 20, r = 20))
        addView(artist, k.lp(-1, -2, t = 8, l = 20, r = 20))
        addView(k.row().apply {
            gravity = Gravity.CENTER
            addView(previous, k.lp(k.dp(68), k.dp(68))); addView(play, k.lp(k.dp(76), k.dp(76), l = 18, r = 18)); addView(next, k.lp(k.dp(68), k.dp(68)))
        }, k.lp(-1, -2, t = 18))
    }

    // ── The gauges ──

    internal val gauges = SimpleDrivingPage(a, GaugePlace.TYRES).apply { card.background = null; card.elevation = 0f }
    private val gaugeCard = FrameLayout(a).apply {
        background = Better.shape(a, Better.CARD, 24)
        setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10))
        addView(gauges, FrameLayout.LayoutParams(-1, -1))
    }

    private val dots = List(2) { View(a) }

    internal var mode = prefs.raw.getInt(KEY, 0).coerceIn(0, 1)
        private set
    private var shown = false

    internal val swipe = SwipeBox(a, vertical = true, horizontal = false) { show(Math.floorMod(mode + it, 2)) }.apply {
        onHorizontal = { if (mode == 1) gauges.flick(it) else if (it > 0) MediaHub.next() else MediaHub.previous() }
        addView(media, FrameLayout.LayoutParams(-1, -1))
        addView(gaugeCard, FrameLayout.LayoutParams(-1, -1))
    }

    val view = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(swipe, k.lp(k.dp(Better.WIDGET_W), k.dp(Better.WIDGET_H)))
        addView(k.column().apply {
            gravity = Gravity.CENTER
            dots.forEachIndexed { i, d -> addView(d, k.lp(k.dp(7), k.dp(7), t = if (i > 0) 9 else 0)) }
        }, k.lp(k.dp(7), -1, l = 10))
    }

    init { paint(false) }

    fun show(to: Int, animate: Boolean = true) {
        if (to != mode) { mode = to; prefs.raw.edit().putInt(KEY, to).apply() }
        paint(animate)
    }

    private fun paint(animate: Boolean) {
        val dy = k.dp(40).toFloat()
        Better.fade(media, mode == 0, animate, dy = -dy)
        Better.fade(gaugeCard, mode == 1, animate, dy = dy)
        dots.forEachIndexed { i, d -> d.background = Better.shape(a, if (i == mode) 0xFFFFFFFF.toInt() else 0x44FFFFFF, 4, 0) }
        gauges.shown(shown && mode == 1)
    }

    /** On the screen: only then does the gauge read the car. */
    fun shown(on: Boolean) { shown = on; gauges.shown(on && mode == 1) }

    fun render(s: VehicleState) = gauges.render(s)

    fun render(m: MediaHub.NowPlaying) {
        title.text = if (m.available) m.title.ifEmpty { m.source } else a.getString(R.string.hero_silent)
        artist.text = if (m.available) m.artist else ""
        art.picture = m.art.takeIf { m.available && !prefs.mediaHideArt }
        play.setImageResource(if (m.available && m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        for (v in listOf(previous, play, next)) { v.isEnabled = m.available; v.alpha = if (m.available) 1f else .45f }
    }

    /** The cover, round, in a thin lit ring. */
    internal inner class RoundArt : View(a) {
        private val d = resources.displayMetrics.density
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val icon = androidx.core.content.ContextCompat.getDrawable(a, R.drawable.ic_music)!!.mutate()
        var picture: android.graphics.Bitmap? = null
            set(v) { if (field !== v) { field = v; shade(); invalidate() } }

        private fun shade() {
            val b = picture
            fill.shader = if (b == null || width == 0) null else BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                val size = width - 20 * d
                val s = maxOf(size / b.width, size / b.height)
                setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate((width - b.width * s) / 2f, (height - b.height * s) / 2f) })
            }
        }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = shade()
        override fun onDraw(c: Canvas) {
            val x = width / 2f; val y = height / 2f; val r = width / 2f - 10 * d
            if (picture == null) { fill.color = 0xFF1B232E.toInt() } else fill.color = 0xFFFFFFFF.toInt()
            c.drawCircle(x, y, r, fill)
            if (picture == null) { val s = (r * .42f).toInt(); icon.setTint(Better.SUB); icon.setBounds((x - s).toInt(), (y - s).toInt(), (x + s).toInt(), (y + s).toInt()); icon.draw(c) }
            for ((w, alpha) in listOf(9f to 0x16, 5f to 0x2A, 1.5f to 0xE0)) {
                ring.strokeWidth = w * d; ring.color = Better.faded(Better.TEAL, alpha)
                c.drawCircle(x, y, r + 4 * d, ring)
            }
        }
    }

    private companion object { const val KEY = "better_widget" }
}
