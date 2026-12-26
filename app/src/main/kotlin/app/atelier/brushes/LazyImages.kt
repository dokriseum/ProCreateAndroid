package app.atelier.brushes

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Bilder für lange Listen (Spec 13 §1.5): erst wenn eine Zeile sie braucht, das zuletzt gewünschte zuerst. Was beim
 * schnellen Scrollen liegen bleibt, fällt heraus; im Speicher bleiben höchstens [keep]. [get] und [put] auf dem
 * Main-Thread; liefert [make] null, wird das Bild nicht noch einmal versucht.
 */
class LazyImages<K : Any>(
    private val scope: CoroutineScope,
    private val keep: Int,
    private val waiting: Int = 40,
    private val make: suspend (K) -> ImageBitmap?,
) {
    private val cache = mutableStateMapOf<K, ImageBitmap>()
    private val order = LinkedHashSet<K>()
    private val queue = LinkedHashSet<K>()
    private val failed = HashSet<K>()
    private var running: K? = null
    private var worker: Job? = null

    /** Das Bild oder null, solange es entsteht; Compose zeichnet neu, sobald es da ist. */
    fun get(key: K): ImageBitmap? {
        cache[key]?.let {
            order.remove(key)
            order.add(key)
            return it
        }
        if (key == running || key in failed) return null
        queue.remove(key)
        queue.add(key)
        while (queue.size > waiting) queue.remove(queue.first())
        if (worker?.isActive != true) worker = scope.launch { work() }
        return null
    }

    fun put(key: K, image: ImageBitmap) {
        cache[key] = image
        order.remove(key)
        order.add(key)
        while (order.size > keep) order.first().let { order.remove(it); cache.remove(it) }
    }

    private suspend fun work() {
        while (queue.isNotEmpty()) {
            val key = queue.last()
            queue.remove(key)
            running = key
            try {
                val image = make(key)
                if (image != null) put(key, image) else failed.add(key)
            } finally {
                running = null
            }
        }
    }
}
