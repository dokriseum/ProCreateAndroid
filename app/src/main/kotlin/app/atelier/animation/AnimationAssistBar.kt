package app.atelier.animation

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.AnimationSettings
import app.atelier.core.document.Document
import app.atelier.core.document.LayerId
import app.atelier.core.document.backgroundPage
import app.atelier.core.document.canBeBackground
import app.atelier.core.document.canBeForeground
import app.atelier.core.document.canMovePage
import app.atelier.core.document.currentPage
import app.atelier.core.document.currentPageIndex
import app.atelier.core.document.foregroundFrame
import app.atelier.core.document.frames
import app.atelier.spokenAs
import kotlin.math.roundToInt

/** Was die Zeitleiste des Animationsassistenten auslöst. */
interface AnimationActions {
    fun select(id: LayerId)
    fun add()
    fun duplicate(id: LayerId)
    fun delete(id: LayerId)
    fun move(id: LayerId, step: Int)
    fun setBackground(id: LayerId, on: Boolean)
    fun setForeground(id: LayerId, on: Boolean)
    fun setHold(id: LayerId, frames: Int)
    fun togglePlayback()
    fun toggleSettings()
}

/**
 * Zeitleiste des Animationsassistenten (Spec 08 §6, R04 §4): links Abspielen/Pause und Einstellungen, dann eine Kachel
 * je Frame von links nach rechts – der aktuelle blau unterstrichen, gehaltene Frames als graue Verlängerung –, rechts
 * „Frame hinzufügen". Tippen wählt, erneutes Tippen auf den aktuellen öffnet die Frame-Optionen (Haltedauer,
 * Duplizieren, Löschen, Hintergrund, Vordergrund, nach links/rechts); langes Drücken und Ziehen ordnet um. [playing]
 * ist der gerade abgespielte Frame (null = keine Wiedergabe); jede Berührung der Leiste hält die Wiedergabe an.
 */
