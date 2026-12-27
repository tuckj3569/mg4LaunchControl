package app.mg4dash.ui

import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarWindows
import app.mg4dash.car.ReadyState
import app.mg4dash.car.VehicleState
import app.mg4dash.cards.CarCard
import app.mg4dash.climate.ClimateHold
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeLog
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.PlugState
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * MG4 Hero, the home over the whole screen: the 3D car in 65 % of it and a panel in the other 35 %. Driving, the car is on the
 * left and the power gauge and trips on the right; parked, plugged in or keeping the climate, the car glides to the right,
 * turning to show its charge port, and keep-climate with the climate or charge is on the left.
 */
class HeroHome(private val a: AppCompatActivity) {
    private val kit = Kit(a)
    internal val controller = HeroSideController()

    internal val stage = HeroStage(a)
    internal val hotspots = HeroHotspots(a, ::doors, ::windows, ::gun)
    internal val drive = HeroDrivePanel(a) { flip() }
    internal val keeper = HeroKeeperPanel(a) { flip() }
    internal val media = HeroMediaPill(a)
    internal val toggle = HeroGlass.chip(kit, a, a.getString(R.string.hero_flip), 22f) { flip() }

    private val name = kit.text("MG4", 46f, light = true)
    internal val gears = listOf("P", "R", "N", "D").map { kit.text(it, 30f, R.color.text_sub) }
    private val ready = kit.text("● " + a.getString(R.string.hero_ready), 20f, R.color.accent_energy).apply { visibility = View.GONE }
    internal val battery = kit.text("", 34f, light = true)
    private val head = kit.column().apply {
        val top = kit.row()
        top.addView(name)
        gears.forEachIndexed { i, g -> top.addView(g, kit.lp(-2, -2, l = if (i == 0) 24 else 14)) }
        top.addView(ready, kit.lp(-2, -2, l = 20))
        addView(top, kit.lp(-2, -2))
        addView(battery, kit.lp(-2, -2, t = 4))
    }

    val root = FrameLayout(a)
    private val bar = LinearLayout(a).apply { id = R.id.dock }
    private val vertical = Dock.vertical(a)
    private val right = Dock.rightSide(a)
    private var shown = false
    private var gearNow: Int? = null
    private var dragging = false
    private var speed: Float? = null

