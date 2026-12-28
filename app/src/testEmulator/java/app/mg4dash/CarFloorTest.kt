package app.mg4dash

import app.mg4dash.showroom.CarFloor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The floor under the car (05/12), and where its points fall in the two views it was made for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class CarFloorTest {
    @Test fun theNoseIsOnTheLeftAndTheRearWheelOnTheRight() {
        for (threeQuarter in listOf(true, false)) {
            val (front, _) = CarFloor.project(threeQuarter, .895f, -1.273f); val (rear, _) = CarFloor.project(threeQuarter, .895f, 1.462f)
            assertTrue("$threeQuarter: $front, $rear", front > 0f && rear > front + 300f && rear < 1840f)
        }
    }

    @Test fun oneShadowUnderTheCarNothingFarAway() {
        for (light in listOf(true, false)) {
            val under = CarFloor.texel(0f, 0f, light, 0xE9EBEA)
            val far = CarFloor.texel(5.9f, 5.9f, light, 0xE9EBEA)
            assertTrue("shadow under the car", (under ushr 24) > 100)
            assertEquals("nothing at the edge", 0, far ushr 24)
            assertTrue(CarFloor.shadowDistance(0f, 0f) < 0f && CarFloor.shadowDistance(2f, 0f) > 0f)
        }
    }
}
