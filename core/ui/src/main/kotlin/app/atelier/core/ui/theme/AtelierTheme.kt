package app.atelier.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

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

@Composable
fun AtelierTheme(
    lightInterface: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (lightInterface) LightColors else DarkColors,
        content = content,
    )
}
