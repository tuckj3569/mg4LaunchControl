package app.mg4dash

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.mg4dash.car.CarBridge
import app.mg4dash.car.VehicleState
import app.mg4dash.energy.ChargeLog
import app.mg4dash.energy.ChargePoint
import app.mg4dash.system.Prefs
import app.mg4dash.ui.ChargeButton
import app.mg4dash.ui.ChargeCard
import app.mg4dash.ui.spreadSoc
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * The energy card during a charge (design A1, 01/12/2026): the live curve takes the card's place while the power flows,
 * and the card comes back as it was after it, or while the charge waits; turned off in the card's options, nothing
 * changes. Its charge button follows the car. The side bar's Energy button from the charge pages. And the curve by %:
 * the car's % steps spread so that the line does not climb and fall at each step.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w1920dp-h720dp-land-mdpi")
class ChargeCardTest {
    private val prefs get() = Prefs(RuntimeEnvironment.getApplication())

    /** The car as the tests before left it, given back after: the next tests in the process use it. */
    private lateinit var carBefore: VehicleState
    @org.junit.Before fun keepCar() { carBefore = CarBridge.state.value }

    @After fun reset() { ChargeLog.setForTest(null, emptyList()); ChargeShots.car(carBefore) }

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.SECONDS)

    /** With the three-pane Energy page, the charge page stops the charge itself, after a question. */
    @Test fun theChargePageStopsTheChargeAfterAQuestion() {
        prefs.raw.edit().putBoolean("tutorial_shortcuts_seen", true).putInt("energy_layout", 1).commit()
        ChargeLog.setForTest(ChargeSamples.liveDc(), emptyList())
        ChargeShots.car(VehicleState(connected = true, batteryPercent = 49, chargeStatus = 10, chargeCtrl = 1))
        val a = Robolectric.buildActivity(app.mg4dash.pages.ChargeActivity::class.java).setup().visible().get()
        idle()
        fun texts(v: View) = all(v).filterIsInstance<TextView>()
        val stop = a.getString(R.string.sh_charge_stop)
        fun chip() = texts(a.window.decorView).single { it.isShown && it.text.toString() == stop }
        fun answer(id: Int) {
            chip().performClick(); idle()
            val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            assertTrue(d.isShowing)
            assertEquals("nothing before the answer", 1, CarBridge.state.value.chargeCtrl)
            texts(d.window!!.decorView).single { it.isClickable && it.text.toString() == a.getString(id) }.performClick(); idle()
        }
        answer(R.string.cancel)
        assertEquals(1, CarBridge.state.value.chargeCtrl)
        answer(R.string.stop_btn)
        assertEquals(8, CarBridge.state.value.chargeStatus)
        a.finish()
    }

    @Test fun percentStepsSpread() {
        // Whole % steps, four points each
        val pts = (0 until 12).map { i -> ChargePoint(i * 5_000L, 20f + i / 4, 100f, 380f, 263f, i * .155f) }
        val x = spreadSoc(pts)
        for (i in 1 until x.size) assertTrue("rising at $i: ${x[i - 1]} → ${x[i]}", x[i] > x[i - 1])
        assertEquals(20f, x[0], 1e-4f)
        assertEquals(20.75f, x[3], .01f)
        assertEquals(21f, x[4], 1e-4f)
        // The newest step goes on, short of the next one
        assertTrue("${x[11]}", x[11] > 22f && x[11] < 23f)
        // Tenths, every point its own: unchanged
        val fine = (0 until 10).map { i -> ChargePoint(i * 5_000L, 20f + i * .1f, 100f, 380f, 263f, i * .062f) }
        assertArrayEquals(fine.map { it.soc }.toFloatArray(), spreadSoc(fine), 1e-5f)
    }
}
