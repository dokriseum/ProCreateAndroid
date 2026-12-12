package app.atelier.layers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.DocumentId
import java.io.File

/**
 * Ebenen zwischen Leinwänden (Spec 04 Ergänzungen, R02 §6.2): mitgenommene Ebenen, bis sie in der Galerie (je Ebene
 * eine neue Leinwand gleicher Größe) oder in einer anderen Leinwand (als flaches Bild) abgelegt oder verworfen werden.
 *
 * Die Pixel liegen als RGBA8 premultiplied in Leinwandgröße in Dateien unter [directory]; im Speicher nur die Liste.
 * Gilt für den laufenden Prozess. Methoden mit Dateizugriff blockieren.
 */
object LayerCarry {
    /** Eine mitgenommene Ebene: Name und Datei mit ihren Pixeln. */
    data class Item(val name: String, val file: File)

    /** Was gerade mitgenommen ist: aus der Leinwand [source] in deren Größe und Auflösung. */
    data class Load(val source: DocumentId, val width: Int, val height: Int, val dpi: Int, val items: List<Item>)

    /** Aktuell mitgenommene Ebenen; null = nichts. Nur auf dem Main-Thread setzen. */
    var current by mutableStateOf<Load?>(null)
        private set

    /**
     * Ebenen ([layers]: Name und Pixel) aufheben; ersetzt, was vorher mitgenommen war. Blockiert (schreibt Dateien) –
     * das Ergebnis mit [publish] auf dem Main-Thread übernehmen.
     */
    fun write(
        directory: File, source: DocumentId, width: Int, height: Int, dpi: Int, layers: List<Pair<String, ByteArray>>,
    ): Load {
        require(layers.isNotEmpty()) { "Nichts zum Mitnehmen" }
        directory.deleteRecursively()
        directory.mkdirs()
        val items = layers.mapIndexed { i, (name, rgba) ->
            require(rgba.size == width * height * 4) { "Pixel passen nicht zur Leinwand" }
            val file = File(directory, "layer-$i.rgba")
            file.writeBytes(rgba)
            Item(name, file)
        }
        return Load(source, width, height, dpi, items)
    }

    /** Geschriebene Ladung übernehmen (die Dateien einer älteren hat [write] schon ersetzt). */
    fun publish(load: Load) {
        current = load
    }

    /** Pixel einer Ebene; null, wenn die Datei fehlt oder nicht passt. Blockiert. */
    fun read(load: Load, item: Item): ByteArray? =
        runCatching { item.file.readBytes() }.getOrNull()?.takeIf { it.size == load.width * load.height * 4 }

    /** Ablegen beendet oder verworfen: Liste leeren und Dateien entfernen. */
    fun clear() {
        val old = current ?: return
        current = null
        old.items.forEach { it.file.delete() }
    }
}

/**
 * Leiste für mitgenommene Ebenen: Anzahl, Hinweis und Ablegen (hier: Galerie bzw. diese Leinwand) oder Verwerfen.
 * [onDrop] = null blendet das Ablegen aus (in der Leinwand, aus der die Ebenen stammen).
 */
@Composable
fun CarryBar(load: LayerCarry.Load, dropLabel: Int, onDrop: (() -> Unit)?, onDiscard: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.widthIn(max = 560.dp).testTag("carry-bar"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(
                pluralStringResource(R.plurals.carry_title, load.items.size, load.items.size),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(stringResource(R.string.carry_hint_canvas), style = MaterialTheme.typography.bodySmall)
            Row(
                modifier = Modifier.padding(top = 6.dp).align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(onClick = onDiscard, modifier = Modifier.testTag("carry-cancel")) {
                    Text(stringResource(R.string.carry_cancel))
                }
                if (onDrop != null) {
                    Button(onClick = onDrop, modifier = Modifier.testTag("carry-drop")) { Text(stringResource(dropLabel)) }
                }
            }
        }
    }
}
