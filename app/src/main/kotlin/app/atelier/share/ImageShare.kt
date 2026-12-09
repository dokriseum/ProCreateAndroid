package app.atelier.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Teilen über das Android-Sharesheet (Spec 09 §3): die Datei liegt kurz im Cache und wird per FileProvider gereicht. */
object ImageShare {

    /** Legt [bytes] als [fileName] im Teilen-Ordner ab; ältere Dateien dort werden vorher entfernt. */
    fun writeFile(context: Context, fileName: String, bytes: ByteArray): File {
        val dir = File(context.cacheDir, SHARE_DIR)
        dir.listFiles()?.forEach { it.delete() }
        dir.mkdirs()
        return File(dir, fileName).apply { writeBytes(bytes) }
    }

    /** Mehrere Dateien (Ebenen als PNG, Spec 09 §3) im Teilen-Ordner; ältere Dateien dort werden vorher entfernt. */
    fun writeFiles(context: Context, files: List<Pair<String, ByteArray>>): List<File> {
        val dir = File(context.cacheDir, SHARE_DIR)
        dir.listFiles()?.forEach { it.delete() }
        dir.mkdirs()
        return files.map { (name, bytes) -> File(dir, name).apply { writeBytes(bytes) } }
    }

    /** Sharesheet für mehrere Dateien desselben Typs. */
    fun chooserMultiple(context: Context, files: List<File>, mimeType: String, title: CharSequence): Intent {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, authority(context), it) })
        val send = Intent(Intent.ACTION_SEND_MULTIPLE)
            .setType(mimeType)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.isNotEmpty()) {
            send.clipData = ClipData.newRawUri(files[0].name, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        }
        return Intent.createChooser(send, title)
    }

    fun chooser(context: Context, file: File, format: ExportFormat, title: CharSequence): Intent =
        chooser(context, file, format.mimeType, title)

    /** Sharesheet für eine Datei beliebigen Typs (z. B. Pinseldateien, Spec 09 §4). */
    fun chooser(context: Context, file: File, mimeType: String, title: CharSequence): Intent {
        val uri = FileProvider.getUriForFile(context, authority(context), file)
        val send = Intent(Intent.ACTION_SEND)
            .setType(mimeType)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(file.name, uri)
        return Intent.createChooser(send, title)
    }

    fun authority(context: Context) = "${context.packageName}.files"

    private const val SHARE_DIR = "share"
}
