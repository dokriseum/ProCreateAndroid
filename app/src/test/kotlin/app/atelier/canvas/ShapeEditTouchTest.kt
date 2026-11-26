package app.atelier.canvas

import androidx.compose.ui.geometry.Offset
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ShapeEditTouchTest {

    private val square = listOf(Offset(100f, 100f), Offset(300f, 100f), Offset(300f, 300f), Offset(100f, 300f))

    @Test
    fun griffZiehenVerschiebtIhn() {
        val t = ShapeEditTouch(grabPx = 20f)
        assertNull(t.down(Offset(305f, 95f), square))
        assertEquals(ShapeEditTouch.Edit.MoveHandle(1, Offset(350f, 80f)), t.move(Offset(350f, 80f)))
        t.up()
        assertNull(t.move(Offset(10f, 10f)))
    }

    @Test
    fun ziehenInDerFormSkaliertUmDieMitte() {
        val t = ShapeEditTouch(grabPx = 20f)
        assertNull(t.down(Offset(250f, 200f), square))  // 50 px rechts der Mitte (200, 200)
        val edit = t.move(Offset(300f, 200f)) as ShapeEditTouch.Edit.Scale
        assertEquals(2f, edit.factor, 1e-4f)
        val next = t.move(Offset(250f, 200f)) as ShapeEditTouch.Edit.Scale
        assertEquals(0.5f, next.factor, 1e-4f)
    }

    @Test
    fun tippenNebenDerFormBeendet() {
        val t = ShapeEditTouch(grabPx = 20f)
        assertEquals(ShapeEditTouch.Edit.Finish, t.down(Offset(700f, 700f), square))
        assertEquals(ShapeEditTouch.Edit.Finish, t.down(Offset(0f, 0f), emptyList()))
    }
}
