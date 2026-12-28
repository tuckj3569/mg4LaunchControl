package app.mg4dash.pages

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import app.mg4dash.MainActivity

/**
 * The car is on the home itself, with its Drive drawer: whatever still opens this page (a card, a wheel button, another app) is sent
 * there. The screenshots' car and the car's live readers stay here for everything that shows it.
 */
class VehicleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (app.mg4dash.system.Maintenance.closeIfOn(this)) return
        startActivity(open(this, intent?.getIntExtra(EXTRA_MODE, MODE_VEHICLE) ?: MODE_VEHICLE).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        internal const val SIDE_LIGHTS = 557880099   // VEH_SIDE_LGHT
        const val EXTRA_MODE = "hero_mode"
        /** What of the home to open: the Drive drawer, the gauges, the climate, the climate keeper or the Energy drawer. */
        const val MODE_VEHICLE = 0
        const val MODE_GAUGES = 1
        const val MODE_CLIMATE = 2
        const val MODE_KEEPER = 3
        const val MODE_ENERGY = 4

        fun open(c: Context, mode: Int): Intent = Intent(c, MainActivity::class.java).putExtra(EXTRA_MODE, mode)

        /** The emulator's (and the screenshots') gear and lights. */
        @JvmField var MOCK_GEAR: Int? = 1
        @JvmField var MOCK_LIGHTS = false
        /** The emulator's (and the screenshots') windows (FL FR RL RR, 0 closed to 1 open), doors and steering. */
        @JvmField var MOCK_WINDOWS: List<Float?> = listOf(0f, 0f, 0f, 0f)
        @JvmField var MOCK_DOORS: List<Boolean?> = listOf(false, false, false, false)
        @JvmField var MOCK_STEER_DEG: Float? = 0f
        @JvmField var MOCK_LOCKED: Boolean? = true
        /** The car's indicators, speed and brake pressure (the car card's reader; replaced in the tests). */
        @JvmField var motionReader: suspend () -> Triple<Int?, Float?, Int?> = { app.mg4dash.car.CarReadings.readMotionNow() }

        /** The car alive: the car card's Animations option, never in maintenance. */
        fun motionOn(ctx: Context): Boolean =
            app.mg4dash.cards.CardPrefs(ctx, app.mg4dash.ui.HomeSlots.Card.CAR).bool(app.mg4dash.car.CarReadings.ANIMATIONS, true) &&
                !app.mg4dash.system.Maintenance.on(ctx)
    }
}
