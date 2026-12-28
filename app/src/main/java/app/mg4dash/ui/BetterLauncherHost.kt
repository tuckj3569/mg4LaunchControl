package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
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
import app.mg4dash.car.CarReadings
import app.mg4dash.climate.ClimateHold
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.map.NavRepo
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.settings.SettingsActivity
import app.mg4dash.showroom.Car3dShot
import app.mg4dash.showroom.Car3dWay
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarMotion
import app.mg4dash.showroom.PlugState
import app.mg4dash.showroom.StyleWindow
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.HeadPerf
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * The launcher: one 3D car behind everything, that turns and slides to what is opened, and over it the top bar, the bottom bar, the
 * widget on the right, one drawer at a time and the climate. Only transparency and small slides: the car's view is never laid out again.
 */
@SuppressLint("ViewConstructor")
internal class BetterLauncherHost(private val a: AppCompatActivity) : GaugeHost, BetterHost {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    private val look = CarLook(a)

    internal val stage = HeroStage(a, k, look, { style() })
    private val pins = HeroPins(a, stage)
    /** What is open, null at home; [climateOpen] is over the car, never with a drawer. */
    internal var pane: BetterPane? = null
        private set
    internal var climateOpen = false
        private set
    /** The car's off button, in the tests. */
    internal var powerOffForTest: (() -> Unit)? = null
    /** The doors' button, in the tests. */
    internal var doorToggleForTest: ((Boolean?) -> Unit)? = null

    internal val top = BetterTopBar(a) { toggle(BetterPane.ENERGY) }
    internal val widget = BetterRightWidget(a) { toggle(BetterPane.MEDIA) }
    internal val drive = DriveDrawer(a, this)
    internal val apps = AppsGridPopup(a, this)
    internal val energy = EnergyDrawer(a, this)
    internal val keeper = KeeperDrawer(a, this)
    internal val sources = MediaSourceDrawer(a, this)
    internal val climate = HeroClimatePanel(a, look)
    internal val bottom = BetterBottomBar(a, object : BetterBottomBar.Actions {
        override fun toggle(pane: BetterPane) = this@BetterLauncherHost.toggle(pane)
        override fun climate() = climate(!climateOpen)
        override fun phone() = a.startActivity(Intent(a, PhoneActivity::class.java))
        override fun navigate() = Dock.pressProjection(a)
        override fun pickNavigation() = Dock.pickAaTarget(a) {}
        override fun settings() = a.startActivity(Intent(a, SettingsActivity::class.java))
    })

    private val drawers: Map<BetterPane, View> = mapOf(BetterPane.CAR to drive.view, BetterPane.APPS to apps.view, BetterPane.ENERGY to energy.view,
        BetterPane.KEEPER to keeper.view, BetterPane.MEDIA to sources.view)

