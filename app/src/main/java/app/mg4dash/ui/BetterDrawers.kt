package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.database.ContentObserver
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.mg4dash.BuildConfig
import app.mg4dash.R
import app.mg4dash.apps.AppsActivity
import app.mg4dash.brightness.SmartBrightness
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarWindows
import app.mg4dash.car.CruiseMode
import app.mg4dash.car.DriveSettings
import app.mg4dash.car.OnePedalConfig
import app.mg4dash.car.ReadyState
import app.mg4dash.car.VehicleState
import app.mg4dash.cards.CardPlace
import app.mg4dash.chrono.ChronoCard
import app.mg4dash.chrono.ChronoWindow
import app.mg4dash.climate.ClimateHold
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.energy.ChargeSpeed
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.SoundActivity
import app.mg4dash.pages.TripsActivity
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.showroom.TyreStatus
import app.mg4dash.system.AidSwitch
import app.mg4dash.system.BrightnessMemory
import app.mg4dash.system.Camera360
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.system.Units
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** What the drawers ask of the launcher around them. */
internal interface BetterHost {
    fun toggleDoors()
    /** The car switched off; refused unless a fresh reading says P and standing still. */
    fun powerOff()
    fun style()
    /** The cabin glowing warm (true) or cool (false), or as it is (null). */
    fun cabin(warm: Boolean?)
    /** What is looked at has changed: the pins on the car follow. */
    fun looked()
    fun close()
}

private fun panel(a: AppCompatActivity, k: Kit) = k.column().apply {
    background = Better.shape(a, Better.CARD, 24)
    setPadding(k.dp(18), k.dp(16), k.dp(18), k.dp(16))
    // Touches between its buttons do not go through to the car
    isClickable = true
}

private fun heading(a: AppCompatActivity, k: Kit, title: Int, link: Int? = null, act: () -> Unit = {}) = k.row().apply {
    gravity = Gravity.CENTER_VERTICAL
    addView(Better.text(a, a.getString(title), 24f, medium = true), k.lp(0, -2, 1f))
    if (link != null) addView(Better.text(a, a.getString(link) + "  ›", 18f, Better.SUB).apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true
        setPadding(k.dp(12), 0, 0, 0)
        setOnClickListener { act() }
    }, k.lp(-2, k.dp(44)))
}

private fun small(a: AppCompatActivity, words: Int) = Better.text(a, a.getString(words), 16f, Better.SUB)

/** The car's own drawer: driving, the tyres, the chrono. */
internal class DriveDrawer(private val a: AppCompatActivity, private val host: BetterHost) {
    private val k = Kit(a)
    private var car = VehicleState()
    var tab = 0
        private set
    private var shown = false

    // ── Brightness ──

    private val percent = Better.text(a, "", 20f, medium = true).apply { gravity = Gravity.END }
    private var lastWrite = 0L
    private val slider = BetterSlider(a) { v, final -> brightness(v, final) }
    private val auto = BetterTile(a, 0, a.getString(R.string.chip_auto)) {
        if (SmartBrightness.enabled(a)) SmartBrightness.refresh(a)
        else {
            val on = read(MODE, 0) == 1
            try { Settings.System.putInt(a.contentResolver, MODE, if (on) 0 else 1) } catch (e: Exception) { Log.w(TAG, "brightness mode: ${e.message}") }
            BrightnessMemory.chosen(a)
        }
        paintBrightness()
    }
    private val watch = object : ContentObserver(Handler(Looper.getMainLooper())) { override fun onChange(self: Boolean) = paintBrightness() }

    private fun read(key: String, or: Int) = try { Settings.System.getInt(a.contentResolver, key) } catch (_: Exception) { or }

    private fun brightness(v: Float, final: Boolean) {
        val value = Math.round(v * 255).coerceIn(1, 255)
        percent.text = "${Math.round(v * 100)} %"
        val now = SystemClock.uptimeMillis()
        if (!final && now - lastWrite < 60) return
        lastWrite = now
        try {
            if (read(MODE, 0) != 0) Settings.System.putInt(a.contentResolver, MODE, 0)
            Settings.System.putInt(a.contentResolver, LEVEL, value)
        } catch (e: Exception) { Log.w(TAG, "brightness: ${e.message}") }
        SmartBrightness.userSet(a, value, final)
        if (final) BrightnessMemory.chosen(a)
    }

    private fun paintBrightness() {
        if (!slider.held) {
            slider.value = read(LEVEL, 128) / 255f
            percent.text = "${Math.round(slider.value * 100)} %"
        }
        auto.paint(SmartBrightness.enabled(a) || read(MODE, 0) == 1)
    }

    // ── Driving ──

    private val modes = listOf(6 to R.string.dm_snow, 2 to R.string.dm_eco, 3 to R.string.dm_normal, 4 to R.string.dm_sport, 7 to R.string.dm_custom)
    internal val mode = BetterChoice(a, modes.map { (code, name) ->
        when (code) { 6 -> R.drawable.ic_snow; 2 -> R.drawable.ic_sc_mode_eco; 3 -> R.drawable.ic_sc_mode_normal; 4 -> R.drawable.ic_sc_mode_sport; else -> R.drawable.ic_sc_mode } to a.getString(name)
    }) { CarBridge.setDriveMode(modes[it].first) }
    internal val regen = BetterChoice(a, listOf(
        R.drawable.ic_sc_regen_0 to a.getString(R.string.better_low), R.drawable.ic_sc_regen_1 to a.getString(R.string.better_med),
        R.drawable.ic_sc_regen_2 to a.getString(R.string.better_high), R.drawable.ic_sc_regen_3 to a.getString(R.string.hero_auto),
        R.drawable.ic_sc_one_pedal to a.getString(R.string.better_one_pedal))) { if (it == 4) CarBridge.toggleOnePedal() else CarBridge.setRegenLevel(it) }

