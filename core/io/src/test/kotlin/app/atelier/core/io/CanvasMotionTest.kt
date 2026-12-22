package app.atelier.core.io

import app.atelier.core.document.Document
import app.atelier.core.document.DocumentId
import app.atelier.core.document.Mesh3D
import app.atelier.core.document.MeshPart
import app.atelier.core.document.Scene3DSettings
import app.atelier.core.document.UvRect
import app.atelier.core.document.setAnimationAssist
import app.atelier.core.document.setPageAssist
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/** Hover-Vorschau der Galerie (Spec 01 Ergänzungen): was die Liste über Animation und 3D weiß. */
class CanvasMotionTest {

    @TempDir
    lateinit var root: File

    private val store by lazy { CanvasStore(root, "test") }

    private fun document() = Document.create(DocumentId.random(), 200, 100, "Ebene 1").addLayer("Ebene 2")

    private val mesh = Mesh3D(
        FloatArray(24) { it.toFloat() }, intArrayOf(0, 1, 2),
        listOf(MeshPart("Teil", 0, 3, 0f, 0.5f, UvRect(0f, 0f, 1f, 1f))),
    )

    private fun motionOf(doc: Document): CanvasMotion {
        store.save(doc, "x", null, emptyList(), now = 1000)
        return store.list().single { it.id == doc.id }.motion
    }

    @Test
    fun `einfache Leinwand hat keine Bewegung`() {
        assertEquals(CanvasMotion.None, motionOf(document()))
    }

    @Test
    fun `Animationsassistent ergibt Animation, Seitenassistent nicht`() {
        assertEquals(CanvasMotion.Animation, motionOf(document().setAnimationAssist(true)))
        assertEquals(CanvasMotion.None, motionOf(document().setPageAssist(true)))
    }

    @Test
    fun `3D nur mit gespeichertem Netz`() {
        val withoutModel = document().copy(scene3D = Scene3DSettings())
        assertEquals(CanvasMotion.None, motionOf(withoutModel))
        val doc = document().copy(scene3D = Scene3DSettings())
        store.saveModel(doc.id, mesh)
        assertEquals(CanvasMotion.Model3D, motionOf(doc))
    }
}
