package app.kosh.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@Immutable
data class KoshColors(
    val bg: Color, val surface: Color, val surfaceHi: Color, val line: Color,
    val text: Color, val dim: Color, val accent: Color, val onAccent: Color,
    val pos: Color, val neg: Color, val warn: Color, val isDark: Boolean,
)

private val Dark = KoshColors(
    bg = Color(0xFF0B0E0D), surface = Color(0xFF141917), surfaceHi = Color(0xFF1D2421), line = Color(0xFF27302C),
    text = Color(0xFFEEF3EF), dim = Color(0xFF8E9A94), accent = Color(0xFFC8F169), onAccent = Color(0xFF12160A),
    pos = Color(0xFF5FE3A1), neg = Color(0xFFFF8272), warn = Color(0xFFFFC857), isDark = true,
)
private val Light = KoshColors(
    bg = Color(0xFFF3F4EE), surface = Color(0xFFFFFFFF), surfaceHi = Color(0xFFEBEDE4), line = Color(0xFFDFE2D7),
    text = Color(0xFF121614), dim = Color(0xFF68726D), accent = Color(0xFF1F4B3F), onAccent = Color(0xFFFFFFFF),
    pos = Color(0xFF14875A), neg = Color(0xFFC8402F), warn = Color(0xFFA87400), isDark = false,
)

val LocalKosh = staticCompositionLocalOf { Dark }

/** Shorthand used everywhere: `K.accent`, `K.dim`… */
val K: KoshColors
    @Composable get() = LocalKosh.current

private val PaletteDark = listOf(
    0xFFC8F169, 0xFF6FD3FF, 0xFFFFB86B, 0xFFFF8272, 0xFFB79CFF, 0xFF5FE3A1, 0xFFFFD86B, 0xFFFF9ECF, 0xFF7C8CFF, 0xFF9AA7A0,
).map { Color(it) }
private val PaletteLight = listOf(
    0xFF1F4B3F, 0xFF2F6FA8, 0xFFC2743A, 0xFFB5402F, 0xFF6B4FA0, 0xFF1C8C8C, 0xFFB08D3E, 0xFFB5527F, 0xFF4558B8, 0xFF7C867F,
).map { Color(it) }

fun KoshColors.chart(i: Int): Color = (if (isDark) PaletteDark else PaletteLight).let { it[i % it.size] }

val MoneyStyle = TextStyle(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold)

@Composable
fun KoshTheme(content: @Composable () -> Unit) {
    val c = if (isSystemInDarkTheme()) Dark else Light
    val scheme = if (c.isDark) darkColorScheme() else lightColorScheme()
    val colors = scheme.copy(
        primary = c.accent, onPrimary = c.onAccent, secondary = c.accent, onSecondary = c.onAccent,
        primaryContainer = c.surfaceHi, onPrimaryContainer = c.text,
        secondaryContainer = c.surfaceHi, onSecondaryContainer = c.text,
        background = c.bg, onBackground = c.text, surface = c.surface, onSurface = c.text,
        surfaceVariant = c.surfaceHi, onSurfaceVariant = c.dim, outline = c.line, outlineVariant = c.line,
        surfaceContainerLowest = c.bg, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surfaceHi, surfaceContainerHighest = c.surfaceHi, surfaceTint = Color.Transparent,
        error = c.neg,
    )
    val base = Typography()
    val type = base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em, fontFeatureSettings = "tnum"),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.02).em),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.01).em),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(letterSpacing = 0.08.em, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
    )
    CompositionLocalProvider(LocalKosh provides c) {
        MaterialTheme(colorScheme = colors, typography = type, content = content)
    }
}

// ---------------------------------------------------------------- formatting

private val IN = Locale("en", "IN")
private val whole = NumberFormat.getNumberInstance(IN).apply { maximumFractionDigits = 0 }
private val paise = NumberFormat.getNumberInstance(IN).apply { minimumFractionDigits = 2; maximumFractionDigits = 2 }

/** ₹1,23,456 — paise are shown only when there are any. */
fun money(v: Double): String {
    val a = abs(v)
    val body = if (abs(a - Math.rint(a)) < 0.005) whole.format(Math.rint(a)) else paise.format(a)
    return (if (v < -0.004) "−₹" else "₹") + body
}

/** ₹1.2L, ₹3.4Cr — for tight spots such as chart labels. */
fun moneyShort(v: Double): String {
    val a = abs(v)
    val body = when {
        a >= 1e7 -> String.format(IN, "%.2fCr", a / 1e7)
        a >= 1e5 -> String.format(IN, "%.2fL", a / 1e5)
        a >= 1e3 -> String.format(IN, "%.1fK", a / 1e3)
        else -> String.format(IN, "%.0f", a)
    }
    return (if (v < -0.004) "−₹" else "₹") + body
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
private val dayYearFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

fun dayLabel(d: LocalDate): String {
    val today = LocalDate.now()
    return when {
        d == today -> "Today"
        d == today.minusDays(1) -> "Yesterday"
        d.year == today.year -> d.format(dayFmt)
        else -> d.format(dayYearFmt)
    }
}
