package app.mg4dash.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.system.HeadPerf
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units

/** Over the 3D car: the battery (opens the Energy drawer), and outside, the time and the connections. */
@SuppressLint("ViewConstructor")
internal class BetterTopBar(private val a: AppCompatActivity, openEnergy: () -> Unit) {
    private val k = Kit(a)
    private val prefs = Prefs(a)

    internal val soc = Better.text(a, "—", 46f, medium = true)
    private val range = Better.text(a, "", 24f, Better.TEXT)
    private val limit = Better.text(a, "", 17f, Better.SUB)
    private val bar = SocLine()
    internal val battery = k.column().apply {
        isClickable = true; isFocusable = true
        contentDescription = a.getString(R.string.better_energy)
        addView(k.row().apply {
            gravity = Gravity.BOTTOM; isBaselineAligned = true
            addView(soc, k.lp(-2, -2)); addView(range, k.lp(-2, -2, l = 18)); addView(limit, k.lp(-2, -2, l = 18))
        }, k.lp(-2, -2))
        addView(bar, k.lp(k.dp(330), k.dp(10), t = 8))
        setOnClickListener { openEnergy() }
    }

    private val outside = Better.text(a, "", 24f, Better.TEXT)
    /** Inside, when the driver has chosen where it is read (Settings), null: not shown. */
    internal val inside = Better.text(a, "", 20f, Better.SUB).apply { visibility = View.GONE }
    private val clock = Better.text(a, "", 34f, medium = true)
    private val connections = ConnectionRow(a)

    /** FPS, CPU, GPU and RAM, when asked for in Settings; gone otherwise. */
    internal val perf = Better.text(a, "", 16f, Better.TEXT, medium = true).apply {
        visibility = View.GONE; background = Better.shape(a, Better.PILL, 12); setPadding(k.dp(12), k.dp(6), k.dp(12), k.dp(6))
    }

    fun perf(n: HeadPerf.Now?) {
        perf.visibility = if (n == null) View.GONE else View.VISIBLE
        n ?: return
        fun said(name: Int, value: String?) = a.getString(name) + " " + (value ?: if (n.first) "…" else a.getString(R.string.better_perf_none))
        perf.text = listOf(
            said(R.string.better_perf_fps, n.fps?.let { if (it == 0) a.getString(R.string.better_perf_still) else "$it" }),
            said(R.string.better_perf_cpu, n.cpu?.let { "$it %" }), said(R.string.better_perf_gpu, n.gpu?.let { "$it %" }),
            said(R.string.better_perf_ram, n.ramUsed?.let { "${HeadPerf.gb(it)} / ${HeadPerf.gb(n.ramTotal!!)} GB" })).joinToString("  ·  ")
    }

    /** Between the two: the trip, on a route. */
    internal val route = RouteInfo(a)
    private val readings = k.row()

    val view = FrameLayout(a).apply {
        // MG's fog light button, when it is there, is over the left corner
        val left = if (Dock.fogShown(a)) maxOf(Better.SIDE, Kit.fogSafeDp(a)) else Better.SIDE
        addView(battery, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.TOP).apply { leftMargin = k.dp(left); topMargin = k.dp(14) })
        addView(readings.apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(perf, k.lp(-2, -2, r = 18)); addView(inside, k.lp(-2, -2)); addView(outside, k.lp(-2, -2, l = 18)); addView(clock, k.lp(-2, -2, l = 24)); addView(connections, k.lp(-2, -2, l = 14))
        }, FrameLayout.LayoutParams(-2, k.dp(56), Gravity.END or Gravity.TOP).apply { rightMargin = k.dp(Better.SIDE); topMargin = k.dp(10) })
        val between = FrameLayout.LayoutParams(-1, k.dp(56), Gravity.TOP).apply { topMargin = k.dp(10); leftMargin = k.dp(420); rightMargin = k.dp(420) }
        addView(route.top, between)
        // The readings on the right come and go: never under the trip
        readings.addOnLayoutChangeListener { _, l, _, _, _, ol, _, _, _ ->
            if (l != ol) { val m = width - l + k.dp(24); if (m != between.rightMargin) { between.rightMargin = m; route.top.post { route.top.layoutParams = between } } }
        }
    }

    fun tick() { clock.text = app.mg4dash.system.Clock.hm(a, java.util.Date()) }

    fun inside(t: String?) {
        inside.text = t?.let { a.getString(R.string.cl_inside, it) } ?: ""
        inside.visibility = if (t == null) View.GONE else View.VISIBLE
    }

    fun render(s: VehicleState) {
        val pct = TrueSocStore.shownPercent(s)
        soc.text = pct?.let { "$it %" } ?: "—"
        range.text = s.rangeKm?.let { Units.distText(a, it.toFloat()) } ?: ""
        val lim = if (ChargeLimit.offered(a)) ChargeLimit.shown(a, null).takeIf { it in 40..100 } else null
        limit.text = lim?.let { a.getString(R.string.hero_limit, it) } ?: ""
        bar.set(pct, lim)
        outside.text = s.outsideTemp?.let { "${Math.round(it)} °C" } ?: ""
    }

    /** Twenty segments filled as the battery is, a mark at the charge limit. */
    private inner class SocLine : View(a) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = RectF()
        private var pct = 0
        private var limit: Int? = null
        fun set(pct: Int?, limit: Int?) { val n = pct ?: 0; if (n != this.pct || limit != this.limit) { this.pct = n; this.limit = limit; invalidate() } }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val gap = 3 * d; val w = (width - gap * (SEGMENTS - 1)) / SEGMENTS; val h = 6 * d; val y = (height - h) / 2
            for (i in 0 until SEGMENTS) {
                val x = i * (w + gap); val fill = ((pct - i * 100f / SEGMENTS) / (100f / SEGMENTS)).coerceIn(0f, 1f)
                r.set(x, y, x + w, y + h); p.color = Better.OFF; c.drawRoundRect(r, 2 * d, 2 * d, p)
                if (fill > 0f) { r.right = x + w * fill; p.color = if (pct <= 15) Better.WARM else Better.TEAL; c.drawRoundRect(r, 2 * d, 2 * d, p) }
            }
            limit?.takeIf { it < 100 }?.let { val x = width * it / 100f; p.color = Better.TEXT; c.drawRect(x - d, 0f, x + d, height.toFloat(), p) }
        }
    }

    private companion object { const val SEGMENTS = 20 }
}
