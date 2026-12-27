package app.mg4dash.pages

import android.graphics.drawable.GradientDrawable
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
import app.mg4dash.cards.WindowMemory
import app.mg4dash.climate.ClimateHold
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeLog
import app.mg4dash.media.MediaHub
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import app.mg4dash.ui.DriftGaugeMath
import app.mg4dash.ui.FitText
import app.mg4dash.ui.GaugeHost
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.HeroGlass
import app.mg4dash.ui.HeroKeeperPanel
import app.mg4dash.ui.HeroMedia
import app.mg4dash.ui.HeroSide
import app.mg4dash.ui.HeroSideController
import app.mg4dash.ui.HeroStage
import app.mg4dash.ui.Kit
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
 * The Vehicle page with the 3D car (Settings › Car): the car large in a dark studio, and one card on its left whose pages change
 * with a swipe or their icon. [VehicleActivity] owns the polling and the commands, as for its other layouts, and gives the pages
 * it already has ([more]).
 */
internal class HeroVehicle(private val a: VehicleActivity, internal val stage: HeroStage, private val style: () -> Unit, more: List<Page>) : GaugeHost {
    internal class Page(val icon: Int, val title: Int, val view: View)

    private val k = Kit(a)
    private val prefs = Prefs(a)
    internal val controller = HeroSideController()
    private var car = VehicleState()
    private var shown = false

    // ── The car's own four buttons ──

    /** A button with its picture over its word; one that opens something asks for a second touch. */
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

        /** [confirm]: the question of the first touch, null to act at once. */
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

    /** All the way down, the stored position, or closed: held on the windows' button. */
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

    // ── Media and state ──

    internal val media = HeroMedia(a)
    private val tyres = line(R.string.flow_opt_tyres)
    private val odometer = line(R.string.vh_odometer)
    private val outside = line(R.string.vh_outside)

    private fun line(name: Int): Pair<View, TextView> {
        val v = k.text("—", 22f).apply { gravity = Gravity.END }
        return k.row().apply {
            addView(k.text(a.getString(name), 22f, R.color.text_sub), k.lp(-2, -2, r = 12))
            addView(v, k.lp(0, -2, 1f))
        } to v
    }

    private fun mediaAndState() = k.column().apply {
        addView(media.view, k.lp(-1, 0, 1f))
        addView(View(a).apply { setBackgroundColor(HeroGlass.LINE) }, k.lp(-1, 1, t = 10))
        addView(k.title(a.getString(R.string.hero_status)), k.lp(-1, -2, t = 14))
        for (l in listOf(tyres, odometer, outside)) addView(l.first, k.lp(-1, k.dp(38)))
    }

    private val conditions = arrayOfNulls<TyreStatus>(4)
    private val pressures = List(4) { k.text("—", 34f, light = true) }
    private val temperatures = List(4) { k.text("", 20f, R.color.text_sub) }

    /** The four wheels, over what [below] adds. */
    private fun wheels(below: View) = k.column().apply {
        val names = listOf(R.string.vh_tire_fl, R.string.vh_tire_fr, R.string.vh_tire_rl, R.string.vh_tire_rr)
        for (axle in 0..1) {
            val row = k.row()
            for (side in 0..1) {
                val i = axle * 2 + side
                row.addView(k.column().apply {
                    background = HeroGlass.tile(a, false); setPadding(k.dp(14), k.dp(8), k.dp(14), k.dp(8)); gravity = Gravity.CENTER_VERTICAL
                    addView(k.text(a.getString(names[i]), 20f, R.color.text_sub).also { FitText.apply(it, 20f, 14f) }, k.lp(-1, -2))
                    addView(pressures[i], k.lp(-1, -2, t = 2)); addView(temperatures[i], k.lp(-1, -2, t = 2))
                }, k.lp(0, -1, 1f, l = side * 10))
            }
            addView(row, k.lp(-1, 0, 1f, t = axle * 10))
        }
        addView(below, k.lp(-1, -2, t = 14))
    }

    fun tyre(i: Int, pressure: String, temp: Int?, condition: TyreStatus) {
        conditions[i] = condition.takeIf { pressure != "—" || condition != TyreStatus.NORMAL }
        val colour = TyreStatus.color(condition, false, k.color(R.color.text_value), k.color(R.color.accent_danger))
        pressures[i].text = pressure; pressures[i].setTextColor(colour)
        temperatures[i].text = condition.label?.let { a.getString(it) } ?: temp?.let { "$it °C" } ?: ""
        if (i < 3) return
        val worst = conditions.filterNotNull().maxByOrNull { if (it == TyreStatus.LOW_PRESSURE) 4 else it.ordinal }
        tyres.second.text = if (worst == null) "—" else worst.label?.let { a.getString(it) } ?: a.getString(R.string.hero_ok)
        tyres.second.setTextColor(if (worst == null) k.color(R.color.text_value) else TyreStatus.color(worst, false, k.color(R.color.text_value), k.color(R.color.accent_danger)))
    }

    // ── The card ──

