package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DocumentIdTest {

    @Test
    fun `random erzeugt gueltige und unterschiedliche IDs`() {
        val a = DocumentId.random()
        val b = DocumentId.random()
        assertNotEquals(a, b)
        assertEquals(a, DocumentId(a.value))
    }

    @Test
    fun `ungueltige ID wird abgelehnt`() {
        assertThrows<IllegalArgumentException> { DocumentId("../etc/passwd") }
    }
}
