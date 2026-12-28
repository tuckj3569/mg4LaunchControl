package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaMetadata
import android.os.Looper
import android.view.View
import app.mg4dash.media.MediaHub
import app.mg4dash.system.Prefs
import app.mg4dash.ui.MediaStyle
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit

/** FM station logos sent by Radio Dash (#210): never taken for a blank thumbnail, shown like any cover. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class MediaLogoTest {
    private fun plain(colour: Int, size: Int = 200) = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }
    private fun md(art: Bitmap?, kind: String?) = MediaMetadata.Builder().apply {
        putString(MediaMetadata.METADATA_KEY_TITLE, "FM 87.80")
        art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) }
        kind?.let { putString(MediaHub.ART_KIND, it) }
    }.build()

    @Test fun aOneColourLogoIsKeptOnlyWhenMarkedAsALogo() {
        val (logo, isLogo) = MediaHub.sessionArt(md(plain(Color.WHITE), "logo"))
        assertNotNull(logo); assertTrue(isLogo)
        val (thumb, notLogo) = MediaHub.sessionArt(md(plain(Color.WHITE), null))
        assertNull("blank Bluetooth thumbnail (#36)", thumb); assertFalse(notLogo)
        val (cover, coverLogo) = MediaHub.sessionArt(md(plain(Color.WHITE), "cover"))
        assertNull(cover); assertFalse(coverLogo)
    }

    /**
     * MG4Radio 1.6.6: in DAB+ the station's logo comes as a cover, unmarked, on its background. On an almost black one, a
     * wide logo with a gap in its middle is a blank thumbnail for MG4Dash, and its background black bands to remove: MG4Radio
     * adds a little blue to the first and last lines and to one point (its LogoBack.asCover), and it is shown whole.
     */
    @Test fun aDabLogoSentAsACoverIsShownWhole() {
        val bare = plain(0xFF0B0E14.toInt(), 320).apply {
            for (y in 130 until 190) for (x in 10 until 310) if (x !in 140..180 && x / 12 % 2 == 0) setPixel(x, y, 0xFFE30613.toInt())
        }
        val frames = listOf(600 to 300, 900 to 400, 400 to 400)
        assertNull("without the retouch, not shown", MediaHub.sessionArt(md(bare, null)).first)
        assertTrue("nor whole", frames.all { (w, h) -> w == h || MediaStyle.cropBars(bare, w, h).height < 320 })
        val sent = bare.copy(Bitmap.Config.ARGB_8888, true).apply {
            for (x in 0 until 320) { setPixel(x, 0, 0xFF0B0E28.toInt()); setPixel(x, 319, 0xFF0B0E28.toInt()) }
            setPixel(80, 80, 0xFF0B0E24.toInt())
        }
        val (art, logo) = MediaHub.sessionArt(md(sent, null))
        assertSame(sent, art); assertFalse("a cover, large", logo)
        assertFalse(MediaStyle.isBlank(sent))
        frames.forEach { (w, h) -> assertSame("$w x $h", sent, MediaStyle.cropBars(sent, w, h)) }
    }

    @Test fun theLogoFlagGoesWithThePicture() {
        val logo = plain(Color.RED)
        val before = MediaHub.NowPlaying(available = true, art = logo, artLogo = true)
        // The session publishes metadata without a picture
        val (none, noneLogo) = MediaHub.sessionArt(md(null, "logo"))
        assertNull(none); assertFalse(noneLogo)
        assertEquals(null to false, MediaHub.keptArt(none, noneLogo, before, sameTrack = false))
        // Same station still: the logo stays, still a logo
        val kept = MediaHub.keptArt(none, noneLogo, before, sameTrack = true)
        assertSame(logo, kept.first); assertTrue(kept.second)
        // A new cover replaces it: no longer a logo
        val cover = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        assertEquals(cover to false, MediaHub.keptArt(cover, false, before, sameTrack = true))
    }

    @Test fun aDabStationKeepsItsPictureWhenTheRadioTextChanges() {
        val radio = "com.saicmotor.radio"
        val before = MediaHub.NowPlaying(available = true, packageName = radio, title = "STATION", artist = "Song A", art = plain(Color.RED), artLogo = true)
        assertTrue(MediaHub.samePicture(radio, false, before, "STATION", "Song B", "STATION|Song A"))
        assertFalse("another station", MediaHub.samePicture(radio, false, before, "OTHER", "Song B", "STATION|Song A"))
        assertFalse("FM keeps the track rule", MediaHub.samePicture(radio, true, before.copy(analog = true), "STATION", "Song B", "STATION|Song A"))
        assertFalse("from another source", MediaHub.samePicture(radio, false, before.copy(packageName = "x"), "STATION", "Song B", null))
        assertTrue("same track elsewhere", MediaHub.samePicture("x", false, before, "T", "A", "T|A"))
        assertFalse(MediaHub.samePicture("x", false, before, "T", "B", "T|A"))
    }

    @Test fun seeThroughPartsTakeTheBackground() {
        val logo = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).apply { setPixel(5, 5, Color.RED) }
        val out = MediaStyle.onBackground(logo, Color.BLUE)
        assertEquals(Color.BLUE, out.getPixel(0, 0))
        assertEquals(Color.RED, out.getPixel(5, 5))
        assertSame("once per logo", out, MediaStyle.onBackground(logo, Color.BLUE))
    }

    /** RTL's shape (1991 × 1288) in a 320 square with see-through margins, a marker in each corner of the visible part. */
    private fun rtlLike(): Bitmap = Bitmap.createBitmap(320, 320, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint()
        val h = 320 * 1288 / 1991; val top = (320 - h) / 2
        p.color = 0xFFE00D1D.toInt(); c.drawRect(0f, top.toFloat(), 320f, (top + h).toFloat(), p)
        p.color = Color.GREEN
        for ((x, y) in listOf(0 to top, 300 to top, 0 to top + h - 20, 300 to top + h - 20)) c.drawRect(x.toFloat(), y.toFloat(), x + 20f, y + 20f, p)
    }

    @Test fun aLogoLosesItsEmptyMarginsAndIsNeverCropped() {
        val src = rtlLike()
        val logo = MediaStyle.logo(src)
        assertEquals(320, logo.art.width); assertEquals(320 * 1288 / 1991, logo.art.height)
        assertNull("green corner marks: not one colour all around, not a plate", logo.shape.plate)
        assertSame("once per logo", logo, MediaStyle.logo(src))
        val letters = Bitmap.createBitmap(100, 50, Bitmap.Config.ARGB_8888).apply { for (x in 10 until 30) for (y in 5 until 45) setPixel(x, y, 0xFFE00D1D.toInt()) }
        val l = MediaStyle.logo(letters)
        assertEquals(20, l.art.width); assertEquals(40, l.art.height)
        // A hollow logo keeps its see-through middle: the panel shows there
        val hollow = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 60) for (y in 0 until 60) if (x < 6 || y < 6 || x > 53 || y > 53) setPixel(x, y, Color.RED) }
        assertEquals(0, Color.alpha(MediaStyle.logo(hollow).art.getPixel(30, 30)))
    }

    /** The background chosen with LogoBack on the panel's colour (14/12): plate, the panel, white or almost black. */
    @Test fun backingKinds() {
        val panel = 0xFF0A1024.toInt()
        val plate = Bitmap.createBitmap(200, 120, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFFE00D1D.toInt()); for (x in 60 until 140) for (y in 40 until 80) setPixel(x, y, Color.WHITE) }
        assertEquals(MediaStyle.Companion.Backing.PLATE to 0xFFE00D1D.toInt(), MediaStyle.backing(MediaStyle.logo(plate), panel))
        assertEquals(MediaStyle.Companion.Backing.THEME to panel, MediaStyle.backing(MediaStyle.logo(seeThroughLetters()), panel))
        val navy = seeThroughLetters().apply { for (x in 0 until width) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 0) setPixel(x, y, 0xFF1A2B5C.toInt()) }
        assertEquals(MediaStyle.Companion.Backing.SOLID to Color.WHITE, MediaStyle.backing(MediaStyle.logo(navy), panel))
        val white = seeThroughLetters().apply { for (x in 0 until width) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 0) setPixel(x, y, Color.WHITE) }
        assertEquals(MediaStyle.Companion.Backing.SOLID to 0xFF0B0E14.toInt(), MediaStyle.backing(MediaStyle.logo(white), Color.WHITE))
    }

    @Test fun buttonColourFromALogoStaysReadable() {
        // White background logo with a red mark: the button takes the red, lifted (as for covers), never the white
        val logo = plain(Color.WHITE).apply { for (x in 20 until 80) for (y in 20 until 80) setPixel(x, y, 0xFFB00020.toInt()) }
        val vivid = MediaStyle.vividColor(MediaStyle.onBackground(logo, Color.BLACK))!!
        val hsv = FloatArray(3).also { Color.colorToHSV(vivid, it) }
        assertTrue(hsv[0] < 20f || hsv[0] > 340f); assertTrue(hsv[1] >= .65f && hsv[2] >= .85f)
        // Black, white or grey only (a see-through monochrome logo on the dark background): no colour, the theme's accent
        val grey = Bitmap.createBitmap(60, 20, Bitmap.Config.ARGB_8888).apply { for (x in 0 until 30) for (y in 0 until 20) setPixel(x, y, Color.WHITE) }
        assertNull(MediaStyle.vividColor(MediaStyle.onBackground(grey, 0xFF0B0E14.toInt())))
    }

    /** Home render with [now]; the media card's bounds on the screen. */
    private fun home(theme: Int, now: MediaHub.NowPlaying): Pair<Bitmap, android.graphics.Rect> {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = now
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        val bmp = Bitmap.createBitmap(1920, 720, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val card = a.findViewById<View>(R.id.mediaCard)
        val at = IntArray(2); card.getLocationInWindow(at)
        a.finish()
        return bmp to android.graphics.Rect(at[0], at[1], at[0] + card.width, at[1] + card.height)
    }

    /** The texts' places, colours and the darkening of a card showing [now]. */
    private data class Look(val title: Int, val sub: Int, val rds: Int, val titleColour: Int, val rdsColour: Int, val shade: Int, val alpha: Int, val value: Int,
        val subColour: Int = 0, val subSize: Float = 0f, val titleSize: Float = 0f, val scale: android.widget.ImageView.ScaleType? = null, val logoBox: android.graphics.RectF? = null)
    private fun look(theme: Int, now: MediaHub.NowPlaying, style: Int = 0): Look {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).putInt("fm_logo_style", style).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = now
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val title = a.findViewById<android.widget.TextView>(R.id.mediaTitle)
        val column = title.parent as android.view.ViewGroup
        val sub = column.getChildAt(column.indexOfChild(title) + 1)
        val rds = column.getChildAt(column.indexOfChild(title) + 2) as android.widget.TextView
        fun y(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[1]
        val ms = MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle
        val shade = MediaStyle::class.java.getDeclaredField("shade").apply { isAccessible = true }.get(ms) as View
        val picture = MediaStyle::class.java.getDeclaredField("picture").apply { isAccessible = true }.get(ms) as android.widget.ImageView
        val out = Look(y(title), y(sub), y(rds), title.currentTextColor, rds.currentTextColor, shade.visibility, picture.imageAlpha, Themes.color(a, R.color.text_value),
            (sub as? android.widget.TextView)?.currentTextColor ?: 0, (sub as? android.widget.TextView)?.textSize ?: 0f, title.textSize, picture.scaleType, ms.logoBox?.let { android.graphics.RectF(it) })
        a.finish()
        return out
    }

    /** A home with [now] in the layout [style], dark (1) or light (2); its media card set out at 1920 x 720. */
    private class Card(val a: MainActivity, val ms: MediaStyle) {
        fun <T> field(name: String): T = MediaStyle::class.java.getDeclaredField(name).apply { isAccessible = true }.get(ms) as T
        val picture get() = field<android.widget.ImageView>("picture")
        val fade get() = field<View>("fade")
        val shade get() = field<View>("shade")
        val title get() = a.findViewById<android.widget.TextView>(R.id.mediaTitle)
        val frame get() = picture.parent as View
        val panel get() = a.findViewById<View>(R.id.mediaCard)
        fun colours(v: View) = (v.background as android.graphics.drawable.GradientDrawable).colors!!.toList()
        fun shot(name: String) {
            val card = panel
            val b = Bitmap.createBitmap(card.width, card.height, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(MediaStyle.panelColor(a)); card.draw(this) }
            File(File("build/screenshots").apply { mkdirs() }, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun card(theme: Int, style: Int, now: MediaHub.NowPlaying): Card {
        val app = RuntimeEnvironment.getApplication()
        Prefs(app).raw.edit().clear().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", theme).putInt("fm_logo_style", style).commit()
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>).value = now
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        repeat(5) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1920, 720)
        repeat(3) { shadowOf(Looper.getMainLooper()).idleFor(200, TimeUnit.MILLISECONDS) }
        return Card(a, MainActivity::class.java.getDeclaredField("mediaStyle").apply { isAccessible = true }.get(a) as MediaStyle)
    }
    private fun fm(art: Bitmap) = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "Radio FM", title = "Radio Fictive",
        artist = "FM 98.20", radioText = "Le direct", playing = true, analog = true, art = art, artLogo = true)
    private fun recolour(b: Bitmap, c: Int) = b.copy(Bitmap.Config.ARGB_8888, true).apply {
        for (x in 0 until width) for (y in 0 until height) if (Color.alpha(getPixel(x, y)) > 0) setPixel(x, y, c) }
    private fun alphaOf(c: Int, rgb: Int) = (c shl 24) or (rgb and 0xFFFFFF)

    /** The cached DAB picture, loaded in the background, never covers a logo that arrived meanwhile. */
    @Test fun cachedDabArtNeverCoversALogo() {
        val f = MediaHub::class.java.getDeclaredField("_now").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val flow = f.get(MediaHub) as kotlinx.coroutines.flow.MutableStateFlow<MediaHub.NowPlaying>
        val base = MediaHub.NowPlaying(available = true, packageName = "com.saicmotor.radio", source = "DAB+", title = "FIP", artist = "6A", playing = true)
        val cached = plainPicture(); val logo = seeThroughLetters()
        flow.value = base.copy(art = logo, artLogo = true)
        MediaHub.applyCachedDabArt("FIP", cached)
        assertTrue("logo kept", flow.value.art === logo && flow.value.artLogo)
        flow.value = base
        MediaHub.applyCachedDabArt("FIP", cached)
        assertTrue("no image yet: the cached one", flow.value.art === cached && !flow.value.artLogo)
        flow.value = base.copy(title = "Autre")
        MediaHub.applyCachedDabArt("FIP", cached)
        assertNull("another station", flow.value.art)
    }

    /** A slideshow-like picture: opaque, varied (not blank). */
    private fun plainPicture(): Bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(); c.drawColor(0xFF3050A0.toInt()); p.color = 0xFFE0C020.toInt(); c.drawRect(60f, 40f, 260f, 200f, p)
    }

    /** See-through red letters, RTL-like, filling the picture edge to edge. */
    private fun seeThroughLetters(): Bitmap = Bitmap.createBitmap(398, 258, Bitmap.Config.ARGB_8888).also { b ->
        val c = Canvas(b); val p = Paint(); p.color = 0xFFE00D1D.toInt()
        c.drawRect(0f, 0f, 120f, 258f, p); c.drawRect(140f, 0f, 260f, 40f, p); c.drawRect(180f, 0f, 220f, 258f, p); c.drawRect(278f, 0f, 318f, 258f, p); c.drawRect(278f, 218f, 398f, 258f, p)
    }

}
