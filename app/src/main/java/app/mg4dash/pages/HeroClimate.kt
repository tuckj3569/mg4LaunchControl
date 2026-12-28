package app.mg4dash.pages

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.AcCycle
import app.mg4dash.climate.AirTone
import app.mg4dash.climate.AutoAirVolume
import app.mg4dash.climate.ClimateHold
import app.mg4dash.showroom.AirFlow
import app.mg4dash.showroom.CarLook
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.FitText
import app.mg4dash.ui.HeroBoard
import app.mg4dash.ui.HeroGlass
import app.mg4dash.ui.HeroKeeperPanel
import app.mg4dash.ui.HeroTopBar
import app.mg4dash.ui.Kit
import app.mg4dash.ui.SegmentedGauge
import app.mg4dash.ui.ShortcutTiles
import app.mg4dash.ui.TempCalibration
import app.mg4dash.ui.Windows
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Climate page in Hero mode (Settings › Car):
 * - Same Hero layout as Vehicle & Energy: unified central top pill (Vehicle · Gauges · Climate · Energy),
 *   4-tab labeled smoked-glass card on the left, and compact climate status pill at the bottom.
 * - Full-bleed widescreen (1920×720 / 2400×900) real MG4 dashboard image (dash only, no seats crop),
 *   painted in the driver's body colour, with live animated vent airflow streams and tappable smoked-glass
 *   outlet pills (Screen · Face · Feet · Rear defrost) directly over the dash.
 */
