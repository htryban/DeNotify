package com.trydent.denotify.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

// Fallback brand scheme (used when dynamic color is off or unavailable). Seed: #0061A4.
val LightScheme: ColorScheme = lightColorScheme(
    primary = Color(0xFF0061A4), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD1E4FF), onPrimaryContainer = Color(0xFF001D36),
    secondary = Color(0xFF535F70), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD7E3F7), onSecondaryContainer = Color(0xFF101C2B),
    tertiary = Color(0xFF6B5778), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF2DAFF), onTertiaryContainer = Color(0xFF251431),
    error = Color(0xFFBA1A1A), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF9F9FF), onBackground = Color(0xFF1A1C1E),
    surface = Color(0xFFF9F9FF), onSurface = Color(0xFF1A1C1E),
    surfaceVariant = Color(0xFFDFE2EB), onSurfaceVariant = Color(0xFF43474E),
    outline = Color(0xFF73777F), outlineVariant = Color(0xFFC3C7CF),
    inverseSurface = Color(0xFF2F3033), inverseOnSurface = Color(0xFFF1F0F4),
    inversePrimary = Color(0xFF9ECAFF),
    surfaceDim = Color(0xFFD9D9E0), surfaceBright = Color(0xFFF9F9FF),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainer = Color(0xFFEDEDF4), surfaceContainerHigh = Color(0xFFE7E8EE),
    surfaceContainerHighest = Color(0xFFE2E2E9),
)

val DarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF9ECAFF), onPrimary = Color(0xFF003258),
    primaryContainer = Color(0xFF00497D), onPrimaryContainer = Color(0xFFD1E4FF),
    secondary = Color(0xFFBBC7DB), onSecondary = Color(0xFF253140),
    secondaryContainer = Color(0xFF3B4858), onSecondaryContainer = Color(0xFFD7E3F7),
    tertiary = Color(0xFFD6BEE4), onTertiary = Color(0xFF3B2948),
    tertiaryContainer = Color(0xFF523F5F), onTertiaryContainer = Color(0xFFF2DAFF),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF111318), onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF111318), onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF43474E), onSurfaceVariant = Color(0xFFC3C7CF),
    outline = Color(0xFF8D9199), outlineVariant = Color(0xFF43474E),
    inverseSurface = Color(0xFFE2E2E9), inverseOnSurface = Color(0xFF2F3033),
    inversePrimary = Color(0xFF0061A4),
    surfaceDim = Color(0xFF111318), surfaceBright = Color(0xFF37393E),
    surfaceContainerLowest = Color(0xFF0C0E13), surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024), surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33353A),
)

/** A container/content pair for the colorful icon tiles (file types, categories, providers). */
@Immutable
data class Tone(val container: Color, val content: Color)

/** Fixed accent hues, one tone pair per theme brightness (tone 90/10 light, 30/90 dark). */
enum class Accent(private val light: Tone, private val dark: Tone) {
    Blue(Tone(Color(0xFFD6E3FF), Color(0xFF0B3D91)), Tone(Color(0xFF284777), Color(0xFFD6E3FF))),
    Green(Tone(Color(0xFFC3EFC4), Color(0xFF0B5224)), Tone(Color(0xFF1E5130), Color(0xFFC3EFC4))),
    Orange(Tone(Color(0xFFFFDBC9), Color(0xFF7A2E00)), Tone(Color(0xFF723610), Color(0xFFFFDBC9))),
    Purple(Tone(Color(0xFFEBDDFF), Color(0xFF4A1E9E)), Tone(Color(0xFF4F378B), Color(0xFFEBDDFF))),
    Pink(Tone(Color(0xFFFFD9E2), Color(0xFF8A1046)), Tone(Color(0xFF7B2949), Color(0xFFFFD9E2))),
    Teal(Tone(Color(0xFFBCEBE6), Color(0xFF00504A)), Tone(Color(0xFF00504A), Color(0xFFBCEBE6))),
    Amber(Tone(Color(0xFFFFE08B), Color(0xFF5C4600)), Tone(Color(0xFF574500), Color(0xFFFFE08B))),
    Red(Tone(Color(0xFFFFDAD6), Color(0xFF93000A)), Tone(Color(0xFF93000A), Color(0xFFFFDAD6))),
    Slate(Tone(Color(0xFFDDE3EA), Color(0xFF2F3A45)), Tone(Color(0xFF3A4550), Color(0xFFDDE3EA)));

    fun tone(dark: Boolean): Tone = if (dark) this.dark else light
}
