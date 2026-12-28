package app.mg4dash.ui

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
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
import app.mg4dash.climate.AirTone
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import kotlinx.coroutines.launch

/**
 * Unified 3-pill central top switcher with a smooth animated sliding indicator:
 *   Vehicle · Gauges 74% · Climate 22°
 */
internal class HeroTopBar(
    private val a: AppCompatActivity,
    initial: Tab,
    /** Intercepts a tab tap when handled in-place. Return true if handled. */
    private val onSelect: ((Tab) -> Boolean)? = null,
) {
    enum class Tab { VEHICLE, GAUGES, CLIMATE }

    private val k = Kit(a)
    private val prefs = Prefs(a)
    private var active: Tab = initial
    private var airTone: AirTone? = null
    private var slideAnim: ValueAnimator? = null

    private inner class Segment(val tab: Tab, iconRes: Int, labelRes: Int) {
        val icon = ImageView(a).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val label = TextView(a).apply {
            text = a.getString(labelRes)
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            includeFontPadding = false
        }
        val badge = TextView(a).apply {
            textSize = 17f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            includeFontPadding = false
            visibility = View.GONE
        }
        val view: LinearLayout = k.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true; isFocusable = true
            setPadding(k.dp(18), k.dp(6), k.dp(18), k.dp(6))
            addView(icon, k.lp(k.dp(22), k.dp(22)))
            addView(label, k.lp(-2, -2, l = 8))
            addView(badge, k.lp(-2, -2, l = 7))
            setOnClickListener { tap(tab) }
        }
    }

    private val segments = listOf(
        Segment(Tab.VEHICLE, R.drawable.ic_car, R.string.hero_top_vehicle),
        Segment(Tab.GAUGES, R.drawable.ic_cluster_gauge, R.string.hero_top_gauges),
        Segment(Tab.CLIMATE, R.drawable.ic_fan, R.string.hero_top_climate),
    )

    /** Smoothly sliding smoked-glass accent pill behind the active segment. */
    private val indicator = View(a)

    private val row: LinearLayout = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        segments.forEachIndexed { i, seg ->
            addView(seg.view, k.lp(-2, k.dp(44), l = if (i > 0) 4 else 0))
        }
    }

    val view: FrameLayout = object : FrameLayout(a) {
        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            super.onLayout(changed, left, top, right, bottom)
            if (changed) snapIndicator(animate = false)
        }
    }.apply {
        background = HeroGlass.of(a, 16)
        setPadding(k.dp(6), k.dp(4), k.dp(6), k.dp(4))
        addView(indicator, FrameLayout.LayoutParams(k.dp(100), k.dp(44), Gravity.START or Gravity.CENTER_VERTICAL))
        addView(row, FrameLayout.LayoutParams(-2, k.dp(44), Gravity.CENTER_VERTICAL))
    }.also { MinText.exempt(it) }

    init {
        paintIndicator()
        paintTabs()
        render(CarBridge.state.value)
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                CarBridge.state.collect { render(it) }
            }
        }
    }

    fun select(tab: Tab, animate: Boolean = true) {
        if (active == tab) return
        active = tab
        paintTabs()
        snapIndicator(animate)
    }

    private fun tap(tab: Tab) {
        if (onSelect?.invoke(tab) == true) {
            select(tab, animate = true)
            return
        }
        if (tab == active) return
        val intent = when (tab) {
            Tab.VEHICLE -> Intent(a, VehicleActivity::class.java).putExtra(VehicleActivity.EXTRA_MODE, 0)
            Tab.GAUGES -> Intent(a, VehicleActivity::class.java).putExtra(VehicleActivity.EXTRA_MODE, 1)
            Tab.CLIMATE -> Intent(a, VehicleActivity::class.java).putExtra(VehicleActivity.EXTRA_MODE, 2)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        a.startActivity(intent)
        @Suppress("DEPRECATION")
        a.overridePendingTransition(0, 0)
    }

    fun render(s: VehicleState) {
        // Gauges / Energy micro-status: live SoC % + green charging / orange V2L tint
        val g = segments[Tab.GAUGES.ordinal]
        val soc = TrueSocStore.shownPercent(s)
        val prevG = g.badge.visibility
        g.badge.visibility = if (soc != null) View.VISIBLE else View.GONE
        if (soc != null) {
            g.badge.text = "$soc%"
            val tint = when {
                VehicleState.isDischarging(s) -> k.color(R.color.accent_heat)
                VehicleState.isCharging(s.chargeStatus) -> Themes.energy(a)
                else -> k.color(R.color.text_sub)
            }
            g.badge.setTextColor(tint)
        }

        // Climate micro-status: live temperature + subtle warm/cool tint when HVAC is on
        val clim = segments[Tab.CLIMATE.ordinal]
        val temp = VehicleState.tempLabel(s.driverTemp).takeIf { it != "—" }
        val hvacOn = s.hvacOn == true
        val prevC = clim.badge.visibility
        clim.badge.visibility = if (temp != null) View.VISIBLE else View.GONE
        if (temp != null) {
            clim.badge.text = temp
            airTone = AirTone.of(AirTone.setPoint(s.driverTemp), s.outsideTemp, s.acOn, airTone)
            val tone = AirTone.shown(airTone!!, prefs.airNeutral)
            val tint = if (!hvacOn) k.color(R.color.text_sub)
                else when (tone) {
                    AirTone.HEAT -> k.color(R.color.accent_heat)
                    AirTone.COOL -> k.color(R.color.accent_cold)
                    AirTone.NEUTRAL -> k.color(R.color.text_value)
                }
            clim.badge.setTextColor(tint)
        }

        if (prevG != g.badge.visibility || prevC != clim.badge.visibility) {
            view.post { snapIndicator(animate = false) }
        }
    }

    private fun paintIndicator() {
        val d = a.resources.displayMetrics.density
        val accent = Themes.select(a)
        indicator.background = GradientDrawable().apply {
            cornerRadius = 12 * d
            setColor((accent and 0x00FFFFFF) or (0x4D shl 24))
            setStroke(maxOf(1, d.toInt()), (accent and 0x00FFFFFF) or (0xCC shl 24))
        }
    }

    private fun paintTabs() {
        for (seg in segments) {
            val selected = seg.tab == active
            seg.view.isSelected = selected
            val fg = k.color(if (selected) R.color.text_value else R.color.text_sub)
            seg.label.setTextColor(fg)
            seg.icon.setColorFilter(fg)
            seg.view.alpha = if (selected) 1f else .78f
        }
    }

    private fun snapIndicator(animate: Boolean) {
        val seg = segments[active.ordinal].view
        val targetX = seg.left.toFloat()
        val targetW = seg.width
        if (targetW <= 0) return
        slideAnim?.cancel()
        val lp = indicator.layoutParams as FrameLayout.LayoutParams
        if (!animate) {
            lp.width = targetW
            indicator.layoutParams = lp
            indicator.translationX = targetX
            return
        }
        val startX = indicator.translationX
        val startW = lp.width.takeIf { it > 0 } ?: targetW
        slideAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 240L
            interpolator = DecelerateInterpolator(2f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                indicator.translationX = startX + (targetX - startX) * f
                lp.width = (startW + (targetW - startW) * f).toInt()
                indicator.layoutParams = lp
            }
            start()
        }
    }

    companion object {
        /** Top reservation in dp so 3D camera & pins stay cleanly below the top switcher pill. */
        const val HEIGHT_DP = 56
    }
}
