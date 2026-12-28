package app.mg4dash.showroom

import app.mg4dash.ui.NavGlyph
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin

/**
 * The next manoeuvre lying on the road in front of the 3D car: the way to take, and what else there is of the crossing (a roundabout's
 * ring, the road left). Made from the same [shape] as the flat drawings, in metres, axes as in [Car3dModel]: x the car's left, z its front.
 */
internal class Car3dWay(val shape: NavGlyph.Shape) {
    /** One band: its middle line (x, z) and half its width there; [way] the one to take, else the road under it. */
    class Band(val line: List<FloatArray>, val half: List<Float>, val way: Boolean)

    /** The road straight ahead ends at the crossing: this far, null when it goes on. */
    val end: Float? = when (shape) {
        is NavGlyph.Shape.Turn -> CORNER.takeIf { abs(shape.heading) >= 1f }
        is NavGlyph.Shape.UTurn -> CORNER
        is NavGlyph.Shape.Round -> RING_AT - RING - RING_ROAD
        else -> null
    }

    val bands: List<Band> = bands(shape)

    /** Each band as a triangle strip: x, z, how far along, how far from the middle, half the width, 1 for the way. */
    val strips: List<FloatBuffer> = bands.map(::strip)

    /** The leftmost the way shows from [c] with the crossing moved by [shift], pixels: what is written beside it ends there. */
    fun left(c: Car3dCamera, shift: Float = 0f): Float = bands.filter { it.way }.flatMap { b -> b.line.mapIndexed { i, p -> c.shows(p[0] + b.half[i].coerceAtLeast(0f), 0f, p[1] + if (i == 0) 0f else shift).first } }.min()
        // Nor over the road's own edge
        .coerceAtMost(c.shows(if (shape == NavGlyph.Shape.Merge(true)) 5.4f else 3.8f, 0f, CORNER - 3f + shift).first)

