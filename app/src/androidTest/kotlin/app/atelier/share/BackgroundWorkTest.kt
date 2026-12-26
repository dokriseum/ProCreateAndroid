package app.atelier.share

import android.net.Uri
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.atelier.core.io.WorkStep
import app.atelier.core.io.formats.TooLargeException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/** Fortschrittskarte, Abbrechen und Importbericht (Spec 13 §1.5). */
@RunWith(AndroidJUnit4::class)
class BackgroundWorkTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "work-test").apply { mkdirs() }
    private lateinit var work: BackgroundWork

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun show() {
        compose.setContent {
            val scope = rememberCoroutineScope()
            work = androidx.compose.runtime.remember { BackgroundWork(scope) }
            WorkCard(work)
        }
        compose.waitForIdle()
    }

    @Test
    fun abbrechenWirktBeimNaechstenSchrittUndRaeumtAuf() {
        show()
        val half = File(dir, "halb.bin")
        var steps = 0
        compose.runOnIdle {
            assertTrue(
                work.start("Export") { step ->
                    try {
                        withContext(Dispatchers.IO) {
                            half.writeBytes(ByteArray(10))
                            orNull {
                                for (i in 0 until 1000) {
                                    step.at(i / 1000f)
                                    steps = i
                                    Thread.sleep(20)
                                }
                            }
                        }
                    } finally {
                        withContext(NonCancellable) {
                            delay(300)
                            half.delete()
                        }
                    }
                },
            )
            assertFalse("nur einer zur Zeit", work.start("Zweiter") {})
        }
        compose.waitUntil(5000) { runCatching { compose.onNodeWithTag("work-card").assertExists() }.isSuccess }
        compose.onNodeWithText("Export").assertExists()
        compose.onNodeWithTag("work-cancel").performClick()
        compose.onNodeWithTag("work-cancel").assertIsNotEnabled()
        val at = steps
        compose.waitUntil(5000) { !work.busy }
        assertTrue("höchstens ein Schritt danach: $at → $steps", steps - at <= 3)
        assertFalse(half.exists())
        compose.onNodeWithTag("work-card").assertDoesNotExist()
        compose.runOnIdle { assertTrue("danach wieder frei", work.start("Dritter") {}) }
    }

    @Test
    fun kurzeAuftraegeZeigenKeineKarte() {
        show()
        var seen = false
        compose.runOnIdle { work.start("Kurz") { withContext(Dispatchers.IO) { Thread.sleep(150) } } }
        val until = System.currentTimeMillis() + 900
        while (System.currentTimeMillis() < until) {
            compose.waitForIdle()
            seen = seen || runCatching { compose.onNodeWithTag("work-card").assertExists() }.isSuccess
        }
        assertFalse(seen)
        assertFalse(work.busy)
    }

    @Test
    fun kaputteDateiHaeltDieUebrigenNichtAuf() {
        val uris = listOf("gut1", "kaputt", "gross", "gut2").map { Uri.fromFile(File(dir, "$it.png").apply { writeText(it) }) } +
            Uri.fromFile(File(dir, "fehlt.png"))
        val read = ArrayList<String>()
        val issues = runBlocking {
            importEach(context.contentResolver, uris, WorkStep.None) { uri, step ->
                val text = readFile(context.contentResolver, uri, 100, step).decodeToString()
                if (text == "kaputt") throw IOException("Kopf")
                if (text == "gross") throw TooLargeException("zu groß")
                read += text
            }
        }
        assertEquals(listOf("gut1", "gut2"), read)
        assertEquals(listOf(ImportProblem.Damaged, ImportProblem.TooLarge, ImportProblem.Unreadable), issues.map { it.problem })
        assertEquals("kaputt.png", issues[0].file)
        compose.setContent { ImportReportDialog(issues) {} }
        compose.onNodeWithText("kaputt.png").assertExists()
        compose.onNodeWithText(context.getString(ImportProblem.TooLarge.text)).assertExists()
    }

    @Test
    fun gruende() {
        assertEquals(ImportProblem.DeviceFull, ImportProblem.of(IOException("write failed: ENOSPC (No space left on device)")))
        assertEquals(ImportProblem.TooLarge, ImportProblem.of(IOException("x", OutOfMemoryError())))
        assertEquals(ImportProblem.Unreadable, ImportProblem.of(SecurityException()))
        assertEquals(ImportProblem.TooManyLayers, ImportProblem.of(ImportException(ImportProblem.TooManyLayers)))
    }
}
