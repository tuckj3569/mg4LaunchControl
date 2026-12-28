package app.mg4dash.pages

import android.content.Intent
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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
import app.mg4dash.cards.CardPlace
import app.mg4dash.cards.WindowMemory
import app.mg4dash.chrono.ChronoCard
import app.mg4dash.chrono.ChronoWindow
import app.mg4dash.climate.ClimateHold
import app.mg4dash.media.MediaHub
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.FitText
import app.mg4dash.ui.GaugeHost
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.HeroBoard
import app.mg4dash.ui.HeroGlass
import app.mg4dash.ui.HeroMedia
import app.mg4dash.ui.HeroPins
import app.mg4dash.ui.HeroSide
import app.mg4dash.ui.HeroSideController
import app.mg4dash.ui.HeroStage
import app.mg4dash.ui.HeroTopBar
import app.mg4dash.ui.HomeSlots
import app.mg4dash.ui.Kit
import app.mg4dash.ui.MinText
import app.mg4dash.ui.ProcessDialog
import app.mg4dash.ui.SimpleDrivingPage
import app.mg4dash.ui.SwipeBox
import app.mg4dash.ui.Windows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * The Vehicle & Gauges Hero screens (Settings › Car):
 * - Unified central top pill: Vehicle · Gauges · Climate · Energy
 * - Vehicle mode: ultra-clean 4-tab smoked-glass card (Vehicle · Drive · Aids · Media) + full-width live 3D car.
 * - Gauges mode: 3-panel performance cockpit —
 *     Left: smoked-glass 2-tab card (Tyres default · ChronoTimer)
 *     Centre: open dark-studio 3D car in dynamic rear-chase drift framing with live wheel tyre pins
 *     Right: matching full-height smoked-glass Live Gauges panel (Orb · Arc · Waves · Live · History · Battery)
 */
