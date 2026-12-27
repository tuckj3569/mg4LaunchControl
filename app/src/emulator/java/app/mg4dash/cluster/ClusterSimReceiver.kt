/*
 * MG4Dash — emulator build only: the simulated car's cluster, driven from adb, to try what the driver does with it.
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package app.mg4dash.cluster

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.mg4dash.car.CarBridge

/**
 * adb shell am broadcast -n app.mg4dash.emu/app.mg4dash.cluster.ClusterSimReceiver [--ei tab 0] [--ei step 1] [--ei mode 4] [--ei fail 1]
 *
 * tab: the cluster's page ([ClusterTab.value]); step: the wheel's stick, down (1) or up (-1); mode: the drive mode;
 * fail: something thrown on the cluster window's thread, as Android 9 does when the display goes away under it.
 */
class ClusterSimReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.hasExtra("tab")) { ClusterHardware.simTab = intent.getIntExtra("tab", ClusterTab.NAVIGATION.value); ClusterOverlayController.nudge() }
        if (intent.hasExtra("step")) ClusterOverlayController.cycleGauge(context, intent.getIntExtra("step", 1))
        if (intent.hasExtra("mode")) CarBridge.setDriveMode(intent.getIntExtra("mode", 3))
        if (intent.hasExtra("fail")) ClusterOverlayController.viewForTest?.post { throw IllegalStateException("asked for from adb") }
    }
}
