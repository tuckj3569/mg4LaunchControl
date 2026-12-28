package app.mg4dash.showroom

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Where the 3D car is seen from: the direction looked in ([yaw] about the up axis, [pitch] below the horizon when negative, radians),
 * the point looked at and how far it is, and how it is laid in the view: that point at ([cx], [cy]) with [scale] pixels to a metre.
 * Axes as in [Car3dModel]: x the car's left, y up, z the front.
 */
internal data class Car3dCamera(
    val yaw: Float, val pitch: Float, val distance: Float, val scale: Float, val cx: Float, val cy: Float,
    val tx: Float = 0f, val ty: Float = LOOK_AT_Y, val tz: Float = 0f,
) {
    /** The direction looked in. */
    fun looks() = floatArrayOf(cos(pitch) * cos(yaw), sin(pitch), -cos(pitch) * sin(yaw))
    fun eye() = looks().let { floatArrayOf(tx - it[0] * distance, ty - it[1] * distance, tz - it[2] * distance) }

    /** World to clip space (column by column, as OpenGL reads it) for a view of [w] × [h] pixels, and [beyond] metres past what is looked at. */
    fun matrix(w: Float, h: Float, beyond: Float = FAR): FloatArray {
        val d = looks(); val e = eye()
        val right = floatArrayOf(-sin(yaw) * -1f, 0f, cos(yaw))   // d × up, level
        val up = cross(right, d)
        // Depth over the car and its floor only: finer, even from 60 m
        val near = max(.3f, distance - NEAR); val far = distance + beyond
        val zoom = 2 * scale * distance
        val ax = 2 * cx / w - 1; val ay = 1 - 2 * cy / h
        val rows = arrayOf(
            FloatArray(3) { ax * d[it] + zoom / w * right[it] }, FloatArray(3) { ay * d[it] + zoom / h * up[it] },
            FloatArray(3) { (far + near) / (far - near) * d[it] }, FloatArray(3) { d[it] },
        )
        val m = FloatArray(16)
        for (r in 0..3) {
            for (c in 0..2) m[4 * c + r] = rows[r][c]
            m[12 + r] = -(rows[r][0] * e[0] + rows[r][1] * e[1] + rows[r][2] * e[2]) - if (r == 2) 2 * far * near / (far - near) else 0f
        }
        return m
    }

    /** Where a point of the car shows, in the view's pixels. */
    fun shows(x: Float, y: Float, z: Float): Pair<Float, Float> {
        val m = matrix(2f, 2f)   // a view of 2 × 2: clip space is then the pixels, moved by one
        fun row(r: Int) = m[r] * x + m[4 + r] * y + m[8 + r] * z + m[12 + r]
        return (row(0) / row(3) + 1) to (1 - row(1) / row(3))
    }

    /** A point of the car is in front of the eye (only then does [shows] mean anything). */
    fun ahead(x: Float, y: Float, z: Float): Boolean {
        val d = looks(); val e = eye()
        return d[0] * (x - e[0]) + d[1] * (y - e[1]) + d[2] * (z - e[2]) > .1f
    }

    /** As large as the whole car may be between these pixels, in the middle of them, seen from the same side. */
    fun fit(left: Float, top: Float, right: Float, bottom: Float): Car3dCamera {
        val one = copy(scale = 1f, cx = 0f, cy = 0f)
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (p in OUTLINE) {
            val (x, y) = one.shows(p[0], p[1], p[2])
            l = min(l, x); r = max(r, x); t = min(t, y); b = max(b, y)
        }
        val s = min((right - left) / (r - l), (bottom - top) / (b - t))
        return copy(scale = s, cx = (left + right) / 2 - (l + r) / 2 * s, cy = (top + bottom) / 2 - (t + b) / 2 * s)
    }

    /** Part of the way to [to] ([t] 0 to 1): turned the short way round, and nearer or larger by ratio. */
    fun towards(to: Car3dCamera, t: Float): Car3dCamera {
        fun mix(a: Float, b: Float) = a + (b - a) * t
        fun ratio(a: Float, b: Float) = exp(mix(ln(a), ln(b)))
        return Car3dCamera(yaw + turn(yaw, to.yaw) * t, mix(pitch, to.pitch), ratio(distance, to.distance), ratio(scale, to.scale),
            mix(cx, to.cx), mix(cy, to.cy), mix(tx, to.tx), mix(ty, to.ty), mix(tz, to.tz))
    }

    /** Too close to [o] for the difference to be seen. */
    fun near(o: Car3dCamera) = kotlin.math.abs(turn(yaw, o.yaw)) < 5e-4f && kotlin.math.abs(pitch - o.pitch) < 5e-4f &&
        kotlin.math.abs(cx - o.cx) < .3f && kotlin.math.abs(cy - o.cy) < .3f &&
        kotlin.math.abs(scale / o.scale - 1) < 5e-4f && kotlin.math.abs(distance / o.distance - 1) < 2e-3f

    companion object {
        /** Past the car as far as a route's road is drawn. */
        const val ROAD_AHEAD = 34f
        /** The height looked at: about the middle of the car. */
        const val LOOK_AT_Y = .7f
        /** The car's furthest points, metres: its wheels, its rounded corners, its roof and its mirrors. */
        internal val OUTLINE = listOf(-1, 1).flatMap { s -> listOf(
            floatArrayOf(.92f * s, 0f, -1.75f), floatArrayOf(.92f * s, 0f, 1.6f), floatArrayOf(.78f * s, .15f, -2.14f), floatArrayOf(.72f * s, .12f, 2.12f),
            floatArrayOf(.8f * s, 1.05f, -2.14f), floatArrayOf(.78f * s, .75f, 2.0f), floatArrayOf(.58f * s, 1.58f, -1.7f), floatArrayOf(.58f * s, 1.62f, -.1f), floatArrayOf(1.03f * s, 1f, .75f)) }
        private const val NEAR = 4.5f
        private const val FAR = 9f

        /** A picture's camera: where it stood and looked, its lens and the middle of its sight in the picture's pixels, the picture's width. */
        private class Shot(val eye: FloatArray, val yaw: Double, val pitch: Double, val lens: Float, val x: Float, val y: Float, val w: Float)

        // Taken from [CarFloor]'s matrices, which are the renders' own: the 3D car stands exactly where the picture's does
        private val Q34 = Shot(floatArrayOf(7.3792f, 1.8510f, 5.1658f), 145.4995, -7.8040, 2758.2f, 801.5f, 358.7f, 1600f)
        private val SIDE = Shot(floatArrayOf(61.0193f, .7547f, -.0079f), 180.0070, .2133, 24368.8f, 920.2f, 245.4f, 1840f)

        /** The camera of the picture whose frame is at ([left], [top]), [width] wide in the view. */
        fun of(threeQuarter: Boolean, left: Float, top: Float, width: Float): Car3dCamera {
            val s = if (threeQuarter) Q34 else SIDE
            val k = width / s.w
            val yaw = Math.toRadians(s.yaw).toFloat(); val pitch = Math.toRadians(s.pitch).toFloat()
            val d = Car3dCamera(yaw, pitch, 1f, 1f, 0f, 0f).looks()
            val far = -s.eye[0] * d[0] + (LOOK_AT_Y - s.eye[1]) * d[1] - s.eye[2] * d[2]
            return Car3dCamera(yaw, pitch, far, s.lens * k / far, left + s.x * k, top + s.y * k,
                s.eye[0] + d[0] * far, s.eye[1] + d[1] * far, s.eye[2] + d[2] * far)
        }

        /** Turned by hand: the whole car in the view from any side, its middle at [cx]. */
        fun free(yaw: Float, pitch: Float, w: Float, h: Float, cx: Float): Car3dCamera {
            val p = pitch.coerceIn(LOWEST, HIGHEST)
            // From above, what is seen of its length on the ground as well
            val along = LENGTH * kotlin.math.abs(sin(yaw)) + BREADTH * kotlin.math.abs(cos(yaw))
            val tall = TALL * cos(p) + along * sin(-p) * NEARER + ROOM
            return Car3dCamera(yaw, p, 9f, min(2 * min(cx, w - cx) / (LENGTH + 2 * ROOM), h / tall), cx, h * .53f)
        }

        // ── The 3D Vehicle page's two views: the car in the [room] pixels wide about ([cx], [cy]), in a view [h] high ──

        /** Front left, low, the nose towards the card. */
        fun heroFront(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_FRONT_YAW, -7.5f, cx, cy, room, h)

        /** Rear left, with the charge port, the nose towards the card as well. */
        fun heroRear(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_REAR_YAW, -10.5f, cx, cy, room, h)

        /** The X-ray car from its left, a little behind and well above: the battery and the motor in full view. */
        fun xrayRear(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_XRAY_REAR_YAW, -21f, cx, cy, room, h, 1.06f)

        /** Its other side: from the front left. */
        fun xrayFront(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_XRAY_FRONT_YAW, -19f, cx, cy, room, h, 1.06f)

        /** The Climate page's car: higher over the windscreen and cabin, showing seats, wheel and defrost zones. */
        fun heroClimateFront(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_CLIMATE_FRONT_YAW, -25f, cx, cy, room, h, 1.04f)

        /** Rear high three-quarter view for Climate: rear glass defrost and cabin. */
        fun heroClimateRear(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_CLIMATE_REAR_YAW, -24f, cx, cy, room, h, 1.04f)

        /** Gauges 3-panel cockpit: low aggressive rear-chase 3/4 drift angle framed between left and right panels. */
        fun heroDriftRear(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_DRIFT_REAR_YAW, -10.5f, cx, cy, room, h, .98f)

        /** Gauges 3-panel cockpit flipped to an aggressive low front 3/4 drift angle. */
        fun heroDriftFront(cx: Float, cy: Float, room: Float, h: Float) = hero(HERO_DRIFT_FRONT_YAW, -9.0f, cx, cy, room, h, .98f)

        /** The launcher's home: the car nearly head-on, low, in the middle. */
        fun heroHome(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_HOME_YAW, -6f, cx, cy, room, h)

        /** The launcher's Energy drawer: the see-through car from its left side, a little above. */
        fun heroEnergy(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_ENERGY_YAW, -13f, cx, cy, room, h)

        /** Cruising: from behind and a little above, the road ahead of it, its turning wheels hardly seen. */
        fun heroCruise(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_CRUISE_YAW, -13f, cx, cy, room, h)

        /**
         * On a route: straight behind the car and well back, the road and the next turn ahead of it. [near] 0 far from the turn to 1 there:
         * then from higher up, the crossing close in front, the whole car and its lamps still in the picture.
         */
        fun heroRoute(cx: Float, cy: Float, h: Float, near: Float): Car3dCamera {
            fun from(pitch: Float, distance: Float, scale: Float, down: Float, z: Float) =
                Car3dCamera(Math.toRadians(270.0).toFloat(), Math.toRadians(pitch.toDouble()).toFloat(), distance, h * scale, cx, cy + h * down, tz = z)
            val t = near.coerceIn(0f, 1f); val soft = t * t * (3 - 2 * t)
            return from(-17f, 8.4f, .235f, .094f, 0f).towards(from(-26f, 11f, .183f, .062f, .8f), soft)
        }

        /** Launching: from its left, just over the road, where the body is seen to squat and dive. */
        fun heroLaunch(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_LAUNCH_YAW, -3f, cx, cy, room, h)

        /** Close to its front left wheel: that wheel is the middle, not the car, whose tail stays off the music and the clock. */
        fun heroWheel(cx: Float, cy: Float, room: Float, h: Float) =
            Car3dCamera(Math.toRadians(HERO_WHEEL_YAW.toDouble()).toFloat(), Math.toRadians(-7.0).toFloat(), WHEEL_DISTANCE, h * .45f / WHEEL_SIZE, cx - room * .17f, cy + h * .09f, .86f, .36f, 1.27f)

        /** Beside the apps: its other side, from the front right. */
        fun heroApps(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_APPS_YAW, -9f, cx, cy, room, h)

        /** Beside the music: from behind on its right, the nose away from the list. */
        fun heroMedia(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_MEDIA_YAW, -10f, cx, cy, room, h)

        /** Beside the climate kept while parked: from well above, down into the cabin. */
        fun heroCabin(cx: Float, cy: Float, room: Float, h: Float) = across(HERO_CABIN_YAW, -33f, cx, cy, room, h)

        /** As large as [room] and [h] let it be, by what is really seen of its length and breadth. */
        private fun across(yawDeg: Float, pitchDeg: Float, cx: Float, cy: Float, room: Float, h: Float): Car3dCamera {
            val yaw = Math.toRadians(yawDeg.toDouble()).toFloat(); val p = Math.toRadians(pitchDeg.toDouble()).toFloat()
            val wide = LENGTH * kotlin.math.abs(cos(yaw)) + BREADTH * kotlin.math.abs(sin(yaw))
            val deep = LENGTH * kotlin.math.abs(sin(yaw)) + BREADTH * kotlin.math.abs(cos(yaw))
            return Car3dCamera(yaw, p, HERO_DISTANCE, min(room / (wide * NEARER), h / (TALL * cos(p) * NEARER + deep * sin(-p))), cx, cy)
        }

        /** [tight]: how much of the height it may take, above what is counted for it. */
        private fun hero(yawDeg: Float, pitchDeg: Float, cx: Float, cy: Float, room: Float, h: Float, tight: Float = .92f): Car3dCamera {
            val yaw = Math.toRadians(yawDeg.toDouble()).toFloat(); val p = Math.toRadians(pitchDeg.toDouble()).toFloat()
            val along = LENGTH * kotlin.math.abs(sin(yaw)) + BREADTH * kotlin.math.abs(cos(yaw))
            val tall = TALL * cos(p) + along * sin(-p) * NEARER + ROOM
            return Car3dCamera(yaw, p, HERO_DISTANCE, min(room / (along + 2 * ROOM), h * tight / tall), cx, cy)
        }

        /** From one to the other along its left side. */
        const val HERO_FRONT_YAW = 130f
        const val HERO_REAR_YAW = 214f
        const val HERO_XRAY_REAR_YAW = 203f
        const val HERO_XRAY_FRONT_YAW = 142f
        const val HERO_HOME_YAW = 106f
        const val HERO_ENERGY_YAW = 188f
        const val HERO_CLIMATE_FRONT_YAW = 138f
        const val HERO_CLIMATE_REAR_YAW = 222f
        const val HERO_DRIFT_REAR_YAW = 228f
        const val HERO_DRIFT_FRONT_YAW = 130f
        const val HERO_CRUISE_YAW = 262f
        const val HERO_LAUNCH_YAW = 194f
        const val HERO_WHEEL_YAW = 139f
        const val HERO_APPS_YAW = 48f
        const val HERO_MEDIA_YAW = 318f
        const val HERO_CABIN_YAW = 126f
        private const val HERO_DISTANCE = 8.4f
        private const val WHEEL_DISTANCE = 5f
        /** A tyre's height, metres. */
        private const val WHEEL_SIZE = .68f

        /** The car, and the room left round it, metres. */
        private const val LENGTH = 4.3f
        private const val BREADTH = 1.9f
        private const val TALL = 1.6f
        private const val ROOM = .5f
        /** Its near end looks larger than its middle. */
        private const val NEARER = 1.2f
        /** From just over the floor to well above the roof (looking down is negative). */
        val LOWEST = Math.toRadians(-38.0).toFloat()
        val HIGHEST = Math.toRadians(-2.0).toFloat()

        /** The short way round from [a] to [b]. */
        fun turn(a: Float, b: Float): Float {
            val full = (2 * PI).toFloat()
            var t = (b - a) % full
            if (t > PI) t -= full
            if (t < -PI) t += full
            return t
        }

        fun cross(a: FloatArray, b: FloatArray) = floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
    }
}

