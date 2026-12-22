package app.atelier

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

/**
 * TalkBack-Beschriftung für ein Bedienelement, dessen sichtbarer Text daneben steht, etwa ein Schalter rechts von
 * seiner Beschriftung (Spec 10 §5).
 */
fun Modifier.spokenAs(label: String): Modifier = semantics { contentDescription = label }
