package app.mg4dash.showroom

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.lang.ref.SoftReference
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The 3D car as packed by scripts/car3d_pack.py (assets/showroom/car3d.bin): its parts, each on its parent, and what to draw for
 * them. Axes: x the car's left, y up, z the front; metres. The artwork's author and licence: assets/showroom/car3d_licence.md.
 */
internal class Car3dModel(val parts: List<Part>, val vertices: ByteBuffer, val indices: ByteBuffer, val unit: Float) {
    /** What a draw is made of; the lights are drawn only while lit. */
    enum class Use(val light: Boolean = false) {
        PAINT, ROOF, PARTS, FRONT_LENS, REAR_LENS, HEADLIGHT(true), DAYTIME(true), TAIL(true), BRAKE(true), INDICATOR(true),
        /** Inside the X-ray car only (car3d_xray.bin): plain parts, two see-through ones, the battery's cells, what power or water runs in. */
        METAL, SOLID, HOUSING, FRAME, CELL, DRIVE, WINDING, AC, DC, COLD, WARM
    }

    /** [count] indices from [index], their vertices counted from [vertex]. */
    class Draw(val use: Use, val vertex: Int, val index: Int, val count: Int)

    /** A light's halo: its place and spread from the part's pivot, at the front or the rear of the car. */
    class Glow(val at: FloatArray, val size: FloatArray, val front: Boolean)

    /**
     * [parent]: its place in [parts], always before it, -1 for the car itself; [at] its pivot from the parent's; [only]: one of the
     * driver's choices (a wheel's id, "spoiler", "lip" for the roof without one), drawn when it is the one chosen, null always.
     */
    class Part(val name: String, val parent: Int, val at: FloatArray, val draws: List<Draw>, val glows: List<Glow>, val only: String? = null)

    companion object {
        const val VERTEX_BYTES = 16
        private const val MAGIC = 0x4334474D   // "MG4C"
        private const val VERSION = 1
        private const val ASSET = "showroom/car3d.bin"
        private const val INSIDE = "showroom/car3d_xray.bin"

        private val kept = HashMap<String, SoftReference<Car3dModel>>()

        /** Read once and kept while there is room. Not on the main thread: 2 MB to unpack. */
        fun get(c: Context): Car3dModel = get(c, ASSET)

        /** What the X-ray car has inside, packed by scripts/car3d_xray_pack.py: its frame, battery, motor, cables and suspension. */
        fun inside(c: Context): Car3dModel = get(c, INSIDE)

        @Synchronized private fun get(c: Context, asset: String): Car3dModel = kept[asset]?.get() ?: c.assets.open(asset).use(::read).also { kept[asset] = SoftReference(it) }

        fun read(from: InputStream): Car3dModel {
            val all = from.readBytes()
            val b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN)
            require(b.int == MAGIC && b.int == VERSION) { "not a 3D car this version reads" }
            val length = b.int
            val head = JSONObject(String(all, HEAD_BYTES, length, Charsets.UTF_8))
            val vertexBytes = head.getInt("vertices") * VERTEX_BYTES; val indexBytes = head.getInt("indices") * 2
            require(HEAD_BYTES + length + vertexBytes + indexBytes == all.size) { "the 3D car is cut short" }
            fun part(at: Int, size: Int) = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder()).apply { put(all, at, size); flip() }
            val names = HashMap<String, Int>()
            val list = head.getJSONArray("parts").map { j ->
                val parent = if (j.isNull("parent")) -1 else names.getValue(j.getString("parent"))
                Part(j.getString("name"), parent, j.getJSONArray("at").floats(),
                    j.getJSONArray("draws").map { d -> Draw(Use.valueOf(d.getString("use").uppercase(java.util.Locale.ROOT)), d.getInt("vertex"), d.getInt("index"), d.getInt("count")) },
                    j.optJSONArray("glows")?.map { g -> Glow(g.getJSONArray("at").floats(), g.getJSONArray("size").floats(), g.getBoolean("front")) }.orEmpty(),
                    j.optString("only").ifEmpty { null })
                    .also { names[it.name] = names.size }
            }
            return Car3dModel(list, part(HEAD_BYTES + length, vertexBytes), part(HEAD_BYTES + length + vertexBytes, indexBytes), head.getDouble("unit").toFloat())
        }

        private const val HEAD_BYTES = 12
        private fun <T> JSONArray.map(f: (JSONObject) -> T) = List(length()) { f(getJSONObject(it)) }
        private fun JSONArray.floats() = FloatArray(length()) { getDouble(it).toFloat() }
    }
}
