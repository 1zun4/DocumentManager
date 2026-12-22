package net.ccbluex.documentmanager.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle

private val light =
    lightColorScheme(
        primary = Color(0xFF245C4F),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFCDE8DF),
        onPrimaryContainer = Color(0xFF0B2A22),
        secondary = Color(0xFF4C635A),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD9E7E0),
        onSecondaryContainer = Color(0xFF0F1F19),
        tertiary = Color(0xFF8C5210),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFFFDCBE),
        onTertiaryContainer = Color(0xFF2D1600),
        background = Color(0xFFFAF9F6),
        onBackground = Color(0xFF1B1C1A),
        surface = Color(0xFFFAF9F6),
        onSurface = Color(0xFF1B1C1A),
        surfaceVariant = Color(0xFFE4E3DD),
        onSurfaceVariant = Color(0xFF575852),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFF3F2EE),
        surfaceContainer = Color(0xFFECEAE4),
        surfaceContainerHigh = Color(0xFFE6E4DE),
        surfaceContainerHighest = Color(0xFFE0DED8),
        outline = Color(0xFF85867F),
        outlineVariant = Color(0xFFD6D5CE),
        inverseSurface = Color(0xFF30312E),
        inverseOnSurface = Color(0xFFF2F1EC),
        inversePrimary = Color(0xFF8CCBB9),
    )

private val dark =
    darkColorScheme(
        primary = Color(0xFF8CCBB9),
        onPrimary = Color(0xFF0D2B24),
        primaryContainer = Color(0xFF1E4A3F),
        onPrimaryContainer = Color(0xFFC4EDE0),
        secondary = Color(0xFFB2CCC2),
        onSecondary = Color(0xFF1D352D),
        secondaryContainer = Color(0xFF344B43),
        onSecondaryContainer = Color(0xFFCEE9DD),
        tertiary = Color(0xFFE5B77B),
        onTertiary = Color(0xFF462A00),
        tertiaryContainer = Color(0xFF6A3F0A),
        onTertiaryContainer = Color(0xFFFFDCBE),
        background = Color(0xFF161715),
        onBackground = Color(0xFFECECE7),
        surface = Color(0xFF161715),
        onSurface = Color(0xFFECECE7),
        surfaceVariant = Color(0xFF3F413D),
        onSurfaceVariant = Color(0xFFA3A49D),
        surfaceContainerLowest = Color(0xFF111210),
        surfaceContainerLow = Color(0xFF1D1E1C),
        surfaceContainer = Color(0xFF242623),
        surfaceContainerHigh = Color(0xFF2E302D),
        surfaceContainerHighest = Color(0xFF393B37),
        outline = Color(0xFF8E8F88),
        outlineVariant = Color(0xFF3F413D),
        inverseSurface = Color(0xFFECECE7),
        inverseOnSurface = Color(0xFF2E302D),
        inversePrimary = Color(0xFF245C4F),
    )

/** @agent claude-opus-5-5 */
@Composable
fun Theme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) dark else light, content = content)
}

/** @agent claude-opus-5-5 */
val TextStyle.figures: TextStyle
    get() = copy(fontFeatureSettings = "tnum")
