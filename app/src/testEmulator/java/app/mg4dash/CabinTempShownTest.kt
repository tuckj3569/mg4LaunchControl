package app.mg4dash

import android.content.Intent
import android.os.Looper
import android.view.View
import app.mg4dash.climate.CabinTemp
import app.mg4dash.climate.CabinTemp.Source
import app.mg4dash.system.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/** The temperature inside (idea from #251): beside the one outside in the home's top bar, only with a source chosen in the settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class CabinTempShownTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())
    @Before fun begin() { prefs.raw.edit().clear().commit(); CabinTemp.reset() }
    @After fun end() { prefs.raw.edit().clear().commit(); CabinTemp.reset() }

    @Test fun onlyWithASource() {
        val c = Robolectric.buildActivity(MainActivity::class.java, Intent(RuntimeEnvironment.getApplication(), MainActivity::class.java)).setup()
        try {
            fun pass() { shadowOf(Looper.getMainLooper()).idleFor(250, TimeUnit.MILLISECONDS); Thread.sleep(20) }
            repeat(5) { pass() }
            val inside = c.get().host!!.top.inside
            assertEquals("no source, nothing said", View.GONE, inside.visibility)
            prefs.cabinTempSource = Source.ISMART.id; CabinTemp.changed()
            for (i in 1..200) { if (inside.visibility == View.VISIBLE && inside.text.any(Char::isDigit)) break; pass() }
            assertEquals(View.VISIBLE, inside.visibility)
            assertTrue("${inside.text}", Regex("Inside \\d+°").matches(inside.text))
            prefs.cabinTempSource = Source.OFF.id; CabinTemp.changed()
            repeat(5) { pass() }
            assertEquals(View.GONE, inside.visibility)
        } finally { c.pause().stop().destroy() }
    }

    /** The owner's rule (22/12): the weather, its cards and the ice alert know nothing of the temperature inside, nor the other way round. */
    @Test fun neverMixedWithTheWeather() {
        val src = listOf(File("app/src/main/java"), File("../app/src/main/java")).first { it.exists() }
        val users = src.walk().filter { it.extension == "kt" && "CabinTemp" in it.readText() }.map { it.nameWithoutExtension }.toSet()
        assertEquals(setOf("CabinTemp", "Ismart", "BleThermometer", "CabinTempWindow", "SettingsActivity", "Compat", "Prefs", "BetterLauncherHost", "SimplePane"), users)
        for (f in listOf("CabinTemp", "Ismart", "BleThermometer")) assertFalse(f, Regex("WeatherRepo|IceAlert|outsideTemp") in File(src, "app/mg4dash/climate/$f.kt").readText())
    }
}
