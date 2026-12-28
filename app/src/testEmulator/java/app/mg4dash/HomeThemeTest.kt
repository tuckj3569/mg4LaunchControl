package app.mg4dash

import android.app.Activity
import android.os.Looper
import app.mg4dash.car.CarProps
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Themes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** Day / night followed by the home left in front, Standard and Simple: it used to be the Standard one's alone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w1920dp-h720dp-land-mdpi")
class HomeThemeTest {
    private val asked = mutableListOf<Activity>()

    private fun lights(on: Boolean) {
        CarProps.setIntArea(Themes.SIDE_LIGHTS, 0, if (on) 3 else 0, "test")
        CarProps.setIntArea(Themes.DAY_NIGHT, 0x1000000, if (on) 3 else 1, "test")
    }
    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)

    @Before fun start() {
        Themes.resetNight(); Themes.readyForTest = true; Themes.recreateForTest = { asked += it }
    }
    private val open = mutableListOf<org.robolectric.android.controller.ActivityController<MainActivity>>()
    @After fun end() {
        // Left running, a home follows the song in the next tests, with this one's files (LyricsCardTest)
        open.forEach { try { it.pause().stop().destroy() } catch (_: Exception) {} }
        Themes.recreateForTest = null; Themes.readyForTest = null; Themes.resetNight(); lights(false)
    }

    private fun home(style: Int): MainActivity = homeController(style).get()
    private fun homeController(style: Int): org.robolectric.android.controller.ActivityController<MainActivity> {
        Prefs(RuntimeEnvironment.getApplication()).raw.edit().clear().putInt("theme_mode", 0).putBoolean("night_by_sun", false)
            .putInt("home_style", style).putBoolean("tutorial_seen", true).putBoolean("tutorial_shortcuts_seen", true).commit()
        return Robolectric.buildActivity(MainActivity::class.java).setup().also { open += it }
    }

    private fun followsTheLights(style: Int) {
        lights(on = true)
        val a = home(style); assertEquals(style, a.let { Prefs(it).homeStyle })
        pass(6_000)
        assertEquals("style $style, nothing changed", emptyList<Activity>(), asked)
        assertFalse(Themes.isLight(a))
        // A short tunnel's length is not enough, then the change holds: built again once
        lights(on = false); pass(21_000)
        assertEquals("style $style, lights off", listOf<Activity>(a), asked)
    }
    /** A start by day: built dark until the car answers, then light without leaving the home. */
    private fun lightOnceTheCarAnswers(style: Int) {
        lights(on = false); Themes.readyForTest = false
        val a = home(style); assertFalse(Themes.isLight(a)); pass(1_000)
        assertEquals(emptyList<Activity>(), asked.toList())
        Themes.readyForTest = true; pass(6_000)
        assertEquals("style $style", listOf<Activity>(a), asked)
    }
    /** The look changed while home was away: built again once when it comes back, not by each watcher. */
    private fun builtOnceComingBack(style: Int) {
        lights(on = true)
        val home = homeController(style); val a = home.get(); pass(6_000)
        home.pause().stop(); val was = Themes.isLight(a)
        Prefs(a).raw.edit().putInt("theme_mode", if (was) 1 else 2).commit()
        assertNotEquals("the look did change", was, Themes.isLight(a))
        home.start().resume()
        assertEquals("style $style", listOf<Activity>(a), asked)
    }
    @Test fun theHomeFollowsTheLights() = followsTheLights(0)
    @Test fun theHomeIsLightOnceTheCarAnswers() = lightOnceTheCarAnswers(0)
    @Test fun theHomeIsBuiltOnceComingBack() = builtOnceComingBack(0)
    /** Made again in the other look, with what was open still open. */
    @Test fun whatWasOpenStaysOpen() {
        lights(on = false)
        val c = homeController(0); pass(1_000)
        assertTrue(Themes.isLight(c.get())); assertTrue(app.mg4dash.ui.Better.light)
        c.get().host!!.climate(true); pass(1_000)
        Prefs(c.get()).themeMode = 1; c.recreate(); pass(1_000)
        assertFalse(app.mg4dash.ui.Better.light); assertTrue(c.get().host!!.climateOpen)
        c.get().host!!.open(app.mg4dash.ui.BetterPane.ENERGY); pass(1_000)
        Prefs(c.get()).themeMode = 2; c.recreate(); pass(1_000)
        assertTrue(app.mg4dash.ui.Better.light); assertEquals(app.mg4dash.ui.BetterPane.ENERGY, c.get().host!!.pane)
    }
    @Test fun theAppsDrawerFollowsTheLights() {
        home(1); asked.clear(); lights(on = true); pass(21_000); asked.clear()
        val a = Robolectric.buildActivity(app.mg4dash.apps.AppsActivity::class.java).setup().get(); pass(6_000)
        assertEquals(emptyList<Activity>(), asked.toList())
        lights(on = false); pass(21_000)
        assertEquals(1, asked.count { it === a })
    }

}
