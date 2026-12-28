package app.mg4dash.showroom

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** One picture of the 3D car, made on the main thread and drawn on the car's own ([Car3dDrawer]). */
internal class Car3dShot(
    /** The view's size, in its own pixels (the surface may have fewer). */
    val w: Float, val h: Float, val camera: Car3dCamera,
    /** The wheels' angle, forwards, the body's nose-down tilt, and front wheels' steering angle: radians. */
    val wheels: Float = 0f, val tilt: Float = 0f,
    /** Each window, front left, front right, rear left, rear right: 0 closed to 1 open. */
    val windows: FloatArray = FloatArray(4),
    val headlights: Boolean = false, val braking: Boolean = false, val left: Boolean = false, val right: Boolean = false,
    val look: Look = Look(), val cable: Cable? = null,
    /** MG4 Hero only (all null or 0 on the Vehicle page): the studio behind the car, what moves on its floor, the warmth in the cabin, the varnish's extra gleam. */
    val backdrop: Backdrop? = null, val floorFx: FloorFx? = null, val cabin: Cabin? = null, val coat: Float = 0f,
    /** The Energy page's car: a shell of light round its battery, motor and cables. */
    val xray: Xray? = null,
    /** Continuous morph 0f (solid paint) -> 1f (full glowing X-ray) inside one Car3dScene. */
    val xrayMix: Float = if (xray != null) 1f else 0f,
    /** Each door, front left, front right, rear left, rear right: 0 closed to 1 open. */
    val doors: FloatArray = FloatArray(4),
    /** Front wheel steering angle: radians, positive turning left. */
    val steer: Float = 0f,
) {
    /**
     * The battery's charge [soc] and the [limit] it stops at (0 to 1, null none), its [heat]ing; what runs in the cables: [charge] 1 from the
     * mains, -1 to them (V2L), straight to the battery when [fast]; [drive] 0 to 1 to the wheels, 0 to -1 back from them; [run] how far it has gone (metres).
     */
    class Xray(val soc: Float, val limit: Float?, val heat: Boolean, val charge: Int, val fast: Boolean, val drive: Float, val run: Float)

    /** A surface of its own behind the window: [base] with a pool of [glow] behind the car. */
    class Backdrop(val base: Int, val glow: Int)

    /**
     * [road] how far the road has run under the car (metres) and [roadAlpha] how much of it shows; [power] -1 (regenerating) to 1
     * (all of it drawn) and [phase] how far its stream has gone (turns); the lamps' light on the floor; [soc] 0 to 1 with [mode] 0 none,
     * 1 charging, 2 V2L; [paint] the car's colour, thrown back by the floor.
     */
    class FloorFx(
        val road: Float = 0f, val roadAlpha: Float = 0f, val power: Float = 0f, val phase: Float = 0f,
        val head: Boolean = false, val tail: Float = 0f, val left: Boolean = false, val right: Boolean = false,
        val soc: Float = 0f, val mode: Int = 0, val paint: FloatArray? = null,
        /** How much of the charge's bar shows: it goes as the X-ray car comes. */
        val bar: Float = 1f,
        /** On a route: how much of the longer road shows, the next manoeuvre on it and how much of that, how far its crossing is moved, how far its light has run (metres). */
        val ahead: Float = 0f, val way: Car3dWay? = null, val wayShare: Float = 0f, val wayShift: Float = 0f, val wayRun: Float = 0f,
    )

    /** The climate running: [warm] or cool, optional airflow, defrost and seat/wheel heat glows. */
    class Cabin(
        val warm: Boolean,
        val power: Float = .65f,
        val phase: Float = 0f,
        val face: Boolean = false,
        val feet: Boolean = false,
        val screen: Boolean = false,
        val defrostFront: Boolean = false,
        val defrostRear: Boolean = false,
        val seatL: Int = 0,
        val seatR: Int = 0,
        val wheelHeat: Boolean = false,
        val rhd: Boolean = false,
    )

    /**
     * [paint] and [roof] in linear light (the same array: a roof in the body's paint); [metal] and [gloss] 0 to 1; [light] the theme;
     * [floor] the texture under the car; [pattern] a [CarPaint.Pattern]'s place, 0 none; [shown] the parts chosen ([Car3dModel.Part.only]).
     */
    class Look(val paint: FloatArray = floatArrayOf(.1f, .3f, .6f), val roof: FloatArray = floatArrayOf(.004f, .004f, .005f),
        val metal: Float = 0f, val gloss: Float = 1f, val light: Boolean = false, val floor: Bitmap? = null,
        val pattern: Int = 0, val shown: Set<String> = setOf("xp18", "spoiler"))

    /** The charging cable: what runs in it, [flow] how far it has gone (turns), null when nothing does. */
    class Cable(val colour: Int, val flow: Float?)
}

/**
 * The 3D car drawn with OpenGL ES 2.0: the floor of [CarFloor] under it, the car, its lit lamps, their halos. Nothing kept from one
 * picture to the next but the car itself in the graphics memory. Everything here on the thread that has the GL context.
 */
internal class Car3dScene(private val model: Car3dModel, inside: Car3dModel? = null) {
    /** A model in the graphics memory, with each part's motion role pre-indexed once. */
    private class Mesh(val model: Car3dModel) {
        val buffers = IntArray(2).also { GLES20.glGenBuffers(2, it, 0) }
        val roles: Array<Role> = Array(model.parts.size) { i ->
            val n = model.parts[i].name
            when {
                n == "suspension" -> Role.Suspension
                n == "front_left" || n == "front_right" -> Role.FrontWheel
                n == "front_left_caliper" || n == "front_right_caliper" -> Role.FrontCaliper
                n == "rear_left" || n == "rear_right" -> Role.RearWheel
                n in GEARS -> Role.Gear(GEARS.getValue(n))
                n in DOORS -> Role.Door(DOORS.indexOf(n))
                n in WINDOWS -> Role.Window(WINDOWS.indexOf(n))
                else -> Role.Static
            }
        }
        /** Each part's place on the car at rest: a pattern stays on a door that opens. */
        val rests: Map<Car3dModel.Part, FloatArray> = java.util.IdentityHashMap<Car3dModel.Part, FloatArray>().apply {
            for (p in model.parts) { val from = if (p.parent < 0) null else get(model.parts[p.parent]); put(p, FloatArray(3) { p.at[it] + (from?.get(it) ?: 0f) }) }
        }
        init {
            for ((i, target) in listOf(GLES20.GL_ARRAY_BUFFER, GLES20.GL_ELEMENT_ARRAY_BUFFER).withIndex()) {
                val data = if (i == 0) model.vertices else model.indices
                GLES20.glBindBuffer(target, buffers[i]); GLES20.glBufferData(target, data.capacity(), data.position(0), GLES20.GL_STATIC_DRAW)
            }
        }
    }

    private sealed class Role {
        data object Static : Role()
        data object Suspension : Role()
        data object FrontWheel : Role()
        data object FrontCaliper : Role()
        data object RearWheel : Role()
        class Gear(val ratio: Float) : Role()
        class Door(val index: Int) : Role()
        class Window(val index: Int) : Role()
    }

    private class Program(vertex: String, fragment: String) {
        val id = GLES20.glCreateProgram()
        private val places = HashMap<String, Int>()

        init {
            for ((type, text) in listOf(GLES20.GL_VERTEX_SHADER to vertex, GLES20.GL_FRAGMENT_SHADER to fragment)) {
                val s = GLES20.glCreateShader(type)
                GLES20.glShaderSource(s, text); GLES20.glCompileShader(s)
                val ok = IntArray(1); GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
                check(ok[0] != 0) { "shader: ${GLES20.glGetShaderInfoLog(s)}" }
                GLES20.glAttachShader(id, s); GLES20.glDeleteShader(s)
            }
            ATTRIBUTES.forEachIndexed { i, a -> GLES20.glBindAttribLocation(id, i, a) }
            GLES20.glLinkProgram(id)
            val ok = IntArray(1); GLES20.glGetProgramiv(id, GLES20.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "program: ${GLES20.glGetProgramInfoLog(id)}" }
        }

