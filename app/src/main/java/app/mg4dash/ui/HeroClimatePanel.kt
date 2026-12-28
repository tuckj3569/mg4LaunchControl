package app.mg4dash.ui

import android.graphics.Bitmap
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarWindows
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.AirTone
import app.mg4dash.climate.ClimateHold
import app.mg4dash.showroom.AirFlow
import app.mg4dash.showroom.CarLook
import app.mg4dash.system.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pill 3 (Climate — inspired by ABttrLnchr HVAC Concept, adapted for MG4 Hero without a bottom dock bar):
 * - Full-bleed unobstructed widescreen MG4 dashboard with live animated AirFlow streams & subtle edge vignette.
 * - Top-Left:     AUTO · A/C · ECO rounded-rect mode pills (long-press AUTO toggles Power)
 * - Top-Right:    Floating Fan speed strip (−  fan level  +)
 * - Bottom-Left:  Compact Cabin/Comfort icon pills (Seats · Recirc · Defrost · Lock · Windows · Keeper)
 * - Bottom-Center:Floating Temperature pill (blue <  22 °C  coral >)
 * - Bottom-Right: 3 rounded-rect Airflow Zone tiles (Face · Feet · Windshield)
 */
internal class HeroClimatePanel(
    private val a: AppCompatActivity,
    private val look: CarLook,
) {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    private var rhd = look.rhd ?: (CarProps.rightHandDrive() ?: prefs.raw.getBoolean("rhd_cached", false))
    private var airTone: AirTone? = null
    private var dashKey: String? = null
    private var lastState = VehicleState()
    private var windowsVented = false

    private val activeBlue = 0xFF265394.toInt()
    private val activeAmber = 0xFFD49B38.toInt()
    private val coolArrow = 0xFF4A86E8.toInt()
    private val warmArrow = 0xFFE05252.toInt()
    private val tileOffBg = 0xCC1E2229.toInt()
    private val tileOffStroke = 0x44FFFFFF.toInt()

    // ── Widescreen real MG4 dashboard backdrop ──

    private val dashImage = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_XY }
    private val air = AirFlow(a, heroDash = true).apply { day = false }
    private val tint = View(a)
    private val topVignette = View(a).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(0xD80A0D12.toInt(), 0x440A0D12.toInt(), 0x000A0D12),
        )
    }
    private val bottomVignette = View(a).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xD80A0D12.toInt(), 0x440A0D12.toInt(), 0x000A0D12),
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

    private fun modePill(label: String, onClick: () -> Unit, onLong: (() -> Unit)? = null): TextView = TextView(a).apply {
        text = label
        textSize = 18f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setPadding(k.dp(20), k.dp(10), k.dp(20), k.dp(10))
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }

    private fun paintModePill(v: TextView, on: Boolean, activeColor: Int = activeBlue) {
        v.background = if (on) roundedBg(activeColor, 0x66FFFFFF, 14f) else roundedBg(tileOffBg, tileOffStroke, 14f)
        v.setTextColor(if (on) 0xFFF2F4F7.toInt() else 0xFF9AA3B0.toInt())
    }

    private fun zoneTile(iconRes: Int, cd: String, onClick: () -> Unit): ImageView = ImageView(a).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = cd
        isClickable = true; isFocusable = true
        setPadding(k.dp(18), k.dp(12), k.dp(18), k.dp(12))
        setOnClickListener { onClick() }
    }

    private fun paintZoneTile(v: ImageView, on: Boolean, activeColor: Int = activeBlue) {
        v.background = if (on) roundedBg(activeColor, 0x66FFFFFF, 14f) else roundedBg(tileOffBg, tileOffStroke, 14f)
        v.setColorFilter(if (on) 0xFFFFFFFF.toInt() else 0xFF9AA3B0.toInt())
    }

    private fun iconBtn(iconRes: Int, cd: String, onClick: () -> Unit, onLong: (() -> Unit)? = null): ImageView = ImageView(a).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.FIT_CENTER
        contentDescription = cd
        isClickable = true; isFocusable = true
        setPadding(k.dp(12), k.dp(12), k.dp(12), k.dp(12))
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }

    private fun paintIconBtn(v: ImageView, on: Boolean, activeColor: Int = activeBlue) {
        v.background = if (on) roundedBg((activeColor and 0x00FFFFFF) or (0x44 shl 24), activeColor, 26f)
        else roundedBg(tileOffBg, tileOffStroke, 26f)
        v.setColorFilter(if (on) activeColor else 0xFFD0D6E0.toInt())
    }

    // ── Top-Left: AUTO · A/C · ECO ──

    private val bAuto = modePill("AUTO",
        onClick = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleAuto() } },
        onLong = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.togglePower() } },
    )
    private val bAc = modePill("A/C",
        onClick = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleAc() } },
    )
    private val bEco = modePill("ECO",
        onClick = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleEco() } },
    )

    private val topLeftRow = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(bAuto, k.lp(-2, k.dp(48)))
        addView(bAc, k.lp(-2, k.dp(48), l = 10))
        addView(bEco, k.lp(-2, k.dp(48), l = 10))
    }.also { MinText.exempt(it) }

    // ── Top-Right: Fan Strip (−  fan level  +) ──

    private val fanIcon = ImageView(a).apply {
        setImageResource(R.drawable.ic_fan)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setColorFilter(0xFFF2F4F7.toInt())
    }
    private val fanVal = TextView(a).apply {
        text = "3"
        textSize = 22f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(0xFFF2F4F7.toInt())
        gravity = Gravity.CENTER
        includeFontPadding = false
    }
    private fun fanStepBtn(sym: String, delta: Int) = TextView(a).apply {
        text = sym
        textSize = 26f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setTextColor(0xFFF2F4F7.toInt())
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setOnClickListener { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.stepFan(delta) } }
    }
    private val topRightFan = k.row().apply {
        background = roundedBg(tileOffBg, tileOffStroke, 16f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(10), k.dp(4), k.dp(10), k.dp(4))
        addView(fanStepBtn("−", -1), k.lp(k.dp(44), k.dp(42)))
        addView(fanIcon, k.lp(k.dp(22), k.dp(22), l = 6, r = 6))
        addView(fanVal, k.lp(k.dp(34), -2))
        addView(fanStepBtn("+", +1), k.lp(k.dp(44), k.dp(42), l = 4))
    }.also { MinText.exempt(it) }

    // ── Bottom-Left: Cabin / Comfort / Lock / Keeper ──

    private val bSeats = iconBtn(R.drawable.ic_fan, "Seats",
        onClick = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.stepSeatHeat(true) } },
    )
    private val bRecirc = iconBtn(R.drawable.ic_flow_screen, "Recirc",
        onClick = {
            val next = if (lastState.recirc == 0) 1 else 0
            a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setRecirc(next) }
        },
    )
    private val bDefrost = iconBtn(R.drawable.ic_sc_defrost, "Defrost",
        onClick = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleDefrostFront() } },
        onLong = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleDefrostRear() } },
    )
    private val bLock = iconBtn(R.drawable.ic_sc_doors, "Lock",
        onClick = {
            a.lifecycleScope.launch(Dispatchers.IO) {
                val locked = CarBridge.doorsLocked()
                if (locked != null) CarBridge.setDoors(!locked) else CarBridge.lockDoors()
            }
        },
    )
    private val bWindows = iconBtn(R.drawable.ic_window, "Windows",
        onClick = {
            windowsVented = !windowsVented
            CarWindows.all(windowsVented, "climate panel")
            render(lastState)
        },
    )
    private val bKeeper = iconBtn(R.drawable.ic_chrono, "Keeper",
        onClick = {
            val phase = ClimateHold.status.value.phase
            if (phase == ClimateHold.Phase.ARMED || phase == ClimateHold.Phase.WAITING || phase == ClimateHold.Phase.ON) {
                ClimateHold.stop("user")
            } else {
                a.startActivity(android.content.Intent(a, app.mg4dash.pages.ClimateActivity::class.java))
            }
            render(lastState)
        },
    )

    private val bottomLeftRow = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        listOf(bSeats, bRecirc, bDefrost, bLock, bWindows, bKeeper).forEachIndexed { i, v ->
            addView(v, k.lp(k.dp(50), k.dp(50), l = if (i > 0) 10 else 0))
        }
    }.also { MinText.exempt(it) }

    // ── Bottom-Center: Floating Temperature Pill (<  22 °C  >) ──

    private val tempReadout = TextView(a).apply {
        text = "22 °C"
        textSize = 28f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(0xFFF2F4F7.toInt())
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setOnLongClickListener {
            a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.togglePower() }
            true
        }
    }
    private val tempAccentLine = View(a)
    private fun arrowBtn(sym: String, tintColor: Int, delta: Int) = TextView(a).apply {
        text = sym
        textSize = 28f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(tintColor)
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = roundedBg(0xFF14181F.toInt(), 0x33FFFFFF, 26f)
        isClickable = true; isFocusable = true
        setOnClickListener { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.stepTemp(delta) } }
    }
    private val tempPill = k.row().apply {
        background = roundedBg(0xE01A1E25.toInt(), tileOffStroke, 28f)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(8), k.dp(6), k.dp(8), k.dp(6))
        addView(arrowBtn("‹", coolArrow, -1), k.lp(k.dp(52), k.dp(52)))
        addView(k.column().apply {
            gravity = Gravity.CENTER
            addView(tempReadout, k.lp(-2, -2))
            addView(tempAccentLine, k.lp(k.dp(56), k.dp(3), t = 4))
        }, k.lp(k.dp(110), -2, l = 8, r = 8))
        addView(arrowBtn("›", warmArrow, +1), k.lp(k.dp(52), k.dp(52)))
    }.also { MinText.exempt(it) }

    // ── Bottom-Right: 3 Airflow Zone Tiles (Face · Feet · Windshield) ──

    private val zFace = zoneTile(R.drawable.ic_flow_face, "Face") { toggleFlow(0) }
    private val zFeet = zoneTile(R.drawable.ic_flow_feet, "Feet") { toggleFlow(1) }
    private val zScreen = zoneTile(R.drawable.ic_flow_screen, "Windshield") { toggleFlow(2) }

    private val bottomRightRow = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(zFace, k.lp(k.dp(82), k.dp(56)))
        addView(zFeet, k.lp(k.dp(82), k.dp(56), l = 10))
        addView(zScreen, k.lp(k.dp(82), k.dp(56), l = 10))
    }.also { MinText.exempt(it) }

    // ── Root Frame ──

    val view: FrameLayout = object : FrameLayout(a) {
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            super.onLayout(changed, l, t, r, b)
            if (changed) post { placeDash() }
        }
    }.apply {
        setBackgroundColor(0xFF0A0D12.toInt())
        addView(dashImage, FrameLayout.LayoutParams(-1, -1))
        addView(tint, FrameLayout.LayoutParams(-1, -1))
        addView(air, FrameLayout.LayoutParams(-1, -1))
        addView(topVignette, FrameLayout.LayoutParams(-1, k.dp(110), Gravity.TOP))
        addView(bottomVignette, FrameLayout.LayoutParams(-1, k.dp(130), Gravity.BOTTOM))
        addView(topLeftRow, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply {
            leftMargin = k.dp(24); topMargin = k.dp(14)
        })
        addView(topRightFan, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            rightMargin = k.dp(24); topMargin = k.dp(14)
        })
        addView(bottomLeftRow, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            leftMargin = k.dp(24); bottomMargin = k.dp(20)
        })
        addView(tempPill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = k.dp(16)
        })
        addView(bottomRightRow, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = k.dp(24); bottomMargin = k.dp(20)
        })
    }

    init {
        render(CarBridge.state.value)
    }

    private fun toggleFlow(bit: Int) {
        val next = when (bit) {
            0 -> 1 // Face
            1 -> 3 // Feet
            else -> 5 // Screen
        }
        a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setFanDirection(next) }
    }

    fun render(s: VehicleState) {
        lastState = s
        val on = s.hvacOn == true
        val autoOn = on && s.autoOn == true
        val realFan = s.fanSpeed?.takeIf { it in 0..VehicleState.FAN_MAX }

        tempReadout.text = if (!on) "OFF" else VehicleState.tempLabel(s.driverTemp)
        fanVal.text = when {
            !on -> "0"
            autoOn || realFan == null -> "—"
            else -> realFan.toString()
        }

        airTone = AirTone.of(AirTone.setPoint(s.driverTemp), s.outsideTemp, s.acOn, airTone)
        val tone = AirTone.shown(airTone!!, prefs.airNeutral)
        val streamColor = AirFlow.colour(tone, day = false)
        tempAccentLine.setBackgroundColor(if (on) streamColor else 0x44FFFFFF)

        paintModePill(bAuto, autoOn)
        paintModePill(bAc, on && s.acOn == true)
        paintModePill(bEco, on && s.ecoOn == true)

        val parts = VehicleState.flowParts(s.fanDirection)
        val face = on && (autoOn || parts?.get(0) == true)
        val feet = on && (autoOn || parts?.get(1) == true)
        val scr = on && (autoOn || parts?.get(2) == true || s.defrostFront == true)

        paintZoneTile(zFace, !autoOn && face)
        paintZoneTile(zFeet, !autoOn && feet)
        paintZoneTile(zScreen, !autoOn && scr, if (s.defrostFront == true) activeAmber else activeBlue)

        val seatLvl = s.seatHeatL ?: 0
        paintIconBtn(bSeats, seatLvl > 0, activeAmber)
        paintIconBtn(bRecirc, s.recirc == 0, activeBlue)
        paintIconBtn(bDefrost, s.defrostFront == true || s.defrostRear == true, activeAmber)
        paintIconBtn(bLock, false, activeBlue)
        paintIconBtn(bWindows, windowsVented, activeBlue)
        val phase = ClimateHold.status.value.phase
        val keeping = phase == ClimateHold.Phase.ARMED || phase == ClimateHold.Phase.WAITING || phase == ClimateHold.Phase.ON
        paintIconBtn(bKeeper, keeping, Themes.energy(a))

        // Live animated airflow streams over the unobstructed MG4 dash
        air.tone = tone
        air.power = if (!on) 0f else if (autoOn || realFan == null || realFan == 0) .55f else .2f + .8f * realFan / VehicleState.FAN_MAX
        air.day = false
        air.face = face; air.feet = feet; air.screen = scr; air.defrost = s.defrostFront == true
        air.invalidate()
        tint.setBackgroundColor(if (on) (streamColor and 0x00FFFFFF) or 0x16000000 else 0)
        dashImage.colorFilter = if (on) null else ColorMatrixColorFilter(ColorMatrix().apply {
            setSaturation(.55f); postConcat(ColorMatrix().apply { setScale(.72f, .72f, .72f, 1f) })
        })
    }

    private fun placeDash() {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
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
        air.rhd = rhd
        loadDash(iw.toInt(), ih.toInt())
    }

    private fun loadDash(tw: Int, th: Int) {
        if (tw <= 0 || th <= 0) return
        val key = "${if (rhd) "r" else "l"}_${tw}x${th}"
        if (key == dashKey) return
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
            if (bmp != null && side == rhd) dashImage.setImageBitmap(bmp)
        }
    }
}
