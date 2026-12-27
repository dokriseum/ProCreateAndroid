package app.atelier

import android.app.Application
import app.atelier.canvas.EngineMemory
import app.atelier.core.brushes.BrushImageStore
import app.atelier.core.brushes.BrushTextures
import app.atelier.diagnostics.ActivityLog
import app.atelier.engine.EngineFacade
import app.atelier.share.OffscreenCanvas
import dagger.hilt.android.HiltAndroidApp
import java.io.File

@HiltAndroidApp
class AtelierApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ActivityLog.start(this)
        // Übersetzte Pipelines überleben den Neustart (Spec 13 §1.3); das System leert den Ordner bei App-Updates.
        EngineFacade.setPipelineDirectory(codeCacheDir)
        OffscreenCanvas.prepareEngine = { EngineMemory.get(this).applyTo(it) }
        val images = BrushImageStore(File(filesDir, BRUSH_IMAGE_DIR))
        OffscreenCanvas.paperImage = { name -> BrushTextures.generate(name) ?: images.load(name) }
    }

    companion object {
        /** Ablage eigener Form- und Körnungsbilder unter [filesDir]. */
        const val BRUSH_IMAGE_DIR = "pinsel/bilder"
    }
}
