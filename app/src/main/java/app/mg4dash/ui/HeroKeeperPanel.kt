package app.mg4dash.ui

import android.os.SystemClock
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.climate.ClimateHold
import app.mg4dash.climate.ClimateHoldPanel
import app.mg4dash.system.Prefs

/** Keep climate on, in the launcher's Keeper drawer: for how long, started now or on a schedule, and what it is doing. */
internal class HeroKeeperPanel(private val a: AppCompatActivity) {
    private val kit = Kit(a)
    val keeper = kit.column()

    private val said = Better.text(a, "", 19f, Better.SUB).apply { maxLines = 2 }
    private val durations = listOf(30 to R.string.hero_30m, 60 to R.string.hero_1h, 0 to R.string.hero_no_limit)
    private var minutes = 0
    private val pills = BetterChoice(a, durations.map { (_, label) -> 0 to a.getString(label) }, sp = 19f) { choose(it) }
    internal val keepNow = BetterTile(a, R.drawable.ic_fan, a.getString(R.string.hero_keep_now), wide = true, sp = 22f) {
        ClimateHold.start(a, minutes, Prefs(a).climateHoldLockSec); ClimateHold.show(a)
    }
    private val schedule = BetterTile(a, R.drawable.ic_calendar, a.getString(R.string.simple_schedule)) { ClimateHoldPanel.show(a) }
    private val open = BetterTile(a, 0, a.getString(R.string.hero_open), sp = 22f) { ClimateHold.show(a) }
    private val stop = BetterTile(a, 0, a.getString(R.string.stop_btn), sp = 22f) { ClimateHold.stop("vehicle page") }
    private val idle = kit.column()
    private val active = kit.row()

    init {
        keeper.addView(said, kit.lp(-1, -2))
        idle.addView(kit.row().apply { addView(keepNow.view, kit.lp(0, -1, 1.7f)); addView(schedule.view, kit.lp(0, -1, 1f, l = 8)) }, kit.lp(-1, 0, 1f))
        idle.addView(pills.view, kit.lp(-1, 0, .7f, t = 8))
        active.addView(open.view, kit.lp(0, kit.dp(72), 1f))
        active.addView(stop.view, kit.lp(0, kit.dp(72), 1f, l = 8))
        keeper.addView(idle, kit.lp(-1, 0, 1f, t = 12))
        keeper.addView(active, kit.lp(-1, 0, 1f, t = 12))
        keepNow.paint(true)
        choose(durations.lastIndex)
        keeper(ClimateHold.status.value)
    }

    private fun choose(i: Int) { minutes = durations[i].first; pills.chosen = i }

    fun keeper(st: ClimateHold.Status) {
        val on = st.phase != ClimateHold.Phase.IDLE && !st.finished
        idle.visibility = if (on) View.GONE else View.VISIBLE
        active.visibility = if (on) View.VISIBLE else View.GONE
        val left = if (st.endAt > 0) ((st.endAt - SystemClock.elapsedRealtime()) / 60_000L).coerceAtLeast(0) else null
        said.text = when (st.phase) {
            ClimateHold.Phase.IDLE -> a.getString(R.string.hero_keeper_needs, ClimateHold.MIN_SOC)
            ClimateHold.Phase.ARMED -> a.getString(R.string.hero_keeper_locking)
            ClimateHold.Phase.WAITING -> a.getString(R.string.hero_keeper_waiting)
            ClimateHold.Phase.ON -> if (left == null) a.getString(R.string.hero_keeper_on) else a.getString(R.string.hero_keeper_left, left.toInt())
            ClimateHold.Phase.DONE -> a.getString(R.string.hero_keeper_done)
            ClimateHold.Phase.BATTERY -> a.getString(R.string.hero_keeper_battery)
        }
    }
}