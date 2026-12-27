package app.mg4dash.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.TextView
import app.mg4dash.R

/** MG4 Hero's surfaces: a tone of the theme's panel over the studio, no border. */
internal object HeroGlass {
    fun of(c: Context, radiusDp: Int = 28, alpha: Int = if (Themes.isLight(c)) 0xB8 else 0x80) = GradientDrawable().apply {
        setColor(Themes.color(c, R.color.panel) and 0x00FFFFFF or (alpha shl 24))
        cornerRadius = radiusDp * c.resources.displayMetrics.density
    }

    /** A button of Hero's: tonal, lit when [on]. */
    fun chip(kit: Kit, c: Context, label: String, sp: Float = 22f, onClick: () -> Unit): TextView = kit.text(label, sp).apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        setPadding(kit.dp(12), 0, kit.dp(12), 0)
        light(c, this, false)
        setOnClickListener { onClick() }
    }

    fun light(c: Context, v: TextView, on: Boolean) {
        v.isSelected = on
        v.background = GradientDrawable().apply {
            setColor(if (on) Themes.select(c) and 0x00FFFFFF or (0x55 shl 24) else Themes.color(c, R.color.text_value) and 0x00FFFFFF or (0x14 shl 24))
            cornerRadius = 18 * c.resources.displayMetrics.density
        }
    }
}
