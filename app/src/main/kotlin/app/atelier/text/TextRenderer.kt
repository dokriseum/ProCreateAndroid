package app.atelier.text

import java.io.IOException
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.text.LineBreaker
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import app.atelier.core.document.TextAlign
import app.atelier.core.document.TextContent
import app.atelier.core.document.TextDirection
import app.atelier.core.document.TextStyle
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Schriften für Textebenen (Spec 08 §4): die Systemfamilien und importierte TTF/OTF/TTC-Dateien im Schriftordner der
 * App. Importierte Schriften heißen „file:<Dateiname>".
 */
class FontLibrary(private val dir: File) {
    data class Font(val id: String, val label: String)

    /** Gesetzt wird im Hintergrund, gemessen auch auf dem Hauptthread. */
    private val cache = ConcurrentHashMap<String, Typeface>()
    private val names = HashMap<String, String>()

    fun fonts(): List<Font> {
        val imported = dir.listFiles().orEmpty().filter { it.isFile && it.extension.lowercase() in EXTENSIONS }
            .sortedBy { it.name.lowercase() }
            .map { Font(TextContent.FILE_PREFIX + it.name, it.nameWithoutExtension) }
        return SYSTEM_FAMILIES.map { Font(it, it) } + imported
    }

    /** Schnitt der Schrift; unbekannte oder unlesbare Schriften fallen auf die Standardschrift zurück. */
    fun typeface(id: String, weight: Int = TextContent.NORMAL, italic: Boolean = false): Typeface =
        Typeface.create(cache.getOrPut(id) { load(id) }, weight, italic)

    fun typeface(style: TextStyle): Typeface = typeface(style.font, style.weight, style.italic)

    /** Ist die Schrift da? Systemfamilien gelten immer als vorhanden. */
    fun has(id: String): Boolean =
        !id.startsWith(TextContent.FILE_PREFIX) || File(dir, id.removePrefix(TextContent.FILE_PREFIX)).isFile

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

/** Gesetzter Text in Pixeln, linke obere Ecke im Ursprung. */
interface TextSetting {
    val width: Int
    val height: Int
    fun draw(canvas: Canvas)
}

/**
 * Zeichnet Textebenen (Spec 08 §4, 13 §7.4) mit dem Textsatz von Android (StaticLayout; Shaping mit HarfBuzz, Bidi für
 * RTL, Schriftersatz für CJK), Kerning und vertikalen Text mit [TextSetter]. Ergebnis in Leinwandgröße als RGBA8
 * premultiplied – passend für PlaceImage.
 */
object TextRenderer {
    /** Punkt in Pixel bei der DPI der Leinwand. */
    fun points(pt: Float, dpi: Int): Float = pt * dpi / POINTS_PER_INCH

    fun pixelSize(content: TextContent, dpi: Int): Float = points(content.sizePt, dpi)

    fun paint(style: TextStyle, typeface: Typeface, dpi: Int): TextPaint =
        TextPaint(Paint.ANTI_ALIAS_FLAG).apply { setUp(style, typeface, dpi) }

    private fun TextPaint.setUp(style: TextStyle, typeface: Typeface, dpi: Int) {
        this.typeface = typeface
        textSize = points(style.sizePt, dpi)
        color = style.color
        letterSpacing = style.tracking
        isUnderlineText = style.underline
        if (style.outline) {
            this.style = Paint.Style.STROKE
            strokeWidth = max(1f, textSize / OUTLINE_DIVISOR)
            strokeJoin = Paint.Join.ROUND
        } else {
            this.style = Paint.Style.FILL
        }
    }

    /** Stil eines Zeichenbereichs für StaticLayout. Die Grundlinie ändert die Zeilenhöhe nicht, nur die Lage. */
    private class StyleSpan(private val style: TextStyle, private val typeface: Typeface, private val dpi: Int, private val shift: Float) :
        MetricAffectingSpan() {
        override fun updateMeasureState(paint: TextPaint) = paint.setUp(style, typeface, dpi)

        override fun updateDrawState(paint: TextPaint) {
            paint.setUp(style, typeface, dpi)
            paint.baselineShift -= shift.roundToInt()
        }
    }

