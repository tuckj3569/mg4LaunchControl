package app.mg4dash.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.showroom.Car3dCamera
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * 3D-projected floating smoked-glass callouts pinned to world points on the 3D car ([Car3dCamera.shows]).
 * Tracks the car live via [app.mg4dash.showroom.Car3dView.onCamera], fades pins that turn away from the eye
 * (unless [Pin.urgent]), stays inside the car's stage zone, and nudges overlapping pills apart.
 */
internal class HeroPins(private val context: Context, private val stage: HeroStage) {
    private val d = context.resources.displayMetrics.density
    private val light = Themes.isLight(context)

    inner class Pin(
        val x: Float,
        val y: Float,
        val z: Float,
        /** Optional outward normal (car axes: x left, y up, z front): pins facing away hide unless [urgent]. */
        val normal: FloatArray? = null,
        /** Vertical screen offset in dp (negative = above anchor, positive = below). */
        val offsetYDp: Float = 0f,
        onClick: (() -> Unit)? = null,
    ) {
        val view: TextView = TextView(context).apply {
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(Themes.color(context, R.color.text_value))
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 2
            val hPad = (11 * d).toInt(); val vPad = (5 * d).toInt()
            setPadding(hPad, vPad, hPad, vPad)
            background = pill(null)
            visibility = View.GONE
            if (onClick != null) {
                isClickable = true; isFocusable = true
                setOnClickListener { onClick() }
            }
        }
        var shown = false
            private set
        var urgent = false
            private set
        private var lastText: String? = null
        private var lastAccent: Int? = null

        /** Updates text, visibility, optional accent colour, and urgency (always shown even on far side). */
        fun update(text: String?, accent: Int? = null, urgent: Boolean = false) {
            val wantShow = !text.isNullOrBlank()
            val changed = wantShow != shown || text != lastText || accent != lastAccent || urgent != this.urgent
            if (!changed) return
            shown = wantShow
            this.urgent = urgent
            lastText = text
            lastAccent = accent
            if (text != null && view.text.toString() != text) view.text = text
            view.setTextColor(accent ?: Themes.color(context, R.color.text_value))
            view.background = pill(accent)
            if (!wantShow) view.visibility = View.GONE
            stage.car3d.currentCamera?.let(::place)
        }
    }

    private val list = ArrayList<Pin>()

    init {
        stage.car3d.onCamera = ::place
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) stage.car3d.currentCamera?.let(::place)
        }
    }

    fun add(
        x: Float, y: Float, z: Float,
        normal: FloatArray? = null,
        offsetYDp: Float = 0f,
        onClick: (() -> Unit)? = null,
    ): Pin = Pin(x, y, z, normal, offsetYDp, onClick).also { p ->
        list += p
        stage.overlay.addView(p.view, FrameLayout.LayoutParams(-2, -2))
    }

    /** Re-projects every pin for [cam]. */
    fun place(cam: Car3dCamera) {
        if (stage.car3d.failed || stage.zoneWidth <= 0 || stage.height <= 0) {
            for (p in list) p.view.visibility = View.GONE
            return
        }
        val eye = cam.eye()
        val pad = 8 * d
        val minX = stage.zoneLeft + pad
        val maxX = stage.zoneLeft + stage.zoneWidth - pad
        val minY = stage.topRoom + pad
        val maxY = (stage.height - stage.bottomRoom - pad).coerceAtLeast(minY + 1f)
        val placed = ArrayList<Placed>(list.size)

        for (p in list) {
            if (!p.shown || !cam.ahead(p.x, p.y, p.z)) {
                p.view.visibility = View.GONE
                continue
            }
            var alpha = 1f
            p.normal?.let { n ->
                val vx = eye[0] - p.x; val vy = eye[1] - p.y; val vz = eye[2] - p.z
                val len = sqrt(vx * vx + vy * vy + vz * vz).coerceAtLeast(1e-4f)
                val dot = (n[0] * vx + n[1] * vy + n[2] * vz) / len
                if (!p.urgent && dot < -.12f) {
                    p.view.visibility = View.GONE
                    continue
                }
                alpha = if (p.urgent) 1f else ((dot + .12f) / .35f).coerceIn(.45f, 1f)
            }
            val (px, pyRaw) = cam.shows(p.x, p.y, p.z)
            val py = pyRaw + p.offsetYDp * d
            if (p.view.measuredWidth == 0) {
                p.view.measure(
                    View.MeasureSpec.makeMeasureSpec(stage.zoneWidth, View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(stage.height, View.MeasureSpec.AT_MOST),
                )
            }
            val w = (if (p.view.width > 0) p.view.width else p.view.measuredWidth).toFloat()
            val h = (if (p.view.height > 0) p.view.height else p.view.measuredHeight).toFloat()
            // Hide if anchor fell well outside the car's viewport zone
            if (px < minX - w * .5f || px > maxX + w * .5f || py < minY - h * .5f || py > maxY + h * .5f) {
                p.view.visibility = View.GONE
                continue
            }
            val left = (px - w / 2f).coerceIn(minX, (maxX - w).coerceAtLeast(minX))
            val top = (py - h / 2f).coerceIn(minY, (maxY - h).coerceAtLeast(minY))
            placed += Placed(p, left, top, w, h, alpha)
        }

        // Gentle vertical de-overlap for nearby pins
        val gap = 4 * d
        placed.sortBy { it.top }
        for (i in 1 until placed.size) {
            val cur = placed[i]
            for (j in 0 until i) {
                val prev = placed[j]
                val overlapX = cur.left < prev.left + prev.w + gap && prev.left < cur.left + cur.w + gap
                if (overlapX && cur.top < prev.top + prev.h + gap) {
                    cur.top = (prev.top + prev.h + gap).coerceAtMost((maxY - cur.h).coerceAtLeast(minY))
                }
            }
        }

        for (item in placed) {
            val v = item.pin.view
            if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
            if (abs(v.translationX - item.left) > .5f) v.translationX = item.left
            if (abs(v.translationY - item.top) > .5f) v.translationY = item.top
            if (abs(v.alpha - item.alpha) > .02f) v.alpha = item.alpha
        }
    }

    private class Placed(val pin: Pin, val left: Float, var top: Float, val w: Float, val h: Float, val alpha: Float)

    private fun pill(accent: Int?) = GradientDrawable().apply {
        cornerRadius = 12 * d
        if (accent != null) {
            setColor(if (light) 0xF2FFFFFF.toInt() else 0xE210161D.toInt())
            setStroke(maxOf(2, (1.5f * d).toInt()), (accent and 0x00FFFFFF) or (0xE6 shl 24))
        } else {
            setColor(if (light) 0xEBFFFFFF.toInt() else 0xDC121820.toInt())
            setStroke(maxOf(1, d.toInt()), if (light) 0x33101820 else 0x24FFFFFF)
        }
    }
}
