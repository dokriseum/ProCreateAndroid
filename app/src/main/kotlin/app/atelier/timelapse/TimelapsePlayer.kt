package app.atelier.timelapse

import android.widget.VideoView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.atelier.R
import kotlinx.coroutines.delay
import java.io.File

/** Zeitraffer-Wiedergabe im Vollbild (Spec 08 §7): Abspielen, Anhalten, Scrubben mit dem Finger über die Leiste. */
@Composable
fun TimelapsePlayer(file: File, onClose: () -> Unit) {
    var view by remember { mutableStateOf<VideoView?>(null) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(true) }
    var scrubbing by remember { mutableStateOf(false) }
    LaunchedEffect(view) {
        while (true) {
            val v = view
            if (v != null && !scrubbing) position = v.currentPosition
            delay(POSITION_POLL_MS)
        }
    }
    Box(Modifier.fillMaxSize().background(Color.Black).testTag("timelapse-player")) {
        AndroidView(
            factory = { context ->
                VideoView(context).apply {
                    setVideoPath(file.path)
                    setOnPreparedListener { player ->
                        duration = player.duration
                        player.isLooping = true
                        start()
                    }
                    view = this
                }
            },
            onRelease = { it.stopPlayback() },
            modifier = Modifier.align(Alignment.Center),
        )
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding()
                .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(
                onClick = {
                    val v = view ?: return@TextButton
                    if (playing) v.pause() else v.start()
                    playing = !playing
                },
                modifier = Modifier.testTag("timelapse-play"),
            ) { Text(stringResource(if (playing) R.string.timelapse_pause else R.string.timelapse_play)) }
            Slider(
                value = if (duration > 0) position.toFloat() / duration else 0f,
                onValueChange = {
                    scrubbing = true
                    position = (it * duration).toInt()
                    view?.seekTo(position)
                },
                onValueChangeFinished = { scrubbing = false },
                modifier = Modifier.weight(1f).testTag("timelapse-scrub"),
            )
            Text(
                "${clock(position)} / ${clock(duration)}",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(onClick = onClose, modifier = Modifier.testTag("timelapse-close")) {
                Text(stringResource(R.string.timelapse_close))
            }
        }
    }
}

/** Minuten:Sekunden. */
fun clock(ms: Int): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

private const val POSITION_POLL_MS = 100L
