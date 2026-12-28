package app.mg4dash.ui

import android.annotation.SuppressLint
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.mg4dash.R
import app.mg4dash.map.NavRepo
import app.mg4dash.system.Units

/** What a route says over the 3D car: the next turn beside its arrow on the road, the trip in the middle of the top bar. */
@SuppressLint("ViewConstructor")
internal class RouteInfo(private val c: Context) {
    private val k = Kit(c)

    // ── Beside the arrow ──

    internal val distance = Better.text(c, "", 58f, medium = true).apply { gravity = Gravity.END }
    internal val road = Better.text(c, "", 27f).apply { gravity = Gravity.END; maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    internal val exit = Better.text(c, "", 24f, Better.TEAL, medium = true).apply { gravity = Gravity.END }
    val turn: LinearLayout = k.column().apply {
        gravity = Gravity.END; visibility = View.GONE
        addView(distance, k.lp(-1, -2)); addView(road, k.lp(-1, -2, t = 6)); addView(exit, k.lp(-1, -2, t = 6))
    }

    // ── In the top bar ──

    private val arrow = NavArrowView(c)
    private val short = Better.text(c, "", 24f, medium = true)
    internal val trip = Better.text(c, "", 24f).apply { ellipsize = TextUtils.TruncateAt.END }
    /** Without the arrow on the road (another view, a drawer): the next turn, small. */
    internal val small = k.row().apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(arrow, k.lp(k.dp(34), k.dp(34))); addView(short, k.lp(-2, -2, l = 8, r = 24))
    }
    val top: FrameLayout = FrameLayout(c).apply {
        visibility = View.GONE
        addView(k.row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(small, k.lp(-2, -2)); addView(trip, k.lp(-2, -2))
        }, FrameLayout.LayoutParams(-2, -1, Gravity.CENTER))
    }

    /** [n] as it is now; [onRoad] its arrow lies on the road. */
    fun show(n: NavRepo.Nav?, onRoad: Boolean) {
        Better.fade(turn, n != null && onRoad, true); top.visibility = if (n == null) View.GONE else View.VISIBLE
        n ?: return
        val far = n.distanceMeters?.let { Units.navDistance(c, it) }.orEmpty()
        say(distance, far); say(road, n.road.ifBlank { n.actionText })
        say(exit, n.exitNumber?.takeIf { it > 0 && n.eventType in ROUNDABOUTS }?.let { if (it == 1) c.getString(R.string.nav_exit_first) else c.getString(R.string.nav_exit_n, it) }.orEmpty())
        small.visibility = if (onRoad) View.GONE else View.VISIBLE
        arrow.set(n); say(short, far)
        trip.text = trip(n)
    }

    private fun say(v: android.widget.TextView, t: String) { if (v.text.toString() != t) v.text = t; v.visibility = if (t.isEmpty()) View.GONE else View.VISIBLE }

    private fun trip(n: NavRepo.Nav): CharSequence {
        val out = SpannableStringBuilder()
        fun add(t: String, color: Int) {
            if (out.isNotEmpty()) out.append("     ")
            val from = out.length; out.append(t); out.setSpan(ForegroundColorSpan(color), from, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        n.arrival.takeIf { it.isNotBlank() }?.let { add(c.getString(R.string.nav_arrival_at, it).replaceFirstChar(Char::uppercaseChar), Better.TEXT) }
        n.totalSeconds?.takeIf { it > 0 }?.let { add(ChargeText.minutes(c, (it + 59) / 60), Better.SUB) }
        n.totalMeters?.takeIf { it > 0 }?.let { add(Units.navDistance(c, it), Better.SUB) }
        n.arrivalBattery?.let { add(c.getString(R.string.nav_battery, it), if (it < 10) Better.WARM else if (it < 20) Better.AMBER else Better.TEAL) }
        return out
    }

    private companion object {
        val ROUNDABOUTS = setOf(NavRepo.Turn.ROUNDABOUT, NavRepo.Turn.ROUNDABOUT_ENTER, NavRepo.Turn.ROUNDABOUT_EXIT)
    }
}