internal class HeroVehicle(
    private val a: VehicleActivity,
    internal val stage: HeroStage,
    private val look: app.mg4dash.showroom.CarLook,
    private val style: () -> Unit,
    more: List<HeroBoard.Page>,
    initialMode: HeroTopBar.Tab = HeroTopBar.Tab.VEHICLE,
) : GaugeHost {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    internal val controller = HeroSideController()
    internal val pins = HeroPins(a, stage)
    private var car = VehicleState()
    private var shown = false
    private var gunLocked: Boolean? = null
    internal var mode: HeroTopBar.Tab = initialMode
        private set
    internal val gaugesOpen: Boolean get() = mode == HeroTopBar.Tab.GAUGES

    /** Unified 3-pill top switcher: Vehicle · Gauges · Climate — all handled in-place with zero flash. */
    internal val topBar = HeroTopBar(a, initialMode) { tab ->
        showMode(tab)
        true
    }

    private val vehicleHud = app.mg4dash.ui.HeroVehicleHud(a) { showMode(HeroTopBar.Tab.CLIMATE) }
    private val climatePanel = app.mg4dash.ui.HeroClimatePanel(a, look)

    /** 3D-projected live tyre pressure/warning pins around the four wheels (tapping jumps straight to Gauges -> Tyres). */
    internal val tyrePins = listOf(
        pins.add(.94f, .36f, 1.27f, floatArrayOf(1f, .15f, .15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
        pins.add(-.94f, .36f, 1.27f, floatArrayOf(-1f, .15f, .15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
        pins.add(.94f, .38f, -1.46f, floatArrayOf(1f, .15f, -.15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
        pins.add(-.94f, .38f, -1.46f, floatArrayOf(-1f, .15f, -.15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
    )
    /** 3D-projected charge port badge when plugged in (tapping opens Energy X-ray page). */
    internal val portPin = pins.add(.95f, .96f, -1.60f, floatArrayOf(.85f, .25f, -.45f), offsetYDp = -18f) {
        a.startActivity(Intent(a, EnergyActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        @Suppress("DEPRECATION")
        a.overridePendingTransition(0, 0)
    }

    // ── Vehicle tab: the car's four main tiles ──

    internal inner class Tile(icon: Int, label: Int) {
        private val image = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageResource(icon) }
        private val name = k.text(a.getString(label), 22f).apply { gravity = Gravity.CENTER; maxLines = 2 }
        private var iconNow = icon
        private var label = label
        private var twice = false
        private var act: () -> Unit = {}
        private var asked = false
        private val forget = Runnable { asked = false; paint() }
        val said: CharSequence get() = name.text
        val view: LinearLayout = k.column().apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true
            setPadding(k.dp(8), k.dp(8), k.dp(8), k.dp(8))
            addView(image, k.lp(k.dp(48), k.dp(48)))
            addView(name, k.lp(-1, -2, t = 12))
            setOnClickListener { tapped() }
        }

        init { paint() }

        fun set(icon: Int, label: Int, confirm: Int? = null, enabled: Boolean = true, act: () -> Unit) {
            if (label != this.label || !enabled) { view.removeCallbacks(forget); asked = false }
            if (icon != iconNow) { iconNow = icon; image.setImageResource(icon) }
            this.label = label; question = confirm; twice = confirm != null; this.act = act
            view.isEnabled = enabled; view.alpha = if (enabled) 1f else .4f
            paint()
        }

        private var question: Int? = null

        private fun tapped() {
            if (twice && !asked) { asked = true; paint(); view.postDelayed(forget, ASK_MS); return }
            view.removeCallbacks(forget); asked = false
            paint(); act()
        }

        private fun paint() {
            val text = a.getString(if (asked) question ?: label else label)
            if (name.text.toString() != text) name.text = text
            view.contentDescription = text
            view.background = HeroGlass.tile(a, asked)
            image.setColorFilter(if (asked) HeroGlass.ASK else k.color(R.color.text_value))
        }
    }

    internal val lock = Tile(R.drawable.ic_sc_doors, R.string.hero_doors)
    internal val windows = Tile(R.drawable.ic_window, R.string.hero_windows)
    internal val plug = Tile(R.drawable.ic_sc_charge_lock, R.string.hero_plug)
    private val paint = Tile(R.drawable.ic_car, R.string.hero_paint).apply { set(R.drawable.ic_car, R.string.hero_paint) { style() } }
    private var locked: Boolean? = null

    private fun vehicle() = k.column().apply {
        windows.view.setOnLongClickListener { it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); windowMenu(); true }
        for ((i, two) in listOf(lock to windows, plug to paint).withIndex()) {
            val row = k.row()
            row.addView(two.first.view, k.lp(0, -1, 1f))
            row.addView(two.second.view, k.lp(0, -1, 1f, l = 12))
            addView(row, k.lp(-1, 0, 1f, t = if (i > 0) 12 else 0))
        }
    }

    private fun windowMenu() {
        if (!windows.view.isEnabled) return
        Windows.pick(a, a.getString(R.string.vh_windows), listOf(R.string.opt_open, R.string.hero_vent, R.string.simple_window_memo, R.string.st_close).map { a.getString(it) }, selected = -1) {
            when (it) {
                0 -> CarWindows.all(true, ORIGIN)
                1 -> vent()
                2 -> WindowMemory.press(a, false) {}
                else -> CarWindows.all(false, ORIGIN)
            }
        }
    }

    private fun vent() = CarWindows.moveTo(List(4) { VENT }, ORIGIN)

    // ── Media & system summary (4th tab of the lean Vehicle card) ──

    internal val media = HeroMedia(a)
    private val trips = line(R.string.tr_today).also { (row, _) ->
        row.isClickable = true
        row.setOnClickListener { a.startActivity(Intent(a, TripsActivity::class.java)) }
    }
    private val tyres = line(R.string.flow_opt_tyres).also { (row, _) ->
        row.isClickable = true
        row.setOnClickListener { showGaugesStage(true, leftTab = 0) }
    }
    private val odoOut = line(R.string.vh_odometer)
    private val headUnit = line(R.string.vh_head_unit).also { (row, _) ->
        row.isClickable = true
        row.setOnClickListener { ProcessDialog.show(a) }
    }

    private fun line(name: Int): Pair<View, TextView> {
        val v = k.text("—", 20f).apply { gravity = Gravity.END; FitText.apply(this, 20f, 16f) }
        return k.row().apply {
            addView(k.text(a.getString(name), 20f, R.color.text_sub), k.lp(-2, -2, r = 10))
            addView(v, k.lp(0, -2, 1f))
        } to v
    }

    private fun mediaAndState() = k.column().apply {
        addView(media.view, k.lp(-1, 0, 1f))
        addView(View(a).apply { setBackgroundColor(HeroGlass.LINE) }, k.lp(-1, 1, t = 6))
        for (l in listOf(trips, tyres, odoOut, headUnit)) addView(l.first, k.lp(-1, k.dp(32), t = 2))
        if (a.mg4ControlInstalled(a)) {
            addView(
                HeroGlass.chip(k, a, a.getString(R.string.vh_mg4control), 20f) { Apps.open(a, Apps.MG4_CONTROL, "MG4 Control") },
                k.lp(-1, k.dp(36), t = 4),
            )
        }
    }

    // ── Gauges 3-panel Left card: Tyres (default) · ChronoTimer ──

    private val conditions = arrayOfNulls<TyreStatus>(4)
    private val pressures = List(4) { k.text("—", 36f, light = true) }
    private val temperatures = List(4) { k.text("", 20f, R.color.text_sub) }

    private fun tyresGrid() = k.column().apply {
        val names = listOf(R.string.vh_tire_fl, R.string.vh_tire_fr, R.string.vh_tire_rl, R.string.vh_tire_rr)
        for (axle in 0..1) {
            val row = k.row()
            for (side in 0..1) {
                val i = axle * 2 + side
                row.addView(k.column().apply {
                    background = HeroGlass.tile(a, false)
                    setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10))
                    gravity = Gravity.CENTER_VERTICAL
                    addView(k.text(a.getString(names[i]), 20f, R.color.text_sub).also { FitText.apply(it, 20f, 14f) }, k.lp(-1, -2))
                    addView(pressures[i], k.lp(-1, -2, t = 4))
                    addView(temperatures[i], k.lp(-1, -2, t = 4))
                }, k.lp(0, -1, 1f, l = side * 10))
            }
            addView(row, k.lp(-1, 0, 1f, t = axle * 10))
        }
    }

    internal val chrono: ChronoCard = ChronoCard(a).apply {
        place(CardPlace(HomeSlots.Size.TALL))
        setOnLongClickListener {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            Windows.show(a, a.getString(R.string.wc_chrono), ChronoWindow(a).view(), widthDp = 1760)
            true
        }
    }

    private val gaugesLeftTitle = k.title("")
    private val gaugesLeftPages = listOf(
        Triple(R.drawable.ic_car, R.string.hero_tyres_only, tyresGrid() as View),
        Triple(R.drawable.ic_chrono, R.string.hero_chrono, chrono as View),
    )
    internal var gaugesLeftIndex = 0
        private set

    private inner class LeftTab(val icon: ImageView, val label: TextView, val view: LinearLayout)

    private val gaugesLeftTabs = gaugesLeftPages.mapIndexed { i, (iconRes, titleRes, _) ->
        val img = ImageView(a).apply { setImageResource(iconRes); scaleType = ImageView.ScaleType.FIT_CENTER }
        val txt = TextView(a).apply {
            text = a.getString(titleRes)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER; maxLines = 1; includeFontPadding = true
        }
        val box = k.column().apply {
            gravity = Gravity.CENTER
            setPadding(k.dp(4), k.dp(5), k.dp(4), k.dp(4))
            contentDescription = a.getString(titleRes)
            isClickable = true; isFocusable = true
            addView(img, k.lp(k.dp(20), k.dp(20)))
            addView(txt, k.lp(-1, -2, t = 2))
            setOnClickListener { openGaugesLeft(i) }
        }
        LeftTab(img, txt, box)
    }

    internal val gaugesLeftCard: SwipeBox = SwipeBox(a, vertical = false) {
        openGaugesLeft(Math.floorMod(gaugesLeftIndex + it, gaugesLeftPages.size))
    }.apply {
        val holder = FrameLayout(a)
        for ((_, _, v) in gaugesLeftPages) holder.addView(v, FrameLayout.LayoutParams(-1, -1))
        val tabRow = k.row().also { r -> gaugesLeftTabs.forEach { r.addView(it.view, k.lp(0, -1, 1f)) } }
        MinText.exempt(tabRow)
        val inside = k.column().apply {
            background = HeroGlass.of(a)
            setPadding(k.dp(20), k.dp(16), k.dp(20), k.dp(10))
            addView(gaugesLeftTitle, k.lp(-1, -2))
            addView(holder, k.lp(-1, 0, 1f, t = 12))
            addView(tabRow, k.lp(-1, k.dp(54), t = 8))
        }
        addView(inside, FrameLayout.LayoutParams(-1, -1))
        visibility = if (gaugesOpen) View.VISIBLE else View.GONE
    }

    internal fun openGaugesLeft(i: Int) {
        val idx = i.coerceIn(0, gaugesLeftPages.lastIndex)
        gaugesLeftIndex = idx
        gaugesLeftTitle.text = a.getString(gaugesLeftPages[idx].second).uppercase(Locale.getDefault())
        gaugesLeftPages.forEachIndexed { n, (_, _, v) -> v.visibility = if (n == idx) View.VISIBLE else View.INVISIBLE }
        gaugesLeftTabs.forEachIndexed { n, t ->
            val selected = n == idx
            t.view.isSelected = selected
            val fg = k.color(if (selected) R.color.text_value else R.color.text_sub)
            t.icon.setColorFilter(fg); t.label.setTextColor(fg)
            t.view.alpha = if (selected) 1f else .62f
            t.view.background = if (selected) HeroGlass.tile(a, false) else null
        }
    }

    // ── Gauges 3-panel Right card: pure full-height Live Gauge ──

    internal val gauges: SimpleDrivingPage = SimpleDrivingPage(a, GaugePlace.TYRES).apply {
        card.background = null; card.elevation = 0f
    }
    internal val gaugesStage: FrameLayout = FrameLayout(a).apply {
        background = HeroGlass.of(a)
        setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(12))
        addView(gauges, FrameLayout.LayoutParams(-1, -1))
        visibility = if (gaugesOpen) View.VISIBLE else View.GONE
    }

    /** Smoothly switches between the 3 Hero pills in-place with zero Activity flash. */
    fun showMode(target: HeroTopBar.Tab, leftTab: Int? = null, animate: Boolean = true) {
        mode = target
        topBar.select(target, animate = animate)
        if (leftTab != null) openGaugesLeft(leftTab)

        val isVehicle = target == HeroTopBar.Tab.VEHICLE
        val isGauges = target == HeroTopBar.Tab.GAUGES
        val isClimate = target == HeroTopBar.Tab.CLIMATE

        fun fade(v: View, show: Boolean) {
            v.animate().cancel()
            if (!animate) {
                v.alpha = if (show) 1f else 0f
                v.visibility = if (show) View.VISIBLE else View.GONE
                return
            }
            if (show) {
                if (v.visibility != View.VISIBLE) {
                    v.alpha = 0f
                    v.visibility = View.VISIBLE
                }
                v.animate().alpha(1f).setDuration(220L).withEndAction(null).start()
            } else if (v.visibility == View.VISIBLE) {
                v.animate().alpha(0f).setDuration(180L).withEndAction { v.visibility = View.GONE }.start()
            }
        }

        // Pill 1 (Vehicle): pure full-screen 3D car + floating smoked-glass HUD (no side card)
        card.visibility = View.GONE
        board.leftSlot?.visibility = if (isGauges) View.VISIBLE else View.GONE
        fade(vehicleHud.view, isVehicle)

        // Pill 2 (Gauges / Energy): 3-panel tech cockpit
        fade(gaugesLeftCard, isGauges)
        fade(gaugesStage, isGauges)
        fade(pill, isGauges)

        // Pill 3 (Climate): widescreen real MG4 dash + single smoked-glass card
        fade(climatePanel.view, isClimate)

        stage.driftMode = isGauges
        stage.overlay.visibility = if (isClimate) View.GONE else View.VISIBLE
        stage.touch.visibility = if (isClimate) View.GONE else View.VISIBLE
        gauges.shown(shown && isGauges)
        chrono.shown(shown && isGauges)
        if (!isClimate) board.room.post { board.aim(animate = animate) }
    }

    /** Backwards-compatible helper for toggling Vehicle <-> Gauges. */
    fun showGaugesStage(open: Boolean, leftTab: Int? = null) {
        showMode(if (open) HeroTopBar.Tab.GAUGES else HeroTopBar.Tab.VEHICLE, leftTab)
    }

    // ── Lean 4-tab Vehicle card: Vehicle · Drive · Aids · Media ──

    internal val pages = listOf(
        HeroBoard.Page(R.drawable.ic_car, R.string.hero_vehicle, vehicle(), R.string.hero_tab_vehicle),
    ) + more + listOf(
        HeroBoard.Page(R.drawable.ic_music, R.string.hero_media, mediaAndState(), R.string.hero_tab_media),
    )

    private val board: HeroBoard by lazy {
        HeroBoard(
            a, stage, pages, pill,
            top = topBar.view,
            altLeft = gaugesLeftCard,
            rightPanel = gaugesStage,
        )
    }
    internal val card get() = board.card
    internal val index get() = board.index
    internal fun open(i: Int) = board.open(i)

    // ── Under the car: ready, the gear, the battery ──

    internal val ready = k.text("‹ ${a.getString(R.string.hero_ready)} ›", 22f, R.color.accent_energy).apply { visibility = View.GONE }
    internal val gears = listOf("P", "R", "N", "D").map { k.text(it, 24f) }
    private val battery = k.text("", 22f)
    internal val pill = k.row().apply {
        background = HeroGlass.of(a, 14); setPadding(k.dp(22), 0, k.dp(22), 0)
        addView(ready, k.lp(-2, -2, r = 20))
        gears.forEachIndexed { i, g -> addView(g, k.lp(-2, -2, l = if (i > 0) 18 else 0)) }
        addView(battery, k.lp(-2, -2, l = 24))
    }

    override val middle: View get() = board.room

    fun mount(body: LinearLayout) {
        board.mount(body)
        // Mount floating Vehicle HUD and widescreen Climate panel inside the Hero room, keeping topBar on top.
        board.room.addView(vehicleHud.view, FrameLayout.LayoutParams(-1, -1))
        board.room.addView(climatePanel.view, FrameLayout.LayoutParams(-1, -1))
        topBar.view.bringToFront()
        openGaugesLeft(0)
        showMode(mode, animate = false)
        start()
    }

    // ── Live data updates ──

    fun trips(km: String, count: String) {
        trips.second.text = if (count.isBlank()) km else "$km · $count"
    }

    fun load(cpuPct: Int?, ramMb: Pair<Int, Int>?) {
        val c = cpuPct?.let { "$it%" } ?: "—"
        val r = ramMb?.let { (u, t) -> if (t > 0) "${u * 100 / t}%" else null } ?: "—"
        headUnit.second.text = "CPU $c · RAM $r"
    }

    fun tyre(i: Int, pressure: String, temp: Int?, condition: TyreStatus) {
        conditions[i] = condition.takeIf { pressure != "—" || condition != TyreStatus.NORMAL }
        val colour = TyreStatus.color(condition, false, k.color(R.color.text_value), k.color(R.color.accent_danger))
        pressures[i].text = pressure; pressures[i].setTextColor(colour)
        temperatures[i].text = condition.label?.let { a.getString(it) } ?: temp?.let { "$it °C" } ?: ""
        val alert = condition != TyreStatus.NORMAL
        val pinText = if (pressure == "—" && !alert) null else listOfNotNull(pressure.takeIf { it != "—" }, condition.label?.let { a.getString(it) }).joinToString("\n")
        tyrePins[i].update(pinText, if (alert) colour else null, urgent = alert)
        if (i < 3) return
        val worst = conditions.filterNotNull().maxByOrNull { if (it == TyreStatus.LOW_PRESSURE) 4 else it.ordinal }
        tyres.second.text = if (worst == null) "—" else worst.label?.let { a.getString(it) } ?: a.getString(R.string.hero_ok)
        tyres.second.setTextColor(if (worst == null) k.color(R.color.text_value) else TyreStatus.color(worst, false, k.color(R.color.text_value), k.color(R.color.accent_danger)))
    }

    private fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                shown = true
                gauges.shown(gaugesOpen)
                chrono.shown(gaugesOpen)
                launch { ClimateHold.status.collect { follow() } }
                launch { MediaHub.now.collect { media.render(it) } }
                launch { while (true) { power(); delay(POWER_MS) } }
                try { awaitCancellation() } finally { shown = false; gauges.shown(false); chrono.shown(false) }
            }
        }
    }

    private class Reading(val gun: Boolean?, val ready: Boolean?, val kw: Float?)

    private suspend fun power() {
        val r = withContext(Dispatchers.IO) { read() }
        ready.visibility = if (r.ready == true) View.VISIBLE else View.GONE
        val s = CarBridge.state.value
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        gun(r.gun.takeIf { plugged })
        val power = if (r.kw == null || plugged) 0f else r.kw / if (r.kw > 0) DriftGaugeMath.PowerScale.of(prefs).maxDrawKw else REGEN_KW
        val warm = s.driverTemp?.takeIf { s.hvacOn == true }?.let { it >= WARM_C }
        stage.car3d.studio(power, (TrueSocStore.shownPercent(s) ?: 0) / 100f, warm)
    }

    private fun read(): Reading {
        if (BuildConfig.MOCK) return Reading(true, true, app.mg4dash.cards.CarCard.debugLiveKw?.takeIf { it != 0f })
        fun <T> tried(read: () -> T): T? = try { read() } catch (_: Exception) { null }
        val volts = tried { CarProps.getFloat(CarProps.BMS_PACK_VOL) }?.takeIf { it in 100f..900f }
        val amps = tried { CarProps.getFloat(CarProps.BMS_PACK_CRNT) }?.takeIf { it.isFinite() }
        return Reading(tried { CarBridge.chargeLockLocked() }, tried { ReadyState.ready() }, if (volts != null && amps != null) volts * amps / 1000f else null)
    }

    internal fun gun(locked: Boolean?) {
        gunLocked = locked
        when (locked) {
            null -> plug.set(R.drawable.ic_sc_charge_lock, R.string.hero_plug, enabled = false) {}
            true -> plug.set(R.drawable.ic_sc_charge_lock, R.string.hero_plug_locked, R.string.hero_plug_ask) { CarBridge.setChargeLock(false) }
            false -> plug.set(R.drawable.ic_sc_charge_lock_open, R.string.hero_plug_unlocked) { CarBridge.setChargeLock(true) }
        }
        updatePortPin()
    }

    private fun updatePortPin() {
        val plugged = VehicleState.isPlugged(car.chargeStatus)
        if (!plugged) { portPin.update(null); return }
        val label = when {
            VehicleState.isDischarging(car) -> a.getString(R.string.chg_v2l)
            VehicleState.isCharging(car.chargeStatus) -> a.getString(R.string.hero_charge)
            gunLocked == true -> a.getString(R.string.hero_plug_locked)
            gunLocked == false -> a.getString(R.string.hero_plug_unlocked)
            else -> a.getString(R.string.hero_plug)
        }
        val accent = when {
            VehicleState.isDischarging(car) -> k.color(R.color.accent_heat)
            VehicleState.isCharging(car.chargeStatus) -> k.color(R.color.accent_energy)
            else -> null
        }
        portPin.update(label, accent, urgent = VehicleState.isCharging(car.chargeStatus) || VehicleState.isDischarging(car))
    }

    private var gear: Int? = null

    fun openings(rawGear: Int?, positions: List<Float?>, lockNow: Boolean?, available: Boolean) {
        gear = rawGear
        gears.forEachIndexed { i, g -> g.alpha = if (rawGear == i + 1) 1f else .35f }
        if (lockNow != null && locked != null && lockNow != locked) stage.car3d.flashHazard(2)
        locked = lockNow
        when (lockNow) {
            null -> lock.set(R.drawable.ic_sc_doors, R.string.hero_doors) { a.toggleDoors(null) }
            true -> lock.set(R.drawable.ic_sc_doors, R.string.hero_locked, R.string.hero_unlock_ask) { a.toggleDoors(true) }
            false -> lock.set(R.drawable.ic_sc_doors_open, R.string.hero_unlocked) { a.toggleDoors(false) }
        }
        val known = available && positions.any { it != null }
        when {
            !available -> windows.set(R.drawable.ic_window, R.string.hero_windows, enabled = false) {}
            CarWindows.moving -> windows.set(R.drawable.ic_window, R.string.hero_windows_stop) { CarWindows.stopAll(ORIGIN) }
            known && positions.any { (it ?: 0f) > .02f } -> windows.set(R.drawable.ic_window, R.string.hero_windows_open) { CarWindows.all(false, ORIGIN) }
            else -> windows.set(R.drawable.ic_window, R.string.hero_windows, R.string.hero_vent_ask) { vent() }
        }
        follow()
    }

    fun render(s: VehicleState) {
        car = s
        gauges.render(s)
        vehicleHud.render(s)
        climatePanel.render(s)
        battery.text = listOfNotNull(TrueSocStore.shownPercent(s)?.let { "$it %" }, s.rangeKm?.let { Units.distText(a, it.toFloat()) }).joinToString("  ·  ")
        val odoText = s.odometerKm?.let { String.format(Locale.getDefault(), "%,d %s", Math.round(Units.dist(a, it.toFloat())), Units.distUnit(a)) }
        val outText = s.outsideTemp?.let { "${Math.round(it)} °C" }
        odoOut.second.text = listOfNotNull(odoText, outText).joinToString(" · ").ifEmpty { "—" }
        updatePortPin()
        follow()
    }

    private fun follow() {
        val g = gear ?: return
        val phase = ClimateHold.status.value.phase
        val keeping = phase == ClimateHold.Phase.ARMED || phase == ClimateHold.Phase.WAITING || phase == ClimateHold.Phase.ON
        val plugged = VehicleState.isPlugged(car.chargeStatus)
        if (!controller.update(g, car.speedKmh, plugged, keeping)) return
        stage.face(controller.side)
    }

    override fun preview(on: Boolean, flicked: () -> Unit) {
        gauges.demo = on; gauges.flicked = flicked
        if (on) showGaugesStage(true) else gauges.refreshOptions()
    }

    override fun refreshGauges() { gauges.refreshOptions() }

    internal companion object {
        private const val ASK_MS = 3_000L
        private const val POWER_MS = 500L
        private const val REGEN_KW = 60f
        private const val WARM_C = 22f
        private const val VENT = .12f
        private const val ORIGIN = "vehicle page"
    }
}