    private val lane = tile(R.drawable.ic_sc_lane, R.string.better_lane) {
        val aid = AidSwitch.Aid.LANE
        aid.next(car)?.let { AidSwitch.set(a, aid, it, say = false) }
    }
    private val aeb = tile(R.drawable.ic_sc_adas, R.string.better_aeb) {
        val now = when { car.fcwState == 1 -> 0; car.fcwBrakeMode == 2 -> 2; car.fcwState == 2 -> 1; else -> 0 }
        CarBridge.setFcw((now + 1) % 3)
    }
    private var locked: Boolean? = null
    private val lockAsk = AskTwice { paintLock() }
    internal val lock: BetterTile = tile(R.drawable.ic_sc_doors, R.string.better_lock) { lockAsk.tap(ask = locked == true) { host.toggleDoors() } }
    private val paint = tile(R.drawable.ic_car, R.string.better_paint) { host.style() }

    // Greyed once the car is known to be out of P or moving; [BetterHost.powerOff] reads both again
    private val offAsk = AskTwice { paintOff() }
    private var gear: Int? = null
    internal val off: BetterTile = tile(R.drawable.ic_sc_power, R.string.better_car_off) { offAsk.tap(ask = true) { host.powerOff() } }

    private fun paintOff() {
        off.paint(false, a.getString(if (offAsk.asked) R.string.better_car_off_ask else R.string.better_car_off), asking = offAsk.asked)
        off.enabled(!driving())
    }
    private fun driving() = gear.let { it != null && it != ReadyState.GEAR_PARK } || (car.speedKmh ?: 0f) > 1f
    private fun parking() { if (driving()) offAsk.drop(); paintOff() }

    fun gear(now: Int?) { gear = now; parking() }

    private fun tile(icon: Int, name: Int, act: () -> Unit) = BetterTile(a, icon, a.getString(name), wide = true, onClick = act)

    private fun paintLock() {
        val (name, icon) = when (locked) {
            true -> R.string.hero_locked to R.drawable.ic_sc_doors
            false -> R.string.hero_unlocked to R.drawable.ic_sc_doors_open
            null -> R.string.better_lock to R.drawable.ic_sc_doors
        }
        if (lockAsk.asked) lock.paint(false, a.getString(R.string.hero_unlock_ask), icon, asking = true)
        else lock.paint(locked == true, a.getString(name), icon)
    }

    fun locked(now: Boolean?) { if (now != locked) { locked = now; lockAsk.drop() }; paintLock() }

    private fun two(l: BetterTile, r: BetterTile) = k.row().apply { addView(l.view, k.lp(0, -1, 1f)); addView(r.view, k.lp(0, -1, 1f, l = 8)) }

