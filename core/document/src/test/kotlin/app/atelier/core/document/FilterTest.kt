package app.atelier.core.document

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Filterebenen (Spec 13 §5.2) im Dokument. */
class FilterTest {
    private val hsb = FilterContent.of(AdjustmentKind.HueSaturationBrightness, mapOf(FilterContent.HSB to listOf(0.5f, -0.2f, 0.1f)))
    private val base = Document.create(DocumentId.random(), 100, 100, "1").addFilterLayer(hsb, "Farbton")
    private val filterId = LayerId(2)

    @Test
    fun `Filterebene entsteht ueber der aktiven und hat keine Pixel`() {
        assertEquals(filterId, base.activeLayerId)
        val layer = base.activeLayer
        assertTrue(layer.isFilter && layer.filterWorks)
        assertFalse(layer.hasPixels || layer.isGroup || layer.isText)
        assertEquals(listOf(LayerId(1)), base.pixelLayerIds)
        assertEquals(listOf(LayerId(1), LayerId(3)), base.addMask(filterId).pixelLayerIds, "ihre Maske schon")
        assertFalse(base.canDelete(LayerId(1)), "allein bliebe kein Bild übrig")
        assertTrue(base.canDelete(filterId))
        assertThrows<IllegalArgumentException> { base.setReference(filterId, true) }
    }

    @Test
    fun `Parameter fuer den Kern, unsinnige Werte sind neutral`() {
        assertEquals(listOf(90f, -0.2f, 0.1f), hsb.params()!!.values.toList())
        val odd = hsb.copy(values = mapOf(FilterContent.HSB to listOf(Float.NaN, 7f)))
        assertEquals(listOf(0f, 1f, 0f), odd.params()!!.values.toList())
        val curves = FilterContent.of(AdjustmentKind.Curves, mapOf("red" to listOf(0f, 1f, 1f, 0f))).params()!!
        assertEquals(4 * 256, curves.lut!!.size)
        assertEquals(0.5f, curves.lut[128], 0.01f, "Gesamt ohne Angabe: Gerade")
        assertEquals(1f, curves.lut[256])
        assertEquals(0f, curves.lut[511])
        val gradient = FilterContent.of(AdjustmentKind.GradientMap, mapOf(FilterContent.GRADIENT to listOf(99f))).params()!!
        assertEquals(3 * 256, gradient.lut!!.size)
        assertEquals(1f, gradient.values[0])
        assertThrows<IllegalArgumentException> { FilterContent.of(AdjustmentKind.Liquify) }
    }

    @Test
    fun `Unbekannter Filter bleibt samt Werten und wirkt nicht`() {
        val future = FilterContent("aus-der-zukunft", mapOf("x" to listOf(1f)))
        val doc = base.setFilter(filterId, future)
        assertEquals(future, doc.activeLayer.filter)
        assertNull(future.params())
        assertFalse(doc.activeLayer.filterWorks)
    }

    @Test
    fun `Duplizieren kopiert nur die Maske, Rasterisieren setzt Deckkraft und Fuellmethode zurueck`() {
        val masked = base.addMask(filterId).setOpacity(filterId, 0.4f).setBlendMode(filterId, BlendMode.Multiply)
        val copy = masked.duplicateLayer(filterId)
        assertEquals(listOf(LayerId(3) to LayerId(5)), copy.copies)
        assertEquals(hsb, copy.document.activeLayer.filter)
        val raster = masked.rasterize(filterId)
        assertEquals(Layer(filterId, "Farbton", passThrough = false), raster.activeLayer)
        assertFalse(raster.maskSelected)
    }

    @Test
    fun `Basis der Clipping-Ebenen wie im Kern`() {
        val a = base.setClipping(filterId, true)
        assertEquals(LayerId(1), a.clippingBase(filterId)?.id)
        val above = base.addLayer("3").setClipping(LayerId(3), true)
        assertNull(above.clippingBase(LayerId(3)), "über einer Filterebene inaktiv")
        val second = above.addLayer("4").setClipping(LayerId(4), true)
        assertEquals(LayerId(3), second.clippingBase(LayerId(4))?.id)
        val chain = a.addLayer("3").setClipping(LayerId(3), true)
        assertEquals(LayerId(1), chain.clippingBase(LayerId(3))?.id, "beschnittene Filter unterbrechen die Kette nicht")
    }
}
