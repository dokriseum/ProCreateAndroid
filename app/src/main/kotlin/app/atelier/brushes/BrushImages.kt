package app.atelier.brushes

import android.util.LruCache
import app.atelier.core.brushes.Brush
import app.atelier.core.brushes.BrushImageIds
import app.atelier.core.brushes.BrushImageStore
import app.atelier.core.brushes.BrushTextures
import app.atelier.engine.BrushImage
import app.atelier.engine.EngineFacade
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Bildnamen eines Pinsels samt zweitem Teil. */
val Brush.imageNames: List<String> get() = listOfNotNull(shape, grain, dual?.shape, dual?.grain).distinct()

/**
 * Form- und Körnungsbilder: die eingebauten einmal errechnet, eigene erst bei Bedarf von der Platte (große
 * Pinselbibliotheken haben Tausende davon).
 */
class BrushImages(scope: CoroutineScope, val store: BrushImageStore) {
    private val builtIn: Deferred<Map<String, BrushImage>> = scope.async(Dispatchers.Default) {
        BrushTextures.names.associateWith { requireNotNull(BrushTextures.generate(it)) }
    }
    private val custom = object : LruCache<String, BrushImage>(CACHE_BYTES) {
        override fun sizeOf(key: String, value: BrushImage) = value.gray.size
    }

    /** Eingebaute Bilder nach Id. */
    suspend fun builtIn(): Map<Int, BrushImage> = builtIn.await().mapKeys { (name, _) -> BrushImageIds.idOf(name) }

    /** Das Bild zum Namen (auch angemeldet, sodass es eine Id hat); null, wenn es fehlt oder unlesbar ist. */
    suspend fun load(name: String): BrushImage? {
        if (!BrushTextures.isCustom(name)) return builtIn.await()[name]
        val image = custom.get(name) ?: withContext(Dispatchers.IO) { store.load(name) }?.also { custom.put(name, it) } ?: return null
        BrushImageIds.register(name)
        return image
    }

    private companion object {
        const val CACHE_BYTES = 32 shl 20
    }
}

/** Gibt [engine] die eigenen Bilder von [brush], die sie noch nicht hat ([defined] merkt sie sich); vor `setBrush` rufen. */
suspend fun defineImages(engine: EngineFacade, brush: Brush, defined: MutableSet<String>, load: suspend (String) -> BrushImage?) {
    for (name in brush.imageNames) {
        if (!BrushTextures.isCustom(name) || name in defined) continue
        val image = load(name) ?: continue
        if (engine.isClosed) return
        engine.defineBrushImage(BrushImageIds.idOf(name), image)
        defined += name
    }
}
