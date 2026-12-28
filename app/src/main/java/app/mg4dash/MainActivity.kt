package app.mg4dash

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.chrono.ChronoEngine
import app.mg4dash.pages.VehicleActivity
import app.mg4dash.system.HomeSwitcher
import app.mg4dash.system.Log
import app.mg4dash.system.Prefs
import app.mg4dash.system.Profiles
import app.mg4dash.system.SaicPhone
import app.mg4dash.ui.BetterLauncherHost
import app.mg4dash.ui.BetterPane
import app.mg4dash.ui.Dialogs
import app.mg4dash.ui.Fullscreen
import app.mg4dash.ui.GaugeHost
import app.mg4dash.ui.GaugeHostActivity
import app.mg4dash.ui.GaugePopup
import app.mg4dash.ui.ShortcutsPanel
import app.mg4dash.ui.Themes
import app.mg4dash.ui.Toasts
import app.mg4dash.ui.Tutorial
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The home: the 3D launcher ([BetterLauncherHost]), the only one. Around it, what a home owes the car: the rescue and maintenance modes,
 * the boot's guards, the profile and theme followed, the calls' banner and the shortcuts' panel.
 */
class MainActivity : AppCompatActivity(), Tutorial.Places, GaugeHostActivity {
    /** Laid out to the screen's size: not enlarged by the Large display. */
    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(app.mg4dash.ui.BigDisplay.wrap(newBase, big = false))

