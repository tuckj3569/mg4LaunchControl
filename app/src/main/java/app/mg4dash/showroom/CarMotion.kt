package app.mg4dash.showroom

/** What the 3D car's lamps and wheels make of the car's own values. */
object CarMotion {
    enum class Signal { NONE, LEFT, RIGHT, HAZARD }

    /** Half a blink: on, then off. */
    const val BLINK_MS = 400L
    /** The wheels' turn per km/h, in degrees a second, up to [MAX_DEG_S] (from 50 km/h). */
    const val DEG_PER_KMH = 10.8f
    /** At most 1.5 turns a second: 18° a frame, well under a spoke's gap, so the wheels never seem to turn back. */
    const val MAX_DEG_S = 540f
    /** Under this the car stands: the wheels stop at once. */
    const val STILL_KMH = .5f
    /** How fast the wheels' turning speed follows a new speed read, °/s² (0 → 30 km/h in about half a second). */
    const val ACCEL = 720f
    /** The brake pedal's pressure (0x2140159d, seen 4425 to 4500 pressed, 0 released): pressed above, released under. */
    const val BRAKE_ON = 300
    const val BRAKE_OFF = 100

    /** The stop lights from the pedal's pressure, with [was] their state before: between the two thresholds, unchanged. */
    fun brakeOf(pressure: Int?, was: Boolean): Boolean = when {
        pressure == null -> false
        pressure > BRAKE_ON -> true
        pressure < BRAKE_OFF -> false
        else -> was
    }

    /**
     * 0x21409326 as read: 1 left, 2 right. Its 3 (hazard lights) is kept for a firmware that gives it: on the MG4's
     * (07/12) the hazard lights are in no property at all.
     */
    fun signalOf(turn: Int?): Signal = when (turn) {
        3 -> Signal.HAZARD
        1 -> Signal.LEFT
        2 -> Signal.RIGHT
        else -> Signal.NONE
    }

    /** The lamp lit [sinceMs] after the indicator started: on first, 0.4 s on, 0.4 s off. */
    fun blinkOn(sinceMs: Long) = sinceMs >= 0 && (sinceMs / BLINK_MS) % 2 == 0L

    /**
     * The wheels' turn in degrees a second, seen from the car's left with its nose to the left: negative (anticlockwise)
     * forwards, positive in R; 0 standing or unknown.
     */
    fun degreesPerSecond(speedKmh: Float?, reverse: Boolean): Float {
        val v = speedKmh?.takeIf { !it.isNaN() }?.let { Math.abs(it) } ?: return 0f
        if (v < STILL_KMH) return 0f
        val d = minOf(v * DEG_PER_KMH, MAX_DEG_S)
        return if (reverse) d else -d
    }
}
