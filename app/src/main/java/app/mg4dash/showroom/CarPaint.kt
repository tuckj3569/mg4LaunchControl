package app.mg4dash.showroom

import app.mg4dash.R
import kotlin.math.pow

/**
 * A paint of the car: an MG colour, or a fun one ([fun_]). [hex] is its sample; [linear] the colour the 3D car is lit with, in
 * linear light (may go above 1); [swatch] the reflections shown in the sample of a metal one.
 */
class CarPaint(
    val id: String, private val name: String, val hex: Int, val finish: Finish, val xpowerOnly: Boolean = false,
    val fun_: Boolean = false, val nameRes: Int = 0, linear: FloatArray? = null, val swatch: IntArray? = null,
) {
    enum class Finish { SOLID, METAL, CHROME, SATIN }

    val linear = linear ?: floatArrayOf(light(hex shr 16), light(hex shr 8), light(hex))

    fun label(c: android.content.Context) = if (nameRes != 0) c.getString(nameRes) else name

    companion object {
        /** A channel (its low eight bits) in linear light. */
        private fun light(v: Int): Float { val c = (v and 0xFF) / 255f; return if (c <= .04045f) c / 12.92f else ((c + .055f) / 1.055f).pow(2.4f) }

        // the owner 08/12, with photos of real cars: Brighton Blue and Fizzy Orange are solid, glossy, not metallic at all, the
        // orange a yellower, purer orange; Hunter Green metallic but matt. The orange's and the blue's [linear] is fitted so
        // that the front door matches the photos' (orange 215,88,2; blue 1,135,209): above 1 where the light is dimmer than the sun's.
        val OFFICIAL = listOf(
            CarPaint("white", "Dover White", 0xE9EBEA, Finish.SOLID),
            CarPaint("black", "Pebble Black", 0x101114, Finish.METAL),
            CarPaint("silver", "Medal Silver", 0xB9BDC2, Finish.METAL),
            CarPaint("grey", "Andes Grey", 0x5A6069, Finish.METAL),
            CarPaint("blue", "Brighton Blue", 0x0096D8, Finish.SOLID, linear = floatArrayOf(0f, .751f, 1.892f)),
            CarPaint("red", "Diamond Red", 0xB40C12, Finish.METAL),
            CarPaint("orange", "Fizzy Orange", 0xF57C00, Finish.SOLID, linear = floatArrayOf(2.096f, .291f, 0f)),
            CarPaint("green", "Hunter Green", 0x7C9277, Finish.SATIN, xpowerOnly = true),
        )
        /** The 3D car wears one colour: those that were patterns on the flat pictures are the main colour of theirs, and so are their samples. */
        val FUN = listOf(
            CarPaint("gold", "", 0xE2A520, Finish.CHROME, fun_ = true, nameRes = R.string.sr_p_gold, linear = floatArrayOf(1f, .70f, .26f), swatch = intArrayOf(0xFFF1B0, 0xE2A520, 0x8A5A0A, 0xF6CF5A)),
            CarPaint("chrome", "", 0xB0B8C2, Finish.CHROME, fun_ = true, nameRes = R.string.sr_p_chrome, linear = floatArrayOf(.93f, .94f, .96f), swatch = intArrayOf(0xFFFFFF, 0x9AA3AE, 0x3B424C, 0xE4E8EE)),
            CarPaint("rainbow", "", 0xFF2A2A, Finish.METAL, fun_ = true, nameRes = R.string.sr_p_rainbow),
            CarPaint("cameleon", "", 0x1C6BFF, Finish.METAL, fun_ = true, nameRes = R.string.sr_p_chameleon),
            CarPaint("galaxy", "", 0x3B1470, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_galaxy),
            CarPaint("sunset", "", 0xE8304A, Finish.METAL, fun_ = true, nameRes = R.string.sr_p_sunset),
            CarPaint("candy", "", 0xC77DFF, Finish.METAL, fun_ = true, nameRes = R.string.sr_p_candy),
            CarPaint("carbon", "", 0x16181B, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_carbon),
        )
        val ALL get() = OFFICIAL + FUN

        fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: OFFICIAL[4]
    }
}
