package app.mg4dash.ui

import android.graphics.Typeface
import android.text.TextUtils
import android.view.Gravity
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
import app.mg4dash.car.VehicleState
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Apps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Pure floating smoked-glass HUD for Pill 1 (Vehicle — cruising):
 *   - Bottom-left: simple glass Media pill (track title + Prev / Play-Pause / Next)
 *   - Bottom-centre: Nav shortcut + Drive mode cycler
 *   - Bottom-right: simple glass Quick Climate pill (- 22° +, tap temp to jump to Climate)
 */
internal class HeroVehicleHud(
    private val a: AppCompatActivity,
    private val openClimate: () -> Unit,
) {
    private val k = Kit(a)
    private val modes = listOf(2 to R.string.dm_eco, 3 to R.string.dm_normal, 4 to R.string.dm_sport, 6 to R.string.dm_snow, 7 to R.string.dm_custom)
    private var currentMode: Int = 3

    private fun glassBtn(iconRes: Int, cd: String, onClick: () -> Unit): ImageView = ImageView(a).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setColorFilter(k.color(R.color.text_value))
        contentDescription = cd
        isClickable = true; isFocusable = true
        setPadding(k.dp(10), k.dp(10), k.dp(10), k.dp(10))
        setOnClickListener { onClick() }
    }

    // ── 1. Media floating glass pill ──

    private val trackTitle = TextView(a).apply {
        text = a.getString(R.string.hero_silent)
        textSize = 18f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
    private val playBtn = glassBtn(R.drawable.ic_play, "Play/Pause") { MediaHub.playPause() }
    private val mediaSection = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(12), 0, k.dp(8), 0)
        addView(trackTitle, k.lp(k.dp(190), -2, r = 8))
        addView(glassBtn(R.drawable.ic_prev, "Previous") { MediaHub.previous() }, k.lp(k.dp(44), k.dp(44)))
        addView(playBtn, k.lp(k.dp(46), k.dp(46), l = 2, r = 2))
        addView(glassBtn(R.drawable.ic_next, "Next") { MediaHub.next() }, k.lp(k.dp(44), k.dp(44)))
    }

    // ── 2. Nav & Drive floating glass pill ──

    private val driveText = TextView(a).apply {
        text = a.getString(R.string.dm_normal)
        textSize = 18f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        maxLines = 1
        includeFontPadding = false
    }
    private val navBtn = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true; isFocusable = true
        setPadding(k.dp(16), k.dp(10), k.dp(16), k.dp(10))
        addView(TextView(a).apply {
            text = "Nav"
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(k.color(R.color.text_value))
            includeFontPadding = false
        }, k.lp(-2, -2))
        setOnClickListener {
            a.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")?.let { a.startActivity(it) }
                ?: Apps.open(a, Apps.RADIO, "Nav")
        }
    }
    private val driveBtn = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true; isFocusable = true
        setPadding(k.dp(14), k.dp(10), k.dp(16), k.dp(10))
        addView(ImageView(a).apply {
            setImageResource(R.drawable.ic_sc_mode)
            setColorFilter(Themes.select(a))
        }, k.lp(k.dp(22), k.dp(22)))
        addView(driveText, k.lp(-2, -2, l = 8))
        setOnClickListener {
            val idx = modes.indexOfFirst { it.first == currentMode }.let { if (it < 0) 0 else (it + 1) % modes.size }
            val next = modes[idx].first
            currentMode = next
            driveText.text = a.getString(modes[idx].second)
            a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setDriveMode(next) }
        }
    }
    private val navDriveSection = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(8), 0, k.dp(8), 0)
        addView(navBtn, k.lp(-2, k.dp(46)))
        addView(View(a).apply { setBackgroundColor(HeroGlass.LINE) }, k.lp(k.dp(1), k.dp(24), l = 6, r = 6))
        addView(driveBtn, k.lp(-2, k.dp(46)))
    }

    // ── 3. Quick Climate floating glass pill (- 22° +) ──

    private val tempText = TextView(a).apply {
        text = "22°"
        textSize = 22f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setPadding(k.dp(12), k.dp(8), k.dp(12), k.dp(8))
        setOnClickListener { openClimate() }
    }
    private fun stepBtn(sym: String, onClick: () -> Unit): TextView = TextView(a).apply {
        text = sym
        textSize = 24f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setOnClickListener { onClick() }
    }
    private val climateSection = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(k.dp(6), 0, k.dp(8), 0)
        addView(stepBtn("−") { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.stepTemp(-1) } }, k.lp(k.dp(48), k.dp(46)))
        addView(tempText, k.lp(k.dp(74), k.dp(46)))
        addView(stepBtn("+") { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.stepTemp(+1) } }, k.lp(k.dp(48), k.dp(46)))
    }

    private fun divider() = View(a).apply { setBackgroundColor(HeroGlass.LINE) }

    /** Single compact floating smoked-glass card on the left side of the Vehicle stage (saves vertical space). */
    private val sideCard = k.column().apply {
        background = HeroGlass.of(a, 20)
        setPadding(k.dp(14), k.dp(14), k.dp(14), k.dp(14))
        addView(mediaSection, k.lp(-1, -2))
        addView(divider(), k.lp(-1, k.dp(1), t = 12, b = 12))
        addView(navDriveSection, k.lp(-1, -2))
        addView(divider(), k.lp(-1, k.dp(1), t = 12, b = 12))
        addView(climateSection, k.lp(-1, -2))
    }.also { MinText.exempt(it) }

    val view: FrameLayout = FrameLayout(a).apply {
        addView(sideCard, FrameLayout.LayoutParams(k.dp(360), -2, Gravity.START or Gravity.CENTER_VERTICAL).apply {
            leftMargin = k.dp(24)
            topMargin = k.dp(20)
        })
    }

    init {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                MediaHub.now.collect { m ->
                    trackTitle.text = if (m.available) m.title.ifEmpty { m.source } else a.getString(R.string.hero_silent)
                    playBtn.setImageResource(if (m.available && m.playing) R.drawable.ic_pause else R.drawable.ic_play)
                }
            }
        }
    }

    fun render(s: VehicleState) {
        val temp = VehicleState.tempLabel(s.driverTemp)
        if (temp != "—") tempText.text = temp
        s.driveMode?.let { dm ->
            modes.firstOrNull { it.first == dm }?.let {
                currentMode = dm
                driveText.text = a.getString(it.second)
            }
        }
    }
}
