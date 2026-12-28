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
import app.mg4dash.system.Apps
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
        private const val ACTIONS_DP = 145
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
    /** With the 3D car (Settings, Car) the page is one of its own, as the Vehicle page is, whatever the layout chosen, and always dark. */
    override fun simpleLayout(prefs: app.mg4dash.system.Prefs) = !prefs.car3d && prefs.simpleLayout(prefs.energyLayout)
    override val alwaysDark: Boolean get() = Prefs(this).car3d
    private val hero3d by lazy { Prefs(this).car3d }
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
    /** The Simple view's panels, on its own page or in the 3D car's card. */
    private val compact get() = simple || hero3d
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
    private lateinit var limitNote: TextView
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
    /** The bar at the bottom: the page is shorter, the consumption panel tighter. */
    private val bottomDock by lazy { !app.mg4dash.ui.Dock.vertical(this) }
    /** The legend's lines shown (names) and their figures, kept from one refresh to the next. */
    private var legendNames: List<String>? = null
    private val legendValues = ArrayList<TextView>()
    private lateinit var ring: app.mg4dash.ui.RingChart
    private lateinit var regenLabel: TextView
    private lateinit var regen: TextView
    /** Range recovered since the last charge (km, from the car); the other periods are estimated. */
    private lateinit var chart: LineChart
    private lateinit var chartNote: TextView

    private lateinit var energyCar: app.mg4dash.showroom.EnergyCar
    private lateinit var heatLine: android.view.View
    private lateinit var v2lBanner: TextView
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

    /** V2L running: the banner and the three figures in place of the charge button and settings. */
    private fun paintV2lBottom(s: VehicleState) {
        val on = VehicleState.isDischarging(s)
        if (compact) {
            v2lBox.visibility = if (VehicleState.isDischargeMode(s.chargeStatus)) View.VISIBLE else View.INVISIBLE
        } else {
            v2lBanner.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            v2lBox.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
            (action.parent as android.view.View).visibility = if (on) android.view.View.GONE else android.view.View.VISIBLE
            (currentRow.parent.parent as android.view.View).visibility = if (on) android.view.View.GONE else android.view.View.VISIBLE
        }
        if (!on && !(compact && VehicleState.isDischargeMode(s.chargeStatus))) return
        val stop = v2lStopPct
        if (!compact) v2lBanner.text = stop?.let { getString(R.string.sr_v2l_banner, it) } ?: VehicleState.chargeStatusLabel(s.chargeStatus)
        val soc = s.batteryPercent
        val left = if (soc != null && stop != null) (soc - stop).coerceAtLeast(0) else null
        val kwh = left?.let { it * app.mg4dash.system.Prefs(this).batteryKwh / 100f }
        val kw = packKw?.let { kotlin.math.abs(it) }?.takeIf { it >= .1f }
        v2lInfo[0].text = left?.let { "$it %" } ?: "—"
        v2lInfo[1].text = kwh?.let { String.format(Locale.getDefault(), "≈ %.0f kWh", it) } ?: "—"
        v2lInfo[2].text = if (kwh != null && kw != null) (kwh / kw * 60).toInt().let { m -> "≈ " + getString(R.string.cc_dur_hm, m / 60, m % 60) } else "—"
    }

    private fun LinearLayout.children() = (0 until childCount).map { getChildAt(it) }

    /**
     * Smaller chips whose row is as tall as they are, plus room for the selected outline (26/11: cut at top and bottom).
     * [side]: their inner margin (dp), narrow for figures that stay on one line ([lines]).
     */
    private fun fitChips(row: LinearLayout, byText: Boolean = false, side: Int = 10, lines: Int = 2) {
        row.setPadding(0, kit.dp(2), 0, kit.dp(2)); row.clipToPadding = false; row.clipChildren = false
        // Bigger (04/12), fitted to each chip in every language: two lines where a label is long (the tabs)
        row.children().forEach { v -> (v as TextView); v.setPadding(kit.dp(side), kit.dp(3), kit.dp(side), kit.dp(3)); app.mg4dash.ui.FitText.apply(v, 20f, 13f, lines = lines); v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { height = kit.dp(50) } }
        // Each chip as wide as its label needs on two lines (a long "since the last charge" next to "Charges"), never under
        // its longest word: the long languages are then not cut
        if (!byText) return
        val p = android.text.TextPaint((row.getChildAt(0) as TextView).paint).apply { textSize = 18f * resources.displayMetrics.scaledDensity }
        row.children().forEach { v ->
            val t = (v as TextView).text.toString()
            // The same inner margin as the other buttons (10 dp each side), the chosen one's outline included
            val need = app.mg4dash.ui.FitText.twoLineWidth(t, p) + kit.dp(24)
            v.layoutParams = (v.layoutParams as LinearLayout.LayoutParams).apply { width = 0; weight = need }
        }
    }

    /** As in the mock-up (a 910 px wide centre): the car under the charge, battery heating above the battery. */
    /** The battery line, under the car (side bar) or null when it is beside the charge current's title (bottom bar). */
    private var carHint: android.view.View? = null

    private fun placeCar(center: android.widget.FrameLayout, actions: android.view.View) {
        val w = center.width.toFloat(); if (w <= 0f) return
        val sw = w / 910f
        val top0 = 92f * sw
        // Sized by the width, and by the height left above the actions as with the bottom dock, whatever the bar:
        // with that dock the car ran under the charge button (#141). From its top to the ground: 307 units of s.
        // With the side bar, the height left over is shared above and below the car. About the size of the
        // Vehicle page's car in profile (27/11).
        // The actions' usual height (charge button and current), not their current one: the car keeps its size when
        // V2L hides the current and the charge button
        val room = actions.bottom - maxOf(actions.height, kit.dp(ACTIONS_DP)) - kit.dp(8) - top0
        val s = if (actions.height > 0 && room > 0) minOf(sw, (room - app.mg4dash.ui.Dock.bottomRoomPx(this)) / 307f).coerceAtLeast(sw * .5f) else sw
        val hint = carHint
        val under = if (hint != null) 14f * s + hint.height else 0f
        val top = top0 + if (actions.height > 0) ((room - 307f * s - under) / 2f).coerceAtLeast(0f) else 0f
        val cw = 880f * s; val cx = (w - cw) / 2
        energyCar.box.set(cx, top, cx + cw, top + cw * 680f / 1840f)
        energyCar.invalidate()
        val k = cw / 1840f
        val (bx, by) = energyCar.batteryTop()
        val py = top + 392f * k
        heating.translationX = bx - heating.width / 2f; heating.translationY = py - heating.height / 2f
        heatLine.translationX = bx - 1f; heatLine.translationY = py + kit.dp(26)
        heatLine.layoutParams = heatLine.layoutParams.apply { height = (by - py - kit.dp(34)).toInt().coerceAtLeast(0) }
        if (hint != null) { hint.translationX = bx - hint.width / 2f; hint.translationY = top + 641.96f * k + 14f * s }
    }


    private var period = 0          // 0 = since the charge, 1 = current trip, 2 = last 1,000 km
    private var reser: Int? = null
    private var stH = 22; private var stM = 0; private var spH = 6; private var spM = 0

    private val limits = ChargeLimit.CHOICES
    /** Built with the charge limit: the battery may be recognized once the page is open ([renderProps]). */
    private var limitBuilt = false
    private val v2ls = listOf(20, 30, 40, 50, 60, 70, 80)
    private fun currentLabels() = listOf("6 A", "8 A", "16 A", getString(R.string.en_max))
    /** In its window or by its handle on the battery. */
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

        energyCar = app.mg4dash.showroom.EnergyCar(this).apply { wheel = app.mg4dash.showroom.CarLook(this@EnergyActivity).wheel; body = app.mg4dash.showroom.CarLook(this@EnergyActivity).version.body; drag.chosen = { chooseLimit(it) } }
        action = kit.toggleTile("—") { onMainAction() }.apply { textSize = 19f; titleSpacing = .08f; Soft.button(this); if (!compact) Soft.onPage(this) }
        gunLock = kit.toggleTile(getString(R.string.en_gun_unlock)) {
            CarBridge.toggleChargeLock(); gunLock.postDelayed({ refreshProps() }, 1500)
        }.apply { textSize = 16f; setPadding(kit.dp(18), 0, kit.dp(18), 0); visibility = android.view.View.GONE; if (!compact) Soft.onPage(this) }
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
        if (hero3d) buildHero() else if (simple) buildSimple() else buildFull()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { app.mg4dash.energy.ConsumptionCurve.curves.collect { renderHistory() } }
                launch { app.mg4dash.energy.ChargeLog.live.collect { renderCharges(); if (hero3d) showCar() } }
                launch { app.mg4dash.energy.ChargeLog.history.collect { renderCharges() } }
                if (hero3d) {
                    launch { watchXrayMotion() }
                    launch { watchXrayPower() }
                }
                while (true) { refreshProps(); delay(2_000) }
            }
        }
        renderLimit()
    }

    // The Simple view wires the same buttons, charge controller, counters and history as the full one.
    private lateinit var board: SimpleBoard
    private var endRow: LinearLayout? = null
    private var breakdown: LinearLayout? = null
    private var simpleLimit: SimpleBoard.Line? = null
    private var manageV2l: TextView? = null

    private fun buildSimple() {
        board = SimpleBoard(this)
        listOf(action, heating, gunLock, schedule, finish, v2lAction).forEach {
            it.titleSpacing = 0f
            it.setPadding(kit.dp(12), 0, kit.dp(12), 0)
            FitText.apply(it, 31f, 20f, lines = 2, wrapBelow = 24f)
        }
        board.driver.add(R.drawable.ic_bolt, R.string.vh_charge, simpleCharge())
        board.driver.add(R.drawable.ic_calendar, R.string.simple_schedule, simpleSchedule())
        board.driver.add(R.drawable.ic_sc_v2l, R.string.chg_v2l, simpleV2l())
        simpleMiddle()
        board.other.add(R.drawable.ic_cons_live, R.string.tr_col_cons, simpleConsumption())
        val history = board.panel(R.string.chg_tab, R.drawable.ic_calendar, passenger = true)
        chargesBox = buildCharges()
        history.addView(chargesBox, kit.lp(-1, 0, 1f))
        board.other.add(R.drawable.ic_calendar, R.string.chg_tab, history)
        board.other.changed = { showCharges(it == 1) }
        if (VehicleState.isDischargeMode(CarBridge.state.value.chargeStatus)) board.driver.select(2, false)
        board.mount(body)
        carScaleTitles()
    }

    // ── With the 3D car: the X-ray car, and the same panels in one card ──

    /** The range once more, on the battery's page. */
    private lateinit var rangeCopy: TextView

    private fun buildHero() {
        board = SimpleBoard(this)
        header.visibility = View.GONE
        listOf(action, heating, gunLock, schedule, finish, v2lAction).forEach {
            it.titleSpacing = 0f
            it.setPadding(kit.dp(12), 0, kit.dp(12), 0)
            FitText.apply(it, 31f, 20f, lines = 2, wrapBelow = 24f)
        }
        // The flat see-through car, when the 3D one cannot be drawn
        fitCar()
        status = kit.text("", 26f)
        soc = kit.text("—", 34f).apply { setTextColor(Themes.energy(context)) }
        range = kit.text("—", 26f)
        power = kit.text("", 20f, R.color.text_sub)
        val scene = app.mg4dash.ui.HeroStage(this, kit, app.mg4dash.showroom.CarLook(this), {}, energyCar, onLongPress = { openBattery() })
        val pins = app.mg4dash.ui.HeroPins(this, scene)
        heroPins = pins
        batteryPin = pins.add(0f, .28f, -.05f, offsetYDp = 10f) { openBattery() }
        motorPin = pins.add(0f, .42f, -1.32f, offsetYDp = -22f) { hero?.openPage(R.string.tr_col_cons) }
        portPin = pins.add(.95f, .96f, -1.60f, floatArrayOf(.85f, .25f, -.45f), offsetYDp = -20f) {
            if (VehicleState.isDischargeMode(CarBridge.state.value.chargeStatus)) showV2l() else hero?.openPage(R.string.vh_charge)
        }
        chargesBox = buildCharges()
        val topBar = app.mg4dash.ui.HeroTopBar(this, app.mg4dash.ui.HeroTopBar.Tab.GAUGES)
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
        hero = app.mg4dash.ui.HeroBoard(this, scene, pages, under, underDp = 86, top = topBar.view).also {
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
                    val reverse = gear == app.mg4dash.cards.CarCard.GEAR_R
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
                delay(app.mg4dash.cards.CarCard.MOTION_MS)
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
        scene.car3d.energy(energyCar.soc / 100f, energyCar.limit.takeIf { it in 1..99 }?.let { it / 100f }, energyCar.heat, fast,
            // Standing still, what the cabin draws is not the motor's
            driveKw / DRIVE_KW)
        scene.follow(s.speedKmh, gearNow == app.mg4dash.cards.CarCard.GEAR_R, lastSignal, lastBraking)
        if (heroSide.update(gearNow, s.speedKmh, plugged, false)) scene.face(heroSide.side)

        // 3D-projected X-ray pins: battery pack, rear motor, charge port
        val socText = VehicleState.socLabel(s) ?: if (energyCar.soc > 0f) "${Math.round(energyCar.soc)} %" else null
        val batText = listOfNotNull(socText, if (energyCar.heat) getString(R.string.hero_pin_heating) else null).joinToString(" · ")
        batteryPin?.update(batText.ifEmpty { null }, if (energyCar.heat) kit.color(R.color.accent_heat) else Themes.energy(this), urgent = energyCar.heat)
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
            val etaPart = s.chargeRemainMin?.takeIf { VehicleState.isCharging(s.chargeStatus) && it in 1..2000 }?.let { "${it / 60}h${"%02d".format(it % 60)}" }
            listOfNotNull(prefix, kwPart, etaPart).joinToString(" · ")
        }
        val portAccent = when {
            VehicleState.isDischargeMode(s.chargeStatus) -> kit.color(R.color.accent_heat)
            VehicleState.isCharging(s.chargeStatus) -> Themes.energy(this)
            else -> null
        }
        portPin?.update(portText, portAccent, urgent = VehicleState.isCharging(s.chargeStatus) || VehicleState.isDischarging(s))
    }

    /** The Simple view's panel, or its content alone in the 3D car's card, which has its title. */
    private fun panel(title: Int, icon: Int, passenger: Boolean = false) = if (hero3d) kit.column() else board.panel(title, icon, passenger)
    /** Heights of the Simple view's panes, or of the smaller card. */
    private fun high(compact: Int, card: Int) = kit.dp(if (hero3d) card else compact)
    private fun showV2l() { if (hero3d) hero?.openPage(R.string.chg_v2l) else board.driver.select(2) }

    private fun simpleCharge(): View {
        val panel = panel(R.string.vh_charge, R.drawable.ic_bolt)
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
        panel.addView(currentTitle, kit.lp(-1, high(48, 36), t = 4))
        setCurrent = board.options(panel, currentLabels(), pick = ::chooseCurrent)
        currentRow = panel.getChildAt(panel.childCount - 1)
        panel.addView(heating, kit.lp(-1, 0, 1f, t = 10))
        panel.addView(gunLock, kit.lp(-1, 0, 1f, t = 10))
        return panel
    }

    private fun simpleSchedule(): View {
        val panel = panel(R.string.simple_schedule, R.drawable.ic_calendar)
        panel.addView(schedule, kit.lp(-1, 0, 1f))
        fun row(start: Boolean): TextView {
            val r = kit.row()
            if (!start) endRow = r
            r.addView(board.label(if (start) R.string.en_start else R.string.en_end), kit.lp(0, -1, 1f))
            fun step(d: Int) = kit.roundButton(if (d < 0) R.drawable.ic_minus else R.drawable.ic_plus, if (hero3d) 60 else 86) { shiftTime(start, d) }
            val time = board.button(0) { pickTime(start) }
            FitText.apply(time, 42f, 23f)
            r.addView(step(-30))
            r.addView(time, kit.lp(high(170, 128), high(86, 60), l = 9, r = 9))
            r.addView(step(30))
            panel.addView(r, kit.lp(-1, 0, 1.15f, t = 10))
            return time
        }
        startTime = row(true); endTime = row(false)
        panel.addView(finish, kit.lp(-1, 0, 1f, t = 12))
        return panel
    }

    private fun simpleV2l(): View {
        val panel = panel(R.string.en_v2l, R.drawable.ic_sc_v2l)
        v2lStatus = board.label(0, 27f, R.color.text_sub, 2)
        panel.addView(v2lStatus, kit.lp(-1, high(70, 52)))
        v2lStopTitle = board.label(R.string.en_v2l_stop_at, 28f)
        panel.addView(v2lStopTitle, kit.lp(-1, high(46, 34)))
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
        panel.addView(v2lBox, kit.lp(-1, high(165, 114), t = 12))
        panel.addView(v2lAction, kit.lp(-1, high(92, 64), t = if (hero3d) 8 else 14))
        return panel
    }

    private fun simpleMiddle() {
        val middle = board.middle
        status = board.label(0, 33f, lines = 2).apply { gravity = Gravity.CENTER }
        middle.addView(status, kit.lp(-1, kit.dp(72)))
        val values = kit.row()
        soc = kit.text("—", 70f, light = true).apply { setTextColor(Themes.energy(context)) }
        range = kit.text("—", 56f, light = true)
        listOf(soc, range).forEach {
            it.gravity = Gravity.CENTER
            FitText.apply(it, if (it === soc) 70f else 56f, 32f)
            values.addView(it, kit.lp(0, -1, 1f))
        }
        middle.addView(values, kit.lp(-1, kit.dp(92)))
        if (Themes.isLight(this)) energyCar.tintBody(kit.color(R.color.text_sub))
        middle.addView(energyCar, kit.lp(-1, 0, 1f))
        fitCar()
        power = board.label(0, 29f, lines = 3).apply { gravity = Gravity.CENTER }
        middle.addView(power, kit.lp(-1, kit.dp(104)))
        val battery = board.Line(R.string.simple_battery, R.drawable.ic_settings) { openBattery() }
        battery.value.setTextColor(Themes.energy(this))
        battery.name.layoutParams = kit.lp(0, -1, 1.9f)
        batteryButton = battery.value.apply { transformationMethod = null }
        updateBattery()
        middle.addView(battery.view, kit.lp(-1, kit.dp(90), t = 8))
    }

    /** The flat car as large as its view, in its middle. */
    private fun fitCar() = energyCar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        val w = minOf(energyCar.width.toFloat(), energyCar.height * 1840f / 680f)
        val h = w * 680f / 1840f
        val l = (energyCar.width - w) / 2f
        val t = (energyCar.height - h) / 2f
        energyCar.box.set(l, t, l + w, t + h)
        energyCar.invalidate()
    }

    private lateinit var batteryButton: TextView
    private fun openBattery() {
        app.mg4dash.cards.CardWindows.battery(this) { updateBattery(); carScaleTitles(); render(CarBridge.state.value) }
    }
    private fun updateBattery() {
        val bc = app.mg4dash.energy.BatteryCapacity
        bc.apply(this)
        val health = bc.health(this)?.let { String.format(Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
        batteryButton.text = if (hero3d) health else getString(R.string.simple_soh, health)
    }

    private fun simpleConsumption(): View {
        val panel = panel(R.string.wc_consumption, R.drawable.ic_cons_live, passenger = true)
        val labels = listOf(R.string.en_since_charge, R.string.en_trip, R.string.en_last_year).map { getString(it) }
        val select = board.button(0) {
            Windows.pick(this, getString(R.string.wc_consumption), labels, selected = period) { selected ->
                period = selected; prefs.consumptionPeriod = period; setPeriod(period); refreshProps(); renderHistory()
            }
        }
        setPeriod = { select.text = "%s  ▾".format(labels[it ?: 0]) }
        setPeriod(period)
        panel.addView(select, kit.lp(-1, high(72, 50)))
        val amounts = kit.row()
        consTotal = board.label(0, 35f)
        regen = board.label(0, 34f).apply { setTextColor(Themes.energy(context)) }
        regenLabel = board.label(R.string.sw_recovering, 24f, R.color.text_sub)
        for ((label, value) in listOf(board.label(R.string.sw_drawn, 24f, R.color.text_sub) to consTotal, regenLabel to regen)) {
            val col = kit.column()
            col.addView(label, kit.lp(-1, high(34, 26))); col.addView(value, kit.lp(-1, 0, 1f))
            amounts.addView(col, kit.lp(0, -1, if (value === consTotal) .82f else 1.18f))
        }
        panel.addView(amounts, kit.lp(-1, high(98, 64), t = 8))
        breakdown = kit.row()
        panel.addView(breakdown, kit.lp(-1, high(15, 10), t = 6))
        legend = kit.column()
        panel.addView(legend, kit.lp(-1, 0, 1f, t = 9))
        val graph = kit.row().apply {
            setBackgroundResource(R.drawable.bg_button)
            setOnClickListener { expandGraph() }
            setOnLongClickListener { chart.performLongClick() }
        }
        FitText.together(listOf(consTotal, regen))
        chart.setOnClickListener { expandGraph() }
        // Too little room for it in the 3D car's card: in its window only
        if (!hero3d) graph.addView(chart, kit.lp(0, -1, 1f, l = 12))
        graph.addView(board.label(R.string.simple_graph, 28f, lines = 2).apply { gravity = Gravity.CENTER }, kit.lp(0, -1, .75f))
        panel.addView(graph, kit.lp(-1, high(107, 60), t = 8))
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

    private fun buildFull() {
        header.addView(kit.text(getString(R.string.en_stock), 19f, R.color.accent_action).apply {
            setPadding(kit.dp(16), kit.dp(12), kit.dp(16), kit.dp(12))
            setBackgroundResource(R.drawable.bg_button); Soft.onPage(this, R.drawable.bg_button)
            // Stock Energy app, or its charging page on SWI165 (#60); button hidden if neither exists
            val stock = listOf(Apps.ENERGY, Apps.ENERGY_SWI165).firstOrNull { Apps.available(this@EnergyActivity, it) }
            setOnClickListener { stock?.let { Apps.open(this@EnergyActivity, it, "SAIC") } }
            if (stock == null) visibility = android.view.View.GONE
        })
        // ── Centre (redesign "Showroom", 26/11): the charge, the see-through car with its battery, the actions ──
        val sk = app.mg4dash.showroom.ShowroomKit(this, kit)
        val center = android.widget.FrameLayout(this)
        center.addView(energyCar, android.widget.FrameLayout.LayoutParams(-1, -1))
        val top = kit.row().apply { gravity = Gravity.CENTER }
        soc = kit.text("—", 84f, light = true)
        top.addView(soc)
        val side = kit.column()
        range = kit.text("—", 28f)
        status = kit.text("—", 19f, R.color.text_sub)
        power = kit.text("", 18f, R.color.text_title)
        side.addView(range); side.addView(status, kit.lp(-2, -2, t = 4)); side.addView(power, kit.lp(-2, -2, t = 2))
        top.addView(side, kit.lp(-2, -2, l = 24))
        center.addView(top, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        // Battery heating, right above the battery
        heatLine = android.view.View(this)
        center.addView(heatLine, android.widget.FrameLayout.LayoutParams(kit.dp(2), 0))
        center.addView(heating, android.widget.FrameLayout.LayoutParams(-2, kit.dp(52)))
        val bottom = kit.column()
        val actRow = kit.row()
        actRow.addView(action, kit.lp(0, kit.dp(60), 1f))
        actRow.addView(gunLock, kit.lp(-2, kit.dp(60), l = 10))
        bottom.addView(actRow, kit.lp(-1, -2))
        val chips = kit.row().apply { isBaselineAligned = false }
        // Charge limit: only where the car applies it itself ([ChargeLimit.offered]). The 51 kWh ignores it,
        // and MG4Dash cannot stop charging in its place: it is cut when the car is closed (found on 2026-10-18).
        if (limitBuilt) {
            val lim = kit.column()
            val lHead = kit.row()
            limitTitle = sk.label(getString(R.string.en_limit), 16f)
            lHead.addView(limitTitle, kit.lp(0, -2, 1f))
            limitNote = kit.text("", 16f, R.color.text_title)
            lHead.addView(limitNote, kit.lp(-2, -2, l = 12))
            lim.addView(lHead, kit.lp(-1, -2))
            // One button that opens the values, as in the Simple style, not all of them side by side (the owner, 22/12)
            val (lRow, _) = kit.segmented(listOf("")) { pickLimit() }
            fitChips(lRow, side = 4, lines = 1)
            limitValue = (lRow.getChildAt(0) as TextView).also { Soft.onPage(it) }
            lim.addView(lRow, kit.lp(-1, -2, t = 6))
            chips.addView(lim, kit.lp(0, -2, 1.5f, r = 18))
        }
        val cur = kit.column()
        currentTitle = sk.label(getString(R.string.en_ac_current), 16f).apply { app.mg4dash.ui.FitText.apply(this, 16f, 12f) }
        val curHead = kit.row().apply { gravity = Gravity.CENTER_VERTICAL }
        curHead.addView(currentTitle, kit.lp(0, -2, 1f))
        cur.addView(curHead, kit.lp(-1, -2))
        val (cRow, cSet) = kit.segmented(currentLabels(), ::chooseCurrent)
        setCurrent = cSet
        currentRow = cRow
        // One line too: beside the limit, narrow for the Turkish "Maks"
        fitChips(cRow, side = 4, lines = 1); for (i in 0 until cRow.childCount) Soft.onPage(cRow.getChildAt(i))
        cur.addView(cRow, kit.lp(-1, -2, t = 6))
        chips.addView(cur, kit.lp(0, -2, 1f))
        bottom.addView(chips, kit.lp(-1, -2, t = 12))
        // During V2L (mock-up): an orange banner instead of the button, and what is left before the automatic stop
        v2lBanner = kit.toggleTile("", heat = true) {}.apply { isSelected = true; isClickable = false; textSize = 17f; titleSpacing = .03f; visibility = android.view.View.GONE }
        bottom.addView(v2lBanner, 0, kit.lp(-1, kit.dp(60)))
        v2lBox = kit.column().apply { visibility = android.view.View.GONE }
        v2lBox.addView(sk.label(getString(R.string.sr_v2l_before), 16f))
        val infos = kit.row()
        v2lInfo = listOf(R.string.sr_v2l_usable, R.string.sr_v2l_energy, R.string.sr_v2l_time).mapIndexed { i, l ->
            val t = sk.Tile(true).apply { title.text = getString(l) }
            infos.addView(t.view, kit.lp(0, -2, 1f, l = if (i > 0) 8 else 0))
            t.value
        }
        v2lBox.addView(infos, kit.lp(-1, -2, t = 6))
        bottom.addView(v2lBox, kit.lp(-1, -2, t = 12))
        center.addView(bottom, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { leftMargin = kit.dp(60); rightMargin = kit.dp(60); bottomMargin = kit.dp(10) })

        // ── Battery (24/11): health and settings, a line under the car ──
        // Beside the charge current's title (#141): under the car it took the height the car now has
        val batteryHint = kit.text("", 17f, R.color.text_title).apply {   // a little bigger (27/11)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(kit.color(R.color.panel_raised)); corners(this@EnergyActivity, kit.dp(20).toFloat()); edge(this@EnergyActivity, 1, kit.color(R.color.panel_border)) }
            setPadding(kit.dp(16), kit.dp(8), kit.dp(16), kit.dp(8)); isSingleLine = true
        }
        fun showBattery() {
            val bc = app.mg4dash.energy.BatteryCapacity
            bc.apply(this)
            val h = bc.health(this)?.let { String.format(java.util.Locale.getDefault(), "%.0f %%", it.percent) } ?: "—"
            val txt = getString(R.string.en_battery_header, h) + " · " + getString(R.string.en_health) + "   |   "
            val all = android.text.SpannableString(txt + getString(R.string.en_battery_settings) + " ›")
            all.setSpan(android.text.style.ForegroundColorSpan(kit.color(R.color.accent_action)), txt.length, all.length, 0)
            batteryHint.text = all
        }
        showBattery()
        batteryHint.setOnClickListener { app.mg4dash.cards.CardWindows.battery(this) { showBattery(); carScaleTitles() } }
        // Side bar: under the car, where there is room for it. Bottom bar: beside the charge current's title, or with
        // the charge limit's column (the current's one then too narrow) a line of its own above both
        if (app.mg4dash.ui.Dock.vertical(this)) {
            center.addView(batteryHint, android.widget.FrameLayout.LayoutParams(-2, -2)); carHint = batteryHint
            batteryHint.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or_, _ -> if (r - l != or_ - ol) center.post { placeCar(center, bottom) } }
        } else if (limitBuilt) bottom.addView(batteryHint, bottom.indexOfChild(chips), kit.lp(-2, -2, t = 10).apply { gravity = Gravity.END })
        else curHead.addView(batteryHint, kit.lp(-2, -2, l = 12))
        center.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or_, ob -> if (r - l != or_ - ol || b - t != ob - ot) center.post { placeCar(center, bottom) } }
        // The actions change height (V2L box, limit row): the car is fitted again
        bottom.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (t != ot || b - t != ob - ot) center.post { placeCar(center, bottom) } }

        // ── Colonne 2 : programmation + V2L ──
        val leftCol = kit.column()
        val c2 = sk.card().apply { addView(sk.label(getString(R.string.en_scheduled))) }
        val tRow = kit.row()
        // The two buttons fitted to their half, on two lines at most (the long "finish at the limit")
        listOf(schedule, finish).forEach { it.setPadding(kit.dp(8), 0, kit.dp(8), 0); app.mg4dash.ui.FitText.apply(it, 19f, 14f, lines = 2) }
        tRow.addView(schedule, kit.lp(0, kit.dp(60), 1f))
        tRow.addView(finish, kit.lp(0, kit.dp(60), 1f, l = 10))
        c2.addView(tRow, kit.lp(-1, -2, t = 10))
        val (sRow, sText) = kit.timeStepper(getString(R.string.en_start), { pickTime(true) }) { d -> shiftTime(true, d) }
        startTime = sText
        c2.addView(sRow, kit.lp(-1, -2, t = 14))
        val (eRow2, eText) = kit.timeStepper(getString(R.string.en_end), { pickTime(false) }) { d -> shiftTime(false, d) }
        endTime = eText
        c2.addView(eRow2, kit.lp(-1, -2, t = 10))
        leftCol.addView(c2, kit.lp(-1, -2))
        val v2lCard = sk.card().apply { addView(sk.label(getString(R.string.en_v2l))) }
        v2lStatus = kit.text("—", 19f, R.color.text_sub)
        v2lStatus.maxLines = 2; v2lStatus.isSingleLine = false
        v2lCard.addView(v2lStatus, kit.lp(-1, -2, t = 8))
        v2lStopTitle = kit.text(getString(R.string.en_v2l_stop_at), 18f, R.color.text_title).apply { app.mg4dash.ui.FitText.apply(this, 18f, 14f) }
        v2lCard.addView(v2lStopTitle, kit.lp(-1, -2, t = 12))
        carScaleTitles()
        val (vRow, vSet) = kit.segmented(v2ls.map { "$it" }, ::chooseV2l)
        setV2l = vSet
        fitChips(vRow)
        v2lCard.addView(vRow, kit.lp(-1, -2, t = 6))
        v2lCard.addView(LinearLayout(this), kit.lp(-1, 0, 1f))
        v2lCard.addView(v2lAction, kit.lp(-1, kit.dp(56), t = 10))
        leftCol.addView(v2lCard, kit.lp(-1, 0, 1f, t = 10))

        // ── Colonne 3 : consommation ──
        val c3 = kit.panel(getString(R.string.en_consumption))
        // A fourth tab, the charges (design A2, 01/12/2026): the one in progress and the last ones, the whole history
        val (pRow, pSet) = kit.segmented(listOf(getString(R.string.en_since_charge), getString(R.string.en_trip), getString(R.string.en_last_year), getString(R.string.chg_tab))) { i ->
            if (i == 3) { showCharges(true); setPeriod(3); return@segmented }
            showCharges(false)
            period = i; prefs.consumptionPeriod = i; setPeriod(i); refreshProps(); renderHistory()
        }
        setPeriod = pSet
        pSet(period)
        // Two rows of two (04/12: no text under 20 sp): each tab's name on one line, whatever the language
        val tabs = pRow.children(); pRow.removeAllViews()
        val pGrid = kit.column()
        tabs.chunked(2).forEachIndexed { r, pair ->
            val line = kit.row()
            pair.forEachIndexed { i, v ->
                (v as TextView).setPadding(kit.dp(10), 0, kit.dp(10), 0)
                app.mg4dash.ui.FitText.apply(v, 20f, app.mg4dash.ui.MinText.PAGE_SP)
                line.addView(v, kit.lp(0, kit.dp(46), 1f, l = if (i > 0) 8 else 0))
            }
            pGrid.addView(line, kit.lp(-1, -2, t = if (r > 0) 8 else 0))
        }
        c3.addView(pGrid, kit.lp(-1, -2, t = 10))
        // Total, and to its right what regeneration gave back
        consTotal = kit.text("—", 36f, light = true)
        val totalRow = kit.row().apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        totalRow.addView(consTotal, kit.lp(-2, -2))
        val recovered = kit.column()
        totalRow.addView(recovered, kit.lp(0, -2, 1f, l = 16))
        regenLabel = kit.text(getString(R.string.en_regen_short).caps(this), 17f, R.color.text_sub).apply { titleSpacing = 0.1f }
        recovered.addView(regenLabel, kit.lp(-1, -2))
        c3.addView(totalRow, kit.lp(-1, -2, t = 14))
        // Breakdown ring on the left, the detail on the right
        ring = app.mg4dash.ui.RingChart(this).apply { textSp = app.mg4dash.ui.MinText.PAGE_SP }
        legend = kit.column()
        c3.addView(kit.row().apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(ring, kit.lp(kit.dp(if (bottomDock) 88 else 104), kit.dp(if (bottomDock) 88 else 104)))
            addView(legend, kit.lp(0, -2, 1f, l = 16))
        }, kit.lp(-1, -2, t = 8))
        regen = kit.text("", 22f, R.color.accent_energy).apply { setTextColor(Themes.energy(context)) }
        recovered.addView(regen, kit.lp(-1, -2))
        c3.addView(kit.title(getString(R.string.en_recent, app.mg4dash.system.Units.stackUnit(this))), kit.lp(-1, -2, t = if (bottomDock) 8 else 18))
        c3.addView(chart, kit.lp(-1, 0, 1f, t = 8))
        chartNote = kit.text("", 17f, R.color.text_title).apply { app.mg4dash.ui.FitText.apply(this, 17f, 15f, lines = 2) }
        c3.addView(chartNote, kit.lp(-1, -2, t = 4))
        // With the bottom bar the panel is shorter (texts of 20 sp at least, 04/12): its footnote left out, the chart kept
        if (bottomDock) chartNote.visibility = android.view.View.GONE
        consViews = (c3.indexOfChild(pGrid) + 1 until c3.childCount).map { c3.getChildAt(it) }.filter { !(bottomDock && it === chartNote) }
        chargesBox = buildCharges()
        c3.addView(chargesBox, kit.lp(-1, 0, 1f, t = 12))
        // A charge in progress: the tab of the charges at once
        showCharges(app.mg4dash.energy.ChargeLog.live.value != null && prefs.chargeHistory)
        if (charges) setPeriod(3)

        body.addView(leftCol, kit.lp(kit.dp(400), -1))
        body.addView(center, kit.lp(0, -1, 1f, l = 6, r = 6))
        body.addView(c3, kit.lp(kit.dp(470), -1))
    }

    // ── Charges tab (design A2, 01/12/2026) ──

    private var consViews: List<android.view.View> = emptyList()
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
        consViews.forEach { it.visibility = if (on) android.view.View.GONE else android.view.View.VISIBLE }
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
        if (compact) {
            FitText.apply(liveTitle, 25f, 20f)
            FitText.apply(liveSub, 25f, 20f)
            liveTitle.titleSpacing = 0f
        }
        liveBox.addView(txt, kit.lp(if (compact) high(329, 220) else -2, -2))
        liveChart = app.mg4dash.ui.ChargeChart(this, mini = true)
        liveBox.addView(liveChart, kit.lp(0, kit.dp(84), 1f, l = 12))
        box.addView(liveBox, kit.lp(-1, -2, b = 12))
        if (!compact) box.addView(kit.title(getString(R.string.chg_recent).caps(this)), kit.lp(-1, -2))
        recentList = kit.column()
        box.addView(recentList, kit.lp(-1, 0, 1f, t = 6))
        box.addView(kit.toggleTile(getString(R.string.chg_all_history) + " ›") {
            startActivity(android.content.Intent(this, ChargeHistoryActivity::class.java))
        }.apply { textSize = if (compact) 27f else 16f; titleSpacing = if (compact) 0f else .06f }, kit.lp(-1, kit.dp(if (hero3d) 60 else if (compact) 80 else 54), t = 8))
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
        val done = app.mg4dash.energy.ChargeLog.history.value.take(if (compact) { if (live != null) 2 else 3 } else if (live != null) 4 else 5)
        recentList.removeAllViews()
        if (done.isEmpty()) {
            if (compact) recentList.addView(board.label(R.string.chg_none_yet, 29f, R.color.text_sub, 3).apply { gravity = Gravity.CENTER }, kit.lp(-1, -1))
            else recentList.addView(kit.text(getString(R.string.chg_none_yet), 17f, R.color.text_sub), kit.lp(-1, -2, t = 10))
        }
        done.forEach { s -> recentList.addView(recentRow(s), kit.lp(-1, kit.dp(if (hero3d) 76 else if (compact) 94 else 64), t = if (compact) 6 else 0)) }
        if (hero3d) app.mg4dash.ui.HeroGlass.dress(recentList)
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
        if (compact) {
            r.setBackgroundResource(R.drawable.bg_button)
            r.setPadding(kit.dp(12), 0, kit.dp(12), 0)
            r.getChildAt(0).layoutParams = kit.lp(kit.dp(68), kit.dp(44))
            k.layoutParams = kit.lp(kit.dp(94), -2, l = 8)
            for (i in 0..1) {
                FitText.apply(t.getChildAt(i) as TextView, if (i == 0) 28f else 24f, 20f)
                FitText.apply(k.getChildAt(i) as TextView, 24f, 20f)
            }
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
        if (compact) gunLock.isSelected = locked == true
        gunLock.text = getString(if (locked == false) R.string.en_gun_lock else R.string.en_gun_unlock)
        heating.isEnabled = p.heat != null
        energyCar.heat = heating.isSelected
        if (!compact) heatLine.setBackgroundColor(kit.color(if (heating.isSelected) R.color.accent_heat else R.color.panel_border))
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
        power.text = listOfNotNull(
            kw?.takeIf { kotlin.math.abs(it) >= 0.1f }?.let { getString(R.string.en_power, String.format(Locale.getDefault(), "%.1f", kotlin.math.abs(it))) },
            s.chargeRemainMin?.takeIf { VehicleState.isCharging(s.chargeStatus) && it in 1..2000 }
                ?.let { getString(R.string.en_ends_in, it / 60, it % 60) },
            // On-board charger input (AC charge): voltage and current taken from the mains
            p.acVolt?.takeIf { VehicleState.isCharging(s.chargeStatus) && it in 80f..450f }?.let { v ->
                getString(R.string.en_ac_input, Math.round(v), String.format(Locale.getDefault(), "%.1f", p.acAmp ?: 0f))
            },
            // Charge interrupted: reason given by the battery (BMS)
            stopReasonLabel(p.stopReason)?.takeIf { VehicleState.isPlugged(s.chargeStatus) && !VehicleState.isCharging(s.chargeStatus) }
                ?.let { getString(R.string.en_stop_reason, it) },
        ).joinToString(" · ")
        // SAIC counters at zero on the car: consumption measured by MG4Dash (EnergyMonitor)
        val t = EnergyMonitor.totals(period)
        renderConsumption(if (t.outKwh > 0f) floatArrayOf(t.outKwh, t.climKwh, t.accKwh, t.regenKwh, t.heatKwh) else p.cons)
    }

    private fun stopReasonLabel(code: Int?): String? = when (code) {
        1 -> getString(R.string.sr_fault)
        2 -> getString(R.string.sr_overtemp)
        3 -> getString(R.string.sr_plug)
        4 -> getString(R.string.sr_voltage)
        5 -> getString(R.string.sr_other)
        else -> null
    }

    private fun renderLimit(carLimit: Int? = null) {
        val value = limitValue ?: return
        // The limit set in the car (stock app, iSMART) prevails: before, the last value
        // chosen in MG4Dash was shown (100 % by default) even if the car was at 80 % (#50)
        val wanted = ChargeLimit.shown(this, carLimit)
        energyCar.limit = wanted
        value.text = if (compact) "$wanted %" else "$wanted %  ▾"
        if (!compact) limitNote.text = if (wanted >= 100) getString(R.string.en_no_limit) else getString(R.string.sr_car_stops_at, wanted)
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
        if (compact) updateShares(parts) else ring.show(parts, if (ok) "${Math.round(drive / shared * 100)} %" else "")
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
                if (compact) {
                    FitText.apply(r.getChildAt(1) as TextView, 26f, 20f, lines = 2)
                    FitText.apply(legendValues.last(), 26f, 20f)
                    legendValues.last().gravity = Gravity.END
                    legendValues.last().layoutParams = kit.lp(high(236, 190), -2)
                    legend.addView(r, kit.lp(-1, 0, 1f))
                } else legend.addView(r, kit.lp(-1, -2, t = if (bottomDock) 2 else 6))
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

    private fun renderHistory() = fillGraph(chart, if (compact) null else chartNote)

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
            compact -> View.GONE
            else -> android.view.View.INVISIBLE
        }
        v2lAction.visibility = if (CarBridge.chargeControl) android.view.View.VISIBLE else android.view.View.INVISIBLE
        action.isSelected = VehicleState.isChargingActive(s) || VehicleState.isDischarging(s)
        v2lStatus.text = if (discharge) VehicleState.chargeStatusLabel(s.chargeStatus) +
            (s.dischargeRemainMin?.takeIf { it in 1..6000 }?.let { getString(R.string.en_remaining, it / 60, it % 60) } ?: "")
        else getString(R.string.en_plug_v2l)
        v2lAction.isEnabled = discharge
        paintV2l(s)
        energyCar.soc = app.mg4dash.system.TrueSocStore.shown(s) ?: 0f
        energyCar.plugged = VehicleState.isPlugged(s.chargeStatus)
        energyCar.charging = VehicleState.isCharging(s.chargeStatus)
        energyCar.v2l = VehicleState.isDischarging(s)
        paintV2lBottom(s)
        energyCar.invalidate()
        if (hero3d) { rangeCopy.text = range.text; showCar() }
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
            compact && VehicleState.isChargingActive(s) -> app.mg4dash.ui.ChargeButton.confirmStop(this)
            VehicleState.isChargingActive(s) -> CarBridge.stopCharge()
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
