package app.mg4dash.ui

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarWindows
import app.mg4dash.car.VehicleState
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.ui.ShortcutTiles.Tile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The car's buttons that the Apps drawer can hold beside the apps. Those with a [tile] read and send as the shortcuts menu does; the
 * others use the commands the drawers have. What each asks before acting is in [AppsGridPopup].
 */
internal enum class CarButton(val kind: Kind, val title: Int, val icon: Int, val tile: Tile? = null, val about: Int? = null) {
    CLIMATE(Kind.SWITCH, R.string.sc_clim, R.drawable.ic_sc_clim, Tile.CLIMATE),
    AC(Kind.SWITCH, R.string.hero_ac, R.drawable.ic_snow),
    FRONT_DEFROST(Kind.SWITCH, R.string.hero_pin_defrost_f, R.drawable.ic_defrost_windscreen),
    REAR_DEFROST(Kind.SWITCH, R.string.hero_pin_defrost_r, R.drawable.ic_sc_defrost, Tile.DEFROST),
    WHEEL(Kind.SWITCH, R.string.sc_wheel_heat, R.drawable.ic_sc_wheel_heat, Tile.WHEEL_HEAT),
    DOORS(Kind.SWITCH, R.string.sc_doors, R.drawable.ic_sc_doors),
    CHARGE(Kind.SWITCH, R.string.better_charging, R.drawable.ic_bolt),
    PLUG(Kind.SWITCH, R.string.better_plug_lock, R.drawable.ic_sc_charge_lock, Tile.CHARGE_LOCK),
    V2L(Kind.SWITCH, R.string.sc_v2l, R.drawable.ic_sc_v2l, Tile.V2L),
    BATTERY_HEAT(Kind.SWITCH, R.string.better_heating, R.drawable.ic_sc_battery_heat, Tile.BATTERY_HEAT),
    ONE_PEDAL(Kind.SWITCH, R.string.sc_one_pedal, R.drawable.ic_sc_one_pedal, Tile.ONE_PEDAL),
    ESP(Kind.SWITCH, R.string.sc_esp, R.drawable.ic_sc_esp, Tile.ESP),
    FOG(Kind.SWITCH, R.string.sc_fog, R.drawable.ic_sc_fog, Tile.FOG),
    TOWING(Kind.SWITCH, R.string.sc_towing, R.drawable.ic_sc_towing, Tile.TOWING),
    WIFI(Kind.SWITCH, R.string.conn_wifi, R.drawable.ic_sc_wifi, Tile.WIFI),
    BLUETOOTH(Kind.SWITCH, R.string.conn_bt, R.drawable.ic_sc_bt, Tile.BLUETOOTH),
    RADAR(Kind.SWITCH, R.string.du_radars, R.drawable.ic_radar, Tile.RADAR),

    SEAT_LEFT(Kind.STEPS, R.string.better_seat_left, R.drawable.ic_seat_heat_0, Tile.SEAT_HEAT_L),
    SEAT_RIGHT(Kind.STEPS, R.string.better_seat_right, R.drawable.ic_seat_heat_0, Tile.SEAT_HEAT_R),
    MODE(Kind.STEPS, R.string.sc_mode, R.drawable.ic_sc_mode, Tile.MODE),
    REGEN(Kind.STEPS, R.string.sc_regen, R.drawable.ic_sc_regen, Tile.REGEN),
    AIR(Kind.STEPS, R.string.better_air_intake, R.drawable.ic_air_outside),
    LANE(Kind.STEPS, R.string.better_lane, R.drawable.ic_sc_lane, Tile.LANE),
    CRUISE(Kind.STEPS, R.string.vh_cruise, R.drawable.ic_sc_cruise, Tile.CRUISE),
    LIMIT(Kind.STEPS, R.string.sc_charge_limit, R.drawable.ic_sc_charge_limit, Tile.CHARGE_LIMIT),
    PROFILE(Kind.STEPS, R.string.sc_profile, R.drawable.ic_sc_profile, Tile.PROFILE),

