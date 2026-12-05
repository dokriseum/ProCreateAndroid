package app.atelier.quickmenu

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.atelier.R

/** Einträge des Kopieren-&-Einfügen-Menüs (Spec 02 §6) in ihrer Reihenfolge; Nummer = Position + 1 (Zifferntasten). */
enum class CopyPasteAction { Cut, Copy, CopyAll, Duplicate, CutPaste, Paste }

/**
 * Kopieren-&-Einfügen-Menü (drei Finger nach unten, Spec 02 §6): Ausschneiden, Kopieren, Alles kopieren, Duplizieren,
 * Ausschneiden & Einfügen, Einfügen – nebeneinander mit ihren Nummern 1–6. [canPaste] sperrt „Einfügen" ohne Inhalt.
 */
@Composable
fun CopyPasteMenu(canPaste: Boolean, onAction: (CopyPasteAction) -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.testTag("copy-menu"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        tonalElevation = 6.dp,
    ) {
        Row(modifier = Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            CopyPasteAction.entries.forEachIndexed { i, action ->
                val enabled = action != CopyPasteAction.Paste || canPaste
                Row(
                    modifier = Modifier
                        .width(112.dp)
                        .clickable(enabled = enabled, role = Role.Button) { onAction(action) }
                        .padding(horizontal = 8.dp, vertical = 10.dp)
                        .testTag("copy-menu-${action.name}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                    Text("${i + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Text(stringResource(copyPasteLabel(action)), style = MaterialTheme.typography.labelLarge, color = color, maxLines = 2)
                }
            }
        }
    }
}

fun copyPasteLabel(action: CopyPasteAction): Int = when (action) {
    CopyPasteAction.Cut -> R.string.copy_menu_cut
    CopyPasteAction.Copy -> R.string.copy_menu_copy
    CopyPasteAction.CopyAll -> R.string.copy_menu_copy_all
    CopyPasteAction.Duplicate -> R.string.copy_menu_duplicate
    CopyPasteAction.CutPaste -> R.string.copy_menu_cut_paste
    CopyPasteAction.Paste -> R.string.copy_menu_paste
}