/** A part's place: turned about one axis at its pivot. Column by column, as OpenGL reads it. */
internal object Car3dMatrix {
    fun identity() = FloatArray(16) { if (it % 5 == 0) 1f else 0f }

    /** [a] × [b]. */
    fun times(a: FloatArray, b: FloatArray) = FloatArray(16) { i ->
        val c = i / 4 * 4; val r = i % 4
        a[r] * b[c] + a[4 + r] * b[c + 1] + a[8 + r] * b[c + 2] + a[12 + r] * b[c + 3]
    }

    /** Moved to [at], then turned by [angle] radians about [axis] (0 x, 1 y, 2 z). */
    fun place(at: FloatArray, axis: Int = 0, angle: Float = 0f): FloatArray {
        val m = identity()
        if (angle != 0f) {
            val c = cos(angle); val s = sin(angle)
            val a = (axis + 1) % 3; val b = (axis + 2) % 3
            m[4 * a + a] = c; m[4 * b + b] = c; m[4 * a + b] = s; m[4 * b + a] = -s
        }
        m[12] = at[0]; m[13] = at[1]; m[14] = at[2]
        return m
    }

    /** Moved to [at], turned about y by [steer] radians, then rolled about its own x axle by [roll] radians. */
    fun placeSteerRoll(at: FloatArray, steer: Float, roll: Float): FloatArray =
        if (steer == 0f) place(at, 0, roll) else times(place(at, 1, steer), place(ORIGIN, 0, roll))

    private val ORIGIN = floatArrayOf(0f, 0f, 0f)

    fun point(m: FloatArray, p: FloatArray) = FloatArray(3) { r -> m[r] * p[0] + m[4 + r] * p[1] + m[8 + r] * p[2] + m[12 + r] }
}
