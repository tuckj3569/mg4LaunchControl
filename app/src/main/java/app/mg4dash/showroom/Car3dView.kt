package app.mg4dash.showroom

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import app.mg4dash.cluster.GuardedThread
import app.mg4dash.system.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp

/**
 * The car in 3D on the home and on the Energy page: turned by a finger, its
 * wheels, lamps, windows and body following the car. On a surface of its own over the page: a SurfaceView, since a TextureView stays
 * black on SWI68. Drawn only when something moves, 30 times a second at most while driving; standing still, not at all. While it has
 * nothing to show, or if the head unit cannot draw it, [showing] is false and the picture stays.
 */
@SuppressLint("ViewConstructor")
internal class Car3dView(context: Context, private val onTop: Boolean = true, private val xray: Boolean = false) : SurfaceView(context), SurfaceHolder.Callback {
    /** The 3D car is on the screen, or no longer is: the picture under it goes, or comes back. */
    var onShowing: ((Boolean) -> Unit)? = null
    var showing = false
        private set(v) { if (field != v) { field = v; onShowing?.invoke(v) } }
    /** It cannot be drawn here: not tried again until the page is opened again. */
    var failed = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private var drawer: Car3dDrawer? = null
    private var engineSurface: Surface? = null
    private val useEngine get() = !onTop

    /** Dynamic X-ray morph target (0f = solid paint, 1f = glowing X-ray battery/motor). */
    var xrayMode: Boolean = xray
        set(v) {
            if (field == v) return
            field = v
            wake()
        }
    private var xrayMix: Float = if (xray) 1f else 0f