    private val drive = k.column().apply {
        addView(k.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Better.icon(a, R.drawable.ic_sun), k.lp(k.dp(28), k.dp(28)))
            addView(slider.apply { contentDescription = a.getString(R.string.better_brightness) }, k.lp(0, k.dp(44), 1f, l = 12))
            addView(percent, k.lp(k.dp(70), -2))
            addView(auto.view, k.lp(k.dp(74), k.dp(44), l = 10))
        }, k.lp(-1, k.dp(44)))
        addView(small(a, R.string.better_mode), k.lp(-1, -2, t = 10))
        addView(mode.view, k.lp(-1, 0, 1.2f, t = 6))
        addView(small(a, R.string.better_regen), k.lp(-1, -2, t = 10))
        addView(regen.view, k.lp(-1, 0, 1.2f, t = 6))
        addView(two(lane, lock), k.lp(-1, 0, 1f, t = 12))
        addView(two(aeb, paint), k.lp(-1, 0, 1f, t = 8))
        addView(k.row().apply {
            addView(off.view, k.lp(0, -1, 1f))
            addView(Better.text(a, a.getString(R.string.better_more_aids) + "  ›", 17f, Better.SUB).apply {
                gravity = Gravity.CENTER; isClickable = true; isFocusable = true
                setOnClickListener { more() }
            }, k.lp(0, -1, 1f, l = 8))
        }, k.lp(-1, k.dp(52), t = 8))
    }

    /** What the drawer has no room for, only what this car gives. */
    internal fun more() {
        val paints = mutableListOf<() -> Unit>()
        val list = object : LinearLayout(a) {
            private val again = object : Runnable { override fun run() { car = CarBridge.state.value; paints.forEach { it() }; postDelayed(this, 700) } }
            override fun onAttachedToWindow() { super.onAttachedToWindow(); again.run() }
            override fun onDetachedFromWindow() { removeCallbacks(again); super.onDetachedFromWindow() }
        }.apply { orientation = LinearLayout.VERTICAL }
        fun line(name: Int, value: () -> String, act: () -> Unit) {
            val said = k.text(value(), 22f, R.color.accent_action).apply { gravity = Gravity.END }
            paints += { said.text = value() }
            list.addView(k.row().apply {
                background = HeroGlass.tile(a, false); gravity = Gravity.CENTER_VERTICAL
                setPadding(k.dp(20), 0, k.dp(20), 0); isClickable = true; isFocusable = true
                addView(k.text(a.getString(name), 22f), k.lp(0, -2, 1f, r = 12)); addView(said, k.lp(-2, -2))
                setOnClickListener { car = CarBridge.state.value; act() }
            }, k.lp(-1, k.dp(64), t = 8))
        }
        val s = CarBridge.state.value
        if (s.cruiseMode != null) line(R.string.vh_cruise, { CruiseMode.label(car.cruiseMode) }) {
            car.cruiseMode?.let { AidSwitch.set(a, AidSwitch.Aid.CRUISE, CruiseMode.next(it), say = false) }
        }
        line(R.string.vh_tsr, { VehicleState.onOff(car.tsr) }) { car.tsr?.let { CarBridge.setTsr(it != 1) } }
        line(R.string.vh_udw, { VehicleState.onOff(car.udw) }) { car.udw?.let { CarBridge.setUdw(it != 1) } }
        // Both follow the drive mode, but in Custom
        fun custom(act: () -> Unit) { if (car.driveMode == 7) act() else Toasts.show(a, a.getString(R.string.sr_custom_only)) }
        if (s.steeringMode != null) line(R.string.vh_steering, { VehicleState.steeringLabel(car.steeringMode) }) {
            custom { CarBridge.setSteering((when (car.steeringMode) { 1 -> 0; 2 -> 1; 3 -> 2; else -> 1 } + 1) % 3) }
        }
        if (s.brakePedalMode != null) line(R.string.vh_brake, { VehicleState.pedalLabel(car.brakePedalMode) }) {
            custom { CarBridge.setBrakePedal((when (car.brakePedalMode) { 1 -> 0; 0 -> 1; 2 -> 2; else -> 1 } + 1) % 3) }
        }
        if (s.enduranceMode != null) line(R.string.vh_endurance, { VehicleState.onOff(car.enduranceMode) }) {
            if (DriveSettings.enduranceSettable) CarBridge.setEndurance(car.enduranceMode != 1)
        }
        Windows.show(a, a.getString(R.string.better_more_aids), list, widthDp = 760)
    }

    // ── Tyres ──

    private val pressures = List(4) { Better.text(a, "—", 40f, medium = true) }
    private val temperatures = List(4) { Better.text(a, "", 19f, Better.SUB) }
    private val tyres = k.column().apply {
        val names = listOf(R.string.vh_tire_fl, R.string.vh_tire_fr, R.string.vh_tire_rl, R.string.vh_tire_rr)
        for (axle in 0..1) addView(k.row().apply {
            for (side in 0..1) {
                val i = axle * 2 + side
                addView(k.column().apply {
                    background = Better.shape(a, Better.TILE, 14)
                    setPadding(k.dp(18), k.dp(10), k.dp(14), k.dp(10)); gravity = Gravity.CENTER_VERTICAL
                    addView(Better.text(a, a.getString(names[i]), 18f, Better.SUB)); addView(pressures[i], k.lp(-1, -2, t = 12)); addView(temperatures[i], k.lp(-1, -2, t = 10))
                }, k.lp(0, -1, 1f, l = side * 10))
            }
        }, k.lp(-1, 0, 1f, t = axle * 10))
    }

    fun tyre(i: Int, pressure: String, temp: Int?, condition: TyreStatus) {
        val color = TyreStatus.color(condition, false, Better.TEXT, k.color(R.color.accent_danger))
        pressures[i].text = pressure; pressures[i].setTextColor(color)
        temperatures[i].text = condition.label?.let { a.getString(it) } ?: temp?.let { "$it °C" } ?: ""
    }

    // ── Chrono ──

    internal val chrono: ChronoCard = ChronoCard(a).apply {
        place(CardPlace(HomeSlots.Size.TALL))
        setOnLongClickListener {
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            Windows.show(a, a.getString(R.string.wc_chrono), ChronoWindow(a).view(), widthDp = 1760)
            true
        }
    }

    private val pages = listOf<View>(drive, tyres, chrono)
    internal val tabs = BetterChoice(a, listOf(R.string.hero_drive, R.string.hero_tyres_only, R.string.hero_chrono).map { 0 to a.getString(it) }, sp = 19f) { open(it) }
    val view = panel(a, k).apply {
        addView(tabs.view, k.lp(-1, k.dp(46)))
        addView(FrameLayout(a).apply { pages.forEach { addView(it, FrameLayout.LayoutParams(-1, -1)) } }, k.lp(-1, 0, 1f, t = 12))
    }

    init { open(0) }

    fun open(i: Int) {
        tab = i; tabs.chosen = i
        offAsk.drop()
        // INVISIBLE: each keeps its size, nothing is laid out again
        pages.forEachIndexed { n, v -> v.visibility = if (n == i) View.VISIBLE else View.INVISIBLE }
        chrono.shown(shown && i == 2)
        host.looked()
    }

    fun shown(on: Boolean) {
        if (on == shown) return
        shown = on
        chrono.shown(on && tab == 2)
        val cr = a.contentResolver
        if (on) {
            cr.registerContentObserver(Settings.System.getUriFor(MODE), false, watch); cr.registerContentObserver(Settings.System.getUriFor(LEVEL), false, watch)
            paintBrightness()
        } else { cr.unregisterContentObserver(watch); lockAsk.drop(); offAsk.drop() }
    }

    fun render(s: VehicleState) {
        car = s
        mode.chosen = modes.indexOfFirst { it.first == s.driveMode }
        regen.chosen = if (s.onePedal == 1 || s.regenLevel == 6) 4 else s.regenLevel?.takeIf { it in 0..3 } ?: -1
        regen.tiles[4].view.visibility = if (OnePedalConfig.offered()) View.VISIBLE else View.GONE
        lane.paint(s.lasMode != null && s.lasMode != 1, a.getString(R.string.better_lane) + "\n" + VehicleState.lasLabel(s.lasMode))
        aeb.paint(s.fcwState == 2, a.getString(R.string.better_aeb) + "\n" + VehicleState.aebLabel(s.fcwState, s.fcwBrakeMode))
        parking()
    }

    private companion object { const val TAG = "BetterDrive"; const val MODE = "screen_brightness_mode"; const val LEVEL = "screen_brightness" }
}

/** The apps and the car's buttons chosen by the driver, the 360 camera first; a long press takes one out. */
internal class AppsGridPopup(private val a: AppCompatActivity, private val host: BetterHost) {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    private val grid = k.column()
    private val scroll = ScrollView(a).apply { overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = true; addView(grid) }
    val view = panel(a, k).apply {
        addView(heading(a, k, R.string.better_apps), k.lp(-1, k.dp(36)))
        addView(scroll, k.lp(-1, 0, 1f, t = 8))
        addView(BetterTile(a, R.drawable.ic_apps, a.getString(R.string.better_all_apps), wide = true) {
            host.close(); a.startActivity(Intent(a, AppsActivity::class.java))
        }.view, k.lp(-1, k.dp(56), t = 10))
    }
    internal val buttons = LinkedHashMap<CarButton, Held>()
    private var car = CarBridge.state.value
    private var gear: Int? = null
    private var locked: Boolean? = null
    private var open = false

    // Last: the buttons kept are painted from what is above
    init { refresh() }

    /** The kept lines: an app's component or a car button's name. */
    private fun lines(): List<String> = (prefs.raw.getString(KEY, null) ?: "").split('\n').filter { CarButton.of(it) != null || ComponentName.unflattenFromString(it) != null }
    private fun keep(l: List<String>) { prefs.raw.edit().putString(KEY, l.joinToString("\n")).apply(); refresh() }
    internal fun add(b: CarButton) { if (CarButton.line(b) !in lines()) keep(lines() + CarButton.line(b)) }

