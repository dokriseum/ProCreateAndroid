package app.atelier.gallery

import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.viewinterop.AndroidView
import app.atelier.share.HoverFrame
import kotlinx.coroutines.delay
import java.io.File

/** Was eine Kachel beim Darüberschweben abspielt (Spec 01 Ergänzungen, R01 §9). */
sealed interface HoverMedia {
    /** Animation oder 3D-Drehteller: fertige Bilder mit Standdauer, in Schleife. */
    class Frames(val frames: List<HoverFrame>) : HoverMedia

    /** Zeitraffer: die MP4-Stücke nacheinander, in Schleife. */
    class Video(val files: List<File>) : HoverMedia
}

/** Hover-Vorschau startet erst nach kurzem Verweilen, damit Vorbeistreifen nichts lädt. */
internal const val HOVER_DELAY_MS = 350L

/**
 * Meldet, ob ein Stift oder eine Maus über dem Element schwebt (ohne Berührung). Beobachtet nur (frühester Durchlauf,
 * nichts verbraucht): Tippen, Wischen und Ziehen der Kachel bleiben unberührt; eine Berührung beendet das Schweben.
 */
internal fun Modifier.hoverTracking(onHover: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when (event.type) {
                PointerEventType.Enter, PointerEventType.Move -> onHover(event.changes.none { it.pressed })
                PointerEventType.Exit, PointerEventType.Press -> onHover(false)
                else -> Unit
            }
        }
    }
}

/** Index des Bilds nach dem aktuellen, in Schleife. */
internal fun nextFrame(index: Int, count: Int): Int = if (count <= 0) 0 else (index + 1) % count

/** Spielt [media] über dem Vorschaubild ab (gleiche Fläche, ohne Ton). */
@Composable
internal fun HoverPlayer(media: HoverMedia, modifier: Modifier = Modifier) {
    when (media) {
        is HoverMedia.Frames -> {
            var index by remember(media) { mutableIntStateOf(0) }
            LaunchedEffect(media) {
                while (true) {
                    delay(media.frames[index].durationMs.coerceAtLeast(MIN_FRAME_MS).toLong())
                    index = nextFrame(index, media.frames.size)
                }
            }
            val bitmap = media.frames[index.coerceIn(0, media.frames.lastIndex)].bitmap
            Image(
                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = modifier.fillMaxSize(),
            )
        }
        is HoverMedia.Video -> AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    var segment = 0
                    setOnPreparedListener { player ->
                        player.setVolume(0f, 0f)
                        start()
                    }
                    setOnCompletionListener {
                        segment = nextFrame(segment, media.files.size)
                        setVideoPath(media.files[segment].path)
                    }
                    // Fehlerhaftes Stück: still beenden, das Vorschaubild bleibt darunter sichtbar.
                    setOnErrorListener { _, _, _ -> true }
                    setVideoPath(media.files[0].path)
                }
            },
            onRelease = { it.stopPlayback() },
            modifier = modifier.fillMaxSize(),
        )
    }
}

private const val MIN_FRAME_MS = 16