    init {
        // Behind the window for MG4 Hero: everything of the page is drawn over the car, and the surface needs no transparency
        if (onTop) setZOrderOnTop(true)
        holder.setFormat(if (onTop) PixelFormat.TRANSLUCENT else PixelFormat.OPAQUE)
        holder.addCallback(this)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    // ── What it shows ──

    private var look = Car3dShot.Look()
    private var lookKey: Any? = null
    var lightsOn = false
        set(v) { if (field != v) { field = v; wake() } }
    private var signal = CarMotion.Signal.NONE
    private var signalSince = 0L
    private var braking = false
    /** The wheels' speed and the one it goes to (degrees a second, forwards), their angle; the body's angle and speed, radians. */
    private var spin = 0f
    private var spinTo = 0f
    private var angle = 0f
    private var tilt = 0f
    private var tiltSpeed = 0f
    private var tiltTo = 0f
    private val speeds = ArrayDeque<Pair<Long, Float>>()
    private val windowsTo = FloatArray(4)
    private val windows = FloatArray(4)
    private var windowsKnown = false
    private val doorsTo = FloatArray(4)
    private val doors = FloatArray(4)
    private var doorsKnown = false
    private var steerTo = 0f
    private var steer = 0f
    private var plug: PlugState? = null
    private var flow = 0f

    /** The driver's own paint and roof. */
    fun paint(look: CarLook, light: Boolean) {
        val p = look.paint; val black = look.roof
        val shown = look.parts
        val key = listOf(p.id, black, light, shown)
        if (key == lookKey) return
        lookKey = key
        val c = p.linear
        val (metal, gloss) = when (p.finish) {
            CarPaint.Finish.SOLID -> 0f to 1f; CarPaint.Finish.METAL -> .55f to 1f; CarPaint.Finish.CHROME -> 1f to 1f; CarPaint.Finish.SATIN -> .45f to .35f
        }
        this.look = Car3dShot.Look(c, if (black) floatArrayOf(.004f, .004f, .005f) else c, metal, gloss, light, this.look.floor, p.pattern.ordinal, shown)
        // Light goes through the X-ray car: no shadow of it, nor its colour on the floor
        if (xray) { wake(); return }
        // The floor's texture takes a moment to work out: away from the main thread, the car first
        Thread {
            val floor = try { CarFloor.texture(light, p.hex) } catch (_: Throwable) { null }
            main.post { if (lookKey == key) { this.look = this.look.let { Car3dShot.Look(it.paint, it.roof, it.metal, it.gloss, it.light, floor, it.pattern, it.shown) }; wake() } }
        }.apply { isDaemon = true; name = "car3d-floor" }.start()
        wake()
    }

    /** What the car does, as last read ([CarMotion]). */
    fun follow(speedKmh: Float?, reverse: Boolean, signal: CarMotion.Signal, braking: Boolean, now: Long = SystemClock.uptimeMillis()) {
        val was = listOf(this.signal, this.braking, spinTo, tiltTo)
        if (signal != this.signal) { this.signal = signal; signalSince = now }
        this.braking = braking
        // The same speed as the picture's wheels, which never seem to turn backwards; there forwards is negative
        spinTo = -CarMotion.degreesPerSecond(speedKmh, reverse)
        // Squatting and diving with the speed's own change over about a second: the speed read moves by whole km/h
        if (speedKmh == null || speedKmh.isNaN()) speeds.clear() else speeds.addLast(now to speedKmh)
        while (speeds.size > 1 && now - speeds.first().first > TILT_OVER_MS) speeds.removeFirst()
        val (since, before) = speeds.firstOrNull() ?: (now to 0f)
        tiltTo = if (now - since < TILT_OVER_MS / 2) 0f else tiltOf((abs(speeds.last().second) - abs(before)) / 3.6f / ((now - since) / 1000f) * if (reverse) -1 else 1)
        // Read four times a second: nothing drawn for a car that does the same
        if (listOf(signal, braking, spinTo, tiltTo) != was) wake()
    }

    /** Nothing followed any more: everything still, the lamps out. */
    fun still() {
        val moved = signal != CarMotion.Signal.NONE || braking || spin != 0f || spinTo != 0f || tiltTo != 0f
        signal = CarMotion.Signal.NONE; braking = false; spin = 0f; spinTo = 0f; tiltTo = 0f; speeds.clear()
        if (moved) wake()
    }

    /** The windows, front left, front right, rear left, rear right: 0 closed to 1 open, null unknown (shown closed). */
    fun windows(now: List<Float?>) {
        val was = windowsTo.clone()
        for (i in 0..3) windowsTo[i] = now.getOrNull(i)?.takeIf { !it.isNaN() }?.coerceIn(0f, 1f) ?: 0f
        // As they are when the page opens; moving afterwards
        if (!windowsKnown) { windowsKnown = true; windowsTo.copyInto(windows) }
        if (!was.contentEquals(windowsTo)) wake()
    }

    /** The four doors, front left, front right, rear left, rear right: true open, false/null closed. */
    fun doors(now: List<Boolean?>) {
        val was = doorsTo.clone()
        for (i in 0..3) doorsTo[i] = if (now.getOrNull(i) == true) 1f else 0f
        if (!doorsKnown) { doorsKnown = true; doorsTo.copyInto(doors) }
        if (!was.contentEquals(doorsTo)) wake()
    }

    /** Front wheel steering angle (radians, positive left; null straight). */
    fun steer(angleRad: Float?) {
        val to = angleRad?.takeIf { it.isFinite() }?.coerceIn(-MAX_STEER, MAX_STEER) ?: 0f
        if (abs(to - steerTo) > 1e-3f) { steerTo = to; wake() }
    }

    fun plug(state: PlugState) { if (state != plug) { plug = state; wake() } }

    // ── The X-ray car ──

    private var charge = 0f
    private var limit: Float? = null
    private var heat = false
    private var fast = false
    private var drive = 0f
    private var run = 0f

    /** The battery's [charge] and [limit] (0 to 1), its [heat]ing, a [fast] charge or not, and [drive]: 1 all the power to the wheels, below 0 back from them. */
    fun energy(charge: Float, limit: Float?, heat: Boolean, fast: Boolean, drive: Float) {
        val to = drive.coerceIn(-1f, 1f).let { if (abs(it) < .02f) 0f else it }
        if (charge == this.charge && limit == this.limit && heat == this.heat && fast == this.fast && to == this.drive) return
        this.charge = charge; this.limit = limit; this.heat = heat; this.fast = fast; this.drive = to
        wake()
    }

    // ── MG4 Hero ──

    var backdrop: Car3dShot.Backdrop? = null
        set(v) { field = v; wake() }
    private var coat = 0f
    private var hero = false
    private var speedMps = 0f
    private var road = 0f
    private var roadAlpha = 0f
    private var power = 0f
    private var powerTo = 0f
    private var phase = 0f
    private var soc = 0f
    private var cabin: Car3dShot.Cabin? = null
    private var cabinPhase = 0f
    private var hazardSince = 0L
    private var hazardUntil = 0L
    /** Coasting angular velocity after a flick (radians a second). */
    private var yawVel = 0f
    private var pitchVel = 0f

    /** Subtle chase-cam yaw/zoom response to steering and throttle while on the Gauges 3-panel view. */
    var driftChase = false
        set(v) { if (field != v) { field = v; wake() } }
    /** The launch view: the body's squat and dive drawn larger than they are, to be seen from there. */
    var launch = false
        set(v) { if (field != v) { field = v; wake() } }
    private var lean = 1f

    /** On a route: the next manoeuvre on the road ahead (null: none) and how close it is, 0 far to 1 there. */
    fun way(to: app.mg4dash.ui.NavGlyph.Shape?, near: Float) {
        val at = Car3dWay.shift(near)
        if (to == wayTo && (to == null || at == wayShiftTo)) return
        wayTo = to; wayShiftTo = at
        wake()
    }
    private var wayTo: app.mg4dash.ui.NavGlyph.Shape? = null
    private var way: Car3dWay? = null
    private var ahead = 0f
    private var wayShare = 0f
    private var wayShift = 0f
    private var wayShiftTo = 0f
    private var wayRun = 0f
    /** The view glides slowly to its place, at the pace of the road: the turn coming closer. */
    var calm = false
    /** The camera moved: what is laid over the car by it moves with it. */
    var onCamera: ((Car3dCamera) -> Unit)? = null
    val currentCamera: Car3dCamera? get() = camera?.let(::appliedCamera)

    private fun appliedCamera(base: Car3dCamera): Car3dCamera {
        if (!driftChase || turned) return base
        val yawShift = -steer * .42f
        val pull = 1f - abs(power).coerceIn(0f, 1f) * .045f
        return if (abs(yawShift) < 1e-4f && pull == 1f) base else base.copy(yaw = base.yaw + yawShift, scale = base.scale * pull)
    }

    /** The launcher's car: always as large as it may be between these, whichever way it is turned by hand (null: only turned). */
    internal var room: android.graphics.RectF? = null
    private fun roomed(c: Car3dCamera) = room?.let { c.fit(it.left, it.top, it.right, it.bottom) } ?: c

    /** MG4 Hero's view [to], glided and turned to unless [animate] is false or there is no picture yet. */
    fun placeHero(to: Car3dCamera, animate: Boolean = true) {
        hero = true; coat = HERO_COAT
        middle = to.cx
        yawVel = 0f; pitchVel = 0f
        standard = to; turned = false; goal = to
        if (camera == null || !showing || !animate) camera = to
        camera?.let { onCamera?.invoke(it) }
        wake()
    }

    /** The first view after a wake: from a little off [to], swept into it. */
    fun sweepHero(to: Car3dCamera) {
        hero = true; coat = HERO_COAT
        middle = to.cx
        yawVel = 0f; pitchVel = 0f
        camera = to.copy(yaw = to.yaw - SWEEP, scale = to.scale * .94f)
        standard = to; turned = false; goal = to
        camera?.let { onCamera?.invoke(it) }
        wake()
    }

    /** What the floor and the cabin show: [powerNorm] -1 to 1, [charge] 0 to 1, [warm] null with the climate off. */
    fun studio(powerNorm: Float, charge: Float, warm: Boolean?) {
        val to = powerNorm.coerceIn(-1f, 1f).let { if (abs(it) < .03f) 0f else it }
        val c = warm?.let { Car3dShot.Cabin(it) }
        if (to == powerTo && charge == soc && c?.warm == cabin?.warm) return
        powerTo = to; soc = charge; cabin = c
        wake()
    }

    /** Detailed cabin thermal & defrost visualization (Climate 3D Hero page). */
    fun climate(next: Car3dShot.Cabin?) {
        val cur = cabin
        val same = cur?.warm == next?.warm && cur?.power == next?.power && cur?.face == next?.face && cur?.feet == next?.feet &&
            cur?.screen == next?.screen && cur?.defrostFront == next?.defrostFront && cur?.defrostRear == next?.defrostRear &&
            cur?.seatL == next?.seatL && cur?.seatR == next?.seatR && cur?.wheelHeat == next?.wheelHeat && cur?.rhd == next?.rhd
        if (same) return
        cabin = next
        wake()
    }

    /** Both sides' indicators, [count] times: the car's answer to a lock or unlock. */
    fun flashHazard(count: Int = 2, now: Long = SystemClock.uptimeMillis()) {
        hazardSince = now; hazardUntil = now + count * 2L * CarMotion.BLINK_MS
        wake()
    }

    // ── Where it is seen from ──

    private var camera: Car3dCamera? = null
    private var goal: Car3dCamera? = null
    private var standard: Car3dCamera? = null
    private var middle = 0f
    /** Turned by hand, away from the picture's own two views. */
    var turned = false
        private set(v) { if (field != v) { field = v; onTurned?.invoke() } }
    var onTurned: (() -> Unit)? = null

    /** The picture's frame in the view, and the middle of the room it has across. */
    fun place(threeQuarter: Boolean, left: Float, top: Float, width: Float, middle: Float) {
        val c = Car3dCamera.of(threeQuarter, left, top, width)
        this.middle = middle
        if (c == standard) return
        standard = c; turned = false
        goal = c
        if (camera == null || !showing) camera = c
        wake()
    }

    /** A finger moved by ([dx], [dy]) pixels: the car turns with it. */
    fun turn(dx: Float, dy: Float) {
        if (width <= 0 || standard == null) return
        val from = goal ?: return
        yawVel = 0f; pitchVel = 0f
        // MG4 Hero's car keeps its place
        if (hero) {
            goal = roomed(from.copy(yaw = from.yaw - dx / width * TURN, pitch = (from.pitch - dy / width * TURN * .6f).coerceIn(Car3dCamera.LOWEST, Car3dCamera.HIGHEST)))
            turned = true; wake(); return
        }
        goal = Car3dCamera.free(from.yaw - dx / width * TURN, from.pitch - dy / width * TURN * .6f, width.toFloat(), height.toFloat(), middle)
        turned = true
        wake()
    }

    /** A finger flicked at ([vx], [vy]) pixels a second: the car coasts and settles smoothly. */
    fun fling(vx: Float, vy: Float) {
        if (width <= 0 || standard == null || goal == null) return
        yawVel = (-vx / width * TURN).coerceIn(-MAX_FLING, MAX_FLING)
        pitchVel = (-vy / width * TURN * .45f).coerceIn(-MAX_FLING * .5f, MAX_FLING * .5f)
        if (abs(yawVel) < FLING_STOP && abs(pitchVel) < FLING_STOP) { yawVel = 0f; pitchVel = 0f; return }
        turned = true
        wake()
    }

    /** Back to the picture's view; false when it is there already. */
    fun straighten(): Boolean {
        if (!turned) return false
        yawVel = 0f; pitchVel = 0f
        turned = false; goal = standard
        wake()
        return true
    }

    // ── Its time: nothing at all runs while nothing moves ──

    private var ticking = false
    private var last = 0L
    private var skip = false
    private val tick = Choreographer.FrameCallback { ns -> frame(ns / 1_000_000) }

    private fun wake() {
        if (ticking || (drawer == null && engineSurface == null)) return
        ticking = true; last = 0L
        Choreographer.getInstance().postFrameCallback(tick)
    }

    private val edge = Runnable { wake() }

    private fun frame(now: Long) {
        ticking = false
        val d = drawer
        val hasEngine = engineSurface != null
        if (d == null && !hasEngine) return
        val c = camera ?: return
        // Full 60 fps during camera sweeps, orbits, flings, or X-ray morphs; 30 fps for steady cruising
        val xrayTarget = if (xrayMode) 1f else 0f
        val moving = !calm && goal?.let { !c.near(it) } == true || yawVel != 0f || pitchVel != 0f || abs(xrayMix - xrayTarget) > 1e-3f
        val again = Choreographer.getInstance()
        if (!moving && skip) { skip = false; ticking = true; again.postFrameCallback(tick); return }
        skip = true
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceIn(0f, .1f)
        last = now
        val busy = advance(dt)
        currentCamera?.let { onCamera?.invoke(it) }
        val s = shot(SystemClock.uptimeMillis())
        if (hasEngine) Car3dEngine.draw(s) else d?.draw(s)
        main.removeCallbacks(edge)
        if (busy) { ticking = true; again.postFrameCallback(tick) }
        else {
            val at = SystemClock.uptimeMillis()
            val since = if (at < hazardUntil) hazardSince else if (signal != CarMotion.Signal.NONE) signalSince else null
            if (since != null) main.postDelayed(edge, CarMotion.BLINK_MS - (at - since) % CarMotion.BLINK_MS + 2)
            // Once more after the last flash, to put it out
            else if (hazardUntil != 0L) { hazardUntil = 0L; main.post(edge) }
        }
    }

    /** Everything moved on by [dt] seconds; true while something still moves. */
    internal fun advance(dt: Float): Boolean {
        var busy = false
        if (yawVel != 0f || pitchVel != 0f) {
            goal?.let { from ->
                val ny = from.yaw + yawVel * dt
                val rawPitch = from.pitch + pitchVel * dt
                val np = rawPitch.coerceIn(Car3dCamera.LOWEST, Car3dCamera.HIGHEST)
                if (np != rawPitch) pitchVel = 0f
                goal = if (hero) roomed(from.copy(yaw = ny, pitch = np))
                    else Car3dCamera.free(ny, np, width.toFloat(), height.toFloat(), middle)
            }
            val decay = exp(-dt * FLING_DAMP)
            yawVel *= decay; pitchVel *= decay
            if (abs(yawVel) < FLING_STOP) yawVel = 0f
            if (abs(pitchVel) < FLING_STOP) pitchVel = 0f
            if (yawVel != 0f || pitchVel != 0f) busy = true
        }
        goal?.let { g ->
            val c = camera ?: g
            if (c.near(g)) camera = g else { camera = c.towards(g, 1 - exp(-dt * if (turned) 16f else if (calm) 2.2f else if (hero) 6f else 7f)); busy = true }
        }
        if (spin != 0f || spinTo != 0f) {
            val dv = CarMotion.ACCEL * dt; val before = spin
            spin = if (spinTo > spin) minOf(spinTo, spin + dv) else maxOf(spinTo, spin - dv)
            angle = (angle + (before + spin) / 2 * dt) % 360f
            busy = true
        }
        val leanTo = if (launch) LAUNCH_LEAN else 1f
        if (lean != leanTo) {
            lean += (leanTo - lean) * (1 - exp(-dt * 6f))
            if (abs(lean - leanTo) < .01f) lean = leanTo else busy = true
        }
        // The body on its springs
        if (tilt != tiltTo || tiltSpeed != 0f) {
            var left = dt
            while (left > 0f) {
                val step = minOf(left, .01f); left -= step
                tiltSpeed += (SPRING * SPRING * (tiltTo - tilt) - 2 * DAMPING * SPRING * tiltSpeed) * step
                tilt += tiltSpeed * step
            }
            if (abs(tilt - tiltTo) < 1e-4f && abs(tiltSpeed) < 1e-3f) { tilt = tiltTo; tiltSpeed = 0f } else busy = true
        }
        for (i in 0..3) if (windows[i] != windowsTo[i]) {
            val most = dt / WINDOW_S
            windows[i] += (windowsTo[i] - windows[i]).coerceIn(-most, most)
            if (windows[i] != windowsTo[i]) busy = true
        }
        for (i in 0..3) if (doors[i] != doorsTo[i]) {
            val most = dt / DOOR_S
            doors[i] += (doorsTo[i] - doors[i]).coerceIn(-most, most)
            if (doors[i] != doorsTo[i]) busy = true
        }
        if (steer != steerTo) {
            steer += (steerTo - steer) * (1 - exp(-dt * 12f))
            if (abs(steer - steerTo) < 1e-3f) steer = steerTo else busy = true
        }
        cabin?.let { c ->
            if (c.power > 0f && (c.face || c.feet || c.screen || c.defrostFront || c.defrostRear || c.wheelHeat)) {
                cabinPhase = (cabinPhase + dt * (.35f + .55f * c.power)) % 1f
                busy = true
            }
        }
        // MG4Dash's own studio floor: the road running with the car, the power's stream, the charge's pulse
        if (hero) {
            speedMps = abs(spin) / abs(CarMotion.degreesPerSecond(36f, false)).coerceAtLeast(1f) * 10f
            val rolling = speedMps > .3f
            val to = if (rolling || wayTo != null) 1f else 0f
            roadAlpha += (to - roadAlpha).coerceIn(-dt * 2f, dt * 2f)
            if (roadAlpha > 0f) { road = (road + (if (spin > 0f) 1 else -1) * minOf(speedMps * .4f, ROAD_MOST) * dt) % ROAD_PERIOD; if (rolling || roadAlpha != to) busy = true }
            if (way(dt)) busy = true
            power += (powerTo - power).coerceIn(-dt * 2.5f, dt * 2.5f)
            if (power != powerTo || power != 0f) busy = true
            if (power != 0f) phase = (phase + dt * (.5f + abs(power))) % 1f
            if (plug?.flowing == true) phase = (phase + dt * .4f) % 1f
        }
        val xrayTarget = debugMix ?: if (xrayMode) 1f else 0f
        if (xrayMix != xrayTarget) {
            xrayMix += (xrayTarget - xrayMix) * (1 - exp(-dt * 9f))
            if (abs(xrayMix - xrayTarget) < 5e-3f) xrayMix = xrayTarget else busy = true
        }
        if (xrayMix > .01f && (plug?.flowing == true || drive != 0f || heat)) {
            run = (run + dt * if (plug?.flowing == true) CHARGE_MPS else .3f + abs(drive)) % Car3dScene.RUN_PERIOD
            busy = true
        }
        if (plug?.flowing == true) { flow = (flow + dt * if (plug?.mode == PlugMode.V2L) -FLOW else FLOW).let { it - kotlin.math.floor(it) }; busy = true }
        return busy
    }

    /** The manoeuvre comes, goes, or gives way to the next, once the last has faded; true while it moves. */
    private fun way(dt: Float): Boolean {
        if (wayTo == null && way == null && ahead == 0f) return false
        val was = listOf(ahead, wayShare, wayShift, way)
        ahead += ((if (wayTo != null) 1f else 0f) - ahead).coerceIn(-dt * 2f, dt * 2f)
        if (way?.shape != wayTo) {
            wayShare = maxOf(0f, wayShare - dt * 4f)
            if (wayShare == 0f) { way = wayTo?.let(::Car3dWay); wayShift = wayShiftTo }
        } else if (way != null) wayShare = minOf(1f, wayShare + dt * 3f)
        wayShift = if (abs(wayShift - wayShiftTo) < .01f) wayShiftTo else wayShift + (wayShiftTo - wayShift) * (1 - exp(-dt * 2.2f))
        // Its light runs with the car: nothing is drawn again and again at a red light
        if (speedMps > .3f) wayRun = (wayRun + dt * (1.5f + minOf(speedMps * .3f, 5f))) % WAY_PERIOD
        return was != listOf(ahead, wayShare, wayShift, way)
    }

    internal fun shot(now: Long): Car3dShot {
        val lit = signal != CarMotion.Signal.NONE && CarMotion.blinkOn(now - signalSince)
        val hazard = now < hazardUntil && CarMotion.blinkOn(now - hazardSince)
        val left = hazard || lit && signal != CarMotion.Signal.RIGHT
        val right = hazard || lit && signal != CarMotion.Signal.LEFT
        val connected = plug?.takeIf { it.connected == true }
        val showXray = xrayMix > .005f
        // The floor goes with the car over it, never at once: the colour it throws, the charge's bar
        val floorPaint = if (!showXray) look.paint else FloatArray(3) { look.paint[it] + (SHELL[it] - look.paint[it]) * xrayMix }
        val fx = if (!hero) null else Car3dShot.FloorFx(road, roadAlpha, power, phase, lightsOn, if (braking) 1f else if (lightsOn) .4f else 0f,
            left, right, soc, if (connected == null) 0 else if (connected.mode == PlugMode.V2L) 2 else 1, floorPaint, 1f - xrayMix,
            ahead, way, wayShare, wayShift, wayRun)
        val liveCabin = cabin?.let { c ->
            Car3dShot.Cabin(c.warm, c.power, cabinPhase, c.face, c.feet, c.screen, c.defrostFront, c.defrostRear, c.seatL, c.seatR, c.wheelHeat, c.rhd)
        }
        val activeCam = (camera ?: Car3dCamera.of(true, 0f, 0f, width.toFloat())).let(::appliedCamera)
        return Car3dShot(width.toFloat(), height.toFloat(), activeCam,
            Math.toRadians(angle.toDouble()).toFloat(), tilt * lean, windows.clone(), lightsOn, braking, left, right, look,
            connected?.let { p -> Car3dShot.Cable(if (p.mode == PlugMode.V2L) V2L else CHARGE, flow.takeIf { p.flowing }) },
            backdrop, fx, liveCabin, if (look.light) 0f else coat,
            if (!showXray) null else Car3dShot.Xray(charge, limit, heat, if (connected?.flowing != true) 0 else if (connected.mode == PlugMode.V2L) -1 else 1, fast,
                if (connected?.flowing == true) 0f else drive, run),
            xrayMix,
            doors.clone(), steer)
    }

    // ── Its surface ──

    override fun surfaceCreated(h: SurfaceHolder) {}

    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, hgt: Int) {
        if (failed) return
        if (useEngine) {
            val surf = h.surface
            engineSurface = surf
            Car3dEngine.attach(
                context.applicationContext, surf, w, hgt,
                first = { main.post { if (engineSurface === surf) showing = true } },
                plain = { main.post { if (engineSurface === surf) sized(TWICE) } },
                broken = { e -> main.post { if (engineSurface === surf) { Log.w(TAG, "engine fallback: $e"); giveUp() } } },
            )
            wake()
            return
        }
        val d = drawer ?: newDrawer().also { drawer = it }
        d.surface(h.surface, w, hgt)
        wake()
    }