    private fun remove(line: String, name: String) = View.OnLongClickListener {
        Windows.confirm(a, a.getString(R.string.better_remove, name), null, a.getString(android.R.string.ok)) { keep(lines() - line) }
        true
    }

    fun refresh() {
        grid.removeAllViews()
        buttons.values.forEach { it.drop() }; buttons.clear()
        val cells = mutableListOf<View>()
        val camera = Camera360.installed(a)
        if (camera != null || BuildConfig.MOCK) cells += cell(a.getDrawable(R.drawable.ic_radar_zone), a.getString(R.string.better_360), tinted = true) {
            host.close(); camera?.let { Camera360.open(a, it) }
        }
        for (line in lines().take(SIZE - cells.size)) {
            val b = CarButton.of(line)
            if (b != null) {
                val held = Held(b).also { buttons[b] = it }
                cells += held.tile.view.apply { setOnLongClickListener(remove(line, a.getString(b.title))) }
            } else {
                val cn = ComponentName.unflattenFromString(line) ?: continue
                val name = Shortcuts.appLabel(a, cn)
                cells += cell(Shortcuts.appIcon(a, cn) ?: a.getDrawable(R.drawable.ic_app), name) { host.close(); Shortcuts.launch(a, cn) }.apply { setOnLongClickListener(remove(line, name)) }
            }
        }
        if (cells.size < SIZE) cells += cell(a.getDrawable(R.drawable.ic_plus), a.getString(R.string.better_add), tinted = true) { choose() }
        // Past three rows the next one shows its top: there is more under it
        val high = if (cells.size > 9) 104 else 116
        cells.chunked(3).forEachIndexed { r, row ->
            grid.addView(k.row().apply { for (c in 0..2) addView(row.getOrNull(c) ?: View(a), k.lp(0, -1, 1f, l = if (c > 0) 10 else 0)) }, k.lp(-1, k.dp(high), t = if (r > 0) 10 else 0))
        }
        paint()
    }

    private fun cell(icon: Drawable?, name: String, tinted: Boolean = false, act: () -> Unit) = k.column().apply {
        gravity = Gravity.CENTER; isClickable = true; isFocusable = true; contentDescription = name
        background = Better.shape(a, Better.TILE, 16)
        addView(ImageView(a).apply { setImageDrawable(icon); if (tinted) setColorFilter(Better.TEXT) }, k.lp(k.dp(40), k.dp(40)))
        addView(Better.text(a, name, 16f).apply { gravity = Gravity.CENTER; maxLines = 2 }, k.lp(-1, -2, t = 8, l = 4, r = 4))
        setOnClickListener { act() }
    }

    // ── Adding ──

    private fun choose() {
        val kinds = listOf(null to R.string.better_add_app, CarButton.Kind.SWITCH to R.string.better_add_switch, CarButton.Kind.STEPS to R.string.better_add_steps, CarButton.Kind.ACTION to R.string.better_add_action)
        val icons = listOf(R.drawable.ic_apps, R.drawable.ic_power, R.drawable.ic_seat_heat_2, R.drawable.ic_bolt)
        val tint = Themes.color(a, R.color.text_value)
        Windows.pick(a, a.getString(R.string.better_add), kinds.map { a.getString(it.second) }, icons.map { a.getDrawable(it) }, iconTint = icons.map { tint }) { i ->
            val kind = kinds[i].first
            if (kind != null) pick(kind)
            else Shortcuts.pickApp(a, a.getString(R.string.better_add_app)) { cn -> cn?.flattenToString()?.let { if (it !in lines()) keep(lines() + it) } }
        }
    }

    /** Only what this car answers for, and not there yet. */
    private fun pick(kind: CarButton.Kind) {
        a.lifecycleScope.launch {
            val there = buttons.keys.toSet()
            val offered = withContext(Dispatchers.IO) { CarButton.values().filter { it.kind == kind && it !in there && it.offered(a) } }
            if (a.isFinishing || a.isDestroyed) return@launch
            if (offered.isEmpty()) { Toasts.show(a, a.getString(R.string.better_none_left)); return@launch }
            val tint = Themes.color(a, R.color.text_value)
            Windows.pick(a, a.getString(when (kind) { CarButton.Kind.SWITCH -> R.string.better_add_switch; CarButton.Kind.STEPS -> R.string.better_add_steps; CarButton.Kind.ACTION -> R.string.better_add_action }),
                offered.map { b -> a.getString(b.title) + (b.about?.let { " · " + a.getString(it) } ?: "") }, offered.map { a.getDrawable(it.icon) }, iconTint = offered.map { tint }) { add(offered[it]) }
        }
    }

    // ── The car's buttons ──

    /** What the buttons with a tile show. Off the main thread. */
    fun read(): Map<CarButton, ShortcutTiles.Shown> = buttons.keys.toList().mapNotNull { b -> b.tile?.let { b to Shortcuts.readTile(a, it) } }.toMap()
    fun show(read: Map<CarButton, ShortcutTiles.Shown>) { for ((b, s) in read) buttons[b]?.shown(ShortcutTiles.shown(b.tile!!, s)) }
    fun render(s: VehicleState) { car = s; CabinRush.ended(s); paint() }
    fun openings(gear: Int?, locked: Boolean?, open: Boolean) {
        if (gear != this.gear || locked != this.locked || open != this.open) { this.gear = gear; this.locked = locked; this.open = open; buttons.values.forEach { it.drop() } }
        paint()
    }
    fun shown(on: Boolean) { if (!on) buttons.values.forEach { it.drop() } }
    private fun paint() = buttons.values.forEach { it.paint() }
    private fun driving() = gear.let { it != null && it != ReadyState.GEAR_PARK } || (car.speedKmh ?: 0f) > 1f

