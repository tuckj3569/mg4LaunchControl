package app.mg4dash.pages

import android.content.Intent
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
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
    startOnClimate: Boolean = false,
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
    internal var climateOpen: Boolean = startOnClimate
        private set
    internal val gaugesOpen: Boolean get() = !climateOpen && mode == HeroTopBar.Tab.GAUGES
    internal val keeperOpen: Boolean get() = !climateOpen && mode == HeroTopBar.Tab.KEEPER

    /** Unified 3-pill top switcher for the 3D Cockpit: Vehicle · Gauges · Keeper (Climate lives on the left sidebar). */
    internal val topBar = HeroTopBar(a, initialMode) { tab ->
        showMode(tab)
        true
    }

    internal val vehicleHud = app.mg4dash.ui.HeroVehicleHud(
        a,
        look = look,
        openClimate = { showClimateOverlay(true) },
        onToggleLock = { a.toggleDoors(locked) },
        onTogglePlug = {
            val l = gunLocked ?: return@HeroVehicleHud
            a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setChargeLock(!l) }
        },
        onWindows = { close -> if (close) CarWindows.all(false, ORIGIN) else vent() },
        onStyle = { style() },
    )
    internal val keeperHud = app.mg4dash.ui.HeroKeeperHud(
        a,
        onToggleLock = { a.toggleDoors(locked) },
        onCabinFx = { warm, active ->
            if (active && warm != null) {
                stage.climate(app.mg4dash.showroom.Car3dShot.Cabin(warm = warm, power = 1f, face = true, screen = warm))
            } else {
                stage.climate(null)
            }
        },
    )
    internal val climatePanel = app.mg4dash.ui.HeroClimatePanel(a, look)

    /** 3D-projected live tyre pressure/warning pins around the four wheels (tapping jumps straight to Gauges -> Tyres). */
    internal val tyrePins = listOf(
        pins.add(.94f, .36f, 1.27f, floatArrayOf(1f, .15f, .15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
        pins.add(-.94f, .36f, 1.27f, floatArrayOf(-1f, .15f, .15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
        pins.add(.94f, .38f, -1.46f, floatArrayOf(1f, .15f, -.15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
        pins.add(-.94f, .38f, -1.46f, floatArrayOf(-1f, .15f, -.15f), offsetYDp = 24f) { showGaugesStage(true, leftTab = 0) },
    )
    /** 3D-projected X-ray battery & motor pins shown automatically during Pill 2 -> Energy X-ray mode. */
    private val batteryPin = pins.add(0f, .24f, -.05f, floatArrayOf(0f, .15f, 0f), offsetYDp = 28f) { showMode(HeroTopBar.Tab.GAUGES, leftTab = 2) }
    private val motorPin = pins.add(0f, .40f, -1.35f, floatArrayOf(0f, .2f, -.5f), offsetYDp = -22f) { showMode(HeroTopBar.Tab.GAUGES, leftTab = 2) }
    /** 3D-projected charge port badge when plugged in (tapping morphs smoothly to Gauges -> Energy X-ray in-place). */
    internal val portPin = pins.add(.95f, .96f, -1.60f, floatArrayOf(.85f, .25f, -.45f), offsetYDp = -18f) {
        showMode(HeroTopBar.Tab.GAUGES, leftTab = 2)
    }
    private val tyrePinTexts = arrayOfNulls<String>(4)
    private val tyrePinColors = arrayOfNulls<Int>(4)
    private val tyrePinAlerts = BooleanArray(4)
    private var lastKw = 0f

    /** Top-right clock & outside temperature micro-pill for Pill 1 & Pill 2. */
    private val statusClockText = TextView(a).apply {
        textSize = 17f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        includeFontPadding = false
    }
    private val statusOutText = TextView(a).apply {
        textSize = 16f
        setTextColor(k.color(R.color.text_sub))
        includeFontPadding = false
        visibility = View.GONE
    }
    private val topRightPill = k.row().apply {
        background = HeroGlass.of(a, 14)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(14), k.dp(8), k.dp(14), k.dp(8))
        addView(statusClockText, k.lp(-2, -2))
        addView(statusOutText, k.lp(-2, -2, l = 10))
    }.also { MinText.exempt(it) }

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

    // ── Gauges 3-panel Left tab 3: Energy & X-Ray Telemetry ──

    private val enSoc = k.text("—", 42f, light = true)
    private val enRange = k.text("—", 20f, R.color.text_sub)
    private val enKw = k.text("0.0 kW", 28f, light = true)
    private val enStatus = k.text("—", 18f, R.color.text_sub)
    private var batHeatOn = false
    private val enHeatBtn: TextView = HeroGlass.chip(k, a, a.getString(R.string.en_heating), 15f) {
        batHeatOn = !batHeatOn
        HeroGlass.light(a, enHeatBtn, batHeatOn)
        a.lifecycleScope.launch(Dispatchers.IO) { CarProps.setInt(CarProps.DRVNG_PTC_HEAT, if (batHeatOn) 2 else 1, "battery heating") }
        refresh3dPins()
    }
    private val enChargeBtn = HeroGlass.chip(k, a, a.getString(R.string.hero_charge), 15f) {
        a.lifecycleScope.launch(Dispatchers.IO) {
            if (VehicleState.isCharging(car.chargeStatus)) CarBridge.stopCharge() else CarBridge.startCharge()
        }
    }
    private val enV2lBtn = HeroGlass.chip(k, a, a.getString(R.string.chg_v2l), 15f) {
        a.lifecycleScope.launch(Dispatchers.IO) {
            if (VehicleState.isDischarging(car)) CarBridge.stopV2L() else CarBridge.startV2L()
        }
    }
    private val limitPcts = listOf(80, 90, 100)
    private val limitChips: List<TextView> = limitPcts.map { pct ->
        HeroGlass.chip(k, a, "$pct%", 15f) {
            app.mg4dash.energy.ChargeLimit.set(a, pct)
            paintLimitChips()
        }
    }
    private fun paintLimitChips() {
        val cur = prefs.chargeLimit
        limitPcts.forEachIndexed { i, pct -> HeroGlass.light(a, limitChips[i], cur == pct) }
    }

    private var currentIdx = 3
    private val currentLabels by lazy { listOf("6 A", "8 A", "16 A", a.getString(R.string.en_max)) }
    private val enCurrentBtn: TextView = HeroGlass.chip(k, a, "AC · Max", 15f) {
        Windows.pick(a, a.getString(R.string.en_ac_current), currentLabels, selected = currentIdx) { idx ->
            currentIdx = idx
            enCurrentBtn.text = "AC · ${currentLabels[idx]}"
            a.lifecycleScope.launch(Dispatchers.IO) { CarProps.setInt(CarProps.ALTNG_CHRG_CRNT, idx + 1, "AC current") }
        }
    }

    private fun energyPanel() = k.column().apply {
        addView(k.row().apply {
            background = HeroGlass.tile(a, false)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10))
            addView(k.column().apply {
                addView(enSoc, k.lp(-1, -2))
                addView(enRange, k.lp(-1, -2, t = 2))
            }, k.lp(0, -2, 1f))
            addView(k.column().apply {
                gravity = Gravity.END
                addView(enKw, k.lp(-2, -2))
                addView(enStatus, k.lp(-2, -2, t = 2))
            }, k.lp(-2, -2))
        }, k.lp(-1, 0, 1.05f))
        // Charge Limit 80% · 90% · 100%
        addView(k.row().apply {
            limitChips.forEachIndexed { i, c -> addView(c, k.lp(0, -1, 1f, l = if (i > 0) 6 else 0)) }
        }, k.lp(-1, k.dp(46), t = 8))
        // Charge · V2L
        addView(k.row().apply {
            addView(enChargeBtn, k.lp(0, -1, 1f))
            addView(enV2lBtn, k.lp(0, -1, .85f, l = 6))
        }, k.lp(-1, k.dp(48), t = 8))
        // AC Current (6A/8A/16A/Max) · Battery Heating
        addView(k.row().apply {
            addView(enCurrentBtn, k.lp(0, -1, .9f))
            addView(enHeatBtn, k.lp(0, -1, 1.1f, l = 6))
        }, k.lp(-1, k.dp(46), t = 8))
        paintLimitChips()
    }

    private val gaugesLeftTitle = k.title("")
    private val gaugesLeftPages = listOf(
        Triple(R.drawable.ic_car, R.string.hero_tyres_only, tyresGrid() as View),
        Triple(R.drawable.ic_chrono, R.string.hero_chrono, chrono as View),
        Triple(R.drawable.ic_bolt, R.string.hero_top_energy, energyPanel() as View),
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
        // Smooth 60 fps X-ray morph when Energy tab (index 2) is open inside Gauges
        stage.xrayMode = gaugesOpen && idx == 2
        refresh3dPins()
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

    /** Switches into or out of the full-bleed Climate dash (opened from the left sidebar Aircon icon or Quick Climate temp). */
    fun showClimateOverlay(open: Boolean, animate: Boolean = true) {
        climateOpen = open
        applyVisibility(animate)
    }

    /** Smoothly switches between the 3 3D Cockpit pills (Vehicle · Gauges · Keeper) in-place with zero Activity flash. */
    fun showMode(target: HeroTopBar.Tab, leftTab: Int? = null, animate: Boolean = true) {
        climateOpen = false
        mode = target
        topBar.select(target, animate = animate)
        if (leftTab != null) openGaugesLeft(leftTab)
        applyVisibility(animate)
    }

    private fun applyVisibility(animate: Boolean) {
        val isClimate = climateOpen
        val isVehicle = !isClimate && mode == HeroTopBar.Tab.VEHICLE
        val isGauges = !isClimate && mode == HeroTopBar.Tab.GAUGES
        val isKeeper = !isClimate && mode == HeroTopBar.Tab.KEEPER

        fun fade(v: View, show: Boolean, slideDx: Float = 0f) {
            v.animate().cancel()
            if (!animate) {
                v.alpha = if (show) 1f else 0f
                v.translationX = 0f
                v.visibility = if (show) View.VISIBLE else View.GONE
                return
            }
            if (show) {
                if (v.visibility != View.VISIBLE) {
                    v.alpha = 0f
                    v.translationX = slideDx
                    v.visibility = View.VISIBLE
                }
                v.animate().alpha(1f).translationX(0f).setDuration(240L)
                    .setInterpolator(android.view.animation.DecelerateInterpolator(2f))
                    .withEndAction(null).start()
            } else if (v.visibility == View.VISIBLE) {
                v.animate().alpha(0f).translationX(slideDx * .6f).setDuration(180L)
                    .withEndAction { v.visibility = View.GONE; v.translationX = 0f }.start()
            }
        }

        card.visibility = View.GONE
        fade(topBar.view, !isClimate)
        fade(vehicleHud.view, isVehicle, -k.dp(24).toFloat())
        fade(keeperHud.view, isKeeper, -k.dp(24).toFloat())
        fade(gaugesLeftCard, isGauges, -k.dp(36).toFloat())
        fade(gaugesStage, isGauges, k.dp(36).toFloat())
        fade(pill, !isClimate)
        fade(topRightPill, !isClimate)
        fade(climatePanel.backdrop, isClimate)
        fade(climatePanel.view, isClimate)
        app.mg4dash.ui.Dock.highlightHero(a, isClimate)

        board.stageInsetLeft = if (!isClimate) k.dp(HeroBoard.CARD_W + 12) else 0
        board.stageInsetRight = if (isGauges) k.dp(HeroBoard.CARD_W + 12) else 0
        stage.driftMode = isGauges
        stage.xrayMode = isGauges && gaugesLeftIndex == 2
        if (isKeeper) stage.face(HeroSide.KEEPER) else if (isVehicle) stage.face(controller.side)
        refresh3dPins()
        stage.overlay.visibility = if (isClimate) View.GONE else View.VISIBLE
        stage.touch.visibility = if (isClimate) View.GONE else View.VISIBLE
        gauges.shown(shown && isGauges)
        chrono.shown(shown && isGauges)
        if (!isClimate) board.aim(animate = animate)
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
        // Mount floating Vehicle HUD, Keeper HUD, top-right clock pill, and full-bleed Climate panel inside Hero room.
        board.room.addView(vehicleHud.view, FrameLayout.LayoutParams(-1, -1))
        board.room.addView(keeperHud.view, FrameLayout.LayoutParams(-1, -1))
        board.room.addView(topRightPill, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            topMargin = k.dp(10); rightMargin = k.dp(16)
        })
        board.room.addView(climatePanel.view, FrameLayout.LayoutParams(-1, -1))
        // Its dashboard over the 3D car and under the page: the whole screen, the sidebar included
        a.findViewById<ViewGroup>(android.R.id.content).let { it.addView(climatePanel.backdrop, it.indexOfChild(stage) + 1, FrameLayout.LayoutParams(-1, -1)) }
        topBar.view.bringToFront()
        openGaugesLeft(0)
        applyVisibility(animate = false)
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
        tyrePinTexts[i] = pinText
        tyrePinColors[i] = if (alert) colour else null
        tyrePinAlerts[i] = alert
        refresh3dPins()
        if (i < 3) return
        val worst = conditions.filterNotNull().maxByOrNull { if (it == TyreStatus.LOW_PRESSURE) 4 else it.ordinal }
        tyres.second.text = if (worst == null) "—" else worst.label?.let { a.getString(it) } ?: a.getString(R.string.hero_ok)
        tyres.second.setTextColor(if (worst == null) k.color(R.color.text_value) else TyreStatus.color(worst, false, k.color(R.color.text_value), k.color(R.color.accent_danger)))
    }

    /** Auto-swaps 3D callout pins: alerts-only tyres on Vehicle, all 4 tyres on Gauges->Tyres, Battery+Motor on Gauges->Energy X-ray. */
    private fun refresh3dPins() {
        val isXray = gaugesOpen && gaugesLeftIndex == 2
        val isVehicle = mode == HeroTopBar.Tab.VEHICLE
        for (i in 0..3) {
            val show = when {
                isXray -> false
                isVehicle -> tyrePinAlerts[i]
                else -> gaugesOpen
            }
            tyrePins[i].update(if (show) tyrePinTexts[i] else null, tyrePinColors[i], urgent = tyrePinAlerts[i])
        }
        if (isXray) {
            val socPct = TrueSocStore.shownPercent(car)
            val batText = listOfNotNull(
                socPct?.let { "Battery $it%" },
                if (batHeatOn) a.getString(R.string.en_heating) else null,
            ).joinToString("\n").ifEmpty { "Battery" }
            batteryPin.update(batText, if (batHeatOn) k.color(R.color.accent_heat) else k.color(R.color.accent_energy), urgent = true)
            val motorColor = when {
                lastKw < -0.5f -> k.color(R.color.accent_energy)
                lastKw > 0.5f -> k.color(R.color.accent_heat)
                else -> null
            }
            motorPin.update(String.format(Locale.getDefault(), "Motor %+.1f kW", lastKw), motorColor, urgent = true)
        } else {
            batteryPin.update(null)
            motorPin.update(null)
        }
    }

    private fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                shown = true
                gauges.shown(gaugesOpen)
                chrono.shown(gaugesOpen)
                launch { ClimateHold.status.collect { follow() } }
                launch { MediaHub.now.collect { media.render(it) } }
                launch { while (true) { statusClockText.text = app.mg4dash.system.Clock.hm(a, java.util.Date()); delay(30_000L) } }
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
        val socFrac = (TrueSocStore.shownPercent(s) ?: 0) / 100f
        stage.car3d.studio(power, socFrac, warm)
        val lim = prefs.chargeLimit.takeIf { it in 50..100 }?.let { it / 100f }
        stage.car3d.energy(socFrac, lim, batHeatOn, fast = false, drive = power)
        val kwVal = r.kw ?: 0f
        lastKw = kwVal
        enKw.text = String.format(Locale.getDefault(), "%+.1f kW", kwVal)
        enKw.setTextColor(when {
            kwVal < -0.5f -> k.color(R.color.accent_energy)
            kwVal > 0.5f -> k.color(R.color.accent_heat)
            else -> k.color(R.color.text_value)
        })
        if (gaugesOpen && gaugesLeftIndex == 2) refresh3dPins()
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
        vehicleHud.renderPlug(locked)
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
        val anyOpen = available && positions.any { (it ?: 0f) > .02f }
        vehicleHud.renderLock(lockNow)
        vehicleHud.renderWindows(anyOpen, available)
        keeperHud.renderOpenings(lockNow, anyOpen)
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

    fun refreshPaint() { vehicleHud.refreshPaint() }

    fun render(s: VehicleState) {
        car = s
        gauges.render(s)
        vehicleHud.render(s)
        keeperHud.render(s)
        climatePanel.render(s)
        val socPct = TrueSocStore.shownPercent(s)
        enSoc.text = socPct?.let { "$it%" } ?: "—"
        enRange.text = s.rangeKm?.let { Units.distText(a, it.toFloat()) } ?: "—"
        val chg = VehicleState.isCharging(s.chargeStatus)
        val v2l = VehicleState.isDischarging(s)
        enStatus.text = when {
            v2l -> a.getString(R.string.chg_v2l)
            chg -> a.getString(R.string.hero_charge)
            VehicleState.isPlugged(s.chargeStatus) -> a.getString(R.string.hero_plug)
            else -> a.getString(R.string.hero_ready)
        }
        HeroGlass.light(a, enChargeBtn, chg)
        HeroGlass.light(a, enV2lBtn, v2l)
        HeroGlass.light(a, enHeatBtn, batHeatOn)
        paintLimitChips()
        val outStr = s.outsideTemp?.let { "${Math.round(it)}°C" }
        statusOutText.visibility = if (outStr != null) View.VISIBLE else View.GONE
        if (outStr != null) statusOutText.text = "·  $outStr"
        refresh3dPins()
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
