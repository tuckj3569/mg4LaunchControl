/*
 * MG4Dash — emulator build only: the simulated car on the Vehicle page, driven from adb.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.showroom

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.mg4dash.car.CarBridge
import app.mg4dash.car.CarProps
import app.mg4dash.car.CarReadings
import app.mg4dash.pages.EnergyActivity
import app.mg4dash.pages.VehicleActivity

/**
 * adb shell am broadcast -n app.mg4dash.emu/app.mg4dash.showroom.CarSimReceiver [--ei speed 50] [--ei turn 1] [--ei gear 4]
 *   [--ez lights true] [--ez brake true] [--ei windows 100] [--es doors 1000] [--ei steer 20] [--ez locked false]
 *   [--ei charge 13] [--ei soc 40] [--ef kw 35] [--ez heat true] [--ez dc true] [--ei remain 75] [--ef volts 230] [--ef amps 32] [--ez callbanner true]
 *
 * speed in km/h, -1 the simulation's own; turn: 0 none, 1 left, 2 right, 3 both; gear: 1 P, 2 R, 3 N, 4 D;
 * windows: all, % open; doors: 4 chars (FL,FR,RL,RR, 1=open 0=closed); steer: road wheel angle in degrees (+left, -right);
 * charge: the car's charge status (0 unplugged, 1 AC, 7 plugged, 13 V2L, 14 V2L adapter); kw: pack power (+drive/-regen);
 * heat: battery PTC heating on/off; dc: DC fast-charge plug connected; speed and soc reach the Energy page too;
 * remain: minutes of charge left; volts and amps: what the mains give to the on-board charger;
 * callbanner: the car's phone app taken as a known one, so that Settings shows the call banner's row.
 */
class CarSimReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("speed")) CarReadings.debugSpeed = intent.getIntExtra("speed", 0).takeIf { it >= 0 }?.toFloat()
        if (intent.hasExtra("turn")) CarReadings.debugTurn = intent.getIntExtra("turn", 0)
        if (intent.hasExtra("gear")) VehicleActivity.MOCK_GEAR = intent.getIntExtra("gear", 1)
        if (intent.hasExtra("lights")) VehicleActivity.MOCK_LIGHTS = intent.getBooleanExtra("lights", false)
        // The automatic look follows them too
        if (intent.hasExtra("lights")) CarProps.setIntArea(app.mg4dash.ui.Themes.SIDE_LIGHTS, 0, if (intent.getBooleanExtra("lights", false)) 3 else 0, "sim lights")
        if (intent.hasExtra("locked")) VehicleActivity.MOCK_LOCKED = intent.getBooleanExtra("locked", true)
        if (intent.hasExtra("windows")) VehicleActivity.MOCK_WINDOWS = List(4) { intent.getIntExtra("windows", 0) / 100f }
        intent.getStringExtra("doors")?.takeIf { it.length >= 4 }?.let { d ->
            VehicleActivity.MOCK_DOORS = (0..3).map { d[it] == '1' }
        }
        if (intent.hasExtra("steer")) VehicleActivity.MOCK_STEER_DEG = intent.getIntExtra("steer", 0).toFloat()
        if (intent.hasExtra("kw")) {
            val kw = intent.getFloatExtra("kw", 0f)
            CarReadings.debugLiveKw = kw
            EnergyActivity.MOCK_PACK_KW = kw
        }
        if (intent.hasExtra("heat")) CarProps.setInt(CarProps.DRVNG_PTC_HEAT, if (intent.getBooleanExtra("heat", false)) 0 else 1, "sim heat")
        if (intent.hasExtra("dc")) EnergyActivity.MOCK_DC_PLUG = intent.getBooleanExtra("dc", false)
        if (intent.hasExtra("volts")) CarProps.setInt(CarProps.ONBD_CHRG_AC_VOL, Math.round(intent.getFloatExtra("volts", 0f)), "sim mains")
        if (intent.hasExtra("amps")) CarProps.setInt(CarProps.ONBD_CHRG_AC_CRNT, Math.round(intent.getFloatExtra("amps", 0f)), "sim mains")
        if (intent.hasExtra("mix")) Car3dView.debugMix = intent.getFloatExtra("mix", -1f).takeIf { it >= 0f }
        if (intent.hasExtra("callbanner")) app.mg4dash.ui.GlobalCallBanner.fitsForTest = intent.getBooleanExtra("callbanner", false)
        CarBridge.testState { s ->
            val charge = intent.getIntExtra("charge", s.chargeStatus ?: 0)
            s.copy(chargeStatus = charge, chargeRemainMin = if (intent.hasExtra("remain")) intent.getIntExtra("remain", 0) else s.chargeRemainMin, chargeCtrl = if (charge == 1) 1 else 2, dischargeCtrl = if (charge == 13) 1 else 2,
                speedKmh = if (intent.hasExtra("speed")) intent.getIntExtra("speed", 0).coerceAtLeast(0).toFloat() else s.speedKmh,
                batteryPercent = intent.getIntExtra("soc", s.batteryPercent ?: 0), socPrecise = if (intent.hasExtra("soc")) null else s.socPrecise)
        }
        if (intent.hasExtra("brake")) {
            val pressure = if (intent.getBooleanExtra("brake", false)) 4_400 else 0
            VehicleActivity.motionReader = { CarReadings.readMotionNow().copy(third = pressure) }
        }
    }
}