    private fun newDrawer(): Car3dDrawer {
        lateinit var mine: Car3dDrawer
        // Said from its thread: one closed meanwhile has no say in the one there now
        fun said(what: () -> Unit) { main.post { if (drawer === mine) what() } }
        mine = Car3dDrawer(context.applicationContext, opaque = !onTop, xray = xray, first = { said { showing = true } },
            // Without smooth edges of its own, drawn twice as large; too slow, not so large, then smaller than the screen
            plain = { said { sized(TWICE) } }, slow = { said { sized(if (detail > 1f) 1f else LESS) } },
            broken = { e -> said { Log.w(TAG, "not drawn here, the picture stays: $e"); giveUp() } })
        return mine
    }

    /** It cannot be drawn: the picture at once, whether or not there had been a first one. */
    private fun giveUp() { failed = true; drop(); visibility = GONE; onShowing?.invoke(false) }

    override fun surfaceDestroyed(h: SurfaceHolder) = drop()

    /** The surface's pixels for one of the screen's. */
    private var detail = 1f
    private fun sized(to: Float) {
        detail = to
        if (width > 0 && height > 0) holder.setFixedSize((width * to).toInt(), (height * to).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, was: Int, before: Int) {
        super.onSizeChanged(w, h, was, before)
        if (detail != 1f) sized(detail)
    }

    private fun drop() {
        showing = false
        ticking = false; Choreographer.getInstance().removeFrameCallback(tick); main.removeCallbacks(edge)
        engineSurface?.let { Car3dEngine.detach(it); engineSurface = null }
        drawer?.close(); drawer = null
    }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); drop() }

    internal companion object {
        const val TAG = "Car3d"
        /** Emulator only: the change to the X-ray car held part of the way (0 to 1). */
        @Volatile internal var debugMix: Float? = null
        private const val CHARGE = 0x3DDC84
        private const val V2L = 0xFF9F43
        /** Across the whole view: a little more than half a turn. */
        private val TURN = Math.toRadians(220.0).toFloat()
        private const val FLOW = .55f
        /** How fast a charge runs in the X-ray car's cables, metres a second. */
        private const val CHARGE_MPS = .45f
        /** What its shell throws on the floor (linear light). */
        private val SHELL = floatArrayOf(.02f, .10f, .28f)
        /** A window goes right down in this long (its last read place is caught up with, never ahead of it). */
        private const val WINDOW_S = 1.2f
        /** A door swings fully open in this long. */
        private const val DOOR_S = .45f
        /** Maximum front wheel lock angle, radians. */
        private val MAX_STEER = Math.toRadians(32.0).toFloat()
        /** Orbit fling momentum cap, damping rate, and stop threshold (rad/s). */
        private const val MAX_FLING = 5.5f
        private const val FLING_DAMP = 4.2f
        private const val FLING_STOP = .02f
        /** On a head unit too slow for it: fewer pixels. */
        private const val LESS = .7f
        private const val TWICE = 2f
        /** MG4 Hero: the varnish's gleam, the wake sweep's turn, the road's speed on the screen at most (m/s) and its pattern's length. */
        private const val HERO_COAT = .45f
        private val SWEEP = Math.toRadians(14.0).toFloat()
        private const val ROAD_MOST = 6f
        private const val ROAD_PERIOD = 1.6f
        /** Between two brighter lengths of the way, metres: as its shader has it. */
        private const val WAY_PERIOD = 3.2f

        private const val SPRING = (2 * PI * 1.4).toFloat()
        private const val DAMPING = .55f
        private const val TILT_OVER_MS = 1_000L
        /** How many times the body's real angle the launch view shows. */
        internal const val LAUNCH_LEAN = 2.2f
        private val MOST_TILT = Math.toRadians(1.6).toFloat()

        /** The body's angle at this acceleration (m/s²): the tail squats pulling away, the nose dives braking. */
        fun tiltOf(acceleration: Float): Float {
            // Under what a change of 1 km/h read makes: nothing
            val a = if (abs(acceleration) < .45f) 0f else acceleration
            return (-a * Math.toRadians(if (a > 0) .34 else .23).toFloat()).coerceIn(-MOST_TILT, MOST_TILT)
        }
    }
}

