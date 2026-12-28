package app.mg4dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.energy.ChargeLimit
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.showroom.EnergyCar
import app.mg4dash.ui.LimitBar
import app.mg4dash.ui.LimitDrag
import app.mg4dash.ui.SimplePages.Page
import app.mg4dash.ui.Themes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The charge limit slid with a finger along the batteries of the Simple home and of the Energy pages, its value in a
 * bubble (22/12): the touches go through the whole window, as on the car.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class ChargeLimitDragTest : ChargeLimitBase() {
    @Before fun aSixtyFour() = battery(64)

    /** A finger on the handle of [host]'s battery, [off] px beside it and [low] px under its middle. */
    private inner class Finger(val a: Activity, val host: View, val drag: LimitDrag, val off: Float = 0f, val low: Float = 0f) {
        private val t0 = SystemClock.uptimeMillis()
        private var x = at(host).left + drag.x + off
        val y get() = at(host).top + drag.y + low
        private fun send(action: Int): Finger {
            val e = MotionEvent.obtain(t0, SystemClock.uptimeMillis(), action, x, y, 0)
            a.dispatchTouchEvent(e); e.recycle(); bench.idle(1)
            return this
        }
        fun down() = send(MotionEvent.ACTION_DOWN)
        /** Slid little by little, the handle to [percent]. */
        fun to(percent: Float): Finger {
            val from = x; val end = at(host).left + drag.xOf(percent) + off
            for (i in 1..8) { x = from + (end - from) * i / 8; send(MotionEvent.ACTION_MOVE) }
            return this
        }
        fun up() = send(MotionEvent.ACTION_UP)
        fun cancel() = send(MotionEvent.ACTION_CANCEL)
    }

    /** The bubble says [percent], over the finger, its point over the handle, whole on the screen. */
    private fun checkBubble(f: Finger, percent: Int) {
        assertEquals(percent, f.drag.held)
        val b = f.drag.bubble!!
        assertEquals("$percent %", b.text)
        assertNotNull("over the window", b.parent); assertEquals(1f, b.alpha, 0f)
        assertEquals("over the handle", at(f.host).left + f.drag.x, b.translationX + b.pivotX, 1f)
        val point = b.translationY + b.pivotY
        assertTrue("clear of the finger: $point, ${f.y}", point <= f.y - 40 && point <= at(f.host).top + f.drag.y - 40)
        assertTrue("whole on the screen", b.translationX >= 0 && b.translationX + b.width <= 1920 && b.translationY >= 0)
    }

    /** The page the last touch opened. */
    private fun started(a: Activity): String? = shadowOf(a).nextStartedActivity?.component?.className
    private fun forgetStarted(a: Activity) { while (shadowOf(a).nextStartedActivity != null) { /* what the home opens by itself */ } }

    /** The Simple home on its Energy page once it shows the car's [percent], and its batteries. */
    private fun homeAt(percent: Int, plugged: Boolean = false, edit: android.content.SharedPreferences.Editor.() -> Unit = {}): Pair<MainActivity, List<LimitBar>> {
        car(percent)
        val a = energyHome(plugged, edit); val found = bars(a)
        assertEquals(if (plugged) 2 else 1, found.size)
        waitFor("the car's limit") { found.all { it.drag.limit == percent } }
        forgetStarted(a)
        return a to found
    }

    // ── The Simple home ──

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

    // ── The Energy pages: their button stays ──

    @Test fun alongTheEnergyPagesBattery() {
        for (side in listOf(true, false)) {
            car(80)
            val a = energy(side = side); val limit = limitOf(a)!!; val drawn = field(a, "energyCar") as EnergyCar
            waitFor("the car's limit, side bar $side") { limit.value == "80 %" && drawn.limit == 80 }
            settle(a)
            val f = Finger(a, drawn, drawn.drag, off = -12f, low = 16f).down(); checkBubble(f, 80)
            f.to(60f); checkBubble(f, 60)
            assertEquals("its button still", "80 %", limit.value); assertEquals(80, ChargeLimit.read())
            f.up()
            assertEquals(60, drawn.limit); assertEquals("its button at once", "60 %", limit.value)
            assertEquals(a.getString(R.string.sr_car_stops_at, 60), limit.note.text.toString())
            waitFor("sent, side bar $side") { ChargeLimit.read() == 60 }
            choose(limit.button, 90)
            assertEquals("the handle follows the window", 90, drawn.limit)
            waitFor("sent too") { ChargeLimit.read() == 90 }
            // The car away from its battery's handle: nothing
            assertNull(Finger(a, drawn, drawn.drag, off = -150f).down().to(100f).drag.held)
            assertEquals(90, drawn.limit)
            // To the end, and back from it
            Finger(a, drawn, drawn.drag).down().to(100f).up(); waitFor("100 %") { ChargeLimit.read() == 100 }
            assertEquals(a.getString(R.string.en_no_limit), limit.note.text.toString()); assertEquals(100, drawn.limit)
            Finger(a, drawn, drawn.drag).down().to(70f).up(); waitFor("70 %") { ChargeLimit.read() == 70 }
            close()
        }
    }

    @Test fun alongTheSimpleEnergyPagesBattery() {
        car(80)
        val a = energy(simple = true); val drawn = field(a, "energyCar") as EnergyCar
        val line = (field(a, "limitTitle") as TextView).parent as View
        fun said() = all(line).filterIsInstance<TextView>().map { it.text.toString() }.firstOrNull { it.endsWith(" %") }
        waitFor("the car's limit") { said() == "80 %" && drawn.limit == 80 }
        settle(a)
        val f = Finger(a, drawn, drawn.drag, low = 16f).down().to(50f); checkBubble(f, 50)
        assertEquals("80 %", said()); assertEquals(80, ChargeLimit.read())
        f.up()
        assertEquals("said at once", "50 %", said())
        waitFor("sent") { ChargeLimit.read() == 50 }
    }

    @Test fun noHandleOnAFiftyOnesEnergyPages() {
        battery(51); car(80)
        for (simple in listOf(false, true)) {
            val a = energy(simple); val drawn = field(a, "energyCar") as EnergyCar
            repeat(4) { settle(a); Thread.sleep(20) }
            assertEquals(0, drawn.limit); assertFalse(drawn.drag.movable)
            assertNull(Finger(a, drawn, drawn.drag, off = 200f).down().drag.held)
            close()
        }
    }
}
