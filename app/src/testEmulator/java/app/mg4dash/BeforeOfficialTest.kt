package app.mg4dash

import android.content.Context
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.chrono.ChronoEngine
import app.mg4dash.chrono.ChronoScreen
import app.mg4dash.system.BatteryStore
import app.mg4dash.system.Firmware
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.TrueSocStore
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.Rows
import app.mg4dash.ui.Tutorial
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the review of the whole 1.9.2 found: a new install's defaults, first taps over the map card, the climate's order. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class BeforeOfficialTest {
    private val bench = SimpleHomeBench
    private val c: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = Prefs(c)
    private val calling = CallBanner.calling
    private val endCall = CallBanner.endCall
    private val reader = Fullscreen.windowsReader

    private fun started(o: Any, on: Boolean) = o.javaClass.getDeclaredField("started").apply { isAccessible = true }.set(o, on)
    private fun firmware(gen: Firmware.Gen?) = Firmware::class.java.getDeclaredField("cached").apply { isAccessible = true }.set(Firmware, gen)

    @Before fun fresh() { bench.reset(); Tutorial.reopen = false; prefs.raw.edit().clear().commit() }
    @After fun back() {
        CallBanner.calling = calling; CallBanner.endCall = endCall
        Fullscreen.windowsReader = reader; Log.diskErrorsOnly = false; CarBridge.cycleSink = null
        firmware(null); TrueSocStore.forTests(); ChronoEngine.dismiss(); bench.reset()
    }

    // ── A new install ──

    @Test fun aNewInstallIsSeenBeforeAnythingWritesItsSettings() {
        started(BatteryStore, false)
        LauncherApp.firstSettings(c, car = true)
        assertTrue("the battery's mark is written after", prefs.raw.contains(BatteryStore.TAKEN_OVER))
        assertTrue(prefs.raw.getBoolean("tutorial_pending", false))
        assertTrue(prefs.verticalDock); assertTrue(prefs.wideBar); assertFalse(prefs.raw.getBoolean("settings_advanced", true))
    }

    @Test fun anUpdateGetsNoDefaults() {
        prefs.raw.edit().putInt("theme_bg", 1).commit()
        started(BatteryStore, false)
        LauncherApp.firstSettings(c, car = true)
        assertFalse(prefs.raw.contains("vertical_dock"))
    }

    // ── Taps over the map card ──

    private fun tap(a: MainActivity, v: View) { val r = bench.at(v); tap(a, r.exactCenterX(), r.exactCenterY()) }
    private fun tap(a: MainActivity, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        for ((action, at) in listOf(MotionEvent.ACTION_DOWN to t, MotionEvent.ACTION_UP to t + 80))
            MotionEvent.obtain(t, at, action, x, y, 0).also { a.dispatchTouchEvent(it); it.recycle() }
        shadowOf(Looper.getMainLooper()).idle()
    }
    private fun open(saved: android.os.Bundle? = null): MainActivity {
        val k = Robolectric.buildActivity(MainActivity::class.java)
        if (saved == null) k.setup() else k.setup(saved)
        bench.idle(); bench.layout(k.get()); return k.get()
    }
    @Suppress("UNCHECKED_CAST")
    private fun map(a: MainActivity) = bench.at((MainActivity::class.java.getDeclaredField("panels").apply { isAccessible = true }.get(a) as Map<Any, View>)
        .entries.first { it.key.toString() == "MAP" }.value)
    private fun content(a: MainActivity, tag: String): View? = a.findViewById<ViewGroup>(android.R.id.content).findViewWithTag(tag)

    private fun standard(): MainActivity {
        prefs.raw.edit().putBoolean("vertical_dock", true).putBoolean("tutorial_shortcuts_seen", true).putInt("theme_mode", 1).commit()
        return open()
    }

    @Test fun theBannerIsMarked() {
        val src = listOf(java.io.File("src/main/java/app/mg4dash/ui/CallBanner.kt"), java.io.File("app/src/main/java/app/mg4dash/ui/CallBanner.kt")).first { it.exists() }.readText()
        assertTrue(src.contains("tag = BANNER_TAG; setTag(R.id.home_panel, true)"))
    }

    // ── The charge card, the climate, the bar ──

    @Test fun theChargeCardShowsTheScaleChosen() {
        TrueSocStore.forTests(true, app.mg4dash.energy.TrueSoc.IDENTITY.map { it * 0.9f }.toFloatArray())
        bench.charging()
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val card = ChargeCard(a)
        card.show(bench.live.value!!, bench.car.value)
        val expected = Math.round(TrueSocStore.shown(54f))
        assertTrue("the table changes this %", expected != 54)
        assertTrue(bench.all(card).filterIsInstance<TextView>().map { it.text.toString() }.contains("$expected %"))
    }

    @Test fun noWindowDumpForAnErrorsOnlyLog() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().visible().get()
        val dumps = java.util.concurrent.atomic.AtomicInteger()
        Fullscreen.windowsReader = { dumps.incrementAndGet(); emptyList() }
        fun look() { Fullscreen.logBars(a, "test"); repeat(20) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(20) } }
        Log.diskErrorsOnly = true; look(); assertEquals(0, dumps.get())
        Log.diskErrorsOnly = false; look(); assertEquals(1, dumps.get())
    }

    @Test fun theClimateStartsThenGoesToAuto() {
        val sent = mutableListOf<Pair<String, Int>>()
        CarBridge.cycleSink = { label, target -> sent += label to target }
        CarBridge.startInAuto()
        assertEquals(listOf("power" to 1, "auto" to 1), sent)
    }

}