/**
 * The 3D car's own thread and its GL context. Anything that goes wrong is told to [broken], never thrown: the head unit's screens go on.
 * [first]: the first picture is on the screen. [plain]: the head unit has no smooth edges. [slow]: pictures take too long, a smaller
 * surface is wanted.
 */
internal class Car3dDrawer(private val context: Context, private val opaque: Boolean = false, private val xray: Boolean = false, private val first: () -> Unit, private val plain: () -> Unit, private val slow: () -> Unit, private val broken: (Throwable) -> Unit) {
    private val thread = GuardedThread("car3d") { fail(it) }.apply { start() }
    private val handler = Handler(thread.looper)
    private val next = AtomicReference<Car3dShot?>()
    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var gl: EGLContext = EGL14.EGL_NO_CONTEXT
    private var out: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null
    private var scene: Car3dScene? = null
    private var surface: Surface? = null
    private var w = 0
    private var h = 0
    private var drawn = 0
    private var openedAt = 0L
    private var over = false
    /** The page is going: its surface may go at any moment, and what fails then is no fault of the head unit's. */
    @Volatile private var closing = false
    /** What the quickest of the last pictures timed took, start to finish, ms: the others also waited for the screen. */
    private var cost = Float.MAX_VALUE
    private var timed = 0
    private var asked = 0
    private var smooth = 0