    /** One of them in the drawer: its button, what the car last said, and its question. */
    internal inner class Held(private val b: CarButton) {
        private val ask = AskTwice { paint() }
        private var said: ShortcutTiles.Shown? = null
        private var done = 0L
        val tile: BetterTile = BetterTile(a, b.icon, a.getString(b.title), active = if (b == CarButton.HEAT) 0xFFC94F3D.toInt() else Better.BLUE, iconDp = 36, lines = 3) { touched() }

        fun drop() = ask.drop()
        fun shown(s: ShortcutTiles.Shown) {
            // The question was about the other state
            if (s.inverted != said?.inverted) ask.drop()
            said = s; paint()
        }

        /** What a first touch asks; null: it acts at once. As the other drawers: unlocking, opening and turning off ask. */
        private fun question(): Int? = when (b) {
            CarButton.CAR_OFF -> R.string.better_car_off_ask
            CarButton.DOORS -> R.string.hero_unlock_ask.takeIf { locked == true }
            CarButton.PLUG -> R.string.hero_plug_ask.takeIf { said?.inverted == true }
            CarButton.VENT -> R.string.hero_vent_ask.takeIf { !open && !CarWindows.moving }
            CarButton.ESP -> R.string.better_car_off_ask.takeIf { said?.inverted == false }
            else -> null
        }

        private fun usable(): Boolean = when (b) {
            CarButton.CAR_OFF -> !driving()
            CarButton.CHARGE -> VehicleState.isPlugged(car.chargeStatus) && !VehicleState.isDischargeMode(car.chargeStatus)
            CarButton.V2L -> VehicleState.isDischarging(car) || VehicleState.isDischargeMode(car.chargeStatus)
            else -> b.tile == null || said?.available != false
        }

        private fun touched() {
            if (!usable()) {
                Toasts.show(a, a.getString(when (b) { CarButton.CAR_OFF -> R.string.power_off_driving; CarButton.CHARGE -> R.string.better_not_plugged; CarButton.V2L -> R.string.better_no_v2l; else -> R.string.better_no_answer }))
                return
            }
            ask.tap(ask = question() != null) { act(); paint() }
        }

        private fun act() {
            val scope = a.lifecycleScope
            if (b.tile != null) { ShortcutsPanel.touch(a, b.tile, said) { said = it; paint() }; return }
            when (b) {
                CarButton.AC -> CarBridge.toggleAc()
                CarButton.FRONT_DEFROST -> CarBridge.toggleDefrostFront()
                CarButton.AIR -> CarBridge.toggleRecirc()
                CarButton.DOORS -> host.toggleDoors()
                CarButton.LOCK -> if (locked != true) host.toggleDoors()
                CarButton.CLOSE_UP -> { flash(); CarWindows.all(false, ORIGIN); if (locked != true) host.toggleDoors() }
                CarButton.VENT -> if (CarWindows.moving) CarWindows.stopAll(ORIGIN) else if (open) CarWindows.all(false, ORIGIN) else CarWindows.moveTo(List(4) { KeeperDrawer.VENT }, ORIGIN)
                CarButton.SHUT -> if (CarWindows.moving) CarWindows.stopAll(ORIGIN) else { flash(); CarWindows.all(false, ORIGIN) }
                CarButton.CHARGE -> if (VehicleState.isChargingActive(car)) CarBridge.stopCharge() else CarBridge.startCharge()
                CarButton.CAR_OFF -> host.powerOff()
                CarButton.ANDROID -> CarButton.androidSettings(a)?.let { host.close(); a.startActivity(it) }
                CarButton.COOL -> CabinRush.toggle(scope, 2)
                CarButton.HEAT -> CabinRush.toggle(scope, 1)
                CarButton.CLEAR -> CarRoutines.clear(scope, !CarRoutines.clear(car))
                CarButton.COSY -> CarRoutines.cosy(a, scope, !CarRoutines.cosy(a, car))
                CarButton.RANGE -> CarRoutines.range(scope)
                CarButton.COMFORT_OFF -> { flash(); CarRoutines.comfortOff(a, scope) }
                CarButton.KEEP -> if (keeping()) ClimateHold.stop("apps drawer") else { ClimateHold.start(a, KEEP_MIN, Prefs(a).climateHoldLockSec); ClimateHold.show(a) }
                CarButton.SCREEN_OFF -> ShortcutTiles.act(a, ShortcutTiles.Tile.SCREEN, null)
                else -> {}
            }
            this@AppsGridPopup.paint()
        }

        /** Nothing to read back: lit a moment, as an answer to the touch. */
        private fun flash() { done = SystemClock.elapsedRealtime() + FLASH_MS; tile.view.postDelayed({ paint() }, FLASH_MS + 50) }
        private fun keeping() = ClimateHold.status.value.let { it.phase != ClimateHold.Phase.IDLE && !it.finished }

        fun paint() {
            val name = a.getString(b.title); val s = said
            var on = SystemClock.elapsedRealtime() < done; var words = name; var icon = b.icon
            if (b.tile != null) {
                on = ShortcutTiles.lit(b.tile, s); icon = ShortcutTiles.icon(b.tile, s)
                if (b.kind == CarButton.Kind.STEPS && s?.available == true && s.state.isNotEmpty()) words = "$name\n${s.state}"
                if (b == CarButton.PLUG && s?.available == true) words = a.getString(if (s.inverted) R.string.hero_plug_locked else R.string.hero_plug_unlocked)
            } else when (b) {
                CarButton.AC -> on = car.acOn == true && car.hvacOn == true
                CarButton.FRONT_DEFROST -> on = car.defrostFront == true
                CarButton.AIR -> {
                    icon = if (car.recirc == 0) R.drawable.ic_air_recirc else R.drawable.ic_air_outside
                    car.recirc?.let { words = name + "\n" + a.getString(when (it) { 0 -> R.string.hero_intake_inner; 1 -> R.string.hero_intake_fresh; else -> R.string.hero_intake_auto }) }
                }
                CarButton.DOORS -> { on = locked == true; locked?.let { words = a.getString(if (it) R.string.hero_locked else R.string.hero_unlocked) }; if (locked == false) icon = R.drawable.ic_sc_doors_open }
                CarButton.LOCK -> on = locked == true
                CarButton.VENT -> { on = open; words = a.getString(if (CarWindows.moving) R.string.hero_windows_stop else if (open) R.string.hero_windows_open else b.title) }
                CarButton.SHUT -> if (CarWindows.moving) words = a.getString(R.string.hero_windows_stop)
                CarButton.CHARGE -> { on = VehicleState.isChargingActive(car); words = a.getString(if (on) R.string.better_stop_charge else R.string.better_start_charge) }
                CarButton.COOL -> on = CabinRush.most == 2
                CarButton.HEAT -> on = CabinRush.most == 1
                CarButton.CLEAR -> on = CarRoutines.clear(car)
                CarButton.COSY -> on = CarRoutines.cosy(a, car)
                CarButton.RANGE -> on = CarRoutines.range(car)
                CarButton.KEEP -> on = keeping()
                else -> {}
            }
            if (ask.asked) question()?.let { words = a.getString(it); on = false }
            tile.paint(on, words, icon, asking = ask.asked)
            // Still touched and held when greyed: it says why, and can be taken out
            tile.view.alpha = if (usable()) 1f else .4f
        }
    }

