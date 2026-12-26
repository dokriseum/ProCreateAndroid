package app.atelier.text

import java.io.IOException
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.max

/**
 * Schriften für Textebenen (Spec 08 §4): die Systemfamilien und importierte TTF/OTF/TTC-Dateien im Schriftordner der
 * App. Importierte Schriften heißen „file:<Dateiname>".
 */
class FontLibrary(private val dir: File) {
    data class Font(val id: String, val label: String)

    private val cache = HashMap<String, Typeface>()
    private val names = HashMap<String, String>()

    fun fonts(): List<Font> {
        val imported = dir.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in EXTENSIONS }
            .sortedBy { it.name.lowercase() }
            .map { Font(TextContent.FILE_PREFIX + it.name, it.nameWithoutExtension) }
        return SYSTEM_FAMILIES.map { Font(it, it) } + imported
    }

    /** Schnitt der Schrift; unbekannte oder unlesbare Schriften fallen auf die Standardschrift zurück. */
    fun typeface(id: String, bold: Boolean, italic: Boolean): Typeface {
        val base = cache.getOrPut(id) { load(id) }
        return Typeface.create(base, if (bold) BOLD_WEIGHT else NORMAL_WEIGHT, italic)
    }

    /** Schrift zu einem PostScript-Namen: importiert (nach dem Namen in der Datei oder Dateinamen) oder vom System; null = fehlt. */
    fun match(postScript: String): FontMatch? {
        fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val wanted = plain(postScript)
        for (font in fonts().filter { it.id.startsWith(TextContent.FILE_PREFIX) }) {
            val file = File(dir, font.id.removePrefix(TextContent.FILE_PREFIX))
            val name = names.getOrPut(font.id) {
                try {
                    postScriptName(ByteBuffer.wrap(file.readBytes())).orEmpty()
                } catch (e: IOException) {
                    ""
                }
            }
            if (plain(name) == wanted || plain(font.label) == wanted) return FontMatch(font.id)
        }
        return systemFont(postScript)
    }

    private fun load(id: String): Typeface {
        if (id.startsWith(TextContent.FILE_PREFIX)) {
            val file = File(dir, id.removePrefix(TextContent.FILE_PREFIX))
            if (file.isFile) {
                try {
                    return Typeface.createFromFile(file)
                } catch (e: RuntimeException) {
                    // unlesbare Datei: Standardschrift
                }
            }
            return Typeface.DEFAULT
        }
        return Typeface.create(id, Typeface.NORMAL)
    }

    /**
     * Schrift importieren (TTF, OTF oder TTC, am Inhalt erkannt). Liefert die neue Schrift oder null, wenn die Datei
     * keine lesbare Schrift ist. Gleichnamige Dateien werden ersetzt.
     */
    fun import(bytes: ByteArray, displayName: String): Font? {
        val ext = formatOf(bytes) ?: return null
        val base = displayName.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "font" }
        dir.mkdirs()
        val file = File(dir, "$base.$ext")
        val temp = File(dir, "$base.$ext.tmp")
        temp.writeBytes(bytes)
        val ok = try {
            Typeface.createFromFile(temp) != null
        } catch (e: RuntimeException) {
            false
        }
        if (!ok) {
            temp.delete()
            return null
        }
        if (!temp.renameTo(file)) {
            file.delete()
            if (!temp.renameTo(file)) {
                temp.delete()
                return null
            }
        }
        val id = TextContent.FILE_PREFIX + file.name
        cache.remove(id)
        names.remove(id)
        return Font(id, base)
    }

    companion object {
        val SYSTEM_FAMILIES = listOf(
            "sans-serif", "sans-serif-light", "sans-serif-medium", "sans-serif-condensed", "serif", "monospace",
            "serif-monospace", "casual", "cursive", "sans-serif-smallcaps",
        )
        private val EXTENSIONS = setOf("ttf", "otf", "ttc")
        private const val NORMAL_WEIGHT = 400
        private const val BOLD_WEIGHT = 700

        /** Format am Dateianfang: TrueType (0x00010000 oder „true"), OpenType („OTTO"), Sammlung („ttcf"). */
        fun formatOf(bytes: ByteArray): String? {
            if (bytes.size < 12) return null
            val tag = String(bytes, 0, 4, Charsets.ISO_8859_1)
            return when {
                bytes[0] == 0.toByte() && bytes[1] == 1.toByte() && bytes[2] == 0.toByte() && bytes[3] == 0.toByte() -> "ttf"
                tag == "true" -> "ttf"
                tag == "OTTO" -> "otf"
                tag == "ttcf" -> "ttc"
                else -> null
            }
        }
    }
}

/**
 * Zeichnet Textebenen (Spec 08 §4) mit dem Textsatz von Android (StaticLayout; Shaping mit HarfBuzz, Bidi für RTL,
 * Schriftersatz für CJK). Ergebnis in Leinwandgröße als RGBA8 premultiplied – passend für PlaceImage.
 */
object TextRenderer {
    /** Pixel je Punkt bei der DPI der Leinwand. */
    fun pixelSize(content: TextContent, dpi: Int): Float = content.sizePt * dpi / POINTS_PER_INCH

    fun paint(content: TextContent, typeface: Typeface, dpi: Int): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.typeface = typeface
        textSize = pixelSize(content, dpi)
        color = content.color
        letterSpacing = content.tracking
        isUnderlineText = content.underline
        if (content.outline) {
            style = Paint.Style.STROKE
            strokeWidth = max(1f, textSize / OUTLINE_DIVISOR)
            strokeJoin = Paint.Join.ROUND
        }
    }

    fun layout(content: TextContent, typeface: Typeface, dpi: Int): StaticLayout {
        val paint = paint(content, typeface, dpi)
        val text = content.displayText
        val width = if (content.wrapWidth > 0f) {
            content.wrapWidth.toInt()
        } else {
            // Ohne Umbruch: breiteste Zeile.
            text.split('\n').maxOf { ceil(Layout.getDesiredWidth(it, paint)).toInt() } + 1
        }.coerceAtLeast(1)
        val alignment = when (content.align) {
            TextAlign.Center -> Layout.Alignment.ALIGN_CENTER
            TextAlign.Right -> Layout.Alignment.ALIGN_OPPOSITE
            else -> Layout.Alignment.ALIGN_NORMAL
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setLineSpacing(0f, content.lineSpacing)
            .setIncludePad(true)
            .setJustificationMode(
                if (content.align == TextAlign.Justify) LineBreaker.JUSTIFICATION_MODE_INTER_WORD else LineBreaker.JUSTIFICATION_MODE_NONE,
            )
            .build()
    }

    /** Rahmen des Texts in Leinwandpixeln. */
    fun box(content: TextContent, typeface: Typeface, dpi: Int): RectF {
        val l = layout(content, typeface, dpi)
        return RectF(content.x, content.y, content.x + l.width, content.y + l.height)
    }

    /** RGBA8 premultiplied in Leinwandgröße, Zeile 0 oben; Text darf über den Rand hinausragen (wird beschnitten). */
    fun render(content: TextContent, typeface: Typeface, dpi: Int, width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.translate(content.x, content.y - content.baseline * dpi / POINTS_PER_INCH)
            layout(content, typeface, dpi).draw(canvas)
            val buffer = ByteBuffer.allocate(width * height * 4)
            bitmap.copyPixelsToBuffer(buffer)
            return buffer.array()
        } finally {
            bitmap.recycle()
        }
    }

    private const val POINTS_PER_INCH = 72f
    private const val OUTLINE_DIVISOR = 24f
}
