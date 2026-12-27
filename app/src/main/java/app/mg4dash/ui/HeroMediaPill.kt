package app.mg4dash.ui

import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import app.mg4dash.R
import app.mg4dash.media.MediaHub
import app.mg4dash.pages.SoundActivity
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs

/** What is playing, in a thin capsule on the car's half: gone when nothing is. */
class HeroMediaPill(private val a: AppCompatActivity) {
    private val kit = Kit(a)
    val view = kit.row().apply {
        background = HeroGlass.of(a, 32, 0xB0); visibility = View.GONE
        setPadding(kit.dp(8), kit.dp(6), kit.dp(8), kit.dp(6))
    }
    private val art = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    internal val title = kit.text("", 22f).apply { ellipsize = android.text.TextUtils.TruncateAt.END; gravity = Gravity.CENTER_VERTICAL }
    private val play = button(R.drawable.ic_play, R.string.hero_play) { MediaHub.playPause() }

    init {
        val info = kit.row().apply {
            isClickable = true
            addView(art, kit.lp(kit.dp(44), kit.dp(44)))
            addView(title, kit.lp(0, -1, 1f, l = 12, r = 8))
            setOnClickListener { open() }
            setOnLongClickListener { a.startActivity(Intent(a, SoundActivity::class.java)); true }
        }
        view.addView(info, kit.lp(0, -1, 1f))
        view.addView(button(R.drawable.ic_prev, R.string.cd_prev) { MediaHub.previous() }, kit.lp(kit.dp(56), -1))
        view.addView(play, kit.lp(kit.dp(56), -1))
        view.addView(button(R.drawable.ic_next, R.string.cd_next) { MediaHub.next() }, kit.lp(kit.dp(56), -1))
    }

    private fun button(icon: Int, name: Int, onClick: () -> Unit) = ImageButton(a).apply {
        setImageResource(icon); setColorFilter(Themes.color(a, R.color.icon)); background = null
        scaleType = ImageView.ScaleType.FIT_CENTER; val p = kit.dp(10); setPadding(p, p, p, p)
        contentDescription = a.getString(name)
        setOnClickListener { onClick() }
    }

    private fun open() {
        if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return
        when (val t = MediaHub.tapTarget()) {
            is MediaHub.Tap.Open -> Apps.open(a, t.cn, "Media")
            MediaHub.Tap.Radio -> Apps.open(a, Apps.RADIO, "Radio")
            MediaHub.Tap.Web, MediaHub.Tap.Nothing -> app.mg4dash.system.Log.i("Media", "capsule touched: nothing to open for this source")
        }
    }

    fun render(m: MediaHub.NowPlaying) {
        view.visibility = if (m.available) View.VISIBLE else View.GONE
        if (!m.available) return
        val text = listOf(m.title.ifEmpty { m.source }, m.artist).filter { it.isNotBlank() }.joinToString(" · ")
        if (title.text.toString() != text) title.text = text
        val picture = m.art.takeUnless { Prefs(a).mediaHideArt }
        art.visibility = if (picture == null) View.GONE else View.VISIBLE
        art.setImageBitmap(picture)
        play.setImageResource(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play)
    }
}
