package app.mg4dash.showroom

import android.content.Context

/** The driver's car as it is drawn: its paint and roof, chosen in "Colours and style" (long press on the car). */
class CarLook(context: Context) {
    private val sp = context.getSharedPreferences("car_look", Context.MODE_PRIVATE)

    var paint: CarPaint
        get() = CarPaint.byId(sp.getString("paint", null))
        set(v) = sp.edit().putString("paint", v.id).apply()

    /** A black roof. */
    var roof: Boolean
        get() = sp.getBoolean("roof", false)
        set(v) = sp.edit().putBoolean("roof", v).apply()

    /** Climate page: right-hand drive chosen by a long press (null: the car's own side). */
    var rhd: Boolean?
        get() = if (sp.contains("rhd")) sp.getBoolean("rhd", false) else null
        set(v) { if (v == null) sp.edit().remove("rhd").apply() else sp.edit().putBoolean("rhd", v).apply() }

    /** Back to the default car. */
    fun stock() { sp.edit().remove("paint").remove("roof").apply() }

    /** "Random": any colour but the one it has. */
    fun random(rnd: kotlin.random.Random = kotlin.random.Random) { val now = paint.id; paint = CarPaint.ALL.filter { it.id != now }.random(rnd) }

    /** "Brighton Blue", "Hunter Green satin · black roof". */
    fun name(c: Context): String = listOfNotNull(
        paint.label(c) + if (paint.finish == CarPaint.Finish.SATIN) " " + c.getString(app.mg4dash.R.string.sr_satin) else "",
        if (roof) c.getString(app.mg4dash.R.string.sr_black_roof) else null,
    ).joinToString(" · ")
}
