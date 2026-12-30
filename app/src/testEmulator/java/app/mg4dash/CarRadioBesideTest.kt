package app.mg4dash

import app.mg4dash.media.MediaHub
import app.mg4dash.system.RadioBridge
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** SWI165 R04: the car's own radio and MG4Radio on one tuner crashed the DAB driver, and Android with it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarRadioBesideTest {
    private val service = "com.saicmotor.service.radio"; private val screen = "com.saicmotor.hmi.radio"

    @Test fun theCarsRadioBesideMg4Radio() {
        assertTrue(MediaHub.carRadioBeside(service, radioDash = true, bridge = emptyList()))
        assertTrue(MediaHub.carRadioBeside(screen, radioDash = true, bridge = emptyList()))
        assertTrue("only its screen replaced: the service still has the tuner", MediaHub.carRadioBeside(service, true, listOf(RadioBridge.SCREEN)))
    }

    @Test fun oneRadioOnly() {
        assertFalse("MG4Radio in the car's radio's place", MediaHub.carRadioBeside(service, true, listOf(RadioBridge.SERVICE, RadioBridge.SCREEN)))
        assertFalse("no MG4Radio: the car's radio is the radio", MediaHub.carRadioBeside(service, false, emptyList()))
        assertFalse("MG4Radio itself", MediaHub.carRadioBeside("com.saicmotor.radio", true, emptyList()))
        assertFalse(MediaHub.carRadioBeside(null, true, emptyList()))
    }
}