    CAR_OFF(Kind.ACTION, R.string.better_car_off, R.drawable.ic_sc_power, about = R.string.better_about_off),
    ANDROID(Kind.ACTION, R.string.better_android, R.drawable.ic_settings),
    COOL(Kind.ACTION, R.string.better_rapid_cool, R.drawable.ic_fan, about = R.string.better_about_cool),
    HEAT(Kind.ACTION, R.string.better_rapid_heat, R.drawable.ic_sc_clim_heat, about = R.string.better_about_heat),
    LOCK(Kind.ACTION, R.string.better_lock_car, R.drawable.ic_sc_doors),
    CLOSE_UP(Kind.ACTION, R.string.better_close_up, R.drawable.ic_sc_doors, about = R.string.better_about_close_up),
    VENT(Kind.ACTION, R.string.better_vent, R.drawable.ic_window, about = R.string.better_about_vent),
    SHUT(Kind.ACTION, R.string.hero_windows_open, R.drawable.ic_window),
    CLEAR(Kind.ACTION, R.string.better_clear, R.drawable.ic_defrost_windscreen, about = R.string.better_about_clear),
    COSY(Kind.ACTION, R.string.better_cosy, R.drawable.ic_seat_heat_3, about = R.string.better_about_cosy),
    RANGE(Kind.ACTION, R.string.better_range, R.drawable.ic_sc_mode_eco, about = R.string.better_about_range),
    COMFORT_OFF(Kind.ACTION, R.string.better_comfort_off, R.drawable.ic_sc_clim_off, about = R.string.better_about_comfort_off),
    KEEP(Kind.ACTION, R.string.better_keep, R.drawable.ic_chrono, about = R.string.better_about_keep),
    SCREEN_OFF(Kind.ACTION, R.string.sc_screen, R.drawable.ic_sc_screen);

    /** On and off, going through levels at each touch, or doing something at once. */
    enum class Kind { SWITCH, STEPS, ACTION }

    /** This car can do it. Off the main thread. */
    fun offered(c: Context): Boolean {
        val s = CarBridge.state.value
        fun doors() = BuildConfig.MOCK || try { CarBridge.doorsLocked() != null } catch (_: Exception) { false }
        if (tile != null) return Shortcuts.readTile(c, tile).available
        return when (this) {
            AC -> s.acOn != null
            FRONT_DEFROST -> s.defrostFront != null
            AIR -> s.recirc != null
            DOORS, LOCK -> doors()
            CLOSE_UP -> doors() && (BuildConfig.MOCK || CarWindows.available)
            VENT, SHUT -> BuildConfig.MOCK || CarWindows.available
            CHARGE -> CarBridge.chargeControl
            COOL, HEAT, COMFORT_OFF, KEEP -> s.hvacOn != null
            CLEAR -> s.defrostFront != null && s.defrostRear != null
            COSY -> CarBridge.heatingShown(c)
            RANGE -> s.driveMode != null
            ANDROID -> androidSettings(c) != null
            else -> true
        }
    }

    companion object {
        private const val PREFIX = "car:"
        /** Its line in the drawer's kept list, among the apps'. */
        fun of(line: String): CarButton? = if (line.startsWith(PREFIX)) values().firstOrNull { PREFIX + it.name == line } else null
        fun line(b: CarButton) = PREFIX + b.name

        /** Android's own settings, not the car maker's. */
        fun androidSettings(c: Context): Intent? =
            Intent(Settings.ACTION_SETTINGS).setPackage("com.android.settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).takeIf { it.resolveActivity(c.packageManager) != null }
    }
}

/** The cabin heated or cooled as fast as it goes: the same one from the Keeper drawer and from a button. */
internal object CabinRush {
    /** 0 none, 1 heat, 2 cool. */
    var most = 0
        private set
    private var at = 0L

