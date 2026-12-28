package app.mg4dash.ui

import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.AirTone
import app.mg4dash.showroom.AirFlow
import app.mg4dash.system.Prefs

/** What can be open over the 3D car, one at a time. */
internal enum class BetterPane { CAR, APPS, ENERGY, KEEPER, MEDIA }

/**
 * Always at the bottom of the launcher, whatever is open: the car's drawers on the left, the cabin's comfort in the middle, the phone,
 * navigation, media and settings on the right. The button of what is open is blue with a cross, and closes it.
 */
internal class BetterBottomBar(private val a: AppCompatActivity, private val actions: Actions) {
    interface Actions {
        fun toggle(pane: BetterPane)
        fun climate()
        fun phone()
        fun navigate()
        fun pickNavigation()
        fun settings()
    }

    private val k = Kit(a)
    private val prefs = Prefs(a)
    private var airTone: AirTone? = null

    private inner class Button(icon: Int, name: Int, val pane: BetterPane?, onClick: () -> Unit) {
        private val image = Better.icon(a, icon)
        private val cross = Better.text(a, "✕", 28f, 0xFFFFFFFF.toInt(), medium = true).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        private val label = a.getString(name)
        val view = FrameLayout(a).apply {
            isClickable = true; isFocusable = true; contentDescription = label
            addView(image, FrameLayout.LayoutParams(k.dp(32), k.dp(32), Gravity.CENTER))
            addView(cross, FrameLayout.LayoutParams(-1, -1))
            setOnClickListener { onClick() }
        }
        fun open(yes: Boolean) {
            view.background = if (yes) Better.shape(a, Better.BLUE, 16, 0x55FFFFFF) else null
            view.isSelected = yes
            view.contentDescription = if (yes) a.getString(R.string.better_close) + " " + label else label
            image.visibility = if (yes) View.INVISIBLE else View.VISIBLE
            cross.visibility = if (yes) View.VISIBLE else View.GONE
        }
    }

    private fun drawer(icon: Int, name: Int, pane: BetterPane) = Button(icon, name, pane) { actions.toggle(pane) }

