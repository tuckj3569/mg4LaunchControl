package app.mg4dash.ui

import android.content.Intent
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.ClimateHold
import app.mg4dash.climate.ClimateHoldPanel
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargeSession
import app.mg4dash.pages.ChargeActivity
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore

/**
 * The parked side's panel: keep climate on, over the climate or the charge (a swipe up or down, or their names; a plug put in
 * brings the charge).
 */
class HeroKeeperPanel(private val a: AppCompatActivity, onSwipe: () -> Unit) {
    private val kit = Kit(a)
    private val prefs = Prefs(a)
    val view = SwipeBox(a, vertical = false, horizontal = true) { onSwipe() }

    // ── Keep climate on ──

    private val keeperState = kit.text("", 22f, R.color.text_sub).apply { maxLines = 2 }
    private val durations = listOf(30 to R.string.hero_30m, 60 to R.string.hero_1h, 0 to R.string.hero_no_limit)
    private var minutes = 0
    private val pills = durations.map { (m, label) -> HeroGlass.chip(kit, a, a.getString(label), 22f) { minutes = m; paintPills() } }
    internal val keepNow = HeroGlass.chip(kit, a, a.getString(R.string.hero_keep_now), 28f) {
        ClimateHold.start(a, minutes, prefs.climateHoldLockSec); ClimateHold.show(a)
    }
    private val idle = kit.column()
    private val active = kit.row()

    // ── Climate ──

    private val temp = kit.text("—", 76f, light = true).apply { gravity = Gravity.CENTER }
    private val power = HeroGlass.chip(kit, a, a.getString(R.string.hero_power)) { CarBridge.togglePower() }
    private val ac = HeroGlass.chip(kit, a, a.getString(R.string.hero_ac)) { CarBridge.toggleAc() }
    private val auto = HeroGlass.chip(kit, a, a.getString(R.string.hero_auto)) { CarBridge.toggleAuto() }
    private val defrost = HeroGlass.chip(kit, a, a.getString(R.string.hero_defrost)) { CarBridge.toggleDefrostFront() }
    private val fan = SegmentedGauge(a).apply { segments = VehicleState.FAN_MAX; onSegmentPick = { CarBridge.setFanLevel(it + 1) } }
    private val seatL = HeroGlass.chip(kit, a, "") { CarBridge.stepSeatHeat(true) }
    private val seatR = HeroGlass.chip(kit, a, "") { CarBridge.stepSeatHeat(false) }
    private val wheel = HeroGlass.chip(kit, a, a.getString(R.string.hero_wheel)) { CarBridge.toggleWheelHeat() }
    private val climate = kit.column()

    // ── Charge ──

    private val live by lazy { ChargeCard(a) }
    private val soc = kit.text("—", 76f, light = true).apply { gravity = Gravity.CENTER }
    private val limit = kit.text("", 26f).apply { gravity = Gravity.CENTER }
    private val limitRow = kit.row()
    private val charge = HeroGlass.chip(kit, a, "", 26f) { ChargeButton.press(CarBridge.state.value) }
    private val gunLock = HeroGlass.chip(kit, a, a.getString(R.string.hero_gun_lock), 24f) { CarBridge.toggleChargeLock() }
    private val rest = kit.column()
    private val liveHolder = FrameLayout(a)
    private val charging = FrameLayout(a)

    private val pager = SwipeBox(a, vertical = true, horizontal = false) { showCharge(!chargeShown) }
    private val climateName = HeroGlass.chip(kit, a, a.getString(R.string.hero_climate), 20f) { showCharge(false) }
    private val chargeName = HeroGlass.chip(kit, a, a.getString(R.string.hero_charge), 20f) { showCharge(true) }
    internal var chargeShown = false
        private set
    private var plugged = false
    private var state = VehicleState()

