package app.mg4dash.ui

import android.content.Intent
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageButton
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
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.SoundActivity
import app.mg4dash.showroom.CarLook
import app.mg4dash.system.AidSwitch
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Pill 1 (Driver / Vehicle) left 440×480 dp console card (swipeable 2-page deck):
 *   - Page 0 (Cruise): Media (14dp rounded art + highlighted Play/Pause), recessed Drive Mode track,
 *     Regen/1-Pedal + Nav, Lock + 1-tap Lane Keep (LKA), and Quick Climate ([ −  22°  + ] + [ A/C ]).
 *   - Page 1 (Car & Aids): 1-tap toggles for Lane Keep, AEB, Sign Rec (TSR), Windows Vent/Close,
 *     Charge Plug Lock, and Paint / Style (with live body-color swatch).
 */
internal class HeroVehicleHud(
    private val a: AppCompatActivity,
    private val look: CarLook,
    private val openClimate: () -> Unit,
    private val onToggleLock: () -> Unit,
    private val onTogglePlug: () -> Unit,
    private val onWindows: (close: Boolean) -> Unit,
    private val onStyle: () -> Unit,
) {
    private val k = Kit(a)
    private val prefs = Prefs(a)
    private val driveModes = listOf(
        2 to R.string.dm_eco,
        3 to R.string.dm_normal,
        4 to R.string.dm_sport,
        7 to R.string.dm_custom,
    )
    private var currentMode = 3
    private var currentRegen = 1
    private var lastState = VehicleState()
    private var airTone: AirTone? = null
    private var pageIndex = 0
    private var windowsOpen = false
    private var doorsLocked: Boolean? = null
    private var plugLocked: Boolean? = null

    // Unlocking and venting need a second touch, locking and closing do not
    private val lockAsk = AskTwice { paintLock() }
    private val plugAsk = AskTwice { paintPlug() }
    private val windowsAsk = AskTwice { paintWindows() }

    private fun roundedBg(fill: Int, stroke: Int = 0, radiusDp: Float = 12f): GradientDrawable {
        val d = a.resources.displayMetrics.density
        return GradientDrawable().apply {
            cornerRadius = radiusDp * d
            setColor(fill)
            if (stroke != 0) setStroke(maxOf(1, d.toInt()), stroke)
        }
    }

    private fun sectionLabel(text: String) = TextView(a).apply {
        this.text = text
        textSize = 11.5f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        letterSpacing = 0.12f
        setTextColor(0x99A5B0BF.toInt())
        includeFontPadding = false
    }

    // ── Page 0: Media Section ──

    private val art = ImageView(a).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, k.dp(14).toFloat())
            }
        }
        background = HeroGlass.tile(a, false)
    }
    private val trackTitle = TextView(a).apply {
        text = a.getString(R.string.hero_silent)
        textSize = 21f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }
    private val trackArtist = TextView(a).apply {
        text = ""
        textSize = 15f
        setTextColor(0xFFA2AEBC.toInt())
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        visibility = View.GONE
    }

    private fun mediaBtn(iconRes: Int, cd: Int, padDp: Int = 12, onClick: () -> Unit) = ImageButton(a).apply {
        setImageResource(iconRes)
        setColorFilter(k.color(R.color.text_value))
        background = HeroGlass.tile(a, false)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val p = k.dp(padDp)
        setPadding(p, p, p, p)
        contentDescription = a.getString(cd)
        setOnClickListener { onClick() }
    }

    private val prevBtn = mediaBtn(R.drawable.ic_prev, R.string.cd_prev) { MediaHub.previous() }
    private val playBtn = mediaBtn(R.drawable.ic_play, R.string.hero_play, padDp = 11) { MediaHub.playPause() }
    private val nextBtn = mediaBtn(R.drawable.ic_next, R.string.cd_next) { MediaHub.next() }
    private val soundBtn = mediaBtn(R.drawable.ic_sound_on, R.string.vh_sound) {
        a.startActivity(Intent(a, SoundActivity::class.java))
    }

    private val mediaHeader = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true; isFocusable = true
        addView(art, k.lp(k.dp(62), k.dp(62)))
        addView(k.column().apply {
            addView(trackTitle, k.lp(-1, -2))
            addView(trackArtist, k.lp(-1, -2, t = 4))
        }, k.lp(0, -2, 1f, l = 14))
        setOnClickListener { openMediaApp() }
    }

    private val mediaControls = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(prevBtn, k.lp(0, k.dp(46), 1f))
        addView(playBtn, k.lp(0, k.dp(46), 1.22f, l = 8))
        addView(nextBtn, k.lp(0, k.dp(46), 1f, l = 8))
        addView(soundBtn, k.lp(0, k.dp(46), .88f, l = 8))
    }

    private fun openMediaApp() {
        if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return
        when (val t = MediaHub.tapTarget()) {
            is MediaHub.Tap.Open -> Apps.open(a, t.cn, "Media")
            MediaHub.Tap.Radio -> Apps.open(a, Apps.RADIO, "Radio")
            else -> Unit
        }
    }

    // ── Page 0: Driving & Cruising Section ──

    private val modeBtns = driveModes.map { (code, labelRes) ->
        TextView(a).apply {
            text = a.getString(labelRes)
            textSize = 15f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            isClickable = true; isFocusable = true
            setOnClickListener {
                currentMode = code
                paintDriveModes()
                a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setDriveMode(code) }
            }
        }
    }

    private val driveModeTrack = k.row().apply {
        background = roundedBg(0x88090D12.toInt(), 0x26FFFFFF, 14f)
        setPadding(k.dp(4), k.dp(4), k.dp(4), k.dp(4))
        gravity = Gravity.CENTER_VERTICAL
        modeBtns.forEachIndexed { i, b ->
            addView(b, k.lp(0, k.dp(40), 1f, l = if (i > 0) 4 else 0))
        }
    }

    private fun modeAccent(code: Int): Int = when (code) {
        2 -> k.color(R.color.accent_energy)
        4 -> 0xFFE8564A.toInt()
        7 -> 0xFF38BDF8.toInt()
        else -> Themes.select(a)
    }

    private fun paintDriveModes() {
        driveModes.forEachIndexed { i, (code, _) ->
            val on = code == currentMode
            val b = modeBtns[i]
            val c = modeAccent(code)
            b.background = if (on) roundedBg((c and 0x00FFFFFF) or (0x4D shl 24), (c and 0x00FFFFFF) or (0xCC shl 24), 11f)
            else null
            b.setTextColor(if (on) 0xFFFFFFFF.toInt() else 0xFF8E99A8.toInt())
        }
    }

    private fun actionTile(
        iconRes: Int,
        initialText: String,
        iconTint: Int = k.color(R.color.text_value),
        onClick: () -> Unit,
        onLong: (() -> Unit)? = null,
    ): Pair<LinearLayout, TextView> {
        val img = ImageView(a).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setColorFilter(iconTint)
        }
        val lbl = TextView(a).apply {
            text = initialText
            textSize = 15.5f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(k.color(R.color.text_value))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val box = k.row().apply {
            gravity = Gravity.CENTER
            background = HeroGlass.tile(a, false)
            setPadding(k.dp(10), 0, k.dp(10), 0)
            isClickable = true; isFocusable = true
            addView(img, k.lp(k.dp(20), k.dp(20)))
            addView(lbl, k.lp(-2, -2, l = 8))
            setOnClickListener { onClick() }
            if (onLong != null) {
                setOnLongClickListener {
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onLong()
                    true
                }
            }
        }
        box.tag = img
        return box to lbl
    }

    private fun cycleAid(aid: AidSwitch.Aid) {
        aid.next(lastState)?.let { AidSwitch.set(a, aid, it, say = false) }
    }

    private val regenPair = actionTile(
        R.drawable.ic_bolt, "Regen",
        iconTint = k.color(R.color.accent_energy),
        onClick = {
            currentRegen = (currentRegen + 1) % 4
            a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setRegenLevel(currentRegen) }
        },
        onLong = { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleOnePedal() } },
    )

    private val navPair = actionTile(
        R.drawable.ic_projection, "Nav",
        iconTint = 0xFF60A5FA.toInt(),
        onClick = {
            val maps = a.packageManager.getLaunchIntentForPackage("com.google.android.apps.maps")
            if (maps != null) a.startActivity(maps) else Dock.openProjection(a)
        },
    )

    internal val lockPair = actionTile(
        R.drawable.ic_sc_doors, a.getString(R.string.hero_doors),
        onClick = { lockAsk.tap(ask = doorsLocked == true) { onToggleLock() } },
    )

    /** 1-tap Lane Keep Assist (LKA) quick toggle — replaces Paint on Page 0 for daily driving. */
    private val lkaPair = actionTile(
        R.drawable.ic_sc_adas, "LKA",
        onClick = { cycleAid(AidSwitch.Aid.LANE) },
    )

    private val driveActionsRow = k.row().apply {
        addView(regenPair.first, k.lp(0, k.dp(48), 1f))
        addView(navPair.first, k.lp(0, k.dp(48), 1f, l = 8))
    }

    private val carUtilsRow = k.row().apply {
        addView(lockPair.first, k.lp(0, k.dp(48), 1f))
        addView(lkaPair.first, k.lp(0, k.dp(48), 1f, l = 8))
    }

    // ── Page 0: Quick Climate Bar: recessed [ −  22°  + ] capsule + [ A/C ] pill ──

    private val tempText = TextView(a).apply {
        text = "22°"
        textSize = 27f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(k.color(R.color.text_value))
        gravity = Gravity.CENTER
        includeFontPadding = false
    }
    private val tempBar = View(a)
    private val tempCenter = k.column().apply {
        gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
        addView(tempText, k.lp(-2, -2))
        addView(tempBar, k.lp(k.dp(42), k.dp(3), t = 3))
        setOnClickListener { openClimate() }
    }

    private fun stepBtn(sym: String, tintColor: Int, delta: Int) = TextView(a).apply {
        text = sym
        textSize = 28f
        typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
        setTextColor(tintColor)
        gravity = Gravity.CENTER
        includeFontPadding = false
        background = roundedBg(0xCC181E27.toInt(), 0x22FFFFFF, 11f)
        isClickable = true; isFocusable = true
        setOnClickListener { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.stepTemp(delta) } }
    }

    private val tempCapsule = k.row().apply {
        background = roundedBg(0x88090D12.toInt(), 0x26FFFFFF, 14f)
        setPadding(k.dp(4), k.dp(4), k.dp(4), k.dp(4))
        gravity = Gravity.CENTER_VERTICAL
        addView(stepBtn("−", 0xFF4A86E8.toInt(), -1), k.lp(k.dp(62), k.dp(48)))
        addView(tempCenter, k.lp(0, k.dp(48), 1f, l = 4, r = 4))
        addView(stepBtn("+", 0xFFE05252.toInt(), +1), k.lp(k.dp(62), k.dp(48)))
    }

    private val acBtn = TextView(a).apply {
        text = "A/C"
        textSize = 16f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        includeFontPadding = false
        isClickable = true; isFocusable = true
        setOnClickListener { a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleAc() } }
    }

    private val climateRow = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(tempCapsule, k.lp(0, k.dp(56), 1f))
        addView(acBtn, k.lp(k.dp(78), k.dp(56), l = 8))
    }

    private fun divider() = View(a).apply { setBackgroundColor(HeroGlass.LINE) }

    private val cruisePage = k.column().apply {
        addView(mediaHeader, k.lp(-1, -2))
        addView(mediaControls, k.lp(-1, -2, t = 12))
        addView(divider(), k.lp(-1, k.dp(1), t = 14, b = 10))
        addView(sectionLabel("DRIVE"), k.lp(-1, -2, b = 7))
        addView(driveModeTrack, k.lp(-1, -2))
        addView(driveActionsRow, k.lp(-1, -2, t = 9))
        addView(carUtilsRow, k.lp(-1, -2, t = 9))
        addView(View(a), k.lp(-1, 0, 1f))
        addView(divider(), k.lp(-1, k.dp(1), t = 8, b = 10))
        addView(climateRow, k.lp(-1, -2))
    }

    // ── Page 1: Car & Aids (1 swipe right/left from Cruise) ──

    private fun bigAidTile(title: String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val valTv = TextView(a).apply {
            text = "—"
            textSize = 19f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(k.color(R.color.text_value))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val box = k.column().apply {
            gravity = Gravity.CENTER_VERTICAL
            background = HeroGlass.tile(a, false)
            setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10))
            isClickable = true; isFocusable = true
            addView(sectionLabel(title), k.lp(-1, -2))
            addView(valTv, k.lp(-1, -2, t = 6))
            setOnClickListener { onClick() }
        }
        return box to valTv
    }

    internal val aidPlug = bigAidTile("CHARGE PLUG") { plugAsk.tap(ask = plugLocked == true) { onTogglePlug() } }
    private val aidAeb = bigAidTile("AEB BRAKE") {
        val cur = when { lastState.fcwState == 1 -> 0; lastState.fcwBrakeMode == 2 -> 2; lastState.fcwState == 2 -> 1; else -> 0 }
        a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setFcw((cur + 1) % 3) }
    }
    private val aidTsr = bigAidTile("SPEED SIGNS") {
        lastState.tsr?.let { v -> a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.setTsr(v != 1) } }
    }
    private val aidOnePedal = bigAidTile("ONE-PEDAL") {
        a.lifecycleScope.launch(Dispatchers.IO) { CarBridge.toggleOnePedal() }
    }
    internal val aidWindows = bigAidTile("WINDOWS") {
        val close = windowsOpen
        windowsAsk.tap(ask = !close) { onWindows(close) }
    }

    /** Live body-paint swatch tile on Page 1. */
    private val paintSwatch = View(a)
    private val aidPaint = k.column().apply {
        gravity = Gravity.CENTER_VERTICAL
        background = HeroGlass.tile(a, false)
        setPadding(k.dp(14), k.dp(10), k.dp(14), k.dp(10))
        isClickable = true; isFocusable = true
        addView(sectionLabel("STYLE & PAINT"), k.lp(-1, -2))
        addView(k.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(paintSwatch, k.lp(k.dp(16), k.dp(16)))
            addView(TextView(a).apply {
                text = a.getString(R.string.hero_paint)
                textSize = 18f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setTextColor(k.color(R.color.text_value))
                includeFontPadding = false
            }, k.lp(-2, -2, l = 8))
        }, k.lp(-1, -2, t = 6))
        setOnClickListener { onStyle() }
    }

    private val aidsPage = k.column().apply {
        visibility = View.INVISIBLE
        addView(sectionLabel("DRIVER AIDS & OPENINGS"), k.lp(-1, -2, b = 12))
        fun pairRow(l: View, r: View, topDp: Int = 0) = k.row().apply {
            addView(l, k.lp(0, -1, 1f))
            addView(r, k.lp(0, -1, 1f, l = 10))
        }.also { addView(it, k.lp(-1, 0, 1f, t = topDp)) }
        pairRow(aidPlug.first, aidAeb.first, 0)
        pairRow(aidTsr.first, aidOnePedal.first, 10)
        pairRow(aidWindows.first, aidPaint, 10)
    }

    // ── 2-Dot Page Switcher Footer ──

    private val pageDots = List(2) { i ->
        View(a).apply {
            isClickable = true; isFocusable = true
            setOnClickListener { openPage(i) }
        }
    }
    private val dotsRow = k.row().apply {
        gravity = Gravity.CENTER
        pageDots.forEachIndexed { i, d ->
            addView(d, k.lp(k.dp(22), k.dp(5), l = if (i > 0) 8 else 0))
        }
    }

    private val pagerHolder = FrameLayout(a).apply {
        addView(cruisePage, FrameLayout.LayoutParams(-1, -1))
        addView(aidsPage, FrameLayout.LayoutParams(-1, -1))
    }

    private val consoleSwipe = SwipeBox(a, vertical = false) { openPage((pageIndex + it + 2) % 2) }.apply {
        val inside = k.column().apply {
            background = HeroGlass.of(a)
            setPadding(k.dp(20), k.dp(18), k.dp(20), k.dp(12))
            addView(pagerHolder, k.lp(-1, 0, 1f))
            addView(dotsRow, k.lp(-1, k.dp(16), t = 8))
        }
        addView(inside, FrameLayout.LayoutParams(-1, -1))
    }.also { MinText.exempt(it) }

    val view: FrameLayout = FrameLayout(a).apply {
        addView(
            consoleSwipe,
            FrameLayout.LayoutParams(k.dp(HeroBoard.CARD_W), k.dp(HeroBoard.CARD_H), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = k.dp(8)
            },
        )
    }

    init {
        paintDriveModes()
        refreshPaint()
        openPage(0)
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                MediaHub.now.collect { renderMedia(it) }
            }
        }
    }

    private fun openPage(i: Int) {
        pageIndex = i.coerceIn(0, 1)
        cruisePage.visibility = if (pageIndex == 0) View.VISIBLE else View.INVISIBLE
        aidsPage.visibility = if (pageIndex == 1) View.VISIBLE else View.INVISIBLE
        val accent = Themes.select(a)
        pageDots.forEachIndexed { idx, v ->
            v.background = roundedBg(if (idx == pageIndex) accent else 0x44FFFFFF, 0, 3f)
        }
    }

    fun refreshPaint() {
        val hex = 0xFF000000.toInt() or look.paint.hex
        paintSwatch.background = roundedBg(hex, 0x99FFFFFF.toInt(), 8f)
    }

    private fun renderMedia(m: MediaHub.NowPlaying) {
        trackTitle.text = if (m.available) m.title.ifEmpty { m.source } else a.getString(R.string.hero_silent)
        trackArtist.text = if (m.available) m.artist else ""
        trackArtist.visibility = if (trackArtist.text.isNullOrBlank()) View.GONE else View.VISIBLE
        val picture = m.art.takeIf { m.available && !prefs.mediaHideArt }
        if (picture != null) {
            art.setImageBitmap(picture); art.clearColorFilter(); art.setPadding(0, 0, 0, 0)
        } else {
            art.setImageResource(R.drawable.ic_music)
            art.setColorFilter(k.color(R.color.text_sub))
            val p = k.dp(16); art.setPadding(p, p, p, p)
        }
        val playing = m.available && m.playing
        playBtn.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        val accent = Themes.select(a)
        playBtn.background = if (playing) roundedBg((accent and 0x00FFFFFF) or (0x40 shl 24), (accent and 0x00FFFFFF) or (0xB0 shl 24), 12f)
        else HeroGlass.tile(a, false)
        for (v in listOf(prevBtn, playBtn, nextBtn)) {
            v.isEnabled = m.available
            v.alpha = if (m.available) 1f else .4f
        }
    }

    fun renderLock(locked: Boolean?) {
        if (locked != doorsLocked) { doorsLocked = locked; lockAsk.drop() }
        paintLock()
    }

    private fun paintLock() {
        val img = lockPair.first.tag as? ImageView
        lockPair.first.background = HeroGlass.tile(a, lockAsk.asked)
        if (lockAsk.asked) {
            lockPair.second.text = a.getString(R.string.hero_unlock_ask)
            img?.setColorFilter(HeroGlass.ASK)
            return
        }
        when (doorsLocked) {
            true -> {
                img?.setImageResource(R.drawable.ic_sc_doors)
                lockPair.second.text = a.getString(R.string.hero_locked)
                img?.setColorFilter(Themes.select(a))
            }
            false -> {
                img?.setImageResource(R.drawable.ic_sc_doors_open)
                lockPair.second.text = a.getString(R.string.hero_unlocked)
                img?.setColorFilter(k.color(R.color.accent_heat))
            }
            null -> {
                img?.setImageResource(R.drawable.ic_sc_doors)
                lockPair.second.text = a.getString(R.string.hero_doors)
                img?.setColorFilter(k.color(R.color.text_value))
            }
        }
    }

    fun renderPlug(locked: Boolean?) {
        if (locked != plugLocked) { plugLocked = locked; plugAsk.drop() }
        paintPlug()
    }

    /** [open]: any window open; [available]: false where the car has no window control. */
    fun renderWindows(open: Boolean, available: Boolean) {
        if (open != windowsOpen || !available) { windowsOpen = open; windowsAsk.drop() }
        aidWindows.first.isEnabled = available
        aidWindows.first.alpha = if (available) 1f else .4f
        paintWindows()
    }

    private fun paintWindows() {
        aidWindows.first.background = HeroGlass.tile(a, windowsAsk.asked)
        aidWindows.second.text = when {
            windowsAsk.asked -> a.getString(R.string.hero_vent_ask)
            windowsOpen -> "Close"
            else -> a.getString(R.string.hero_vent)
        }
        aidWindows.second.setTextColor(if (windowsAsk.asked) HeroGlass.ASK else k.color(R.color.text_value))
    }

    private fun paintPlug() {
        aidPlug.first.background = HeroGlass.tile(a, plugAsk.asked)
        if (plugAsk.asked) {
            aidPlug.second.text = a.getString(R.string.hero_plug_ask)
            aidPlug.second.setTextColor(HeroGlass.ASK)
            return
        }
        aidPlug.second.text = when (plugLocked) {
            true -> a.getString(R.string.hero_plug_locked)
            false -> a.getString(R.string.hero_plug_unlocked)
            null -> "—"
        }
        aidPlug.second.setTextColor(when (plugLocked) {
            true -> Themes.select(a)
            false -> k.color(R.color.accent_heat)
            null -> k.color(R.color.text_sub)
        })
    }

    fun render(s: VehicleState) {
        lastState = s
        // Drive mode
        s.driveMode?.let { dm ->
            if (driveModes.any { it.first == dm }) {
                currentMode = dm
                paintDriveModes()
            }
        }
        // Regen / One-Pedal
        s.regenLevel?.let { currentRegen = it }
        val onePedalOn = s.onePedal == 1
        val regenLabel = VehicleState.regenLabel(s.regenLevel, s.onePedal)
        regenPair.second.text = if (onePedalOn) "1-Pedal" else if (regenLabel != "—") "Regen $regenLabel" else "Regen"
        (regenPair.first.tag as? ImageView)?.setColorFilter(k.color(R.color.accent_energy))

        // LKA (Lane Keep) live badge on Page 0 & Page 1
        val lkaOn = s.lasMode != null && s.lasMode != 1
        val lkaLabel = VehicleState.lasLabel(s.lasMode)
        lkaPair.second.text = if (s.lasMode == 1) "LKA Off" else if (lkaLabel != "—") "LKA $lkaLabel" else "LKA"
        (lkaPair.first.tag as? ImageView)?.setColorFilter(
            if (lkaOn) Themes.select(a) else k.color(R.color.accent_heat),
        )

        aidAeb.second.text = VehicleState.aebLabel(s.fcwState, s.fcwBrakeMode)
        aidAeb.second.setTextColor(if (s.fcwState == 2) Themes.select(a) else k.color(R.color.text_sub))
        aidTsr.second.text = VehicleState.onOff(s.tsr)
        aidTsr.second.setTextColor(if (s.tsr == 1) Themes.select(a) else k.color(R.color.text_sub))
        aidOnePedal.second.text = if (onePedalOn) "On" else "Off"
        aidOnePedal.second.setTextColor(if (onePedalOn) k.color(R.color.accent_energy) else k.color(R.color.text_sub))

        // Quick Climate
        val hvacOn = s.hvacOn == true
        val temp = VehicleState.tempLabel(s.driverTemp)
        if (temp != "—") tempText.text = temp
        airTone = AirTone.of(AirTone.setPoint(s.driverTemp), s.outsideTemp, s.acOn, airTone)
        val tone = AirTone.shown(airTone!!, prefs.airNeutral)
        val accentLine = when {
            !hvacOn -> 0x44FFFFFF
            tone == AirTone.HEAT -> k.color(R.color.accent_heat)
            tone == AirTone.COOL -> k.color(R.color.accent_cold)
            else -> k.color(R.color.text_value)
        }
        tempBar.setBackgroundColor(accentLine)

        val acOn = hvacOn && s.acOn == true
        acBtn.background = if (acOn) roundedBg(0xFF265394.toInt(), 0x66FFFFFF, 14f) else HeroGlass.tile(a, false)
        acBtn.setTextColor(if (acOn) 0xFFFFFFFF.toInt() else k.color(R.color.text_sub))
    }
}
