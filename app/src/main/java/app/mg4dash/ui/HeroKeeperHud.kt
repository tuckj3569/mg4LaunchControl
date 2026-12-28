package app.mg4dash.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import app.mg4dash.car.CarWindows
import app.mg4dash.car.VehicleState
import app.mg4dash.climate.ClimateHold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pill 3 (Keeper — Parked / Comfort / Security) 440×480 dp smoked-glass console beside the live 3D MG4:
 *   - Top: Climate Keeper (Pet / Camp / Keep mode via HeroKeeperPanel)
 *   - Bottom 2×2 quick comfort tiles:
 *       Vent / Close Windows · Max Heat (HI + Fan Max + Defrost)
 *       Max Cool (LO + A/C + Fan Max) · Lock / Unlock Doors
 */
internal class HeroKeeperHud(
    private val a: AppCompatActivity,
    private val onToggleLock: () -> Unit,
    private val onCabinFx: (warm: Boolean?, active: Boolean) -> Unit,
) {
    private val k = Kit(a)
    internal val keeperPanel = HeroKeeperPanel(a)
    private var windowsOpen = false
    private var doorsLocked: Boolean? = null
    // Unlocking and venting need a second touch, locking and closing do not
    private val lockAsk = AskTwice { paintButtons() }
    private val ventAsk = AskTwice { paintButtons() }
    private var maxMode: Int = 0 // 0 = none, 1 = max heat, 2 = max cool

    private fun roundedBg(fill: Int, stroke: Int = 0, radiusDp: Float = 14f): GradientDrawable {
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

    internal inner class ActionBtn(iconRes: Int, title: String, sub: String) {
        val icon = ImageView(a).apply {
            setImageResource(iconRes)
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val titleTv = TextView(a).apply {
            text = title
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val subTv = TextView(a).apply {
            text = sub
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            includeFontPadding = false
        }
        val view: LinearLayout = k.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true; isFocusable = true
            setPadding(k.dp(14), k.dp(10), k.dp(12), k.dp(10))
            addView(icon, k.lp(k.dp(24), k.dp(24)))
            addView(k.column().apply {
                addView(titleTv, k.lp(-1, -2))
                addView(subTv, k.lp(-1, -2, t = 2))
            }, k.lp(0, -2, 1f, l = 10))
        }
        fun paint(title: String, sub: String, active: Boolean, accent: Int) {
            titleTv.text = title
            subTv.text = sub
            val fg = if (active) accent else k.color(R.color.text_value)
            icon.setColorFilter(fg)
            titleTv.setTextColor(fg)
            subTv.setTextColor(if (active) (accent and 0x00FFFFFF) or (0xCC shl 24) else k.color(R.color.text_sub))
            view.background = if (active) roundedBg((accent and 0x00FFFFFF) or (0x36 shl 24), (accent and 0x00FFFFFF) or (0xCC shl 24), 14f)
            else HeroGlass.tile(a, false)
        }
    }

    internal val bVent = ActionBtn(R.drawable.ic_window, "Vent", "Crack open").apply {
        view.setOnClickListener {
            ventAsk.tap(ask = !windowsOpen) {
                if (windowsOpen) CarWindows.all(false, "keeper") else CarWindows.moveTo(List(4) { .12f }, "keeper")
                windowsOpen = !windowsOpen
                paintButtons()
            }
        }
    }

    private val bMaxHeat = ActionBtn(R.drawable.ic_defrost_windscreen, "Max Heat", "HI · Defrost").apply {
        view.setOnClickListener {
            val enable = maxMode != 1
            maxMode = if (enable) 1 else 0
            a.lifecycleScope.launch(Dispatchers.IO) {
                if (enable) {
                    if (CarBridge.state.value.hvacOn != true) CarBridge.togglePower()
                    CarBridge.setTempSlot(16) // HI
                    CarBridge.setFanLevel(VehicleState.FAN_MAX)
                    if (CarBridge.state.value.defrostFront != true) CarBridge.toggleDefrostFront()
                } else {
                    CarBridge.togglePower()
                }
            }
            onCabinFx(if (enable) true else null, enable)
            paintButtons()
        }
    }

    private val bMaxCool = ActionBtn(R.drawable.ic_fan, "Max Cool", "LO · A/C Max").apply {
        view.setOnClickListener {
            val enable = maxMode != 2
            maxMode = if (enable) 2 else 0
            a.lifecycleScope.launch(Dispatchers.IO) {
                if (enable) {
                    if (CarBridge.state.value.hvacOn != true) CarBridge.togglePower()
                    CarBridge.setTempSlot(0) // LO
                    if (CarBridge.state.value.acOn != true) CarBridge.toggleAc()
                    CarBridge.setFanLevel(VehicleState.FAN_MAX)
                } else {
                    CarBridge.togglePower()
                }
            }
            onCabinFx(if (enable) false else null, enable)
            paintButtons()
        }
    }

    internal val bLock = ActionBtn(R.drawable.ic_sc_doors, "Lock", "Doors").apply {
        view.setOnClickListener { lockAsk.tap(ask = doorsLocked == true) { onToggleLock() } }
    }

    private fun divider() = View(a).apply { setBackgroundColor(HeroGlass.LINE) }

    private val card = k.column().apply {
        background = HeroGlass.of(a)
        setPadding(k.dp(18), k.dp(16), k.dp(18), k.dp(16))
        addView(sectionLabel("CLIMATE KEEPER"), k.lp(-1, -2, b = 6))
        addView(keeperPanel.keeper, k.lp(-1, 0, 1f))
        addView(divider(), k.lp(-1, k.dp(1), t = 10, b = 10))
        addView(sectionLabel("QUICK CABIN"), k.lp(-1, -2, b = 8))
        addView(k.row().apply {
            addView(bVent.view, k.lp(0, k.dp(64), 1f))
            addView(bLock.view, k.lp(0, k.dp(64), 1f, l = 8))
        }, k.lp(-1, -2))
        addView(k.row().apply {
            addView(bMaxHeat.view, k.lp(0, k.dp(64), 1f))
            addView(bMaxCool.view, k.lp(0, k.dp(64), 1f, l = 8))
        }, k.lp(-1, -2, t = 8))
    }.also { MinText.exempt(it) }

    val view: FrameLayout = FrameLayout(a).apply {
        addView(
            card,
            FrameLayout.LayoutParams(k.dp(HeroBoard.CARD_W), k.dp(HeroBoard.CARD_H), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = k.dp(8)
            },
        )
    }

    init {
        paintButtons()
        a.lifecycleScope.launch {
            a.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { ClimateHold.status.collect { keeperPanel.keeper(it) } }
                launch { while (true) { delay(20_000); keeperPanel.keeper(ClimateHold.status.value) } }
            }
        }
    }

    fun renderOpenings(locked: Boolean?, anyWindowOpen: Boolean) {
        if (locked != doorsLocked) { doorsLocked = locked; lockAsk.drop() }
        if (anyWindowOpen != windowsOpen) { windowsOpen = anyWindowOpen; ventAsk.drop() }
        paintButtons()
    }

    fun render(s: VehicleState) {
        if (s.hvacOn != true && maxMode != 0) {
            maxMode = 0
            onCabinFx(null, false)
            paintButtons()
        }
    }

    private fun paintButtons() {
        if (ventAsk.asked) bVent.paint("Vent?", "Tap again", true, HeroGlass.ASK) else bVent.paint(
            if (windowsOpen) "Close Win" else "Vent Win",
            if (windowsOpen) "Open" else "Crack 12%",
            windowsOpen,
            Themes.select(a),
        )
        bMaxHeat.paint("Max Heat", if (maxMode == 1) "Active" else "HI · Defrost", maxMode == 1, k.color(R.color.accent_heat))
        bMaxCool.paint("Max Cool", if (maxMode == 2) "Active" else "LO · A/C", maxMode == 2, k.color(R.color.accent_cold))
        bLock.icon.setImageResource(if (doorsLocked == false) R.drawable.ic_sc_doors_open else R.drawable.ic_sc_doors)
        if (lockAsk.asked) bLock.paint("Unlock?", "Tap again", true, HeroGlass.ASK) else bLock.paint(
            when (doorsLocked) {
                true -> a.getString(R.string.hero_locked)
                false -> a.getString(R.string.hero_unlocked)
                null -> a.getString(R.string.hero_doors)
            },
            if (doorsLocked == true) "Tap to unlock" else "Tap to lock",
            doorsLocked == false,
            k.color(R.color.accent_heat),
        )
    }
}
