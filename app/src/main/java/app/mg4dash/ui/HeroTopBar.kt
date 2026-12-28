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
import app.mg4dash.climate.ClimateHold
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.TrueSocStore
import kotlinx.coroutines.launch

/**
 * Unified 3-pill central top switcher for the 3D Cockpit (Climate lives on the left sidebar):
 *   Vehicle · Gauges 78% · Keeper
 * Features a smooth animated sliding accent indicator and live SoC / Keeper status badges.
 */
internal class HeroTopBar(
    private val a: AppCompatActivity,
    initial: Tab,
    /** Intercepts a tab tap when handled in-place. Return true if handled. */
    private val onSelect: ((Tab) -> Boolean)? = null,
) {
    enum class Tab { VEHICLE, GAUGES, KEEPER }

    private val k = Kit(a)
    private var active: Tab = initial
    private var slideAnim: ValueAnimator? = null

    private inner class Segment(val tab: Tab, iconRes: Int, labelText: String) {
        val icon = ImageView(a).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val label = TextView(a).apply {
            text = labelText
            textSize = 18f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            includeFontPadding = false
        }
        val badge = TextView(a).apply {
            textSize = 16f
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
        Segment(Tab.VEHICLE, R.drawable.ic_car, a.getString(R.string.hero_top_vehicle)),
        Segment(Tab.GAUGES, R.drawable.ic_cluster_gauge, a.getString(R.string.hero_top_gauges)),
        Segment(Tab.KEEPER, R.drawable.ic_chrono, a.getString(R.string.hero_keeper)),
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
        renderKeeper(ClimateHold.status.value)
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { CarBridge.state.collect { render(it) } }
                launch { ClimateHold.status.collect { renderKeeper(it) } }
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
        val mode = when (tab) {
            Tab.VEHICLE -> 0
            Tab.GAUGES -> 1
            Tab.KEEPER -> 3
        }
        val intent = Intent(a, VehicleActivity::class.java).putExtra(VehicleActivity.EXTRA_MODE, mode).apply {
            addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        a.startActivity(intent)
        @Suppress("DEPRECATION")
        a.overridePendingTransition(0, 0)
    }

    fun render(s: VehicleState) {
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
        if (prevG != g.badge.visibility) view.post { snapIndicator(animate = false) }
    }

    private fun renderKeeper(st: ClimateHold.Status) {
        val kp = segments[Tab.KEEPER.ordinal]
        val on = st.phase == ClimateHold.Phase.ARMED || st.phase == ClimateHold.Phase.WAITING || st.phase == ClimateHold.Phase.ON
        val prev = kp.badge.visibility
        kp.badge.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            kp.badge.text = "ON"
            kp.badge.setTextColor(Themes.energy(a))
        }
        if (prev != kp.badge.visibility) view.post { snapIndicator(animate = false) }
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
