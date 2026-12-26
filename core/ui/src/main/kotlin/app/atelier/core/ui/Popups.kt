package app.atelier.core.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.material3.DropdownMenu as MaterialDropdownMenu

// Menüs und Dialoge liegen in eigenen Fenstern, die ihre Dichte neu vom System holen. Diese Fassungen geben die
// eingestellte Größe der Oberfläche (Spec 13 §8.1) an ihren Inhalt weiter.

@Composable
fun DropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    offset: DpOffset = DpOffset(0.dp, 0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val density = LocalDensity.current
    MaterialDropdownMenu(expanded, onDismissRequest, modifier, offset) { Scaled(density) { content() } }
}

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    fun scaled(slot: @Composable () -> Unit): @Composable () -> Unit = { Scaled(density, slot) }
    MaterialAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = scaled(confirmButton),
        modifier = modifier,
        dismissButton = dismissButton?.let(::scaled),
        title = title?.let(::scaled),
        text = text?.let(::scaled),
    )
}

@Composable
private fun Scaled(density: Density, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalDensity provides density, content = content)
