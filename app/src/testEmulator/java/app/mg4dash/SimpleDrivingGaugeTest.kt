package app.mg4dash

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.all
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.ui.DriftGaugeMath.DriftGaugeTelemetry
import app.mg4dash.ui.DriftGaugeThemes
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugeLook
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.GaugePopup
import app.mg4dash.ui.GaugeSet
import app.mg4dash.ui.SimpleDrivingPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [28], qualifiers = "en-w1920dp-h720dp-land-mdpi")
class SimpleDrivingGaugeTest {
    private val bench = SimpleHomeBench
    private val prefs get() = bench.prefs
    private val set get() = GaugeSet(prefs)

    private val controllers = mutableListOf<org.robolectric.android.controller.ActivityController<MainActivity>>()

    @Before fun fresh() {
        bench.reset()
        ShadowDialog.reset()
    }

    @org.junit.After fun closeActivities() {
        controllers.forEach { runCatching { it.pause().stop().destroy() } }
        controllers.clear()
    }

    /** The Vehicle page with [chosen] after the tyres, on the first of them. */
    private fun openDriving(style: Int = 2, light: Boolean = false, chosen: List<Gauge> = listOf(Gauge.ARC)): Pair<MainActivity, SimpleDrivingPage> {
        prefs.raw.edit().clear().putInt("home_style", 1).putInt("theme_style", style).putInt("theme_mode", if (light) 2 else 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        PowerGaugeTextTest.choose(prefs, chosen.first(), chosen)
        val c = Robolectric.buildActivity(MainActivity::class.java).setup().visible()
        controllers += c
        val a = c.get()
        bench.idle(1)
        repeat(2) { ClimatePageBench.layout(a.window.decorView) }
        val page = PowerGaugeTextTest.gauges(a.window.decorView)!!
        bench.idle(1)
        return a to page
    }

    private fun layoutActivity(a: android.app.Activity) {
        repeat(2) { ClimatePageBench.layout(a.window.decorView) }
    }

    private fun tapAt(view: View, x: Float, y: Float) {
        val t = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
        bench.idle(1)
    }

    private fun draw(view: View) {
        val bmp = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()
    }

    @Test fun everyDialRendersAcrossThemes() {
        for ((themeStyle, light) in listOf(2 to false, 2 to true, 1 to false, 1 to true)) {
            bench.reset()
            val (a, page) = openDriving(themeStyle, light)
            page.gauge.setSnapshotForTest(
                DriftGaugeTelemetry(kw = 128f, amps = 375f, consPer100 = 21.4f, tripAvgPer100 = 16.2f),
                peakDrawKw = 142f,
            )
            for (g in Gauge.DIALS) {
                page.gauge.setThemeForTest(GaugeLook().theme(g, DriftGaugeThemes.MODE_CUSTOM))
                layoutActivity(a)
                draw(page.gauge)
            }
        }
    }

    /** The drive mode colours the lit power, the dial stays the one chosen; a touch changes nothing and opens nothing. */
    @Test fun theDriveModeColoursTheDialOnly() {
        val (a, page) = openDriving(chosen = listOf(Gauge.ARC))
        page.gauge.setSnapshotForTest(DriftGaugeTelemetry(kw = 42f, amps = 107f, consPer100 = 16.4f))
        for (mode in listOf(6, 2, 3, 4, 7)) {
            bench.car.value = bench.car.value.copy(driveMode = mode); bench.idle()
            assertEquals(Gauge.ARC.layout, page.activeTheme().layout); assertEquals(GaugeLook().theme(Gauge.ARC, mode).cruise, page.activeTheme().cruise)
            layoutActivity(a); draw(page.gauge)
        }
        val before = prefs.raw.all
        for (v in listOf(page.gauge, page.simple)) {
            assertFalse(v.isClickable)
            for (x in listOf(0.1f, 0.5f, 0.95f)) for (y in listOf(0.05f, 0.5f, 0.8f)) tapAt(v, v.width * x, v.height * y)
        }
        assertEquals(before, prefs.raw.all)
        assertTrue("no window", ShadowDialog.getLatestDialog() == null)
    }

    private fun swipe(v: View, dx: Float, dy: Float) {
        val t = SystemClock.uptimeMillis(); val x = v.width / 2f; val y = v.height / 2f
        fun send(action: Int, k: Float) = MotionEvent.obtain(t, t + (k * 160).toLong(), action, x + dx * k, y + dy * k, 0).let { v.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, 0f); for (i in 1..8) send(MotionEvent.ACTION_MOVE, i / 8f); send(MotionEvent.ACTION_UP, 1f)
        bench.idle(1)
    }

    /** What the tab with the tyres is called: its name read out, the same as written. */
    private fun tabName(root: View): Int = listOf(R.string.flow_opt_tyres, R.string.sg_gauges).single { n ->
        val said = root.context.getString(n)
        SimpleHomeBench.shown(root).any { v -> v.isClickable && v.contentDescription == said && all(v).any { it is TextView && it.text.toString() == said } }
    }

    private fun tyresSeen(root: View) = SimpleHomeBench.texts(root).contains(root.context.getString(R.string.vh_tire_fl))

    private fun row(root: View, label: String): View {
        var v: View? = all(root).first { it is TextView && it.text.toString() == label }
        while (v != null && !v.hasOnClickListeners()) v = v.parent as? View
        return v!!
    }

    private fun gauges(root: View) = all(root).filterIsInstance<SimpleDrivingPage>()

    /** One line in Settings › Car: its switch turns the gauges on and opens their popup, or off; a touch on the line opens it too. */
    @Test fun oneLineInTheSettings() {
        prefs.raw.edit().clear().putInt("home_style", 1).putInt("bar_side", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        val sc = Robolectric.buildActivity(app.mg4dash.settings.SettingsActivity::class.java,
            android.content.Intent().putExtra(app.mg4dash.settings.SettingsActivity.EXTRA_TAB, app.mg4dash.settings.SettingsActivity.TAB_CAR)).setup().visible()
        try {
            val a = sc.get(); bench.idle(); val name = a.getString(R.string.sg_gauges)
            val line = row(a.window.decorView, name); val switch = all(line).first { it.contentDescription == name && it !== line && it.hasOnClickListeners() }
            fun said() = all(line).filterIsInstance<TextView>().map { it.text.toString() }
            /** Whether the window is open over the settings, closed again. */
            fun opened() = GaugePopup.on(a).let { it?.close(); bench.idle(); assertEquals("no other screen", null, org.robolectric.Shadows.shadowOf(a).nextStartedActivity); it != null }
            assertTrue("${said()}", a.getString(R.string.sg_fx_off) in said()); assertFalse(opened())
            switch.performClick(); bench.idle()
            assertEquals(GaugePlace.entries.toSet(), set.places); assertTrue(opened()); assertTrue("the line follows: ${said()}", said().any { a.getString(R.string.sg_t_arc) in it })
            switch.performClick(); bench.idle(); assertEquals(emptySet<GaugePlace>(), set.places); assertFalse("off opens nothing", opened())
            line.performClick(); bench.idle(); assertTrue(opened()); assertEquals("looking turns nothing on", emptySet<GaugePlace>(), set.places)
            // Changed elsewhere meanwhile
            set.gauges = listOf(Gauge.DRIFT); set.places = setOf(GaugePlace.CLUSTER); sc.pause().resume(); bench.idle()
            assertTrue("${said()}", a.getString(R.string.cluster_tile) + " · " + a.getString(R.string.sg_t_drift) in said())
        } finally { app.mg4dash.cluster.ClusterOverlayController.setNavTakeover(sc.get(), false); sc.pause().stop().destroy() }
    }

    /** Charging: what goes into the battery, counted up; only plugged in: nothing. Never a peak of the drive. */
    @Test fun chargingPower() {
        val math = app.mg4dash.ui.DriftGaugeMath
        assertEquals(7.2f, math.shownKw(-7.2f, plugged = true, charging = true), 0f)
        assertEquals(0f, math.shownKw(-7.2f, plugged = true, charging = false), 0f)
        assertEquals(0f, math.shownKw(1.1f, plugged = true, charging = true), 0f)
        assertEquals(-30f, math.shownKw(-30f, plugged = false, charging = false), 0f)
        assertEquals(0f, math.shownKw(null, plugged = true, charging = true), 0f)
        val (_, page) = openDriving()
        page.gauge.setSnapshotForTest(DriftGaugeTelemetry(kw = -87f, amps = -223f, plugged = true, charging = true))
        assertEquals(87f, page.gauge.currentShownKw, 0f)
    }

    /**
     * Nothing behind a gauge but its card: whatever the colours chosen, no hue and no light in its middle. Each is drawn on its card,
     * and most of its middle is still the card's own colour, to the last bit.
     */
    @Test fun theMiddleIsTheCard() {
        for (light in listOf(false, true)) {
            val (_, page) = openDriving(light = light); val c = page.context
            val back = app.mg4dash.ui.simplePaneColour(c)
            fun exact(w: Int) = View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY)
            fun <T : View> T.at() = apply { measure(exact(588), exact(584)); layout(0, 0, 588, 584) }
            val dial = app.mg4dash.ui.DriftPowerGaugeView(c).at(); val simple = app.mg4dash.ui.SimpleGaugeView(c).at()
            val bmp = Bitmap.createBitmap(588, 584, Bitmap.Config.ARGB_8888); val bad = ArrayList<String>()
            // The Liquid orb is a ball: what is in it is the gauge itself
            for (g in Gauge.entries - Gauge.ORB) for (t in app.mg4dash.ui.ColourTheme.entries) for (kw in listOf(0f, 148.6f, -48.4f)) {
                val theme = app.mg4dash.ui.GaugeLook().with(t).theme(g, 4)
                val v: View = if (g.dial) dial.apply { setThemeForTest(theme); setSnapshotForTest(DriftGaugeTelemetry(kw = kw, amps = kw * 2.6f, consPer100 = 16.4f, tripAvgPer100 = 15.6f, speedKmh = 80f)) }
                    else simple.apply { kind = g.kind; this.theme = theme; snapshot = app.mg4dash.cluster.ClusterSnapshot(powerKw = kw, consPer100 = 16.4f, tripAvgPer100 = 15.6f, socPercent = 62f, driftTheme = theme) }
                bmp.eraseColor(back); v.draw(Canvas(bmp))
                val middle = (220 until 368 step 3).flatMap { x -> (180 until 400 step 3).map { y -> bmp.getPixel(x, y) } }
                val share = middle.count { it == back } * 100 / middle.size
                if (share < 50) bad += "light $light $g $t $kw kW: $share % of the card"
            }
            bmp.recycle(); assertTrue(bad.joinToString("\n"), bad.isEmpty())
        }
    }

    /** No frame of its own: along its four sides the gauge is its card. */
    @Test fun theEdgesAreTheCard() {
        for (light in listOf(false, true)) {
            val (_, page) = openDriving(light = light)
            val back = app.mg4dash.ui.simplePaneColour(page.context)
            for (v in listOf<View>(page.gauge, openDriving(light = light, chosen = listOf(Gauge.CONSUMPTION)).second.simple)) {
                val bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); bmp.eraseColor(back); v.draw(Canvas(bmp))
                fun near(c: Int) = listOf(16, 8, 0).all { kotlin.math.abs((c shr it and 255) - (back shr it and 255)) <= 6 }
                for (i in 0..20) {
                    val x = (v.width - 1) * i / 20; val y = (v.height - 1) * i / 20
                    for ((px, py) in listOf(x to 0, x to v.height - 1, 0 to y, v.width - 1 to y)) assertTrue("light $light ${v.javaClass.simpleName} $px,$py ${Integer.toHexString(bmp.getPixel(px, py))}", near(bmp.getPixel(px, py)))
                }
                bmp.recycle()
            }
        }
    }

    /** The gauge and nothing else on its card beside the car. */
    @Test fun theGaugeFillsItsPaneAndPollingStopsOnHide() {
        val (a, page) = openDriving()
        assertTrue("polling running while visible", page.pollingActive)
        assertTrue("nothing but the gauges", all(page).none { it is TextView && it.isShown })
        assertEquals("the whole pane", listOf(page.width, page.height), listOf(page.gauge.width, page.gauge.height))
        val pane = page.parent as View
        assertEquals("the card's own edge around, no more", listOf(pane.width - pane.paddingLeft - pane.paddingRight, pane.height - pane.paddingTop - pane.paddingBottom), listOf(page.width, page.height))
        assertTrue("${page.width} x ${page.height}", page.height >= 400 && page.width >= 340)
        assertTrue(a.window.decorView.isShown)

        page.shown(false)
        assertFalse("polling cancelled when hidden", page.pollingActive)
    }

}
