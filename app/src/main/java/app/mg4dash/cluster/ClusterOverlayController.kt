/*
 * MG4Dash — standalone 7" instrument cluster overlay & background render controller.
 * Renders custom live gauges (including the Drive-Mode Drift Power Gauge) directly onto the MG4's
 * secondary Android display (Display #1, 800×480, 260×260 center cutout) in the background whenever
 * Navigation takeover is enabled, even when the head unit is on Simple Home or in another app.
 *
 * Nothing that happens there may end the app: the window lives on a guarded thread of its own ([GuardedThread]), drawn without the
 * graphics chip. Android 9 throws from its own window code when a display goes away under a window, which no try/catch of ours could see,
 * and a surface the chip refuses is out of our reach too. Whatever fails, the window is taken down and comes back a little later.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import app.mg4dash.BuildConfig
import app.mg4dash.car.ReadyState
import app.mg4dash.system.Log
import app.mg4dash.system.Maintenance
import app.mg4dash.system.Prefs
import app.mg4dash.ui.Gauge
import app.mg4dash.ui.GaugePlace
import app.mg4dash.ui.GaugeSpot

@SuppressLint("StaticFieldLeak")
object ClusterOverlayController {
    private const val TAG = "ClusterGauges"
    private const val READY_DELAY_MS = 2_500L
    private const val YIELD_REFRESH_MS = 30_000L
    private const val REFRESH_MS = 500L
    private val RETRY_DELAYS_MS = longArrayOf(1_500L, 4_000L, 9_000L)

    private const val FAILURE_FORGET_MS = 60_000L
    private const val SAY_AGAIN_MS = 60_000L

    /** The window and everything in it: never the main thread. */
    private val uiThread by lazy { GuardedThread("mg4-cluster-ui", ::windowFailed).apply { start() } }
    private val ui by lazy { Handler(uiThread.looper) }
    /** What is read from the car. */
    private val workerThread by lazy { GuardedThread("mg4-cluster") { say("reading failed", it) }.apply { start() } }
    private val io by lazy { Handler(workerThread.looper) }

    @Volatile private var appContext: Context? = null
    @Volatile private var running = false
    @Volatile private var currentlyVisible: ClusterGaugeKind? = null
    @Volatile private var currentlyChargingOverride = false

    /** What the window shows next: only the last one counts. */
    @Volatile private var latest: Pair<ClusterGaugeKind?, ClusterSnapshot>? = null

    // Window state, on its own thread
    private var wm: WindowManager? = null
    @Volatile private var view: ClusterGaugeView? = null
    internal val attached: Boolean get() = view != null
    internal val viewForTest: ClusterGaugeView? get() = view
    private var attachedDisplayId: Int? = null
    private var displayListenerRegistered = false
    private var failures = 0
    private var failedAtMs = 0L
    private var retryAtMs = 0L

    /** The last error said, and when: one that comes back twice a second must not fill the log. */
    @Volatile private var said: String? = null
    @Volatile private var saidAtMs = 0L

    // Worker-thread telemetry state
    private val stepper = ClusterPolicy.JoystickStepper()
    private var lastTabRaw: Int? = null
    private var lastTabAtMs = 0L
    private var prevTab: ClusterTab? = null
    private var prevVisible: ClusterGaugeKind? = null
    private var smoothedKw: Float? = null
    private var lastKwAtMs = 0L
    private var lastYieldNavMs = 0L
    private var yieldedNav = false

    /** Told on the window's thread, and done at once: a window left on a display that is gone is what fails in Android. */
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (view == null) sync("display $displayId added")
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (displayId == attachedDisplayId) detach("display $displayId removed")
        }

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == attachedDisplayId) verifyAttached("display $displayId changed")
        }
    }

    /** Called once from [app.mg4dash.LauncherApp.onCreate]. */
    fun start(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (Maintenance.blocks(app, TAG)) return
        sync("start")
    }

    /** Master toggle for replacing the 7" instrument cluster's default Navigation display tile. */
    fun setNavTakeover(context: Context, enabled: Boolean) {
        val app = context.applicationContext
        appContext = app
        Prefs(app).clusterNavTakeover = enabled
        // The driver asks for it again: no waiting for what failed before
        ui.post { failures = 0; retryAtMs = 0L }
        sync(if (enabled) "nav takeover enabled" else "nav takeover disabled")
        if (enabled) {
            io.post {
                val tab = ClusterPolicy.effectiveTab(ClusterHardware.readClusterTab(), lastTabRaw, SystemClock.elapsedRealtime() - lastTabAtMs)
                ClusterHardware.sendReadySignal(tab ?: ClusterTab.NAVIGATION, "toggle on")
            }
        }
    }

    /** Re-evaluates prefs, maintenance mode, and cluster display attachment. */
    fun sync(reason: String = "settings") {
        val app = appContext ?: return
        ui.post {
            val prefs = Prefs(app)
            val wanted = !Maintenance.on(app) && prefs.clusterNavTakeover
            if (wanted) {
                registerDisplays(app)
                attachIfPresent(app, reason)
                if (view == null && !BuildConfig.MOCK) {
                    RETRY_DELAYS_MS.forEach { delay ->
                        ui.postDelayed({ if (view == null) attachIfPresent(app, "$reason (+${delay}ms)") }, delay)
                    }
                }
                startPolling(app)
            } else {
                unregisterDisplays(app)
                stopPolling(app)
                detach(reason)
            }
        }
    }

    /** The next gauge of the cluster's own set (+1) or the one before (−1), from the steering wheel; null when there is one only. */
    fun cycleGauge(context: Context, step: Int): Gauge? {
        val app = context.applicationContext
        appContext = app
        val next = GaugeSpot(Prefs(app), GaugePlace.CLUSTER).step(step) ?: return null
        Log.i(TAG, "cycled gauge: ${next.id}")
        nudge()
        return next
    }

    /** Triggers an immediate telemetry refresh & redraw (e.g., after a setting or drive mode change). */
    fun nudge() {
        if (running) io.post {
            io.removeCallbacks(tick)
            io.post(tick)
        }
    }

    /** Returns true while a custom gauge is actively shown on the instrument cluster. */
    fun isGaugeVisible(): Boolean = currentlyVisible != null

    /**
     * Called from [app.mg4dash.system.StarKey] on right-joystick Up (297) / Down (298) broadcasts
     * when `SWC_FUNCTION == 1` (driver's display focus).
     */
    fun onSteeringWheelKey(context: Context, keyCode: Int, down: Boolean, longPress: Boolean, swcFunction: Int?) {
        val app = context.applicationContext
        appContext = app
        val step = stepper.onKey(keyCode, down, longPress, SystemClock.elapsedRealtime()) ?: return
        io.post {
            val mode = swcFunction ?: ClusterHardware.readSwcFocus()
            val canMove = ClusterPolicy.JoystickStepper.canStep(
                swcMode = mode,
                gaugeVisible = currentlyVisible != null,
                chargingOverride = currentlyChargingOverride,
            )
            if (!canMove) return@post
            cycleGauge(app, step)
        }
    }

    // ── Display & overlay window management (the window's thread) ──

    private fun registerDisplays(app: Context) {
        if (displayListenerRegistered) return
        displayListenerRegistered = true
        runCatching {
            (app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.registerDisplayListener(displayListener, ui)
        }
    }

    private fun unregisterDisplays(app: Context) {
        if (!displayListenerRegistered) return
        displayListenerRegistered = false
        runCatching {
            (app.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)
                ?.unregisterDisplayListener(displayListener)
        }
    }

    private fun verifyAttached(reason: String) {
        val app = appContext ?: return
        if (Maintenance.on(app) || !Prefs(app).clusterNavTakeover) return
        val display = ClusterHardware.findClusterDisplay(app) ?: return
        val v = view
        // Its parent is there as soon as it is added; "attached" only once it has been drawn
        if (v == null || v.parent == null || attachedDisplayId != display.displayId) {
            detach("$reason (re-attach)")
            attachIfPresent(app, reason)
        }
    }

    private fun attachIfPresent(app: Context, reason: String) {
        if (view != null || Maintenance.on(app) || SystemClock.elapsedRealtime() < retryAtMs) return
        val display = ClusterHardware.findClusterDisplay(app)
        if (display == null) {
            if (!BuildConfig.MOCK) Log.i(TAG, "$reason: no physical cluster display found yet")
            return
        }
        val size = Point().also { display.getRealSize(it) }
        val place = ClusterPolicy.placement(size.x, size.y)
        if (place.side <= 0) return

        try {
            val displayContext = app.createDisplayContext(display)
            val displayWm = displayContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            // Always there, showing nothing until told: hiding the window itself would end its surface at each page of the cluster
            val gaugeView = ClusterGaugeView(SoftwareContext(displayContext)).apply { hide(); drawFailed = { say("drawing failed", it) } }
            val params = WindowManager.LayoutParams(
                place.side,
                place.side,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = place.x
                y = place.y
                title = "MG4Dash cluster"
            }
            displayWm.addView(gaugeView, params)
            wm = displayWm
            view = gaugeView
            attachedDisplayId = display.displayId
            Log.i(TAG, "$reason: attached ${place.side}x${place.side} at (${place.x},${place.y}) on display ${display.displayId} (${size.x}x${size.y})")

            // Follow up with SAIC's cluster ready signal so the cluster MCU shows Display #1 after cold boots.
            io.removeCallbacks(delayedReady)
            io.postDelayed(delayedReady, READY_DELAY_MS)
        } catch (e: Throwable) {
            Log.w(TAG, "$reason: attach failed on display ${display.displayId}: ${e.javaClass.simpleName}: ${e.message}")
            comeBack()
        }
    }

    private fun detach(reason: String) {
        val v = view ?: return
        val from = wm
        // Forgotten first: whatever taking it down does, the next one starts afresh
        view = null
        wm = null
        attachedDisplayId = null
        currentlyVisible = null
        currentlyChargingOverride = false
        runCatching { from?.removeViewImmediate(v) }
            .onFailure { Log.w(TAG, "$reason: detach failed: ${it.message}") }
        Log.i(TAG, "$reason: cluster overlay detached")
    }

    /** Something was thrown on the window's thread, most often by Android itself: the window goes, and comes back after a while. */
    private fun windowFailed(e: Throwable) {
        if (view == null) {
            // Most often the last messages of a window already taken down: not one more failure, only a look that all is well
            say("failed without a window", e)
            ui.removeCallbacks(again)
            ui.postDelayed(again, maxOf(ClusterPolicy.retryAfterMs(1), retryAtMs - SystemClock.elapsedRealtime()))
            return
        }
        say("window failed", e)
        comeBack()
        detach("failure")
    }

    /** One more failure: no window before a while, longer each time, then another try. */
    private fun comeBack() {
        val now = SystemClock.elapsedRealtime()
        failures = if (now - failedAtMs > FAILURE_FORGET_MS) 1 else failures + 1
        failedAtMs = now
        val wait = ClusterPolicy.retryAfterMs(failures)
        retryAtMs = now + wait
        ui.removeCallbacks(again); ui.postDelayed(again, wait)
        Log.w(TAG, "failure $failures in a row: next try in $wait ms")
    }
    private val again = Runnable { sync("after a failure") }

    /** An error with its whole stack, the same one once a minute at most. */
    private fun say(what: String, e: Throwable) {
        val now = SystemClock.elapsedRealtime(); val it = "$what ${e.javaClass.name}"
        if (it == said && now - saidAtMs < SAY_AGAIN_MS) return
        said = it; saidAtMs = now
        Log.e(TAG, what, e)
    }

    private val show = Runnable {
        val v = view ?: return@Runnable
        val (kind, snap) = latest ?: return@Runnable
        if (kind == null) v.hide() else v.bind(kind, snap)
    }

    /** A window made with it is drawn by the processor: 260 px need no more, and no surface of the graphics chip can be refused. */
    private class SoftwareContext(base: Context) : ContextWrapper(base) {
        private val info by lazy { ApplicationInfo(base.applicationInfo).apply { flags = flags and ApplicationInfo.FLAG_HARDWARE_ACCELERATED.inv() } }
        override fun getApplicationInfo(): ApplicationInfo = info
    }

    // ── Background polling & render loop (worker thread) ──

    private fun startPolling(app: Context) {
        io.post {
            if (running) {
                io.removeCallbacks(tick)
                io.post(tick)
                return@post
            }
            running = true
            prevTab = null
            prevVisible = null
            smoothedKw = null
            lastKwAtMs = 0L
            io.removeCallbacks(tick)
            io.post(tick)
        }
    }

    private fun stopPolling(app: Context) {
        io.post {
            running = false
            io.removeCallbacks(tick)
            io.removeCallbacks(delayedReady)
            releaseYield(app)
        }
    }

    private val delayedReady = Runnable {
        if (!running) return@Runnable
        val tab = ClusterPolicy.effectiveTab(ClusterHardware.readClusterTab(), lastTabRaw, SystemClock.elapsedRealtime() - lastTabAtMs)
        if (tab != null && ClusterPolicy.readySignalsFor(tab) != null) {
            ClusterHardware.sendReadySignal(tab, "post-attach")
        }
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!running) return
            val app = appContext ?: return
            // One reading that fails is one not shown: the next one comes all the same
            val more = try { once(app) } catch (e: Throwable) { say("reading failed", e); true }
            if (more) { io.removeCallbacks(this); io.postDelayed(this, REFRESH_MS) }
        }

        /** Reads the car and shows it; false: no more after this one. */
        private fun once(app: Context): Boolean {
            val now = SystemClock.elapsedRealtime()
            val prefs = Prefs(app)
            val spot = GaugeSpot(prefs, GaugePlace.CLUSTER)

            if (Maintenance.on(app)) {
                releaseYield(app)
                ui.post { detach("maintenance") }
                return false
            }

            val rawTab = ClusterHardware.readClusterTab()
            if (rawTab != null) {
                lastTabRaw = rawTab
                lastTabAtMs = now
            }
            val tab = ClusterPolicy.effectiveTab(rawTab, lastTabRaw, now - lastTabAtMs)
            val gearRaw = if (BuildConfig.MOCK) 4 else ReadyState.gearRaw()
            val power = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val screenOn = power?.isInteractive != false

            val rawSnap = if (!BuildConfig.MOCK) {
                ClusterHardware.readTelemetry(app, spot)
            } else {
                ClusterHardware.demoSnapshot(app, spot, now)
            }

            // Smoothed to be read; a power past the scale widens it, here and on the Vehicle page
            val kw = rawSnap.powerKw
            var scale = rawSnap.scale
            if (kw != null && kw.isFinite()) {
                smoothedKw = ClusterPolicy.smooth(smoothedKw, kw, now - lastKwAtMs)
                lastKwAtMs = now
                if (!BuildConfig.MOCK && !rawSnap.charging) scale.widenFor(kw).takeIf { it.maxDrawKw > scale.maxDrawKw }?.let {
                    scale = scale.copy(maxDrawKw = it.maxDrawKw)
                    prefs.raw.edit().putFloat("power_scale_kw", scale.maxDrawKw).apply()
                }
            } else if (now - lastKwAtMs > 3_000L) {
                smoothedKw = null
            }
            val snap = rawSnap.copy(powerKw = smoothedKw, scale = scale)

            val visibleKind = ClusterPolicy.resolveVisibleGauge(
                on = prefs.clusterNavTakeover,
                gauge = (spot.now ?: Gauge.ARC).onCluster,
                charging = snap.charging,
                tab = tab,
                gearRaw = gearRaw,
                screenOn = screenOn,
                maintenance = false,
            )

            // Maintain harmless MG4Link yield broadcasts while taking over Navigation
            syncYield(app, prefs.clusterNavTakeover, now)

            if (tab != prevTab || visibleKind != prevVisible) {
                Log.i(TAG, "tab=${tab?.name ?: "?"} -> gauge=${visibleKind?.name ?: "stock"}")
                if (tab != null && visibleKind != null && ClusterPolicy.readySignalsFor(tab) != null) {
                    ClusterHardware.sendReadySignal(tab, "tab ${tab.name}")
                }
                prevTab = tab
                prevVisible = visibleKind
            }

            currentlyVisible = visibleKind
            currentlyChargingOverride = visibleKind == ClusterGaugeKind.CHARGING

            latest = visibleKind to snap
            ui.removeCallbacks(show); ui.post(show)
            return true
        }
    }

    private fun syncYield(app: Context, want: Boolean, now: Long) {
        if (want && (!yieldedNav || now - lastYieldNavMs >= YIELD_REFRESH_MS)) {
            ClusterHardware.sendMg4LinkYield(app, hidden = true, page = "navigation")
            yieldedNav = true
            lastYieldNavMs = now
        } else if (!want) releaseYield(app)
    }

    private fun releaseYield(app: Context) {
        if (!yieldedNav) return
        ClusterHardware.sendMg4LinkYield(app, hidden = false, page = "navigation")
        yieldedNav = false
    }
}