    init {
        root.addView(stage, FrameLayout.LayoutParams(-1, -1))
        root.addView(hotspots, FrameLayout.LayoutParams(-1, -1))
        root.addView(head, FrameLayout.LayoutParams(-2, -2))
        root.addView(media.view, FrameLayout.LayoutParams(0, kit.dp(56), Gravity.BOTTOM or Gravity.START))
        root.addView(toggle, FrameLayout.LayoutParams(kit.dp(TOGGLE), kit.dp(56), Gravity.BOTTOM or Gravity.START))
        root.addView(drive.view, FrameLayout.LayoutParams(0, -1))
        root.addView(keeper.view, FrameLayout.LayoutParams(0, -1))
        // Over the studio's floor, which goes on under it
        bar.alpha = .94f
        if (vertical) {
            root.addView(bar, FrameLayout.LayoutParams(kit.dp(RAIL), -1, if (right) Gravity.END else Gravity.START))
            Dock.buildVertical(a, bar, Dock.Page.HOME)
            CallBarRoom.watch(bar)
        } else {
            root.addView(bar, FrameLayout.LayoutParams(-1, kit.dp(CAPSULE), Gravity.BOTTOM).apply { setMargins(kit.dp(GAP), 0, kit.dp(GAP), kit.dp(10)) })
            Dock.build(a, bar, Dock.Page.HOME)
        }
        stage.onDrag = { dragging = it; allowHotspots() }
        stage.car3d.onCamera = hotspots::follow
        root.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) root.post { apply(false) }
        }
    }

    fun flip() { controller.flip(); apply(true) }

    /** The panels, the head, the car and the capsule where the side puts them. */
    internal fun apply(animate: Boolean) {
        val w = root.width; if (w <= 0) return
        val rail = if (vertical) kit.dp(RAIL) else 0
        val under = if (vertical) 0 else kit.dp(CAPSULE + 10)
        val from = if (right) 0 else rail
        val usable = w - rail
        val panel = (usable * .35f).toInt()
        val zone = usable - panel
        val driving = controller.side == HeroSide.DRIVE
        val zoneLeft = if (driving) from else from + panel
        val gap = kit.dp(GAP)

        size(drive.view, panel - 2 * gap, gap, under + gap, from + zone + gap)
        size(keeper.view, panel - 2 * gap, gap, under + gap, from + gap)
        slide(drive.view, if (driving) 0f else panel.toFloat() + rail, driving, animate)
        slide(keeper.view, if (driving) -(panel.toFloat() + rail) else 0f, !driving, animate)
        drive.shown(shown && driving)

        // MG's fog light button, top left, on a car with the bar elsewhere
        val fog = if (zoneLeft == 0 && Dock.fogShown(a)) kit.dp(Kit.fogSafeDp(a)) else 0
        move(head, zoneLeft + gap * 2f + fog, animate)
        (head.layoutParams as FrameLayout.LayoutParams).let { if (it.topMargin != gap) { it.topMargin = gap; head.layoutParams = it } }
        val pill = minOf(kit.dp(560), zone - kit.dp(TOGGLE) - 3 * gap)
        place(media.view, pill, under + gap); place(toggle, kit.dp(TOGGLE), under + gap)
        move(media.view, zoneLeft + gap.toFloat(), animate)
        move(toggle, zoneLeft + zone - kit.dp(TOGGLE) - gap.toFloat(), animate)

        stage.place(controller.side, zoneLeft, zone, under, animate)
    }

    private fun size(v: View, width: Int, top: Int, bottom: Int, left: Int) {
        val p = v.layoutParams as FrameLayout.LayoutParams
        if (p.width == width && p.leftMargin == left && p.topMargin == top && p.bottomMargin == bottom) return
        p.width = width; p.leftMargin = left; p.topMargin = top; p.bottomMargin = bottom
        v.layoutParams = p
    }

    private fun place(v: View, width: Int, bottom: Int) {
        val p = v.layoutParams as FrameLayout.LayoutParams
        if (p.width == width && p.bottomMargin == bottom) return
        p.width = width; p.bottomMargin = bottom
        v.layoutParams = p
    }

    private fun move(v: View, x: Float, animate: Boolean) {
        v.animate().cancel()
        if (animate) v.animate().translationX(x).setDuration(HeroStage.GLIDE_MS).setInterpolator(DecelerateInterpolator(2f)).start() else v.translationX = x
    }

    private fun slide(v: View, x: Float, seen: Boolean, animate: Boolean) {
        v.animate().cancel()
        if (seen) v.visibility = View.VISIBLE
        if (animate) v.animate().translationX(x).setDuration(HeroStage.GLIDE_MS).setInterpolator(DecelerateInterpolator(2f))
            .withEndAction { if (!seen) v.visibility = View.INVISIBLE }.start()
        else { v.translationX = x; v.visibility = if (seen) View.VISIBLE else View.INVISIBLE }
    }

    // ── Following the car ──

    fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                shown = true
                apply(false)
                launch { CarBridge.state.collect { render(it) } }
                launch { ChargeLog.live.collect { keeper.render(CarBridge.state.value, it) } }
                launch { ClimateHold.status.collect { keeper.keeper(it); render(CarBridge.state.value) } }
                launch { ChargeLimit.known.collect { keeper.render(CarBridge.state.value) } }
                launch(Dispatchers.IO) { ChargeLimit.follow(a) }
                launch { MediaHub.now.collect { media.render(it) } }
                // The minutes left of keep-climate
                launch { while (true) { delay(20_000); keeper.keeper(ClimateHold.status.value) } }
                launch { motion() }
                launch { slow() }
                try { awaitCancellation() } finally { shown = false; drive.shown(false); stage.still() }
            }
        }
    }

    /** Indicators, stop lights and wheels, four times a second. */
    private suspend fun motion() {
        var braking = false
        while (true) {
            if (VehicleActivity.motionOn(a)) {
                val (turn, speedRead, pedal) = VehicleActivity.motionReader()
                speed = speedRead
                braking = CarMotion.brakeOf(pedal, braking)
                stage.follow(speedRead, gearNow == CarCard.GEAR_R, CarMotion.signalOf(turn), braking)
            } else { speed = CarBridge.state.value.speedKmh; stage.still(); braking = false }
            follow(CarBridge.state.value)
            delay(CarCard.MOTION_MS)
        }
    }

    private class Slow(val gear: Int?, val lights: Boolean, val windows: List<Float?>, val locked: Boolean?, val gun: Boolean?, val ready: Boolean?, val kw: Float?)

    /** The gear, the lights, the openings and the power, off the main thread. */
    private suspend fun slow() {
        while (true) {
            val r = withContext(Dispatchers.IO) { read() }
            gearNow = r.gear
            stage.lit(r.lights)
            stage.windows(r.windows)
            val open = if ((BuildConfig.MOCK || CarWindows.available) && r.windows.any { it != null }) r.windows.any { (it ?: 0f) > .02f } else null
            hotspots.state(r.locked, open, r.gun.takeIf { VehicleState.isPlugged(CarBridge.state.value.chargeStatus) })
            ready.visibility = if (r.ready == true) View.VISIBLE else View.GONE
            gears.forEachIndexed { i, g -> g.setTextColor(Themes.color(a, if (r.gear == i + 1) R.color.text_value else R.color.text_sub)); g.alpha = if (r.gear == i + 1) 1f else .4f }
            val s = CarBridge.state.value
            val scale = DriftGaugeMath.PowerScale.of(app.mg4dash.system.Prefs(a)).maxDrawKw
            // A charge is not the car regenerating
            val power = if (r.kw == null || VehicleState.isPlugged(s.chargeStatus)) 0f else r.kw / if (r.kw > 0) scale else REGEN_KW
            val warm = s.driverTemp?.takeIf { s.hvacOn == true }?.let { it >= WARM_C }
            stage.car3d.studio(power, (TrueSocStore.shownPercent(s) ?: 0) / 100f, warm)
            delay(SLOW_MS)
        }
    }

    private fun read(): Slow {
        if (BuildConfig.MOCK) return Slow(VehicleActivity.MOCK_GEAR, VehicleActivity.MOCK_LIGHTS, VehicleActivity.MOCK_WINDOWS, VehicleActivity.MOCK_LOCKED, true, true, null)
        fun <T> tried(read: () -> T): T? = try { read() } catch (_: Exception) { null }
        val volts = tried { CarProps.getFloat(CarProps.BMS_PACK_VOL) }?.takeIf { it in 100f..900f }
        val amps = tried { CarProps.getFloat(CarProps.BMS_PACK_CRNT) }?.takeIf { it.isFinite() }
        return Slow(
            tried { ReadyState.gearRaw() },
            tried { CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" } } == true,
            tried { CarWindows.positions() } ?: listOf(null, null, null, null),
            tried { CarBridge.doorsLocked() },
            tried { CarBridge.chargeLockLocked() },
            tried { ReadyState.ready() },
            if (volts != null && amps != null) volts * amps / 1000f else null,
        )
    }

    private fun render(s: VehicleState) {
        keeper.render(s)
        stage.plugged(PlugState.from(s))
        val charging = VehicleState.isCharging(s.chargeStatus)
        stage.tone(HeroSideController.accent(charging, VehicleState.isDischargeMode(s.chargeStatus), s.driveMode))
        val text = listOfNotNull(TrueSocStore.shownPercent(s)?.let { "$it %" }, s.rangeKm?.let { Units.distText(a, it.toFloat()) }).joinToString("  ·  ")
        if (battery.text.toString() != text) battery.text = text
        follow(s)
    }

    private fun follow(s: VehicleState) {
        val phase = ClimateHold.status.value.phase
        val keeping = phase == ClimateHold.Phase.ARMED || phase == ClimateHold.Phase.WAITING || phase == ClimateHold.Phase.ON
        if (controller.update(gearNow, speed ?: s.speedKmh, VehicleState.isPlugged(s.chargeStatus), keeping)) apply(true)
        allowHotspots()
    }

    private fun allowHotspots() {
        // Known to be parked: in P, or standing still where the gear is not read
        val still = speed?.let { it < 1f }
        hotspots.allowed = !dragging && stage.car3d.showing && still != false && (gearNow == ReadyState.GEAR_PARK || gearNow == null && still == true)
    }

    // ── What the car's own buttons do ──

    private fun doors(lock: Boolean) {
        a.lifecycleScope.launch {
            val done = withContext(Dispatchers.IO) { CarBridge.setDoors(lock) }
            if (done) stage.car3d.flashHazard(2)
        }
    }

    private fun windows(open: Boolean) {
        if (open) CarWindows.moveTo(List(4) { VENT }, "MG4 Hero") else CarWindows.all(false, "MG4 Hero")
    }

    private fun gun(lock: Boolean) = CarBridge.setChargeLock(lock)

    /** Back on home: the bar, the car's paint and the gauges as now chosen. */
    fun onResume() {
        stage.repaint()
        drive.refresh()
    }

    private companion object {
        const val RAIL = 72
        const val CAPSULE = 72
        const val GAP = 13
        const val TOGGLE = 230
        const val SLOW_MS = 500L
        /** Full width of the regeneration's stream, kW. */
        const val REGEN_KW = 60f
        const val WARM_C = 22f
        /** How far a window is let down to vent. */
        const val VENT = .12f
    }
}
