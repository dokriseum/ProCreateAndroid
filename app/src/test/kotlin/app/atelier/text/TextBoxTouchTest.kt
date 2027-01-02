package app.atelier.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.atelier.core.document.TextContent
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TextBoxTouchTest {

    @Test
    fun schriftformatAmDateianfang() {
        fun header(vararg b: Int) = ByteArray(16) { if (it < b.size) b[it].toByte() else 0 }
        assertEquals("ttf", FontLibrary.formatOf(header(0, 1, 0, 0)))
        assertEquals("otf", FontLibrary.formatOf("OTTO".toByteArray() + ByteArray(12)))
        assertEquals("ttc", FontLibrary.formatOf("ttcf".toByteArray() + ByteArray(12)))
        assertEquals("ttf", FontLibrary.formatOf("true".toByteArray() + ByteArray(12)))
        assertNull(FontLibrary.formatOf("PK\u0003\u0004".toByteArray() + ByteArray(12)))
        assertNull(FontLibrary.formatOf(ByteArray(3)))
    }

    @Test
    fun rahmenVerschiebenUndUmbruchbreite() {
        val t = TextBoxTouch(grabPx = 20f)
        val content = TextContent(x = 100f, y = 50f)
        val box = Rect(100f, 50f, 300f, 100f)
        assertNull(t.down(Offset(300f, 75f), Offset(300f, 75f), box, handleScreen = Offset(305f, 75f)))
        val wrap = t.move(Offset(260f, 75f), content) as TextBoxTouch.Result.Change
        assertEquals(160f, wrap.content.wrapWidth)
        t.up()
        // Vertikal bestimmt der Griff unten die Spaltenlänge.
        assertNull(t.down(Offset(200f, 100f), Offset(200f, 100f), box, handleScreen = Offset(200f, 100f)))
        val column = t.move(Offset(210f, 170f), content.copy(vertical = true)) as TextBoxTouch.Result.Change
        assertEquals(120f, column.content.wrapWidth)
        t.up()
        // Im Rahmen ziehen verschiebt.
        assertNull(t.down(Offset(150f, 60f), Offset(150f, 60f), box, Offset(305f, 75f)))
        val moved = t.move(Offset(170f, 50f), content) as TextBoxTouch.Result.Change
        assertEquals(120f, moved.content.x)
        assertEquals(40f, moved.content.y)
        t.up()
        assertEquals(TextBoxTouch.Result.Finish, t.down(Offset(900f, 900f), Offset(900f, 900f), box, Offset(305f, 75f)))
    }
}