    private companion object { const val KEY = "better_apps"; const val SIZE = 24; const val ORIGIN = "apps drawer"; const val FLASH_MS = 1_200L; const val KEEP_MIN = 60 }
}

/** The battery and the charge, beside the see-through car. */
internal class EnergyDrawer(private val a: AppCompatActivity, private val host: BetterHost) {
    private val k = Kit(a)
    private var car = VehicleState()
    private var gunLocked: Boolean? = null
    private var gunSeen = false
    /** Just asked for here: shown until the car had the time to follow. */
    private var current: Int? = null
    private var reserve: Int? = null
    internal var heating = false
        private set
    private var askedAt = -HOLD_MS

    private val soc = Better.text(a, "—", 44f, medium = true)
    private val range = Better.text(a, "", 20f, Better.SUB)
    /** While charging: the power, the range gained a minute and the time left; under it, what the mains give. */
    internal val power = Better.text(a, "", POWER_SP, medium = true).apply { gravity = Gravity.END }
    internal val status = Better.text(a, "", 17f, Better.SUB).apply { gravity = Gravity.END }
    /** The battery's power, negative when it is being filled, and the mains' voltage and current (AC charge only). */
    private var kw: Float? = null
    private var acVolt: Float? = null
    private var acAmp: Float? = null