        fun at(name: String) = places.getOrPut(name) { GLES20.glGetUniformLocation(id, name) }
        fun use() = GLES20.glUseProgram(id)
        fun set(name: String, vararg v: Float) = when (v.size) {
            1 -> GLES20.glUniform1f(at(name), v[0]); 2 -> GLES20.glUniform2f(at(name), v[0], v[1])
            3 -> GLES20.glUniform3f(at(name), v[0], v[1], v[2]); else -> GLES20.glUniform4f(at(name), v[0], v[1], v[2], v[3])
        }
        fun matrix(name: String, m: FloatArray) = GLES20.glUniformMatrix4fv(at(name), 1, false, m, 0)
    }

    private val body = Program(CAR_VERTEX, CAR_FRAGMENT)
    // Made only for a paint of several colours
    private val painted by lazy { Program(PATTERN + CAR_VERTEX, PATTERN + CAR_FRAGMENT) }
    private val lamp = Program(CAR_VERTEX, LAMP_FRAGMENT)
    private val halo = Program(FLAT_VERTEX, HALO_FRAGMENT)
    private val ground = Program(FLAT_VERTEX, FLOOR_FRAGMENT)
    // Made only for MG4 Hero: the Vehicle page never pays for them, nor fails with them
    private val studio by lazy { Program(FLAT_VERTEX, STUDIO_FRAGMENT) }
    private val stage by lazy { Program(FLAT_VERTEX, STAGE_FRAGMENT) }
    // Made only on a route
    private val route by lazy { Program(WAY_VERTEX, WAY_FRAGMENT) }
    // Made only for the X-ray car
    private val solid by lazy { Program(CAR_VERTEX, INSIDE_FRAGMENT) }
    private val shell by lazy { Program(CAR_VERTEX, SHELL_FRAGMENT) }
    private val car = Mesh(model)
    private val inside = inside?.let(::Mesh)
    private val buffers = IntArray(2).also { GLES20.glGenBuffers(2, it, 0) }
    private val cableCount: Int
    private val floor = IntArray(1)
    private var floorShown: Bitmap? = null
    /** The choices of the picture being drawn. */
    private var shown: Set<String> = emptySet()

    init {
        fun fill(target: Int, buffer: Int, data: ByteBuffer) {
            GLES20.glBindBuffer(target, buffer)
            GLES20.glBufferData(target, data.capacity(), data.position(0), GLES20.GL_STATIC_DRAW)
        }
        val (tube, turns) = cable(model.unit)
        cableCount = turns.capacity() / 2
        fill(GLES20.GL_ARRAY_BUFFER, buffers[0], tube)
        fill(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[1], turns)
        val trouble = GLES20.glGetError()
        check(trouble == GLES20.GL_NO_ERROR) { "the car does not fit in the graphics memory: $trouble" }
    }