    init {
        val column = kit.column()

        val keeper = kit.column().apply { background = HeroGlass.of(a); setPadding(kit.dp(18), kit.dp(14), kit.dp(18), kit.dp(14)) }
        keeper.addView(kit.title(a.getString(R.string.hero_keeper)))
        keeper.addView(keeperState, kit.lp(-1, -2, t = 4))
        idle.addView(kit.row().also { row ->
            row.addView(keepNow, kit.lp(0, -1, 1f))
            row.addView(HeroGlass.chip(kit, a, a.getString(R.string.hero_schedule), 22f) { ClimateHoldPanel.show(a) }, kit.lp(-2, -1, l = 10))
        }, kit.lp(-1, 0, 1f))
        idle.addView(kit.row().also { row -> pills.forEachIndexed { i, p -> row.addView(p, kit.lp(0, -1, 1f, l = if (i > 0) 8 else 0)) } }, kit.lp(-1, kit.dp(52), t = 8))
        active.addView(HeroGlass.chip(kit, a, a.getString(R.string.hero_open), 28f) { ClimateHold.show(a) }, kit.lp(0, kit.dp(72), 1f))
        active.addView(HeroGlass.chip(kit, a, a.getString(R.string.stop_btn), 28f) { ClimateHold.stop("MG4 Hero") }, kit.lp(0, kit.dp(72), 1f, l = 10))
        keeper.addView(idle, kit.lp(-1, 0, 1f, t = 8))
        keeper.addView(active, kit.lp(-1, 0, 1f, t = 8))
        column.addView(keeper, kit.lp(-1, 0, .38f))

        val comfort = kit.column().apply { background = HeroGlass.of(a); setPadding(kit.dp(18), kit.dp(12), kit.dp(18), kit.dp(14)) }
        comfort.addView(kit.row().also { it.addView(climateName, kit.lp(0, kit.dp(44), 1f)); it.addView(chargeName, kit.lp(0, kit.dp(44), 1f, l = 8)) }, kit.lp(-1, -2))
        buildClimate()
        buildCharge()
        pager.addView(climate, FrameLayout.LayoutParams(-1, -1))
        pager.addView(charging, FrameLayout.LayoutParams(-1, -1))
        comfort.addView(pager, kit.lp(-1, 0, 1f, t = 10))
        column.addView(comfort, kit.lp(-1, 0, .62f, t = 12))

        view.addView(column, FrameLayout.LayoutParams(-1, -1))
        paintPills()
        showCharge(false)
        keeper(ClimateHold.status.value)
        render(CarBridge.state.value)
    }

    private fun buildClimate() {
        val stepper = kit.row()
        stepper.addView(HeroGlass.chip(kit, a, "−", 44f) { step(-.5f) }, kit.lp(kit.dp(104), -1))
        stepper.addView(temp.apply { setOnClickListener { a.startActivity(Intent(a, ClimateActivity::class.java)) } }, kit.lp(0, -2, 1f))
        stepper.addView(HeroGlass.chip(kit, a, "+", 44f) { step(.5f) }, kit.lp(kit.dp(104), -1))
        climate.addView(stepper, kit.lp(-1, 0, 1.2f))
        climate.addView(row(power, ac, auto, defrost), kit.lp(-1, 0, .8f, t = 10))
        climate.addView(fan, kit.lp(-1, kit.dp(34), t = 10))
        climate.addView(row(seatL, wheel, seatR), kit.lp(-1, 0, .8f, t = 10))
    }

    private fun row(vararg views: View) = kit.row().also { row -> views.forEachIndexed { i, v -> row.addView(v, kit.lp(0, -1, 1f, l = if (i > 0) 8 else 0)) } }

    private fun buildCharge() {
        rest.addView(soc, kit.lp(-1, -2))
        limitRow.addView(HeroGlass.chip(kit, a, "−", 36f) { stepLimit(-10) }, kit.lp(kit.dp(88), kit.dp(60)))
        limitRow.addView(limit, kit.lp(0, -2, 1f))
        limitRow.addView(HeroGlass.chip(kit, a, "+", 36f) { stepLimit(10) }, kit.lp(kit.dp(88), kit.dp(60)))
        rest.addView(limitRow, kit.lp(-1, -2, t = 6))
        rest.addView(charge, kit.lp(-1, 0, 1f, t = 10))
        rest.addView(row(gunLock, HeroGlass.chip(kit, a, a.getString(R.string.hero_charge_page), 24f) { a.startActivity(Intent(a, ChargeActivity::class.java)) }), kit.lp(-1, 0, 1f, t = 8))
        charging.addView(rest, FrameLayout.LayoutParams(-1, -1))
        charging.addView(liveHolder, FrameLayout.LayoutParams(-1, -1))
        liveHolder.visibility = View.GONE
    }

