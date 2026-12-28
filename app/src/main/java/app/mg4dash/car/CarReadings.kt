package app.mg4dash.car

import app.mg4dash.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the 3D car follows while it is shown: the indicators, the speed and the brake pedal. */
object CarReadings {
    /** The option that keeps the car still, kept with the car card's own (per profile, on by default). */
    const val ANIMATIONS = "animations"
    /** How often they are read. */
    const val MOTION_MS = 250L
    /** The indicators: 1 left, 2 right. The hazard lights are in no property of the MG4's firmware (07/12). */
    const val TURN = 0x21409326
    /** SENSOR_BRAKE_PEDAL_DRIVER_APPLIED_PRESSURE (its validity flag 0x214015a3 stays 0 pressed or not, 07/12: not used). */
    const val BRAKE_PRESSURE = 0x2140159d
    /** The gear's raw value in R. */
    const val GEAR_R = 2

    /** Mock builds (screens, tests): the indicators, the speed and the battery's power. */
    @JvmField var debugTurn: Int? = null
    @JvmField var debugSpeed: Float? = null
    @JvmField var debugLiveKw: Float? = 0f

    /** Read off the main thread; a property the car does not list is dropped at its first failed read. */
    suspend fun readMotionNow(): Triple<Int?, Float?, Int?> = withContext(Dispatchers.IO) {
        if (BuildConfig.MOCK) readMotionValues({ if (it == TURN) debugTurn else CarProps.getInt(it) }) {
            debugSpeed ?: CarBridge.state.value.speedKmh
        } else readMotionValues(CarProps::getInt, CarBridge::readSpeed)
    }

    /** A missing property on one firmware must not suppress the other animations. */
    internal fun readMotionValues(readInt: (Int) -> Int?, readSpeed: () -> Float?): Triple<Int?, Float?, Int?> {
        val pedal = try { readInt(BRAKE_PRESSURE) } catch (_: Exception) { null }
        val turn = try { readInt(TURN) } catch (_: Exception) { null }
        val speed = try { readSpeed() } catch (_: Exception) { null }
        return Triple(turn, speed, pedal)
    }
}