    fun surface(s: Surface, w: Int, h: Int) { handler.post { if (!over) { if (surface !== s) { leave(); surface = s }; this.w = w; this.h = h } } }

    /** [shot] drawn as soon as possible; one not drawn yet is replaced: never a queue behind the car. */
    fun draw(shot: Car3dShot) { if (next.getAndSet(shot) == null) handler.post(::render) }

    /** Everything given back. Waits for the picture being drawn: the surface is gone after this. */
    fun close() {
        closing = true
        val done = CountDownLatch(1)
        handler.post { try { over = true; next.set(null); leave() } finally { done.countDown() } }
        thread.quitSafely()
        if (Thread.currentThread() !== thread) done.await(CLOSE_MS, TimeUnit.MILLISECONDS)
    }

    private fun fail(e: Throwable) { if (over) return; over = true; try { leave() } catch (_: Throwable) {}; if (!closing) broken(e) }

    private fun render() {
        val shot = next.getAndSet(null) ?: return
        if (over || closing || surface == null || w <= 0 || h <= 0) return
        val start = SystemClock.elapsedRealtimeNanos()
        if (scene == null) enter()
        val s = scene ?: return
        // As large as the surface really is now: for a moment after a change of size, still what it was
        val realW = sizeOf(EGL14.EGL_WIDTH, w); val realH = sizeOf(EGL14.EGL_HEIGHT, h)
        s.draw(shot, realW, realH)
        if (!EGL14.eglSwapBuffers(display, out)) {
            // The graphics went (another app's crash, the head unit asleep): made again at once, a car standing still draws nothing more
            val why = EGL14.eglGetError()
            Log.w(Car3dView.TAG, "swap: 0x${Integer.toHexString(why)}")
            leave()
            check(++lost <= MOST_LOST) { "the picture is lost each time: 0x${Integer.toHexString(why)}" }
            if (next.compareAndSet(null, shot)) handler.post(::render)
            return
        }
        app.mg4dash.system.HeadPerf.pictures++
        lost = 0
        // Then once more: nothing may move for a long time, and the last picture has to be the right one
        if ((realW != w || realH != h) && again < MOST_AGAIN) { again++; if (next.compareAndSet(null, shot)) handler.post(::render) } else again = 0
        if (drawn++ == 0) {
            Log.i(Car3dView.TAG, "first picture ${SystemClock.uptimeMillis() - openedAt} ms after opening, $w × $h, smooth $smooth, ${GLES20.glGetString(GLES20.GL_RENDERER)}")
            first()
        }
    }
    private var lost = 0
    private var again = 0
    private fun sizeOf(what: Int, wanted: Int) = IntArray(1).let { if (EGL14.eglQuerySurface(display, out, what, it, 0) && it[0] > 0) it[0] else wanted }

