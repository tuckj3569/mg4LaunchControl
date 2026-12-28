package app.mg4dash.showroom

import app.mg4dash.car.VehicleState

/** The charging connector or the V2L adapter. */
enum class PlugMode { CHARGE, V2L }

/** What is in the charge port, and whether current flows. */
internal data class PlugState(val connected: Boolean?, val mode: PlugMode, val flowing: Boolean) {
    companion object {
        fun from(s: VehicleState): PlugState {
            val status = s.chargeStatus
            val discharging = VehicleState.isDischarging(s)
            val connected = s.chargeCableConnected
                ?: if (discharging) true else status?.let { VehicleState.isPlugged(it) }
            val mode = if (discharging || VehicleState.isDischargeMode(status)) PlugMode.V2L else PlugMode.CHARGE
            val flowing = connected == true && (discharging || VehicleState.isCharging(status))
            return PlugState(connected, mode, flowing)
        }
    }
}
