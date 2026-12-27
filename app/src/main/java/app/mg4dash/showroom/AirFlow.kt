package app.mg4dash.showroom

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.pow

/**
 * The air over the cabin picture (redesign, 26/11, port of the mock-up's air.js). Each stream is a ribbon on a
 * Bézier curve that starts at a real outlet of the picture (coordinates in the 2400 × 900 source) and widens along
 * its course; waves of light travel along it. Orange heats, blue cools; speed and strength follow the fan. Drawn in
 * a 1808 × 644 frame scaled to the view; mirrored for right-hand drive.
 */
class AirFlow(context: Context, private val heroDash: Boolean = false) : View(context) {
    /** Heating, cooling or neutral (#34). */
    var tone = app.mg4dash.climate.AirTone.COOL
    var rhd = false
    /** Smaller picture on the simple page. Same outlets, a tint of its own and a denser body: at this size thin streams are lost on the picture. */
    var subtle = false
    /** 0: off (nothing drawn), up to 1 at full fan. */
    var power = 0f
    var defrost = false
    private val addXfer = PorterDuffXfermode(PorterDuff.Mode.ADD)
    /** Day photo: drawn in normal blending with deeper colours (additive turned white on the light picture). */
    var day = false
        set(v) { field = v; val x = if (v) null else addXfer; fill.xfermode = x; stroke.xfermode = x }
    var face = false
    var feet = false
    var screen = false

    private class Line(val path: Path, val core: Path, val ax: Float, val ay: Float, val bx: Float, val by: Float, val v: Float, val ph: Float)

