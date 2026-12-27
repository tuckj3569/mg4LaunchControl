package app.mg4dash.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView

/** The 3D Vehicle page's surfaces: smoked glass with a thin light edge, over its dark studio. */
internal object HeroGlass {
    /** A button waiting for its second touch. */
    const val ASK = 0xFFFFB454.toInt()
    const val LINE = 0x24FFFFFF
    private const val GLASS = 0xC41B2229.toInt()
    private const val TILE = 0x14FFFFFF

    private fun shape(c: Context, colour: Int, radiusDp: Int, line: Int) = GradientDrawable().apply {
        val d = c.resources.displayMetrics.density
        setColor(colour); cornerRadius = radiusDp * d
        setStroke(maxOf(1, d.toInt()), line)
    }

    fun of(c: Context, radiusDp: Int = 20) = shape(c, GLASS, radiusDp, LINE)

    fun tile(c: Context, asking: Boolean) = shape(c, if (asking) ASK and 0xFFFFFF or (0x26 shl 24) else TILE, 14, if (asking) ASK else LINE)

    /** A button with a word: lit when chosen. */
    fun chip(kit: Kit, c: Context, label: String, sp: Float = 22f, onClick: () -> Unit): TextView = kit.text(label, sp).apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        setPadding(kit.dp(6), 0, kit.dp(6), 0)
        light(c, this, false)
        setOnClickListener { onClick() }
    }

    fun light(c: Context, v: TextView, on: Boolean) {
        v.isSelected = on
        v.background = if (on) shape(c, Themes.select(c) and 0xFFFFFF or (0x66 shl 24), 14, Themes.select(c)) else tile(c, false)
    }
}
