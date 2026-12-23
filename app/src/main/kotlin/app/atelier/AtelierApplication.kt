package app.atelier

import android.app.Application
import app.atelier.canvas.EngineMemory
import app.atelier.diagnostics.ActivityLog
import app.atelier.share.OffscreenCanvas
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class AtelierApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ActivityLog.start(this)
        OffscreenCanvas.prepareEngine = { EngineMemory.get(this).applyTo(it) }
    }
}
