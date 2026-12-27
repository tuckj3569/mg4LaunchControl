package app.mg4dash.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import kotlin.math.abs

/**
 * What [DriftPowerGaugeView] draws with: glowing strokes and the needle. No blur filter, so that it is quick.
 */
object DriftGaugeEffects {

    /** What arcs and needles are drawn with, made once for each thread that draws: the page's on the main one, the 7" cluster's on its own. */
    private class Tools {
        val fillP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val path = Path()
        val path2 = Path()
    }
    private val tools = object : ThreadLocal<Tools>() { override fun initialValue() = Tools() }

    // ─────────────────────────────────────────────────────────────────────────
    // Multi-Pass Additive-Feel Neon Bloom Helpers (Robolectric-Safe)
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws a crisp arc, wrapped in 3 layered translucent halo strokes as strong as [bloomStrength]; 0: none.
     */
    fun drawBloomArc(
        canvas: Canvas,
        oval: RectF,
        startAngle: Float,
        sweepAngle: Float,
        strokeWidth: Float,
        color: Int,
        bloomStrength: Float = 0f,
        strokeCap: Paint.Cap = Paint.Cap.BUTT,
    ) {
        if (abs(sweepAngle) < 0.05f || strokeWidth <= 0f) return
        val strokeP = tools.get()!!.strokeP
        strokeP.strokeCap = strokeCap
        val bloomMult = bloomStrength.coerceIn(0f, 1.5f) * 0.45f
        if (bloomMult > 0.04f) {
            // Outer soft haze
            strokeP.strokeWidth = strokeWidth * (2.65f + bloomMult * 0.35f)
            strokeP.color = ColorUtils.setAlphaComponent(color, (26f * bloomMult).toInt().coerceIn(0, 75))
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)

            // Mid neon halo
            strokeP.strokeWidth = strokeWidth * (1.75f + bloomMult * 0.18f)
            strokeP.color = ColorUtils.setAlphaComponent(color, (56f * bloomMult).toInt().coerceIn(0, 125))
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)

            // Tight bright corona
            strokeP.strokeWidth = strokeWidth * 1.24f
            strokeP.color = ColorUtils.setAlphaComponent(color, (96f * bloomMult).toInt().coerceIn(0, 175))
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)
        }
        // Crisp primary arc core
        strokeP.strokeWidth = strokeWidth
        strokeP.color = color
        canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)

        // Inner hot specular filament for unmistakable arcade neon tube glow
        if (bloomMult > 0.55f && strokeWidth >= 2.2f) {
            strokeP.strokeWidth = (strokeWidth * 0.32f).coerceAtLeast(1f)
            strokeP.color = ColorUtils.setAlphaComponent(
                ColorUtils.blendARGB(color, Color.WHITE, 0.58f),
                (115f * (bloomMult - 0.3f)).toInt().coerceIn(0, 195),
            )
            canvas.drawArc(oval, startAngle, sweepAngle, false, strokeP)
        }
    }

    // ─────────────────────────────────────────────────────────────────────────
    // The arcade cockpit's needle
    // ─────────────────────────────────────────────────────────────────────────

    /**
     * Draws a rim-floating motorsport needle from [innerR] to [outerR] so the center digital
     * hero readout remains 100% unobstructed.
     */
    fun drawRimNeedle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        innerR: Float,
        outerR: Float,
        angleRad: Float,
        coreColor: Int,
        glowColor: Int,
        density: Float = 1f,
    ) {
        val d = density.coerceAtLeast(0.75f)
        val save = canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(Math.toDegrees(angleRad.toDouble()).toFloat())
        drawTwinArrow(canvas, innerR, outerR, (outerR - innerR).coerceAtLeast(4f), d, coreColor, glowColor, ColorUtils.blendARGB(coreColor, Color.WHITE, 0.55f))
        canvas.restoreToCount(save)
    }

    private fun drawTwinArrow(
        c: Canvas, startR: Float, endR: Float, len: Float, d: Float,
        coreColor: Int, glowColor: Int, hotCore: Int,
    ) {
        val tools = tools.get()!!
        val fillP = tools.fillP; val strokeP = tools.strokeP; val path = tools.path; val path2 = tools.path2
        val wingHalf = 6.4f * d
        val shaftHalf = 2.2f * d
        val headBack = endR - len * 0.42f
        val notchX = headBack + len * 0.14f

        // Forward-swept aggressive dart/chevron arrowhead
        path.reset()
        path.moveTo(endR + 2f * d, 0f)
        path.lineTo(headBack, -wingHalf)
        path.lineTo(notchX, -shaftHalf)
        path.lineTo(startR, -shaftHalf * 0.85f)
        path.lineTo(startR + len * 0.08f, 0f)
        path.lineTo(startR, shaftHalf * 0.85f)
        path.lineTo(notchX, shaftHalf)
        path.lineTo(headBack, wingHalf)
        path.close()

        // Glow halo
        strokeP.strokeJoin = Paint.Join.MITER
        strokeP.strokeWidth = 8.5f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 46)
        c.drawPath(path, strokeP)
        strokeP.strokeWidth = 4.0f * d
        strokeP.color = ColorUtils.setAlphaComponent(glowColor, 112)
        c.drawPath(path, strokeP)

        fillP.shader = null
        fillP.color = coreColor
        c.drawPath(path, fillP)

        // Inner rear stabilizer chevron (second arrow echo!)
        val tailFinX = startR + len * 0.24f
        path2.reset()
        path2.moveTo(tailFinX + 4f * d, 0f)
        path2.lineTo(tailFinX - 4f * d, -wingHalf * 0.72f)
        path2.lineTo(tailFinX - 1f * d, 0f)
        path2.lineTo(tailFinX - 4f * d, wingHalf * 0.72f)
        path2.close()
        fillP.color = ColorUtils.setAlphaComponent(hotCore, 200)
        c.drawPath(path2, fillP)

        // Glowing spine vein
        strokeP.strokeCap = Paint.Cap.ROUND
        strokeP.strokeWidth = 1.6f * d
        strokeP.color = hotCore
        c.drawLine(startR + len * 0.14f, 0f, endR + 0.5f * d, 0f, strokeP)

        fillP.color = Color.WHITE
        c.drawCircle(endR + 1.5f * d, 0f, 1.35f * d, fillP)
    }

    // ─────────────────────────────────────────────────────────────────────────
    // Deterministic Utils
    // ─────────────────────────────────────────────────────────────────────────

}
