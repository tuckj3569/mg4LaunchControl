package app.mg4dash.showroom

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.mg4dash.R
import app.mg4dash.ui.Better
import app.mg4dash.ui.FitText
import app.mg4dash.ui.Kit
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Windows

/**
 * "Colours and style", opened by a long press on the car: a panel at the right, the 3D car itself still seen beside it and painted at
 * once with each choice. A touch beside the panel closes it.
 */
object StyleWindow {
    /** [open]: the window is there, [ROOM] of the screen's right taken; false once it closes. */
    fun show(a: Activity, look: CarLook, open: (Boolean) -> Unit = {}, changed: () -> Unit) {
        val k = Kit(a)
        lateinit var dialog: android.app.Dialog
        val name = Better.text(a, "", 20f, Better.SUB)
        val content = k.column()
        lateinit var render: () -> Unit
        fun pick(choice: () -> Unit) { choice(); render(); changed() }

        val panel = k.column().apply {
            background = Better.shape(a, Color.BLACK or Better.CARD, 24)
            setPadding(k.dp(22), k.dp(16), k.dp(22), k.dp(16))
            isClickable = true
            addView(k.row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(Better.text(a, a.getString(R.string.sr_style_title), 25f, medium = true).apply { FitText.apply(this, 25f, 20f) }, k.lp(0, -2, 1f))
                addView(Rows.closeButton(a) { dialog.dismiss() })
            }, k.lp(-1, -2))
            addView(name, k.lp(-1, -2, t = 4))
            addView(ScrollView(a).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; addView(content) }, k.lp(-1, 0, 1f, t = 12))
            addView(option(a, k, a.getString(R.string.sr_random), false) { pick { look.random() } }, k.lp(-1, k.dp(56), t = 12))
        }

        render = {
            name.text = look.name(a)
            content.removeAllViews()
            fun title(res: Int, top: Int) = content.addView(Better.text(a, a.getString(res), 20f, Better.SUB, medium = true), k.lp(-1, -2, t = top, b = 8))
            title(R.string.better_wheels, 0)
            CarLook.Wheel.values().toList().chunked(2).forEachIndexed { r, pair ->
                content.addView(k.row().apply {
                    pair.forEachIndexed { i, w ->
                        addView(option(a, k, a.getString(w.nameRes) + "\n" + a.getString(w.about), look.wheel == w) { pick { look.wheel = w } }, k.lp(0, k.dp(76), 1f, l = 8 * i))
                    }
                }, k.lp(-1, -2, t = if (r > 0) 8 else 0))
            }
            title(R.string.better_spoiler, 18)
            content.addView(k.row().apply {
                for (on in listOf(true, false)) addView(option(a, k, a.getString(if (on) R.string.better_spoiler_on else R.string.better_spoiler_off), look.spoiler == on) { pick { look.spoiler = on } },
                    k.lp(0, k.dp(56), 1f, l = if (on) 0 else 8))
            }, k.lp(-1, -2))
            title(R.string.sr_roof, 18)
            content.addView(k.row().apply {
                for (black in listOf(false, true)) addView(option(a, k, a.getString(if (black) R.string.sr_roof_black else R.string.sr_roof_body), look.roof == black) { pick { look.roof = black } },
                    k.lp(0, k.dp(56), 1f, l = if (black) 8 else 0))
            }, k.lp(-1, -2))
            for ((heading, paints) in listOf(R.string.sr_mg4_colours to CarPaint.OFFICIAL, R.string.sr_fun_colours to CarPaint.FUN)) {
                title(heading, 18)
                paints.chunked(2).forEachIndexed { r, pair ->
                    content.addView(k.row().apply {
                        pair.forEachIndexed { i, p -> addView(sample(a, k, p, look.paint.id == p.id) { pick { look.paint = p } }, k.lp(0, k.dp(68), 1f, l = 8 * i)) }
                    }, k.lp(-1, -2, t = if (r > 0) 8 else 0))
                }
            }
        }
        render()

        val root = FrameLayout(a).apply {
            setOnClickListener { dialog.dismiss() }
            addView(panel, FrameLayout.LayoutParams(k.dp(WIDTH), -1, Gravity.END).apply { val m = k.dp(16); setMargins(m, m, m, m) })
        }
        dialog = Windows.fullscreen(a, root, prepare = {
            // Nothing over the car but the panel
            it.window?.run { setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND); setLayout(-1, -1) }
        })
        dialog.setOnDismissListener { open(false) }
        open(true)
    }

    private fun plate(a: Activity, on: Boolean) = Better.shape(a, if (on) Better.faded(Better.BLUE, 0x55) else Better.TILE, 14, if (on) Better.BLUE else Better.EDGE, if (on) 2f else 1f)

    private fun option(a: Activity, k: Kit, title: String, on: Boolean, onClick: () -> Unit): TextView = Better.text(a, title, 20f, medium = true).apply {
        gravity = Gravity.CENTER; background = plate(a, on); isSelected = on
        setPadding(k.dp(10), 0, k.dp(10), 0); FitText.apply(this, 20f, 15f, lines = 2)
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }
    }

    private fun sample(a: Activity, k: Kit, p: CarPaint, on: Boolean, onClick: () -> Unit): LinearLayout = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL; background = plate(a, on); isSelected = on
        setPadding(k.dp(10), 0, k.dp(8), 0)
        addView(Swatch(a, p), k.lp(k.dp(44), k.dp(44), r = 10))
        val words = p.label(a) + if (p.finish == CarPaint.Finish.SATIN) " · ${a.getString(R.string.sr_satin)}" else ""
        addView(Better.text(a, words, 20f).apply { FitText.apply(this, 20f, 15f, lines = 2) }, k.lp(0, -2, 1f))
        isClickable = true; isFocusable = true; contentDescription = words; setOnClickListener { onClick() }
    }

    /** A round paint sample, lit from the top left. */
    private class Swatch(a: Activity, private val p: CarPaint) : View(a) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val r = width / 2f; val solid = Color.BLACK or p.hex
            val metal = p.swatch
            paint.shader = if (metal != null) SweepGradient(r, r, (metal + metal[0]).map { Color.BLACK or it }.toIntArray(), null)
                else RadialGradient(r, r * .9f, r, solid, androidx.core.graphics.ColorUtils.blendARGB(solid, Color.BLACK, .55f), Shader.TileMode.CLAMP)
            c.drawCircle(r, r, r, paint)
            val gloss = if (p.finish == CarPaint.Finish.SATIN) 0x29FFFFFF else 0x99FFFFFF.toInt()
            paint.shader = RadialGradient(r * .64f, r * .52f, r * .6f, gloss, 0x00FFFFFF, Shader.TileMode.CLAMP)
            c.drawCircle(r, r, r, paint)
        }
    }

    private const val WIDTH = 500
    /** Dp at the right of the screen under the window, its margins with it. */
    internal const val ROOM = WIDTH + 32
}