    private val amps = BetterChoice(a, listOf("6 A", "8 A", "16 A", a.getString(R.string.better_max)).map { 0 to it }, sp = 20f) { i ->
        current = i + 1; send { CarProps.setInt(CarProps.ALTNG_CHRG_CRNT, i + 1, "AC current") }
    }
    private val limits = listOf(80, 90, 100)
    private val limit = BetterChoice(a, limits.map { 0 to "$it %" }, sp = 20f) { ChargeLimit.set(a, limits[it]); paint() }
    internal val charge = BetterTile(a, R.drawable.ic_bolt, a.getString(R.string.better_start_charge), wide = true) {
        if (VehicleState.isChargingActive(car)) CarBridge.stopCharge() else CarBridge.startCharge()
    }
    private val v2l = BetterTile(a, R.drawable.ic_sc_v2l, a.getString(R.string.better_v2l_start), active = 0xFFD97B1E.toInt(), wide = true) {
        if (VehicleState.isDischarging(car)) CarBridge.stopV2L() else CarBridge.startV2L()
    }
    private val plugAsk = AskTwice { paint() }
    internal val plug = BetterTile(a, R.drawable.ic_sc_charge_lock, a.getString(R.string.better_plug_lock)) {
        val l = gunLocked ?: return@BetterTile
        plugAsk.tap(ask = l) { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setChargeLock(!l) } }
    }
    private val schedule = BetterTile(a, R.drawable.ic_calendar, a.getString(R.string.simple_schedule)) {
        val on = scheduled(); reserve = if (on) 2 else 1
        send { CarProps.setInt(CarProps.RESER_CTRL, if (on) 2 else 1, "schedule") }
    }.apply { view.setOnLongClickListener { details(); true } }
    private val heat = BetterTile(a, R.drawable.ic_sc_battery_heat, a.getString(R.string.better_heating), active = 0xFFD97B1E.toInt()) {
        // Written 1 = on, 2 = off, as the SAIC app does; read, 0 is on
        heating = !heating; val on = heating
        send { CarProps.setInt(CarProps.DRVNG_PTC_HEAT, if (on) 1 else 2, "battery heating") }
        host.looked()
    }

    val view = panel(a, k).apply {
        addView(k.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(k.column().apply {
                isClickable = true; isFocusable = true; contentDescription = a.getString(R.string.better_trips)
                setOnClickListener { a.startActivity(Intent(a, TripsActivity::class.java)) }
                addView(soc, k.lp(-2, -2)); addView(range, k.lp(-2, -2, t = 6))
            }, k.lp(0, -2, 1f))
            addView(k.column().apply { gravity = Gravity.END; addView(power, k.lp(-2, -2)); addView(status, k.lp(-2, -2, t = 8)) }, k.lp(-2, -2))
        }, k.lp(-1, k.dp(80)))
        addView(small(a, R.string.better_ac_current), k.lp(-1, -2, t = 8)); addView(amps.view, k.lp(-1, 0, .8f, t = 6))
        addView(small(a, R.string.better_limit_title), k.lp(-1, -2, t = 10)); addView(limit.view, k.lp(-1, 0, .8f, t = 6))
        addView(k.row().apply { addView(charge.view, k.lp(0, -1, 1f)); addView(v2l.view, k.lp(0, -1, 1f, l = 8)) }, k.lp(-1, 0, 1f, t = 12))
        addView(k.row().apply { listOf(plug, schedule, heat).forEachIndexed { i, t -> addView(t.view, k.lp(0, -1, 1f, l = if (i > 0) 8 else 0)) } }, k.lp(-1, 0, 1.35f, t = 8))
        addView(Better.text(a, a.getString(R.string.better_details) + "  ›", 17f, Better.SUB).apply {
            gravity = Gravity.CENTER; isClickable = true; isFocusable = true; setOnClickListener { details() }
        }, k.lp(-1, k.dp(40), t = 4))
        limit.view.visibility = if (ChargeLimit.offered(a)) View.VISIBLE else View.INVISIBLE
    }

    private fun details() = a.startActivity(Intent(a, EnergyActivity::class.java))
    private fun scheduled() = reserve == 1 || reserve == 3
    private fun send(write: () -> Unit) { askedAt = SystemClock.elapsedRealtime(); a.lifecycleScope.launch(Dispatchers.IO) { write() }; paint() }

    class Read(val current: Int?, val heat: Int?, val reserve: Int?, val acVolt: Float? = null, val acAmp: Float? = null)
    /** Off the main thread. */
    fun read(): Read {
        fun of(id: Int) = try { CarProps.getInt(id) } catch (_: Exception) { null }
        fun real(id: Int) = try { CarProps.getFloat(id) } catch (_: Exception) { null }
        try { ChargeSpeed.readCarCons() } catch (_: Exception) {}
        return Read(of(CarProps.ALTNG_CHRG_CRNT), of(CarProps.DRVNG_PTC_HEAT), of(CarProps.RESER_CTRL), real(CarProps.ONBD_CHRG_AC_VOL), real(CarProps.ONBD_CHRG_AC_CRNT))
    }
    fun props(r: Read) {
        acVolt = r.acVolt?.takeIf { it in 80f..450f }; acAmp = r.acAmp?.takeIf { it.isFinite() && it > 0f }; paintPower()
        if (SystemClock.elapsedRealtime() - askedAt < HOLD_MS) return
        r.current?.let { current = it }; r.reserve?.let { reserve = it }
        r.heat?.let { heating = it == 0 }
        paint(); host.looked()
    }

    fun power(kw: Float?, gun: Boolean?) {
        this.kw = kw; paintPower()
        if (gun != gunLocked) { gunLocked = gun; plugAsk.drop(); paint() }
        else if (!gunSeen) { gunSeen = true; paint() }
    }

    private fun paintPower() {
        val s = car; val v = kw ?: 0f
        power.setTextColor(when { v < -.5f -> Better.TEAL; v > .5f -> Better.AMBER; else -> Better.TEXT })
        val label = if (VehicleState.isPlugged(s.chargeStatus)) VehicleState.chargeStatusLabel(s.chargeStatus) else a.getString(R.string.better_not_plugged)
        if (!VehicleState.isCharging(s.chargeStatus) || VehicleState.isDischarging(s)) {
            power.textSize = POWER_SP; power.text = String.format(Locale.getDefault(), "%+.1f kW", v); status.text = label
            return
        }
        val filled = (-v).coerceAtLeast(0f)
        val words = listOfNotNull(ChargeText.kw(filled) + " kW", ChargeSpeed.format(a, filled, s)?.let { "+$it" },
            s.chargeRemainMin?.takeIf { it in 1..2000 }?.let { ChargeText.minutes(a, it.toLong()) }).joinToString(" · ")
        power.textSize = LIVE_SP
        val wide = power.paint.measureText(words)
        if (wide > k.dp(LIVE_W)) power.textSize = LIVE_SP * k.dp(LIVE_W) / wide
        power.text = words
        status.text = acVolt?.let { "${Math.round(it)} V" + (acAmp?.let { i -> " · ${Math.round(i)} A" } ?: "") } ?: label
    }

    fun shown(on: Boolean) { if (!on) plugAsk.drop() }

    fun render(s: VehicleState) { car = s; paint() }

    private fun paint() {
        val s = car
        soc.text = TrueSocStore.shownPercent(s)?.let { "$it %" } ?: "—"
        range.text = s.rangeKm?.let { Units.distText(a, it.toFloat()) } ?: ""
        val plugged = VehicleState.isPlugged(s.chargeStatus)
        paintPower()
        amps.chosen = (current ?: 0) - 1
        limit.chosen = limits.indexOf(ChargeLimit.shown(a, null))
        val charging = VehicleState.isChargingActive(s); val giving = VehicleState.isDischarging(s)
        charge.paint(charging, a.getString(if (charging) R.string.better_stop_charge else R.string.better_start_charge))
        charge.enabled(plugged && !VehicleState.isDischargeMode(s.chargeStatus))
        v2l.paint(giving, a.getString(if (giving) R.string.better_v2l_stop else R.string.better_v2l_start))
        v2l.enabled(giving || VehicleState.isDischargeMode(s.chargeStatus))
        val open = gunLocked == false
        if (plugAsk.asked) plug.paint(false, a.getString(R.string.hero_plug_ask), asking = true)
        else plug.paint(gunLocked == true, a.getString(when (gunLocked) { true -> R.string.hero_plug_locked; false -> R.string.hero_plug_unlocked; null -> R.string.better_plug_lock }),
            if (open) R.drawable.ic_sc_charge_lock_open else R.drawable.ic_sc_charge_lock)
        plug.enabled(gunLocked != null)
        schedule.paint(scheduled()); heat.paint(heating)
    }

    private companion object {
        const val HOLD_MS = 4_000L
        const val POWER_SP = 28f
        /** The charge's line: its size, and the width beside a "100 %". */
        const val LIVE_SP = 20f
        const val LIVE_W = 286
    }
}

/** Parked: the climate kept on, and the cabin made ready at a touch. */
internal class KeeperDrawer(private val a: AppCompatActivity, private val host: BetterHost) {
    private val k = Kit(a)
    internal val panel = HeroKeeperPanel(a)
    private var open = false
    private var locked: Boolean? = null
    private var available = true
    // Opening asks for a second touch, closing does not
    private val ventAsk = AskTwice { paint() }
    private val lockAsk = AskTwice { paint() }

    internal val vent: BetterTile = tile(R.drawable.ic_window, R.string.better_vent) {
        if (CarWindows.moving) CarWindows.stopAll(ORIGIN)
        else ventAsk.tap(ask = !open) { if (open) CarWindows.all(false, ORIGIN) else CarWindows.moveTo(List(4) { VENT }, ORIGIN) }
    }
    internal val lock: BetterTile = tile(R.drawable.ic_sc_doors, R.string.better_lock) { lockAsk.tap(ask = locked == true) { host.toggleDoors() } }
    private val heat = tile(R.drawable.ic_defrost_windscreen, R.string.better_max_heat, 0xFFC94F3D.toInt()) { most(1) }
    private val cool = tile(R.drawable.ic_fan, R.string.better_max_cool) { most(2) }

