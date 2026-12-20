package io.github.nebula3141.recode.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

// ReCode's palette from public/styles.css: warm near-black, Ferrari red accent.
@Immutable
data class Tones(
    val live: Color, val liveSoft: Color,
    val wait: Color, val waitSoft: Color,
    val busy: Color, val busySoft: Color,
    val muted: Color, val line: Color, val surface2: Color,
    val heat: List<Color>,
)

private val DarkTones = Tones(
    live = Color(0xFF4CC386), liveSoft = Color(0x214CC386),
    wait = Color(0xFFE8B445), waitSoft = Color(0x21E8B445),
    busy = Color(0xFF8BA7FF), busySoft = Color(0x248BA7FF),
    muted = Color(0xFF938C82), line = Color(0xFF2B2926), surface2 = Color(0xFF201E1C),
    heat = listOf(Color(0xFF24221F), Color(0xFF4A1714), Color(0xFF7D1A12), Color(0xFFB8150C), Color(0xFFFF3B2F)),
)

private val LightTones = Tones(
    live = Color(0xFF1E8A55), liveSoft = Color(0x1F1E8A55),
    wait = Color(0xFFA86F00), waitSoft = Color(0x1FA86F00),
    busy = Color(0xFF3557C9), busySoft = Color(0x1F3557C9),
    muted = Color(0xFF7A7369), line = Color(0xFFE4E0D9), surface2 = Color(0xFFEFECE7),
    heat = listOf(Color(0xFFEBE7E1), Color(0xFFF7C6C1), Color(0xFFEF8A80), Color(0xFFD9372B), Color(0xFFB00E05)),
)

val LocalTones = staticCompositionLocalOf { DarkTones }

private val Dark = darkColorScheme(
    primary = Color(0xFFE10600), onPrimary = Color.White,
    primaryContainer = Color(0x29E10600), onPrimaryContainer = Color(0xFFFF5247),
    secondary = Color(0xFFB8B1A7), onSecondary = Color(0xFF131210),
    secondaryContainer = Color(0xFF292724), onSecondaryContainer = Color(0xFFEDE9E3),
    background = Color(0xFF131210), onBackground = Color(0xFFEDE9E3),
    surface = Color(0xFF131210), onSurface = Color(0xFFEDE9E3),
    surfaceVariant = Color(0xFF201E1C), onSurfaceVariant = Color(0xFFB8B1A7),
    surfaceContainerLowest = Color(0xFF0F0E0D), surfaceContainerLow = Color(0xFF1A1917),
    surfaceContainer = Color(0xFF1A1917), surfaceContainerHigh = Color(0xFF201E1C), surfaceContainerHighest = Color(0xFF292724),
    outline = Color(0xFF3A3733), outlineVariant = Color(0xFF2B2926),
    error = Color(0xFFEF6B5E), errorContainer = Color(0x21EF6B5E), onErrorContainer = Color(0xFFEF6B5E),
)

private val Light = lightColorScheme(
    primary = Color(0xFFD00500), onPrimary = Color.White,
    primaryContainer = Color(0x1FD00500), onPrimaryContainer = Color(0xFFB00400),
    secondary = Color(0xFF4C4741), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE9E5DF), onSecondaryContainer = Color(0xFF1F1D1A),
    background = Color(0xFFF5F3EF), onBackground = Color(0xFF1F1D1A),
    surface = Color(0xFFF5F3EF), onSurface = Color(0xFF1F1D1A),
    surfaceVariant = Color(0xFFEFECE7), onSurfaceVariant = Color(0xFF4C4741),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFBFAF8),
    surfaceContainer = Color(0xFFFFFFFF), surfaceContainerHigh = Color(0xFFF1EEE9), surfaceContainerHighest = Color(0xFFE9E5DF),
    outline = Color(0xFFD3CEC6), outlineVariant = Color(0xFFE4E0D9),
    error = Color(0xFFC4372A),
)

@Composable
fun ReCodeTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    androidx.compose.runtime.CompositionLocalProvider(LocalTones provides if (dark) DarkTones else LightTones) {
        MaterialTheme(colorScheme = if (dark) Dark else Light) {
            androidx.compose.material3.Surface(
                modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
                contentColor = MaterialTheme.colorScheme.onBackground,
                content = content,
            )
        }
    }
}
