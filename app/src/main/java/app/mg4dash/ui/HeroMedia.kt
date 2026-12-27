package app.mg4dash.ui

import android.content.Intent
import android.text.TextUtils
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

/** What is playing, on the 3D Vehicle page's card: its picture, its words, the three keys and the sound's page. */
class HeroMedia(private val a: AppCompatActivity) {
    private val k = Kit(a)
    private val art = ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = HeroGlass.tile(a, false) }
    internal val title = k.text("", 26f).apply { ellipsize = TextUtils.TruncateAt.END }
    private val artist = k.text("", 20f, R.color.text_sub).apply { ellipsize = TextUtils.TruncateAt.END }
    private val previous = key(R.drawable.ic_prev, R.string.cd_prev) { MediaHub.previous() }
    private val play = key(R.drawable.ic_play, R.string.hero_play) { MediaHub.playPause() }
    private val next = key(R.drawable.ic_next, R.string.cd_next) { MediaHub.next() }

    val view = k.column().apply {
        addView(k.row().also { r ->
            r.isClickable = true
            r.addView(art, k.lp(k.dp(84), k.dp(84)))
            r.addView(k.column().also { it.addView(title, k.lp(-1, -2)); it.addView(artist, k.lp(-1, -2, t = 6)) }, k.lp(0, -2, 1f, l = 16))
            r.setOnClickListener { open() }
        }, k.lp(-1, 0, 1f))
        addView(k.row().also { r ->
            for (v in listOf(previous, play, next)) r.addView(v, k.lp(k.dp(72), -1))
            r.addView(View(a), k.lp(0, 1, 1f))
            r.addView(key(R.drawable.ic_sound_on, R.string.vh_sound) { a.startActivity(Intent(a, SoundActivity::class.java)) }, k.lp(k.dp(72), -1))
        }, k.lp(-1, k.dp(60), t = 6))
    }

    private fun key(icon: Int, name: Int, onClick: () -> Unit) = ImageButton(a).apply {
        setImageResource(icon); setColorFilter(k.color(R.color.text_value)); background = null
        scaleType = ImageView.ScaleType.FIT_CENTER; val p = k.dp(14); setPadding(p, p, p, p)
        contentDescription = a.getString(name)
        setOnClickListener { onClick() }
    }

    private fun open() {
        if (MediaHub.openCarPlayNowPlaying() || MediaHub.openServiceMediaApp()) return
        when (val t = MediaHub.tapTarget()) {
            is MediaHub.Tap.Open -> Apps.open(a, t.cn, "Media")
            MediaHub.Tap.Radio -> Apps.open(a, Apps.RADIO, "Radio")
            MediaHub.Tap.Web, MediaHub.Tap.Nothing -> app.mg4dash.system.Log.i("Media", "card touched: nothing to open for this source")
        }
    }

    fun render(m: MediaHub.NowPlaying) {
        title.text = if (m.available) m.title.ifEmpty { m.source } else a.getString(R.string.hero_silent)
        artist.text = if (m.available) m.artist else ""
        artist.visibility = if (artist.text.isNullOrBlank()) View.GONE else View.VISIBLE
        val picture = m.art.takeIf { m.available && !Prefs(a).mediaHideArt }
        if (picture != null) { art.setImageBitmap(picture); art.clearColorFilter(); art.setPadding(0, 0, 0, 0) }
        else { art.setImageResource(R.drawable.ic_music); art.setColorFilter(k.color(R.color.text_sub)); val p = k.dp(24); art.setPadding(p, p, p, p) }
        play.setImageResource(if (m.available && m.playing) R.drawable.ic_pause else R.drawable.ic_play)
        for (v in listOf(previous, play, next)) { v.isEnabled = m.available; v.alpha = if (m.available) 1f else .35f }
    }
}
