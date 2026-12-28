package app.mg4dash.ui

import android.app.Activity
import android.content.Intent
import android.widget.ImageView
import app.mg4dash.MainActivity
import app.mg4dash.R
import app.mg4dash.shortcuts.Shortcuts
import app.mg4dash.system.Apps
import app.mg4dash.system.Prefs

/**
 * What the screens share around their edges: the driver's side, the room of MG's fog light button, the way back home, the Android
 * Auto button and the car's own screens ([stockScreens]).
 */
object Dock {
    enum class Page { HOME, VEHICLE, CLIMATE, ENERGY, PHONE, SETTINGS, APPS }

    /** The fog light button's corner is kept free (the button is there: shortcuts menu off, or an overlay that does not fit, #113). */
    fun fogShown(context: android.content.Context): Boolean =
        keepFogRoom(app.mg4dash.system.FogOverlay.hasButton(context), app.mg4dash.system.FogOverlay.hides(context))

    /** Room kept for MG's fog light button: only when this SystemUI has one (#118) and it is not hidden by the overlay. */
    internal fun keepFogRoom(hasButton: Boolean, hidden: Boolean) = hasButton && !hidden

    /**
     * Right-hand drive: vertical bar on the right, at full height (the fog light button
     * stays on the left, handled by the car). Enabled when the reading of CAL_DRIVE_HDL_TYPE has been
     * confirmed on a right-hand drive car; "force_rhd" is used for screenshots.
     */
    private const val RHD_ENABLED = true
    fun rightSide(context: android.content.Context): Boolean {
        val sp = Prefs(context).raw
        if (sp.getBoolean("force_rhd", false)) return true
        when (Prefs(context).barSide) { 1 -> return false; 2 -> return true }   // side forced in the settings (#75)
        if (!RHD_ENABLED) return false
        // At startup, the car does not answer yet: the bar went left on a right-hand drive
        // (#75). The last side read is kept and used as long as reading is not possible.
        val rhd = app.mg4dash.car.CarProps.rightHandDrive()
        if (rhd != null) { if (sp.getBoolean("rhd_cached", false) != rhd || !sp.contains("rhd_cached")) sp.edit().putBoolean("rhd_cached", rhd).apply(); return rhd }
        return sp.getBoolean("rhd_cached", false)
    }

