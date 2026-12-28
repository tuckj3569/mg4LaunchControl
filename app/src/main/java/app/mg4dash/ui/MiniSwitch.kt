package app.mg4dash.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/** A small on / off switch, drawn. */
class MiniSwitch(context: Context, private val onColor: Int, private val offColor: Int) : View(context) {
    var on = false
        set(v) { if (field != v) { field = v; invalidate() } }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat(); val w = width.toFloat()
        p.color = if (on) onColor else offColor
        canvas.drawRoundRect(RectF(0f, 0f, w, h), h / 2, h / 2, p)
        p.color = 0xFFFFFFFF.toInt()
        val r = h / 2 - h * .14f
        canvas.drawCircle(if (on) w - h / 2 else h / 2, h / 2, r, p)
    }
}