    /** [s] drawn on a surface of [w] × [h] pixels. */
    fun draw(s: Car3dShot, w: Int, h: Int) {
        shown = s.look.shown
        GLES20.glViewport(0, 0, w, h)
        GLES20.glDepthMask(true)
        GLES20.glClearColor(0f, 0f, 0f, if (s.backdrop != null) 1f else 0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glDisable(GLES20.GL_CULL_FACE)
        val sight = s.camera.matrix(s.w, s.h); val eye = s.camera.eye()
        s.backdrop?.let { backdrop(s, it, w, h) }
        floor(s, sight, w, h)
        s.floorFx?.let {
            // Further than the car's own depth goes
            val far = if (it.ahead > 0f) s.camera.matrix(s.w, s.h, Car3dCamera.ROAD_AHEAD) else sight
            floorFx(it, far, s.look.light)
            if (it.way != null && it.wayShare > 0f) way(it.way, it, far, s.look.light)
        }

        val places = places(car, s)
        val x = s.xray; val within = inside
        val mix = if (x != null && within != null) s.xrayMix.coerceIn(0f, 1f) else 0f
        if (mix >= .995f && x != null && within != null) { xray(x, s, within, sight, eye, places); return }
        // One picture fading over the other: the whole X-ray car, then the solid one over it, as see-through as [mix] says
        val fading = mix > .005f && x != null && within != null
        if (fading) xray(x!!, s, within!!, sight, eye, places, halos = false)
        val bodyAlpha = if (fading) 1f - mix else 1f
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthFunc(GLES20.GL_LEQUAL); GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        body.use()
        body.set("uUnit", model.unit); body.set("uEye", eye[0], eye[1], eye[2])
        if (fading) {
            // Its depth alone first: then only what is nearest fades, never the seats and the far doors through the near ones
            GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
            GLES20.glColorMask(false, false, false, false)
            parts(car, body, sight, places) { use, _ -> use == Car3dModel.Use.PAINT || use == Car3dModel.Use.ROOF || use == Car3dModel.Use.PARTS }
            GLES20.glColorMask(true, true, true, true)
            GLES20.glDepthMask(false)
            GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        }
        body.set("uLens", 0f); body.set("uCoat", s.coat); body.set("uAlpha", bodyAlpha)
        val look = s.look; val several = look.pattern != 0
        fun inPaint(use: Car3dModel.Use) = use == Car3dModel.Use.PAINT || use == Car3dModel.Use.ROOF && look.roof === look.paint
        parts(car, body, sight, places) { use, part ->
            when {
                inPaint(use) -> if (several) return@parts false else tint(look.paint, look.metal, look.gloss)
                use == Car3dModel.Use.ROOF -> tint(look.roof, 0f, .9f)
                // The XPower's callipers are orange
                use == Car3dModel.Use.PARTS && part.name.endsWith("_caliper") -> tint(CALIPER, 0f, .6f)
                use == Car3dModel.Use.PARTS -> body.set("uTint", 0f, 0f, 0f, 0f)
                else -> return@parts false
            }
            true
        }
        if (several) painted.let { with ->
            with.use()
            with.set("uUnit", model.unit); with.set("uEye", eye[0], eye[1], eye[2]); with.set("uLens", 0f); with.set("uCoat", s.coat); with.set("uAlpha", bodyAlpha)
            with.set("uTint", look.paint[0], look.paint[1], look.paint[2], 1f); with.set("uFinish", look.metal, look.gloss); with.set("uPattern", look.pattern.toFloat())
            parts(car, with, sight, places) { use, part ->
                val mine = inPaint(use)
                if (mine) { val at = car.rests.getValue(part); with.set("uRest", at[0], at[1], at[2]) }
                mine
            }
            body.use()
        }
        // Solid in both pictures
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_BLEND)
        s.cable?.let { cable(it, sight) }

        // The lamps lit, on the still ones; then the covers over them
        lamp.use()
        lamp.set("uUnit", model.unit); lamp.set("uEye", eye[0], eye[1], eye[2]); lamp.set("uFlow", -1f); lamp.set("uShare", 1f)
        // The brake light lies a millimetre over the running light: always in front of it, however coarse the depth
        GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        parts(car, lamp, sight, places) { use, part ->
            val c = if (use.light) lit(use, part.name, s) else null
            if (c != null) lamp.set("uGlow", c[0], c[1], c[2])
            over(use)
            c != null
        }
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDepthMask(false)
        body.use()
        body.set("uAlpha", bodyAlpha)
        parts(car, body, sight, places) { use, _ ->
            when (use) {
                Car3dModel.Use.FRONT_LENS -> { body.set("uTint", .002f, .002f, .003f, 1f); body.set("uLens", .16f) }
                Car3dModel.Use.REAR_LENS -> { body.set("uTint", .10f, .004f, .005f, 1f); body.set("uLens", .5f) }
                else -> return@parts false
            }
            body.set("uFinish", 0f, 1f)
            true
        }
        // The lamps at the back shine through theirs, the brakes most of all
        GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)
        lamp.use(); GLES20.glEnable(GLES20.GL_POLYGON_OFFSET_FILL)
        parts(car, lamp, sight, places) { use, part ->
            val share = THROUGH[part.name]
            over(use)
            val c = if (share != null && use.light) lit(use, part.name, s) else null
            if (c != null) { lamp.set("uGlow", c[0], c[1], c[2]); lamp.set("uShare", share!! * bodyAlpha) }
            c != null
        }
        GLES20.glDisable(GLES20.GL_POLYGON_OFFSET_FILL)
        halos(s, sight, eye, places)
        s.cabin?.let { cabin(it, s, sight, bodyAlpha) }
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_BLEND)
    }

    // ── The X-ray car ──

    /** What is inside first, as solid things; then the shells over it, light added to light: whatever their order. */
    private fun xray(x: Car3dShot.Xray, s: Car3dShot, within: Mesh, sight: FloatArray, eye: FloatArray, places: List<FloatArray>, halos: Boolean = true) {
        GLES20.glEnable(GLES20.GL_DEPTH_TEST); GLES20.glDepthFunc(GLES20.GL_LEQUAL); GLES20.glDepthMask(true)
        GLES20.glDisable(GLES20.GL_BLEND)
        val insides = places(within, s)
        solid.use()
        solid.set("uUnit", model.unit); solid.set("uEye", eye[0], eye[1], eye[2])
        solid.set("uLight", if (s.look.light) 1f else 0f)
        solid.set("uBattery", x.soc, x.limit ?: 2f, if (x.heat) 1f else 0f)
        val moving = x.charge != 0 || x.drive != 0f || x.heat
        // Where the cells' light goes: to them from the charge port or the braking wheels, away from them otherwise
        val into = x.charge > 0 || x.charge == 0 && x.drive < 0f
        solid.set("uCells", if (x.charge != 0 || x.drive != 0f) 1f else 0f, if (into) x.run else -x.run)
        val drive = abs(x.drive)
        parts(within, solid, sight, insides) { use, _ ->
            solid.set("uCell", if (use == Car3dModel.Use.CELL) 1f else 0f)
            solid.set("uMetal", if (use == Car3dModel.Use.METAL) 1f else 0f)
            when (use) {
                Car3dModel.Use.METAL, Car3dModel.Use.SOLID, Car3dModel.Use.CELL -> flow(null, 0f, 0f, 1f)
                Car3dModel.Use.DRIVE -> flow(if (x.drive < 0f) GREEN else ORANGE, if (drive > 0f) .35f + .65f * drive else 0f, if (x.drive < 0f) -x.run else x.run, PULSE)
                Car3dModel.Use.WINDING -> flow(if (x.drive < 0f) GREEN else ORANGE, .5f * drive, 0f, 0f)
                Car3dModel.Use.AC -> flow(if (x.charge < 0) ORANGE else GREEN, if (x.charge < 0 || x.charge > 0 && !x.fast) 1f else 0f, x.charge * x.run, PULSE)
                Car3dModel.Use.DC -> flow(GREEN, if (x.charge > 0 && x.fast) 1f else 0f, x.run, PULSE)
                Car3dModel.Use.COLD -> flow(COLD, if (moving) .55f else .15f, x.run * .5f, 2 * PULSE)
                Car3dModel.Use.WARM -> flow(PINK, if (moving) .55f else .15f, x.run * .5f, 2 * PULSE)
                else -> return@parts false
            }
            true
        }
        // The brakes are the car's own
        body.use()
        body.set("uUnit", model.unit); body.set("uEye", eye[0], eye[1], eye[2]); body.set("uLens", 0f); body.set("uCoat", 0f); body.set("uAlpha", 1f); tint(CALIPER, 0f, .6f)
        parts(car, body, sight, places) { use, part -> use == Car3dModel.Use.PARTS && part.name.endsWith("_caliper") }
        s.cable?.let { cable(it, sight) }
        lamp.use()
        lamp.set("uUnit", model.unit); lamp.set("uEye", eye[0], eye[1], eye[2]); lamp.set("uFlow", -1f); lamp.set("uShare", 1f)
        parts(car, lamp, sight, places) { use, part ->
            val c = if (use.light) lit(use, part.name, s) else null
            if (c != null) lamp.set("uGlow", c[0], c[1], c[2])
            c != null
        }

        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)
        GLES20.glDepthMask(false)
        if (s.look.light) tinting()
        shell.use(); shell.set("uLight", if (s.look.light) 1f else 0f)
        shell.set("uUnit", model.unit); shell.set("uEye", eye[0], eye[1], eye[2])
        parts(within, shell, sight, insides) { use, _ ->
            when (use) {
                Car3dModel.Use.HOUSING -> { shell.set("uHue", .60f, .80f, 1f); shell.set("uRim", .015f, .30f) }
                Car3dModel.Use.FRAME -> { shell.set("uHue", .55f, .92f, .97f); shell.set("uRim", .07f, .34f) }
                else -> return@parts false
            }
            true
        }
        parts(car, shell, sight, places) { use, part ->
            when {
                part.name.endsWith("_caliper") || use.light -> return@parts false
                part.name.startsWith("window_") || use == Car3dModel.Use.FRONT_LENS || use == Car3dModel.Use.REAR_LENS -> { shell.set("uHue", .50f, .78f, 1f); shell.set("uRim", .012f, .26f) }
                use != Car3dModel.Use.PARTS -> { shell.set("uHue", .30f, .62f, 1f); shell.set("uRim", .022f, .62f) }
                part.name in WHEELS || part.only != null && part.name.endsWith(part.only) && part.only != "spoiler" && part.only != "lip" -> { shell.set("uHue", .42f, .68f, 1f); shell.set("uRim", .008f, .20f) }
                else -> { shell.set("uHue", .36f, .62f, 1f); shell.set("uRim", .004f, .13f) }
            }
            true
        }
        if (halos) halos(s, sight, eye, places)
        GLES20.glDepthMask(true); GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDisable(GLES20.GL_BLEND)
    }

    /** What runs in the next part: its colour, how bright, how far it has gone and the metres between two pulses (0: it only glows). */
    private fun flow(hue: FloatArray?, gain: Float, run: Float, apart: Float) {
        if (hue == null) solid.set("uHue", 0f, 0f, 0f) else solid.set("uHue", hue[0], hue[1], hue[2])
        solid.set("uFlow", gain, run, apart)
    }

    private fun tint(c: FloatArray, metal: Float, gloss: Float) { body.set("uTint", c[0], c[1], c[2], 1f); body.set("uFinish", metal, gloss) }

    /** Each part's place in the world, turned as [s] says. */
    private fun places(mesh: Mesh, s: Car3dShot): List<FloatArray> {
        val parts = mesh.model.parts
        val done = ArrayList<FloatArray>(parts.size)
        for (i in parts.indices) {
            val p = parts[i]
            val here = when (val r = mesh.roles[i]) {
                Role.Suspension -> Car3dMatrix.place(p.at, 0, s.tilt)
                Role.FrontWheel -> Car3dMatrix.placeSteerRoll(p.at, s.steer, s.wheels)
                Role.FrontCaliper -> Car3dMatrix.place(p.at, 1, s.steer)
                Role.RearWheel -> Car3dMatrix.place(p.at, 0, s.wheels)
                is Role.Gear -> Car3dMatrix.place(p.at, 0, s.wheels * r.ratio)
                is Role.Door -> Car3dMatrix.place(p.at, 1, DOOR_OPEN[r.index] * s.doors[r.index].coerceIn(0f, 1f))
                is Role.Window -> Car3dMatrix.place(p.at, 2, OPEN[r.index] * s.windows[r.index].coerceIn(0f, 1f))
                Role.Static -> Car3dMatrix.place(p.at)
            }
            done += if (p.parent < 0) here else Car3dMatrix.times(done[p.parent], here)
        }
        return done
    }

    /** Every draw [wanted] says yes to, having set its colours. */
    private inline fun parts(mesh: Mesh, with: Program, sight: FloatArray, places: List<FloatArray>, wanted: (Car3dModel.Use, Car3dModel.Part) -> Boolean) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, mesh.buffers[0]); GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, mesh.buffers[1])
        for (i in 0 until 3) GLES20.glEnableVertexAttribArray(i)
        mesh.model.parts.forEachIndexed { i, p ->
            if (p.only != null && p.only !in shown) return@forEachIndexed
            var placed = false
            for (d in p.draws) {
                if (!wanted(d.use, p)) continue
                if (!placed) { with.matrix("uPlace", places[i]); with.matrix("uSight", Car3dMatrix.times(sight, places[i])); placed = true }
                pointers(d.vertex * Car3dModel.VERTEX_BYTES)
                GLES20.glDrawElements(GLES20.GL_TRIANGLES, d.count, GLES20.GL_UNSIGNED_SHORT, d.index * 2)
            }
        }
    }

    private fun pointers(from: Int) {
        GLES20.glVertexAttribPointer(0, 4, GLES20.GL_SHORT, false, Car3dModel.VERTEX_BYTES, from)
        GLES20.glVertexAttribPointer(1, 3, GLES20.GL_BYTE, true, Car3dModel.VERTEX_BYTES, from + 8)
        GLES20.glVertexAttribPointer(2, 4, GLES20.GL_UNSIGNED_BYTE, true, Car3dModel.VERTEX_BYTES, from + 12)
    }

    // ── The lights ──

    /** The brake light in front of the running light under it, by the same in each pass. */
    private fun over(use: Car3dModel.Use) = if (use == Car3dModel.Use.BRAKE) GLES20.glPolygonOffset(-1f, -4f) else GLES20.glPolygonOffset(0f, 0f)

    /** The halos of the lamps lit, seen from their own end of the car only. */
    private fun halos(s: Car3dShot, sight: FloatArray, eye: FloatArray, places: List<FloatArray>) {
        GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)   // added to what is behind
        halo.use(); halo.matrix("uSight", sight)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        for (i in 1 until 3) GLES20.glDisableVertexAttribArray(i)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, SQUARE)
        val d = s.camera.looks(); val across = floatArrayOf(sin(s.camera.yaw), 0f, cos(s.camera.yaw)); val up = Car3dCamera.cross(across, d)
        model.parts.forEachIndexed { i, p ->
            if (p.glows.isEmpty() || p.only != null && p.only !in shown) return@forEachIndexed
            val use = p.draws.first { it.use.light }.use
            // Braking, the brake light's halo is over the same bar
            if (use == Car3dModel.Use.TAIL && s.braking) return@forEachIndexed
            val c = lit(use, p.name, s) ?: return@forEachIndexed
            val (strength, size) = HALOS.getValue(use)
            for (g in p.glows) {
                val at = Car3dMatrix.point(places[i], g.at)
                val away = floatArrayOf(eye[0] - at[0], eye[1] - at[1], eye[2] - at[2]); val far = sqrt(away[0] * away[0] + away[1] * away[1] + away[2] * away[2])
                // Seen from its own end, less and less towards the side; the mirror's and the corners' from the side as well
                val facing = (if (g.front) away[2] else -away[2]) / far
                val seen = ((facing + .35f) / .7f).coerceIn(0f, 1f)
                if (seen <= 0f) continue
                val k = (if (use == Car3dModel.Use.DAYTIME && !s.headlights) .45f else 1f) * strength * seen * if (s.look.light) .6f else 1f
                // A small lamp has a small halo: the one in the spoiler
                val own = size * if (max(g.size[0], g.size[1]) < SMALL) .6f else 1f
                // As long as its lamp is seen to be, and no taller
                val wide = own + 1.4f * spread(g.size, across); val tall = own + .9f * spread(g.size, up)
                // A little in front of its lamp, for the body not to cut it
                halo.set("uAt", at[0] + away[0] / far * .22f, at[1] + away[1] / far * .22f, at[2] + away[2] / far * .22f)
                halo.set("uAcross", across[0] * wide, across[1] * wide, across[2] * wide); halo.set("uUp", up[0] * tall, up[1] * tall, up[2] * tall)
                halo.set("uGlow", c[0] * k, c[1] * k, c[2] * k)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            }
        }
    }

    /** How far a lamp of [size] goes from its middle in a [direction]. */
    private fun spread(size: FloatArray, direction: FloatArray) = sqrt((0..2).sumOf { val d = size[it] * direction[it]; (d * d).toDouble() }).toFloat()

    // ── The floor and the cable ──

    private fun floor(s: Car3dShot, sight: FloatArray, w: Int, h: Int) {
        val picture = s.look.floor ?: return
        if (floor[0] == 0) GLES20.glGenTextures(1, floor, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, floor[0])
        if (picture !== floorShown) {
            for ((k, v) in listOf(GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR, GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE, GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE)) GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, k, v)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, picture, 0)
            floorShown = picture
        }
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        ground.use(); ground.matrix("uSight", sight)
        ground.set("uAt", 0f, 0f, 0f); ground.set("uAcross", CarFloor.HALF, 0f, 0f); ground.set("uUp", 0f, 0f, -CarFloor.HALF)
        // Fading out well before the view's edges: the floor is never cut
        ground.set("uEdge", 1f / w, 1f / h, .22f, .12f)
        GLES20.glUniform1i(ground.at("uPicture"), 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnableVertexAttribArray(0)
        for (i in 1 until 3) GLES20.glDisableVertexAttribArray(i)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, SQUARE)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    // ── MG4 Hero's studio ──

    /** A quad over the floor or the screen: nothing else of the car's buffers in use. */
    private fun square() {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glEnableVertexAttribArray(0)
        for (i in 1 until 3) GLES20.glDisableVertexAttribArray(i)
        GLES20.glVertexAttribPointer(0, 2, GLES20.GL_FLOAT, false, 0, SQUARE)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun backdrop(s: Car3dShot, b: Car3dShot.Backdrop, w: Int, h: Int) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false); GLES20.glDisable(GLES20.GL_BLEND)
        studio.use(); studio.matrix("uSight", Car3dMatrix.identity())
        studio.set("uAt", 0f, 0f, 0f); studio.set("uAcross", 1f, 0f, 0f); studio.set("uUp", 0f, 1f, 0f)
        // Behind the car wherever it has glided to
        studio.set("uCentre", s.camera.cx / s.w * 2 - 1, 1 - s.camera.cy / s.h * 2)
        studio.set("uAspect", w.toFloat() / h)
        rgb(studio, "uBase", b.base); rgb(studio, "uGlow", b.glow)
        square()
    }

    private fun rgb(p: Program, name: String, c: Int) = p.set(name, (c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)

    /** Light on the light: by day what would shine is taken away instead, all but its colour. */
    private fun tinting() = GLES20.glBlendFuncSeparate(GLES20.GL_ZERO, GLES20.GL_ONE_MINUS_SRC_COLOR, GLES20.GL_ZERO, GLES20.GL_ONE)

    private fun floorFx(f: Car3dShot.FloorFx, sight: FloatArray, light: Boolean) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST); GLES20.glDepthMask(false)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)
        if (light) tinting()
        stage.use(); stage.matrix("uSight", sight); stage.set("uLight", if (light) 1f else 0f)
        val half = STAGE_HALF + (STAGE_ROUTE - STAGE_HALF) * f.ahead
        stage.set("uAt", 0f, 0f, 0f); stage.set("uAcross", half, 0f, 0f); stage.set("uUp", 0f, 0f, -half)
        stage.set("uHalf", half)
        // The road ahead goes no further than a crossing it turns off at
        val end = f.way?.end?.let { it + f.wayShift }
        stage.set("uEnd", if (end == null) 1000f else end + (1 - f.wayShare) * STAGE_ROUTE)
        stage.set("uRoad", f.road, f.roadAlpha)
        stage.set("uPower", f.power, f.phase)
        stage.set("uLamps", if (f.head) 1f else 0f, f.tail, if (f.left) 1f else 0f, if (f.right) 1f else 0f)
        stage.set("uBar", f.soc, f.mode.toFloat(), f.phase); stage.set("uBarShare", f.bar)
        f.paint.let { if (it == null) stage.set("uPaint", 0f, 0f, 0f) else stage.set("uPaint", sqrt(it[0]), sqrt(it[1]), sqrt(it[2])) }
        square()
    }

    /** The next manoeuvre on the road, over the floor and under the car. */
    private fun way(w: Car3dWay, f: Car3dShot.FloorFx, sight: FloatArray, light: Boolean) {
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE)
        route.use(); route.matrix("uSight", sight)
        route.set("uShift", f.wayShift); route.set("uShare", f.wayShare); route.set("uRun", f.wayRun); route.set("uGlow", Car3dWay.GLOW)
        if (light) { route.set("uWay", 0f, .50f, .47f); route.set("uRoad", .36f, .43f, .52f) } else { route.set("uWay", .17f, .90f, .83f); route.set("uRoad", .42f, .58f, .76f) }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        for (i in 0 until 2) GLES20.glEnableVertexAttribArray(i)
        GLES20.glDisableVertexAttribArray(2)
        for (s in w.strips) {
            // The buffer's own place is left alone: the same one is drawn picture after picture
            val first = s.duplicate().apply { position(0) }; val second = s.duplicate().apply { position(4) }
            GLES20.glVertexAttribPointer(0, 4, GLES20.GL_FLOAT, false, Car3dWay.STRIDE * 4, first)
            GLES20.glVertexAttribPointer(1, 2, GLES20.GL_FLOAT, false, Car3dWay.STRIDE * 4, second)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, s.capacity() / Car3dWay.STRIDE)
        }
        GLES20.glDisableVertexAttribArray(1)
    }

    private fun cabin(c: Car3dShot.Cabin, s: Car3dShot, sight: FloatArray, share: Float) {
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glBlendFuncSeparate(GLES20.GL_ONE, GLES20.GL_ONE, GLES20.GL_ZERO, GLES20.GL_ONE)
        halo.use(); halo.matrix("uSight", sight)
        val d = s.camera.looks(); val across = floatArrayOf(sin(s.camera.yaw), 0f, cos(s.camera.yaw)); val up = Car3dCamera.cross(across, d)
        fun glowAt(x: Float, y: Float, z: Float, wide: Float, tall: Float, r: Float, g: Float, b: Float) {
            halo.set("uAt", x, y, z)
            halo.set("uAcross", across[0] * wide, across[1] * wide, across[2] * wide)
            halo.set("uUp", up[0] * tall, up[1] * tall, up[2] * tall)
            halo.set("uGlow", r * share, g * share, b * share)
            square()
        }
        val p = c.power.coerceIn(0f, 1f)
        val breath = 0.85f + 0.15f * sin(c.phase * 2f * PI.toFloat())
        val baseR = if (c.warm) .18f else .02f
        val baseG = if (c.warm) .085f else .11f
        val baseB = if (c.warm) .02f else .17f
        if (p > 0f) {
            val k = (.45f + .55f * p) * breath
            glowAt(0f, 1.12f, .05f, .95f, .42f, baseR * k, baseG * k, baseB * k)
            if (c.face || c.feet) {
                val flowZ = .55f - .75f * ((c.phase * 1.4f) % 1f)
                val flowY = if (c.feet && !c.face) .74f else 1.02f
                val fk = p * .95f
                glowAt(0f, flowY, flowZ, .62f, .28f, baseR * fk, baseG * fk, baseB * fk)
            }
            if (c.screen && !c.defrostFront) glowAt(0f, 1.18f, .82f, .72f, .28f, baseR * p * 1.1f, baseG * p * 1.1f, baseB * p * 1.1f)
        }
        if (c.defrostFront) glowAt(0f, 1.19f, .85f, .78f, .30f, .28f * breath, .12f * breath, .02f)
        if (c.defrostRear) glowAt(0f, 1.24f, -1.28f, .72f, .26f, .26f * breath, .10f * breath, .02f)
        if (c.seatL > 0) { val k = c.seatL.coerceIn(1, 3) / 3f; glowAt(.38f, .80f, .02f, .34f, .28f, .30f * k, .11f * k, .02f) }
        if (c.seatR > 0) { val k = c.seatR.coerceIn(1, 3) / 3f; glowAt(-.38f, .80f, .02f, .34f, .28f, .30f * k, .11f * k, .02f) }
        if (c.wheelHeat) glowAt(if (c.rhd) -.36f else .36f, .98f, .50f, .26f, .24f, .28f * breath, .11f * breath, .02f)
    }

    private fun cable(c: Car3dShot.Cable, sight: FloatArray) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, buffers[0]); GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, buffers[1])
        for (i in 0 until 3) GLES20.glEnableVertexAttribArray(i)
        pointers(0)
        body.matrix("uPlace", Car3dMatrix.identity()); body.matrix("uSight", sight)
        body.set("uTint", 0f, 0f, 0f, 0f)
        GLES20.glEnable(GLES20.GL_BLEND); GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, cableCount, GLES20.GL_UNSIGNED_SHORT, 0)
        if (c.flow == null) { GLES20.glDisable(GLES20.GL_BLEND); return }
        // What runs in it: lengths of light on the cable
        lamp.use()
        lamp.set("uUnit", model.unit); lamp.set("uEye", 0f, 0f, 0f); lamp.set("uFlow", c.flow); lamp.set("uShare", 1f)
        lamp.matrix("uPlace", Car3dMatrix.identity()); lamp.matrix("uSight", sight)
        lamp.set("uGlow", (c.colour shr 16 and 255) / 255f, (c.colour shr 8 and 255) / 255f, (c.colour and 255) / 255f)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, cableCount, GLES20.GL_UNSIGNED_SHORT, 0)
        GLES20.glDisable(GLES20.GL_BLEND)
    }

    internal companion object {
        private const val PATTERN = "#define PATTERN\n"
        private val CALIPER = floatArrayOf(.95f, .20f, .015f)
        private val ATTRIBUTES = listOf("aPos", "aNrm", "aCol")
        val WHEELS = listOf("front_left", "front_right", "rear_left", "rear_right")
        val DOORS = WHEELS.map { "door_$it" }
        val WINDOWS = WHEELS.map { "window_$it" }
        /** How far each door swings open about its front hinge (y axis): left negative (+x), right positive (-x). */
        private val DOOR_OPEN = floatArrayOf(-58f, 58f, -55f, 55f).map { Math.toRadians(it.toDouble()).toFloat() }.toFloatArray()
        /** How far each window turns to be right down: about an axis on the car's other side, so that it follows its own curve. */
        private val OPEN = floatArrayOf(-14f, 14f, -13f, 13f).map { Math.toRadians(it.toDouble()).toFloat() }.toFloatArray()

        /** Turns of the motor's parts for one of the wheels: two steps of gears, the middle one the other way. */
        private val GEARS = mapOf("xray_axle" to 1f, "xray_middle" to -2.706f, "xray_rotor" to 6.765f)
        /** Metres between two pulses in a cable. */
        private const val PULSE = .16f
        /** What has gone this far looks as it did at the start: a whole number of every pulse. */
        const val RUN_PERIOD = 18.56f
        private val ORANGE = floatArrayOf(1f, .42f, .06f)
        private val GREEN = floatArrayOf(.14f, 1f, .42f)
        private val COLD = floatArrayOf(.12f, .55f, 1f)
        private val PINK = floatArrayOf(.95f, .20f, .62f)

    /** A lamp's colour as it is lit, null while it is not. The rear bar's running light stays on under the brake's. */
    internal fun lit(use: Car3dModel.Use, part: String, s: Car3dShot): FloatArray? = when (use) {
        Car3dModel.Use.DAYTIME -> if (s.headlights) WHITE else SOFT_WHITE
        Car3dModel.Use.HEADLIGHT -> WARM_WHITE.takeIf { s.headlights }
        Car3dModel.Use.TAIL -> RED.takeIf { s.headlights }
        Car3dModel.Use.BRAKE -> BRIGHT_RED.takeIf { s.braking }
        Car3dModel.Use.INDICATOR -> AMBER.takeIf { if (part.endsWith("left")) s.left else s.right }
        else -> null
    }

        private val WHITE = floatArrayOf(.96f, .98f, 1f)
        private val SOFT_WHITE = floatArrayOf(.80f, .86f, .92f)
        private val WARM_WHITE = floatArrayOf(1f, .98f, .92f)
        private val RED = floatArrayOf(.86f, .05f, .05f)
        private val BRIGHT_RED = floatArrayOf(1f, .16f, .12f)
        private val AMBER = floatArrayOf(1f, .58f, .08f)
        /** The lamps under the dark red covers, and how much of their light is added over those. */
        private val THROUGH = mapOf("tail_lights" to .15f, "brake_lights" to .70f)
        /** Under this a lamp is a small one (how far it spreads from its middle, metres). */
        private const val SMALL = .03f
        /** How far MG4 Hero's floor effects reach from the car's middle, metres. */
        private const val STAGE_HALF = 7f
        /** And on a route. */
        private const val STAGE_ROUTE = 26f
        /** Each lamp's halo: how strong, and how far it goes beyond the lamp (metres). */
        private val HALOS = mapOf(
            Car3dModel.Use.DAYTIME to (.34f to .16f), Car3dModel.Use.HEADLIGHT to (.60f to .26f), Car3dModel.Use.TAIL to (.24f to .13f),
            Car3dModel.Use.BRAKE to (.50f to .20f), Car3dModel.Use.INDICATOR to (.55f to .20f),
        )

        private val SQUARE = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }

        // ── The cable's shape ──

        /** The charge port on the car's left: found on the model where the pictures have theirs. */
        private val PORT = floatArrayOf(.900f, .900f, -1.605f)
        private const val ALONG = 40
        private const val PLUG_GREY = 0xD2.toByte()
        private const val CABLE_GREY = 0x46.toByte()
        private const val ROUND = 8

        /** The plug and its cable hanging from it, fading out before the floor as the picture's, as [Car3dModel]'s vertices: the spare one says how far along (0 to 1). */
        private fun cable(unit: Float): Pair<ByteBuffer, ByteBuffer> {
            val a = floatArrayOf(PORT[0] + .15f, PORT[1] - .05f, PORT[2]); val b = floatArrayOf(1.26f, .78f, -1.64f)
            val c = floatArrayOf(1.22f, .34f, -1.86f); val d = floatArrayOf(1.62f, .16f, -2.20f)
            fun mid(t: Float) = FloatArray(3) { i -> val u = 1 - t; u * u * u * a[i] + 3 * u * u * t * b[i] + 3 * u * t * t * c[i] + t * t * t * d[i] }
            // The plug first (straight and thick), then the cable
            val line = listOf(PORT to .040f, floatArrayOf(PORT[0] + .10f, PORT[1] - .033f, PORT[2]) to .036f, a to .026f) +
                (1..ALONG).map { mid(it / ALONG.toFloat()) to .0145f }
            val v = ByteBuffer.allocateDirect(line.size * ROUND * Car3dModel.VERTEX_BYTES).order(ByteOrder.nativeOrder())
            line.forEachIndexed { i, (at, r) ->
                val from = line[max(0, i - 1)].first; val to = line[minOf(line.size - 1, i + 1)].first
                val dir = unit(FloatArray(3) { to[it] - from[it] })
                val across = unit(Car3dCamera.cross(dir, floatArrayOf(0f, 1f, 0f))); val up = Car3dCamera.cross(across, dir)
                for (k in 0 until ROUND) {
                    val t = 2 * PI * k / ROUND
                    val n = FloatArray(3) { across[it] * cos(t).toFloat() + up[it] * sin(t).toFloat() }
                    for (x in 0..2) v.putShort(Math.round((at[x] + n[x] * r) / unit).toShort())
                    v.putShort((32767 * max(0, i - 2) / (line.size - 3)).toShort())
                    for (x in 0..2) v.put((n[x] * 127).toInt().toByte())
                    v.put(0); repeat(3) { v.put(if (i < 3) PLUG_GREY else CABLE_GREY) }; v.put(110)
                }
            }
            val turns = ByteBuffer.allocateDirect((line.size - 1) * ROUND * 6 * 2).order(ByteOrder.nativeOrder())
            for (i in 0 until line.size - 1) for (k in 0 until ROUND) {
                val p = i * ROUND + k; val q = i * ROUND + (k + 1) % ROUND
                for (x in intArrayOf(p, q, p + ROUND, q, q + ROUND, p + ROUND)) turns.putShort(x.toShort())
            }
            v.position(0); turns.position(0)
            return v to turns
        }

        private fun unit(v: FloatArray): FloatArray { val l = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2]); return FloatArray(3) { v[it] / l } }

        // ── The shaders. Light is added up in linear light and shown with a square root, near enough to sRGB and much quicker ──

        private const val CAR_VERTEX = """
            attribute vec4 aPos; attribute vec3 aNrm; attribute vec4 aCol;
            uniform mat4 uSight; uniform mat4 uPlace; uniform float uUnit; uniform vec3 uEye;
            varying vec3 vN; varying vec3 vV; varying vec4 vC; varying float vAlong;
            #ifdef PATTERN
            uniform vec3 uRest; varying vec3 vAt;
            #endif
            void main() {
                vec4 p = vec4(aPos.xyz * uUnit, 1.0);
                vN = (uPlace * vec4(aNrm, 0.0)).xyz;
                vV = normalize(uEye - (uPlace * p).xyz);
                vC = aCol; vAlong = aPos.w / 32767.0;
                #ifdef PATTERN
                vAt = p.xyz + uRest;
                #endif
                gl_Position = uSight * p;
            }"""

        /**
         * The picture's own light, near enough (measured on it, 27/12): its key light over the nose, soft light from above and behind.
         * What shines in the varnish is a few sums: a dim room, a long lamp overhead and a bright strip along each side.
         */
        private const val CAR_FRAGMENT = """
            #if defined(PATTERN) && defined(GL_FRAGMENT_PRECISION_HIGH)
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec3 vN; varying vec3 vV; varying vec4 vC; varying float vAlong;
            uniform vec4 uTint; uniform vec2 uFinish; uniform float uLens; uniform float uCoat; uniform float uAlpha;
            #ifdef PATTERN
            // The paints of several colours (CarPaint.Pattern), in linear light: at vAt on the car, x its left, y up, z its front
            varying vec3 vAt; uniform float uPattern;
            float dice(vec3 p) { p = fract(p * vec3(0.1031, 0.1030, 0.0973)); p += dot(p, p.yzx + 33.33); return fract((p.x + p.y) * p.z); }
            vec3 hues(float t) { vec3 c = clamp(abs(fract(t + vec3(0.0, 0.6667, 0.3333)) * 6.0 - 3.0) - 1.0, 0.0, 1.0); return c * c * 1.35 + 0.004; }
            vec3 paint(float nv) {
                vec3 p = vAt;
                if (uPattern < 1.5) return hues(0.44 - p.z * 0.20 + p.y * 0.10);
                if (uPattern < 2.5) return hues(0.96 - 0.46 * nv - 0.05 * p.y + 0.03 * p.z) * 0.9 + vec3(0.02, 0.03, 0.10);
                if (uPattern < 3.5) {
                    float a = sin(p.z * 2.1 + 1.6 * sin(p.y * 3.1 + p.x * 1.7)); float b = sin(p.y * 4.3 - p.z * 1.3 + 1.9 * sin(p.z * 1.9 + p.x * 2.2));
                    vec3 c = mix(vec3(0.010, 0.012, 0.075), vec3(0.16, 0.022, 0.46), smoothstep(-0.5, 0.9, a));
                    c = mix(c, vec3(0.72, 0.06, 0.42), smoothstep(0.25, 1.0, b) * 0.75);
                    c = mix(c, vec3(0.03, 0.20, 0.62), smoothstep(0.35, 1.0, a * -b) * 0.7);
                    vec3 q = p * 26.0; float h = dice(floor(q));
                    float star = step(0.80, h) * (1.0 - smoothstep(0.10, 0.34, length(fract(q) - 0.5 + 0.35 * (h - 0.9))));
                    return c + vec3(1.6, 1.7, 2.0) * star;
                }
                if (uPattern < 4.5) {
                    float t = clamp((p.y - 0.28) / 1.10, 0.0, 1.0);
                    vec3 c = mix(vec3(1.70, 0.62, 0.03), vec3(1.45, 0.10, 0.06), smoothstep(0.0, 0.45, t));
                    return mix(c, vec3(0.26, 0.02, 0.62), smoothstep(0.42, 0.95, t));
                }
                if (uPattern < 5.5) {
                    float t = 0.5 + 0.5 * sin((p.z + p.y * 0.9) * 3.1);
                    vec3 c = mix(vec3(1.35, 0.30, 0.78), vec3(1.05, 0.92, 1.05), smoothstep(0.05, 0.50, t));
                    return mix(c, vec3(0.22, 0.66, 1.35), smoothstep(0.50, 0.95, t));
                }
                if (uPattern < 6.5) {
                    vec3 q = p * vec3(17.0, 24.0, 13.0); q += 0.9 * sin(q.yzx * 0.9 + 1.3) + 0.35 * sin(q.zxy * 2.3);
                    float h = dice(floor(q)); float g = dice(floor(q.zxy * 0.8 + 7.0));
                    return vec3(0.010, 0.011, 0.013) + vec3(0.105, 0.112, 0.122) * h * h * (0.35 + 0.65 * g);
                }
                float t = clamp(0.47 - p.z * 0.36 + (p.y - 0.7) * 0.32, 0.0, 1.0);
                vec3 c = mix(vec3(0.0, 0.95, 0.85), vec3(0.34, 0.20, 1.35), smoothstep(0.05, 0.52, t));
                return mix(c, vec3(1.70, 0.05, 0.46), smoothstep(0.45, 0.95, t));
            }
            #endif
            void main() {
                vec3 n = normalize(vN); vec3 v = normalize(vV);
                float nv = dot(n, v);
                if (nv < 0.0) { n = -n; nv = -nv; }
                // Plastics and tyres are never quite black
                vec3 base = mix(vC.rgb * vC.rgb + 0.022 * (1.0 - vC.a), uTint.rgb, uTint.a);
                #ifdef PATTERN
                base = paint(nv);
                #endif
                float gloss = mix(vC.a, uFinish.y, uTint.a);
                float metal = uFinish.x * uTint.a;
                vec3 r = reflect(-v, n);
                float sky = smoothstep(-0.05, 0.45, r.y);
                float lamp = smoothstep(0.72, 0.80, r.y) * (1.0 - smoothstep(0.10, 0.32, abs(r.x)));
                float wall = smoothstep(0.03, 0.08, r.y) * (1.0 - smoothstep(0.15, 0.30, r.y)) * smoothstep(0.25, 0.70, abs(r.x));
                float room = 0.03 + 0.15 * sky + 1.1 * lamp + 1.4 * wall;
                float edge = 1.0 - nv; edge = edge * edge * edge * edge * edge;
                float shine = (0.045 + 0.70 * edge) * gloss;
                float key = max(dot(n, vec3(0.30, 0.66, 0.69)), 0.0);
                float fill = max(dot(n, vec3(-0.50, 0.33, -0.80)), 0.0);
                float glint = max(dot(r, vec3(0.30, 0.66, 0.69)), 0.0); glint *= glint; glint *= glint; glint *= glint;
                float lit = 0.06 + 0.19 * (0.5 + 0.5 * n.y) + 0.52 * key + 0.24 * fill;
                // In the studio the light comes from above and the front: the sides fall off into the dark
                if (uCoat > 0.0) lit *= 0.42 + 0.50 * key + 0.30 * max(n.y, 0.0);
                vec3 c = base * lit * (1.0 - 0.25 * metal) + base * metal * (1.1 * room + 0.9 * glint);
                vec3 back = vec3(0.93, 0.97, 1.0) * room * shine;
                if (uCoat > 0.0) back += vec3(glint * glint * gloss * uCoat);
                if (uLens > 0.0) gl_FragColor = vec4(sqrt(back) * 0.8 * uAlpha, uLens * uAlpha);
                else { float a = (1.0 - smoothstep(0.35, 0.95, vAlong)) * uAlpha; gl_FragColor = vec4(sqrt(c + back) * a, a); }
            }"""

        /** Inside the X-ray car: a workshop's light, and what runs along each part. The cells fill from the front, a row at a time. */
        private const val INSIDE_FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec3 vN; varying vec3 vV; varying vec4 vC; varying float vAlong;
            uniform float uLight; uniform float uMetal; uniform float uCell; uniform vec3 uHue; uniform vec3 uFlow; uniform vec3 uBattery; uniform vec2 uCells;
            void main() {
                vec3 n = normalize(vN); vec3 v = normalize(vV);
                float nv = dot(n, v);
                if (nv < 0.0) { n = -n; nv = -nv; }
                vec3 base = vC.rgb * vC.rgb;
                vec3 r = reflect(-v, n);
                float along = vAlong * 8.0;
                float room = 0.10 + 0.32 * smoothstep(-0.3, 0.6, r.y) + 0.55 * smoothstep(0.62, 0.85, r.y);
                float edge = 1.0 - nv; edge *= edge * edge;
                float lit = 0.20 + 0.22 * (0.5 + 0.5 * n.y) + 0.42 * max(dot(n, vec3(0.62, 0.66, -0.42)), 0.0);
                vec3 c = mix(base * lit * 1.5, base * (0.25 * lit + room), uMetal) + vec3(0.8, 0.9, 1.0) * edge * vC.a * 0.10;
                if (uFlow.x > 0.0) {
                    float pulse = 0.6;
                    if (uFlow.z > 0.0) { pulse = fract((along - uFlow.y) / uFlow.z); pulse = 0.18 + 0.95 * pulse * pulse * pulse; }
                    c = c * (1.0 - 0.7 * min(uFlow.x, 1.0)) + uHue * pulse * uFlow.x;
                }
                if (uCell > 0.5) {
                    float k = along / 1.75;
                    float full = step(k, uBattery.x);
                    float top = 0.45 + 0.55 * max(n.y, 0.0);
                    vec3 on = vec3(0.02, 0.42, 0.17);
                    if (uCells.x > 0.0) { float w = fract((along + uCells.y) / 0.58); on *= 0.75 + 1.1 * w * w * w; }
                    c = mix(vec3(0.012, 0.035, 0.05), on, full) * top + vec3(0.5, 0.9, 0.8) * edge * 0.08;
                    c += vec3(0.42, 0.11, 0.01) * uBattery.z * (0.35 + 0.35 * sin(uCells.y * 5.4));
                    c += vec3(0.75, 0.85, 0.90) * (1.0 - smoothstep(0.012, 0.020, abs(k - uBattery.y))) * top;
                }
                gl_FragColor = vec4(sqrt(c * (1.0 + 0.9 * uLight)), 1.0);
            }"""

        /** The X-ray car's shell: light at its edges, next to nothing where it is looked straight through. */
        private const val SHELL_FRAGMENT = """
            precision mediump float;
            varying vec3 vN; varying vec3 vV;
            uniform vec3 uHue; uniform vec2 uRim; uniform float uLight;
            void main() {
                float f = 1.0 - abs(dot(normalize(vN), normalize(vV)));
                // By day next to nothing is taken away where it is looked straight through: the battery keeps its colours
                float k = uRim.x * (1.0 - 0.85 * uLight) + uRim.y * f * f * f;
                gl_FragColor = vec4(mix(uHue * k, (1.08 - uHue) * k * 1.6, uLight), 0.0);
            }"""

        /** Lamps are brighter where they face the driver's eye, so that they keep their shape; what runs in the cable is one colour. */
        private const val LAMP_FRAGMENT = """
            precision mediump float;
            varying vec3 vN; varying vec3 vV; varying float vAlong;
            uniform vec3 uGlow; uniform float uFlow; uniform float uShare;
            void main() {
                float a = 1.0; vec3 c = uGlow;
                if (uFlow >= 0.0) {
                    float t = fract(vAlong * 9.0 + uFlow);
                    a = smoothstep(0.0, 0.25, t) * (1.0 - smoothstep(0.45, 0.70, t)) * (1.0 - smoothstep(0.45, 0.95, vAlong));
                } else {
                    float core = abs(dot(normalize(vN), normalize(vV))); core *= core;
                    c = mix(uGlow * 0.80, uGlow + (1.0 - uGlow) * 0.16, core);
                }
                gl_FragColor = vec4(c * a, a) * uShare;
            }"""

        private const val FLAT_VERTEX = """
            attribute vec4 aPos;
            uniform mat4 uSight; uniform vec3 uAt; uniform vec3 uAcross; uniform vec3 uUp;
            varying vec2 vP;
            void main() { vP = aPos.xy; gl_Position = uSight * vec4(uAt + uAcross * aPos.x + uUp * aPos.y, 1.0); }"""

        /** A band of [Car3dWay] on the floor: all of it but its first corners moved along the road with the crossing. */
        private const val WAY_VERTEX = """
            attribute vec4 aPos; attribute vec2 aNrm;
            uniform mat4 uSight; uniform float uShift;
            varying vec4 vB; varying vec2 vAt;
            void main() {
                float moved = max(aNrm.y < 0.5 ? 1.0 : 0.0, step(0.0001, aPos.z));
                vB = vec4(aPos.z + moved * uShift * aNrm.y, aPos.w, aNrm);
                vAt = vec2(aPos.x, aPos.y + moved * uShift);
                gl_Position = uSight * vec4(aPos.x, 0.01, aPos.y + moved * uShift, 1.0);
            }"""

        /** The way: full of light, its edge glowing, brighter lengths running along it. The road under it: a faint surface between two lines. */
        private const val WAY_FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec4 vB; varying vec2 vAt;
            uniform float uShare; uniform float uRun; uniform float uGlow; uniform vec3 uWay; uniform vec3 uRoad;
            void main() {
                float d = abs(vB.y) - vB.z;
                float in_ = 1.0 - smoothstep(-0.10, 0.04, d);
                vec3 c; float a;
                if (vB.w > 0.5) {
                    float g = clamp(1.0 - d / uGlow, 0.0, 1.0);
                    float t = fract((vB.x - uRun) / 3.2); t *= 1.0 - smoothstep(0.72, 1.0, t);
                    a = max(in_ * (0.80 + 0.20 * t * t), 0.38 * g * g) * smoothstep(0.0, 3.0, vB.x);
                    c = uWay + (1.0 - uWay) * 0.30 * t * t * t * in_;
                } else {
                    float line = smoothstep(-0.18, -0.10, d) * in_;
                    a = (0.10 * in_ + 0.50 * line) * smoothstep(0.0, 2.5, vB.x) * (1.0 - smoothstep(5.0, 9.5, abs(vAt.x))) * (1.0 - smoothstep(18.0, 26.0, vAt.y)) * smoothstep(1.5, 5.0, vAt.y);
                    c = uRoad;
                }
                gl_FragColor = vec4(c, 1.0) * a * uShare;
            }"""

        private const val HALO_FRAGMENT = """
            precision mediump float;
            varying vec2 vP;
            uniform vec3 uGlow;
            void main() { float t = max(0.0, 1.0 - length(vP)); gl_FragColor = vec4(uGlow * t * t * (0.35 + 0.65 * t * t), 0.0); }"""

        /** The studio: a pool of light behind the car, dithered so that its slow fade has no bands. */
        private const val STUDIO_FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vP;
            uniform vec2 uCentre; uniform float uAspect; uniform vec3 uBase; uniform vec3 uGlow;
            void main() {
                float r = length((vP - uCentre) * vec2(uAspect * 0.62, 1.0));
                vec3 c = mix(uGlow, uBase, smoothstep(0.0, 1.35, r));
                float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
                gl_FragColor = vec4(c + (n - 0.5) / 255.0, 1.0);
            }"""

        /** Added over the floor, in metres: x the car's left, z its front. */
        private const val STAGE_FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vP;
            uniform float uHalf; uniform float uLight; uniform vec2 uRoad; uniform vec2 uPower; uniform vec4 uLamps; uniform vec3 uBar; uniform float uBarShare; uniform vec3 uPaint; uniform float uEnd;
            float band(float v, float at, float wide) { return 1.0 - smoothstep(wide * 0.4, wide, abs(v - at)); }
            void main() {
                float x = vP.x * uHalf; float z = -vP.y * uHalf; float ax = abs(x);
                float fade = 1.0 - smoothstep(0.55, 1.0, length(vP));
                float off = length(vec2(max(ax - 0.8, 0.0) / 1.5, max(abs(z) - 1.9, 0.0) / 1.3));
                vec3 c = (uPaint * 0.085 + vec3(0.035, 0.04, 0.045)) * exp(-off * off * 2.2);
                if (uRoad.y > 0.0) {
                    float dash = step(0.45, fract((z + uRoad.x) / 1.6));
                    float lanes = band(ax, 2.1, 0.05) * dash + 0.35 * band(ax, 3.6, 0.04);
                    float cross_ = band(fract((z + uRoad.x) / 1.6), 0.5, 0.012) * (1.0 - smoothstep(1.2, 3.6, ax)) * (1.0 - smoothstep(6.0, 11.0, abs(z)));
                    c += vec3(0.30, 0.42, 0.55) * (lanes + 0.35 * cross_) * (1.0 - smoothstep(uEnd - 1.5, uEnd, z)) * uRoad.y * (1.0 - 0.45 * uLight);
                }
                float p = uPower.x;
                if (p > 0.02) {
                    float t = fract(z * 0.55 + uPower.y);
                    float lane = band(ax, 0.82, 0.30) * (1.0 - smoothstep(1.0, 3.8, -z)) * step(z, 1.6);
                    vec3 hue = mix(vec3(0.10, 0.75, 0.95), vec3(1.0, 0.45, 0.12), smoothstep(0.35, 0.8, p));
                    c += hue * lane * t * t * (0.25 + 0.75 * p);
                } else if (p < -0.02) {
                    float t = fract(ax * 1.4 + uPower.y);
                    float area = (1.0 - smoothstep(1.3, 2.3, ax)) * (1.0 - smoothstep(1.2, 1.8, abs(z)));
                    c += vec3(0.12, 0.85, 0.48) * area * t * t * min(1.0, -p * 2.0) * 0.8;
                }
                if (uLamps.x > 0.0 && z > 2.0 && uLight < 0.5) {
                    float wide = 0.55 + (z - 2.0) * 0.45;
                    float beam = band(ax, 0.66, wide) * exp(-(z - 2.0) * 0.55) * smoothstep(2.0, 2.5, z);
                    c += vec3(0.20, 0.20, 0.18) * beam;
                }
                if (uLamps.y > 0.0 && z < -2.0) {
                    float pool = exp(-(-z - 2.0) * 1.8) * exp(-ax * ax * 0.9) * smoothstep(1.8, 2.5, -z);
                    c += vec3(0.50, 0.03, 0.03) * pool * uLamps.y;
                }
                float side = x > 0.0 ? uLamps.z : uLamps.w;
                if (side > 0.0) c += vec3(0.60, 0.34, 0.03) * band(ax, 1.25, 0.55) * (band(z, 2.0, 0.9) + band(z, -2.0, 0.9));
                if (uBar.y > 0.5) {
                    float along = (z + 1.25) / 2.5;
                    float track = band(ax, 1.14, 0.07) * step(0.0, along) * step(along, 1.0);
                    vec3 hue = uBar.y < 1.5 ? vec3(0.20, 0.83, 0.55) : vec3(1.0, 0.62, 0.20);
                    float lit = step(along, uBar.x);
                    float run = 0.75 + 0.25 * sin((along * 3.0 + (uBar.y < 1.5 ? -uBar.z : uBar.z)) * 6.2832);
                    c += track * mix(vec3(0.10), hue * run, lit) * uBarShare;
                    c += hue * 0.10 * uBarShare * (1.0 - smoothstep(0.6, 1.5, ax)) * (1.0 - smoothstep(1.0, 1.7, abs(z)));
                }
                if (uLight > 0.5) { float m = max(max(c.r, c.g), max(c.b, 0.001)); c = m * (1.12 - c / m); }
                gl_FragColor = vec4(c * fade, 0.0);
            }"""

        private const val FLOOR_FRAGMENT = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec2 vP;
            uniform sampler2D uPicture; uniform vec4 uEdge;
            void main() {
                vec2 at = gl_FragCoord.xy * uEdge.xy;
                vec2 in_ = smoothstep(vec2(0.0), uEdge.zw, at) * smoothstep(vec2(0.0), uEdge.zw, 1.0 - at);
                gl_FragColor = texture2D(uPicture, vP * 0.5 + 0.5) * (in_.x * in_.y);
            }"""
    }
}