    /** A screen's way back to the home, at its top left; the pages have no other bar. */
    fun backHome(activity: Activity): android.view.View = ImageView(activity).apply {
        val kit = Kit(activity)
        setImageResource(R.drawable.ic_home); setColorFilter(Themes.color(activity, R.color.text_value))
        setBackgroundResource(R.drawable.bg_button); Soft.onPage(this, R.drawable.bg_button)
        val p = kit.dp(11); setPadding(p, p, p, p)
        isClickable = true; isFocusable = true
        contentDescription = activity.getString(R.string.better_home)
        setOnClickListener {
            // The home is a single task: the pages above it are closed
            activity.startActivity(Intent(activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            activity.finish()
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }

    /** The room the Simple pages' side bar had, still counted in their pictures' size. */
    internal const val WIDE_BAR_DP = 72 * BigDisplay.DPI / 160 + 1

    /** The Vehicle and Energy cars leave this height free under them (#141, the owner 27/11: the smaller car looks better), a little smaller again than what fits (27/11). */
    const val CAR_SCALE = .88f

    fun bottomRoomPx(context: android.content.Context): Int = (96 * context.resources.displayMetrics.density).toInt()

    /** Left free on each side by a full width overlay: the screen's margin. */
    fun keyboardMarginDp(@Suppress("UNUSED_PARAMETER") context: android.content.Context): Int = 16

    /**
     * The car's own screens a long press opens (#38), the first installed one: the stock app of the page the
     * button opens with a tap, A9 names first, then the old SDK ones (SWI68, #116). Empty: the button has no long press of this kind.
     */
    internal fun stockScreens(page: Page?): List<android.content.ComponentName> = when (page) {
        Page.VEHICLE -> listOf(Apps.VEHICLE, Apps.VEHICLE_HMI)
        Page.CLIMATE -> listOf(Apps.HVAC, Apps.HVAC_HMI)
        // Stock Energy app, or its charging page on SWI165 (#60), as the Energy page's button
        Page.ENERGY -> listOf(Apps.ENERGY, Apps.ENERGY_SWI165)
        // As the Phone page's button
        Page.PHONE -> listOf(Apps.BT_PHONE, Apps.BT_CALL)
        Page.SETTINGS -> listOf(Apps.SETTINGS, Apps.SETTINGS_HMI)
        else -> emptyList()
    }

    /** Android Wi-Fi settings, otherwise the car's settings. */
    fun openWifi(activity: Activity) {
        try {
            activity.startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            Apps.open(activity, Apps.stock(activity, Apps.SETTINGS, Apps.SETTINGS_HMI), activity.getString(R.string.dock_settings))
        }
    }

    /** Like the stock launcher: the button opens Android Auto, CarPlay or any app. */
    internal fun pickAaTarget(activity: Activity, onDone: () -> Unit) {
        val choices = arrayOf(activity.getString(R.string.dock_aa_stock), activity.getString(R.string.dock_cp_stock), activity.getString(R.string.dock_other_app))
        // App change: the one that was cut is first re-enabled
        fun choose(target: String?) {
            app.mg4dash.system.ConnectionToggle.restore(activity); Prefs(activity).dockAaTarget = target
            Themes.publish(activity)   // Radio Dash's bars follow the choice (MG4Radio #5)
            onDone()
        }
        Windows.pick(activity, activity.getString(R.string.dock_aa_pick), choices.toList()) { w ->
            when (w) {
                0 -> choose(null)
                1 -> choose(Apps.CARPLAY.flattenToString())
                else -> Shortcuts.pickApp(activity, activity.getString(R.string.dock_aa_pick)) { cn -> if (cn != null) choose(cn.flattenToString()) }
            }
        }.setOnDismissListener { Fullscreen.apply(activity) }
    }


    private fun customAa(activity: Activity): android.content.ComponentName? {
        val p = Prefs(activity)
        val cn = p.dockAaTarget?.let { android.content.ComponentName.unflattenFromString(it) } ?: return null
        // DiAuto (com.drivehub.diauto.mg4) once had another name (app.mg4aa): the button follows whichever
        // of the two is installed if the other was uninstalled
        val twin = mapOf("com.drivehub.diauto.mg4" to "app.mg4aa", "app.mg4aa" to "com.drivehub.diauto.mg4")[cn.packageName]
        if (twin != null && activity.packageManager.getLaunchIntentForPackage(cn.packageName) == null) {
            activity.packageManager.getLaunchIntentForPackage(twin)?.component?.let { p.dockAaTarget = it.flattenToString(); return it }
        }
        return cn
    }

    /** Opens the app of the Android Auto button (also one finger in from a side edge, EdgeSwipe). */
    fun openProjection(activity: Activity, done: () -> Unit = {}) {
        val custom = customAa(activity)
        if (custom != null && custom != Apps.CARPLAY) { Shortcuts.launch(activity, custom); done(); return }
        // Stock Android Auto / CarPlay: with no phone connected, the screen stays black (#41).
        // Open the projection of the phone in session, or warn there is none.
        val fallback = custom ?: Apps.ANDROID_AUTO
        Thread {
            val s = app.mg4dash.system.Projection.session(activity)
            activity.runOnUiThread {
                val noPhone = s is app.mg4dash.system.Projection.Session.Read && s.target == null
                when {
                    // MG4Link may be set not to connect at start: its own screen opens and, when it says it can,
                    // starts connecting the phone as its Connect button does (extra mg4dash.connect)
                    noPhone && openLinkWithoutPhone(custom == Apps.CARPLAY, isMg4Link(activity)) -> {
                        val launch = activity.packageManager.getLaunchIntentForPackage(Apps.ANDROID_AUTO.packageName)
                        if (launch != null) {
                            launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP)
                            if (linkConnects(activity)) launch.putExtra(EXTRA_CONNECT, true)
                            app.mg4dash.system.Log.i("Dock", "no phone: MG4Link opened${if (launch.hasExtra(EXTRA_CONNECT)) ", asked to connect" else ""}")
                            activity.startActivity(launch)
                        } else app.mg4dash.ui.Toasts.show(activity, R.string.projection_no_phone)
                    }
                    noPhone -> app.mg4dash.ui.Toasts.show(activity, R.string.projection_no_phone)
                    else -> {
                        val target = (s as? app.mg4dash.system.Projection.Session.Read)?.target ?: fallback
                        Apps.open(activity, target, activity.getString(if (target == Apps.CARPLAY) R.string.dock_cp else R.string.dock_aa))
                    }
                }
                done()
            }
        }.start()
    }

    /**
     * The Android Auto button pressed elsewhere (Radio Dash's bars, MG4Radio #5): restores any app cut by an older
     * version, otherwise opens the chosen app or the phone's projection.
     */
    fun pressProjection(activity: Activity, done: () -> Unit = {}) {
        if (Prefs(activity).connectionOff != null) app.mg4dash.system.ConnectionToggle.restore(activity)
        openProjection(activity, done)
    }

    /** Extra on MG4Link's launch intent asking it to connect the phone, as its Connect button does. */
    const val EXTRA_CONNECT = "mg4dash.connect"

    /** MG4Link handles [EXTRA_CONNECT]: it says so with the meta-data of the same name set to true. */
    fun linkConnects(context: android.content.Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.ANDROID_AUTO.packageName, android.content.pm.PackageManager.GET_META_DATA)
            .metaData?.getBoolean(EXTRA_CONNECT, false) == true
    } catch (_: Exception) { false }

    /** No phone connected: MG4Link (not the stock AllGo app, nor CarPlay) opens its own screen instead of a message. */
    internal fun openLinkWithoutPhone(carPlay: Boolean, mg4Link: Boolean) = !carPlay && mg4Link

    /**
     * MG4Link installed in place of the stock Android Auto app (same package): told apart by its meta-data
     * mg4dash.shortcuts_pull, which the stock app does not have.
     */
    fun isMg4Link(context: android.content.Context): Boolean = try {
        context.packageManager.getApplicationInfo(Apps.ANDROID_AUTO.packageName, android.content.pm.PackageManager.GET_META_DATA)
            .metaData?.containsKey("mg4dash.shortcuts_pull") == true
    } catch (_: Exception) { false }

    /** Choice of the Android Auto button for Radio Dash: 0 Android Auto, 1 CarPlay, 2 another app ([aaTargetApp]). */
    internal fun aaChoice(target: String?): Int = when {
        target == null -> 0
        target == Apps.CARPLAY.flattenToString() -> 1
        else -> 2
    }

}