    fun toggle(scope: CoroutineScope, which: Int) {
        val on = most != which
        most = if (on) which else 0; at = SystemClock.elapsedRealtime()
        scope.launch(Dispatchers.IO) {
            if (!on) { if (CarBridge.state.value.hvacOn == true) CarBridge.togglePower(); return@launch }
            if (CarBridge.state.value.hvacOn != true) CarBridge.togglePower()
            CarBridge.setTempSlot(if (which == 1) 16 else 0)
            CarBridge.setFanLevel(VehicleState.FAN_MAX)
            if (which == 1 && CarBridge.state.value.defrostFront != true) CarBridge.toggleDefrostFront()
            if (which == 2 && CarBridge.state.value.acOn != true) CarBridge.toggleAc()
        }
    }

    /** Off again by any other button, once the car had the time to come on: true when that has just been seen. */
    fun ended(s: VehicleState): Boolean = (s.hvacOn == false && most != 0 && SystemClock.elapsedRealtime() - at > 5_000).also { if (it) most = 0 }
}

/** The one-tap actions made of several commands, each to a state and never a blind toggle. */
internal object CarRoutines {
    /** The car takes one step of a heated seat at a time. */
    private const val STEP_MS = 700L

    private fun driverLeft() = CarProps.rightHandDrive() != true
    private fun seat(s: VehicleState, left: Boolean) = if (left) s.seatHeatL else s.seatHeatR
    /** Steps from [now] to [to]: the car goes off, 3, 2, 1, off. */
    internal fun steps(now: Int, to: Int) = (now - to + 4) % 4

    private suspend fun seatTo(left: Boolean, to: Int) {
        val now = seat(CarBridge.state.value, left) ?: return
        repeat(steps(now, to)) { i -> if (i > 0) delay(STEP_MS); CarBridge.stepSeatHeat(left) }
    }
    private fun wheelTo(on: Boolean) { val now = CarBridge.state.value.wheelHeat ?: return; if (now > 0 != on) CarBridge.toggleWheelHeat() }

    fun clear(s: VehicleState) = s.hvacOn == true && s.defrostFront == true && s.defrostRear == true
    fun clear(scope: CoroutineScope, on: Boolean) = scope.launch(Dispatchers.IO) {
        val s = CarBridge.state.value
        if (on && s.hvacOn != true) CarBridge.setHvac(true)
        if ((s.defrostFront == true) != on) CarBridge.toggleDefrostFront()
        if ((s.defrostRear == true) != on) CarBridge.toggleDefrostRear()
    }

    /** The driver's own seat and the wheel, as far as the car has them. */
    fun cosy(c: Context, s: VehicleState): Boolean {
        val seats = CarBridge.seatsShown(c); val wheel = CarBridge.wheelShown(c)
        return (seats || wheel) && (!seats || seat(s, driverLeft()) == 3) && (!wheel || (s.wheelHeat ?: 0) > 0)
    }
    fun cosy(c: Context, scope: CoroutineScope, on: Boolean) = scope.launch(Dispatchers.IO) {
        if (CarBridge.wheelShown(c)) wheelTo(on)
        if (CarBridge.seatsShown(c)) seatTo(driverLeft(), if (on) 3 else 0)
    }

    fun range(s: VehicleState) = s.driveMode == 2 && (s.onePedal == 1 || s.regenLevel == 2)
    fun range(scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        CarBridge.setDriveMode(2)
        // One pedal already takes back all it can
        if (CarBridge.state.value.onePedal != 1) { delay(STEP_MS); CarBridge.setRegenLevel(2) }
        if (CarBridge.ecoShown && CarBridge.state.value.hvacOn == true && CarBridge.state.value.ecoOn != true) CarBridge.toggleEco()
    }

    fun comfortOff(c: Context, scope: CoroutineScope) = scope.launch(Dispatchers.IO) {
        CarBridge.setHvac(false)
        if (CarBridge.wheelShown(c)) wheelTo(false)
        if (CarBridge.seatsShown(c)) { seatTo(true, 0); delay(STEP_MS); seatTo(false, 0) }
    }
}