    val view = FrameLayout(a).apply {
        setBackgroundColor(0)
        addView(stage, FrameLayout.LayoutParams(-1, -1))
        addView(climate.backdrop, FrameLayout.LayoutParams(-1, -1))
        addView(widget.view, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = k.dp(16) })
        for ((pane, v) in drawers) {
            val room = Better.BAR_H + 2 * Better.BAR_GAP
            val height = when (pane) { BetterPane.MEDIA -> k.dp(400); else -> -1 }
            addView(v, FrameLayout.LayoutParams(k.dp(Better.DRAWER_W), height, Gravity.BOTTOM or if (pane == BetterPane.MEDIA) Gravity.END else Gravity.START).apply {
                leftMargin = k.dp(Better.SIDE); rightMargin = k.dp(Better.SIDE); topMargin = k.dp(Better.TOP_H + 4); bottomMargin = k.dp(room)
            })
            v.visibility = View.GONE
        }
        addView(climate.view, FrameLayout.LayoutParams(-1, -1))
        addView(this@BetterLauncherHost.top.view, FrameLayout.LayoutParams(-1, k.dp(Better.TOP_H), Gravity.TOP))
        addView(this@BetterLauncherHost.bottom.view, FrameLayout.LayoutParams(-1, k.dp(Better.BAR_H), Gravity.BOTTOM).apply {
            leftMargin = k.dp(Better.SIDE); rightMargin = k.dp(Better.SIDE); bottomMargin = k.dp(Better.BAR_GAP)
        })
        addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) aim(false) }
        MinText.exempt(this)
    }

    // ── The pins on the car ──

    private val tyrePins = listOf(
        pins.add(.94f, .36f, 1.27f, floatArrayOf(1f, .15f, .15f), 24f) { tyres() }, pins.add(-.94f, .36f, 1.27f, floatArrayOf(-1f, .15f, .15f), 24f) { tyres() },
        pins.add(.94f, .38f, -1.46f, floatArrayOf(1f, .15f, -.15f), 24f) { tyres() }, pins.add(-.94f, .38f, -1.46f, floatArrayOf(-1f, .15f, -.15f), 24f) { tyres() },
    )
    private val batteryPin = pins.add(0f, .24f, -.05f, floatArrayOf(0f, .15f, 0f), 28f)
    private val motorPin = pins.add(0f, .40f, -1.35f, floatArrayOf(0f, .2f, -.5f), -22f)
    private val portPin = pins.add(.95f, .96f, -1.60f, floatArrayOf(.85f, .25f, -.45f), -18f)
    private class Tyre(val pressure: String, val condition: TyreStatus)
    private val tyreNow = arrayOfNulls<Tyre>(4)

    private var car = VehicleState()
    private var kw = 0f
    private var gun: Boolean? = null
    private var locked: Boolean? = null
    private var gear: Int? = null
    /** The car shown from behind by itself: plugged in or in reverse. */
    private var behind = false

    init {
        Better.fade(climate.view, false, false); Better.fade(climate.backdrop, false, false)
        top.tick()
        aim(false)
    }

    private fun tyres() { drive.open(1); if (pane != BetterPane.CAR) open(BetterPane.CAR) }

    private fun paintPins() {
        val showTyres = pane == BetterPane.CAR && drive.tab == 1
        val energyOpen = pane == BetterPane.ENERGY
        tyreNow.forEachIndexed { i, t ->
            val alert = t?.condition?.label != null
            val color = t?.let { TyreStatus.color(it.condition, false, k.color(R.color.text_value), k.color(R.color.accent_danger)) }
            // A tyre to look at shows at home too, not over the other drawers' own pins
            val wanted = t != null && !climateOpen && (showTyres || alert && pane == null)
            tyrePins[i].update(if (wanted) listOfNotNull(t!!.pressure, t.condition.label?.let { a.getString(it) }).joinToString("\n") else null, color.takeIf { alert }, urgent = true)
        }
        batteryPin.update(if (!energyOpen) null else listOfNotNull(TrueSocStore.shownPercent(car)?.let { a.getString(R.string.better_battery, it) } ?: a.getString(R.string.better_battery_plain),
            if (energy.heating) a.getString(R.string.en_battery_heat) else null).joinToString("\n"), if (energy.heating) Better.AMBER else Better.TEAL, urgent = true)
        motorPin.update(if (energyOpen) a.getString(R.string.better_motor, String.format(Locale.getDefault(), "%+.1f", if (VehicleState.isPlugged(car.chargeStatus)) 0f else kw)) else null,
            when { VehicleState.isPlugged(car.chargeStatus) -> null; kw < -.5f -> Better.TEAL; kw > .5f -> Better.AMBER; else -> null }, urgent = true)
        portPin.update(if (!energyOpen) null else a.getString(when {
            VehicleState.isDischarging(car) -> R.string.chg_v2l
            VehicleState.isChargingActive(car) -> R.string.hero_charge
            gun == true -> R.string.hero_plug_locked
            gun == false -> R.string.hero_plug_unlocked
            else -> R.string.hero_plug
        }), when { VehicleState.isDischarging(car) -> Better.AMBER; VehicleState.isChargingActive(car) -> Better.TEAL; else -> null })
    }

    // ── What is open ──

    fun toggle(to: BetterPane) = open(if (pane == to) null else to)

    /** A drawer, or none; the climate gives way. */
    fun open(to: BetterPane?, animate: Boolean = true) { if (to != pane || climateOpen) show(to, false, animate) }

    fun climate(on: Boolean, animate: Boolean = true) { if (on != climateOpen) show(if (on) null else pane, on, animate) }

    /** Back to the car alone. False when nothing was open. */
    fun home(): Boolean = (pane != null || climateOpen).also { if (it) show(null, false, true) }

    override fun close() { home() }

    private fun show(to: BetterPane?, air: Boolean, animate: Boolean) {
        val was = pane; val wasAir = climateOpen
        pane = to; climateOpen = air
        val slide = k.dp(48).toFloat()
        for ((p, v) in drawers) if (p == was || p == to) Better.fade(v, p == to, animate, dx = if (p == BetterPane.MEDIA) slide else -slide)
        if (air != wasAir) {
            Better.fade(climate.backdrop, air, animate); Better.fade(climate.view, air, animate, dy = slide / 2)
            if (air) climate.render(car)
        }
        val gauges = !air && to != BetterPane.MEDIA
        Better.fade(widget.view, gauges, animate, dx = slide)
        widget.shown(started && gauges)
        drive.shown(started && to == BetterPane.CAR); apps.shown(to == BetterPane.APPS); energy.shown(to == BetterPane.ENERGY); keeper.shown(to == BetterPane.KEEPER)
        if (to == BetterPane.MEDIA) sources.refresh()
        if (to == BetterPane.APPS) apps.refresh()
        stage.xrayMode = to == BetterPane.ENERGY
        stage.climate(if (to == BetterPane.KEEPER) glow(keeper.warm()) else null)
        bottom.show(to, air)
        aim(animate)
        paintPins()
    }

    /** Where the car is, and from where it is seen. */
    private fun aim(animate: Boolean) { frame(animate); paintRoute() }

    private fun frame(animate: Boolean) {
        val w = view.width.takeIf { it > 0 } ?: return
        val drawer = k.dp(Better.DRAWER_W + 2 * Better.SIDE); val right = k.dp(Better.WIDGET_W + 48)
        val (left, end) = when (pane) {
            null -> right to w - right
            BetterPane.MEDIA -> k.dp(Better.SIDE) to w - drawer
            else -> drawer to w - right
        }
        val rear = if (behind) HeroSide.KEEPER else HeroSide.DRIVE
        // Its wheels, its spoiler and most of its paint are seen from there, beside the window
        if (styled) {
            stage.pose(HeroView.HOME, HeroSide.KEEPER)
            val from = if (pane == null || pane == BetterPane.MEDIA) k.dp(Better.SIDE) else drawer
            stage.place(from, w - k.dp(StyleWindow.ROOM) - from, k.dp(Better.BAR_H + 2 * Better.BAR_GAP), animate, k.dp(Better.CAR_TOP))
            return
        }
        // Each drawer from a side of its own, plugged in or not
        when (pane) {
            BetterPane.ENERGY -> stage.pose(HeroView.ENERGY, HeroSide.DRIVE)
            BetterPane.KEEPER -> stage.pose(HeroView.KEEPER, HeroSide.DRIVE)
            BetterPane.APPS -> stage.pose(HeroView.APPS, HeroSide.DRIVE)
            BetterPane.MEDIA -> stage.pose(HeroView.MEDIA, HeroSide.DRIVE)
            BetterPane.CAR -> if (drive.tab == 1) stage.pose(HeroView.TYRES, HeroSide.DRIVE) else stage.pose(HeroView.CAR, HeroSide.DRIVE)
            null -> stage.pose(if (onRoad) HeroView.ROUTE else if (behind && !viewAsked) HeroView.HOME else homeView, rear)
        }
        // The trip is over the car then
        val top = if (nav != null && !onRoad) Better.TOP_H - 20 else Better.CAR_TOP
        stage.place(left, end - left, k.dp(Better.BAR_H + 2 * Better.BAR_GAP), animate, k.dp(top))
    }

    /** The car's view at home, kept; a touch on it goes to the next. Plugged in or in reverse it is seen from behind until touched. */
    private var homeView = HOME_VIEWS.keys.firstOrNull { it.name == prefs.raw.getString(VIEW, null) } ?: HeroView.HOME
    private var viewAsked = false
    private val viewName = Better.text(a, "", 20f, medium = true).apply {
        background = Better.shape(a, Better.PILL, 18); setPadding(k.dp(18), k.dp(8), k.dp(18), k.dp(8)); visibility = View.GONE
    }
    // ── The route: on the road in front of the car, at home ──

    private var nav: NavRepo.Nav? = null
    /** Another view chosen by a touch, until the route ends. */
    private var routeOff = false
    private val onRoad get() = nav != null && !routeOff && !behind && pane == null && !climateOpen && !styled
    private val leftTraffic = Locale.getDefault().country.uppercase() in NavArrowView.LEFT_TRAFFIC
    private val beside = FrameLayout.LayoutParams(k.dp(460), -2, Gravity.TOP or Gravity.START).apply { topMargin = k.dp(116) }

    internal fun route(n: NavRepo.Nav?) {
        val was = nav; nav = n
        if (n == null) routeOff = false
        if ((n == null) != (was == null)) aim(true) else paintRoute()
    }

    private fun paintRoute() {
        val n = nav; val road = onRoad
        top.route.show(n, road)
        if (n == null || !road) { stage.car3d.way(null, 0f); return }
        val shape = NavGlyph.shape(n, leftTraffic); val near = Car3dWay.nearness(n.distanceMeters)
        stage.near = near; stage.car3d.way(shape, near)
        // Its right edge just left of the arrow, wherever that reaches to
        val edge = stage.routeLeft(shape) - k.dp(28)
        val wide = (edge - k.dp(Better.SIDE)).toInt().coerceIn(k.dp(220), k.dp(460)); val left = (edge - wide).toInt().coerceAtLeast(k.dp(Better.SIDE))
        if (left != beside.leftMargin || wide != beside.width) { beside.leftMargin = left; beside.width = wide; top.route.turn.layoutParams = beside }
    }

    private val nameGone = Runnable { Better.fade(viewName, false, true) }

    private fun nextView(): Boolean {
        if (pane != null || climateOpen || styled) return false
        val all = HOME_VIEWS.keys.toList()
        when {
            // Off the route's view to the one chosen before; past the last one, back to it
            onRoad -> routeOff = true
            nav != null && !behind && stage.view == all.last() -> routeOff = false
            else -> { homeView = all[(all.indexOf(stage.view) + 1) % all.size]; viewAsked = true; prefs.raw.edit().putString(VIEW, homeView.name).apply() }
        }
        aim(true)
        viewName.text = a.getString(if (onRoad) R.string.nav_route else HOME_VIEWS.getValue(homeView)); Better.fade(viewName, true, true)
        view.removeCallbacks(nameGone); view.postDelayed(nameGone, NAME_MS)
        return true
    }

    init {
        stage.onTap = ::nextView
        view.addView(top.route.turn, beside)
        view.addView(viewName, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = k.dp(Better.BAR_H + 2 * Better.BAR_GAP) })
        aim(false)
    }

    // ── BetterHost ──

    override fun toggleDoors() {
        val was = locked
        doorToggleForTest?.let { it(was); return }
        a.lifecycleScope.launch(Dispatchers.IO) { if (was != null) CarBridge.setDoors(!was) else CarBridge.lockDoors() }
    }

    override fun powerOff() {
        powerOffForTest?.let { it(); return }
        ShortcutsPanel.powerOff(a) { sent -> Toasts.show(a, a.getString(if (sent) R.string.better_car_off_sent else R.string.power_off_driving)) }
    }

    /** Colours and style is open: the car beside it. */
    private var styled = false
    override fun style() { StyleWindow.show(a, look, open = { styled = it; aim(true) }) { stage.repaint() } }

    private fun glow(warm: Boolean?) = warm?.let { Car3dShot.Cabin(warm = it, power = 1f, face = true, screen = it) }
    override fun cabin(warm: Boolean?) { if (pane == BetterPane.KEEPER) stage.climate(glow(warm)) }

    // Called while the drawers are being made too: nothing is open then
    @Suppress("SENSELESS_COMPARISON")
    override fun looked() { if (tyrePins == null || pane == null) return; if (pane == BetterPane.CAR) aim(true); paintPins() }

    // ── GaugeHost ──

    override val middle: View get() = stage
    override fun preview(on: Boolean, flicked: () -> Unit) {
        if (on) { home(); widget.show(1) }
        widget.gauges.demo = on; widget.gauges.flicked = flicked
    }
    override fun refreshGauges() = widget.gauges.refreshOptions()

    // ── The car, read while the launcher is on the screen ──

    private var started = false
    private var leftAt = 0L

    fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    started = true
                    // Another drive, or long after: the music again
                    if (leftAt != 0L && android.os.SystemClock.elapsedRealtime() - leftAt > LONG_AWAY_MS) widget.show(0, animate = false)
                    widget.shown(pane != BetterPane.MEDIA && !climateOpen); drive.shown(pane == BetterPane.CAR)
                    launch(Dispatchers.IO) { ChargeLimit.follow(a) }
                    launch { ChargeLimit.updates.collect { top.render(car); energy.render(car) } }
                    launch { app.mg4dash.climate.CabinTemp.follow(a) { top.inside(it) } }
                    launch { CarBridge.driveRefused.collect { Toasts.show(a, R.string.dv_not_confirmed) } }
                    launch { CarBridge.state.collect { render(it) } }
                    launch { MediaHub.now.collect { widget.render(it); if (pane == BetterPane.MEDIA) sources.refresh() } }
                    launch { NavRepo.nav.collect { route(it) } }
                    launch { ClimateHold.status.collect { keeper.keeper(it) } }
                    launch { while (true) { delay(20_000); keeper.keeper(ClimateHold.status.value) } }
                    launch { while (true) { top.tick(); delay(1_000) } }
                    launch { while (true) { readTyres(); delay(5_000) } }
                    launch { while (true) { power(); delay(500) } }
                    launch { while (true) { if (pane == BetterPane.ENERGY) energy.props(withContext(Dispatchers.IO) { energy.read() }); delay(1_500) } }
                    launch { while (true) { if (pane == BetterPane.APPS) apps.show(withContext(Dispatchers.IO) { apps.read() }); delay(700) } }
                    launch { performance() }
                    launch { motion() }
                    while (true) { around(); delay(POLL_MS) }
                } finally {
                    started = false; leftAt = android.os.SystemClock.elapsedRealtime()
                    widget.shown(false); drive.shown(false)
                }
            }
        }
    }

    internal fun render(s: VehicleState) {
        car = s
        top.render(s); bottom.render(s); widget.render(s); drive.render(s); energy.render(s); keeper.render(s); apps.render(s)
        if (climateOpen) climate.render(s)
        stage.plugged(PlugState.from(s))
        turn()
        paintPins()
    }

    /** Seen from behind once plugged in or in reverse, from the front again after; a side chosen by hand is left alone until then. */
    private fun turn() {
        val now = VehicleState.isPlugged(car.chargeStatus) || gear == CarReadings.GEAR_R
        if (now == behind) return
        behind = now; viewAsked = false
        aim(true)
    }

    /** The readout in the corner: read only while it is wanted and the launcher is on the screen. */
    private suspend fun performance() {
        if (!prefs.raw.getBoolean(HeadPerf.KEY, false)) { top.perf(null); return }
        val perf = HeadPerf()
        while (true) { top.perf(withContext(Dispatchers.IO) { perf.read(android.os.SystemClock.elapsedRealtime()) }); delay(1_000) }
    }

    private class Reading(val gun: Boolean?, val kw: Float?)

    private suspend fun power() {
        val r = withContext(Dispatchers.IO) {
            if (BuildConfig.MOCK) return@withContext Reading(true, CarReadings.debugLiveKw?.takeIf { it != 0f })
            fun <T> tried(read: () -> T): T? = try { read() } catch (_: Exception) { null }
            val volts = tried { CarProps.getFloat(CarProps.BMS_PACK_VOL) }?.takeIf { it in 100f..900f }
            val amps = tried { CarProps.getFloat(CarProps.BMS_PACK_CRNT) }?.takeIf { it.isFinite() }
            Reading(tried { CarBridge.chargeLockLocked() }, if (volts != null && amps != null) volts * amps / 1000f else null)
        }
        kw = r.kw ?: 0f; gun = r.gun
        val now = r.kw
        val drawn = if (now == null || VehicleState.isPlugged(car.chargeStatus)) 0f
            else (now / (if (now > 0) DriftGaugeMath.PowerScale.of(prefs).maxDrawKw else 60f)).coerceIn(-1f, 1f)
        val soc = (TrueSocStore.shownPercent(car) ?: 0) / 100f
        val limit = if (ChargeLimit.offered(a)) ChargeLimit.shown(a, null).takeIf { it in 40..100 }?.let { it / 100f } else null
        stage.car3d.studio(drawn, soc, car.driverTemp?.takeIf { car.hvacOn == true }?.let { it >= 22f })
        stage.car3d.energy(soc, limit, energy.heating, fast = false, drive = drawn)
        if (pane == BetterPane.ENERGY) { energy.power(r.kw, r.gun); paintPins() }
    }

    /** The gear, the lights, the windows and the doors, off the main thread. */
    private suspend fun around() {
        class Now(val gear: Int?, val lights: Boolean, val windows: List<Float?>, val locked: Boolean?, val doors: List<Boolean?>)
        val none = listOf(null, null, null, null)
        val n = withContext(Dispatchers.IO) {
            if (BuildConfig.MOCK) return@withContext Now(VehicleActivity.MOCK_GEAR, VehicleActivity.MOCK_LIGHTS, VehicleActivity.MOCK_WINDOWS, VehicleActivity.MOCK_LOCKED, VehicleActivity.MOCK_DOORS)
            fun <T> tried(or: T, read: () -> T): T = try { read() } catch (_: Exception) { or }
            // VEH_SIDE_LGHT: 0 = off, anything else = on
            Now(tried(null) { ReadyState.gearRaw() }, tried(false) { CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" } },
                tried(none) { CarWindows.positions() }, tried(null) { CarBridge.doorsLocked() }, tried(none) { CarBridge.doorsOpen() })
        }
        gear = n.gear; turn()
        stage.lit(n.lights); stage.windows(n.windows); stage.doors(n.doors)
        if (locked != null && n.locked != null && n.locked != locked) stage.car3d.flashHazard(2)
        locked = n.locked
        drive.locked(n.locked); drive.gear(n.gear)
        val open = n.windows.any { (it ?: 0f) > .02f }
        apps.openings(n.gear, n.locked, open)
        keeper.openings(n.locked, open, BuildConfig.MOCK || CarWindows.available)
    }

    private suspend fun motion() {
        var braking = false
        try {
            while (true) {
                if (!VehicleActivity.motionOn(a)) { stage.still(); braking = false }
                else {
                    val (turn, speed, pedal) = VehicleActivity.motionReader()
                    braking = CarMotion.brakeOf(pedal, braking)
                    stage.follow(speed, gear == CarReadings.GEAR_R, CarMotion.signalOf(turn), braking)
                    stage.steer(withContext(Dispatchers.IO) {
                        if (BuildConfig.MOCK) VehicleActivity.MOCK_STEER_DEG?.let { Math.toRadians(it.toDouble()).toFloat() }
                        else try { CarBridge.steerAngleRad() } catch (_: Exception) { null }
                    })
                }
                delay(CarReadings.MOTION_MS)
            }
        } finally { stage.still() }
    }

    /** Pressure (kPa), temperature (°C) and the sensor's state: FL, FR, RL, RR. */
    private suspend fun readTyres() {
        val data = withContext(Dispatchers.IO) { (0..3).map { i -> Triple(CarProps.getInt(0x21401553 + i), CarProps.getInt(0x2140155b + i), CarProps.getInt(0x21401557 + i)) } }
        data.forEachIndexed { i, (kpa, temp, state) ->
            val pressure = kpa?.takeIf { it in 50..600 }
            tyre(i, pressure?.let { Units.pressureText(a, it) } ?: "—", temp?.takeIf { it in -40..150 }, TyreStatus.from(pressure, state))
        }
        paintPins()
    }

    internal fun tyre(i: Int, pressure: String, temp: Int?, condition: TyreStatus) {
        tyreNow[i] = Tyre(pressure, condition)
        drive.tyre(i, pressure, temp, condition)
    }

    private companion object {
        const val POLL_MS = 750L
        const val VIEW = "better_car_view"
        const val NAME_MS = 1_600L
        val HOME_VIEWS = linkedMapOf(HeroView.HOME to R.string.better_view_front, HeroView.CRUISE to R.string.better_view_cruise,
            HeroView.WHEEL to R.string.better_view_wheel, HeroView.LAUNCH to R.string.better_view_launch)
        /** Off the screen for longer than this, the widget is back on the music. */
        const val LONG_AWAY_MS = 600_000L
    }
}
