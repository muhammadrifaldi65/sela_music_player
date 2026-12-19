package app.sela.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import app.sela.android.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.sela.android.model.AppearanceSettings

data class ThemeTemplate(
    val id: String,
    val name: String,
    val tagline: String,
    val accentHex: String,
    val bgHex: String,
    val surfaceHex: String,
    val radius: Double = 14.0,
)

val SELA_THEME_TEMPLATES = listOf(
    ThemeTemplate("liquid_glass", "Apple Liquid Glass", "Kaca cair bening berkilau ala Apple Music", "#c4ddff", "#090b10", "#171c26", 18.0),
    ThemeTemplate("obsidian", "Obsidian Studio", "Gelap elegan khas Sela", "#a8c9f5", "#121316", "#1c1f24", 12.0),
    ThemeTemplate("oled", "Pure OLED", "Hitam pekat hemat AMOLED", "#e2e8f0", "#000000", "#0d0e11", 14.0),
    ThemeTemplate("midnight", "Midnight Violet", "Ungu malam atmosferik", "#c4a8ff", "#0f0e1b", "#1a182d", 16.0),
    ThemeTemplate("sakura", "Sakura Dusk", "Hangat lembut nuansa mawar", "#f9a8c9", "#161116", "#231a22", 16.0),
    ThemeTemplate("emerald", "Emerald Noir", "Hijau zamrud hi-fi bersih", "#6ee7b7", "#0c1512", "#15231e", 12.0),
    ThemeTemplate("sunset", "Sunset Vinyl", "Amber hangat piringan hitam", "#fbbf77", "#16110d", "#241c16", 10.0),
    ThemeTemplate("nordic", "Arctic Slate", "Biru dingin jernih & modern", "#7dd3fc", "#0f151d", "#19222e", 14.0),
)

data class SelaDesignTokens(
    val bg: Color = Color(0xFF121316),
    val surface: Color = Color(0xFF1B1D22),
    val surfaceElevated: Color = Color(0xFF252830),
    val accent: Color = Color(0xFFA8C9F5),
    val onAccent: Color = Color(0xFF08223C),
    val text: Color = Color(0xFFE8E9EE),
    val textMuted: Color = Color(0xFF9EA3B0),
    val border: Color = Color(0x22FFFFFF),
    val danger: Color = Color(0xFFFB7185),
    val cardRadius: Dp = 14.dp,
    val isLiquidGlass: Boolean = false,
    val appearance: AppearanceSettings = AppearanceSettings(),
)

val LocalSelaTokens = staticCompositionLocalOf { SelaDesignTokens() }

// Same SF Pro Display scale used by BitChord; a single family keeps every surface consistent.
val SelaFontFamily = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_regular, FontWeight.W500),
    Font(R.font.sf_pro_display_medium, FontWeight.W600),
    Font(R.font.sf_pro_display_semibold, FontWeight.W700),
    Font(R.font.sf_pro_display_bold, FontWeight.W800),
)

private fun Typography.withFamily(family: FontFamily) = copy(
    displayLarge = displayLarge.copy(fontFamily = family),
    displayMedium = displayMedium.copy(fontFamily = family),
    displaySmall = displaySmall.copy(fontFamily = family),
    headlineLarge = headlineLarge.copy(fontFamily = family),
    headlineMedium = headlineMedium.copy(fontFamily = family),
    headlineSmall = headlineSmall.copy(fontFamily = family),
    titleLarge = titleLarge.copy(fontFamily = family),
    titleMedium = titleMedium.copy(fontFamily = family),
    titleSmall = titleSmall.copy(fontFamily = family),
    bodyLarge = bodyLarge.copy(fontFamily = family),
    bodyMedium = bodyMedium.copy(fontFamily = family),
    bodySmall = bodySmall.copy(fontFamily = family),
    labelLarge = labelLarge.copy(fontFamily = family),
    labelMedium = labelMedium.copy(fontFamily = family),
    labelSmall = labelSmall.copy(fontFamily = family),
)

fun parseHexColor(hex: String, fallback: Color): Color {
    return runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
}

fun blendColor(a: Color, b: Color, ratio: Float): Color {
    val t = ratio.coerceIn(0f, 1f)
    return Color(
        red = a.red * (1f - t) + b.red * t,
        green = a.green * (1f - t) + b.green * t,
        blue = a.blue * (1f - t) + b.blue * t,
        alpha = 1f,
    )
}

