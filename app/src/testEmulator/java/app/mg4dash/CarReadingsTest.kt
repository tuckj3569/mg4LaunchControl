package app.mg4dash

import app.mg4dash.car.CarReadings
import app.mg4dash.car.VehicleState
import app.mg4dash.showroom.PlugMode
import app.mg4dash.showroom.PlugState
import app.mg4dash.showroom.TyreStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the car on the screens is told: the indicators, the speed, the brakes, the tyres and the charge port. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarReadingsTest {
    @Test fun oneFailedMotionPropertyDoesNotMaskTheOthers() {
        fun read(failing: Int?) = CarReadings.readMotionValues({ id ->
            if (id == failing) error("Property unavailable")
            when (id) {
                CarReadings.TURN -> 1
                CarReadings.BRAKE_PRESSURE -> 23
                else -> error("Unexpected property")
            }
        }) { if (failing == null) error("Speed unavailable") else 42f }

        assertEquals(Triple(null, 42f, 23), read(CarReadings.TURN))
        assertEquals(Triple(1, 42f, null), read(CarReadings.BRAKE_PRESSURE))
        assertEquals(Triple(1, null, 23), read(null))
    }

    @Test fun pressureColours() {
        val white = 0xFFFFFFFF.toInt(); val red = 0xFFFF5252.toInt()
        fun c(kpa: Int?, state: Int? = 0, light: Boolean = false) = TyreStatus.color(TyreStatus.from(kpa, state), light, white, red)
        assertEquals(white, c(252))
        assertEquals(0xFFFFC070.toInt(), c(230))
        assertEquals(0xFF855300.toInt(), c(230, light = true))
        assertEquals(red, c(210))
        assertEquals(0xFFAB2438.toInt(), c(210, light = true))
        assertEquals("sensor fault", red, c(252, state = 3))
        assertEquals(white, c(null))
    }

    @Test fun cableConnectionAndCurrentAreIndependent() {
        fun state(status: Int?, wired: Boolean? = null, discharge: Int? = null) =
            PlugState.from(VehicleState(chargeStatus = status, chargeCableConnected = wired, dischargeCtrl = discharge))

        assertNull(state(null).connected)
        assertEquals(PlugState(false, PlugMode.CHARGE, false), state(0))
        assertEquals(PlugState(true, PlugMode.CHARGE, false), state(0, wired = true))
        for (status in listOf(2, 5, 6, 7, 8, 9)) assertEquals(PlugState(true, PlugMode.CHARGE, false), state(status))
        for (status in listOf(1, 3, 10, 12)) assertEquals(PlugState(true, PlugMode.CHARGE, true), state(status))
        for (status in listOf(11, 14, 15)) assertEquals(PlugState(true, PlugMode.V2L, false), state(status))
        assertEquals(PlugState(true, PlugMode.V2L, true), state(13))
        assertEquals(PlugState(true, PlugMode.V2L, true), state(0, discharge = 1))
        // The unplug signal can arrive before the charging status catches up.
        assertEquals(PlugState(false, PlugMode.CHARGE, false), state(1, wired = false))
    }
}