    internal val keeper = HeroKeeperPanel(a)
    private val gauges: SimpleDrivingPage? = if (GaugePlace.TYRES in GaugeSet(prefs).places) SimpleDrivingPage(a, GaugePlace.TYRES).apply { card.background = null; card.elevation = 0f } else null

    /** [more]'s last page goes under the tyres. */
    internal val pages = listOfNotNull(
        Page(R.drawable.ic_car, R.string.hero_vehicle, vehicle()),
        Page(R.drawable.ic_music, R.string.hero_media, mediaAndState()),
        gauges?.let { Page(R.drawable.ic_cluster_gauge, R.string.sg_gauges, it) },
        Page(R.drawable.ic_sc_clim, R.string.hero_keeper, keeper.keeper),
        Page(R.drawable.ic_fan, R.string.hero_climate, keeper.climate),
        Page(R.drawable.ic_bolt, R.string.hero_charge, keeper.charging),
    ) + more.dropLast(1) + more.last().let { Page(it.icon, it.title, wheels(it.view)) }

    private val title = k.title("")
    private val holder = FrameLayout(a)
    private val icons = pages.mapIndexed { i, p ->
        ImageView(a).apply {
            setImageResource(p.icon); scaleType = ImageView.ScaleType.FIT_CENTER
            val s = k.dp(11); setPadding(k.dp(4), s, k.dp(4), s)
            contentDescription = a.getString(p.title); isClickable = true; isFocusable = true
            setOnClickListener { open(i) }
        }
    }
    internal val card = SwipeBox(a, vertical = false) { open(Math.floorMod(index + it, pages.size)) }
    internal var index = 0
        private set

    /** The page [i], from the side the finger brings it from. */
    internal fun open(i: Int) {
        val by = Integer.signum(i - index)
        index = i
        title.text = a.getString(pages[i].title).uppercase(Locale.getDefault())
        pages.forEachIndexed { n, p -> p.view.animate().cancel(); p.view.translationX = 0f; p.view.alpha = 1f; p.view.visibility = if (n == i) View.VISIBLE else View.INVISIBLE }
        if (by != 0 && shown) pages[i].view.let { v ->
            v.translationX = by * k.dp(48).toFloat(); v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }
        icons.forEachIndexed { n, v ->
            v.isSelected = n == i
            v.setColorFilter(k.color(if (n == i) R.color.text_value else R.color.text_sub)); v.alpha = if (n == i) 1f else .55f
            v.background = if (n == i) HeroGlass.tile(a, false) else null
        }
        showGauges()
    }

    private fun openPage(title: Int) { pages.indexOfFirst { it.title == title }.takeIf { it >= 0 }?.let(::open) }

    /** A gauge reads the car only while it is seen. */
    private fun showGauges() { gauges?.shown(shown && pages[index].view === gauges) }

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
    /** The room left for the car, beside the card and over the bar. */
    private val room = FrameLayout(a)

    override val middle: View get() = room

