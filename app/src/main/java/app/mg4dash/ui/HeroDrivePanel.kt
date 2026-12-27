package app.mg4dash.ui

import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity

/** The drive side's panel: the power gauge (a swipe up or down for the next of the eight) over the recent trips. */
class HeroDrivePanel(a: AppCompatActivity, onSwipe: () -> Unit) {
    private val kit = Kit(a)
    internal val gauges = SimpleDrivingPage(a, GaugePlace.HERO)
    internal val trips = TripsCard(a)
    val view = SwipeBox(a, vertical = false, horizontal = true) { onSwipe() }

    init {
        gauges.card.background = HeroGlass.of(a); gauges.card.elevation = 0f
        // Its colours are in the gauges' settings, over MG4Dash's Settings
        for (v in listOf(gauges.gauge, gauges.simple)) v.setOnLongClickListener { GaugePopup.open(a); true }
        trips.background = HeroGlass.of(a)
        trips.clipToOutline = true
        val column = kit.column()
        column.addView(gauges, kit.lp(-1, 0, .58f))
        column.addView(trips, kit.lp(-1, 0, .42f, t = 12))
        view.addView(column, FrameLayout.LayoutParams(-1, -1))
    }

    fun shown(on: Boolean) {
        gauges.shown(on)
        trips.shown(on)
    }

    fun refresh() { gauges.refreshOptions() }
}
