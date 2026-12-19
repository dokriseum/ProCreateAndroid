package app.atelier.pages

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.atelier.R
import app.atelier.core.document.Document
import app.atelier.core.document.LayerId
import app.atelier.core.document.backgroundPage
import app.atelier.core.document.canBeBackground
import app.atelier.core.document.canMovePage
import app.atelier.core.document.currentPage
import app.atelier.core.document.currentPageIndex
import app.atelier.core.document.pages

/** Was die Zeitleiste des Seitenassistenten auslöst. */
interface PageActions {
    fun select(id: LayerId)
    fun add()
    fun duplicate(id: LayerId)
    fun delete(id: LayerId)
    fun move(id: LayerId, step: Int)
    fun setBackground(id: LayerId, on: Boolean)
}

/**
 * Zeitleiste des Seitenassistenten (Spec 08 §11, R04 §5): eine Kachel je Seite von links nach rechts, die aktuelle
 * blau unterstrichen. Tippen wählt, erneutes Tippen auf die aktuelle öffnet die Seitenoptionen (Duplizieren, Löschen,
 * Hintergrund, nach links/rechts). Wischen blättert durch die Leiste; „+" legt rechts neben der aktuellen eine an.
 * [thumbnails] je Seite (bei Gruppen die oberste Rasterebene darin).
 */
@Composable
fun PageAssistBar(
    document: Document,
    thumbnails: (LayerId) -> ImageBitmap?,
    actions: PageActions,
    canDelete: (LayerId) -> Boolean,
    modifier: Modifier = Modifier,
) {
    val pages = document.pages
    val current = document.currentPage.id
    val background = document.backgroundPage?.id
    val list = rememberLazyListState()
    val index = document.currentPageIndex
    // Nur blättern, wenn die aktuelle Seite nicht ganz zu sehen ist.
    LaunchedEffect(index, pages.size) {
        if (index < 0) return@LaunchedEffect
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index }
        val whole = item != null && item.offset >= info.viewportStartOffset &&
            item.offset + item.size <= info.viewportEndOffset
        if (!whole) list.animateScrollToItem((index - 1).coerceAtLeast(0))
    }
    val ratio = (document.width.toFloat() / document.height).coerceIn(0.4f, 2.5f)
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        shadowElevation = 6.dp,
        modifier = modifier.widthIn(max = 900.dp).testTag("page-assist-bar"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            LazyRow(
                state = list,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f, fill = false),
            ) {
                itemsIndexed(pages, key = { _, page -> page.id.value }) { i, page ->
                    PageTile(
                        number = i + 1 - if (background != null) 1 else 0,
                        isBackground = page.id == background,
                        name = page.name,
                        thumbnail = thumbnails(page.id),
                        ratio = ratio,
                        current = page.id == current,
                        onTap = { actions.select(page.id) },
                        options = { dismiss ->
                            PageOption(R.string.page_duplicate, "page-duplicate", dismiss) { actions.duplicate(page.id) }
                            PageOption(R.string.page_delete, "page-delete", dismiss, enabled = canDelete(page.id)) {
                                actions.delete(page.id)
                            }
                            PageOption(
                                R.string.page_background, "page-background", dismiss,
                                enabled = page.id == background || document.canBeBackground(page.id),
                                checked = page.id == background,
                            ) { actions.setBackground(page.id, page.id != background) }
                            PageOption(R.string.page_move_left, "page-left", dismiss, enabled = document.canMovePage(page.id, -1)) {
                                actions.move(page.id, -1)
                            }
                            PageOption(R.string.page_move_right, "page-right", dismiss, enabled = document.canMovePage(page.id, 1)) {
                                actions.move(page.id, 1)
                            }
                        },
                        modifier = Modifier.testTag("page-${page.id.value}"),
                    )
                }
            }
            TextButton(onClick = actions::add, modifier = Modifier.testTag("page-add")) {
                Text(stringResource(R.string.page_add), style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Composable
private fun PageTile(
    number: Int,
    isBackground: Boolean,
    name: String,
    thumbnail: ImageBitmap?,
    ratio: Float,
    current: Boolean,
    onTap: () -> Unit,
    options: @Composable (dismiss: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val accent = MaterialTheme.colorScheme.primary
    val height = 56.dp
    Box(modifier = modifier.semantics { selected = current }) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable(role = Role.Tab) { if (current) menu = true else onTap() }
                .padding(2.dp),
        ) {
            Box(modifier = Modifier.height(height).width(height * ratio).clip(RoundedCornerShape(4.dp))) {
                Checker()
                if (thumbnail != null) {
                    Image(thumbnail, contentDescription = name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
            }
            Text(
                if (isBackground) stringResource(R.string.page_background_short) else number.toString(),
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
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.testTag("page-options")) {
            options { menu = false }
        }
    }
}

@Composable
private fun PageOption(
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
