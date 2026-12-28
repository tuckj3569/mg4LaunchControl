package app.mg4dash.showroom

import android.content.Context
import app.mg4dash.R

/** The driver's car as it is drawn: its paint, roof, wheels and spoiler, chosen in "Colours and style" (long press on the car). */
class CarLook(context: Context) {
    /** MG's own wheels for the MG4; [id]: the 3D car's parts of that name (scripts/car3d_styles.py). */
    enum class Wheel(val id: String, val nameRes: Int, val about: Int) {
        STEEL16("steel16", R.string.better_wh_steel, R.string.better_wh_steel_about), AERO17("aero17", R.string.better_wh_aero, R.string.better_wh_aero_about),
        LUX18("lux18", R.string.better_wh_lux, R.string.better_wh_lux_about), XP18("xp18", R.string.better_wh_xp, R.string.better_wh_xp_about),
    }

    private val sp = context.getSharedPreferences("car_look", Context.MODE_PRIVATE)

    var paint: CarPaint
        get() = CarPaint.byId(sp.getString("paint", null))
        set(v) = sp.edit().putString("paint", v.id).apply()

    /** A black roof. */
    var roof: Boolean
        get() = sp.getBoolean("roof", false)
        set(v) = sp.edit().putBoolean("roof", v).apply()

    var wheel: Wheel
        get() = sp.getString("wheel", null).let { id -> Wheel.values().firstOrNull { it.id == id } } ?: Wheel.XP18
        set(v) = sp.edit().putString("wheel", v.id).apply()

    /** The double spoiler at the end of the roof. */
    var spoiler: Boolean
        get() = sp.getBoolean("spoiler", true)
        set(v) = sp.edit().putBoolean("spoiler", v).apply()

    /** The parts of the 3D car these choices show ([Car3dModel.Part.only]). */
    internal val parts get() = setOf(wheel.id, if (spoiler) "spoiler" else "lip")

    /** Climate page: right-hand drive chosen by a long press (null: the car's own side). */
    var rhd: Boolean?
        get() = if (sp.contains("rhd")) sp.getBoolean("rhd", false) else null
        set(v) { if (v == null) sp.edit().remove("rhd").apply() else sp.edit().putBoolean("rhd", v).apply() }

    /** Back to the default car. */
    fun stock() { sp.edit().remove("paint").remove("roof").remove("wheel").remove("spoiler").apply() }

    /** "Random": any colour but the one it has. */
    fun random(rnd: kotlin.random.Random = kotlin.random.Random) { val now = paint.id; paint = CarPaint.ALL.filter { it.id != now }.random(rnd) }

    /** "Brighton Blue", "Hunter Green satin · black roof". */
    fun name(c: Context): String = listOfNotNull(
        paint.label(c) + if (paint.finish == CarPaint.Finish.SATIN) " " + c.getString(app.mg4dash.R.string.sr_satin) else "",
        if (roof) c.getString(app.mg4dash.R.string.sr_black_roof) else null,
    ).joinToString(" · ")
}