@Composable
fun SelaTheme(
    appearance: AppearanceSettings,
    adaptiveAccent: Color? = null,
    content: @Composable () -> Unit,
) {
    // The untouched Sela defaults migrate to BitChord's OLED/red look; explicit user themes stay put.
    val bitChordDefaults = appearance.themePreset == "obsidian" &&
        appearance.accent.equals("#a8c9f5", ignoreCase = true) &&
        appearance.background.equals("#121316", ignoreCase = true)
    val bg = if (bitChordDefaults) Color.Black else parseHexColor(appearance.background, Color(0xFF121316))
    val baseAccent = if (bitChordDefaults) Color(0xFFFA2D48) else parseHexColor(appearance.accent, Color(0xFFA8C9F5))
    val accent = if (appearance.adaptiveAccent && adaptiveAccent != null) adaptiveAccent else baseAccent
    val onAccent = if (accent.luminance() > 0.45f) Color(0xFF0A1624) else Color(0xFFF6F7FA)

    val tpl = SELA_THEME_TEMPLATES.firstOrNull { it.id == appearance.themePreset }
    val surface = if (bitChordDefaults) Color(0xFF0D0D0F)
        else tpl?.let { parseHexColor(it.surfaceHex, blendColor(bg, Color.White, 0.06f)) }
            ?: blendColor(bg, Color.White, 0.06f)
    val surfaceElevated = blendColor(surface, Color.White, 0.07f)

    val isLiquidGlass = appearance.themePreset == "liquid_glass" || appearance.cardStyle == "glass"
    val cardRadius = when {
        appearance.cardStyle == "sharp" -> 6.dp
        isLiquidGlass -> 18.dp
        else -> appearance.radius.toFloat().coerceIn(6f, 22f).dp
    }

    val headlineFont = when (appearance.fontPreset) {
        "editorial" -> FontFamily.Serif
        "mono" -> FontFamily.Monospace
        else -> SelaFontFamily
    }

    val baseTypo = Typography(
        displayLarge = TextStyle(fontWeight = FontWeight.W800, fontSize = 34.sp, letterSpacing = (-0.5).sp),
        headlineLarge = TextStyle(fontWeight = FontWeight.W800, fontSize = 30.sp, letterSpacing = (-0.4).sp),
        headlineMedium = TextStyle(fontWeight = FontWeight.W700, fontSize = 22.sp, letterSpacing = (-0.25).sp),
        titleLarge = TextStyle(fontWeight = FontWeight.W700, fontSize = 20.sp, letterSpacing = (-0.2).sp),
        titleMedium = TextStyle(fontWeight = FontWeight.W600, fontSize = 16.sp, letterSpacing = 0.05.sp),
        bodyLarge = TextStyle(fontWeight = FontWeight.W400, fontSize = 16.sp, letterSpacing = 0.2.sp),
        bodyMedium = TextStyle(fontWeight = FontWeight.W400, fontSize = 14.sp, letterSpacing = 0.3.sp),
        labelMedium = TextStyle(fontWeight = FontWeight.W600, fontSize = 12.sp, letterSpacing = 0.25.sp),
        labelSmall = TextStyle(fontWeight = FontWeight.W600, fontSize = 11.sp, letterSpacing = 0.3.sp),
    ).withFamily(headlineFont)
    val typography = baseTypo.copy(
        displaySmall = baseTypo.displaySmall.copy(fontFamily = headlineFont),
        headlineLarge = baseTypo.headlineLarge.copy(fontFamily = headlineFont),
        headlineMedium = baseTypo.headlineMedium.copy(fontFamily = headlineFont),
        headlineSmall = baseTypo.headlineSmall.copy(fontFamily = headlineFont),
        titleLarge = baseTypo.titleLarge.copy(fontFamily = headlineFont),
        titleMedium = baseTypo.titleMedium.copy(fontFamily = headlineFont),
    )

    val tokens = SelaDesignTokens(
        bg = bg,
        surface = surface,
        surfaceElevated = surfaceElevated,
        accent = accent,
        onAccent = onAccent,
        cardRadius = cardRadius,
        isLiquidGlass = isLiquidGlass,
        appearance = appearance,
    )

    val scheme = darkColorScheme(
        primary = accent,
        onPrimary = onAccent,
        background = bg,
        onBackground = tokens.text,
        surface = surface,
        onSurface = tokens.text,
        surfaceVariant = surfaceElevated,
        onSurfaceVariant = tokens.textMuted,
        outline = tokens.border,
        error = tokens.danger,
    )

    CompositionLocalProvider(LocalSelaTokens provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typography,
            content = content,
        )
    }
}
