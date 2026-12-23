package app.atelier.canvas

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat

/**
 * Bildrate der Vorschau nach Gerätetemperatur und Energiesparmodus (Spec 13 §1.3). Eingabepunkte bleiben davon
 * unberührt: der Strich ist derselbe, er erscheint nur in größeren Stücken.
 */
class PreviewPace(private val context: Context, private val apply: (framesPerSecond: Int) -> Unit) {

    private val power = context.getSystemService(PowerManager::class.java)
    private var started = false
    private val thermal = PowerManager.OnThermalStatusChangedListener { update() }
    private val saver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = update()
    }

    fun start() {
        if (started) return
        started = true
        power.addThermalStatusListener(context.mainExecutor, thermal)
        ContextCompat.registerReceiver(
            context,
            saver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        update()
    }

    fun stop() {
        if (!started) return
        started = false
        power.removeThermalStatusListener(thermal)
        context.unregisterReceiver(saver)
    }

    private fun update() {
        if (started) apply(previewRate(power.currentThermalStatus, power.isPowerSaveMode))
    }

    companion object {
        /** Bilder je Sekunde, 0 = so viele, wie der Bildschirm zeigt. */
        fun previewRate(thermalStatus: Int, powerSave: Boolean): Int = when {
            thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE || powerSave -> 30
            thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE -> 60
            else -> 0
        }
    }
}
