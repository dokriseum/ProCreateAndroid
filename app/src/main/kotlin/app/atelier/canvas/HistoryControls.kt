package app.atelier.canvas

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.HistoryLabel
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Verzögerung bis zum schnellen Wiederholen beim Halten. */
/** Standard für „Schnelles Rückgängig-Verzögerung" (Spec 02 §4). */
const val REPEAT_DELAY_MS = 650L
private const val REPEAT_START_MS = 150L
private const val REPEAT_MIN_MS = 40L

/**
 * Nach kurzer Verzögerung wiederholt auslösen, in immer kürzeren Abständen, bis die Coroutine abgebrochen wird
 * (Halten von Pfeil oder Mehrfinger-Tipp, Spec 02 §1.3 und §3). Die erste Auslösung macht der Aufrufer.
 */
suspend fun repeatAccelerating(delayMs: Long = REPEAT_DELAY_MS, action: () -> Unit) {
    delay(delayMs)
    var interval = REPEAT_START_MS
    while (currentCoroutineContext().isActive) {
        action()
        delay(interval)
        interval = (interval * 0.85f).toLong().coerceAtLeast(REPEAT_MIN_MS)
    }
}

/**
 * Rund-Knopf, der beim Tippen einmal auslöst und beim Halten beschleunigt wiederholt
 * (Spec 02 §1.3: „Halten = schnelles Wiederholen").
 */
@Composable
fun RepeatingButton(
    symbol: String,
    description: String,
    enabled: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    repeatDelayMs: Long = REPEAT_DELAY_MS,
) {
    val scope = rememberCoroutineScope()
    val delayMs by rememberUpdatedState(repeatDelayMs)
    val action by rememberUpdatedState(onAction)
    val alpha = if (enabled) 1f else 0.38f
    Box(
        modifier = modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = alpha))
            .semantics {
                role = Role.Button
                contentDescription = description
                if (enabled) onClick { action(); true } else disabled()
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown()
                    action()
                    val repeat = scope.launch { repeatAccelerating(delayMs) { action() } }
                    waitForUpOrCancellation()
                    repeat.cancel()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(symbol, style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = alpha))
    }
}

/** Kurzer Hinweis oben mittig (Spec 02 §7), z. B. „Rückgängig: Pinselstrich". */
@Composable
fun HistoryBanner(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.testTag("history-banner"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.inverseSurface.copy(alpha = 0.9f),
    ) {
        Text(
            text,
            color = MaterialTheme.colorScheme.inverseOnSurface,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

/** Banner-Text zu einem Rückgängig- oder Wiederholen-Schritt. */
@Composable
fun historyBannerText(label: HistoryLabel, undone: Boolean): String {
    val action = stringResource(
        when (label) {
            HistoryLabel.Stroke -> R.string.history_stroke
            HistoryLabel.AddLayer -> R.string.history_add_layer
            HistoryLabel.DeleteLayer -> R.string.history_delete_layer
            HistoryLabel.DuplicateLayer -> R.string.history_duplicate_layer
            HistoryLabel.MoveLayer -> R.string.history_move_layer
            HistoryLabel.MergeLayers -> R.string.history_merge_layers
            HistoryLabel.ClearLayer -> R.string.history_clear_layer
            HistoryLabel.Fill -> R.string.history_fill
            HistoryLabel.Recolor -> R.string.history_recolor
            HistoryLabel.Visibility -> R.string.history_visibility
            HistoryLabel.Opacity -> R.string.history_opacity
            HistoryLabel.BlendMode -> R.string.history_blend_mode
            HistoryLabel.Lock -> R.string.history_lock
            HistoryLabel.Rename -> R.string.history_rename
            HistoryLabel.Background -> R.string.history_background
            HistoryLabel.Paper -> R.string.history_paper
            HistoryLabel.InsertImage -> R.string.history_insert_image
            HistoryLabel.Group -> R.string.history_group
            HistoryLabel.Flatten -> R.string.history_flatten
            HistoryLabel.AlphaLock -> R.string.history_alpha_lock
            HistoryLabel.Assisted -> R.string.history_assisted
            HistoryLabel.AddText -> R.string.history_add_text
            HistoryLabel.EditText -> R.string.history_edit_text
            HistoryLabel.Rasterize -> R.string.history_rasterize
            HistoryLabel.Clipping -> R.string.history_clipping
            HistoryLabel.Reference -> R.string.history_reference
            HistoryLabel.Mask -> R.string.history_mask
            HistoryLabel.AddFilter -> R.string.history_add_filter
            HistoryLabel.EditFilter -> R.string.history_edit_filter
            HistoryLabel.ApplyMask -> R.string.history_apply_mask
            HistoryLabel.Invert -> R.string.history_invert
            HistoryLabel.FillLayer -> R.string.history_fill_layer
            HistoryLabel.Selection -> R.string.history_selection
            HistoryLabel.CopyPaste -> R.string.history_copy_paste
            HistoryLabel.Transform -> R.string.history_transform
            HistoryLabel.Adjustment -> R.string.history_adjustment
            HistoryLabel.Private -> R.string.history_private
            HistoryLabel.AddPage -> R.string.history_add_page
            HistoryLabel.MovePage -> R.string.history_move_page
            HistoryLabel.BackgroundPage -> R.string.history_background_page
            HistoryLabel.AddFrame -> R.string.history_add_frame
            HistoryLabel.MoveFrame -> R.string.history_move_frame
            HistoryLabel.BackgroundFrame -> R.string.history_background_frame
            HistoryLabel.ForegroundFrame -> R.string.history_foreground_frame
            HistoryLabel.Hold -> R.string.history_hold
            HistoryLabel.DuplicateFrame -> R.string.history_duplicate_frame
            HistoryLabel.Tag -> R.string.layers_tag
            HistoryLabel.PasteMask -> R.string.history_paste_mask
        },
    )
    return stringResource(if (undone) R.string.history_undone else R.string.history_redone, action)
}
