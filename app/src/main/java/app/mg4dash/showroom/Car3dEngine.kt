package app.mg4dash.showroom

import android.content.Context
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import app.mg4dash.cluster.GuardedThread
import app.mg4dash.system.Log
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Process-wide persistent OpenGL ES 2.0 engine for the Hero 3D car.
 *
 * Keeps ONE dedicated GL thread, ONE [EGLContext], compiled shaders, and both exterior (`car3d.bin`)
 * and interior (`car3d_xray.bin`) VBOs resident in VRAM across Activity/Surface lifecycles.
 * - [warmUp]: initializes EGL on a 1×1 pbuffer at app startup so the first Hero frame renders in <16 ms.
 * - [attach]: creates only an [EGLSurface] for the new [SurfaceView] window (0 ms shader compile / VBO upload).
 * - [detach]: switches back to the 1×1 pbuffer and destroys only the window surface, keeping VRAM warm.
 * - Never calls `glFinish()` during live rendering, eliminating periodic pipeline stalls.
 */
internal object Car3dEngine {
    private const val TAG = "Car3dEngine"
    private const val DETACH_MS = 350L

    private var thread: GuardedThread? = null
    private var handler: Handler? = null
    private val next = AtomicReference<Car3dShot?>()

    private var appContext: Context? = null
    // Nullable: without a graphics driver (the tests) Android's own EGL_NO_* are null
    private var display: EGLDisplay? = EGL14.EGL_NO_DISPLAY
    private var gl: EGLContext? = EGL14.EGL_NO_CONTEXT
    private var config: EGLConfig? = null
    private var pbuffer: EGLSurface? = EGL14.EGL_NO_SURFACE
    private var windowSurface: EGLSurface? = EGL14.EGL_NO_SURFACE
    private var scene: Car3dScene? = null

    private var activeSurface: Surface? = null
    private var w = 0
    private var h = 0
    private var drawn = 0
    private var attachedAt = 0L
    private var smooth = 0
    private var lost = 0
    private var again = 0

    private var onFirst: (() -> Unit)? = null
    private var onPlain: (() -> Unit)? = null
    private var onBroken: ((Throwable) -> Unit)? = null

    @Synchronized
    private fun ensureThread(ctx: Context): Handler {
        appContext = ctx.applicationContext
        handler?.let { return it }
        val t = GuardedThread("car3d-engine") { fail(it) }.apply { start() }
        val h = Handler(t.looper)
        thread = t
        handler = h
        return h
    }

    /** Pre-warms EGL, compiles shaders, and uploads exterior + X-ray VBOs asynchronously at startup. */
    fun warmUp(ctx: Context) {
        val h = ensureThread(ctx)
        h.post {
            if (scene == null) {
                runCatching { ensureContext() }.onFailure { Log.w(TAG, "warmUp deferred: ${it.message}") }
            }
        }
    }

    /** Attaches a Hero opaque [Surface] to the persistent GL context without recompiling shaders or re-uploading VBOs. */
    fun attach(
        ctx: Context,
        surface: Surface,
        width: Int,
        height: Int,
        first: () -> Unit,
        plain: () -> Unit,
        broken: (Throwable) -> Unit,
    ) {
        val h = ensureThread(ctx)
        h.post {
            onFirst = first
            onPlain = plain
            onBroken = broken
            this.w = width
            this.h = height
            if (activeSurface !== surface) {
                detachWindowOnly()
                activeSurface = surface
                attachedAt = SystemClock.uptimeMillis()
                drawn = 0
            }
            if (next.get() != null) render()
        }
    }

    /** Queues the latest [shot] (dropping any unrendered intermediate shot so input/camera never lags). */
    fun draw(shot: Car3dShot) {
        val h = handler ?: return
        if (next.getAndSet(shot) == null) h.post(::render)
    }

    /** Detaches only the window surface, keeping EGLContext, compiled shaders, and VBOs warm in VRAM. */
    fun detach(surface: Surface?) {
        val h = handler ?: return
        val done = CountDownLatch(1)
        h.post {
            try {
                if (surface == null || activeSurface === surface) {
                    next.set(null)
                    detachWindowOnly()
                    onFirst = null; onPlain = null; onBroken = null
                }
            } finally {
                done.countDown()
            }
        }
        if (Thread.currentThread() !== thread) done.await(DETACH_MS, TimeUnit.MILLISECONDS)
    }

    private fun fail(e: Throwable) {
        Log.e(TAG, "engine error: ${e.message}", e)
        try { tearDownAll() } catch (_: Throwable) {}
        onBroken?.invoke(e)
    }

