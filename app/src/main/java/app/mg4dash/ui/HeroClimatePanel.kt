package app.mg4dash.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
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
import app.mg4dash.showroom.AirFlow
import app.mg4dash.showroom.CarLook
import app.mg4dash.system.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The Climate screen of the 3D cockpit (left sidebar's Climate, or Quick Climate's temperature): the MG4 dashboard over
 * the whole 1920 × 720 screen ([backdrop], the sidebar included) with the air from its outlets, and [view], the controls:
 * modes top left, clock top centre, fan top right, heating bottom left, temperature bottom centre, outlets bottom right.
 */
internal class HeroClimatePanel(
    private val a: AppCompatActivity,
    private val look: CarLook,
) {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var rhd = look.rhd ?: (CarProps.rightHandDrive() ?: prefs.raw.getBoolean("rhd_cached", false))
    private var airTone: AirTone? = null
    private var dashKey: String? = null
    private var lastState = VehicleState()

    private val activeBlue = 0xFF265394.toInt()
    private val activeAmber = 0xFFD98E2B.toInt()
    private val coolArrow = 0xFF4A86E8.toInt()
    private val warmArrow = 0xFFE05252.toInt()
    private val capsuleBg = 0xD8141820.toInt()
    private val tileOffBg = 0xC81E242E.toInt()
    private val tileOffStroke = 0x3AFFFFFF.toInt()

    // ── Widescreen 1920×720 MG4 dashboard backdrop + Steering wheel heat glow ──

    private val dashImage = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_XY }
    private val air = AirFlow(a, heroDash = true).apply { day = false }

    private val wheelGlow = object : View(a) {
        var on = false
            set(v) { if (field != v) { field = v; visibility = if (v) VISIBLE else GONE; invalidate() } }
        var mirrorRhd = false
            set(v) { if (field != v) { field = v; invalidate() } }
        private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0x99E87A24.toInt()
            maskFilter = BlurMaskFilter(22f, BlurMaskFilter.Blur.NORMAL)
        }
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = 0xCCFFB156.toInt()
            maskFilter = BlurMaskFilter(8f, BlurMaskFilter.Blur.NORMAL)
        }
        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
            visibility = GONE
        }
        override fun onDraw(canvas: Canvas) {
            if (!on || width <= 0 || height <= 0) return
            val w = width.toFloat(); val h = height.toFloat()
            val cx = if (mirrorRhd) w * (1f - 566f / 2400f) else w * (566f / 2400f)
            val cy = h * ((452f * AirFlow.K + AirFlow.OY) / AirFlow.CH)
            val rx = w * (282f / 2400f)
            val ry = h * (250f * AirFlow.K / AirFlow.CH)
            val rad = w * (198f / 2400f)
            outer.strokeWidth = w * (26f / 2400f)
            inner.strokeWidth = w * (10f / 2400f)
            canvas.drawRoundRect(cx - rx, cy - ry, cx + rx, cy + ry, rad, rad, outer)
            canvas.drawRoundRect(cx - rx, cy - ry, cx + rx, cy + ry, rad, rad, inner)
        }
    }

    private val topVignette = View(a).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xE0090C11.toInt(), 0x55090C11.toInt(), 0x00090C11),
        )
    }
    private val bottomVignette = View(a).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xE6090C11.toInt(), 0x60090C11.toInt(), 0x00090C11),
        )
    }

    // ── Helpers ──

    private fun roundedBg(fill: Int, stroke: Int = 0, radiusDp: Float = 14f): GradientDrawable {
        val d = a.resources.displayMetrics.density
        return GradientDrawable().apply {
            cornerRadius = radiusDp * d
            setColor(fill)
            if (stroke != 0) setStroke(maxOf(1, d.toInt()), stroke)
        }
    }

    /** [action] at the press, then again while held (true: the press itself), as fast as the car follows. */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachRepeat(v: View, action: (Boolean) -> Unit) {
        val ticker = object : Runnable {
            override fun run() {
                if (!v.isShown || !v.isPressed) return
                action(false)
                mainHandler.postDelayed(this, REPEAT_MS)
            }
        }
        v.setOnTouchListener { view, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    action(true)
                    mainHandler.removeCallbacks(ticker)
                    mainHandler.postDelayed(ticker, HOLD_MS)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    mainHandler.removeCallbacks(ticker)
                    true
                }
                else -> true
            }
        }
    }

    private fun modePill(label: String, onClick: () -> Unit): TextView = TextView(a).apply {
        text = label
        textSize = 20f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        maxLines = 1
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setPadding(k.dp(18), 0, k.dp(18), 0)
        setOnClickListener { onClick() }
    }

    private fun paintModePill(v: TextView, on: Boolean) {
        v.background = if (on) roundedBg(activeBlue, 0x66FFFFFF, 12f) else null
        v.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFFC5CDD8.toInt())
    }

    private fun iconButton(iconRes: Int, cd: String, onClick: () -> Unit): ImageView = ImageView(a).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = cd
        isClickable = true; isFocusable = true
        setPadding(k.dp(14), k.dp(14), k.dp(14), k.dp(14))
        setOnClickListener { onClick() }
    }

    /** How a tile is lit: chosen by the driver, or by the car in AUTO. */
    internal enum class Lit { OFF, AUTO, ON }

    /** A large tile: its icon, its name, and for the seats the three levels. */
    internal inner class Tile(iconRes: Int, label: String, cd: String, levels: Boolean = false, onClick: () -> Unit) {
        private val icon = ImageView(a).apply { setImageResource(iconRes); scaleType = ImageView.ScaleType.FIT_CENTER }
        private val name = TextView(a).apply {
            text = label
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
        }
        private val dots = if (levels) List(3) { View(a) } else emptyList()
        var lit = Lit.OFF
            private set
        val view: LinearLayout = k.column().apply {
            gravity = Gravity.CENTER
            isClickable = true; isFocusable = true
            contentDescription = cd
            addView(icon, k.lp(k.dp(34), k.dp(34)))
            addView(name, k.lp(-2, -2, t = 5))
            if (levels) addView(k.row().apply {
                gravity = Gravity.CENTER
                dots.forEachIndexed { i, d -> addView(d, k.lp(k.dp(12), k.dp(4), l = if (i > 0) 4 else 0)) }
            }, k.lp(-2, -2, t = 5))
            setOnClickListener { onClick() }
        }

        fun icon(res: Int) = icon.setImageResource(res)

        fun paint(to: Lit, active: Int = activeBlue, level: Int = 0) {
            lit = to
            view.background = when (to) {
                Lit.ON -> roundedBg(active, 0x66FFFFFF, 14f)
                Lit.AUTO -> roundedBg((active and 0x00FFFFFF) or (0x52 shl 24), active, 14f)
                Lit.OFF -> roundedBg(tileOffBg, tileOffStroke, 14f)
            }
            val fg = if (to == Lit.OFF) 0xFFC5CDD8.toInt() else 0xFFFFFFFF.toInt()
            icon.setColorFilter(fg); name.setTextColor(fg)
            dots.forEachIndexed { i, d -> d.background = roundedBg(if (i < level) 0xFFFFFFFF.toInt() else 0x3DFFFFFF, 0, 2f) }
        }
    }

    private fun divider() = View(a).apply { setBackgroundColor(HeroGlass.LINE) }

    // ── Top-Left: Power · AUTO (hold: its air flow) · A/C (hold: the cycle) · ECO · Air intake · Options ──

    private val bPower = iconButton(R.drawable.ic_power, a.getString(R.string.hero_power)) { CarBridge.togglePower() }
    private val bAuto = modePill(a.getString(R.string.chip_auto)) { CarBridge.toggleAuto() }.apply { AutoAirVolume.attach(a, this) }
    private val bAc = modePill(a.getString(R.string.hero_ac)) {}.apply { AcCycle.attach(this) }
    private val bEco = modePill("ECO") { CarBridge.toggleEco() }
    /** The three intakes in turn, the one in use written: recirculated, outside, or the car's choice. */
    private val bRecirc = modePill("") { CarBridge.toggleRecirc() }.apply {
        val d = androidx.core.content.ContextCompat.getDrawable(a, R.drawable.ic_air_recirc)?.mutate()
        d?.setBounds(0, 0, k.dp(28), k.dp(28))
        setCompoundDrawables(d, null, null, null)
        compoundDrawablePadding = k.dp(10)
        contentDescription = a.getString(R.string.cl_recirc)
    }
    private val bOptions = iconButton(R.drawable.ic_settings, a.getString(R.string.hero_climate_options)) { showOptions() }.apply { setColorFilter(0xFFC5CDD8.toInt()) }

    private val topLeftCapsule = k.row().apply {
        background = roundedBg(capsuleBg, tileOffStroke, 18f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(6), k.dp(6), k.dp(6), k.dp(6))
        addView(bPower, k.lp(k.dp(60), k.dp(56)))
        addView(divider(), k.lp(k.dp(1), k.dp(30), l = 8, r = 8))
        addView(bAuto, k.lp(-2, k.dp(56)))
        addView(bAc, k.lp(-2, k.dp(56), l = 4))
        addView(bEco, k.lp(-2, k.dp(56), l = 4))
        addView(divider(), k.lp(k.dp(1), k.dp(30), l = 8, r = 8))
        addView(bRecirc, k.lp(-2, k.dp(56)))
        addView(bOptions, k.lp(k.dp(56), k.dp(56), l = 4))
    }.also { MinText.exempt(it) }
    // ── Top-Center: Live Clock & Outside Temp Micro-Pill ──

    private val clockText = TextView(a).apply {
        textSize = 22f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(0xFFF2F4F7.toInt())
        includeFontPadding = false
    }
    private val outTempText = TextView(a).apply {
        textSize = 20f
        setTextColor(0xFFC5CDD8.toInt())
        includeFontPadding = false
        visibility = View.GONE
    }
    private val topCenterPill = k.row().apply {
        background = roundedBg(capsuleBg, tileOffStroke, 16f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(20), k.dp(14), k.dp(20), k.dp(14))
        addView(clockText, k.lp(-2, -2))
        addView(outTempText, k.lp(-2, -2, l = 10))
    }.also { MinText.exempt(it) }

    // ── Top-Right: Fan ──

    private val fanIcon = ImageView(a).apply {
        setImageResource(R.drawable.ic_fan)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setColorFilter(0xFFF2F4F7.toInt())
    }
    internal val fanVal = TextView(a).apply {
        textSize = 24f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(0xFFF2F4F7.toInt())
        gravity = Gravity.CENTER
        includeFontPadding = false
    }
    private val fanGauge = SegmentedGauge(a).apply {
        segments = VehicleState.FAN_MAX
        onSegmentPick = { CarBridge.setFanLevel(it + 1) }
    }

    /** One level less; the lowest one pressed again turns the climate off, a held press stops at it. */
    private fun fanDown(pressed: Boolean) {
        val s = CarBridge.state.value
        if (s.hvacOn != true) return
        if (s.autoOn != true && (s.fanSpeed ?: 0) <= VehicleState.FAN_MIN) { if (pressed) CarBridge.togglePower() }
        else CarBridge.stepFan(-1)
    }

    private fun fanStepBtn(sym: String, cd: Int, action: (Boolean) -> Unit) = TextView(a).apply {
        text = sym
        textSize = 32f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setTextColor(0xFFF2F4F7.toInt())
        gravity = Gravity.CENTER
        includeFontPadding = false
        contentDescription = a.getString(cd)
        background = roundedBg(0xAA1F2530.toInt(), 0x22FFFFFF, 12f)
        isClickable = true; isFocusable = true
        attachRepeat(this, action)
    }
    internal val fanDownBtn = fanStepBtn("−", R.string.hero_fan_down, ::fanDown)
    internal val fanUpBtn = fanStepBtn("+", R.string.hero_fan_up) { CarBridge.stepFan(1) }
    private val topRightFan = k.row().apply {
        background = roundedBg(capsuleBg, tileOffStroke, 18f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(6), k.dp(6), k.dp(6), k.dp(6))
        addView(fanDownBtn, k.lp(k.dp(64), k.dp(56)))
        addView(k.column().apply {
            gravity = Gravity.CENTER
            addView(k.row().apply {
                gravity = Gravity.CENTER
                addView(fanIcon, k.lp(k.dp(24), k.dp(24)))
                addView(fanVal, k.lp(-2, -2, l = 8))
            }, k.lp(-2, -2))
            addView(fanGauge, k.lp(k.dp(200), k.dp(24), t = 4))
        }, k.lp(-2, -2, l = 14, r = 14))
        addView(fanUpBtn, k.lp(k.dp(64), k.dp(56)))
    }.also { MinText.exempt(it) }

    // ── Bottom-Left: Heated seats and wheel, left and right as in the car, only those it has ──

    internal val seatL = Tile(R.drawable.ic_seat_heat_0, a.getString(R.string.hero_left), a.getString(R.string.hero_seat_left), levels = true) { CarBridge.stepSeatHeat(true) }
    internal val wheel = Tile(R.drawable.ic_wheel_heat, a.getString(R.string.hero_wheel), a.getString(R.string.hero_wheel_heat)) { CarBridge.toggleWheelHeat() }
    internal val seatR = Tile(R.drawable.ic_seat_heat_0, a.getString(R.string.hero_right), a.getString(R.string.hero_seat_right), levels = true) { CarBridge.stepSeatHeat(false) }

    internal val comfort = k.row().apply {
        background = roundedBg(capsuleBg, tileOffStroke, 20f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(3), k.dp(7), k.dp(3), k.dp(7))
        for (tile in listOf(seatL, wheel, seatR)) addView(tile.view, k.lp(k.dp(TILE_W), k.dp(TILE_H), l = 4, r = 4))
    }.also { MinText.exempt(it) }

    // ── Bottom-Center: Temperature ──

    internal val tempReadout = TextView(a).apply {
        textSize = 46f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(0xFFFFFFFF.toInt())
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        // Off: a touch turns the climate on. Held: the displayed temperature's calibration, as everywhere else
        setOnClickListener { if (CarBridge.state.value.hvacOn == false) CarBridge.togglePower() }
        setOnLongClickListener { TempCalibration.showOptions(a) { render(CarBridge.state.value) }; true }
    }
    private val tempAccentLine = View(a)
    private fun tempArrowBtn(sym: String, cd: Int, tintColor: Int, delta: Int) = TextView(a).apply {
        text = sym
        textSize = 44f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setTextColor(tintColor)
        gravity = Gravity.CENTER
        includeFontPadding = false
        contentDescription = a.getString(cd)
        background = roundedBg(0xCC1E242E.toInt(), 0x30FFFFFF, 26f)
        isClickable = true; isFocusable = true
        attachRepeat(this) { CarBridge.stepTemp(delta) }
    }
    internal val tempDownBtn = tempArrowBtn("−", R.string.hero_temp_down, coolArrow, -1)
    internal val tempUpBtn = tempArrowBtn("+", R.string.hero_temp_up, warmArrow, +1)
    private val tempPill = k.row().apply {
        background = roundedBg(0xE8141820.toInt(), 0x4AFFFFFF, 32f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(8), k.dp(8), k.dp(8), k.dp(8))
        addView(tempDownBtn, k.lp(k.dp(88), k.dp(76)))
        addView(k.column().apply {
            gravity = Gravity.CENTER
            addView(tempReadout, k.lp(-1, k.dp(60)))
            addView(tempAccentLine, k.lp(k.dp(84), k.dp(4), t = 4))
        }, k.lp(k.dp(150), -2, l = 8, r = 8))
        addView(tempUpBtn, k.lp(k.dp(88), k.dp(76)))
    }.also { MinText.exempt(it) }

    // ── Bottom-Right: Outlets (Face · Feet · Screen, together or not), then defrost ──

    internal val zFace = Tile(R.drawable.ic_flow_face, a.getString(R.string.hero_dash_face), a.getString(R.string.cl_face)) { toggleFlow(0) }
    internal val zFeet = Tile(R.drawable.ic_flow_feet, a.getString(R.string.hero_dash_feet), a.getString(R.string.cl_feet)) { toggleFlow(1) }
    internal val zScreen = Tile(R.drawable.ic_flow_screen, a.getString(R.string.hero_dash_screen), a.getString(R.string.cl_windshield)) { toggleFlow(2) }
    internal val defFront = Tile(R.drawable.ic_defrost_windscreen, a.getString(R.string.hero_dash_front), a.getString(R.string.cl_def_front)) { CarBridge.toggleDefrostFront() }
    internal val defRear = Tile(R.drawable.ic_sc_defrost, a.getString(R.string.hero_dash_rear), a.getString(R.string.cl_def_rear)) { CarBridge.toggleDefrostRear() }

    private val bottomRightCluster = k.row().apply {
        background = roundedBg(capsuleBg, tileOffStroke, 20f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(3), k.dp(7), k.dp(3), k.dp(7))
        for (tile in listOf(zFace, zFeet, zScreen)) addView(tile.view, k.lp(k.dp(TILE_W), k.dp(TILE_H), l = 4, r = 4))
        addView(divider(), k.lp(k.dp(1), k.dp(46), l = 6, r = 6))
        for (tile in listOf(defFront, defRear)) addView(tile.view, k.lp(k.dp(TILE_W), k.dp(TILE_H), l = 4, r = 4))
    }.also { MinText.exempt(it) }
    /** The dashboard behind the whole page, the sidebar included: put under the page itself, not in its room. */
    internal val backdrop: FrameLayout = object : FrameLayout(a) {
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (changed) post { placeDash() }
        }
    }.apply {
        setBackgroundColor(0xFF0A0D12.toInt())
        addView(dashImage, FrameLayout.LayoutParams(-1, -1))
        addView(air, FrameLayout.LayoutParams(-1, -1))
        addView(wheelGlow, FrameLayout.LayoutParams(-1, -1))
        addView(topVignette, FrameLayout.LayoutParams(-1, k.dp(116), Gravity.TOP))
        addView(bottomVignette, FrameLayout.LayoutParams(-1, k.dp(110), Gravity.BOTTOM))
    }

    val view: FrameLayout = FrameLayout(a).apply {
        fun put(v: View, gravity: Int) = addView(v, FrameLayout.LayoutParams(-2, -2, gravity).apply {
            leftMargin = k.dp(8); rightMargin = k.dp(8); topMargin = k.dp(4); bottomMargin = k.dp(4)
        })
        put(topLeftCapsule, Gravity.TOP or Gravity.START)
        put(topCenterPill, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        put(topRightFan, Gravity.TOP or Gravity.END)
        put(comfort, Gravity.BOTTOM or Gravity.START)
        put(tempPill, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        put(bottomRightCluster, Gravity.BOTTOM or Gravity.END)
    }
    init {
        render(CarBridge.state.value)
        loadDash(1920, 720)
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // The driving side may have been changed since on the options page
                val side = look.rhd ?: withContext(Dispatchers.IO) { CarProps.rightHandDrive() } ?: prefs.raw.getBoolean("rhd_cached", false)
                if (side != rhd) { rhd = side; placeDash(); render(lastState) }
                while (true) {
                    clockText.text = app.mg4dash.system.Clock.hm(a, java.util.Date())
                    delay(30_000L)
                }
            }
        }
    }

    /** The rarely changed settings, in a window over this screen; its values read again on the way back from their own windows. */
    internal fun showOptions() {
        val paints = mutableListOf<() -> Unit>()
        val list = object : LinearLayout(a) {
            override fun onWindowFocusChanged(has: Boolean) { super.onWindowFocusChanged(has); if (has) paints.forEach { it() } }
        }.apply { orientation = LinearLayout.VERTICAL }
        fun option(title: Int, value: () -> String, act: () -> Unit) {
            val said = k.text(value(), 22f, R.color.accent_action).apply { gravity = Gravity.END }
            paints += { said.text = value() }
            list.addView(k.row().apply {
                background = HeroGlass.tile(a, false)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(k.dp(20), 0, k.dp(20), 0)
                isClickable = true; isFocusable = true
                addView(k.text(a.getString(title), 22f), k.lp(0, -2, 1f, r = 12))
                addView(said, k.lp(-2, -2))
                setOnClickListener { act(); said.text = value() }
            }, k.lp(-1, k.dp(64), t = 8))
        }
        fun yes(on: Boolean) = a.getString(if (on) R.string.st_on else R.string.st_off)
        val levels = listOf(R.string.cl_level_low, R.string.cl_level_medium, R.string.cl_level_high).map { a.getString(it) }
        val s = CarBridge.state.value
        if (s.autoAirVolume in 0..2) option(R.string.simple_air_auto, { CarBridge.state.value.autoAirVolume?.let { levels.getOrNull(2 - it) } ?: "—" }) {
            Windows.pick(a, a.getString(R.string.simple_air_auto), levels, selected = CarBridge.state.value.autoAirVolume?.let { 2 - it } ?: -1) { CarBridge.setAutoAirVolume(2 - it) }
        }
        option(R.string.simple_cycle, { yes(AcCycle.active.value) }) { TempCalibration.showCycle(a) }
        option(R.string.temp_cal_title, { TempCalibration.offsetLabel(prefs.tempOffset) }) { TempCalibration.showOptions(a) { render(CarBridge.state.value) } }
        if (s.defrostLinked != null) option(R.string.cl_defrost_link, { yes(CarBridge.state.value.defrostLinked == true) }) { CarBridge.setDefrostLinked(CarBridge.state.value.defrostLinked != true) }
        if (s.ecoLinked != null) option(R.string.cl_eco_link, { yes(CarBridge.state.value.ecoLinked == true) }) { CarBridge.setEcoLinked(CarBridge.state.value.ecoLinked != true) }
        option(R.string.hero_side, { a.getString(if (rhd) R.string.cl_rhd else R.string.cl_lhd) }) { setRhd(!rhd) }
        Windows.show(a, a.getString(R.string.hero_climate_options), list, widthDp = 760)
    }

    /** The driving side chosen here, kept over the car's own. */
    internal fun setRhd(right: Boolean) {
        look.rhd = right; rhd = right
        placeDash(); render(lastState)
    }

    /** One outlet opened or closed, the others kept; the last one open stays open. */
    private fun toggleFlow(index: Int) {
        val parts = VehicleState.flowParts(CarBridge.state.value.fanDirection)?.copyOf() ?: booleanArrayOf(false, false, false)
        parts[index] = !parts[index]
        VehicleState.flowDirection(parts)?.let { CarBridge.setFanDirection(it) }
    }

    fun render(s: VehicleState) {
        lastState = s
        val on = s.hvacOn == true
        val autoOn = on && s.autoOn == true
        val realFan = s.fanSpeed?.takeIf { it in 0..VehicleState.FAN_MAX }

        tempReadout.text = if (s.hvacOn == false) a.getString(R.string.sc_off) else VehicleState.tempLabel(s.driverTemp)
        tempReadout.alpha = if (s.hvacOn == false) .7f else 1f
        fanVal.text = when {
            !on -> "0"
            autoOn || (s.fanSpeed != null && realFan == null) -> a.getString(R.string.chip_auto)
            else -> realFan?.toString() ?: "—"
        }

        val outStr = s.outsideTemp?.let { a.getString(R.string.cl_outside, Math.round(it)) }
        outTempText.visibility = if (outStr != null) View.VISIBLE else View.GONE
        if (outStr != null) outTempText.text = "·  $outStr"

        airTone = AirTone.of(AirTone.setPoint(s.driverTemp), s.outsideTemp, s.acOn, airTone)
        val tone = AirTone.shown(airTone!!, prefs.airNeutral)
        val streamColor = AirFlow.colour(tone, day = false)
        tempAccentLine.background = roundedBg(if (on) streamColor else 0x44FFFFFF, 0, 2f)

        fanGauge.onColor = streamColor
        // In AUTO the car picks the speed: no level of ours is lit
        fanGauge.value = if (on && !autoOn) realFan ?: 0 else 0

        bPower.background = if (on) roundedBg(activeBlue, 0x66FFFFFF, 12f) else null
        bPower.setColorFilter(if (on) 0xFFFFFFFF.toInt() else 0xFFC5CDD8.toInt())
        paintModePill(bAuto, autoOn); AutoAirVolume.paint(bAuto, s.autoAirVolume)
        paintModePill(bAc, on && s.acOn == true); AcCycle.paint(bAc)
        bEco.visibility = if (CarBridge.ecoShown) View.VISIBLE else View.GONE
        paintModePill(bEco, on && s.ecoOn == true)
        bRecirc.text = a.getString(when (s.recirc) { 0 -> R.string.hero_intake_inner; 2 -> R.string.hero_intake_auto; else -> R.string.hero_intake_fresh })
        paintModePill(bRecirc, on && s.recirc == 0)
        bRecirc.compoundDrawables[0]?.setTint(bRecirc.currentTextColor)

        // Heating: only what the car has, or the settings leave shown
        val seats = CarBridge.seatsShown(a); val wheelThere = CarBridge.wheelShown(a)
        comfort.visibility = if (seats || wheelThere) View.VISIBLE else View.GONE
        for ((tile, read) in listOf(seatL to s.seatHeatL, seatR to s.seatHeatR)) {
            val level = (read ?: 0).coerceIn(0, 3)
            tile.view.visibility = if (seats) View.VISIBLE else View.GONE
            tile.icon(listOf(R.drawable.ic_seat_heat_0, R.drawable.ic_seat_heat_1, R.drawable.ic_seat_heat_2, R.drawable.ic_seat_heat_3)[level])
            tile.paint(if (level > 0) Lit.ON else Lit.OFF, activeAmber, level)
        }
        wheel.view.visibility = if (wheelThere) View.VISIBLE else View.GONE
        wheel.paint(if (s.wheelHeat == 1) Lit.ON else Lit.OFF, activeAmber)
        wheelGlow.mirrorRhd = rhd
        wheelGlow.on = wheelThere && s.wheelHeat == 1

        // Outlets: those the car says are open, in AUTO too; face and feet when it does not say
        val parts = VehicleState.flowParts(s.fanDirection) ?: booleanArrayOf(on, on, false)
        val face = on && parts[0]
        val feet = on && parts[1]
        val scr = on && (parts[2] || s.defrostFront == true)
        val chosen = if (autoOn) Lit.AUTO else Lit.ON
        zFace.paint(if (face) chosen else Lit.OFF)
        zFeet.paint(if (feet) chosen else Lit.OFF)
        zScreen.paint(if (scr) chosen else Lit.OFF)
        defFront.paint(if (s.defrostFront == true) Lit.ON else Lit.OFF, activeAmber)
        defRear.paint(if (s.defrostRear == true) Lit.ON else Lit.OFF, activeAmber)

        air.tone = tone
        air.power = if (!on) 0f else if (autoOn || realFan == null || realFan == 0) .55f else .2f + .8f * realFan / VehicleState.FAN_MAX
        air.face = face; air.feet = feet; air.screen = scr; air.defrost = s.defrostFront == true
        air.invalidate()
        dashImage.colorFilter = if (on) null else ColorMatrixColorFilter(ColorMatrix().apply { setScale(.72f, .72f, .72f, 1f) })
    }
    private fun placeDash() {
        val w = backdrop.width.toFloat()
        val h = backdrop.height.toFloat()
        if (w <= 0f || h <= 0f) return
        val scale = maxOf(w / 1920f, h / 720f)
        val iw = 1920f * scale
        val ih = 720f * scale
        val ox = (w - iw) / 2f
        val oy = (h - ih) / 2f
        fun place(v: View, x: Float, y: Float, vw: Float, vh: Float) {
            v.layoutParams = (v.layoutParams as FrameLayout.LayoutParams).apply { width = vw.toInt(); height = vh.toInt() }
            v.translationX = x; v.translationY = y
        }
        place(dashImage, ox, oy, iw, ih)
        place(air, ox, oy, iw, ih)
        place(wheelGlow, ox, oy, iw, ih)
        air.rhd = rhd
        wheelGlow.mirrorRhd = rhd
        loadDash(iw.toInt(), ih.toInt())
    }

    private fun loadDash(tw: Int, th: Int) {
        if (tw <= 0 || th <= 0) return
        val key = "${if (rhd) "r" else "l"}_${tw}x${th}"
        if (key == dashKey) return
        cachedDash?.takeIf { it.first == key }?.let { dashKey = key; dashImage.setImageBitmap(it.second); return }
        dashKey = key
        val side = rhd
        a.lifecycleScope.launch {
            val bmp: Bitmap? = withContext(Dispatchers.IO) {
                runCatching {
                    val name = if (side) "showroom/hero_dash_r.jpg" else "showroom/hero_dash_l.jpg"
                    val full = a.assets.open(name).use { android.graphics.BitmapFactory.decodeStream(it) }!!
                    Bitmap.createScaledBitmap(full, tw, th, true).also {
                        if (it !== full) full.recycle()
                        it.setHasAlpha(false)
                        it.prepareToDraw()
                    }
                }.getOrNull()
            }
            if (bmp != null) {
                cachedDash = key to bmp
                if (side == rhd) dashImage.setImageBitmap(bmp)
            }
        }
    }

    companion object {
        private const val TILE_W = 84
        private const val TILE_H = 78
        private const val HOLD_MS = 450L
        private const val REPEAT_MS = 300L
        @Volatile private var cachedDash: Pair<String, Bitmap>? = null
    }
}
