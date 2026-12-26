package app.atelier.share

import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import java.io.OutputStream
import java.io.File
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.atelier.core.io.WorkStep
import java.io.IOException

/** Wohin eine fertige Datei geht (Spec 09 §3). */
enum class ExportTarget { Share, SaveAs, Gallery }

/**
 * „In Galerie sichern" (Spec 13 §1.5): Bilder nach `Pictures/Atelier`, Videos nach `Movies/Atelier` über MediaStore. Seit
 * Android 10 braucht das keine Berechtigung. Einträge bleiben bis zum Schluss unsichtbar (`IS_PENDING`); bei Abbruch oder
 * Fehler verschwinden alle wieder.
 */
object MediaSaver {
    private val TYPES = setOf("image/png", "image/jpeg", "image/gif", "video/mp4")

    fun supports(mimeType: String): Boolean = mimeType in TYPES

    /** Ein Eintrag je Datei, erst alle zusammen sichtbar. Blockiert. */
    fun save(resolver: ContentResolver, files: List<Pair<String, ByteArray>>, mimeType: String, step: WorkStep = WorkStep.None): List<Uri> {
        val pending = Pending(resolver, mimeType)
        try {
            files.forEachIndexed { i, (name, bytes) -> pending.add(name, bytes, step.part(i, files.size)) }
            return pending.publish()
        } catch (e: Throwable) {
            pending.discard()
            throw e
        }
    }

    /** Eine fertige Datei (z. B. ein Video), ohne sie ganz in den Speicher zu laden. Blockiert. */
    fun saveFile(resolver: ContentResolver, file: File, mimeType: String, step: WorkStep = WorkStep.None): Uri {
        val pending = Pending(resolver, mimeType)
        try {
            pending.add(file.name) { out ->
                file.inputStream().use { input ->
                    val buffer = ByteArray(1 shl 18)
                    var done = 0L
                    while (true) {
                        step.at(done.toFloat() / file.length().coerceAtLeast(1))
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                    }
                }
            }
            return pending.publish().single()
        } catch (e: Throwable) {
            pending.discard()
            throw e
        }
    }

    /** [save] im Hintergrund; null bei Fehlern. Kommt der Abbruch erst nach dem letzten Byte, verschwinden die Einträge auch. */
    suspend fun inBackground(resolver: ContentResolver, save: () -> List<Uri>): List<Uri>? {
        var saved = emptyList<Uri>()
        try {
            return withContext(Dispatchers.IO) { orNull { save().also { saved = it } } }
        } catch (e: CancellationException) {
            withContext(NonCancellable + Dispatchers.IO) { saved.forEach { uri -> runCatching { resolver.delete(uri, null, null) } } }
            throw e
        }
    }

    /** Noch unsichtbare Einträge; endet mit [publish] oder [discard]. */
    class Pending(private val resolver: ContentResolver, private val mimeType: String) {
        private val uris = ArrayList<Uri>()

        init {
            require(supports(mimeType)) { "$mimeType gehört nicht in die Galerie" }
        }

        fun add(name: String, bytes: ByteArray, step: WorkStep = WorkStep.None) = add(name) { writeSteps(it, bytes, step) }

        fun add(name: String, write: (OutputStream) -> Unit) {
            val video = mimeType.startsWith("video/")
            val collection = if (video) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            else MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/$ALBUM")
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, values) ?: throw IOException("Kein Eintrag in der Galerie")
            uris += uri
            val out = resolver.openOutputStream(uri, "w") ?: throw IOException("Eintrag nicht beschreibbar")
            out.use(write)
        }

        fun publish(): List<Uri> {
            val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            for (uri in uris) if (resolver.update(uri, done, null, null) != 1) throw IOException("Eintrag ${ContentUris.parseId(uri)} fehlt")
            return uris.toList()
        }

        fun discard() {
            for (uri in uris) runCatching { resolver.delete(uri, null, null) }
            uris.clear()
        }
    }

    private const val ALBUM = "Atelier"
}

/** Schreibt in Stücken, damit ein Abbruch auch bei großen Dateien gleich wirkt. */
fun writeSteps(out: OutputStream, bytes: ByteArray, step: WorkStep) {
    var at = 0
    while (at < bytes.size) {
        step.at(at.toFloat() / bytes.size)
        val n = minOf(1 shl 18, bytes.size - at)
        out.write(bytes, at, n)
        at += n
    }
}
