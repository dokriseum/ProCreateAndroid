package app.atelier.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density

// Standard ist die dunkle Oberfläche (Spec 02 §4: „Helle Oberfläche" ist eine Option).
private val DarkColors = darkColorScheme(
    primary = Color(0xFF4DA3FF),
    background = Color(0xFF1C1C1E),
    surface = Color(0xFF262628),
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF0A6CD6),
    background = Color(0xFFF2F2F4),
    surface = Color(0xFFFFFFFF),
)

/** [interfaceScale] vergrößert oder verkleinert alle Maße und Schriften der Oberfläche (Spec 13 §8.1). */
@Composable
fun AtelierTheme(
    lightInterface: Boolean = false,
    interfaceScale: Float = 1f,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (lightInterface) LightColors else DarkColors,
    ) {
        val system = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(system.density * interfaceScale, system.fontScale), content = content)
    }
}
