package app.mg4dash.pages

import android.view.Gravity
import android.view.View
import app.mg4dash.ui.FitText
import app.mg4dash.ui.SimpleBoard
import app.mg4dash.ui.Windows
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.energy.EnergyMonitor
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.system.Prefs
import app.mg4dash.ui.LineChart
import app.mg4dash.ui.PageActivity
import app.mg4dash.ui.Soft
import app.mg4dash.ui.Themes
import app.mg4dash.ui.caps
import app.mg4dash.ui.corners
import app.mg4dash.ui.edge
import app.mg4dash.ui.titleSpacing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Energy page: charging (limit, current, start/stop), schedule, V2L and
 * consumption. Settings written to the same properties as the SAIC Energy app (EH32 EU).
 */
class EnergyActivity : PageActivity() {
    companion object {
        private const val V2L_CONFIRM_MS = 10_000L
        /** The motor at full power: as much light as the X-ray car has. */
        private const val DRIVE_KW = 80f
        /** Fast power refresh in 3D X-ray mode so motor/battery pulses react smoothly. */
        private const val XRAY_POWER_MS = 500L
        /** Emulator / test overrides for X-ray live power & DC fast-charge plug. */
        @JvmField var MOCK_PACK_KW: Float? = null
        @JvmField var MOCK_DC_PLUG: Boolean = false
    }
    /** Laid out to the screen's size: not enlarged in Grand affichage (28/11). */
    override val enlargedWhenBig: Boolean get() = false
    /** Around the 3D car: always dark. */
    override val alwaysDark: Boolean get() = true
    internal var hero: app.mg4dash.ui.HeroBoard? = null
        private set
    internal var heroPins: app.mg4dash.ui.HeroPins? = null
        private set
    internal val heroSide = app.mg4dash.ui.HeroSideController(start = app.mg4dash.ui.HeroSide.KEEPER)
    private var batteryPin: app.mg4dash.ui.HeroPins.Pin? = null
    private var motorPin: app.mg4dash.ui.HeroPins.Pin? = null
    private var portPin: app.mg4dash.ui.HeroPins.Pin? = null
    private var dcPlugged = false
    private var gearNow: Int? = null
    private var lastSignal = app.mg4dash.showroom.CarMotion.Signal.NONE
    private var lastBraking = false
    override val pageTitle get() = getString(R.string.title_energy)
    /** No text smaller than the Vehicle page's drive modes (04/12). */
    override val minTextSp: Float get() = app.mg4dash.ui.MinText.PAGE_SP
    override val page = app.mg4dash.ui.Dock.Page.ENERGY

    private lateinit var prefs: Prefs
    // Recharge
    private lateinit var soc: TextView
    private lateinit var range: TextView
    private lateinit var status: TextView
    private lateinit var power: TextView
    private lateinit var action: TextView
    /** The value on the limit's button, null: no limit on this page ([limitBuilt]). */
    private var limitValue: TextView? = null
    private lateinit var setCurrent: (Int?) -> Unit
    private lateinit var currentTitle: TextView
    private lateinit var currentRow: android.view.View
    private lateinit var heating: TextView
    private lateinit var gunLock: TextView
    // Programmation
    private lateinit var schedule: TextView
    private lateinit var finish: TextView
    private lateinit var startTime: TextView
    private lateinit var endTime: TextView
    // V2L
    private lateinit var v2lStatus: TextView
    private lateinit var setV2l: (Int?) -> Unit
    private lateinit var v2lAction: TextView
    private var v2lWanted: Boolean? = null
    private var v2lWantedUntil = 0L
    // Conso
    private lateinit var setPeriod: (Int?) -> Unit
    private lateinit var consTotal: TextView
    private lateinit var legend: LinearLayout
    /** The legend's lines shown (names) and their figures, kept from one refresh to the next. */
    private var legendNames: List<String>? = null
    private val legendValues = ArrayList<TextView>()
    private lateinit var regenLabel: TextView
    private lateinit var regen: TextView
    private lateinit var chart: LineChart

    /** What the X-ray car shows: the charge (%), the limit marked on the battery, its heating. */
    internal var carSoc = 0f
        private set
    internal var carLimit: Int? = null
        private set
    private var carHeat = false
    private lateinit var v2lBox: LinearLayout
    private lateinit var v2lInfo: List<TextView>
    private var v2lStopPct: Int? = null
    private var limitTitle: TextView? = null
    private var v2lStopTitle: TextView? = null

    /** What is sent to the car stays in the car's %: said beside the charge and V2L limits while True SOC is on. */
    private fun carScaleTitles() {
        val tag = if (app.mg4dash.system.TrueSocStore.on) " " + getString(R.string.tsoc_car_suffix) else ""
        limitTitle?.text = getString(R.string.en_limit) + tag.caps(this)
        v2lStopTitle?.text = getString(R.string.en_v2l_stop_at) + tag
    }
    private var packKw: Float? = null

    /** The adapter plugged in: what is left before the automatic stop. */
    private fun paintV2lBottom(s: VehicleState) {
        val adapter = VehicleState.isDischargeMode(s.chargeStatus)
        v2lBox.visibility = if (adapter) View.VISIBLE else View.INVISIBLE
        if (!VehicleState.isDischarging(s) && !adapter) return
        val stop = v2lStopPct
        val soc = s.batteryPercent
        val left = if (soc != null && stop != null) (soc - stop).coerceAtLeast(0) else null
        val kwh = left?.let { it * app.mg4dash.system.Prefs(this).batteryKwh / 100f }
        val kw = packKw?.let { kotlin.math.abs(it) }?.takeIf { it >= .1f }
        v2lInfo[0].text = left?.let { "$it %" } ?: "—"
        v2lInfo[1].text = kwh?.let { String.format(Locale.getDefault(), "≈ %.0f kWh", it) } ?: "—"
        v2lInfo[2].text = if (kwh != null && kw != null) (kwh / kw * 60).toInt().let { m -> "≈ " + getString(R.string.cc_dur_hm, m / 60, m % 60) } else "—"
    }


    private var period = 0          // 0 = since the charge, 1 = current trip, 2 = last 1,000 km
    private var reser: Int? = null
    private var stH = 22; private var stM = 0; private var spH = 6; private var spM = 0

    private val limits = ChargeLimit.CHOICES
    /** Built with the charge limit: the battery may be recognized once the page is open ([renderProps]). */
    private var limitBuilt = false
    private val v2ls = listOf(20, 30, 40, 50, 60, 70, 80)
    private fun currentLabels() = listOf("6 A", "8 A", "16 A", getString(R.string.en_max))
    private fun chooseLimit(percent: Int) { ChargeLimit.set(this, percent); renderLimit(); refreshProps() }
    private fun pickLimit() { Windows.pick(this, getString(R.string.en_limit), limits.map { "$it %" }, selected = limits.indexOf(prefs.chargeLimit)) { chooseLimit(limits[it]) } }
    private fun chooseCurrent(i: Int) {
        CarProps.setInt(CarProps.ALTNG_CHRG_CRNT, i + 1, "AC current"); refreshProps()
    }
    private fun chooseV2l(i: Int) {
        CarProps.setInt(CarProps.V2X_SP_SOC, CarProps.v2lCode(v2ls[i]), "V2L threshold ${v2ls[i]} %"); refreshProps()
    }