    companion object {
        /** Floats to a corner of a strip. */
        const val STRIDE = 6
        /** The light beyond a band's edge, metres. */
        const val GLOW = .75f
        /** From just past the bonnet; a crossing's corner; half the way's width; the arrow's head. */
        private const val START = 3f
        private const val CORNER = 12f
        private const val HALF = .62f
        private const val HEAD = 2.0f
        private const val HEAD_HALF = 1.45f
        private const val RING = 2.6f
        private const val RING_AT = 14.6f
        private const val STEP = .25f
        /** Half the road's width where it bends, and round a roundabout. */
        private const val ROAD = 2.1f
        private const val RING_ROAD = 1.1f
        /** How far round it the way joins a roundabout, and leaves it before its exit, degrees (less for an exit close by). */
        private const val INTO = 34f

        /** How close the crossing is, 0 far to 1 there, from the metres left to it (unknown: in between). */
        fun nearness(metres: Int?): Float = if (metres == null) .4f else (1 - (metres - 30) / 270f).coerceIn(0f, 1f)
        /** How far the crossing is moved along the road for that [nearness], metres. */
        fun shift(near: Float) = 8f - 12.5f * near

        private fun p(x: Float, z: Float) = floatArrayOf(x, z)
        /** Where a [heading] goes, degrees clockwise from straight on. */
        private fun to(heading: Float) = Math.toRadians(heading.toDouble()).let { p(-sin(it).toFloat(), cos(it).toFloat()) }

        fun bands(shape: NavGlyph.Shape): List<Band> = when (shape) {
            is NavGlyph.Shape.Turn -> when {
                abs(shape.heading) < 1f -> listOf(arrow(listOf(p(0f, START), p(0f, CORNER), p(0f, CORNER + 3f))))
                abs(shape.heading) > 100f -> bent(shape.heading, 2.0f, 3f)
                else -> bent(shape.heading, 2.6f, 3f)
            }
            is NavGlyph.Shape.UTurn -> bent(if (shape.right) 180f else -180f, 2.0f, 1.6f)
            is NavGlyph.Shape.Fork -> bent(if (shape.right) 32f else -32f, 5f, 3.4f)
            is NavGlyph.Shape.Merge -> {
                // From [right] or left of the road it joins
                val x = if (shape.right) 2.3f else -2.3f
                listOf(road(listOf(p(x, CORNER - 7f), p(x, CORNER + 9f))), arrow((0..24).map { i -> val t = i / 24f; p(x * t * t * (3 - 2 * t), CORNER - 4f + 6f * t) }.let { listOf(p(0f, START)) + it + p(x, CORNER + 3.5f) }))
            }
            is NavGlyph.Shape.Round -> round(shape)
            NavGlyph.Shape.Arrival -> listOf(plain(listOf(p(0f, START), p(0f, CORNER))), plain(circle(1.5f, CORNER + 2.1f), .28f), plain(listOf(p(-.45f, CORNER + 2.1f), p(.45f, CORNER + 2.1f)), .45f))
        }

        /** The road and the arrow on it, bending the same way; the road from just before the corner to well past the arrow. */
        private fun bent(heading: Float, r: Float, on: Float): List<Band> {
            val under = bend(heading, r, on + 6f).drop(1)
            return listOf(road(listOf(p(0f, CORNER - 3f)) + under, minOf(ROAD, r - .15f)), arrow(bend(heading, r, on)))
        }

        /** Straight on, then round to [heading] on a circle of [r], then [on] metres. */
        private fun bend(heading: Float, r: Float, on: Float): List<FloatArray> {
            val s = -sign(heading); val all = Math.toRadians(abs(heading).toDouble()).toFloat()
            val out = arrayListOf(p(0f, START), p(0f, CORNER))
            val n = (all * r / STEP).toInt()
            for (i in 1..n) { val a = all * i / n; out += p(s * r * (1 - cos(a)), CORNER + r * sin(a)) }
            val d = to(heading); val l = out.last()
            return out + p(l[0] + d[0] * on, l[1] + d[1] * on)
        }

        private fun circle(r: Float, z: Float) = (0..48).map { val a = it * 2 * PI.toFloat() / 48; p(r * sin(a), z - r * cos(a)) }

        private fun round(s: NavGlyph.Shape.Round): List<Band> {
            // Clockwise goes off to the left first; how far round it, from the way in
            val side = if (s.clockwise) 1f else -1f
            val exit = ((s.heading + 540f) % 360f - 180f) * side
            var all = 180f + exit
            if (all < 30f) all += 360f
            // Closer to the way in than that, the arrow would lie on itself
            all = all.coerceIn(45f, 330f)
            val into = minOf(INTO, all * .4f)
            fun at(deg: Float, r: Float) = Math.toRadians(deg.toDouble()).let { p(side * r * sin(it).toFloat(), RING_AT - r * cos(it).toFloat()) }
            val n = (all / 6f).toInt()
            val line = listOf(p(0f, START), p(0f, RING_AT - RING - 2.6f)) + (0..n).map { at(into + (all - 2 * into) * it / n, RING) } + listOf(at(all, RING + 1.5f), at(all, RING + 3.4f))
            return listOf(road(circle(RING, RING_AT), RING_ROAD), road(listOf(at(all, RING + RING_ROAD), at(all, RING + 8f)), ROAD), arrow(soft(line, if (all < 80f) 3 else 2)))
        }

        /** The same way in even steps, its corners rounded wide enough for the band and its light to follow. */
        private fun soft(line: List<FloatArray>, times: Int): List<FloatArray> {
            val out = arrayListOf(line.first())
            for ((a, b) in line.zipWithNext()) { val n = maxOf(1, (hypot(b[0] - a[0], b[1] - a[1]) / STEP).toInt()); for (i in 1..n) out += p(a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n) }
            var l: List<FloatArray> = out
            // Each point the middle of those round it; fewer of them near the ends, which stay where they are
            repeat(times) { l = l.indices.map { i -> val k = minOf(5, i, l.lastIndex - i); val some = l.subList(i - k, i + k + 1); p(some.map { it[0] }.average().toFloat(), some.map { it[1] }.average().toFloat()) } }
            return l
        }

        private fun road(line: List<FloatArray>, half: Float = ROAD) = Band(line, line.map { half }, false)
        private fun plain(line: List<FloatArray>, half: Float = HALF) = Band(line, line.map { half }, true)

        /** [line] with a head at its end: full width at once, then down to a point, and its light beyond it. */
        private fun arrow(line: List<FloatArray>): Band {
            val a = line[line.size - 2]; val b = line.last(); val l = hypot(b[0] - a[0], b[1] - a[1])
            val ux = (b[0] - a[0]) / l; val uz = (b[1] - a[1]) / l
            fun on(d: Float) = p(b[0] + ux * d, b[1] + uz * d)
            return Band(line + listOf(on(.001f), on(HEAD), on(HEAD + GLOW)), line.map { HALF } + listOf(HEAD_HALF, 0f, -GLOW), true)
        }

        private fun strip(b: Band): FloatBuffer {
            val out = ByteBuffer.allocateDirect(b.line.size * 2 * STRIDE * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            // A ring has no beginning to come in from
            val closed = hypot(b.line.last()[0] - b.line[0][0], b.line.last()[1] - b.line[0][1]) < .01f
            var along = if (closed) 5f else 0f
            b.line.forEachIndexed { i, at ->
                val from = b.line[maxOf(i - 1, 0)]; val next = b.line[minOf(i + 1, b.line.lastIndex)]
                if (i > 0) along += hypot(at[0] - from[0], at[1] - from[1])
                val l = hypot(next[0] - from[0], next[1] - from[1]).coerceAtLeast(1e-6f)
                val nx = -(next[1] - from[1]) / l; val nz = (next[0] - from[0]) / l
                val wide = b.half[i] + if (b.way) GLOW else .06f
                for (s in floatArrayOf(-1f, 1f)) out.put(floatArrayOf(at[0] + nx * wide * s, at[1] + nz * wide * s, along, wide * s, b.half[i], if (b.way) 1f else 0f))
            }
            out.position(0)
            return out
        }
    }
}