@Composable
fun AnimationAssistBar(
    document: Document,
    thumbnails: (LayerId) -> ImageBitmap?,
    actions: AnimationActions,
    canDelete: (LayerId) -> Boolean,
    playing: LayerId?,
    modifier: Modifier = Modifier,
) {
    val frames = document.frames
    val shown = playing ?: document.currentPage.id
    val background = document.backgroundPage?.id
    val foreground = document.foregroundFrame?.id
    val list = rememberLazyListState()
    val index = frames.indexOfFirst { it.id == shown }.takeIf { it >= 0 } ?: document.currentPageIndex
    LaunchedEffect(index, frames.size) {
        if (index < 0) return@LaunchedEffect
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
        val whole = item != null && item.offset >= info.viewportStartOffset && item.offset + item.size <= info.viewportEndOffset
        if (!whole) list.animateScrollToItem((index - 1).coerceAtLeast(0))
    }
    val ratio = (document.width.toFloat() / document.height).coerceIn(0.4f, 2.5f)
    val tileHeight = 56.dp
    val step = with(LocalDensity.current) { (tileHeight * ratio + 8.dp).toPx() }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 1000.dp).testTag("animation-bar"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            Column {
                TextButton(onClick = actions::togglePlayback, modifier = Modifier.testTag("animation-play")) {
                    Text(stringResource(if (playing != null) R.string.animation_pause else R.string.animation_play))
                }
                TextButton(onClick = actions::toggleSettings, modifier = Modifier.testTag("animation-settings")) {
                    Text(stringResource(R.string.animation_settings))
                }
            }
            var number = 0
            val numbers = frames.map { f -> if (f.id == background || f.id == foreground) 0 else ++number }
            LazyRow(
                state = list,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                itemsIndexed(frames, key = { _, frame -> frame.id.value }) { i, frame ->
                    val label = when (frame.id) {
                        background -> stringResource(R.string.page_background_short)
                        foreground -> stringResource(R.string.animation_foreground)
                        else -> numbers[i].toString()
                    }
                    FrameTile(
                        label = label,
                        name = frame.name,
                        thumbnail = thumbnails(frame.id),
                        hold = frame.hold,
                        ratio = ratio,
                        height = tileHeight,
                        current = frame.id == shown,
                        onTap = {
                            if (playing != null) actions.togglePlayback()
                            actions.select(frame.id)
                        },
                        canOpenOptions = playing == null && frame.id == document.currentPage.id,
                        onDragEnd = { dx ->
                            val steps = (dx / step).roundToInt()
                            if (steps != 0) actions.move(frame.id, steps)
                        },
                        canDrag = document.canMovePage(frame.id, -1) || document.canMovePage(frame.id, 1),
                        options = { dismiss ->
                            HoldOption(frame.hold) { actions.setHold(frame.id, it) }
                            HorizontalDivider()
                            FrameOption(R.string.page_duplicate, "frame-duplicate", dismiss) { actions.duplicate(frame.id) }
                            FrameOption(R.string.page_delete, "frame-delete", dismiss, enabled = canDelete(frame.id)) {
                                actions.delete(frame.id)
                            }
                            FrameOption(
                                R.string.page_background, "frame-background", dismiss,
                                enabled = frame.id == background || document.canBeBackground(frame.id),
                                checked = frame.id == background,
                            ) { actions.setBackground(frame.id, frame.id != background) }
                            FrameOption(
                                R.string.animation_foreground, "frame-foreground", dismiss,
                                enabled = frame.id == foreground || document.canBeForeground(frame.id),
                                checked = frame.id == foreground,
                            ) { actions.setForeground(frame.id, frame.id != foreground) }
                            FrameOption(R.string.page_move_left, "frame-left", dismiss, enabled = document.canMovePage(frame.id, -1)) {
                                actions.move(frame.id, -1)
                            }
                            FrameOption(R.string.page_move_right, "frame-right", dismiss, enabled = document.canMovePage(frame.id, 1)) {
                                actions.move(frame.id, 1)
                            }
                        },
                        modifier = Modifier.testTag("frame-${frame.id.value}"),
                    )
                }
            }
            TextButton(
                onClick = {
                    if (playing != null) actions.togglePlayback()
                    actions.add()
                },
                modifier = Modifier.spokenAs(stringResource(R.string.animation_add_frame)).testTag("animation-add"),
            ) {
                Text(stringResource(R.string.page_add), style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun FrameTile(
    label: String,
    name: String,
    thumbnail: ImageBitmap?,
    hold: Int,
    ratio: Float,
    height: androidx.compose.ui.unit.Dp,
    current: Boolean,
    onTap: () -> Unit,
    canOpenOptions: Boolean,
    onDragEnd: (Float) -> Unit,
    canDrag: Boolean,
    options: @Composable (dismiss: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    val accent = MaterialTheme.colorScheme.primary
    val heldText = if (hold > 0) stringResource(R.string.animation_held, hold) else null
    Box(
        modifier = modifier
            .graphicsLayer { translationX = drag; if (drag != 0f) shadowElevation = 12f }
            .semantics { selected = current },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .then(
                    if (canDrag) {
                        Modifier.pointerInput(Unit) {
                            detectDragGesturesAfterLongPress(
                                onDrag = { change, amount ->
                                    change.consume()
                                    drag += amount.x
                                },
                                onDragEnd = {
                                    val dx = drag
                                    drag = 0f
                                    onDragEnd(dx)
                                },
                                onDragCancel = { drag = 0f },
                            )
                        }
                    } else {
                        Modifier
                    },
                )
                .clickable(role = Role.Tab) { if (canOpenOptions) menu = true else onTap() }
                .semantics { contentDescription = listOfNotNull(name, heldText).joinToString(", ") }
                .padding(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.height(height).width(height * ratio).clip(RoundedCornerShape(4.dp))) {
                    Checker()
                    if (thumbnail != null) {
                        Image(thumbnail, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                }
                if (hold > 0) {
                    // Gehaltene Frames: graue Verlängerung, breiter je länger (begrenzt).
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .padding(start = 2.dp)
                            .height(height)
                            .width((12 + hold.coerceAtMost(24) * 2).dp)
                            .background(Color(0xFF9E9E9E), RoundedCornerShape(4.dp))
                            .testTag("frame-hold"),
                    ) {
                        Text("+$hold", style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1)
                    }
                }
            }
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                color = if (current) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .height(3.dp)
                    .width(height * ratio)
                    .background(if (current) accent else Color.Transparent, RoundedCornerShape(2.dp)),
            )
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.testTag("frame-options")) {
            options { menu = false }
        }
    }
}

/** Haltedauer im Optionsmenü: Schieberegler „Keine" bis 120 Frames, übernommen beim Loslassen. */
@Composable
private fun HoldOption(hold: Int, onChange: (Int) -> Unit) {
    var value by remember(hold) { mutableIntStateOf(hold) }
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).width(240.dp)) {
        val label = stringResource(R.string.animation_hold)
        Text(
            "$label: " + if (value == 0) stringResource(R.string.animation_hold_none) else stringResource(R.string.animation_hold_frames, value),
            style = MaterialTheme.typography.bodyMedium,
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { value = it.roundToInt() },
            onValueChangeFinished = { onChange(value) },
            valueRange = 0f..AnimationSettings.MAX_HOLD.toFloat(),
            modifier = Modifier.spokenAs(label).testTag("frame-hold-slider"),
        )
    }
}

@Composable
private fun FrameOption(
    label: Int,
    tag: String,
    dismiss: () -> Unit,
    enabled: Boolean = true,
    checked: Boolean? = null,
    action: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        enabled = enabled,
        trailingIcon = checked?.let { { Text(if (it) "✓" else "") } },
        onClick = {
            dismiss()
            action()
        },
        modifier = Modifier.testTag(tag),
    )
}

/** Schachbrett unter der Vorschau, damit Transparenz erkennbar ist. */
@Composable
private fun Checker() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val cell = size.height / 6f
        drawRect(Color.White)
        var y = 0
        while (y * cell < size.height) {
            var x = 0
            while (x * cell < size.width) {
                if ((x + y) % 2 == 1) drawRect(Color(0xFFD9D9D9), Offset(x * cell, y * cell), Size(cell, cell))
                x++
            }
            y++
        }
    }
}