    override fun buildBody() {
        prefs = Prefs(this)
        limitBuilt = ChargeLimit.offered(this)
        // Battery heating while driving (same setting as the SAIC Energy app)
        heating = kit.toggleTile(getString(R.string.en_heating), heat = true) {
            // Write 1 = on, 2 = off (like the SAIC app); reading returns 0 when on
            val on = heating.isSelected
            CarProps.setInt(CarProps.DRVNG_PTC_HEAT, if (on) 2 else 1, "battery heating")
            heatWanted = !on; heatWantedAt = android.os.SystemClock.elapsedRealtime()
            // Reread after 3 s, like the stock apps: the battery takes 2 to 3 s to return its new state
            heating.postDelayed({ refreshProps() }, 3000)
        }.apply { textSize = 18f; setPadding(kit.dp(20), 0, kit.dp(20), 0) }

        action = kit.toggleTile("—") { onMainAction() }.apply { textSize = 19f; titleSpacing = .08f; Soft.button(this) }
        gunLock = kit.toggleTile(getString(R.string.en_gun_unlock)) {
            CarBridge.toggleChargeLock(); gunLock.postDelayed({ refreshProps() }, 1500)
        }.apply { textSize = 16f; setPadding(kit.dp(18), 0, kit.dp(18), 0); visibility = android.view.View.GONE }
        schedule = kit.toggleTile(getString(R.string.en_schedule)) {
            val on = reser == 1 || reser == 3
            CarProps.setInt(CarProps.RESER_CTRL, if (on) 2 else 1, "schedule"); refreshProps()
        }
        finish = kit.toggleTile(getString(R.string.en_finish)) {
            CarProps.setInt(CarProps.RESER_CTRL, if (reser == 3) 1 else 3, "continue after end time"); refreshProps()
        }
        v2lAction = kit.toggleTile(getString(R.string.en_v2l_start), heat = true) {
            val s = CarBridge.state.value
            val on = !v2lShownOn(s)
            if (on) CarBridge.startV2L() else CarBridge.stopV2L()
            // The car confirms within a few seconds: the button changes at once
            v2lWanted = on; v2lWantedUntil = android.os.SystemClock.uptimeMillis() + V2L_CONFIRM_MS
            paintV2l(s)
        }.apply { textSize = 18f }
        period = prefs.consumptionPeriod.coerceIn(0, 2)
        chart = LineChart(this).apply {
            labelSp = app.mg4dash.ui.MinText.PAGE_SP
            // Long press on the curve: erase it (#44)
            setOnLongClickListener { app.mg4dash.ui.ConsumptionCard.confirmClear(this@EnergyActivity, this, period); true }
        }
        buildHero()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.mg4dash.energy.ConsumptionCurve.curves.collect { renderHistory() } }
                launch { app.mg4dash.energy.ChargeLog.live.collect { renderCharges(); showCar() } }
                launch { app.mg4dash.energy.ChargeLog.history.collect { renderCharges() } }
                launch { watchXrayMotion() }
                launch { watchXrayPower() }
                while (true) { refreshProps(); delay(2_000) }
            }
        }
        renderLimit()
    }

    private lateinit var board: SimpleBoard
    private var endRow: LinearLayout? = null
    private var breakdown: LinearLayout? = null
    private var simpleLimit: SimpleBoard.Line? = null
    private var manageV2l: TextView? = null

    // ── The X-ray car, and the panels in one card ──

    /** The range once more, on the battery's page. */
    private lateinit var rangeCopy: TextView

    private fun buildHero() {
        board = SimpleBoard(this)
        listOf(action, heating, gunLock, schedule, finish, v2lAction).forEach {
            it.titleSpacing = 0f
            it.setPadding(kit.dp(12), 0, kit.dp(12), 0)
            FitText.apply(it, 31f, 20f, lines = 2, wrapBelow = 24f)
        }
        status = kit.text("", 26f)
        soc = kit.text("—", 34f).apply { setTextColor(Themes.energy(context)) }
        range = kit.text("—", 26f)
        power = kit.text("", 20f, R.color.text_sub)
        val scene = app.mg4dash.ui.HeroStage(this, kit, app.mg4dash.showroom.CarLook(this), {}, xray = true, onLongPress = { openBattery() })
        val pins = app.mg4dash.ui.HeroPins(this, scene)
        heroPins = pins
        batteryPin = pins.add(0f, .28f, -.05f, offsetYDp = 10f) { openBattery() }
        motorPin = pins.add(0f, .42f, -1.32f, offsetYDp = -22f) { hero?.openPage(R.string.tr_col_cons) }
        portPin = pins.add(.95f, .96f, -1.60f, floatArrayOf(.85f, .25f, -.45f), offsetYDp = -20f) {
            if (VehicleState.isDischargeMode(CarBridge.state.value.chargeStatus)) showV2l() else hero?.openPage(R.string.vh_charge)
        }
        chargesBox = buildCharges()
        val pages = listOf(
            app.mg4dash.ui.HeroBoard.Page(R.drawable.ic_bolt, R.string.vh_charge, simpleCharge(), R.string.hero_tab_charge),
            app.mg4dash.ui.HeroBoard.Page(R.drawable.ic_calendar, R.string.simple_schedule, simpleSchedule(), R.string.hero_tab_sched),
            app.mg4dash.ui.HeroBoard.Page(R.drawable.ic_sc_v2l, R.string.chg_v2l, simpleV2l(), R.string.hero_tab_v2l),
            app.mg4dash.ui.HeroBoard.Page(R.drawable.ic_cons_live, R.string.tr_col_cons, simpleConsumption(), R.string.hero_tab_usage),
            app.mg4dash.ui.HeroBoard.Page(R.drawable.ic_chrono, R.string.chg_tab, chargesBox, R.string.hero_tab_log),
            app.mg4dash.ui.HeroBoard.Page(R.drawable.ic_battery, R.string.hero_battery, heroBattery(), R.string.hero_tab_battery),
        )
        pages.forEach { FitText.shrink(it.view, .78f); app.mg4dash.ui.HeroGlass.dress(it.view) }
        val under = kit.column().apply {
            background = app.mg4dash.ui.HeroGlass.of(this@EnergyActivity, 14)
            gravity = Gravity.CENTER
            setPadding(kit.dp(22), kit.dp(8), kit.dp(22), kit.dp(8))
            addView(kit.row().apply {
                gravity = Gravity.CENTER
                addView(status); addView(soc, kit.lp(-2, -2, l = 24)); addView(range, kit.lp(-2, -2, l = 16))
            }, kit.lp(-2, -2))
            addView(power, kit.lp(-2, -2, t = 6))
        }
        hero = app.mg4dash.ui.HeroBoard(this, scene, pages, under, underDp = 86).also {
            it.opened = { showCharges(it.pages[it.index].title == R.string.chg_tab) }
        }
        hero!!.mount(body)
        showCar()
        if (VehicleState.isDischargeMode(CarBridge.state.value.chargeStatus)) showV2l()
        carScaleTitles()
    }

    /** The battery itself: how full, how far, its health; its settings. */
    private fun heroBattery(): View {
        val panel = kit.column()
        fun value() = board.label(0, 30f).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        rangeCopy = value()
        batteryButton = value().apply { setTextColor(Themes.energy(context)) }
        for ((name, v) in listOf(R.string.hero_range_left to rangeCopy, R.string.hero_health to batteryButton)) {
            val line = kit.row()
            line.addView(board.label(name, 28f, R.color.text_sub), kit.lp(0, -1, 1f))
            line.addView(v, kit.lp(0, -1, 1f))
            panel.addView(line, kit.lp(-1, kit.dp(64)))
        }
        panel.addView(board.button(R.string.simple_battery) { openBattery() }, kit.lp(-1, kit.dp(84), t = 12))
        updateBattery()
        return panel
    }

    /** Live motion, reverse gear, lights and steering on the X-ray car. */
    private suspend fun watchXrayMotion() {
        var braking = false
        try {
            while (true) {
                val scene = hero?.stage
                if (scene == null || !VehicleActivity.motionOn(this)) {
                    scene?.still(); braking = false; lastBraking = false; lastSignal = app.mg4dash.showroom.CarMotion.Signal.NONE
                } else {
                    val (turn, speedNow, pedal) = VehicleActivity.motionReader()
                    braking = app.mg4dash.showroom.CarMotion.brakeOf(pedal, braking)
                    val (gear, lights, steer) = withContext(Dispatchers.IO) {
                        val g = if (app.mg4dash.BuildConfig.MOCK) VehicleActivity.MOCK_GEAR else try { app.mg4dash.car.ReadyState.gearRaw() } catch (_: Exception) { null }
                        val l = if (app.mg4dash.BuildConfig.MOCK) VehicleActivity.MOCK_LIGHTS else try {
                            CarProps.readAny(VehicleActivity.SIDE_LIGHTS).let { it.isNotEmpty() && it != "0" && it != "false" }
                        } catch (_: Exception) { false }
                        val st = if (app.mg4dash.BuildConfig.MOCK) VehicleActivity.MOCK_STEER_DEG?.let { Math.toRadians(it.toDouble()).toFloat() }
                            else try { CarBridge.steerAngleRad() } catch (_: Exception) { null }
                        Triple(g, l, st)
                    }
                    gearNow = gear
                    val reverse = gear == app.mg4dash.car.CarReadings.GEAR_R
                    val signal = app.mg4dash.showroom.CarMotion.signalOf(turn)
                    lastSignal = signal
                    lastBraking = braking
                    scene.lit(lights)
                    scene.steer(steer)
                    scene.follow(speedNow, reverse, signal, braking)
                    val s = CarBridge.state.value
                    if (heroSide.update(gear, speedNow ?: s.speedKmh, VehicleState.isPlugged(s.chargeStatus), false)) {
                        scene.face(heroSide.side)
                    }
                }
                delay(app.mg4dash.car.CarReadings.MOTION_MS)
            }
        } finally { hero?.stage?.still() }
    }

    /** Faster 500 ms power + DC plug polling in 3D X-ray mode. */
    private suspend fun watchXrayPower() {
        while (true) {
            val (kw, dc) = withContext(Dispatchers.IO) {
                val dcNow = if (app.mg4dash.BuildConfig.MOCK) MOCK_DC_PLUG else try { CarBridge.dcPlugged() } catch (_: Exception) { false }
                val kwNow = if (app.mg4dash.BuildConfig.MOCK && MOCK_PACK_KW != null) MOCK_PACK_KW
                else {
                    val v = try { CarProps.getFloat(CarProps.BMS_PACK_VOL) } catch (_: Exception) { null }
                    val a = try { CarProps.getFloat(CarProps.BMS_PACK_CRNT) } catch (_: Exception) { null }
                    if (v != null && a != null) v * a / 1000f else null
                }
                kwNow to dcNow
            }
            if (kw != null) packKw = kw
            dcPlugged = dc
            showCar()
            delay(XRAY_POWER_MS)
        }
    }

    /** What the 3D car shows of all this. */
    private fun showCar() {
        val scene = hero?.stage ?: return
        val s = CarBridge.state.value
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        scene.plugged(app.mg4dash.showroom.PlugState.from(s))
        val kw = packKw?.takeIf { !plugged } ?: 0f
        val live = app.mg4dash.energy.ChargeLog.live.value?.kind
        val fast = live == app.mg4dash.energy.ChargeKind.DC || dcPlugged
        val driveKw = if ((s.speedKmh ?: 0f) < 1f) 0f else kw
        scene.car3d.energy(carSoc / 100f, carLimit?.takeIf { it in 1..99 }?.let { it / 100f }, carHeat, fast,
            // Standing still, what the cabin draws is not the motor's
            driveKw / DRIVE_KW)
        scene.follow(s.speedKmh, gearNow == app.mg4dash.car.CarReadings.GEAR_R, lastSignal, lastBraking)
        if (heroSide.update(gearNow, s.speedKmh, plugged, false)) scene.face(heroSide.side)

        // 3D-projected X-ray pins: battery pack, rear motor, charge port
        val socText = VehicleState.socLabel(s) ?: if (carSoc > 0f) "${Math.round(carSoc)} %" else null
        val batText = listOfNotNull(socText, if (carHeat) getString(R.string.hero_pin_heating) else null).joinToString(" · ")
        batteryPin?.update(batText.ifEmpty { null }, if (carHeat) kit.color(R.color.accent_heat) else Themes.energy(this), urgent = carHeat)
        val motorText = if (!plugged && kotlin.math.abs(driveKw) >= .5f) {
            val sign = if (driveKw < 0f) "−" else "+"
            "$sign${String.format(Locale.getDefault(), "%.1f", kotlin.math.abs(driveKw))} kW"
        } else null
        motorPin?.update(motorText, if (driveKw < 0f) Themes.energy(this) else kit.color(R.color.accent_heat))
        val portText = if (!plugged) null else {
            val absKw = packKw?.let { kotlin.math.abs(it) }?.takeIf { it >= .1f }
            val prefix = when {
                VehicleState.isDischargeMode(s.chargeStatus) -> getString(R.string.chg_v2l)
                fast -> "DC"
                else -> "AC"
            }
            val kwPart = absKw?.let { "${String.format(Locale.getDefault(), "%.1f", it)} kW" }
            val etaPart = s.chargeRemainMin?.takeIf { VehicleState.isCharging(s.chargeStatus) && it in 1..2000 }?.let { getString(R.string.cc_dur_hm, it / 60, it % 60) }
            listOfNotNull(prefix, kwPart, etaPart).joinToString(" · ")
        }
        val portAccent = when {
            VehicleState.isDischargeMode(s.chargeStatus) -> kit.color(R.color.accent_heat)
            VehicleState.isCharging(s.chargeStatus) -> Themes.energy(this)
            else -> null
        }
        portPin?.update(portText, portAccent, urgent = VehicleState.isCharging(s.chargeStatus) || VehicleState.isDischarging(s))
    }

    private fun showV2l() { hero?.openPage(R.string.chg_v2l) }

    private fun simpleCharge(): View {
        val panel = kit.column()
        panel.addView(action, kit.lp(-1, 0, 1.15f))
        manageV2l = board.button(R.string.simple_manage_v2l) { showV2l() }.apply { visibility = View.GONE }
        panel.addView(manageV2l, kit.lp(-1, 0, 1.15f))
        if (limitBuilt) {
            val limit = board.Line(R.string.en_limit) { pickLimit() }
            simpleLimit = limit
            limitTitle = limit.name; limitValue = limit.value
            panel.addView(limit.view, kit.lp(-1, 0, 1f, t = 10))
        }
        currentTitle = board.label(R.string.en_ac_current, 27f, R.color.text_sub)
        panel.addView(currentTitle, kit.lp(-1, kit.dp(36), t = 4))
        setCurrent = board.options(panel, currentLabels(), pick = ::chooseCurrent)
        currentRow = panel.getChildAt(panel.childCount - 1)
        panel.addView(heating, kit.lp(-1, 0, 1f, t = 10))
        panel.addView(gunLock, kit.lp(-1, 0, 1f, t = 10))
        return panel
    }

    private fun simpleSchedule(): View {
        val panel = kit.column()
        panel.addView(schedule, kit.lp(-1, 0, 1f))
        fun row(start: Boolean): TextView {
            val r = kit.row()
            if (!start) endRow = r
            r.addView(board.label(if (start) R.string.en_start else R.string.en_end), kit.lp(0, -1, 1f))
            fun step(d: Int) = kit.roundButton(if (d < 0) R.drawable.ic_minus else R.drawable.ic_plus, 60) { shiftTime(start, d) }
            val time = board.button(0) { pickTime(start) }
            FitText.apply(time, 42f, 23f)
            r.addView(step(-30))
            r.addView(time, kit.lp(kit.dp(128), kit.dp(60), l = 9, r = 9))
            r.addView(step(30))
            panel.addView(r, kit.lp(-1, 0, 1.15f, t = 10))
            return time
        }
        startTime = row(true); endTime = row(false)
        panel.addView(finish, kit.lp(-1, 0, 1f, t = 12))
        return panel
    }

    private fun simpleV2l(): View {
        val panel = kit.column()
        v2lStatus = board.label(0, 27f, R.color.text_sub, 2)
        panel.addView(v2lStatus, kit.lp(-1, kit.dp(52)))
        v2lStopTitle = board.label(R.string.en_v2l_stop_at, 28f)
        panel.addView(v2lStopTitle, kit.lp(-1, kit.dp(34)))
        setV2l = board.options(panel, v2ls.map { "$it%" }, pick = ::chooseV2l)
        v2lBox = kit.column()
        v2lInfo = listOf(R.string.sr_v2l_usable, R.string.sr_v2l_energy, R.string.sr_v2l_time).map { label ->
            val r = kit.row()
            r.addView(board.label(label, 25f, R.color.text_sub), kit.lp(0, -1, 1.4f))
            val v = board.label(0, 28f).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            r.addView(v, kit.lp(0, -1, 1f))
            v2lBox.addView(r, kit.lp(-1, 0, 1f))
            v
        }
        panel.addView(v2lBox, kit.lp(-1, kit.dp(114), t = 12))
        panel.addView(v2lAction, kit.lp(-1, kit.dp(64), t = 8))
        return panel
    }

    private lateinit var batteryButton: TextView
    private fun openBattery() {
        app.mg4dash.cards.CardWindows.battery(this) { updateBattery(); carScaleTitles(); render(CarBridge.state.value) }
    }
    private fun updateBattery() {
        val bc = app.mg4dash.energy.BatteryCapacity
        bc.apply(this)
        val health = bc.health(this)?.let { String.format(Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
        batteryButton.text = health
    }

    private fun simpleConsumption(): View {
        val panel = kit.column()
        val labels = listOf(R.string.en_since_charge, R.string.en_trip, R.string.en_last_year).map { getString(it) }
        val select = board.button(0) {
            Windows.pick(this, getString(R.string.wc_consumption), labels, selected = period) { selected ->
                period = selected; prefs.consumptionPeriod = period; setPeriod(period); refreshProps(); renderHistory()
            }
        }
        setPeriod = { select.text = "%s  ▾".format(labels[it ?: 0]) }
        setPeriod(period)
        panel.addView(select, kit.lp(-1, kit.dp(50)))
        val amounts = kit.row()
        consTotal = board.label(0, 35f)
        regen = board.label(0, 34f).apply { setTextColor(Themes.energy(context)) }
        regenLabel = board.label(R.string.sw_recovering, 24f, R.color.text_sub)
        for ((label, value) in listOf(board.label(R.string.sw_drawn, 24f, R.color.text_sub) to consTotal, regenLabel to regen)) {
            val col = kit.column()
            col.addView(label, kit.lp(-1, kit.dp(26))); col.addView(value, kit.lp(-1, 0, 1f))
            amounts.addView(col, kit.lp(0, -1, if (value === consTotal) .82f else 1.18f))
        }
        panel.addView(amounts, kit.lp(-1, kit.dp(64), t = 8))
        breakdown = kit.row()
        panel.addView(breakdown, kit.lp(-1, kit.dp(10), t = 6))
        legend = kit.column()
        panel.addView(legend, kit.lp(-1, 0, 1f, t = 9))
        val graph = kit.row().apply {
            setBackgroundResource(R.drawable.bg_button)
            setOnClickListener { expandGraph() }
            setOnLongClickListener { chart.performLongClick() }
        }
        FitText.together(listOf(consTotal, regen))
        chart.setOnClickListener { expandGraph() }
        graph.addView(board.label(R.string.simple_graph, 28f, lines = 2).apply { gravity = Gravity.CENTER }, kit.lp(0, -1, .75f))
        panel.addView(graph, kit.lp(-1, kit.dp(60), t = 8))
        return panel
    }

    private fun expandGraph() {
        val detail = kit.column()
        val full = LineChart(this).apply {
            labelSp = 24f
            setOnLongClickListener { app.mg4dash.ui.ConsumptionCard.confirmClear(this@EnergyActivity, this, period); true }
        }
        val note = board.label(0, 26f, R.color.text_sub, 2)
        detail.addView(full, kit.lp(-1, kit.dp(352)))
        detail.addView(note, kit.lp(-1, kit.dp(74)))
        val job = lifecycleScope.launch { app.mg4dash.energy.ConsumptionCurve.curves.collect { fillGraph(full, note) } }
        Windows.show(this, getString(R.string.wc_consumption), detail, widthDp = 1480) { job.cancel() }
    }

    private fun updateShares(parts: List<Pair<Float, Int>>) {
        val bar = breakdown ?: return
        if (bar.tag == parts) return
        bar.tag = parts
        bar.removeAllViews()
        for ((weight, color) in parts) if (weight > 0) {
            bar.addView(View(this).apply { setBackgroundColor(color) }, kit.lp(0, -1, weight))
        }
    }

    // ── Charges tab (design A2, 01/12/2026) ──

    private lateinit var chargesBox: LinearLayout
    private var charges = false
    private lateinit var liveBox: LinearLayout
    private lateinit var liveTitle: TextView
    private lateinit var liveKw: TextView
    private lateinit var liveSub: TextView
    private lateinit var liveChart: app.mg4dash.ui.ChargeChart
    private lateinit var recentList: LinearLayout

    private fun showCharges(on: Boolean) {
        charges = on
        if (::chargesBox.isInitialized) chargesBox.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
        if (on) renderCharges()
    }

    private fun buildCharges(): LinearLayout {
        val box = kit.column().apply { visibility = android.view.View.GONE }
        liveBox = kit.row().apply {
            setPadding(kit.dp(14), kit.dp(10), kit.dp(10), kit.dp(10))
            setOnClickListener { app.mg4dash.ui.ChargeCard.open(this@EnergyActivity) }
        }
        val txt = kit.column()
        liveTitle = kit.text("", 16f).apply { titleSpacing = .12f; typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
        liveKw = kit.text("", 30f)
        liveSub = kit.text("", 18f, R.color.text_sub)
        txt.addView(liveTitle); txt.addView(liveKw, kit.lp(-2, -2, t = 4)); txt.addView(liveSub, kit.lp(-2, -2, t = 2))
        FitText.apply(liveTitle, 25f, 20f)
        FitText.apply(liveSub, 25f, 20f)
        liveTitle.titleSpacing = 0f
        liveBox.addView(txt, kit.lp(kit.dp(220), -2))
        liveChart = app.mg4dash.ui.ChargeChart(this, mini = true)
        liveBox.addView(liveChart, kit.lp(0, kit.dp(84), 1f, l = 12))
        box.addView(liveBox, kit.lp(-1, -2, b = 12))
        recentList = kit.column()
        box.addView(recentList, kit.lp(-1, 0, 1f, t = 6))
        box.addView(kit.toggleTile(getString(R.string.chg_all_history) + " ›") {
            startActivity(android.content.Intent(this, ChargeHistoryActivity::class.java))
        }.apply { textSize = 27f; titleSpacing = 0f }, kit.lp(-1, kit.dp(60), t = 8))
        return box
    }

    private fun renderCharges() {
        if (!::recentList.isInitialized || !charges) return
        val live = app.mg4dash.energy.ChargeLog.live.value
        liveBox.visibility = if (live != null) android.view.View.VISIBLE else android.view.View.GONE
        if (live != null) {
            val c = app.mg4dash.ui.ChargeChart.color(this, live.kind)
            liveBox.background = android.graphics.drawable.GradientDrawable().apply {
                corners(this@EnergyActivity, kit.dp(14).toFloat()); setColor((c and 0x00FFFFFF) or (0x1E shl 24)); edge(this@EnergyActivity, 1, (c and 0x00FFFFFF) or (0x70 shl 24))
            }
            liveTitle.setTextColor(c)
            // Plugged in but paused or done: the car's state, not "in progress" (01/12/2026)
            val car = CarBridge.state.value
            liveTitle.text = if (app.mg4dash.energy.ChargeLog.flowing(live, car)) getString(R.string.chg_now_kind, app.mg4dash.ui.ChargeText.badge(live.kind))
                else app.mg4dash.ui.ChargeText.badge(live.kind) + " · " + app.mg4dash.car.VehicleState.chargeStatusLabel(car.chargeStatus)
            liveKw.text = app.mg4dash.ui.ChargeText.kw(live.points.lastOrNull()?.kw) + " kW"
            liveSub.text = app.mg4dash.ui.ChargeText.soc((app.mg4dash.energy.ChargeLog.socOf(CarBridge.state.value) ?: live.socEnd)?.let { app.mg4dash.system.TrueSocStore.shown(it) }) + " · " + app.mg4dash.ui.ChargeText.kwhSigned(live)
            liveChart.session = live; liveChart.live = true
        }
        val done = app.mg4dash.energy.ChargeLog.history.value.take(if (live != null) 2 else 3)
        recentList.removeAllViews()
        if (done.isEmpty()) recentList.addView(board.label(R.string.chg_none_yet, 29f, R.color.text_sub, 3).apply { gravity = Gravity.CENTER }, kit.lp(-1, -1))
        done.forEach { s -> recentList.addView(recentRow(s), kit.lp(-1, kit.dp(76), t = 6)) }
        app.mg4dash.ui.HeroGlass.dress(recentList)
    }

    /** A finished session: kind, name and day, its small curve, its kWh. */
    private fun recentRow(s: app.mg4dash.energy.ChargeSession): android.view.View {
        val c = app.mg4dash.ui.ChargeChart.color(this, s.kind)
        val r = kit.row().apply { setOnClickListener { app.mg4dash.ui.ChargeCard.open(this@EnergyActivity, s.id) } }
        r.addView(kit.text(app.mg4dash.ui.ChargeText.badge(s.kind), 14f).apply {
            setTextColor(c); typeface = android.graphics.Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = kit.dp(7).toFloat(); setColor((c and 0x00FFFFFF) or (0x22 shl 24)); edge(this@EnergyActivity, 1, (c and 0x00FFFFFF) or (0x66 shl 24)) }
        }, kit.lp(kit.dp(40), kit.dp(24)))
        val t = kit.column()
        t.addView(kit.text(app.mg4dash.ui.ChargeText.title(this, s), 17f).apply { isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END })
        t.addView(kit.text(java.text.SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(java.util.Date(s.start)), 16f, R.color.text_sub))
        r.addView(t, kit.lp(0, -2, 1f, l = 12))
        val ch = app.mg4dash.ui.ChargeChart(this, mini = true).apply { whole = true }
        r.addView(ch, kit.lp(kit.dp(90), kit.dp(34), l = 8))
        lifecycleScope.launch { ch.session = withContext(Dispatchers.IO) { app.mg4dash.energy.ChargeLog.load(this@EnergyActivity, s.id) } }
        val k = kit.column().apply { gravity = Gravity.END }
        k.addView(kit.text((if (s.kind == app.mg4dash.energy.ChargeKind.V2L) "−" else "+") + app.mg4dash.ui.ChargeText.f1(s.kwh), 18f))
        k.addView(kit.text("kWh", 15f, R.color.text_sub))
        r.addView(k, kit.lp(kit.dp(64), -2, l = 8))
        r.setBackgroundResource(R.drawable.bg_button)
        r.setPadding(kit.dp(12), 0, kit.dp(12), 0)
        r.getChildAt(0).layoutParams = kit.lp(kit.dp(68), kit.dp(44))
        k.layoutParams = kit.lp(kit.dp(94), -2, l = 8)
        for (i in 0..1) {
            FitText.apply(t.getChildAt(i) as TextView, if (i == 0) 28f else 24f, 20f)
            FitText.apply(k.getChildAt(i) as TextView, 24f, 20f)
        }
        return r
    }

    // ── BMS data (read off the main thread) ──

    private data class Props(
        val target: Int?, val current: Int?, val reser: Int?, val st: Pair<Int?, Int?>, val sp: Pair<Int?, Int?>,
        val v2l: Int?, val volt: Float?, val amp: Float?, val cons: FloatArray, val heat: Int? = null,
        val stopReason: Int? = null, val acVolt: Float? = null, val acAmp: Float? = null,
    )

    /** One reading at a time, shown before the next begins: one come late put the old limit back over the one just chosen. */
    private val reader = Mutex()

    private fun refreshProps() {
        lifecycleScope.launch { reader.withLock {
            val p = withContext(Dispatchers.IO) {
                app.mg4dash.energy.ChargeSpeed.readCarCons()
                val chrg = period == 0
                fun f(newId: Int, oldId: Int?) = CarProps.getFloat(newId) ?: oldId?.let { CarProps.getFloat(it) }
                Props(
                    CarProps.getInt(CarProps.CHRG_TRGT_SOC), CarProps.getInt(CarProps.ALTNG_CHRG_CRNT),
                    CarProps.getInt(CarProps.RESER_CTRL),
                    CarProps.getInt(CarProps.RESER_ST_HOUR) to CarProps.getInt(CarProps.RESER_ST_MIN),
                    CarProps.getInt(CarProps.RESER_SP_HOUR) to CarProps.getInt(CarProps.RESER_SP_MIN),
                    CarProps.getInt(CarProps.V2X_SP_SOC),
                    CarProps.getFloat(CarProps.BMS_PACK_VOL), CarProps.getFloat(CarProps.BMS_PACK_CRNT),
                    floatArrayOf(
                        f(if (chrg) CarProps.CONS_TOTAL_AFT_CHRG else CarProps.CONS_TOTAL_AFT_ST, if (chrg) CarProps.OLD_TOTAL_AFT_CHRG else CarProps.OLD_TOTAL_AFT_ST) ?: -1f,
                        f(if (chrg) CarProps.CONS_ATC_AFT_CHRG else CarProps.CONS_ATC_AFT_ST, null) ?: -1f,
                        f(if (chrg) CarProps.CONS_ACCRY_AFT_CHRG else CarProps.CONS_ACCRY_AFT_ST, if (chrg) CarProps.OLD_ACC_AFT_CHRG else CarProps.OLD_ACC_AFT_ST) ?: -1f,
                        f(if (chrg) CarProps.CONS_RGEN_AFT_CHRG else CarProps.CONS_RGEN_AFT_ST, if (chrg) CarProps.OLD_RGEN_AFT_CHRG else CarProps.OLD_RGEN_AFT_ST) ?: -1f,
                    ),
                    CarProps.getInt(CarProps.DRVNG_PTC_HEAT),
                    CarProps.getInt(CarProps.BMS_CHRG_SP_RSN),
                    CarProps.getFloat(CarProps.ONBD_CHRG_AC_VOL), CarProps.getFloat(CarProps.ONBD_CHRG_AC_CRNT),
                )
            }
            renderProps(p)
        } }
    }

    private var heatWanted: Boolean? = null
    private var heatWantedAt = 0L

    private fun renderProps(p: Props) {
        // The battery has just been recognized, or chosen in its window: the page built again with or without the charge
        // limit, once no window is open over it
        if (ChargeLimit.offered(this) != limitBuilt && !isFinishing && !app.mg4dash.ui.Themes.popupOpen(this)) { app.mg4dash.ui.Themes.recreateSmooth(this); return }
        reser = p.reser
        // Right after a touch, the requested state is shown until the battery confirms it (4 s at most):
        // reread too early, the old state brought the button back for a moment
        val read = p.heat?.let { it == 0 }
        val wanted = heatWanted?.takeIf { android.os.SystemClock.elapsedRealtime() - heatWantedAt < 4_000 && it != read }
        if (read == heatWanted) heatWanted = null
        heating.isSelected = wanted ?: (p.heat == 0)
        val locked = CarBridge.chargeLockLocked()
        gunLock.visibility = if (locked != null && VehicleState.isPlugged(CarBridge.state.value.chargeStatus)) android.view.View.VISIBLE else android.view.View.GONE
        gunLock.isSelected = locked == true
        gunLock.text = getString(if (locked == false) R.string.en_gun_lock else R.string.en_gun_unlock)
        heating.isEnabled = p.heat != null
        carHeat = heating.isSelected
        renderLimit(CarProps.targetSocPercent(p.target))
        setCurrent(p.current?.minus(1))
        val on = p.reser == 1 || p.reser == 3
        schedule.isSelected = on
        finish.isSelected = p.reser == 3
        finish.isEnabled = on
        endRow?.visibility = if (p.reser == 3) View.INVISIBLE else View.VISIBLE
        // Time just set: the car's reread is ignored for a moment (as for the climate),
        // otherwise the display returned to the old time until the car took the new one
        val now = android.os.SystemClock.uptimeMillis()
        if (now >= holdStartUntil) {
            p.st.first?.let { stH = it }; p.st.second?.let { stM = it }
            startTime.text = if (p.st.first != null) hhmm(stH, stM) else "--:--"
        }
        if (now >= holdEndUntil) {
            p.sp.first?.let { spH = it }; p.sp.second?.let { spM = it }
            endTime.text = when {
                p.reser == 3 -> getString(R.string.en_limit_word)
                p.sp.first != null -> hhmm(spH, spM)
                else -> "--:--"
            }
        }
        val v2lPct = CarProps.v2lPercent(p.v2l)
        v2lStopPct = v2lPct
        setV2l(v2lPct?.let { v2ls.indexOf(it) })
        val kw = if (app.mg4dash.BuildConfig.MOCK && MOCK_PACK_KW != null) MOCK_PACK_KW
            else if (p.volt != null && p.amp != null) p.volt * p.amp / 1000f else null
        packKw = kw
        paintV2lBottom(CarBridge.state.value)
        showCar()
        val s = CarBridge.state.value
        val charging = VehicleState.isCharging(s.chargeStatus)
        val speed = if (charging && p.volt != null && p.amp != null && p.volt in 100f..900f && kw != null && kw < 0f) {
            app.mg4dash.energy.ChargeSpeed.format(this, -kw, s, v2l = false)
        } else null
        val line1 = listOfNotNull(
            kw?.takeIf { kotlin.math.abs(it) >= 0.1f }?.let {
                withPowerIcon(R.drawable.ic_bolt, String.format(Locale.getDefault(), "%.1f kW", kotlin.math.abs(it)))
            },
            speed,
            s.chargeRemainMin?.takeIf { charging && it in 1..2000 }?.let {
                withPowerIcon(R.drawable.ic_chrono, app.mg4dash.ui.ChargeText.minutes(this, it.toLong()))
            },
        )
        val line2 = listOfNotNull(
            // On-board charger input (AC charge): voltage and current taken from the mains
            p.acVolt?.takeIf { charging && it in 80f..450f }?.let { v ->
                "AC ${Math.round(v)} V · ${String.format(Locale.getDefault(), "%.1f", p.acAmp ?: 0f)} A"
            },
            // Charge interrupted: reason given by the battery (BMS)
            stopReasonLabel(p.stopReason)?.takeIf { VehicleState.isPlugged(s.chargeStatus) && !charging }
                ?.let { getString(R.string.en_stop_reason, it) },
        )
        val lines = listOfNotNull(
            line1.takeIf { it.isNotEmpty() }?.let { joinSpans(it, " · ") },
            line2.takeIf { it.isNotEmpty() }?.let { joinSpans(it, " · ") },
        )
        power.text = joinSpans(lines, "\n")
        // SAIC counters at zero on the car: consumption measured by MG4Dash (EnergyMonitor)
        val t = EnergyMonitor.totals(period)
        renderConsumption(if (t.outKwh > 0f) floatArrayOf(t.outKwh, t.climKwh, t.accKwh, t.regenKwh, t.heatKwh) else p.cons)
    }

    private data class PowerIconKey(val iconRes: Int, val sizePx: Int, val color: Int)
    private val powerIcons = HashMap<PowerIconKey, android.graphics.drawable.Drawable>()

    private fun withPowerIcon(iconRes: Int, text: CharSequence): CharSequence {
        val color = power.currentTextColor
        val w = (power.textSize * 0.9f).toInt().coerceAtLeast(1)
        val d = powerIcons.getOrPut(PowerIconKey(iconRes, w, color)) {
            androidx.core.content.ContextCompat.getDrawable(this, iconRes)!!.mutate().apply {
                val h = if (intrinsicWidth > 0) (w * intrinsicHeight / intrinsicWidth).coerceAtLeast(1) else w
                setBounds(0, 0, w, h)
                setTint(color)
            }
        }
        return android.text.SpannableStringBuilder("\uFFFC").apply {
            setSpan(
                android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BASELINE),
                0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            append(" ").append(text)
        }
    }

    private fun joinSpans(parts: List<CharSequence>, sep: String): android.text.SpannableStringBuilder {
        val sb = android.text.SpannableStringBuilder()
        parts.forEachIndexed { i, part ->
            if (i > 0) sb.append(sep)
            sb.append(part)
        }
        return sb
    }

    private fun stopReasonLabel(code: Int?): String? = when (code) {
        1 -> getString(R.string.sr_fault)
        2 -> getString(R.string.sr_overtemp)
        3 -> getString(R.string.sr_plug)
        4 -> getString(R.string.sr_voltage)
        5 -> getString(R.string.sr_other)
        else -> null
    }

    private fun renderLimit(read: Int? = null) {
        val value = limitValue ?: return
        // The limit set in the car (stock app, iSMART) prevails: before, the last value
        // chosen in MG4Dash was shown (100 % by default) even if the car was at 80 % (#50)
        val wanted = ChargeLimit.shown(this, read)
        carLimit = wanted
        value.text = "$wanted %"
    }

    private fun renderConsumption(c: FloatArray) {
        val (total, clim, acc, rgn) = c.toList()
        val heat = c.getOrElse(4) { 0f }.coerceAtLeast(0f)
        val showHeat = heat >= app.mg4dash.energy.EnergyMonitor.HEAT_SHOWN_KWH
        val ok = total > 0f
        // Driving with regeneration deducted, like the chart; shares are counted on this total
        val drive = if (ok) (total - clim.coerceAtLeast(0f) - acc.coerceAtLeast(0f) - heat - rgn.coerceAtLeast(0f)).coerceAtLeast(0f) else 0f
        val shared = (drive + clim.coerceAtLeast(0f) + acc.coerceAtLeast(0f) + heat).coerceAtLeast(0.001f)
        consTotal.text = if (ok) String.format(Locale.getDefault(), "%.1f kWh", total) else "—"
        val green = kit.color(R.color.accent_energy); val cyan = kit.color(R.color.accent_cold); val orange = kit.color(R.color.accent_heat)
        val violet = kit.color(R.color.accent_battery)
        val parts = if (ok) listOfNotNull(drive to green, clim.coerceAtLeast(0f) to cyan, (heat to violet).takeIf { showHeat }, acc.coerceAtLeast(0f) to orange) else emptyList()
        updateShares(parts)
        val rows = listOfNotNull(Triple(getString(R.string.en_drive), drive, green), Triple(getString(R.string.en_climate), clim, cyan),
            Triple(getString(R.string.en_battery_heat), heat, violet).takeIf { showHeat },
            Triple(getString(R.string.en_accessories), acc, orange))
        // Built again only when its lines change (battery heating shown or not); else only the figures are written:
        // rebuilt at every refresh, the figures blinked (04/12)
        val names = rows.map { it.first }
        if (names != legendNames) {
            legendNames = names; legendValues.clear(); legend.removeAllViews()
            rows.forEach { (l, _, col) ->
                val r = kit.row()
                r.addView(android.view.View(this).apply { setBackgroundColor(col) }, kit.lp(kit.dp(12), kit.dp(12)))
                // A long name ("battery heating") on two lines rather than cut
                r.addView(kit.text(l, 20f, R.color.text_sub).apply { app.mg4dash.ui.FitText.apply(this, 20f, app.mg4dash.ui.MinText.PAGE_SP, lines = 2) }, kit.lp(0, -2, 1f, l = 10, r = 10))
                legendValues += kit.text("—", app.mg4dash.ui.MinText.PAGE_SP).also { r.addView(it) }
                FitText.apply(r.getChildAt(1) as TextView, 26f, 20f, lines = 2)
                FitText.apply(legendValues.last(), 26f, 20f)
                legendValues.last().gravity = Gravity.END
                legendValues.last().layoutParams = kit.lp(kit.dp(190), -2)
                legend.addView(r, kit.lp(-1, 0, 1f))
            }
        }
        rows.forEachIndexed { i, (_, v, _) ->
            val t = if (ok && v >= 0f) String.format(Locale.getDefault(), "%.1f kWh · %d %%", v, Math.round(v / shared * 100)) else "—"
            legendValues.getOrNull(i)?.let { if (it.text.toString() != t) it.text = t }
        }
        regen.text = if (rgn > 0f) app.mg4dash.ui.ConsumptionCard.regenValues(this, rgn,
            app.mg4dash.ui.ConsumptionCard.regenKm(EnergyMonitor.totals(period))) else ""
        regenLabel.visibility = if (rgn > 0f) android.view.View.VISIBLE else android.view.View.INVISIBLE
    }

    private fun renderHistory() = fillGraph(chart, null)

    private fun fillGraph(chart: LineChart, chartNote: TextView?) {
        val (points, note) = app.mg4dash.ui.ConsumptionCard.fill(this, chart, period, stacked = true)
        app.mg4dash.ui.ConsumptionCard.axis(this, period, points).let { (a, b) -> chart.startLabel = a; chart.endLabel = b }
        chart.emptyText = if (period == 2) R.string.chart_empty_trips else R.string.chart_empty
        chartNote?.text = note
    }

    override fun render(s: VehicleState) {
        soc.text = VehicleState.socLabel(s) ?: "—"
        range.text = s.rangeKm?.let { app.mg4dash.system.Units.distText(this, it.toFloat()) } ?: "—"
        status.text = VehicleState.chargeStatusLabel(s.chargeStatus)
        val pct = s.batteryPercent
        val discharge = VehicleState.isDischargeMode(s.chargeStatus)
        status.setTextColor(when {
            discharge -> kit.color(R.color.accent_heat)
            VehicleState.isCharging(s.chargeStatus) -> Themes.energy(this)
            else -> kit.color(R.color.text_sub)
        })
        action.text = mainActionLabel(s)
        action.isEnabled = VehicleState.isPlugged(s.chargeStatus)
        // Charge current meaningless in V2L: the limit comes from the adapter's resistor (#81)
        val currentShown = if (VehicleState.isDischargeMode(s.chargeStatus)) android.view.View.GONE else android.view.View.VISIBLE
        currentTitle.visibility = currentShown
        currentRow.visibility = currentShown
        simpleLimit?.view?.visibility = currentShown
        manageV2l?.visibility = if (discharge) View.VISIBLE else View.GONE
        // Start / stop charging and V2L: only where the EV service answers (A9 route)
        // In V2L, only the V2L settings button stays: the charge one was redundant
        action.visibility = when {
            VehicleState.isDischargeMode(s.chargeStatus) -> android.view.View.GONE
            CarBridge.chargeControl -> android.view.View.VISIBLE
            else -> View.GONE
        }
        v2lAction.visibility = if (CarBridge.chargeControl) android.view.View.VISIBLE else android.view.View.INVISIBLE
        action.isSelected = VehicleState.isChargingActive(s) || VehicleState.isDischarging(s)
        v2lStatus.text = if (discharge) VehicleState.chargeStatusLabel(s.chargeStatus) +
            (s.dischargeRemainMin?.takeIf { it in 1..6000 }?.let { getString(R.string.en_remaining, it / 60, it % 60) } ?: "")
        else getString(R.string.en_plug_v2l)
        v2lAction.isEnabled = discharge
        paintV2l(s)
        carSoc = app.mg4dash.system.TrueSocStore.shown(s) ?: 0f
        paintV2lBottom(s)
        rangeCopy.text = range.text
        showCar()
    }

    /** V2L button state: the requested one until the car has confirmed it, otherwise the car's. */
    private fun v2lShownOn(s: VehicleState): Boolean {
        val real = VehicleState.isDischarging(s)
        val wanted = v2lWanted ?: return real
        if (wanted == real || android.os.SystemClock.uptimeMillis() > v2lWantedUntil) { v2lWanted = null; return real }
        return wanted
    }

    private fun paintV2l(s: VehicleState) {
        val on = v2lShownOn(s)
        v2lAction.isSelected = on
        v2lAction.text = getString(if (on) R.string.en_v2l_stopbtn else R.string.en_v2l_start)
    }

    private fun mainActionLabel(s: VehicleState): String = when {
        !VehicleState.isPlugged(s.chargeStatus) -> getString(R.string.en_unplugged)
        VehicleState.isDischargeMode(s.chargeStatus) -> getString(if (VehicleState.isDischarging(s)) R.string.en_v2l_stopbtn else R.string.en_v2l_start)
        VehicleState.isChargingActive(s) -> getString(R.string.en_stop_charge)
        else -> getString(R.string.en_charge_now)
    }

    private fun onMainAction() {
        val s = CarBridge.state.value
        if (!VehicleState.isPlugged(s.chargeStatus)) return
        when {
            VehicleState.isDischargeMode(s.chargeStatus) -> if (VehicleState.isDischarging(s)) CarBridge.stopV2L() else CarBridge.startV2L()
            VehicleState.isChargingActive(s) -> app.mg4dash.ui.ChargeButton.confirmStop(this)
            else -> CarBridge.startCharge()
        }
    }

    /** Touching the time: hour / minute wheels, like "climate at a set time". */
    private fun pickTime(start: Boolean) {
        val cur = if (start) stH * 60 + stM else spH * 60 + spM
        val (view, read) = kit.timeWheels(cur)
        lateinit var d: android.app.AlertDialog
        d = app.mg4dash.ui.Windows.show(this, getString(if (start) R.string.en_start else R.string.en_end), view, widthDp = 640,
            buttons = listOf(app.mg4dash.ui.Rows.actionButton(this, getString(android.R.string.ok)) { d.dismiss(); setTime(start, read()) }))
    }

    private fun shiftTime(start: Boolean, deltaMin: Int) {
        val (h, m) = if (start) stH to stM else spH to spM
        setTime(start, h * 60 + m + deltaMin)
    }

    private var holdStartUntil = 0L
    private var holdEndUntil = 0L

    private fun setTime(start: Boolean, minutes: Int) {
        val total = Math.floorMod(minutes, 1440)
        val until = android.os.SystemClock.uptimeMillis() + 4000
        if (start) holdStartUntil = until else holdEndUntil = until
        val nh = total / 60; val nm = total % 60
        val other = if (start) spH * 60 + spM else stH * 60 + stM
        if (total == other) return    // the SAIC app refuses start = end
        if (start) {
            stH = nh; stM = nm
            CarProps.setInt(CarProps.RESER_ST_HOUR, nh, "schedule start (h)")
            CarProps.setInt(CarProps.RESER_ST_MIN, nm, "schedule start (min)")
            startTime.text = hhmm(nh, nm)
        } else {
            spH = nh; spM = nm
            CarProps.setInt(CarProps.RESER_SP_HOUR, nh, "schedule end (h)")
            CarProps.setInt(CarProps.RESER_SP_MIN, nm, "schedule end (min)")
            endTime.text = hhmm(nh, nm)
        }
        // Like the SAIC Energy app: 50 ms after the times, the scheduled charge state is rewritten
        // unchanged; without this confirmation the car did not keep the new time
        startTime.postDelayed({
            val ctrl = CarProps.getInt(CarProps.RESER_CTRL) ?: reser
            if (ctrl != null) CarProps.setInt(CarProps.RESER_CTRL, ctrl, "schedule confirm")
            refreshProps()
        }, 50)
    }

    private fun hhmm(h: Int, m: Int) = String.format(Locale.getDefault(), "%02d:%02d", h, m)
}