    private fun step(by: Float) {
        val now = state.driverTemp ?: return
        CarBridge.setTempValue((now + by).coerceIn(VehicleState.TEMP_MIN, VehicleState.TEMP_MAX))
    }

    private fun stepLimit(by: Int) {
        val now = ChargeLimit.shown(a, null)
        ChargeLimit.set(a, (if (now > 0) now else 80) + by)
        render(state)
    }

    fun showCharge(on: Boolean) {
        chargeShown = on
        climate.visibility = if (on) View.GONE else View.VISIBLE
        charging.visibility = if (on) View.VISIBLE else View.GONE
        HeroGlass.light(a, climateName, !on)
        HeroGlass.light(a, chargeName, on)
    }

    private fun paintPills() { pills.forEachIndexed { i, p -> HeroGlass.light(a, p, durations[i].first == minutes) } }

    fun keeper(st: ClimateHold.Status) {
        val on = st.phase != ClimateHold.Phase.IDLE && !st.finished
        idle.visibility = if (on) View.GONE else View.VISIBLE
        active.visibility = if (on) View.VISIBLE else View.GONE
        val left = if (st.endAt > 0) ((st.endAt - SystemClock.elapsedRealtime()) / 60_000L).coerceAtLeast(0) else null
        keeperState.text = when (st.phase) {
            ClimateHold.Phase.IDLE -> a.getString(R.string.hero_keeper_needs, ClimateHold.MIN_SOC)
            ClimateHold.Phase.ARMED -> a.getString(R.string.hero_keeper_locking)
            ClimateHold.Phase.WAITING -> a.getString(R.string.hero_keeper_waiting)
            ClimateHold.Phase.ON -> if (left == null) a.getString(R.string.hero_keeper_on) else a.getString(R.string.hero_keeper_left, left.toInt())
            ClimateHold.Phase.DONE -> a.getString(R.string.hero_keeper_done)
            ClimateHold.Phase.BATTERY -> a.getString(R.string.hero_keeper_battery)
        }
    }

    fun render(s: VehicleState, session: ChargeSession? = ChargeLog.live.value) {
        state = s
        temp.put(VehicleState.tempLabel(s.driverTemp))
        HeroGlass.light(a, power, s.hvacOn == true)
        HeroGlass.light(a, ac, s.acOn == true)
        HeroGlass.light(a, auto, s.autoOn == true)
        HeroGlass.light(a, defrost, s.defrostFront == true)
        fan.value = s.fanSpeed ?: 0
        val seats = CarBridge.seatsShown(a); val wheelThere = CarBridge.wheelShown(a)
        for ((chip, level) in listOf(seatL to s.seatHeatL, seatR to s.seatHeatR)) {
            chip.visibility = if (seats) View.VISIBLE else View.GONE
            chip.put(a.getString(R.string.hero_seat, level ?: 0))
            HeroGlass.light(a, chip, (level ?: 0) > 0)
        }
        wheel.visibility = if (wheelThere) View.VISIBLE else View.GONE
        HeroGlass.light(a, wheel, (s.wheelHeat ?: 0) > 0)

        // A plug put in brings the charge; taken out, the climate
        val now = VehicleState.isPlugged(s.chargeStatus)
        if (now != plugged) { plugged = now; showCharge(now) }
        val flowing = session != null && prefs.chargeHistory && ChargeLog.flowing(session, s)
        if (flowing) {
            if (live.parent == null) liveHolder.addView(live, FrameLayout.LayoutParams(-1, -1))
            live.show(session!!, s)
        }
        liveHolder.visibility = if (flowing) View.VISIBLE else View.GONE
        rest.visibility = if (flowing) View.GONE else View.VISIBLE
        soc.put(TrueSocStore.shownPercent(s)?.let { "$it %" } ?: "—")
        val offered = ChargeLimit.offered(a)
        limitRow.visibility = if (offered) View.VISIBLE else View.GONE
        if (offered) limit.put(ChargeLimit.shown(a, null).let { if (it > 0) a.getString(R.string.hero_limit, it) else "—" })
        charge.visibility = if (ChargeButton.shown(s)) View.VISIBLE else View.INVISIBLE
        charge.put(ChargeButton.label(a, s))
        charge.setTextColor(ChargeButton.color(a, s))
    }

    private fun TextView.put(value: String) { if (text.toString() != value) text = value }
}