    fun mount(body: LinearLayout) {
        // The studio behind the whole page, the bar included
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        content.getChildAt(0).background = null
        content.addView(stage, 0, FrameLayout.LayoutParams(-1, -1))

        val inside = k.column().apply {
            background = HeroGlass.of(a)
            setPadding(k.dp(20), k.dp(16), k.dp(20), k.dp(10))
            addView(title, k.lp(-1, -2))
            for (p in pages) holder.addView(p.view, FrameLayout.LayoutParams(-1, -1))
            addView(holder, k.lp(-1, 0, 1f, t = 12))
            addView(k.row().also { r -> icons.forEach { r.addView(it, k.lp(0, -1, 1f)) } }, k.lp(-1, k.dp(48), t = 10))
        }
        card.addView(inside, FrameLayout.LayoutParams(-1, -1))
        body.gravity = Gravity.CENTER_VERTICAL
        body.addView(card, k.lp(k.dp(CARD_W), k.dp(CARD_H)))
        room.addView(pill, FrameLayout.LayoutParams(-2, k.dp(PILL), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        body.addView(room, k.lp(0, -1, 1f, l = 8))
        room.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (l != ol || t != ot || r != or || b != ob) room.post { aim(false) } }
        open(0)
        start()
    }

    /** The car in the room left, over the pill. */
    private fun aim(animate: Boolean) {
        if (room.width <= 0 || stage.height <= 0) return
        val at = IntArray(2).also(room::getLocationInWindow); val here = IntArray(2).also(stage::getLocationInWindow)
        val left = at[0] - here[0]; val bottom = at[1] - here[1] + room.height - k.dp(PILL)
        stage.place(left, room.width, stage.height - bottom, animate)
    }

    // ── Following the car ──

    private fun start() {
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                shown = true
                showGauges()
                launch { ChargeLog.live.collect { keeper.render(CarBridge.state.value, it) } }
                launch { ClimateHold.status.collect { keeper.keeper(it); follow() } }
                launch { ChargeLimit.known.collect { keeper.render(CarBridge.state.value) } }
                launch(Dispatchers.IO) { ChargeLimit.follow(a) }
                launch { MediaHub.now.collect { media.render(it) } }
                // The minutes left of keep-climate
                launch { while (true) { delay(20_000); keeper.keeper(ClimateHold.status.value) } }
                launch { while (true) { power(); delay(POWER_MS) } }
                try { awaitCancellation() } finally { shown = false; showGauges() }
            }
        }
    }

    private class Reading(val gun: Boolean?, val ready: Boolean?, val kw: Float?)

    /** The charge gun's lock, the car ready to drive, and the power the floor shows. */
    private suspend fun power() {
        val r = withContext(Dispatchers.IO) { read() }
        ready.visibility = if (r.ready == true) View.VISIBLE else View.GONE
        val s = CarBridge.state.value
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        gun(r.gun.takeIf { plugged })
        // A charge is not the car regenerating
        val power = if (r.kw == null || plugged) 0f else r.kw / if (r.kw > 0) DriftGaugeMath.PowerScale.of(prefs).maxDrawKw else REGEN_KW
        val warm = s.driverTemp?.takeIf { s.hvacOn == true }?.let { it >= WARM_C }
        stage.car3d.studio(power, (TrueSocStore.shownPercent(s) ?: 0) / 100f, warm)
    }

    private fun read(): Reading {
        if (BuildConfig.MOCK) return Reading(true, true, null)
        fun <T> tried(read: () -> T): T? = try { read() } catch (_: Exception) { null }
        val volts = tried { CarProps.getFloat(CarProps.BMS_PACK_VOL) }?.takeIf { it in 100f..900f }
        val amps = tried { CarProps.getFloat(CarProps.BMS_PACK_CRNT) }?.takeIf { it.isFinite() }
        return Reading(tried { CarBridge.chargeLockLocked() }, tried { ReadyState.ready() }, if (volts != null && amps != null) volts * amps / 1000f else null)
    }

    /** [locked] the charge gun's lock; null: nothing plugged in, or not read. */
    internal fun gun(locked: Boolean?) = when (locked) {
        null -> plug.set(R.drawable.ic_sc_charge_lock, R.string.hero_plug, enabled = false) {}
        true -> plug.set(R.drawable.ic_sc_charge_lock, R.string.hero_plug_locked, R.string.hero_plug_ask) { CarBridge.setChargeLock(false) }
        false -> plug.set(R.drawable.ic_sc_charge_lock_open, R.string.hero_plug_unlocked) { CarBridge.setChargeLock(true) }
    }

    private var gear: Int? = null

    fun openings(rawGear: Int?, positions: List<Float?>, lockNow: Boolean?, available: Boolean) {
        gear = rawGear
        gears.forEachIndexed { i, g -> g.alpha = if (rawGear == i + 1) 1f else .35f }
        // The car's own answer: its indicators twice, once its lock has really changed
        if (lockNow != null && locked != null && lockNow != locked) stage.car3d.flashHazard(2)
        locked = lockNow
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

    fun render(s: VehicleState) {
        car = s
        keeper.render(s)
        gauges?.render(s)
        battery.text = listOfNotNull(TrueSocStore.shownPercent(s)?.let { "$it %" }, s.rangeKm?.let { Units.distText(a, it.toFloat()) }).joinToString("  ·  ")
        odometer.second.text = s.odometerKm?.let { String.format(Locale.getDefault(), "%,d %s", Math.round(Units.dist(a, it.toFloat())), Units.distUnit(a)) } ?: "—"
        outside.second.text = s.outsideTemp?.let { "${Math.round(it)} °C" } ?: "—"
        follow()
    }

    /** Plugged in or keeping the climate, the car shows its charge port and the card its page; driving off, the front again. */
    private fun follow() {
        // Not before the gear is read: the first reading says where the page opens
        val g = gear ?: return
        val phase = ClimateHold.status.value.phase
        val keeping = phase == ClimateHold.Phase.ARMED || phase == ClimateHold.Phase.WAITING || phase == ClimateHold.Phase.ON
        val plugged = VehicleState.isPlugged(car.chargeStatus)
        if (!controller.update(g, car.speedKmh, plugged, keeping)) return
        stage.face(controller.side)
        if (controller.side == HeroSide.KEEPER) openPage(if (keeping) R.string.hero_keeper else R.string.hero_charge)
        else openPage(if (gauges != null) R.string.sg_gauges else R.string.hero_media)
    }

    // ── The gauges' settings, over the page ──

    override fun preview(on: Boolean, flicked: () -> Unit) {
        val g = gauges ?: return
        g.demo = on; g.flicked = flicked
        if (on) openPage(R.string.sg_gauges) else g.refreshOptions()
    }

    override fun refreshGauges() { gauges?.refreshOptions() }

    internal companion object {
        const val CARD_W = 440
        const val CARD_H = 480
        private const val PILL = 52
        private const val ASK_MS = 3_000L
        private const val POWER_MS = 500L
        /** Full width of the regeneration's stream, kW. */
        private const val REGEN_KW = 60f
        private const val WARM_C = 22f
        /** How far a window is let down to vent. */
        private const val VENT = .12f
        private const val ORIGIN = "vehicle page"
    }
}
