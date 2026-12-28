package app.mg4dash

import android.view.MotionEvent
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import app.mg4dash.SimpleHomeBench.at
import app.mg4dash.SimpleHomeBench.idle
import app.mg4dash.SimpleHomeBench.shown
import app.mg4dash.car.VehicleState
import app.mg4dash.pages.ClimateActivity
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.PhoneActivity
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.shortcuts.PhoneFavorites
import app.mg4dash.system.Prefs
import app.mg4dash.ui.CallBanner
import app.mg4dash.ui.PageActivity
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class SimpleScreenTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    @Before fun reset() {
        prefs.raw.edit().clear().putBoolean("car_3d_pages", false).putInt("heated_seats", 1).putBoolean("tutorial_shortcuts_seen", true).commit()
        prefs.homeStyle = Prefs.STYLE_SIMPLE
        prefs.barSide = 1
    }

    private fun PageActivity.layout() {
        idle(1)
        repeat(2) { ClimatePageBench.layout(window.decorView) }
    }
    private fun PageActivity.views() = shown(window.decorView)
    private fun PageActivity.tab(id: Int) = views().first {
        it.isClickable && at(it).top >= 600 && it.contentDescription == getString(id)
    }
    private fun PageActivity.click(id: Int) {
        assertTrue(tab(id).performClick())
        layout()
        assertTrue(tab(id).isSelected)
    }
    private fun <T : PageActivity> checkPage(type: Class<T>, simple: Boolean = true, check: T.() -> Unit = {}) {
        val c = Robolectric.buildActivity(type).setup().visible()
        try {
            c.get().apply {
                layout()
                assertEquals(simple, this.simple)
                assertTrue("back to the car", views().any { it.isClickable && it.contentDescription == getString(R.string.better_home) })
                check()
            }
        } finally { c.pause().stop().destroy() }
    }

    @Test fun followsHomeUnlessOverriddenPerPage() {
        for (home in listOf(Prefs.STYLE_STANDARD, Prefs.STYLE_BIG, Prefs.STYLE_SIMPLE)) {
            prefs.homeStyle = home
            assertEquals(home == Prefs.STYLE_SIMPLE, prefs.simpleLayout(0))
            assertTrue(prefs.simpleLayout(1))
            assertFalse(prefs.simpleLayout(2))
        }
        prefs.phoneLayout = 2
        checkPage(PhoneActivity::class.java, simple = false)
        checkPage(EnergyActivity::class.java)
        prefs.homeStyle = Prefs.STYLE_BIG
        prefs.phoneLayout = 1
        prefs.themeStyle = 1
        checkPage(PhoneActivity::class.java) {
            assertEquals(612, at(tab(R.string.simple_recent)).top)
            assertFalse(prefs.softStyle)
        }
        assertFalse(prefs.simpleLayout(prefs.energyLayout))
        assertEquals(0, prefs.climateLayout)
        assertEquals(0, prefs.vehicleLayout)
    }

    @Test fun energyRendersChargeAndV2lEvenWhenChangingTabs() = checkPage(EnergyActivity::class.java) {
        render(VehicleState())
        render(VehicleState(connected = true, chargeStatus = 1, chargeCtrl = 1, batteryPercent = 45))
        click(R.string.simple_schedule)
        click(R.string.chg_tab)
        assertTrue(tab(R.string.simple_schedule).isSelected)
        render(VehicleState(connected = true, chargeStatus = 13, dischargeCtrl = 1, batteryPercent = 71))
        click(R.string.chg_v2l)
        assertTrue(tab(R.string.chg_tab).isSelected)
        assertTrue(views().filterIsInstance<TextView>().any { it.text.toString() == getString(R.string.simple_battery) })
        render(VehicleState(connected = true, chargeStatus = 7))
        click(R.string.vh_charge)
        click(R.string.tr_col_cons)
    }

    @Test fun phoneCardFollowsTheCall() {
        val end = CallBanner.endCall; val accept = CallBanner.acceptCall; val hfp = CallBanner.hfpAccept
        fun wait(ms: Long) = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        val done = mutableListOf<String>()
        CallBanner.endCall = { done += "end"; true }; CallBanner.acceptCall = { done += "answer"; true }; CallBanner.hfpAccept = { done += "hfp"; true }
        try {
            checkPage(PhoneActivity::class.java) {
                fun key(id: Int) = views().filterIsInstance<TextView>().singleOrNull { it.isClickable && it.text.toString() == getString(id) }
                val ui = simpleView!!
                assertNull(key(R.string.call_hang_up))
                ui.show(CallBanner.LiveCall("Alice", active = false, ringing = true)); layout()
                assertTrue(views().filterIsInstance<TextView>().any { it.text.toString() == getString(R.string.call_incoming) })
                assertNull(key(R.string.call_hang_up))
                key(R.string.call_answer)!!.performClick()
                assertTrue("a tap meant for Call", done.isEmpty())
                wait(1100)
                key(R.string.call_decline)!!.performClick(); key(R.string.call_answer)!!.performClick()
                assertEquals(listOf("end", "answer"), done)
                // Still ringing as far as the page knows: the hands-free profile's own answer, never the car's screen
                ui.show(CallBanner.LiveCall("Alice", active = false, ringing = true)); wait(3100)
                assertEquals("hfp", done.last())
                val since = android.os.SystemClock.elapsedRealtime() - 600_000
                ui.show(CallBanner.LiveCall("Alice", active = true, since = since)); layout()
                assertNull(key(R.string.call_decline)); assertNull(key(R.string.call_answer))
                assertEquals(since, views().filterIsInstance<android.widget.Chronometer>().single().base)
                val before = done.size
                key(R.string.call_hang_up)!!.performClick()
                assertEquals("the second tap of Answer", before, done.size)
                wait(1100)
                key(R.string.call_hang_up)!!.performClick()
                assertEquals("end", done.last()); assertEquals(before + 1, done.size)
                ui.show(null); layout()
                assertNull(key(R.string.call_hang_up))
                assertNotNull(key(R.string.ph_call))
            }
        } finally { CallBanner.endCall = end; CallBanner.acceptCall = accept; CallBanner.hfpAccept = hfp }
    }

    /** In the light Soft theme a panel's button keeps a background of its own (the charge button was white on white). */
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun chargeButtonStandsOutInTheLightTheme() {
        prefs.themeMode = 2; prefs.themeStyle = 2
        checkPage(EnergyActivity::class.java) {
            render(VehicleState(connected = true, chargeStatus = 7, chargeCtrl = 2, batteryPercent = 70)); layout()
            val key = views().filterIsInstance<TextView>().first { it.isClickable && it.text.toString() == getString(R.string.en_charge_now) }
            val b = android.graphics.Bitmap.createBitmap(key.width, key.height, android.graphics.Bitmap.Config.ARGB_8888)
            key.background.setBounds(0, 0, key.width, key.height); key.background.draw(android.graphics.Canvas(b))
            assertNotEquals(app.mg4dash.ui.Themes.color(this, R.color.panel), b.getPixel(key.width / 2, 8))
        }
    }

    @Test fun phoneSearchDiallerAndFavouritesShareTheWidgetSlots() {
        val person = PhoneActivity.Entry("Élodie Martin", "+33 6 12 34", "")
        assertEquals(listOf(person), PhoneActivity.search(listOf(person), "elo 612"))
        assertEquals(listOf(person), PhoneActivity.search(listOf(person), "+33 6-12"))
        assertTrue(PhoneActivity.search(listOf(person), "1233").isEmpty())
        val garage = PhoneActivity.Entry("Garage 24", "+33 1 55", "")
        assertEquals(listOf(garage), PhoneActivity.search(listOf(person, garage), "24"))
        checkPage(PhoneActivity::class.java) {
            assertFalse(views().filterIsInstance<TextView>().any { it.text == getString(R.string.ph_stock) })
            click(R.string.ph_contacts)
            views().filterIsInstance<EditText>().single().setText("alice")
            click(R.string.ph_keypad)
            fun key(value: String) = views().filterIsInstance<TextView>().first { it.isClickable && it.text.toString() == value }
            assertTrue(key("0").performLongClick())
            key("3").performClick(); key("3").performClick()
            layout()
            val star = views().filterIsInstance<ImageButton>().single { it.contentDescription == getString(R.string.simple_fav) }
            star.performClick()
            assertEquals("+33", PhoneFavorites.get(prefs, 0)?.number)
            star.performClick()
            assertNull(PhoneFavorites.get(prefs, 0))
            click(R.string.conn_bt)
            assertTrue(tab(R.string.ph_keypad).isSelected)
        }
    }
}
