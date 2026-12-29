package pl.foxsoftware.batterywatch.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Kolor stanu i para tło/tekst do plakietek i kart (kontrast tekstu na tle co najmniej 4,5:1). */
@Immutable
data class Tone(val color: Color, val container: Color, val onContainer: Color)

/** Stałe znaczenia kolorów w całej aplikacji. Nie zależą od tapety: „krytyczne” ma być zawsze czerwone. */
@Immutable
data class StatusColors(val ok: Tone, val warning: Tone, val critical: Tone, val shizuku: Tone, val neutral: Tone)

private val LightStatus = StatusColors(
    ok = Tone(Color(0xFF1B7F3B), Color(0xFFD3F2DA), Color(0xFF07401A)),
    warning = Tone(Color(0xFF9A5B00), Color(0xFFFFE3BC), Color(0xFF4A2B00)),
    critical = Tone(Color(0xFFBA1A1A), Color(0xFFFFDAD6), Color(0xFF5C0A0A)),
    shizuku = Tone(Color(0xFF4A57A9), Color(0xFFDFE1FF), Color(0xFF1B2566)),
    neutral = Tone(Color(0xFF5B6360), Color(0xFFE3E8E5), Color(0xFF2B312F)),
)

private val DarkStatus = StatusColors(
    ok = Tone(Color(0xFF7FDB95), Color(0xFF14522A), Color(0xFFC9F5D3)),
    warning = Tone(Color(0xFFFFB95C), Color(0xFF633D00), Color(0xFFFFE3BC)),
    critical = Tone(Color(0xFFFFB4AB), Color(0xFF7A1212), Color(0xFFFFDAD6)),
    shizuku = Tone(Color(0xFFBCC3FF), Color(0xFF333F8F), Color(0xFFDFE1FF)),
    neutral = Tone(Color(0xFFBEC9C4), Color(0xFF39413E), Color(0xFFDDE5E1)),
)

/** Paski pod wykresami. Osobne od kolorów stanu i tapety; sprawdzone pod kątem daltonizmu razem z linią wykresu. */
@Immutable
data class ChartColors(val screen: Color, val charging: Color)

private val LightChart = ChartColors(screen = Color(0xFFB26A00), charging = Color(0xFF2A78D6))
private val DarkChart = ChartColors(screen = Color(0xFFC98500), charging = Color(0xFF3987E5))

private val LightScheme = lightColorScheme(
    primary = Color(0xFF006B57), onPrimary = Color.White, primaryContainer = Color(0xFFB4F1DE), onPrimaryContainer = Color(0xFF002019),
    secondary = Color(0xFF4B635B), onSecondary = Color.White, secondaryContainer = Color(0xFFCDE9DE), onSecondaryContainer = Color(0xFF072019),
    tertiary = Color(0xFF3F6375), onTertiary = Color.White, tertiaryContainer = Color(0xFFC3E8FD), onTertiaryContainer = Color(0xFF001F2A),
    error = Color(0xFFBA1A1A), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF5FBF7), onBackground = Color(0xFF171D1B), surface = Color(0xFFF5FBF7), onSurface = Color(0xFF171D1B),
    surfaceVariant = Color(0xFFDBE5DF), onSurfaceVariant = Color(0xFF3F4945), outline = Color(0xFF6F7975), outlineVariant = Color(0xFFBFC9C4),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFEFF5F1), surfaceContainer = Color(0xFFE9EFEB),
    surfaceContainerHigh = Color(0xFFE4EAE6), surfaceContainerHighest = Color(0xFFDEE4E0),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF98D5C2), onPrimary = Color(0xFF00382C), primaryContainer = Color(0xFF005141), onPrimaryContainer = Color(0xFFB4F1DE),
    secondary = Color(0xFFB2CCC2), onSecondary = Color(0xFF1D352D), secondaryContainer = Color(0xFF344C43), onSecondaryContainer = Color(0xFFCDE9DE),
    tertiary = Color(0xFFA7CCE0), onTertiary = Color(0xFF0A3445), tertiaryContainer = Color(0xFF264B5C), onTertiaryContainer = Color(0xFFC3E8FD),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1513), onBackground = Color(0xFFDEE4E0), surface = Color(0xFF0F1513), onSurface = Color(0xFFDEE4E0),
    surfaceVariant = Color(0xFF3F4945), onSurfaceVariant = Color(0xFFBFC9C4), outline = Color(0xFF89938E), outlineVariant = Color(0xFF3F4945),
    surfaceContainerLowest = Color(0xFF0A0F0E), surfaceContainerLow = Color(0xFF171D1B), surfaceContainer = Color(0xFF1B211F),
    surfaceContainerHigh = Color(0xFF252B29), surfaceContainerHighest = Color(0xFF303634),
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(20.dp),
)

private val LocalStatusColors = staticCompositionLocalOf { LightStatus }
private val LocalChartColors = staticCompositionLocalOf { LightChart }

val MaterialTheme.status: StatusColors
    @Composable get() = LocalStatusColors.current

val MaterialTheme.chart: ChartColors
    @Composable get() = LocalChartColors.current

/** Odstępy używane na wszystkich ekranach. */
object Spacing {
    val screen = 16.dp
    val card = 16.dp
    val gap = 12.dp
    val small = 8.dp
    val tiny = 4.dp
}

@Composable
fun BatteryWatchTheme(dynamicColor: Boolean, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme: ColorScheme = when {
        dynamicColor && dark -> dynamicDarkColorScheme(ctx)
        dynamicColor -> dynamicLightColorScheme(ctx)
        dark -> DarkScheme
        else -> LightScheme
    }
    CompositionLocalProvider(
        LocalStatusColors provides if (dark) DarkStatus else LightStatus,
        LocalChartColors provides if (dark) DarkChart else LightChart,
    ) {
        MaterialTheme(colorScheme = scheme, shapes = AppShapes, content = content)
    }
}
