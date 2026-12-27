package app.mg4dash.ui

/** MG4 Hero's two sides: the car on the left with the drive's panel, or on the right with the parked one. */
enum class HeroSide { DRIVE, KEEPER }

/**
 * Which side MG4 Hero shows. It follows the car only when something changes (D or R engaged, the car starting to move, a plug
 * put in, keep-climate started): read again the same, it leaves what the driver chose.
 */
class HeroSideController(start: HeroSide = HeroSide.DRIVE) {
    var side = start
        private set
    private var seen = false
    private var driving = false
    private var plugged = false
    private var keeping = false

    /** [gear] 1 P, 2 R, 3 N, 4 D, null unread. True when the side changed. */
    fun update(gear: Int?, speedKmh: Float?, plug: Boolean, keeper: Boolean): Boolean {
        val moving = (speedKmh ?: 0f) > MOVING_KMH
        val nowDriving = moving || gear == GEAR_R || gear == GEAR_D
        val to = when {
            // The first reading: the car as it is
            !seen -> if (!nowDriving && (plug || keeper)) HeroSide.KEEPER else if (nowDriving) HeroSide.DRIVE else side
            nowDriving && !driving -> HeroSide.DRIVE
            plug && !plugged || keeper && !keeping -> HeroSide.KEEPER
            else -> side
        }
        seen = true; driving = nowDriving; plugged = plug; keeping = keeper
        return select(to)
    }

    fun select(to: HeroSide): Boolean = (to != side).also { side = to }

    fun flip() { select(if (side == HeroSide.DRIVE) HeroSide.KEEPER else HeroSide.DRIVE) }

    companion object {
        private const val MOVING_KMH = 3f
        private const val GEAR_R = 2
        private const val GEAR_D = 4

        /** The studio's light: the charge's green, V2L's amber, else the drive mode's. */
        fun accent(charging: Boolean, v2l: Boolean, driveMode: Int?): Int = when {
            v2l -> 0xFF9F43
            charging -> 0x34D399
            driveMode == 4 -> 0xFB923C
            driveMode == 2 -> 0x34D399
            else -> 0x22D3EE
        }
    }
}
