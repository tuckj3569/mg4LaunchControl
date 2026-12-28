package app.mg4dash.showroom

import app.mg4dash.R
import kotlin.math.pow

/**
 * A paint of the car: an MG colour, or a fun one ([fun_]). [hex] is its sample; [linear] the colour the 3D car is lit with, in
 * linear light (may go above 1); [swatch] the reflections shown in the sample of a metal one, or the colours of a [pattern].
 */
class CarPaint(
    val id: String, private val name: String, val hex: Int, val finish: Finish, val xpowerOnly: Boolean = false,
    val fun_: Boolean = false, val nameRes: Int = 0, linear: FloatArray? = null, val swatch: IntArray? = null, val pattern: Pattern = Pattern.NONE,
) {
    enum class Finish { SOLID, METAL, CHROME, SATIN }

    /** Several colours over the car, worked out where it is drawn (Car3dScene's PATTERN, by their place here). */
    enum class Pattern { NONE, RAINBOW, CHAMELEON, GALAXY, SUNSET, CANDY, CARBON, MIAMI }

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
        /** [hex] of a pattern: its main colour, on the floor under the car. */
        val FUN = listOf(
            CarPaint("gold", "", 0xE2A520, Finish.CHROME, fun_ = true, nameRes = R.string.sr_p_gold, linear = floatArrayOf(1f, .70f, .26f), swatch = intArrayOf(0xFFF1B0, 0xE2A520, 0x8A5A0A, 0xF6CF5A)),
            CarPaint("chrome", "", 0xB0B8C2, Finish.CHROME, fun_ = true, nameRes = R.string.sr_p_chrome, linear = floatArrayOf(.93f, .94f, .96f), swatch = intArrayOf(0xFFFFFF, 0x9AA3AE, 0x3B424C, 0xE4E8EE)),
            CarPaint("rainbow", "", 0xFF2A2A, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_rainbow, pattern = Pattern.RAINBOW, swatch = intArrayOf(0xFF2A2A, 0xFFA400, 0xF7EE2A, 0x22C84A, 0x1E8CFF, 0x8A35F0)),
            CarPaint("cameleon", "", 0x1C6BFF, Finish.METAL, fun_ = true, nameRes = R.string.sr_p_chameleon, pattern = Pattern.CHAMELEON, swatch = intArrayOf(0x12C7A8, 0x1C6BFF, 0x7A2BE0, 0xD03AA0, 0x1C6BFF)),
            CarPaint("galaxy", "", 0x3B1470, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_galaxy, pattern = Pattern.GALAXY, swatch = intArrayOf(0x10103A, 0x5A22A8, 0xC23FA6, 0x1B2A78, 0x3B1470)),
            CarPaint("sunset", "", 0xE8304A, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_sunset, pattern = Pattern.SUNSET, swatch = intArrayOf(0x6A1F9A, 0xE8304A, 0xFFB020, 0xFF6A2A)),
            CarPaint("candy", "", 0xC77DFF, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_candy, pattern = Pattern.CANDY, swatch = intArrayOf(0xFF9AD0, 0xFFE3F2, 0x8FD0FF, 0xC9B0FF)),
            CarPaint("carbon", "", 0x16181B, Finish.SOLID, fun_ = true, nameRes = R.string.sr_p_carbon, pattern = Pattern.CARBON, swatch = intArrayOf(0x0C0D0F, 0x3E4349, 0x17191C, 0x565C64, 0x101113)),
            CarPaint("miami", "Miami", 0x14C8C0, Finish.SOLID, fun_ = true, pattern = Pattern.MIAMI, swatch = intArrayOf(0x12D6CC, 0x58A8F0, 0xFF3FA4, 0xFF7AB8)),
            CarPaint("pink", "Hot Pink", 0xFF2E93, Finish.SOLID, fun_ = true, linear = floatArrayOf(1.7f, .05f, .52f)),
            CarPaint("lime", "Acid Lime", 0x9BE800, Finish.SOLID, fun_ = true, linear = floatArrayOf(.55f, 1.5f, 0f)),
            CarPaint("purple", "Electric Purple", 0x7A1FE0, Finish.METAL, fun_ = true, linear = floatArrayOf(.32f, .03f, 1.25f)),
        )
        val ALL get() = OFFICIAL + FUN

        fun byId(id: String?) = ALL.firstOrNull { it.id == id } ?: OFFICIAL[4]
    }
}
