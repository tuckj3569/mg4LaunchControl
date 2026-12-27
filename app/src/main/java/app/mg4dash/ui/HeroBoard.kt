package app.mg4dash.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

/**
 * A page with the 3D car (Vehicle, Energy): the car large in its dark studio ([stage]), one glass card on its left whose [pages] change
 * with a swipe or their icon, and [under] below the car.
 */
internal class HeroBoard(private val a: AppCompatActivity, val stage: HeroStage, val pages: List<Page>, private val under: View, private val underDp: Int = 52) {
    class Page(val icon: Int, val title: Int, val view: View)

    private val k = Kit(a)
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
    val card = SwipeBox(a, vertical = false) { open(Math.floorMod(index + it, pages.size)) }
    var index = 0
        private set
    /** Another page is open. */
    var opened: () -> Unit = {}
    /** The room left for the car, beside the card and over the bar. */
    val room = FrameLayout(a)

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
        icons.forEachIndexed { n, v ->
            v.isSelected = n == i
            v.setColorFilter(k.color(if (n == i) app.mg4dash.R.color.text_value else app.mg4dash.R.color.text_sub)); v.alpha = if (n == i) 1f else .55f
            v.background = if (n == i) HeroGlass.tile(a, false) else null
        }
        opened()
    }

    fun openPage(title: Int) { pages.indexOfFirst { it.title == title }.takeIf { it >= 0 }?.let(::open) }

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
        under.minimumHeight = k.dp(underDp)
        room.addView(under, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        body.addView(room, k.lp(0, -1, 1f, l = 8))
        room.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (l != ol || t != ot || r != or || b != ob) room.post { aim() } }
        open(0)
    }

    /** The car in the room left, over what is under it. */
    private fun aim() {
        if (room.width <= 0 || stage.height <= 0) return
        val at = IntArray(2).also(room::getLocationInWindow); val here = IntArray(2).also(stage::getLocationInWindow)
        val left = at[0] - here[0]; val bottom = at[1] - here[1] + room.height - k.dp(underDp)
        stage.place(left, room.width, stage.height - bottom, false)
    }

    companion object {
        const val CARD_W = 440
        const val CARD_H = 480
    }
}
