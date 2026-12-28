package app.mg4dash

import android.view.View
import app.mg4dash.system.HeadPerf
import app.mg4dash.system.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class HeadPerfTest {
    private fun file(words: String) = File.createTempFile("gpu", null).apply { writeText(words); deleteOnExit() }

    @Test fun `the pictures of a second are counted, none while the car stands still`() {
        val p = HeadPerf(HeadPerf.Gpu(emptyList()))
        assertNull("nothing to compare with yet", p.read(1_000).fps)
        HeadPerf.pictures += 30; assertEquals(30, p.read(2_000).fps)
        HeadPerf.pictures += 30; assertEquals("half a second", 60, p.read(2_500).fps)
        assertEquals(0, p.read(3_500).fps)
    }

    @Test fun `the graphics load is read where it is, and never made up`() {
        assertNull(HeadPerf.Gpu(listOf(File("/not/here"))).percent(true))
        assertNull("not a percentage", HeadPerf.Gpu(listOf(file("650000000"))).percent(true))
        val f = file("42 10 48\n"); val g = HeadPerf.Gpu(listOf(File("/not/here"), f))
        assertEquals(42, g.percent(true))
        f.writeText("0\n"); assertEquals("nothing drawn: 0 can be true", 0, List(20) { g.percent(false) }.last())
        assertNull("0 while drawing, again and again: nobody writes it", List(8) { g.percent(true) }.last())
        f.writeText("7\n"); assertEquals(7, g.percent(true))
    }

    @Test fun `the readout shows only when asked for`() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        try {
            for (on in listOf(false, true)) {
                prefs.raw.edit().clear().putBoolean(HeadPerf.KEY, on).commit()
                val c = Robolectric.buildActivity(MainActivity::class.java).setup()
                val perf = c.get().host!!.top.perf
                repeat(50) { Thread.sleep(20); shadowOf(android.os.Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS) }
                assertEquals(if (on) View.VISIBLE else View.GONE, perf.visibility)
                if (on) assertTrue(perf.text.toString(), listOf("FPS", "CPU", "GPU n/a", "RAM").all { it in perf.text })
                c.pause().stop().destroy()
            }
        } finally { prefs.raw.edit().clear().commit() }
    }
}