    private fun measure(ms: Float) {
        cost = minOf(cost, ms)
        if (++timed % JUDGED_BY != 0) return
        if (timed == JUDGED_BY || timed % (15 * JUDGED_BY) == 0) Log.i(Car3dView.TAG, "%.1f ms a picture at ${sizeOf(EGL14.EGL_WIDTH, w)} × ${sizeOf(EGL14.EGL_HEIGHT, h)}".format(java.util.Locale.ROOT, cost))
        // Nothing left to take away: the picture is better than a car that stutters
        check(asked < 2 || cost < TOO_SLOW_MS) { "too slow here: ${cost.toInt()} ms a picture" }
        if (cost > SLOW_MS && asked < 2) { asked++; timed = 0; Log.w(Car3dView.TAG, "slow here: fewer pixels"); slow() }
        cost = Float.MAX_VALUE
    }

    private fun enter() {
        openedAt = SystemClock.uptimeMillis(); drawn = 0
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, v, 0, v, 1)) { "no display: ${EGL14.eglGetError()}" }
        // Smooth edges where the screen can, plain ones otherwise
        config = listOf(4 to 24, 4 to 16, 2 to 16, 0 to 24, 0 to 16).firstNotNullOfOrNull { (samples, depth) -> choose(samples, depth) }
        val c = checkNotNull(config) { "no picture format with transparency and depth" }
        gl = EGL14.eglCreateContext(display, c, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(gl != EGL14.EGL_NO_CONTEXT) { "no context: ${EGL14.eglGetError()}" }
        out = EGL14.eglCreateWindowSurface(display, c, surface, intArrayOf(EGL14.EGL_NONE), 0)
        check(out != EGL14.EGL_NO_SURFACE) { "no surface: ${EGL14.eglGetError()}" }
        check(EGL14.eglMakeCurrent(display, out, out, gl)) { "not made current: ${EGL14.eglGetError()}" }
        scene = Car3dScene(Car3dModel.get(context), if (xray) Car3dModel.inside(context) else null)
        smooth = IntArray(1).also { EGL14.eglGetConfigAttrib(display, c, EGL14.EGL_SAMPLES, it, 0) }[0]
        if (smooth < 2 && asked == 0) plain()
    }

    private fun choose(samples: Int, depth: Int): EGLConfig? {
        val alpha = if (opaque) 0 else 8
        val wanted = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, alpha, EGL14.EGL_DEPTH_SIZE, depth,
            EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT, EGL14.EGL_NONE)
        val some = arrayOfNulls<EGLConfig>(16); val n = IntArray(1)
        if (!EGL14.eglChooseConfig(display, wanted, 0, some, 0, some.size, n, 0)) return null
        fun of(c: EGLConfig, what: Int) = IntArray(1).also { EGL14.eglGetConfigAttrib(display, c, what, it, 0) }[0]
        // Exactly 8 bits each: a surface with more has too little transparency
        val fits = some.take(n[0]).filterNotNull().filter { of(it, EGL14.EGL_RED_SIZE) == 8 }
        // Behind the window, one without transparency first, any with 8 bits of colour failing that
        return fits.firstOrNull { of(it, EGL14.EGL_ALPHA_SIZE) == alpha } ?: fits.firstOrNull().takeIf { opaque }
    }

    private fun leave() {
        scene = null
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (out != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, out)
        // The car's buffers go with it
        if (gl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, gl)
        out = EGL14.EGL_NO_SURFACE; gl = EGL14.EGL_NO_CONTEXT
        EGL14.eglReleaseThread()
        display = EGL14.EGL_NO_DISPLAY
    }

    private companion object {
        /** One picture in this many is timed, and this many timed ones judged together. */
        const val MEASURE_EVERY = 20
        const val JUDGED_BY = 4
        /** Half the time there is between two pictures at 30 a second. */
        const val SLOW_MS = 17f
        /** Fewer than 25 pictures a second, whatever is done about it. */
        const val TOO_SLOW_MS = 40f
        const val MOST_LOST = 3
        const val MOST_AGAIN = 5
        const val CLOSE_MS = 500L
    }
}
