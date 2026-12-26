package app.atelier.core.io.formats

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** Kleine PSD-Dateien von Hand, für Fälle, die der eigene Schreiber nicht kennt (CMYK, Textebenen). */
object PsdBuilder {
    fun bytes(block: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    /** Ebene mit rohen Kanälen in Bildgröße [w] × [h]; [planes]: Kanal-Id → Bytes, [extra]: Zusatzblöcke (Schlüssel → Daten). */
    class Layer(val name: String, val planes: Map<Int, ByteArray>, val extra: Map<String, ByteArray> = emptyMap(), val left: Int = 0, val top: Int = 0, val w: Int, val h: Int)

    fun build(width: Int, height: Int, mode: Int, layers: List<Layer>, composite: List<ByteArray>): ByteArray = bytes {
        writeBytes("8BPS"); writeShort(1); write(ByteArray(6))
        writeShort(composite.size); writeInt(height); writeInt(width); writeShort(8); writeShort(mode)
        writeInt(0); writeInt(0)
        val info = bytes {
            writeShort(layers.size)
            for (l in layers) {
                writeInt(l.top); writeInt(l.left); writeInt(l.top + l.h); writeInt(l.left + l.w)
                writeShort(l.planes.size)
                for ((id, px) in l.planes) { writeShort(id); writeInt(px.size + 2) }
                writeBytes("8BIMnorm"); writeByte(255); writeByte(0); writeByte(0); writeByte(0)
                val extra = bytes {
                    writeInt(0); writeInt(0)
                    val name = l.name.toByteArray(Charsets.ISO_8859_1)
                    writeByte(name.size); write(name); write(ByteArray((4 - (name.size + 1) % 4) % 4))
                    for ((key, data) in l.extra) { writeBytes("8BIM"); writeBytes(key); writeInt(data.size); write(data) }
                }
                writeInt(extra.size); write(extra)
            }
            for (l in layers) for (px in l.planes.values) { writeShort(0); write(px) }
            if (size() % 2 == 1) writeByte(0)
        }
        writeInt(info.size + 8); writeInt(info.size); write(info); writeInt(0)
        writeShort(0)
        composite.forEach { write(it) }
    }

    /** Inhalt des Blocks `TySh`: Lage, Text und Schriftdaten. */
    fun typeTool(text: String, engine: ByteArray, transform: DoubleArray = doubleArrayOf(1.0, 0.0, 0.0, 1.0, 10.0, 40.0)): ByteArray = bytes {
        fun unicode(s: String) { writeInt(s.length + 1); writeChars(s); writeShort(0) }
        fun key(s: String) { if (s.length == 4) writeInt(0) else writeInt(s.length); writeBytes(s) }
        writeShort(1); transform.forEach(::writeDouble)
        writeShort(50); writeInt(16)
        unicode(""); key("TxLr"); writeInt(4)
        key("Txt "); writeBytes("TEXT"); unicode(text)
        key("textGridding"); writeBytes("enum"); key("textGridding"); key("None")
        key("bounds"); writeBytes("Objc"); unicode(""); key("bounds"); writeInt(1); key("Left"); writeBytes("UntF"); writeBytes("#Pnt"); writeDouble(1.0)
        key("EngineData"); writeBytes("tdta"); writeInt(engine.size); write(engine)
        writeShort(1); writeInt(16); write(ByteArray(40))
    }

    fun utf16(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write('('.code); out.write(0xFE); out.write(0xFF)
        for (b in s.toByteArray(Charsets.UTF_16BE)) {
            if (b.toInt().toChar() in "()\\") out.write('\\'.code)
            out.write(b.toInt())
        }
        out.write(')'.code)
        return out.toByteArray()
    }

    /** Schriftdaten mit einem Stil je Eintrag in [styles] und der Schrift [font]. */
    fun engineData(text: String, font: String, styles: List<String>, justification: Int = 0, box: String? = null): ByteArray {
        val out = ByteArrayOutputStream()
        fun t(s: String) = out.write(s.toByteArray(Charsets.ISO_8859_1))
        t("\n\n<<\n\t/EngineDict\n\t<<\n\t\t/Editor << /Text "); out.write(utf16(text)); t(" >>\n")
        t("/ParagraphRun << /RunArray [ << /ParagraphSheet << /DefaultStyleSheet 0 /Properties << /Justification $justification >> >> >> ] >>\n")
        t("/StyleRun << /RunArray [")
        styles.forEach { t(" << /StyleSheet << /StyleSheetData << $it >> >> >>") }
        t(" ] /RunLengthArray [ ${styles.joinToString(" ") { "1" }} ] >>\n")
        t("/Rendered << /Shapes << /Children [ << /Cookie << /Photoshop << /ShapeType ${if (box != null) 1 else 0} ${box?.let { "/BoxBounds [ $it ]" }.orEmpty()} >> >> >> ] >> >>\n")
        t(">>\n/ResourceDict << /FontSet [ << /Name "); out.write(utf16(font)); t(" /Script 0 >> ] /StyleSheetSet [ << /StyleSheetData << /FontSize 12.0 /AutoLeading true >> >> ] >>\n>>")
        return out.toByteArray()
    }

    /** CMYK-Bild 4 × 2 mit einer Ebene: links Papierweiß, rechts reines Schwarz (in PSD umgekehrt gespeichert). */
    fun cmyk(): ByteArray {
        val none = ByteArray(8) { 0xFF.toByte() }
        val black = ByteArray(8) { if (it % 4 < 2) 0xFF.toByte() else 0 }
        val alpha = ByteArray(8) { if (it == 7) 0 else 0xFF.toByte() }
        return build(4, 2, 4, listOf(Layer("Druck", linkedMapOf(-1 to alpha, 0 to none, 1 to none, 2 to none, 3 to black), w = 4, h = 2)), listOf(none, none, none, black))
    }

    const val STYLE = "/Font 0 /FontSize 24.0 /FauxBold false /AutoLeading false /Leading 36.0 /Tracking 50 /FillColor << /Type 1 /Values [ 1.0 1.0 0.5 0.0 ] >>"

    fun text(
        text: String = "Hallo (Welt)", styles: List<String> = listOf(STYLE), justification: Int = 2, box: String? = "0.0 0.0 200.0 80.0",
        transform: DoubleArray = doubleArrayOf(2.0, 0.0, 0.0, 2.0, 10.0, 40.0),
    ): ByteArray {
        val px = ByteArray(64 * 32) { 0x40 }
        val block = typeTool(text, engineData(text, "Roboto-Bold", styles, justification, box), transform)
        val planes = linkedMapOf(-1 to px, 0 to px, 1 to px, 2 to px)
        return build(100, 60, 3, listOf(Layer("Text", planes, mapOf("TySh" to block), 12, 18, 64, 32)), List(3) { ByteArray(100 * 60) })
    }
}