    private fun render() {
        val shot = next.getAndSet(null) ?: return
        val surf = activeSurface ?: return
        if (w <= 0 || h <= 0) return

        ensureContext()
        val s = scene ?: return
        if (windowSurface == EGL14.EGL_NO_SURFACE) {
            val c = config ?: return
            windowSurface = EGL14.eglCreateWindowSurface(display, c, surf, intArrayOf(EGL14.EGL_NONE), 0)
            check(windowSurface != EGL14.EGL_NO_SURFACE) { "no window surface: ${EGL14.eglGetError()}" }
            check(EGL14.eglMakeCurrent(display, windowSurface, windowSurface, gl)) { "makeCurrent window failed: ${EGL14.eglGetError()}" }
            if (smooth < 2) onPlain?.invoke()
        }

        val realW = sizeOf(EGL14.EGL_WIDTH, w)
        val realH = sizeOf(EGL14.EGL_HEIGHT, h)
        s.draw(shot, realW, realH)

        if (!EGL14.eglSwapBuffers(display, windowSurface)) {
            val why = EGL14.eglGetError()
            Log.w(TAG, "swap failed: 0x${Integer.toHexString(why)}")
            tearDownAll()
            check(++lost <= 3) { "surface lost repeatedly: 0x${Integer.toHexString(why)}" }
            if (next.compareAndSet(null, shot)) handler?.post(::render)
            return
        }
        lost = 0
        app.mg4dash.system.HeadPerf.pictures++
        if ((realW != w || realH != h) && again < 5) {
            again++
            if (next.compareAndSet(null, shot)) handler?.post(::render)
        } else again = 0

        if (drawn++ == 0) {
            Log.i(TAG, "first frame in ${SystemClock.uptimeMillis() - attachedAt} ms ($w×$h, MSAA $smooth, ${GLES20.glGetString(GLES20.GL_RENDERER)})")
            onFirst?.invoke()
        }
    }

    private fun ensureContext() {
        if (scene != null && gl != EGL14.EGL_NO_CONTEXT && display != EGL14.EGL_NO_DISPLAY) return
        val ctx = checkNotNull(appContext) { "Car3dEngine missing appContext" }
        val t0 = SystemClock.uptimeMillis()
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val v = IntArray(2)
        check(display != EGL14.EGL_NO_DISPLAY && EGL14.eglInitialize(display, v, 0, v, 1)) { "no EGL display" }
        config = listOf(4 to 24, 4 to 16, 2 to 16, 0 to 24, 0 to 16).firstNotNullOfOrNull { (samples, depth) -> choose(samples, depth) }
        val c = checkNotNull(config) { "no opaque EGLConfig" }
        gl = EGL14.eglCreateContext(display, c, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        check(gl != EGL14.EGL_NO_CONTEXT) { "no EGLContext" }
        pbuffer = EGL14.eglCreatePbufferSurface(display, c, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
        check(pbuffer != EGL14.EGL_NO_SURFACE) { "no pbuffer surface" }
        check(EGL14.eglMakeCurrent(display, pbuffer, pbuffer, gl)) { "makeCurrent pbuffer failed" }
        // Upload both exterior and interior X-ray meshes once into VRAM
        scene = Car3dScene(Car3dModel.get(ctx), Car3dModel.inside(ctx))
        smooth = IntArray(1).also { EGL14.eglGetConfigAttrib(display, c, EGL14.EGL_SAMPLES, it, 0) }[0]
        Log.i(TAG, "GL context + exterior/xray VBOs warmed in ${SystemClock.uptimeMillis() - t0} ms (MSAA $smooth)")
    }

    private fun choose(samples: Int, depth: Int): EGLConfig? {
        val wanted = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 0,
            EGL14.EGL_DEPTH_SIZE, depth,
            EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        val some = arrayOfNulls<EGLConfig>(16); val n = IntArray(1)
        if (!EGL14.eglChooseConfig(display, wanted, 0, some, 0, some.size, n, 0)) return null
        fun of(c: EGLConfig, what: Int) = IntArray(1).also { EGL14.eglGetConfigAttrib(display, c, what, it, 0) }[0]
        val fits = some.take(n[0]).filterNotNull().filter { of(it, EGL14.EGL_RED_SIZE) == 8 }
        return fits.firstOrNull { of(it, EGL14.EGL_ALPHA_SIZE) == 0 } ?: fits.firstOrNull()
    }

    private fun sizeOf(what: Int, wanted: Int) = IntArray(1).let {
        if (windowSurface != EGL14.EGL_NO_SURFACE && EGL14.eglQuerySurface(display, windowSurface, what, it, 0) && it[0] > 0) it[0] else wanted
    }

    private fun detachWindowOnly() {
        activeSurface = null
        if (display == EGL14.EGL_NO_DISPLAY) return
        if (pbuffer != EGL14.EGL_NO_SURFACE && gl != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglMakeCurrent(display, pbuffer, pbuffer, gl)
        }
        if (windowSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglDestroySurface(display, windowSurface)
            windowSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun tearDownAll() {
        activeSurface = null
        scene = null
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (windowSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, windowSurface)
        if (pbuffer != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, pbuffer)
        if (gl != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, gl)
        windowSurface = EGL14.EGL_NO_SURFACE; pbuffer = EGL14.EGL_NO_SURFACE; gl = EGL14.EGL_NO_CONTEXT
        EGL14.eglReleaseThread()
        display = EGL14.EGL_NO_DISPLAY
    }
}
