package app.mg4dash.system

import java.io.File
import java.util.Locale

/**
 * The launcher's small performance readout (a setting, off by default): what is read once a second while it shows, nothing otherwise.
 * A figure the head unit does not give is said so, never guessed.
 */
internal class HeadPerf(private val gpu: Gpu = Gpu()) {
    private var seen = pictures
    private var at = 0L
    private var reads = 0

    /** [fps] of the 3D car: 0 when it stands still, as nothing is drawn then. Null: not known. */
    class Now(val fps: Int?, val cpu: Int?, val gpu: Int?, val ramUsed: Int?, val ramTotal: Int?, val first: Boolean = false)

    /** Off the main thread, [ms] being a clock that does not jump. */
    fun read(ms: Long): Now {
        val drawn = pictures; val since = ms - at
        val fps = if (reads > 0 && since > 0) Math.round((drawn - seen) * 1000f / since) else null
        seen = drawn; at = ms; reads++
        val ram = HeadUnitLoad.memoryMb()
        return Now(fps, HeadUnitLoad.cpuPercent(), gpu.percent((fps ?: 0) > 0), ram?.first, ram?.second, first = reads == 1)
    }

    /**
     * The graphics chip's load, where the maker's driver writes it (MediaTek's GED, then ARM's Mali). Most head units keep some or all
     * of these from apps: [percent] is then null.
     */
    internal class Gpu(private val files: List<File> = FILES) {
        private var from: File? = null
        private var searched = false
        /** Read as 0 while the car was being drawn: a file that nobody fills. */
        private var empty = 0

        fun percent(drawing: Boolean): Int? {
            if (!searched) { searched = true; from = files.firstOrNull { of(it) != null }; Log.i("HeadPerf", "GPU load: ${from ?: "not given"}") }
            val v = from?.let { of(it) } ?: return null
            if (v > 0) empty = 0 else if (drawing) empty++
            return if (empty >= NOBODY) null else v
        }

        private fun of(f: File): Int? = try {
            f.bufferedReader().use { it.readLine() }?.let { Regex("\\d+").find(it)?.value?.toIntOrNull() }?.takeIf { it in 0..100 }
        } catch (_: Exception) { null }
    }

    companion object {
        /** Pictures of the 3D car put on the screen, counted by the thread that draws it. */
        @Volatile @JvmField var pictures = 0
        const val KEY = "perf_readout"
        private const val NOBODY = 5
        private val FILES = listOf("/sys/module/ged/parameters/gpu_loading", "/sys/kernel/debug/ged/hal/gpu_utilization",
            "/sys/class/misc/mali0/device/utilization").map(::File)

        fun gb(mb: Int): String = String.format(Locale.getDefault(), "%.1f", mb / 1024f)
    }
}