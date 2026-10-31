package app.atelier.engine

import android.view.SurfaceHolder

/**
 * Verbindet den Lebenszyklus einer SurfaceView mit der [EngineFacade]:
 * `holder.addCallback(EngineSurfaceCallback(engine))`.
 * Wurde die Engine schon geschlossen (Activity beendet), werden späte Callbacks ignoriert.
 */
class EngineSurfaceCallback(private val engine: EngineFacade) : SurfaceHolder.Callback {

    override fun surfaceCreated(holder: SurfaceHolder) {
        if (!engine.isClosed) engine.attachSurface(holder.surface)
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        if (!engine.isClosed) engine.resize(width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        if (!engine.isClosed) engine.detachSurface()
    }
}
