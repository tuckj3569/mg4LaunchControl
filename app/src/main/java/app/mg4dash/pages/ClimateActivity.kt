package app.mg4dash.pages

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** The climate is on the home itself ([app.mg4dash.ui.HeroClimatePanel]): whatever still opens this page is sent there. */
class ClimateActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (app.mg4dash.system.Maintenance.closeIfOn(this)) return
        startActivity(open(this).addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        fun open(c: Context): Intent = VehicleActivity.open(c, VehicleActivity.MODE_CLIMATE)
    }
}
