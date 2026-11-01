package app.atelier.engine

import android.graphics.SurfaceTexture
import android.view.Surface
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.util.concurrent.Executors

class EngineFacadeTest {

    private class FakeNative(private val attachSucceeds: Boolean = true) : EngineNative {
        val calls = mutableListOf<String>()
        var live = 0

        override fun version() = "0.0.0"
        override fun create(): Long {
            calls += "create"; live++; return 42L
        }
        override fun destroy(handle: Long) {
            calls += "destroy($handle)"; live--
        }
        override fun attachSurface(handle: Long, surface: Surface): Boolean {
            calls += "attach"; return attachSucceeds
        }
        override fun detachSurface(handle: Long) {
            calls += "detach"
        }
        override fun resize(handle: Long, width: Int, height: Int): Boolean {
            calls += "resize($width,$height)"; return true
        }
        override fun requestRender(handle: Long) {
            calls += "render"
        }
    }

    // Unit-Tests laufen gegen die android.jar-Attrappen (isReturnDefaultValues = true).
    private fun surface() = Surface(SurfaceTexture(false))

    @Test
    fun `voller Lebenszyklus ruft Native in richtiger Reihenfolge`() {
        val native = FakeNative()
        val engine = EngineFacade(native)

        assertTrue(engine.attachSurface(surface()))
        assertTrue(engine.resize(800, 600))
        engine.detachSurface()
        engine.close()

        assertEquals(listOf("create", "attach", "resize(800,600)", "detach", "destroy(42)"), native.calls)
        assertEquals(0, native.live)
    }

    @Test
    fun `close loest angebundene Oberflaeche und ist idempotent`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.attachSurface(surface())

        engine.close()
        engine.close()

        assertEquals(listOf("create", "attach", "detach", "destroy(42)"), native.calls)
        assertTrue(engine.isClosed)
        assertFalse(engine.hasSurface)
    }

    @Test
    fun `detach ohne Oberflaeche ruft Native nicht auf`() {
        val native = FakeNative()
        val engine = EngineFacade(native)
        engine.detachSurface()
        assertEquals(listOf("create"), native.calls)
    }

    @Test
    fun `fehlgeschlagenes Anbinden setzt hasSurface nicht`() {
        val engine = EngineFacade(FakeNative(attachSucceeds = false))
        assertFalse(engine.attachSurface(surface()))
        assertFalse(engine.hasSurface)
    }

    @Test
    fun `Aufrufe nach close werfen`() {
        val engine = EngineFacade(FakeNative())
        engine.close()
        assertThrows<IllegalStateException> { engine.attachSurface(surface()) }
        assertThrows<IllegalStateException> { engine.resize(1, 1) }
        assertThrows<IllegalStateException> { engine.detachSurface() }
        assertThrows<IllegalStateException> { engine.requestRender() }
    }

    @Test
    fun `requestRender wird an Native weitergereicht`() {
        val native = FakeNative()
        EngineFacade(native).use { it.requestRender() }
        assertEquals(listOf("create", "render", "destroy(42)"), native.calls)
    }

    @Test
    fun `Aufruf von fremdem Thread wirft`() {
        val engine = EngineFacade(FakeNative())
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Throwable?> {
                runCatching { engine.resize(10, 10) }.exceptionOrNull()
            }.get()
            assertTrue(result is IllegalStateException, "erwartet IllegalStateException, war $result")
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun `Handle 0 beim Erzeugen wirft`() {
        val native = object : EngineNative by FakeNative() {
            override fun create(): Long = 0L
        }
        assertThrows<IllegalStateException> { EngineFacade(native) }
    }
}
