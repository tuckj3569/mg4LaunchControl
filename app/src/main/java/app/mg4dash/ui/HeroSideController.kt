package app.mg4dash.ui

/** The 3D car seen from its front, or from behind with its charge port, parked. */
enum class HeroSide { DRIVE, KEEPER }

/**
 * Which side the 3D Vehicle page shows. It follows the car only when something changes (D or R engaged, the car starting to move, a plug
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
    }
}