    private lateinit var prefs: Prefs
    internal var host: BetterLauncherHost? = null
        private set
    override val gaugeHost: GaugeHost? get() = host
    private var themeSig = 0
    private var builtGeneration: Any? = null
    private var builtHeating: Any? = null
    private val handler = Handler(Looper.getMainLooper())
    /** Only the maintenance screen this time: nothing was built. */
    private var closedForMaintenance = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app.mg4dash.system.StartTimes.mark("app start to home")
        if (!BuildConfig.MOCK && app.mg4dash.system.Maintenance.closeIfOn(this)) { closedForMaintenance = true; return }
        crashTest()
        app.mg4dash.system.Rescue.aliveAtFirstFrame(this)
        prefs = Prefs(this)
        app.mg4dash.showroom.Car3dEngine.warmUp(this)
        ChronoEngine.restorePending(this)
        app.mg4dash.memo.MemoRecorder.recover(this)
        Themes.apply(this)
        Fullscreen.apply(this)
        themeSig = Themes.signature(this)
        app.mg4dash.ui.Better.light = Themes.isLight(this)
        builtGeneration = Profiles.generation(this)
        builtHeating = CarBridge.heatingKey(this)
        val built = BetterLauncherHost(this)
        host = built
        setContentView(built.view)
        GaugePopup.attach(this)
        // Made again (day or night, profile): what was open stays so
        savedInstanceState?.let { was ->
            built.widget.show(was.getInt(WIDGET), animate = false)
            BetterPane.values().getOrNull(was.getInt(PANE, -1))?.let { built.open(it, animate = false) }
            if (was.getBoolean(CLIMATE)) built.climate(true, animate = false)
        }
        built.start()
        openAsked(intent, savedInstanceState == null)
        // The seats and the wheel are known once the car answers, or changed in the settings
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { CarBridge.state.collect { if (CarBridge.heatingKey(this@MainActivity) != builtHeating) recreate() } } }
        followTheme()
        registerReceiver(callChanged, IntentFilter("android.bluetooth.headsetclient.profile.action.AG_CALL_CHANGED"))
        warmUpStockLauncherIfNeeded()
        openTour(savedInstanceState == null)
        if (savedInstanceState == null) app.mg4dash.sound.SoundTrigger.onBootOrAppStart(this)
    }

    /** #193 trials of the rescue: a home that freezes. */
    private fun crashTest() {
        when (BuildConfig.CRASH_TEST) {
            "freezeboot" -> if (SystemClock.elapsedRealtime() < 300_000) { Log.e("CrashTest", "freeze before the first frame, after boot"); while (true) Thread.sleep(60_000) }
            "freezestart" -> { Log.e("CrashTest", "freeze before the first frame"); while (true) Thread.sleep(60_000) }
            "freeze" -> handler.postDelayed({ Log.e("CrashTest", "freeze"); while (true) Thread.sleep(60_000) }, 60_000)
        }
    }

    /** A drawer asked for by a wheel button, a card or another page ([VehicleActivity.EXTRA_MODE]). */
    private fun openAsked(asked: Intent?, fresh: Boolean) {
        val mode = asked?.getIntExtra(VehicleActivity.EXTRA_MODE, -1) ?: -1
        if (!fresh || mode < 0) return
        asked?.removeExtra(VehicleActivity.EXTRA_MODE)
        val h = host ?: return
        when (mode) {
            VehicleActivity.MODE_VEHICLE -> h.open(BetterPane.CAR)
            VehicleActivity.MODE_GAUGES -> { h.home(); h.widget.show(1) }
            VehicleActivity.MODE_CLIMATE -> h.climate(true)
            VehicleActivity.MODE_KEEPER -> h.open(BetterPane.KEEPER)
            VehicleActivity.MODE_ENERGY -> h.open(BetterPane.ENERGY)
        }
    }

    private val restoreBars = Runnable { Fullscreen.restore(this) }
    /** The stock call window takes the full screen away: put back after it. */
    private val callChanged = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            window.decorView.removeCallbacks(restoreBars); window.decorView.postDelayed(restoreBars, 1500)
        }
    }

    override fun onDestroy() {
        if (!closedForMaintenance) {
            window.decorView.removeCallbacks(restoreBars)
            try { unregisterReceiver(callChanged) } catch (_: Exception) { }
        }
        super.onDestroy()
    }

    // ── The profile and the theme ──

    private val onProfileSwitch: (Profiles.Profile) -> Unit = {
        runOnUiThread {
            if (!BuildConfig.MOCK && !isFinishing && !isDestroyed && hasWindowFocus() && Themes.signature(this) != themeSig && !Themes.popupOpen(this)) {
                Themes.publish(this); recreate()
            }
        }
    }

    /** True once the look has changed and the home is being made again. */
    private fun followLook(): Boolean {
        if (isFinishing || Themes.signature(this) == themeSig || Themes.changing || Themes.popupOpen(this)) return false
        if (panelOver() || ShortcutsPanel.covers(this)) return false
        Themes.publish(this)
        if (Profiles.generation(this) != builtGeneration) recreate() else Themes.recreateSmooth(this)
        return true
    }

    private fun followTheme() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val t0 = SystemClock.elapsedRealtime()
                do delay(100) while (!CarProps.ready && SystemClock.elapsedRealtime() - t0 < 15_000)
                while (!isFinishing && !followLook()) delay(5_000)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (closedForMaintenance) return
        if (Themes.signature(this) != themeSig) { Themes.publish(this); Themes.recreateSmooth(this) }
    }

    // ── On and off the screen ──

    override fun onResume() {
        if (!BuildConfig.MOCK) app.mg4dash.ui.CallBanner.attach(this)
        super.onResume()
        if (closedForMaintenance) return
        app.mg4dash.system.StartPage.homeShown(this)
        Profiles.onSwitch(onProfileSwitch)
        CarBridge.setForeground(true)
        app.mg4dash.radar.RadarWarner.sync(this)
        if (!BuildConfig.MOCK) SaicPhone.onHome(this)
        app.mg4dash.ui.EmbeddedApp.refreshImmersive(this)
        app.mg4dash.system.Rescue.notice?.let { app.mg4dash.system.Rescue.notice = null; Toasts.show(this, it, long = true) }
        app.mg4dash.system.HomeConfirm.show(this)
        if (CarBridge.heatingKey(this) != builtHeating || Themes.signature(this) != themeSig) { Themes.recreateSmooth(this); return }
        app.mg4dash.ui.UpdatePrompt.maybeShow(this)
        app.mg4dash.ui.DataAlert.attach(this)
        Fullscreen.apply(this)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !closedForMaintenance) { Fullscreen.focusBack(this); Fullscreen.homeFocused(this) }
    }

    override fun onPause() {
        app.mg4dash.ui.CallBanner.pause(this)
        super.onPause()
        if (closedForMaintenance) return
        Profiles.offSwitch(onProfileSwitch)
        app.mg4dash.ui.DataAlert.detach(this)
        CarBridge.setForeground(false)
        handler.removeCallbacksAndMessages(null)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        host?.let { out.putInt(WIDGET, it.widget.mode); out.putInt(PANE, it.pane?.ordinal ?: -1); out.putBoolean(CLIMATE, it.climateOpen) }
    }

    override fun onStop() {
        if (!closedForMaintenance) GaugePopup.on(this)?.close()
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == app.mg4dash.memo.MemoRecorder.PERMISSION_REQUEST)
            app.mg4dash.memo.MemoRecorder.permissionResult(this, grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (closedForMaintenance) return
        if (intent.hasCategory(Intent.CATEGORY_HOME)) {
            ShortcutsPanel.closeAll(); Dialogs.closeAll(); ChronoEngine.home()
            host?.home()
        }
        openAsked(intent, true)
        if (intent.getBooleanExtra(Tutorial.EXTRA_SHOW, false)) window.decorView.post { Tutorial.show(this) }
    }

    /** The home is not left: Back only closes what is open over the car. */
    @SuppressLint("MissingSuperCall")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { host?.home() }

    // ── Touches: the shortcuts' panel from the screen's edge ──

    private val edgeSwipe by lazy { app.mg4dash.ui.EdgeSwipe(this) }
    private var onWindowPanel = false

    /** A panel over the home, which has the touches to itself. */
    private fun panelOver(): Boolean {
        val content = findViewById<ViewGroup>(android.R.id.content) ?: return false
        for (i in content.childCount - 1 downTo 0) {
            val v = content.getChildAt(i)
            if (v === host?.view) return false
            if (v.visibility == View.VISIBLE && v.getTag(R.id.home_panel) == true) return true
        }
        return false
    }

    private fun windowPanelAt(ev: MotionEvent): Boolean {
        val decor = window.decorView as? ViewGroup ?: return false
        val r = Rect()
        return (0 until decor.childCount).map { decor.getChildAt(it) }.any {
            it.visibility == View.VISIBLE && it.getTag(R.id.home_panel) == true && it.getGlobalVisibleRect(r) && r.contains(ev.x.toInt(), ev.y.toInt())
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        app.mg4dash.system.StartPage.homeTouched()
        if (closedForMaintenance) return super.dispatchTouchEvent(ev)
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) onWindowPanel = windowPanelAt(ev)
        if (onWindowPanel || panelOver() || ShortcutsPanel.covers(this)) return super.dispatchTouchEvent(ev)
        if (edgeSwipe.onTouch(ev, window.decorView.width) { super.dispatchTouchEvent(it) }) return true
        return super.dispatchTouchEvent(ev)
    }

    // ── The first start ──

    private fun openTour(fresh: Boolean) {
        if (fresh && intent?.getBooleanExtra(Tutorial.EXTRA_SHOW, false) == true) { window.decorView.post { Tutorial.show(this) }; return }
        if (fresh || Tutorial.reopen) Tutorial.showIfPending(this)
    }

    override fun tutorialView(id: Int): View? = null

    /** The SAIC launcher starts services the car needs: opened briefly once per boot while it is still there. */
    private fun warmUpStockLauncherIfNeeded() {
        if (BuildConfig.MOCK) return
        if (!HomeSwitcher.isStockEnabled(this)) return
        val bootCount = try { Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT) } catch (_: Exception) { -1 }
        val sp = prefs.raw
        if (bootCount >= 0 && sp.getInt("warmup_boot", -2) == bootCount) return
        sp.edit().putInt("warmup_boot", bootCount).apply()
        Log.i("Boot", "briefly opening the SAIC launcher (boot #$bootCount)")
        try {
            startActivity(Intent(Intent.ACTION_MAIN).setComponent(HomeSwitcher.STOCK).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            Handler(Looper.getMainLooper()).postDelayed({
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }, 1500)
        } catch (e: Exception) { Log.w("Boot", "SAIC launcher not opened: ${e.message}") }
    }

    private companion object { const val WIDGET = "right_widget"; const val PANE = "open_pane"; const val CLIMATE = "open_climate" }
}