    private val leftButtons = listOf(
        drawer(R.drawable.ic_car, R.string.better_car, BetterPane.CAR),
        drawer(R.drawable.ic_apps_grid, R.string.better_apps, BetterPane.APPS),
        drawer(R.drawable.ic_bolt, R.string.better_energy, BetterPane.ENERGY),
        drawer(R.drawable.ic_chrono, R.string.better_keeper, BetterPane.KEEPER),
    )
    private val rightButtons = listOf(
        Button(R.drawable.ic_phone, R.string.better_phone, null) { actions.phone() },
        Button(R.drawable.ic_projection, R.string.better_nav, null) { actions.navigate() }.apply {
            view.setOnLongClickListener { it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); actions.pickNavigation(); true }
        },
        drawer(R.drawable.ic_music, R.string.better_media, BetterPane.MEDIA),
        Button(R.drawable.ic_settings, R.string.better_settings, null) { actions.settings() },
    )

    internal fun button(pane: BetterPane): View = (leftButtons + rightButtons).first { it.pane == pane }.view

    private fun pill(buttons: List<Button>) = k.row().apply {
        background = Better.shape(a, Better.PILL, 22)
        setPadding(k.dp(8), k.dp(8), k.dp(8), k.dp(8))
        buttons.forEachIndexed { i, b -> addView(b.view, k.lp(k.dp(72), -1, l = if (i > 0) 4 else 0)) }
    }

    // ── The cabin ──

    /** A heated seat: its picture and its three levels. */
    internal inner class Heat(icon: Int, name: Int, onClick: () -> Unit) {
        private val image = Better.icon(a, icon, Better.SUB)
        private val dots = List(3) { View(a) }
        var level = 0
            private set
        val view: LinearLayout = k.column().apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true
            contentDescription = a.getString(name)
            addView(image, k.lp(k.dp(32), k.dp(32)))
            addView(k.row().apply {
                dots.forEachIndexed { i, d -> addView(d, k.lp(k.dp(10), k.dp(4), l = if (i > 0) 4 else 0)) }
            }, k.lp(-2, -2, t = 5))
            setOnClickListener { onClick() }
        }
        fun paint(level: Int, icon: Int) {
            this.level = level
            image.setImageResource(icon)
            image.setColorFilter(if (level > 0) Better.AMBER else Better.TEXT)
            dots.forEachIndexed { i, d -> d.background = Better.shape(a, if (i < level) Better.AMBER else 0x3DFFFFFF, 2, 0) }
        }
    }

    /** Where the air goes; a touch: feet, face, windscreen, one at a time. Several together are chosen on the climate. */
    private val flowIcon = Better.icon(a, R.drawable.ic_flow_face)
    internal val flow = FrameLayout(a).apply {
        isClickable = true; isFocusable = true
        addView(flowIcon, FrameLayout.LayoutParams(k.dp(40), k.dp(40), Gravity.CENTER))
        setOnClickListener { CarBridge.setFanDirection(nextFlow(CarBridge.state.value.fanDirection)) }
    }
    // Left and right as in the car, whichever side is driven from
    internal val seatL = Heat(R.drawable.ic_seat_heat_0, R.string.hero_seat_left) { CarBridge.stepSeatHeat(true) }
    internal val seatR = Heat(R.drawable.ic_seat_heat_0, R.string.hero_seat_right) { CarBridge.stepSeatHeat(false) }

    private fun arrow(sign: String, name: Int, color: Int, by: Int) = Better.text(a, sign, 50f, color).apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        contentDescription = a.getString(name)
        Better.holdToRepeat(this) { CarBridge.stepTemp(by) }
    }

    internal val cooler = arrow("‹", R.string.hero_temp_down, Better.COOL, -1)
    internal val warmer = arrow("›", R.string.hero_temp_up, Better.WARM, 1)
    internal val temperature = Better.text(a, "—", 38f, medium = true).apply { gravity = Gravity.CENTER }
    private val underline = View(a)
    internal val climate = k.column().apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        contentDescription = a.getString(R.string.better_temp)
        addView(temperature, k.lp(-1, -2))
        addView(underline, k.lp(k.dp(76), k.dp(5), t = 5))
        setOnClickListener { actions.climate() }
        setOnLongClickListener { TempCalibration.showOptions(a) { render(CarBridge.state.value) }; true }
    }
    private val recircIcon = Better.icon(a, R.drawable.ic_air_recirc)
    internal val recirc = FrameLayout(a).apply {
        isClickable = true; isFocusable = true; contentDescription = a.getString(R.string.cl_recirc)
        addView(recircIcon, FrameLayout.LayoutParams(k.dp(32), k.dp(32), Gravity.CENTER))
        setOnClickListener { CarBridge.toggleRecirc() }
    }

    private val cabin = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        background = Better.shape(a, Better.PILL, 22)
        setPadding(k.dp(8), k.dp(8), k.dp(8), k.dp(8))
        addView(flow, k.lp(k.dp(72), -1)); addView(seatL.view, k.lp(k.dp(80), -1, l = 8))
        addView(cooler, k.lp(k.dp(80), -1, l = 8)); addView(climate, k.lp(k.dp(140), -1)); addView(warmer, k.lp(k.dp(80), -1))
        addView(seatR.view, k.lp(k.dp(80), -1, l = 8)); addView(recirc, k.lp(k.dp(72), -1, l = 8))
    }

    val view = FrameLayout(a).apply {
        addView(pill(leftButtons), FrameLayout.LayoutParams(-2, -1, Gravity.START))
        addView(cabin, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER_HORIZONTAL))
        addView(pill(rightButtons), FrameLayout.LayoutParams(-2, -1, Gravity.END))
    }

    init { show(null, false) }

    /** What is open: its button closes it. */
    fun show(pane: BetterPane?, climateOpen: Boolean) {
        for (b in leftButtons + rightButtons) b.open(b.pane != null && b.pane == pane)
        climate.isSelected = climateOpen
        climate.background = if (climateOpen) Better.shape(a, 0x33FFFFFF, 16) else null
    }

    fun render(s: VehicleState) {
        // Only what the car has, or the settings leave shown
        val seats = CarBridge.seatsShown(a)
        for ((seat, read) in listOf(seatL to s.seatHeatL, seatR to s.seatHeatR)) {
            seat.view.visibility = if (seats) View.VISIBLE else View.GONE
            val level = (read ?: 0).coerceIn(0, 3)
            seat.paint(level, SEATS[level])
        }
        val on = s.hvacOn == true
        val parts = VehicleState.flowParts(s.fanDirection)
        flowIcon.setImageResource(FLOWS.getOrNull(s.fanDirection ?: -1) ?: R.drawable.ic_flow_face_feet)
        flowIcon.alpha = if (on) 1f else .45f
        flow.contentDescription = a.getString(R.string.cl_airflow) + ": " +
            (parts?.let { p -> listOf(R.string.cl_face, R.string.cl_feet, R.string.cl_windshield).filterIndexed { i, _ -> p[i] }.joinToString(" + ") { a.getString(it) } } ?: "—")
        temperature.text = if (s.hvacOn == false) a.getString(R.string.sc_off) else VehicleState.tempLabel(s.driverTemp)
        temperature.alpha = if (s.hvacOn == false) .7f else 1f
        val tone = AirTone.of(AirTone.setPoint(s.driverTemp), s.outsideTemp, s.acOn, airTone).also { airTone = it }
        val color = if (on) AirFlow.colour(AirTone.shown(tone, prefs.airNeutral), day = false) else 0x44FFFFFF
        // Brightest in its middle, as a glow
        underline.background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Better.faded(color, 0x20), color, Better.faded(color, 0x20))).apply { cornerRadius = k.dp(3).toFloat() }
        val inner = on && s.recirc == 0
        recirc.isSelected = inner
        recirc.background = if (inner) Better.shape(a, Better.BLUE, 16, 0x55FFFFFF) else null
        recircIcon.setColorFilter(if (inner) 0xFFFFFFFF.toInt() else Better.TEXT)
    }

    internal companion object {
        /** Feet, then face, then windscreen, then feet again; from several outlets together, the feet. */
        fun nextFlow(now: Int?) = when (now) { 2 -> 0; 0 -> 4; else -> 2 }
        /** The picture of each air direction, 0 to 6 ([VehicleState.flowParts]). */
        private val FLOWS = listOf(R.drawable.ic_flow_face, R.drawable.ic_flow_face_feet, R.drawable.ic_flow_feet, R.drawable.ic_flow_feet_screen, R.drawable.ic_flow_screen, R.drawable.ic_flow_all, R.drawable.ic_flow_face_screen)
        private val SEATS = listOf(R.drawable.ic_seat_heat_0, R.drawable.ic_seat_heat_1, R.drawable.ic_seat_heat_2, R.drawable.ic_seat_heat_3)
    }
}
