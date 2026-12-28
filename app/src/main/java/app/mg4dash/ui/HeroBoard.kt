package app.mg4dash.ui

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import java.util.Locale

/**
 * A Hero page (Vehicle, Climate, Energy): full-screen backdrop ([backdrop] — a 3D [HeroStage] or widescreen dash),
 * one smoked-glass card on the left whose [pages] change with a swipe or labeled bottom tabs,
 * an optional central [top] switcher pill above the stage, and [under] below the stage.
 */
internal class HeroBoard(
    private val a: AppCompatActivity,
    val stage: HeroStage?,
    val pages: List<Page>,
    private val under: View,
    private val underDp: Int = 52,
    private val top: View? = null,
    private val backdrop: View = requireNotNull(stage) { "stage or backdrop required" },
    /** Optional alternate left-slot card (e.g. Tyres · Chrono when Gauges 3-panel mode is open). */
    private val altLeft: View? = null,
    /** Optional right-side matching card (e.g. full-height Live Gauge in 3-panel Gauges mode). */
    private val rightPanel: View? = null,
) {
    /** [shortLabel]: short 1-word label shown under the icon in the card's bottom tab strip (defaults to [title]). */
    class Page(val icon: Int, val title: Int, val view: View, val shortLabel: Int = title)

    private val k = Kit(a)
    private val title = k.title("")
    private val holder = FrameLayout(a)

    private inner class Tab(val icon: ImageView, val label: TextView, val view: LinearLayout)

    private val tabs = pages.mapIndexed { i, p ->
        val img = ImageView(a).apply {
            setImageResource(p.icon); scaleType = ImageView.ScaleType.FIT_CENTER
        }
        val txt = TextView(a).apply {
            text = a.getString(p.shortLabel)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (pages.size >= 6) 12f else 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val box = k.column().apply {
            gravity = Gravity.CENTER
            setPadding(k.dp(2), k.dp(5), k.dp(2), k.dp(4))
            contentDescription = a.getString(p.title)
            isClickable = true; isFocusable = true
            addView(img, k.lp(k.dp(20), k.dp(20)))
            addView(txt, k.lp(-1, -2, t = 2))
            setOnClickListener { open(i) }
        }
        Tab(img, txt, box)
    }

    val card = SwipeBox(a, vertical = false) { open(Math.floorMod(index + it, pages.size)) }
    var index = 0
        private set
    /** Another page is open. */
    var opened: () -> Unit = {}
    /** The room left for the stage (3D car, Gauges, or widescreen dash), beside the card and over the bar. */
    val room = FrameLayout(a)
    /** Optional fixed inset on left/right (px) when left/right cards are mounted as overlays inside [room]. */
    var stageInsetLeft = 0
    var stageInsetRight = 0

    /** The page [i], from the side the finger brings it from. */
    fun open(i: Int) {
        val by = Integer.signum(i - index)
        index = i
        title.text = a.getString(pages[i].title).uppercase(Locale.getDefault())
        pages.forEachIndexed { n, p -> p.view.animate().cancel(); p.view.translationX = 0f; p.view.alpha = 1f; p.view.visibility = if (n == i) View.VISIBLE else View.INVISIBLE }
        if (by != 0 && card.isShown) pages[i].view.let { v ->
            v.translationX = by * k.dp(48).toFloat(); v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setDuration(180).start()
        }
        tabs.forEachIndexed { n, t ->
            val selected = n == i
            t.view.isSelected = selected
            val fg = k.color(if (selected) R.color.text_value else R.color.text_sub)
            t.icon.setColorFilter(fg); t.label.setTextColor(fg)
            t.view.alpha = if (selected) 1f else .62f
            t.view.background = if (selected) HeroGlass.tile(a, false) else null
        }
        opened()
    }

    fun openPage(title: Int) { pages.indexOfFirst { it.title == title }.takeIf { it >= 0 }?.let(::open) }

    fun mount(body: LinearLayout) {
        // The studio / widescreen dash behind the whole page, the bar included
        val content = a.findViewById<ViewGroup>(android.R.id.content)
        content.getChildAt(0).background = null
        content.addView(backdrop, 0, FrameLayout.LayoutParams(-1, -1))

        val inside = k.column().apply {
            background = HeroGlass.of(a)
            setPadding(k.dp(20), k.dp(16), k.dp(20), k.dp(10))
            addView(title, k.lp(-1, -2))
            for (p in pages) holder.addView(p.view, FrameLayout.LayoutParams(-1, -1))
            addView(holder, k.lp(-1, 0, 1f, t = 12))
            val tabRow = k.row().also { r -> tabs.forEach { r.addView(it.view, k.lp(0, -1, 1f)) } }
            MinText.exempt(tabRow)
            addView(tabRow, k.lp(-1, k.dp(54), t = 8))
        }
        card.addView(inside, FrameLayout.LayoutParams(-1, -1))
        body.gravity = Gravity.CENTER_VERTICAL
        if (altLeft != null) {
            // Overlay mode: room stays permanently full-width so switching pills causes zero layout passes or camera snaps.
            room.addView(altLeft, FrameLayout.LayoutParams(k.dp(CARD_W), k.dp(CARD_H), Gravity.START or Gravity.CENTER_VERTICAL).apply {
                leftMargin = k.dp(8)
            })
            rightPanel?.let { rp ->
                room.addView(rp, FrameLayout.LayoutParams(k.dp(CARD_W), k.dp(CARD_H), Gravity.END or Gravity.CENTER_VERTICAL).apply {
                    rightMargin = k.dp(8)
                })
            }
            top?.let { t ->
                room.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = k.dp(4) })
            }
            under.minimumHeight = k.dp(underDp)
            room.addView(under, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            body.addView(room, k.lp(0, -1, 1f))
        } else {
            body.addView(card, k.lp(k.dp(CARD_W), k.dp(CARD_H)))
            top?.let { t ->
                room.addView(t, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = k.dp(4) })
            }
            under.minimumHeight = k.dp(underDp)
            room.addView(under, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
            body.addView(room, k.lp(0, -1, 1f, l = 8))
            rightPanel?.let { rp ->
                body.addView(rp, k.lp(k.dp(CARD_W), k.dp(CARD_H), l = 8))
            }
        }
        room.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (l != ol || t != ot || r != or || b != ob) room.post { aim() } }
        open(0)
    }

    /** Re-aims the 3D stage into the current [room] bounds (used when toggling right panel / drift mode). */
    internal fun aim(animate: Boolean = false) {
        val st = stage ?: return
        if (room.width <= 0 || st.height <= 0) return
        val at = IntArray(2).also(room::getLocationInWindow); val here = IntArray(2).also(st::getLocationInWindow)
        val left = (at[0] - here[0]) + stageInsetLeft
        val usableW = (room.width - stageInsetLeft - stageInsetRight).coerceAtLeast(k.dp(240))
        val topRoom = if (top != null) (at[1] - here[1] + k.dp(TOP_DP)).coerceAtLeast(0) else 0
        val bottom = at[1] - here[1] + room.height - k.dp(underDp)
        st.place(left, usableW, st.height - bottom, animate, topRoom)
    }

    companion object {
        /** The bar over a board's cards. */
        private const val TOP_DP = 56
        const val CARD_W = 440
        const val CARD_H = 480
    }
}