    /** Satz von Android; Kerning und vertikaler Text bleiben dabei unbeachtet. */
    fun layout(content: TextContent, fonts: (TextStyle) -> Typeface, dpi: Int): StaticLayout {
        val paint = paint(content.style, fonts(content.style), dpi)
        val shown = content.shown()
        val text: CharSequence = if (content.runs.isEmpty()) {
            shown.text
        } else {
            SpannableString(shown.text).apply {
                for (run in shown.runs) {
                    // Was alle gemeinsam verschiebt, steckt schon in der Lage des Rahmens.
                    val shift = points(run.style.baseline - content.baseline, dpi)
                    setSpan(StyleSpan(run.style, fonts(run.style), dpi, shift), run.start, run.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        val width = if (content.wrapWidth > 0f) {
            content.wrapWidth.toInt()
        } else {
            // Ohne Umbruch: breiteste Zeile.
            var start = 0
            shown.text.split('\n').maxOf { line ->
                ceil(Layout.getDesiredWidth(text, start, start + line.length, paint)).toInt().also { start += line.length + 1 }
            } + 1
        }.coerceAtLeast(1)
        val turned = content.direction == TextDirection.RightToLeft
        val alignment = when (content.align) {
            TextAlign.Center -> Layout.Alignment.ALIGN_CENTER
            // Bei fester Richtung sind links und rechts wörtlich gemeint.
            TextAlign.Left -> if (turned) Layout.Alignment.ALIGN_OPPOSITE else Layout.Alignment.ALIGN_NORMAL
            TextAlign.Right -> if (turned) Layout.Alignment.ALIGN_NORMAL else Layout.Alignment.ALIGN_OPPOSITE
            TextAlign.Justify -> Layout.Alignment.ALIGN_NORMAL
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(alignment)
            .setTextDirection(
                when (content.direction) {
                    TextDirection.Auto -> TextDirectionHeuristics.FIRSTSTRONG_LTR
                    TextDirection.LeftToRight -> TextDirectionHeuristics.LTR
                    TextDirection.RightToLeft -> TextDirectionHeuristics.RTL
                },
            )
            .setLineSpacing(0f, content.lineSpacing)
            .setIncludePad(true)
            .setJustificationMode(
                if (content.align == TextAlign.Justify) LineBreaker.JUSTIFICATION_MODE_INTER_WORD else LineBreaker.JUSTIFICATION_MODE_NONE,
            )
            .build()
    }

    fun set(content: TextContent, fonts: (TextStyle) -> Typeface, dpi: Int): TextSetting {
        if (content.vertical || content.styles.any { it.kerning != 0f }) return TextSetter(content, fonts, dpi)
        val layout = layout(content, fonts, dpi)
        return object : TextSetting {
            override val width = layout.width
            override val height = layout.height
            override fun draw(canvas: Canvas) {
                canvas.save()
                canvas.translate(0f, -points(content.baseline, dpi))
                layout.draw(canvas)
                canvas.restore()
            }
        }
    }

    /** Rahmen des Texts in Leinwandpixeln. */
    fun box(content: TextContent, fonts: (TextStyle) -> Typeface, dpi: Int): RectF {
        val set = set(content, fonts, dpi)
        return RectF(content.x, content.y, content.x + set.width, content.y + set.height)
    }

    /** Griff für die Umbruchlänge: waagerecht rechts in der Mitte, vertikal unten. */
    fun wrapHandle(box: RectF, vertical: Boolean): PointF =
        if (vertical) PointF(box.centerX(), box.bottom) else PointF(box.right, box.centerY())

    /** RGBA8 premultiplied in Leinwandgröße, Zeile 0 oben; Text darf über den Rand hinausragen (wird beschnitten). */
    fun render(content: TextContent, fonts: (TextStyle) -> Typeface, dpi: Int, width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.translate(content.x, content.y)
            set(content, fonts, dpi).draw(canvas)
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
