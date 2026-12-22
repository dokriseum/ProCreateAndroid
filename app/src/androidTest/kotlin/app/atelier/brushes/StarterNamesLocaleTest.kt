package app.atelier.brushes

import android.content.res.Configuration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.brushes.StarterBrushes
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class StarterNamesLocaleTest {
    private fun context(locale: Locale) = InstrumentationRegistry.getInstrumentation().targetContext.let {
        it.createConfigurationContext(Configuration(it.resources.configuration).apply { setLocale(locale) })
    }

    @Test
    fun startpinselFolgenDerSpracheUmbenannteBleiben() {
        val base = StarterBrushes.library()
        val renamed = base.copy(brushes = base.brushes + ("start-marker" to base.brushes.getValue("start-marker").copy(name = "Mein Marker")))
        val english = renamed.withStarterNames(context(Locale.ENGLISH))
        assertEquals("Graphite Pencil", english.brushes.getValue("start-graphitstift").name)
        assertEquals("Sketching", english.sets.first { it.id == "start-set-skizze" }.name)
        assertEquals("Mein Marker", english.brushes.getValue("start-marker").name)
        val german = english.withStarterNames(context(Locale.GERMAN))
        assertEquals("Graphitstift", german.brushes.getValue("start-graphitstift").name)
        assertEquals("Mein Marker", german.brushes.getValue("start-marker").name)
    }
}