    private val lines = mapOf("face" to ArrayList<Line>(), "screen" to ArrayList(), "feet" to ArrayList())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = addXfer }
    private val clearFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private val clearRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 70f * K
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.6f; strokeCap = Paint.Cap.ROUND; xfermode = addXfer }
    private val start = android.os.SystemClock.uptimeMillis()
    // Reused each frame (26/11: the page was slow; fewer allocations per frame)
    private val colsBuf = IntArray(N + 1); private val whitesBuf = IntArray(N + 1); private val posBuf = FloatArray(N + 1)
    private var drawNs = 0L; private var frames = 0; private var since = 0L

    private fun bez(p: FloatArray, n: Int = 20): List<FloatArray> = (0..n).map { i ->
        val t = i / n.toFloat(); val u = 1 - t; val a = u * u * u; val b = 3 * u * u * t; val c = 3 * u * t * t; val d = t * t * t
        floatArrayOf((a * p[0] + b * p[2] + c * p[4] + d * p[6]) * K, (a * p[1] + b * p[3] + c * p[5] + d * p[7]) * K + OY)
    }

    private fun add(k: String, p: FloatArray, w0: Float, w1: Float, v: Float) {
        val pts = bez(p); val n = pts.size - 1
        val l = ArrayList<FloatArray>(); val r = ArrayList<FloatArray>()
        for (i in 0..n) {
            val a = pts[maxOf(0, i - 1)]; val b = pts[minOf(n, i + 1)]
            val dx = b[0] - a[0]; val dy = b[1] - a[1]; val d = hypot(dx, dy).takeIf { it > 0f } ?: 1f
            val t = i / n.toFloat(); val w = (w0 + (w1 - w0) * t.pow(1.35f)) / 2
            l.add(floatArrayOf(pts[i][0] - dy / d * w, pts[i][1] + dx / d * w)); r.add(floatArrayOf(pts[i][0] + dy / d * w, pts[i][1] - dx / d * w))
        }
        val path = Path(); l.forEachIndexed { i, q -> if (i == 0) path.moveTo(q[0], q[1]) else path.lineTo(q[0], q[1]) }
        for (i in n downTo 0) path.lineTo(r[i][0], r[i][1]); path.close()
        val core = Path(); pts.forEachIndexed { i, q -> if (i == 0) core.moveTo(q[0], q[1]) else core.lineTo(q[0], q[1]) }
        val list = lines.getValue(k)
        list.add(Line(path, core, pts[0][0], pts[0][1], pts[n][0], pts[n][1], v, (list.size * .37f) % 1f))
    }

    init {
        if (heroDash) {
            // Hero 1920×720 MG4 dash (2400×900 virtual coords): horizontal vent strip sits at y ≈ 445
            listOf(
                floatArrayOf(210f, 445f, 160f, 760f, 130f),   // driver outer vent (flows behind steering wheel rim)
                floatArrayOf(1020f, 445f, 940f, 770f, 160f),  // center-left vent
                floatArrayOf(1380f, 445f, 1480f, 770f, 160f), // center-right vent
                floatArrayOf(2080f, 445f, 2000f, 760f, 160f), // passenger outer vent
            ).forEach { (x, y, tx, ty, sp) ->
                for (i in 0 until 5) {
                    val ex = tx + (i - 2) * sp / 2; val ey = ty - abs(i - 2) * 10
                    add("face", floatArrayOf(x + (i - 2) * 10, y, x + (i - 2) * 16 + (ex - x) * .12f, y + 55, ex - (ex - x) * .25f, ey - 140, ex, ey), 3f, 40f, .85f + .07f * i)
                }
            }
            // Windscreen: tucked right into the base glass crease (y ≈ 186..198, strictly above the tablet & dash),
            // 22 fine silky filaments fanning softly upward along the windscreen perspective
            for (i in 0 until 22) {
                val u = i / 21f
                val x = 520f + u * 1380f
                val dx = (x - 1210f) * .32f
                val y = 186f + abs(x - 1210f) * .014f
                val rise = 115f + ((i * 7) % 3) * 14f
                add(
                    "screen",
                    floatArrayOf(x, y, x + dx * .18f, y - rise * .35f, x + dx * .65f, y - rise * .75f, x + dx, y - rise),
                    2.4f, 22f, .78f + .05f * (i % 4),
                )
            }
            // Feet: lowered right down into both footwells (y ≈ 765)
            listOf(520f to 765f, 1540f to 765f).forEach { (x0, y0) ->
                for (i in 0 until 5) {
                    val x = x0 + i * 86; val dx = (i - 2) * 32f
                    add("feet", floatArrayOf(x, y0, x + dx * .2f, y0 + 35, x + dx * .8f, y0 + 85, x + dx, y0 + 135), 4.5f, 40f, .8f + .06f * i)
                }
            }
        } else {
            // Face: the four outlets of the slim vent band, each fanning out towards the occupant it serves
            listOf(floatArrayOf(452f, 612f, 560f, 900f, 170f), floatArrayOf(1135f, 620f, 905f, 905f, 170f), floatArrayOf(1300f, 620f, 1530f, 905f, 170f), floatArrayOf(1930f, 630f, 1790f, 900f, 170f)).forEach { (x, y, tx, ty, sp) ->
                for (i in 0 until 5) {
                    val ex = tx + (i - 2) * sp / 2; val ey = ty - abs(i - 2) * 10
                    add("face", floatArrayOf(x + (i - 2) * 8, y, x + (i - 2) * 14 + (ex - x) * .10f, y + 60, ex - (ex - x) * .25f, ey - 150, ex, ey), 3f, 46f, .85f + .07f * i)
                }
            }
            // Windscreen: along the top of the dashboard, rising on the glass and opening out
            for (i in 0 until 12) {
                val x = 690f + i * 100; val dx = (x - 1240) * .34f; val y = 392 + abs(x - 1240) * .012f
                add("screen", floatArrayOf(x, y, x + dx * .12f, y - 90, x + dx * .65f, y - 190, x + dx, y - 300 - ((i * 7) % 3) * 18), 5f, 58f, .8f + .05f * (i % 4))
            }
            // Feet: under the dashboard, down into both footwells
            listOf(640f to 726f, 1500f to 706f).forEach { (x0, y0) ->
                for (i in 0 until 5) {
                    val x = x0 + i * 86; val dx = (i - 2) * 34f
                    add("feet", floatArrayOf(x, y0, x + dx * .2f, y0 + 50, x + dx * .8f, y0 + 120, x + dx, y0 + 196), 5f, 50f, .8f + .06f * i)
                }
            }
        }
    }

    private fun comet(d: Float) = if (d < .42f) (1 - d / .42f) * (1 - d / .42f) else 0f

    // ── Drawn off the main thread (26/11: 9 frames a second when drawn in the page, the head unit rebuilt ~50 new
    // gradients each frame): a picture at [RES] of the view's size, two buffers, laid on the page in one go ──
    private var worker: android.os.HandlerThread? = null
    private var handler: android.os.Handler? = null
    private var session: Session? = null
    /** Two streams of frames never draw in the same picture (the view taken off and put back at once). */
    private val renderLock = Any()
    private val buffers = arrayOfNulls<android.graphics.Bitmap>(2)
    private val canvases = arrayOfNulls<Canvas>(2)
    @Volatile private var front: android.graphics.Bitmap? = null
    /** Hidden (another page of the cockpit over it) or its screen left: nothing is drawn. */
    @Volatile private var inSight = false
    private val layPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = android.graphics.Rect()

    /** The frames of one stay on the screen: over for good once [active] is false. */
    private inner class Session(private val h: android.os.Handler) : Runnable {
        @Volatile var active = true
        override fun run() {
            if (!active || !inSight) return
            val t0 = android.os.SystemClock.uptimeMillis()
            synchronized(renderLock) {
                if (!active) return
                val w = (width * RES).toInt(); val ht = (height * RES).toInt()
                if (power > 0f && w > 0 && ht > 0) {
                    val i = if (front === buffers[0]) 1 else 0
                    var b = buffers[i]
                    var c = canvases[i]
                    if (b == null || b.width != w || b.height != ht || c == null) {
                        b = android.graphics.Bitmap.createBitmap(w, ht, android.graphics.Bitmap.Config.ARGB_8888)
                        c = Canvas(b)
                        buffers[i] = b
                        canvases[i] = c
                    }
                    b.eraseColor(0)
                    render(c, w, ht)
                    front = b
                    postInvalidate()
                } else if (front != null) { front = null; postInvalidate() }
            }
            if (active) h.postDelayed(this, (40L - (android.os.SystemClock.uptimeMillis() - t0)).coerceAtLeast(5L))
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        val thread = android.os.HandlerThread("airflow").also { it.start() }
        val h = android.os.Handler(thread.looper)
        val s = Session(h)
        worker = thread; handler = h; session = s
        if (inSight) h.post(s)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        inSight = isVisible
        val s = session ?: return
        handler?.removeCallbacks(s)
        if (isVisible) handler?.post(s)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        session?.let { s -> s.active = false; handler?.removeCallbacks(s) }
        session = null
        worker?.quitSafely(); worker = null; handler = null
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = front ?: return
        // Night: added to the picture as the streams were; day: laid over it
        layPaint.xfermode = if (day) null else addXfer
        dst.set(0, 0, width, height)
        canvas.drawBitmap(b, null, dst, layPaint)
    }

    /** One frame of the streams, in a [w] × [h] picture. */
    private fun render(canvas: Canvas, w: Int, h: Int) {
        if (power <= 0f || w == 0) return
        val n0 = System.nanoTime()
        val t = (android.os.SystemClock.uptimeMillis() - start) / 1000f
        canvas.save()
        canvas.scale(w / CW, h / CH)
        if (rhd) { canvas.scale(-1f, 1f, CW / 2, 0f) }
        val c = if (subtle) when (tone) {
            app.mg4dash.climate.AirTone.HEAT -> if (day) 0xFFD0661C.toInt() else 0xFFFFB066.toInt()
            app.mg4dash.climate.AirTone.COOL -> if (day) 0xFF0E7FB8.toInt() else 0xFF74CBFF.toInt()
            else -> colour(tone, day)
        } else colour(tone, day)
        val r = android.graphics.Color.red(c); val g = android.graphics.Color.green(c); val b = android.graphics.Color.blue(c)
        val sp = .14f + .42f * power
        for (zi in 0 until 3) {
            val k = when (zi) { 0 -> if (screen) "screen" else continue; 1 -> if (face) "face" else continue; else -> if (feet) "feet" else continue }
            val boost = if (k == "screen") (if (defrost) 1.5f else 1.15f) else 1f
            val a0 = (.3f + .7f * power) * boost
            val glowMap = if (heroDash) HERO_GLOW else GLOW
            for (gl in glowMap.getValue(k)) {
                val cx = gl[0] * K; val cy = gl[1] * K + OY; val rr = gl[2] * K * (1 + .25f * power)
                fill.shader = RadialGradient(cx, cy, rr, argb(min(1f, .42f * a0), r, g, b), argb(0f, r, g, b), Shader.TileMode.CLAMP)
                canvas.drawRect(cx - rr, cy - rr, cx + rr, cy + rr, fill)
            }
            for (l in lines.getValue(k)) {
                val h = (t * sp * l.v + l.ph) % 1f
                val cols = colsBuf; val whites = whitesBuf; val pos = posBuf
                for (i in 0..N) {
                    val u = i / N.toFloat(); val e = min(1f, u / .1f) * (1 - u).pow(1.15f)
                    val d1 = (((h - u) % 1f) + 1f) % 1f; val d2 = (((h + .5f - u) % 1f) + 1f) % 1f
                    val c = comet(d1) + comet(d2)
                    cols[i] = argb(min(1f, e * a0 * (if (subtle) .30f + .60f * c else .10f + .5f * c)), r, g, b); whites[i] = argb(min(1f, e * a0 * (.05f + .5f * c)), 255, 255, 255); pos[i] = u
                }
                fill.shader = LinearGradient(l.ax, l.ay, l.bx, l.by, cols, pos, Shader.TileMode.CLAMP)
                canvas.drawPath(l.path, fill)
                stroke.shader = LinearGradient(l.ax, l.ay, l.bx, l.by, whites, pos, Shader.TileMode.CLAMP)
                canvas.drawPath(l.core, stroke)
            }
        }
        if (heroDash) {
            // Punch out the MG4 squircle steering wheel (rim, spokes, hub) and floating center tablet
            // so airflow & vent glow always pass cleanly behind them
            val wx = 566f * K; val wy = 452f * K + OY
            val rx = 282f * K; val ry = 250f * K
            canvas.drawRoundRect(wx - rx, wy - ry, wx + rx, wy + ry, 198f * K, 198f * K, clearRim)
            canvas.drawRoundRect(wx - 120f * K, wy - 76f * K, wx + 120f * K, wy + 102f * K, 52f * K, 52f * K, clearFill)
            canvas.drawRoundRect(wx - 260f * K, wy - 38f * K, wx + 260f * K, wy + 38f * K, 26f * K, 26f * K, clearFill)
            // Center infotainment screen
            canvas.drawRoundRect(988f * K, 214f * K + OY, 1422f * K, 405f * K + OY, 18f * K, 18f * K, clearFill)
        }
        canvas.restore()
        // Timing in the log every 30 s (to follow the page's cost on the car)
        drawNs += System.nanoTime() - n0; frames++
        val now = android.os.SystemClock.uptimeMillis()
        if (since == 0L) since = now
        if (now - since > 30_000) { app.mg4dash.system.Log.i("Perf", "airflow ${drawNs / frames / 1000} µs a frame (drawn apart at ${(RES * 100).toInt()} %), ${frames * 1000 / (now - since)} fps"); drawNs = 0; frames = 0; since = now }
    }

    private fun argb(a: Float, r: Int, g: Int, b: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (r shl 16) or (g shl 8) or b

    companion object {
        private val HERO_GLOW = mapOf(
            "face" to listOf(
                floatArrayOf(210f, 445f, 95f),
                floatArrayOf(1020f, 445f, 110f),
                floatArrayOf(1380f, 445f, 110f),
                floatArrayOf(2080f, 445f, 110f),
            ),
            "screen" to listOf(
                floatArrayOf(760f, 184f, 70f),
                floatArrayOf(1060f, 180f, 74f),
                floatArrayOf(1360f, 180f, 74f),
                floatArrayOf(1660f, 184f, 70f),
            ),
            "feet" to listOf(
                floatArrayOf(690f, 780f, 92f),
                floatArrayOf(1710f, 780f, 92f),
            ),
        )
        /** The streams' colour for [tone]: orange, blue, or neutral (#34: a bluish white, grey in the day). Also the tags'. */
        fun colour(tone: app.mg4dash.climate.AirTone, day: Boolean): Int = when (tone) {
            app.mg4dash.climate.AirTone.NEUTRAL -> if (day) android.graphics.Color.rgb(118, 130, 146) else android.graphics.Color.rgb(214, 228, 244)
            else -> colour(tone == app.mg4dash.climate.AirTone.HEAT, day)
        }

        /** The streams' colour: orange heats, blue cools; deeper in the day. Also the seats' (29/11). */
        fun colour(heat: Boolean, day: Boolean): Int = when {
            day && heat -> android.graphics.Color.rgb(240, 96, 0)
            day -> android.graphics.Color.rgb(0, 128, 230)
            heat -> android.graphics.Color.rgb(255, 140, 36)
            else -> android.graphics.Color.rgb(36, 200, 255)
        }
        const val CW = 1808f
        const val CH = 644f
        const val K = 1808f / 2400f
        const val OY = -20f
        private const val N = 12
        /** The streams' picture against the view's size (three quarters: the thin bright cores stay as sharp as at full size, checked 26/11). */
        @JvmField var RES = .75f
        private val GLOW = mapOf(
            "face" to listOf(floatArrayOf(452f, 612f, 64f), floatArrayOf(1135f, 622f, 54f), floatArrayOf(1300f, 622f, 54f), floatArrayOf(1930f, 632f, 64f)),
            "screen" to listOf(floatArrayOf(760f, 392f, 100f), floatArrayOf(1000f, 388f, 100f), floatArrayOf(1240f, 386f, 100f), floatArrayOf(1480f, 388f, 100f), floatArrayOf(1720f, 392f, 100f)),
            "feet" to listOf(floatArrayOf(812f, 736f, 120f), floatArrayOf(1672f, 716f, 120f)),
        )
    }
}
