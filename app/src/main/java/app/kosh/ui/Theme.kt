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
import app.kosh.data.ActiveCurrency
import app.kosh.data.CurrencySpec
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

enum class ThemeMode(val label: String) {
    SYSTEM("System"), DARK("Dark"), LIGHT("Light");

    companion object {
        fun from(name: String?): ThemeMode = entries.firstOrNull { it.name == name } ?: SYSTEM
    }
}

val LocalKosh = staticCompositionLocalOf { Dark }

/** When true, on-screen currency figures are masked so balances stay private in public. */
val LocalPrivate = staticCompositionLocalOf { false }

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

/** Currently active currency workspace; changing it recomposes all on-screen amounts and prefixes. */
val LocalCurrency = staticCompositionLocalOf { CurrencySpec.INR }

@Composable
fun KoshTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    discreet: Boolean = false,
    currency: CurrencySpec = CurrencySpec.INR,
    content: @Composable () -> Unit,
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
    }
    val c = if (dark) Dark else Light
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
    CompositionLocalProvider(LocalKosh provides c, LocalPrivate provides discreet, LocalCurrency provides currency) {
        MaterialTheme(colorScheme = colors, typography = type, content = content)
    }
}

// ---------------------------------------------------------------- formatting

private val IN = Locale("en", "IN")
private val US = Locale.US

private fun wholeFmt(indian: Boolean) = NumberFormat.getNumberInstance(if (indian) IN else US).apply {
    maximumFractionDigits = 0
}

private fun fracFmt(indian: Boolean) = NumberFormat.getNumberInstance(if (indian) IN else US).apply {
    minimumFractionDigits = 2
    maximumFractionDigits = 2
}

/** Formats an amount using [cur] (defaults to the active currency workspace). */
fun money(v: Double, cur: CurrencySpec = ActiveCurrency.current): String {
    val a = abs(v)
    val body = if (abs(a - Math.rint(a)) < 0.005) wholeFmt(cur.indianGrouping).format(Math.rint(a)) else fracFmt(cur.indianGrouping).format(a)
    val sym = cur.symbol
    return (if (v < -0.004) "−$sym" else sym) + body
}

/** Compact amount for tight spots (₹1.2L / ₹3.4Cr for INR; $1.2K / $3.4M / $1.1B for others). */
fun moneyShort(v: Double, cur: CurrencySpec = ActiveCurrency.current): String {
    val a = abs(v)
    val body = if (cur.indianGrouping) {
        when {
            a >= 1e7 -> String.format(IN, "%.2fCr", a / 1e7)
            a >= 1e5 -> String.format(IN, "%.2fL", a / 1e5)
            a >= 1e3 -> String.format(IN, "%.1fK", a / 1e3)
            else -> String.format(IN, "%.0f", a)
        }
    } else {
        when {
            a >= 1e9 -> String.format(US, "%.2fB", a / 1e9)
            a >= 1e6 -> String.format(US, "%.2fM", a / 1e6)
            a >= 1e3 -> String.format(US, "%.1fK", a / 1e3)
            else -> String.format(US, "%.0f", a)
        }
    }
    val sym = cur.symbol
    return (if (v < -0.004) "−$sym" else sym) + body
}

/** On-screen money formatter that respects Privacy mode and active currency without affecting exports or backups. */
@Composable
fun moneyUi(v: Double): String {
    val cur = LocalCurrency.current
    return if (LocalPrivate.current) "${cur.symbol}••••••" else money(v, cur)
}

/** Compact on-screen money formatter that respects Privacy mode and active currency. */
@Composable
fun moneyShortUi(v: Double): String {
    val cur = LocalCurrency.current
    return if (LocalPrivate.current) "${cur.symbol}•••" else moneyShort(v, cur)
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