    private fun tile(icon: Int, name: Int, active: Int = Better.BLUE, act: () -> Unit) = BetterTile(a, icon, a.getString(name), active, wide = true, sp = 18f, onClick = act)

    private fun most(which: Int) {
        CabinRush.toggle(a.lifecycleScope, which)
        host.cabin(warm()); paint()
    }

    fun warm(): Boolean? = when (CabinRush.most) { 1 -> true; 2 -> false; else -> null }

    val view = panel(a, k).apply {
        addView(heading(a, k, R.string.better_keeper), k.lp(-1, k.dp(36)))
        addView(panel.keeper, k.lp(-1, 0, 1.5f, t = 6))
        addView(small(a, R.string.better_quick), k.lp(-1, -2, t = 14))
        for ((l, r) in listOf(vent to lock, heat to cool)) addView(k.row().apply { addView(l.view, k.lp(0, -1, 1f)); addView(r.view, k.lp(0, -1, 1f, l = 8)) }, k.lp(-1, 0, .65f, t = 8))
    }

    init { paint() }

    fun keeper(st: ClimateHold.Status) = panel.keeper(st)

    fun openings(locked: Boolean?, open: Boolean, available: Boolean) {
        if (locked != this.locked) { this.locked = locked; lockAsk.drop() }
        if (open != this.open) { this.open = open; ventAsk.drop() }
        this.available = available
        paint()
    }

    fun render(s: VehicleState) {
        if (CabinRush.ended(s)) host.cabin(null)
        paint()
    }

    fun shown(on: Boolean) { if (!on) { ventAsk.drop(); lockAsk.drop() } }

    private fun paint() {
        if (ventAsk.asked) vent.paint(false, a.getString(R.string.hero_vent_ask), asking = true)
        else vent.paint(open, a.getString(if (CarWindows.moving) R.string.hero_windows_stop else if (open) R.string.hero_windows_open else R.string.better_vent))
        vent.enabled(available)
        val icon = if (locked == false) R.drawable.ic_sc_doors_open else R.drawable.ic_sc_doors
        if (lockAsk.asked) lock.paint(false, a.getString(R.string.hero_unlock_ask), icon, asking = true)
        else lock.paint(locked == true, a.getString(when (locked) { true -> R.string.hero_locked; false -> R.string.hero_unlocked; null -> R.string.better_lock }), icon)
        heat.paint(CabinRush.most == 1); cool.paint(CabinRush.most == 2)
    }

    companion object { private const val ORIGIN = "keeper"; internal const val VENT = .12f }
}

/** Where the music comes from, and the sound's settings. */
internal class MediaSourceDrawer(private val a: AppCompatActivity, private val host: BetterHost) {
    private val k = Kit(a)
    private fun tile(icon: Int, name: Int, act: () -> Unit) = BetterTile(a, icon, a.getString(name), sp = 18f, iconDp = 34) { act(); host.close() }

    private val bluetooth = tile(R.drawable.ic_bluetooth, R.string.better_bt) { MediaHub.switchTo(BT) }
    private val usb = tile(R.drawable.ic_conn_usb, R.string.better_usb) { MediaHub.switchTo(USB) }
    private val dab = tile(R.drawable.ic_radio_set, R.string.better_dab) { MediaHub.switchTo(MediaHub.RADIO_DAB) }
    private val fm = tile(R.drawable.ic_radio_set, R.string.better_fm) { MediaHub.switchTo(MediaHub.RADIO_FM) }
    private val online = tile(R.drawable.ic_web, R.string.better_online) { online().firstOrNull()?.let { MediaHub.switchTo(it) } ?: Toasts.show(a, a.getString(R.string.better_no_online)) }
    private val phone = tile(R.drawable.ic_projection, R.string.better_aa) { if (PROJECTION in MediaHub.menuSources()) MediaHub.switchTo(PROJECTION) else Dock.pressProjection(a) }

    /** Players of other apps. */
    private fun online() = MediaHub.menuSources().filter { it != BT && it != USB && it != PROJECTION && !it.startsWith(RADIO) }

    val view = panel(a, k).apply {
        addView(heading(a, k, R.string.better_media), k.lp(-1, k.dp(36)))
        for ((r, row) in listOf(listOf(bluetooth, usb, dab), listOf(fm, online, phone)).withIndex()) addView(k.row().apply {
            row.forEachIndexed { i, t -> addView(t.view, k.lp(0, -1, 1f, l = if (i > 0) 10 else 0)) }
        }, k.lp(-1, 0, 1f, t = if (r == 0) 8 else 10))
        addView(BetterTile(a, R.drawable.ic_sound_on, a.getString(R.string.better_sound), wide = true, sp = 18f) {
            host.close(); a.startActivity(Intent(a, SoundActivity::class.java))
        }.view, k.lp(-1, k.dp(56), t = 10))
    }

    fun refresh() {
        val now = MediaHub.currentSource(); val there = MediaHub.menuSources()
        bluetooth.paint(now == BT); usb.paint(now == USB)
        val band = when { now == null || !now.startsWith(RADIO) -> null; else -> now }
        dab.paint(band == MediaHub.RADIO_DAB || band == RADIO); fm.paint(band == MediaHub.RADIO_FM)
        val others = online()
        online.paint(now in others, others.firstOrNull()?.let { MediaHub.sourceLabel(it).lowercase().replaceFirstChar { c -> c.uppercase() } } ?: a.getString(R.string.better_online))
        val projection = a.getString(if (MediaHub.sourceLabel(PROJECTION) == "CARPLAY") R.string.better_cp else R.string.better_aa)
        phone.paint(now == PROJECTION, projection)
        for ((t, src) in listOf(bluetooth to BT, usb to USB)) t.enabled(src in there)
    }

    private companion object {
        const val BT = "com.android.bluetooth"; const val USB = "com.saicmotor.media"; const val RADIO = "com.saicmotor.radio"
        const val PROJECTION = "com.allgo.remoteui.mediabrowserservice"
    }
}
