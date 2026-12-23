package app.atelier

import android.app.Application
import app.atelier.canvas.EngineMemory
import app.atelier.diagnostics.ActivityLog
import app.atelier.engine.EngineFacade
import app.atelier.share.OffscreenCanvas
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class AtelierApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ActivityLog.start(this)
        // Übersetzte Pipelines überleben den Neustart (Spec 13 §1.3); das System leert den Ordner bei App-Updates.
        EngineFacade.setPipelineDirectory(codeCacheDir)
        OffscreenCanvas.prepareEngine = { EngineMemory.get(this).applyTo(it) }
    }
}
