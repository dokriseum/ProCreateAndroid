package app.atelier.share

import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.io.WorkStep
import app.atelier.core.io.formats.TooLargeException
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** Warum eine Datei nicht importiert wurde (Spec 13 §1.5). */
enum class ImportProblem(@StringRes val text: Int) {
    Unreadable(R.string.import_problem_unreadable),
    TooLarge(R.string.import_problem_too_large),
    Damaged(R.string.import_problem_damaged),
    DeviceFull(R.string.import_problem_device_full),
    TooManyLayers(R.string.import_problem_layers),
    Failed(R.string.import_problem_failed),
    ;

    companion object {
        fun of(error: Throwable): ImportProblem {
            val chain = generateSequence(error) { it.cause }.take(8).toList()
            return when {
                chain.any { it is ImportException } -> chain.firstNotNullOf { it as? ImportException }.problem
                chain.any { it is OutOfMemoryError || it is TooLargeException } -> TooLarge
                chain.any { e -> FULL.any { e.message?.contains(it) == true } } -> DeviceFull
                chain.any { it is SecurityException || it is FileNotFoundException } -> Unreadable
                else -> Damaged
            }
        }

        private val FULL = listOf("ENOSPC", "EDQUOT", "No space left")
    }
}

/** Fehler mit bekanntem Grund. */
class ImportException(val problem: ImportProblem) : IOException(problem.name)

/** Eine Datei, die beim Import fehlt. */
data class ImportIssue(val file: String, val problem: ImportProblem)

/**
 * Liest [uris] nacheinander: eine kaputte Datei hält die übrigen nicht auf, sie steht danach in der Liste. [read] bekommt
 * seinen Teil des Fortschritts; ein Abbruch läuft weiter.
 */
suspend fun importEach(resolver: ContentResolver, uris: List<Uri>, step: WorkStep, read: suspend (Uri, WorkStep) -> Unit): List<ImportIssue> {
    val issues = ArrayList<ImportIssue>()
    for ((i, uri) in uris.withIndex()) {
        val part = step.part(i, uris.size)
        part.at(0f)
        try {
            read(uri, part)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            issues += issue(resolver, uri, e)
        } catch (e: OutOfMemoryError) {
            issues += issue(resolver, uri, e)
        }
    }
    return issues
}

private fun issue(resolver: ContentResolver, uri: Uri, e: Throwable) =
    ImportIssue(ImageCodec.fileName(resolver, uri) ?: "?", ImportProblem.of(e))

/** Ganze Datei, höchstens [limit] Bytes; bricht zwischendurch ab, wenn [step] es verlangt. Blockiert. */
fun readFile(resolver: ContentResolver, uri: Uri, limit: Long, step: WorkStep = WorkStep.None): ByteArray {
    val input = resolver.openInputStream(uri) ?: throw FileNotFoundException("Datei unlesbar")
    return input.use {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(1 shl 16)
        while (true) {
            step.at(0f)
            val n = it.read(buffer)
            if (n < 0) break
            if (out.size() + n > limit) throw TooLargeException("Datei zu groß")
            out.write(buffer, 0, n)
        }
        out.toByteArray()
    }
}

/** Nach dem Import: welche Dateien fehlen und warum. */
@Composable
fun ImportReportDialog(issues: List<ImportIssue>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.gallery_import_some_failed, issues.size, issues.size)) },
        text = {
            LazyColumn(modifier = Modifier.heightIn(max = 320.dp).testTag("import-report"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(issues) { issue ->
                    Column {
                        Text(issue.file, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(issue.problem.text),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("import-report-ok")) { Text(stringResource(android.R.string.ok)) }
        },
    )
}
