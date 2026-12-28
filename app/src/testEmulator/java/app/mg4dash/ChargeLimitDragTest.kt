package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import app.mg4dash.ui.LimitBar
import app.mg4dash.ui.LimitDrag
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The charge limit on a battery's bar (22/12): its handle, and the bubble of its value while a finger slides it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class ChargeLimitDragTest : ChargeLimitBase() {
    /** What it covers is seen a little through it (the owner, 22/12), not through its figure. */
    @Test fun theBubbleIsALittleSeeThrough() {
        val b = LimitDrag.Bubble(c).apply { text = "80 %" }
        val (black, white) = listOf(Color.BLACK, Color.WHITE).map { under ->
            Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888).also { it.eraseColor(under); b.draw(Canvas(it)) }
        }
        val x = (b.pivotX + 62).toInt(); val y = (b.pivotY - 52).toInt()
        val seen = Color.red(white.getPixel(x, y)) - Color.red(black.getPixel(x, y))
        assertEquals("black and white under it, $seen levels apart", 255 * (1 - LimitDrag.SOLID), seen.toFloat(), 3f)
        assertTrue("$seen", seen in 20..60)
        // Its figure found over the black, where nothing else is as light
        val words = Themes.color(c, R.color.text_value)
        val figure = (0 until b.width * b.height).map { it % b.width to it / b.width }.filter { (i, j) -> black.getPixel(i, j) == words }
        assertTrue("its figure, ${figure.size} px", figure.size > 200)
        assertTrue("whole over the white too", figure.all { (i, j) -> white.getPixel(i, j) == words })
    }

    /** The bar cut around its handle; whole under a line that is not one. */
    @Test fun theHandleAsDrawn() {
        fun drawn(movable: Boolean): Bitmap {
            val bar = LimitBar(c).apply { show(62, 50, charging = false, movable = movable); layout(0, 0, 500, LimitBar.HEIGHT) }
            return Bitmap.createBitmap(500, LimitBar.HEIGHT, Bitmap.Config.ARGB_8888).also { bar.draw(Canvas(it)) }
        }
        val fill = Themes.color(c, R.color.accent_energy); val line = Themes.color(c, R.color.text_value); val off = Themes.color(c, R.color.gauge_off)
        val handle = drawn(true); val mark = drawn(false); val middle = LimitBar.HEIGHT / 2
        for ((name, b) in listOf("handle" to handle, "line" to mark)) {
            assertEquals(name, fill, b.getPixel(200, middle)); assertEquals(name, fill, b.getPixel(300, middle)); assertEquals(name, off, b.getPixel(400, middle))
            assertEquals("$name, taller than the bar", line, b.getPixel(250, 3)); assertEquals(name, line, b.getPixel(250, middle))
        }
        assertEquals("cut on its left", 0, handle.getPixel(243, middle)); assertEquals("and on its right", 0, handle.getPixel(256, middle))
        assertEquals(fill, mark.getPixel(243, middle)); assertEquals(fill, mark.getPixel(256, middle))
    }
}
