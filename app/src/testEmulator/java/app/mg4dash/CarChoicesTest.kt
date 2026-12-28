package app.mg4dash

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.mg4dash.showroom.Car3dModel
import app.mg4dash.showroom.CarLook
import app.mg4dash.showroom.CarPaint
import app.mg4dash.showroom.StyleWindow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** The 3D car's wheels, spoiler and paints of several colours: in the model, kept, and chosen in Colours and style. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CarChoicesTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    @After fun tearDown() = CarLook(ctx).stock()

    @Test fun `each choice has its parts, and nothing else is left out`() {
        val m = Car3dModel.get(ctx); val by = m.parts.filter { it.only != null }.groupBy { it.only!! }
        assertEquals(CarLook.Wheel.values().map { it.id }.toSet() + "spoiler" + "lip", by.keys)
        for (w in CarLook.Wheel.values()) {
            val on = by.getValue(w.id)
            // On the wheel itself: it turns and steers with it
            assertEquals(setOf("front_left", "front_right", "rear_left", "rear_right"), on.map { m.parts[it.parent].name }.toSet())
            assertTrue(on.all { p -> p.draws.sumOf { it.count } > 300 })
        }
        // A brake light in the roof's end either way
        for (end in listOf("spoiler", "lip")) assertEquals(1, by.getValue(end).count { p -> p.draws.any { it.use == Car3dModel.Use.BRAKE } && p.glows.size == 1 })
        // Drawn without them: the tyres and the body
        assertTrue(m.parts.filter { it.name == "front_left" || it.name == "body" }.all { it.only == null && it.draws.isNotEmpty() })
    }

    @Test fun `the choices are kept, and the car starts as it was`() {
        val look = CarLook(ctx)
        assertEquals(setOf("xp18", "spoiler"), look.parts)
        look.wheel = CarLook.Wheel.AERO17; look.spoiler = false
        assertEquals(setOf("aero17", "lip"), CarLook(ctx).parts)
        look.stock(); assertEquals(setOf("xp18", "spoiler"), look.parts)
    }

    @Test fun `a paint of several colours has a sample of several`() {
        val several = CarPaint.ALL.filter { it.pattern != CarPaint.Pattern.NONE }
        assertEquals("each pattern once", CarPaint.Pattern.values().drop(1), several.map { it.pattern }.sortedBy { it.ordinal })
        assertTrue(several.all { it.fun_ && it.swatch!!.size >= 4 })
        assertEquals(CarPaint.ALL.size, CarPaint.ALL.map { it.id }.toSet().size)
    }

    @Test fun `wheels and spoiler are chosen in the window, which says when it is there`() {
        val a = Robolectric.buildActivity(androidx.appcompat.app.AppCompatActivity::class.java).also { it.get().setTheme(R.style.Theme_MG4Launcher) }.setup().get()
        val look = CarLook(a); var painted = 0; val open = ArrayList<Boolean>()
        StyleWindow.show(a, look, open = { open += it }) { painted++ }
        val dialog = ShadowDialog.getLatestDialog()
        fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } }.orEmpty())
        fun touch(words: String) {
            val v = all(dialog.window!!.decorView).firstOrNull { it is TextView && it.isClickable && it.text.startsWith(words) }
            assertNotNull(words, v); v!!.performClick()
        }
        for (w in CarLook.Wheel.values()) { touch(a.getString(w.nameRes) + "\n" + a.getString(w.about)); assertEquals(w, look.wheel) }
        touch("No spoiler"); assertEquals(false, look.spoiler)
        touch("Double spoiler"); assertEquals(true, look.spoiler)
        assertEquals(6, painted); assertEquals(listOf(true), open)
        dialog.dismiss(); org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); assertEquals(listOf(true, false), open)
    }
}