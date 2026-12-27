package app.mg4dash.ui

import android.annotation.SuppressLint
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.showroom.Car3dCamera

/**
 * Buttons on the 3D car itself, while it is parked: the driver's door (lock), a window (vent, close), the charge port (the gun's
 * lock). Locking and closing act at once; unlocking and opening ask for a second touch.
 */
@SuppressLint("ViewConstructor")
class HeroHotspots(a: AppCompatActivity, private val onDoors: (Boolean) -> Unit, private val onWindows: (Boolean) -> Unit,
    private val onGun: (Boolean) -> Unit) : FrameLayout(a) {
    private val kit = Kit(a)

    /** A point of the car, on the side its normal [nx] points to. */
    private inner class Spot(val x: Float, val y: Float, val z: Float, val nx: Float) {
        val button: TextView = HeroGlass.chip(kit, context, "", 22f) { tapped() }.apply { visibility = View.GONE }
        /** What a touch does, and whether it must be said twice. */
        var label = 0
        var twice = false
        var act: () -> Unit = {}
        var there = false
        private var asked = false
        private val forget = Runnable { asked = false; paint() }

        fun tapped() {
            if (twice && !asked) { asked = true; paint(); button.postDelayed(forget, ASK_MS); return }
            button.removeCallbacks(forget); asked = false
            act()
            paint()
        }

        fun set(label: Int, twice: Boolean, act: () -> Unit) {
            if (label != this.label) { button.removeCallbacks(forget); asked = false }
            this.label = label; this.twice = twice; this.act = act; there = true
            paint()
        }

        private fun paint() {
            if (label == 0) return
            val text = if (asked) context.getString(R.string.hero_again, context.getString(label)) else context.getString(label)
            if (button.text.toString() != text) button.text = text
            HeroGlass.light(context, button, asked)
        }
    }

    // Right-hand drive: the driver's door is on the car's right (x is the car's left)
    private val door = Spot(-.94f, .96f, .15f, -1f)
    private val windowRight = Spot(-.80f, 1.30f, -.45f, -1f)
    private val windowLeft = Spot(.80f, 1.30f, -.45f, 1f)
    private val port = Spot(.92f, .90f, -1.605f, 1f)
    private val spots = listOf(door, windowRight, windowLeft, port)
    private var camera: Car3dCamera? = null

    /** Parked, and the car not under a finger. */
    internal var allowed = false
        set(v) { if (field != v) { field = v; place() } }

    init {
        for (s in spots) addView(s.button, LayoutParams(-2, kit.dp(56)))
        clipChildren = false
    }

    /** [locked] the doors', [open] any window, [gun] the charge gun's lock; null: unread, no button. */
    fun state(locked: Boolean?, open: Boolean?, gun: Boolean?) {
        if (locked == null) door.there = false
        else door.set(if (locked) R.string.hero_unlock else R.string.hero_lock, locked) { onDoors(!locked) }
        for (w in listOf(windowRight, windowLeft)) {
            if (open == null) w.there = false
            else w.set(if (open) R.string.hero_close_windows else R.string.hero_vent, !open) { onWindows(!open) }
        }
        if (gun == null) port.there = false
        else port.set(if (gun) R.string.hero_gun_unlock else R.string.hero_gun_lock, gun) { onGun(!gun) }
        place()
    }

    internal fun follow(c: Car3dCamera) { camera = c; place() }

    private fun place() {
        val c = camera
        for (s in spots) {
            var seen = false
            if (c != null && allowed && s.there && c.ahead(s.x, s.y, s.z)) {
                // Only on the side that is looked at
                val eye = c.eye()
                if ((eye[0] - s.x) * s.nx > 1f) {
                    val (px, py) = c.shows(s.x, s.y, s.z)
                    val w = s.button.width.takeIf { it > 0 } ?: kit.dp(150)
                    s.button.translationX = (px - w / 2f).coerceIn(0f, maxOf(0, width - w).toFloat())
                    s.button.translationY = py - kit.dp(28)
                    seen = true
                }
            }
            s.button.visibility = if (seen) View.VISIBLE else View.GONE
        }
    }

    internal fun buttons(): List<TextView> = spots.map { it.button }

    private companion object { const val ASK_MS = 3_000L }
}
