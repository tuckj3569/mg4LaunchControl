package app.mg4dash.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView

/** The 3D pages' surfaces: smoked glass with a thin light edge, over its dark studio. */
internal object HeroGlass {
    /** A button waiting for its second touch. */
    private const val ASK = 0xFFFFB454.toInt()
    private const val ASK_LIGHT = 0xFFA85200.toInt()
    private const val LINE = 0x24FFFFFF
    private const val LINE_LIGHT = 0x1F101820
    private const val GLASS = 0xC41B2229.toInt()
    private const val TILE = 0x14FFFFFF
    private const val TILE_LIGHT = 0x0F101820

    private fun shape(c: Context, colour: Int, radiusDp: Int, line: Int) = GradientDrawable().apply {
        val d = c.resources.displayMetrics.density
        setColor(colour); cornerRadius = radiusDp * d
        setStroke(maxOf(1, d.toInt()), line)
    }

    fun of(c: Context, radiusDp: Int = 20) = shape(c, GLASS, radiusDp, LINE)

    /** On a light screen, or in a window over one, a grey tint in place of the light one. */
    fun tile(c: Context, asking: Boolean): GradientDrawable {
        val light = Themes.isLight(c); val ask = if (light) ASK_LIGHT else ASK
        return shape(c, if (asking) ask and 0xFFFFFF or (0x26 shl 24) else if (light) TILE_LIGHT else TILE, 14, if (asking) ask else if (light) LINE_LIGHT else LINE)
    }

    /** A button with a word: lit when chosen. */
    fun chip(kit: Kit, c: Context, label: String, sp: Float = 22f, onClick: () -> Unit): TextView = kit.text(label, sp).apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        setPadding(kit.dp(6), 0, kit.dp(6), 0)
        light(c, this, false)
        setOnClickListener { onClick() }
    }

    /** The glass tiles' look on the app's own buttons, their chosen and out of reach states included. */
    fun dress(root: android.view.View) {
        if (root is android.view.ViewGroup) for (i in 0 until root.childCount) dress(root.getChildAt(i))
        val was = root.background ?: return
        if (was !is android.graphics.drawable.StateListDrawable) return
        val c = root.context
        root.background = android.graphics.drawable.StateListDrawable().apply {
            val s = android.R.attr.state_selected; val on = android.R.attr.state_enabled
            addState(intArrayOf(-on), shape(c, 0x08FFFFFF, 14, 0x12FFFFFF))
            addState(intArrayOf(s), shape(c, Themes.select(c) and 0xFFFFFF or (0x66 shl 24), 14, Themes.select(c)))
            addState(intArrayOf(android.R.attr.state_pressed), shape(c, 0x33FFFFFF, 14, LINE))
            addState(intArrayOf(), tile(c, false))
        }
        if (root is TextView) root.setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(0x66FFFFFF, Themes.color(c, app.mg4dash.R.color.text_value))))
    }

    fun light(c: Context, v: TextView, on: Boolean) {
        v.isSelected = on
        v.background = if (on) shape(c, Themes.select(c) and 0xFFFFFF or (0x66 shl 24), 14, Themes.select(c)) else tile(c, false)
    }
}