internal class HeroClimate(
    private val a: ClimateActivity,
    private val look: CarLook,
    private val toggleFlow: (Int) -> Unit,
    private val chooseSide: () -> Unit,
    private val refresh: () -> Unit,
) {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    internal val keeper = HeroKeeperPanel(a)
    internal val topBar = HeroTopBar(a, HeroTopBar.Tab.CLIMATE)

    private var rhd = look.rhd ?: (CarProps.rightHandDrive() ?: prefs.raw.getBoolean("rhd_cached", false))
    private var airTone: AirTone? = null
    private var dashKey: String? = null
    private val controls = mutableListOf<View>()

    // ── Widescreen real MG4 dashboard backdrop (2400 × 900 dash only) ──

    internal val dashImage = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_XY }
    internal val air = AirFlow(a).apply { day = false }
    private val tint = View(a)
    private val leftFade = View(a).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xEE05080B.toInt(), 0xB805080B.toInt(), 0x2805080B.toInt(), 0x0005080B),
        )
    }

    internal val dashBackdrop: FrameLayout = object : FrameLayout(a) {
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (changed) post { placeDash() }
        }
    }.apply {
        setBackgroundColor(0xFF05080B.toInt())
        addView(dashImage, FrameLayout.LayoutParams(-1, -1))
        addView(tint, FrameLayout.LayoutParams(-1, -1))
        addView(air, FrameLayout.LayoutParams(-1, -1))
        addView(leftFade, FrameLayout.LayoutParams(-1, -1))
        setOnLongClickListener { chooseSide(); true }
    }

    // ── Tappable smoked-glass outlet pills on the widescreen dash ──

    private fun dashPill(labelRes: Int, iconRes: Int, onClick: () -> Unit): TextView = TextView(a).apply {
        text = a.getString(labelRes)
        textSize = 17f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        includeFontPadding = false
        val d = ContextCompat.getDrawable(a, iconRes)?.mutate()
        d?.setBounds(0, 0, k.dp(24), k.dp(24))
        setCompoundDrawables(d, null, null, null)
        compoundDrawablePadding = k.dp(8)
        setPadding(k.dp(14), k.dp(8), k.dp(16), k.dp(8))
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
        setOnLongClickListener { chooseSide(); true }
    }

    internal val dashScreen = dashPill(R.string.hero_dash_screen, R.drawable.ic_flow_screen) { toggleFlow(2) }
    internal val dashFace = dashPill(R.string.hero_dash_face, R.drawable.ic_flow_face) { toggleFlow(0) }
    internal val dashFeet = dashPill(R.string.hero_dash_feet, R.drawable.ic_flow_feet) { toggleFlow(1) }
    internal val dashRear = dashPill(R.string.hero_dash_rear, R.drawable.ic_sc_defrost) { CarBridge.toggleDefrostRear() }

    private val dashOverlay = FrameLayout(a).apply {
        addView(dashScreen, FrameLayout.LayoutParams(-2, -2))
        addView(dashFace, FrameLayout.LayoutParams(-2, -2))
        addView(dashFeet, FrameLayout.LayoutParams(-2, -2))
        addView(dashRear, FrameLayout.LayoutParams(-2, -2))
    }

    private fun paintDashPill(v: TextView, on: Boolean, accentColor: Int) {
        val d = a.resources.displayMetrics.density
        val fg = if (on) accentColor else k.color(R.color.text_value)
        v.setTextColor(fg)
        v.compoundDrawables[0]?.setTint(fg)
        v.background = GradientDrawable().apply {
            cornerRadius = 14 * d
            setColor(if (on) 0xE210161D.toInt() else 0xC4121820.toInt())
            setStroke(
                if (on) maxOf(2, (1.5f * d).toInt()) else maxOf(1, d.toInt()),
                if (on) (accentColor and 0x00FFFFFF) or (0xE6 shl 24) else HeroGlass.LINE,
            )
        }
        v.alpha = if (on) 1f else .82f
    }

    // ── Page 1: Temperature, modes, fan ──

    private val temp = k.text("—", 54f, light = true).apply {
        gravity = Gravity.CENTER
        FitText.apply(this, 54f, 34f)
        setOnLongClickListener { TempCalibration.showOptions(a, refresh); true }
    }
    private val tempGauge = SegmentedGauge(a).apply {
        segments = 17
        onSegmentPick = { if (isEnabled) CarBridge.setTempSlot(it) }
    }
    private val fan = k.text("—", 36f, light = true).apply {
        gravity = Gravity.CENTER
        FitText.apply(this, 36f, 22f)
    }
    private val fanGauge = SegmentedGauge(a).apply {
        segments = VehicleState.FAN_MAX
        onSegmentPick = { if (isEnabled) CarBridge.setFanLevel(it + 1) }
    }
    private val power = chip(a.getString(R.string.hero_power)) { CarBridge.togglePower() }
    private val auto = chip(a.getString(R.string.hero_auto)) { CarBridge.toggleAuto() }.apply { AutoAirVolume.attach(a, this) }
    private val ac = chip(a.getString(R.string.hero_ac)) { CarBridge.toggleAc() }.apply { AcCycle.attach(this) }
    private val eco = chip("ECO") { CarBridge.toggleEco() }

    private fun chip(label: String, sp: Float = 20f, onClick: () -> Unit): TextView =
        HeroGlass.chip(k, a, label, sp, onClick).apply { FitText.apply(this, sp, 20f) }

    private fun climatePage() = k.column().apply {
        val tDown = HeroGlass.chip(k, a, "−", 36f) {}
        val tUp = HeroGlass.chip(k, a, "+", 36f) {}
        a.repeatOnHold(tDown) { CarBridge.stepTemp(-1) }
        a.repeatOnHold(tUp) { CarBridge.stepTemp(1) }
        val tRow = k.row().apply {
            addView(tDown, k.lp(k.dp(88), -1))
            addView(temp, k.lp(0, -1, 1f))
            addView(tUp, k.lp(k.dp(88), -1))
        }
        addView(tRow, k.lp(-1, 0, 1.1f))
        addView(tempGauge, k.lp(-1, k.dp(24), t = 6))

        val modeRow = k.row()
        val modeItems = listOfNotNull(power to 1f, auto to 1.42f, ac to .85f, (eco to .85f).takeIf { CarBridge.ecoShown })
        modeItems.forEachIndexed { i, (v, w) ->
            v.setPadding(k.dp(4), 0, k.dp(4), 0)
            modeRow.addView(v, k.lp(0, -1, w, l = if (i > 0) 6 else 0))
        }
        addView(modeRow, k.lp(-1, 0, .85f, t = 10))

        val fDown = HeroGlass.chip(k, a, "−", 34f) {
            val s = CarBridge.state.value
            if (s.hvacOn == true) {
                if (s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) CarBridge.togglePower()
                else CarBridge.stepFan(-1)
            }
        }
        val fUp = HeroGlass.chip(k, a, "+", 34f) { CarBridge.stepFan(1) }
        val fRow = k.row().apply {
            addView(fDown, k.lp(k.dp(88), -1))
            addView(fan, k.lp(0, -1, 1f))
            addView(fUp, k.lp(k.dp(88), -1))
        }
        addView(fRow, k.lp(-1, 0, .85f, t = 10))
        addView(fanGauge, k.lp(-1, k.dp(24), t = 6))
        controls += listOf(tDown, tUp, fDown, fUp, tempGauge, fanGauge, power, auto, ac, eco)
    }

    // ── Page 2: Defrost, airflow outlets, intake, heated comfort ──

    private val defFront = chip(a.getString(R.string.cl_def_front)) { CarBridge.toggleDefrostFront() }
    private val defRear = chip(a.getString(R.string.cl_def_rear)) { CarBridge.toggleDefrostRear() }
    private val outScreen = chip(a.getString(R.string.cl_windshield)) { toggleFlow(2) }
    private val outFace = chip(a.getString(R.string.cl_face)) { toggleFlow(0) }
    private val outFeet = chip(a.getString(R.string.cl_feet)) { toggleFlow(1) }
    private val intake = listOf(R.string.rc_inner, R.string.rc_outer, R.string.rc_auto).mapIndexed { i, label ->
        chip(a.getString(label)) { CarBridge.setRecirc(i) }
    }
    private val seatL = chip("") { CarBridge.stepSeatHeat(true) }
    private val seatR = chip("") { CarBridge.stepSeatHeat(false) }
    private val wheel = chip(a.getString(R.string.hero_wheel)) { CarBridge.toggleWheelHeat() }
    private val heatRow = k.row()

    private fun airPage() = k.column().apply {
        addView(row(defFront, defRear), k.lp(-1, 0, 1f))
        addView(row(outScreen, outFace, outFeet), k.lp(-1, 0, 1f, t = 10))
        addView(row(*intake.toTypedArray()), k.lp(-1, 0, 1f, t = 10))
        listOf(seatL, wheel, seatR).forEachIndexed { i, v -> heatRow.addView(v, k.lp(0, -1, 1f, l = if (i > 0) 8 else 0)) }
        addView(heatRow, k.lp(-1, 0, 1f, t = 10))
        controls += listOf(defFront, defRear, outScreen, outFace, outFeet, seatL, seatR, wheel) + intake
    }

    // ── Page 4: Climate options & stock HVAC ──

    private fun optionRow(title: Int, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val value = k.text("—", 20f, R.color.accent_action).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        val r = k.row().apply {
            background = HeroGlass.tile(a, false)
            setPadding(k.dp(14), k.dp(4), k.dp(14), k.dp(4))
            isClickable = true; isFocusable = true
            addView(k.text(a.getString(title), 20f).apply { FitText.apply(this, 20f, 20f) }, k.lp(0, -2, 1f, r = 8))
            addView(value, k.lp(-2, -2))
            setOnClickListener { onClick() }
        }
        return r to value
    }

    private val optAutoAir = optionRow(R.string.simple_air_auto) {
        val levels = listOf(R.string.cl_level_low, R.string.cl_level_medium, R.string.cl_level_high)
        Windows.pick(a, a.getString(R.string.simple_air_auto), levels.map { a.getString(it) },
            selected = CarBridge.state.value.autoAirVolume?.let { 2 - it } ?: -1) { CarBridge.setAutoAirVolume(2 - it) }
    }
    private val optCycle = optionRow(R.string.simple_cycle) { TempCalibration.showCycle(a) }
    private val optCal = optionRow(R.string.temp_cal_title) { TempCalibration.showOptions(a, refresh) }
    private val optDefLink = optionRow(R.string.cl_defrost_link) { CarBridge.setDefrostLinked(CarBridge.state.value.defrostLinked != true) }
    private val optEcoLink = optionRow(R.string.cl_eco_link) { CarBridge.setEcoLinked(CarBridge.state.value.ecoLinked != true) }
    private val optSide = optionRow(R.string.hero_side) { chooseSide() }

    private fun optionsPage() = k.column().apply {
        listOf(optAutoAir, optCycle, optCal, optDefLink, optEcoLink, optSide).forEachIndexed { i, (v, _) ->
            addView(v, k.lp(-1, 0, 1f, t = if (i > 0) 6 else 0))
        }
        val stock = Apps.stock(a, Apps.HVAC, Apps.HVAC_HMI)
        if (Apps.available(a, stock)) {
            addView(chip(a.getString(R.string.cl_stock)) { Apps.open(a, stock, "SAIC") }, k.lp(-1, 0, .9f, t = 8))
        }
        controls += listOf(optDefLink.first, optEcoLink.first)
    }

    private fun row(vararg views: View) = k.row().also { r ->
        views.forEachIndexed { i, v -> r.addView(v, k.lp(0, -1, 1f, l = if (i > 0) 8 else 0)) }
    }

    // ── Bottom status pill under the dash ──

    private val pillStatus = k.text("—", 22f)
    private val pillOutside = k.text("", 20f, R.color.text_sub)
    private val pillInside = k.text("", 20f, R.color.text_sub).apply { visibility = View.GONE }
    private val pill = k.row().apply {
        background = HeroGlass.of(a, 14)
        setPadding(k.dp(22), 0, k.dp(22), 0)
        gravity = Gravity.CENTER_VERTICAL
        addView(pillStatus, k.lp(-2, -2))
        addView(pillOutside, k.lp(-2, -2, l = 20))
        addView(pillInside, k.lp(-2, -2, l = 16))
    }

    internal val pages = listOf(
        HeroBoard.Page(R.drawable.ic_fan, R.string.hero_climate, climatePage(), R.string.hero_tab_climate),
        HeroBoard.Page(R.drawable.ic_flow_face, R.string.hero_air, airPage(), R.string.hero_tab_air),
        HeroBoard.Page(R.drawable.ic_chrono, R.string.hero_keeper, keeper.keeper, R.string.hero_tab_keep),
        HeroBoard.Page(R.drawable.ic_settings, R.string.hero_options, optionsPage(), R.string.hero_tab_options),
    )

    internal val board = HeroBoard(a, stage = null, pages = pages, under = pill, top = topBar.view, backdrop = dashBackdrop)
    internal val card get() = board.card
    internal val index get() = board.index
    internal fun open(i: Int) = board.open(i)

    fun mount(body: LinearLayout) {
        board.mount(body)
        // Tappable outlet pills sit cleanly inside board.room behind topBar & pill so touches hit them cleanly
        board.room.addView(dashOverlay, 0, FrameLayout.LayoutParams(-1, -1))
        board.room.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) board.room.post { placeDashPills() }
        }
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { ClimateHold.status.collect { keeper.keeper(it) } }
                launch { while (true) { delay(20_000); keeper.keeper(ClimateHold.status.value) } }
            }
        }
    }

    /** Fits the 2400×900 real MG4 dashboard across the full widescreen 1920×720 backdrop and aligns AirFlow to the vents. */
    internal fun placeDash() {
        val w = dashBackdrop.width.toFloat(); val h = dashBackdrop.height.toFloat()
        if (w <= 0f || h <= 0f) return
        // Center-crop / exact-fit 2400×900 (8:3 == 1920×720) dash across the whole widescreen backdrop
        val scale = maxOf(w / 1808f, h / 678f)
        val iw = 1808f * scale
        val ih = 678f * scale
        val ox = (w - iw) / 2f
        val imgTop = (h - ih) / 2f
        val oy = imgTop + 20f * scale
        fun place(v: View, x: Float, y: Float, vw: Float, vh: Float) {
            v.layoutParams = (v.layoutParams as FrameLayout.LayoutParams).apply { width = vw.toInt(); height = vh.toInt() }
            v.translationX = x; v.translationY = y
        }
        place(dashImage, ox, imgTop, iw, ih)
        place(air, ox, oy, iw, 644f * scale)
        // Soft dark left vignette covering the dock + left glass card
        place(leftFade, 0f, 0f, minOf(w * .45f, k.dp(680).toFloat()), h)
        air.rhd = rhd
        loadDashBitmap(iw.toInt(), ih.toInt())
        placeDashPills()
    }

    /** Places the subtle smoked-glass outlet pills over the dash zones inside board.room, clear of top/bottom pills. */
    private fun placeDashPills() {
        val rw = board.room.width.toFloat(); val rh = board.room.height.toFloat()
        if (rw <= 0f || rh <= 0f) return
        val topSafe = k.dp(HeroTopBar.HEIGHT_DP + 14).toFloat()
        val bottomSafe = rh - k.dp(66).toFloat()
        val usableH = (bottomSafe - topSafe).coerceAtLeast(120f)
        // Keep the three airflow pills stacked cleanly in the centre-right of the dash, rear defrost up near the mirror
        val colX = rw * if (rhd) .34f else .68f
        val mirrorX = rw * if (rhd) .58f else .44f
        fun put(v: View, cx: Float, cy: Float) {
            if (v.measuredWidth == 0) v.measure(View.MeasureSpec.makeMeasureSpec(rw.toInt(), View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(rh.toInt(), View.MeasureSpec.AT_MOST))
            val vw = (if (v.width > 0) v.width else v.measuredWidth).toFloat()
            val vh = (if (v.height > 0) v.height else v.measuredHeight).toFloat()
            v.translationX = (cx - vw / 2f).coerceIn(k.dp(12).toFloat(), (rw - vw - k.dp(12)).coerceAtLeast(0f))
            v.translationY = (cy - vh / 2f).coerceIn(topSafe, (bottomSafe - vh).coerceAtLeast(topSafe))
        }
        put(dashRear, mirrorX, topSafe + usableH * .10f)
        put(dashScreen, colX, topSafe + usableH * .32f)
        put(dashFace, colX, topSafe + usableH * .56f)
        put(dashFeet, colX, topSafe + usableH * .80f)
    }

    private fun loadDashBitmap(tw: Int, th: Int) {
        if (tw <= 0 || th <= 0) return
        val colour = 0xFF000000.toInt() or look.paint.hex
        val key = "hero|$rhd|$colour|$tw|$th"
        if (dashKey == key) return
        cachedDash?.takeIf { it.first == key }?.let { dashKey = key; dashImage.setImageBitmap(it.second); return }
        val side = rhd
        a.lifecycleScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                val full = a.paintedDash(side, colour)
                Bitmap.createScaledBitmap(full, tw, th, true).also {
                    if (it !== full) full.recycle()
                    it.setHasAlpha(false)
                    it.prepareToDraw()
                }
            }
            cachedDash = key to bmp
            if (side == rhd) { dashKey = key; dashImage.setImageBitmap(bmp) }
        }
    }

    fun onResume() {
        if (dashBackdrop.width > 0) placeDash()
    }

    fun setRhd(isRhd: Boolean) {
        rhd = isRhd
        placeDash()
        render(CarBridge.state.value, true)
    }

    fun showInside(text: String?) {
        pillInside.visibility = if (text != null) View.VISIBLE else View.GONE
        if (text != null) pillInside.text = a.getString(R.string.cl_in, text)
    }

    fun render(s: VehicleState, known: Boolean) {
        controls.forEach { it.isEnabled = known; it.alpha = if (known) 1f else .45f }
        val on = s.hvacOn == true
        temp.text = VehicleState.tempLabel(s.driverTemp)
        val t = s.driverTemp
        tempGauge.value = when {
            t == null -> 0
            t < VehicleState.tempFirst - .25f -> 1
            t > VehicleState.tempLast + .25f -> 17
            else -> (Math.round(t) - Math.round(VehicleState.tempFirst) + 2).coerceIn(1, 17)
        }
        val autoOn = on && s.autoOn == true
        val realFan = s.fanSpeed?.takeIf { it in 0..VehicleState.FAN_MAX }
        fan.text = when {
            !on -> "0"
            autoOn || (s.fanSpeed != null && realFan == null) -> a.getString(R.string.chip_auto)
            else -> realFan?.toString() ?: "—"
        }
        fanGauge.value = if (on && !autoOn) realFan ?: 0 else 0

        airTone = AirTone.of(AirTone.setPoint(t), s.outsideTemp, s.acOn, airTone)
        val tone = AirTone.shown(airTone!!, prefs.airNeutral)
        val streamColor = AirFlow.colour(tone, day = false)
        val neutralBar = AirFlow.colour(AirTone.NEUTRAL, false)
        tempGauge.onColor = AirTone.barColour(tone)?.let { k.color(it) } ?: neutralBar
        fanGauge.onColor = when {
            autoOn -> k.color(R.color.text_disabled)
            AirTone.fanBarNeutral(tone) -> neutralBar
            else -> k.color(R.color.fan)
        }

        HeroGlass.light(a, power, on)
        HeroGlass.light(a, auto, s.autoOn == true); AutoAirVolume.paint(auto, s.autoAirVolume)
        HeroGlass.light(a, ac, s.acOn == true); AcCycle.paint(ac)
        HeroGlass.light(a, eco, s.ecoOn == true)

        val parts = VehicleState.flowParts(s.fanDirection) ?: if (s.fanDirection != null && (on || s.autoOn == true)) booleanArrayOf(true, true, false) else null
        val scr = on && (parts?.get(2) == true || s.defrostFront == true)
        val faceOn = on && parts?.get(0) == true
        val feetOn = on && parts?.get(1) == true
        HeroGlass.light(a, defFront, s.defrostFront == true)
        HeroGlass.light(a, defRear, s.defrostRear == true)
        HeroGlass.light(a, outScreen, scr)
        HeroGlass.light(a, outFace, faceOn)
        HeroGlass.light(a, outFeet, feetOn)
        intake.forEachIndexed { i, v -> HeroGlass.light(a, v, s.recirc == i) }

        val seats = CarBridge.seatsShown(a); val wheelThere = CarBridge.wheelShown(a)
        heatRow.visibility = if (seats || wheelThere) View.VISIBLE else View.GONE
        for ((chip, level) in listOf(seatL to s.seatHeatL, seatR to s.seatHeatR)) {
            chip.visibility = if (seats) View.VISIBLE else View.GONE
            chip.text = a.getString(R.string.hero_seat, level ?: 0)
            HeroGlass.light(a, chip, (level ?: 0) > 0)
        }
        wheel.visibility = if (wheelThere) View.VISIBLE else View.GONE
        HeroGlass.light(a, wheel, s.wheelHeat == 1)

        // Options page values
        optAutoAir.first.visibility = if (s.autoAirVolume in 0..2) View.VISIBLE else View.GONE
        optAutoAir.second.text = s.autoAirVolume?.takeIf { it in 0..2 }?.let {
            a.getString(listOf(R.string.cl_level_high, R.string.cl_level_medium, R.string.cl_level_low)[it])
        } ?: "—"
        optCycle.second.setText(if (AcCycle.active.value) R.string.st_on else R.string.st_off)
        optCal.second.text = TempCalibration.offsetLabel(prefs.tempOffset)
        optDefLink.first.visibility = if (s.defrostLinked == null) View.GONE else View.VISIBLE
        optDefLink.second.setText(if (s.defrostLinked == true) R.string.st_on else R.string.st_off)
        optEcoLink.first.visibility = if (s.ecoLinked == null) View.GONE else View.VISIBLE
        optEcoLink.second.setText(if (s.ecoLinked == true) R.string.st_on else R.string.st_off)
        optSide.second.setText(if (rhd) R.string.cl_rhd else R.string.cl_lhd)

        // Status pill
        val modeWord = ShortcutTiles.climateMode(a, s)?.second
        val fanPart = if (!on) a.getString(R.string.st_off) else if (autoOn) a.getString(R.string.chip_auto) else realFan?.let { "${a.getString(R.string.dm_fan)} $it" }
        pillStatus.text = listOfNotNull(VehicleState.tempLabel(s.driverTemp), fanPart, modeWord).joinToString("  ·  ")
        pillOutside.text = s.outsideTemp?.let { a.getString(R.string.cl_outside, Math.round(it)) } ?: ""
        pillOutside.visibility = if (pillOutside.text.isNullOrEmpty()) View.GONE else View.VISIBLE

        // Live animated airflow streams + subtle tint over the widescreen dash photo
        air.tone = tone
        air.power = if (!on) 0f else if (autoOn || realFan == null || realFan == 0) .55f else .2f + .8f * realFan / VehicleState.FAN_MAX
        air.day = false
        air.face = parts?.get(0) == true; air.feet = parts?.get(1) == true; air.screen = scr; air.defrost = s.defrostFront == true
        air.invalidate()
        tint.setBackgroundColor(if (on) (streamColor and 0x00FFFFFF) or 0x16000000 else 0)
        dashImage.colorFilter = if (on) null else ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(.55f); postConcat(ColorMatrix().apply { setScale(.72f, .72f, .72f, 1f) })
        })

        // On-dash smoked-glass outlet pills
        val heatColor = k.color(R.color.accent_heat)
        paintDashPill(dashScreen, scr, if (s.defrostFront == true) heatColor else streamColor)
        paintDashPill(dashFace, faceOn, streamColor)
        paintDashPill(dashFeet, feetOn, streamColor)
        paintDashPill(dashRear, s.defrostRear == true, heatColor)
        placeDashPills()
    }

    companion object {
        @Volatile private var cachedDash: Pair<String, Bitmap>? = null
    }
}
