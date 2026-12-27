/*
 * MG4Dash — emulator build only: the simulated car on the Vehicle page, driven from adb.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.showroom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.mg4dash.car.CarBridge
import app.mg4dash.cards.CarCard
import app.mg4dash.pages.VehicleActivity

/**
 * adb shell am broadcast -n app.mg4dash.emu/app.mg4dash.showroom.CarSimReceiver [--ei speed 50] [--ei turn 1] [--ei gear 4]
 *   [--ez lights true] [--ez brake true] [--ei windows 100] [--ei charge 13] [--ei soc 40]
 *
 * speed in km/h, -1 the simulation's own; turn: 0 none, 1 left, 2 right, 3 both; gear: 1 P, 2 R, 3 N, 4 D; windows: all, % open;
 * charge: the car's charge status (0 unplugged, 1 AC, 7 plugged, 13 V2L, 14 V2L adapter); speed and soc then reach the Energy page too.
 */
class CarSimReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("speed")) CarCard.debugSpeed = intent.getIntExtra("speed", 0).takeIf { it >= 0 }?.toFloat()
        if (intent.hasExtra("turn")) CarCard.debugTurn = intent.getIntExtra("turn", 0)
        if (intent.hasExtra("gear")) VehicleActivity.MOCK_GEAR = intent.getIntExtra("gear", 1)
        if (intent.hasExtra("lights")) VehicleActivity.MOCK_LIGHTS = intent.getBooleanExtra("lights", false)
        if (intent.hasExtra("windows")) VehicleActivity.MOCK_WINDOWS = List(4) { intent.getIntExtra("windows", 0) / 100f }
        CarBridge.testState { s ->
            val charge = intent.getIntExtra("charge", s.chargeStatus ?: 0)
            s.copy(chargeStatus = charge, chargeCtrl = if (charge == 1) 1 else 2, dischargeCtrl = if (charge == 13) 1 else 2,
                speedKmh = if (intent.hasExtra("speed")) intent.getIntExtra("speed", 0).coerceAtLeast(0).toFloat() else s.speedKmh,
                batteryPercent = intent.getIntExtra("soc", s.batteryPercent ?: 0), socPrecise = if (intent.hasExtra("soc")) null else s.socPrecise)
        }
        if (intent.hasExtra("brake")) {
            val pressure = if (intent.getBooleanExtra("brake", false)) 4_400 else 0
            VehicleActivity.motionReader = { CarCard.readMotionNow().copy(third = pressure) }
        }
    }
}
