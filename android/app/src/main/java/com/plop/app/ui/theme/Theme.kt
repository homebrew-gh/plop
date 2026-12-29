package com.plop.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pond Courier — Koi & Lotus palette matching brand/tokens.css and web UI. */
object PondColors {
    val Canvas = Color(0xFFFDF8F1)
    val Surface = Color(0xFFFFFFFF)
    val Well = Color(0xFFF5EBDD)
    val Border = Color(0xFFDDD0BE)
    val BorderStrong = Color(0xFFC6B69F)

    val Ink = Color(0xFF1D2D27)
    val Muted = Color(0xFF606F68)

    val Matcha = Color(0xFF2E9E5B)
    val MatchaDark = Color(0xFF227A45)
    val MatchaSoft = Color(0xFFE3F5EA)

    val Koi = Color(0xFFF97316)
    val KoiDark = Color(0xFFC2410C)
    val KoiSoft = Color(0xFFFFEFE3)

    val Teal = Color(0xFF0D9488)
    val TealDark = Color(0xFF0F766E)
    val TealSoft = Color(0xFFE0F5F3)

    val Sky = Color(0xFF2563EB)
    val SkySoft = Color(0xFFE8F0FE)

    val Amber = Color(0xFFB45309)
    val AmberSoft = Color(0xFFFEF3C7)

    val Rose = Color(0xFFBE123C)
    val RoseSoft = Color(0xFFFFE4E6)

    val Violet = Color(0xFF7C3AED)
    val VioletSoft = Color(0xFFF3E8FF)

    val Slate = Color(0xFF64748B)
    val SlateSoft = Color(0xFFF1F5F9)
}

data class StatusStyle(
    val label: String,
    val bg: Color,
    val fg: Color,
    val border: Color,
)

fun jobStatusStyle(status: String): StatusStyle = when (status) {
    "waiting" -> StatusStyle("Waiting", PondColors.SlateSoft, PondColors.Slate, Color(0xFFCBD5E1))
    "running" -> StatusStyle("Working", PondColors.SkySoft, PondColors.Sky, Color(0xFFBFDBFE))
    "needs_review" -> StatusStyle("Needs Review", PondColors.AmberSoft, PondColors.Amber, Color(0xFFFDE68A))
    "done" -> StatusStyle("Done", PondColors.MatchaSoft, PondColors.MatchaDark, Color(0xFFBBF7D0))
    "failed" -> StatusStyle("Failed", PondColors.RoseSoft, PondColors.Rose, Color(0xFFFECDD3))
    "cancelled" -> StatusStyle("Cancelled", PondColors.Well, PondColors.Muted, PondColors.Border)
    "queued" -> StatusStyle("Queued Offline", PondColors.TealSoft, PondColors.TealDark, Color(0xFF99F6E4))
    "uploading" -> StatusStyle("Uploading…", PondColors.SkySoft, PondColors.Sky, Color(0xFFBFDBFE))
    else -> StatusStyle(status.replaceFirstChar { it.uppercase() }, PondColors.Well, PondColors.Muted, PondColors.Border)
}

fun tagColor(colorName: String?): Color = when (colorName?.lowercase()) {
    "emerald", "green", "matcha" -> PondColors.Matcha
    "orange", "koi", "coral" -> PondColors.Koi
    "teal", "pond" -> PondColors.Teal
    "blue", "sky" -> PondColors.Sky
    "amber", "gold", "yellow" -> Color(0xFFD97706)
    "rose", "red", "lotus" -> Color(0xFFE11D48)
    "violet", "purple" -> PondColors.Violet
    else -> PondColors.Slate
}

fun tagSoftColor(colorName: String?): Color = when (colorName?.lowercase()) {
    "emerald", "green", "matcha" -> PondColors.MatchaSoft
    "orange", "koi", "coral" -> PondColors.KoiSoft
    "teal", "pond" -> PondColors.TealSoft
    "blue", "sky" -> PondColors.SkySoft
    "amber", "gold", "yellow" -> PondColors.AmberSoft
    "rose", "red", "lotus" -> PondColors.RoseSoft
    "violet", "purple" -> PondColors.VioletSoft
    else -> PondColors.SlateSoft
}

val PlopTagColorOptions = listOf(
    "emerald" to "Matcha",
    "orange" to "Koi",
    "teal" to "Teal",
    "blue" to "Sky",
    "amber" to "Amber",
    "rose" to "Lotus",
    "violet" to "Violet",
    "slate" to "Stone",
)

private val PondLightColors = lightColorScheme(
    primary = PondColors.Matcha,
    onPrimary = Color.White,
    primaryContainer = PondColors.MatchaSoft,
    onPrimaryContainer = PondColors.MatchaDark,
    secondary = PondColors.Koi,
    onSecondary = Color.White,
    secondaryContainer = PondColors.KoiSoft,
    onSecondaryContainer = PondColors.KoiDark,
    tertiary = PondColors.Teal,
    onTertiary = Color.White,
    tertiaryContainer = PondColors.TealSoft,
    onTertiaryContainer = PondColors.TealDark,
    background = PondColors.Canvas,
    onBackground = PondColors.Ink,
    surface = PondColors.Surface,
    onSurface = PondColors.Ink,
    surfaceVariant = PondColors.Well,
    onSurfaceVariant = PondColors.Muted,
    outline = PondColors.Border,
    outlineVariant = PondColors.Border,
    error = PondColors.Rose,
    onError = Color.White,
    errorContainer = PondColors.RoseSoft,
    onErrorContainer = PondColors.Rose,
)

private val PondShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

private val PondTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        color = PondColors.Ink,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 25.sp,
        color = PondColors.Ink,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        color = PondColors.Ink,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = PondColors.Ink,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = PondColors.Muted,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

@Composable
fun PondCourierTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = PondLightColors,
        shapes = PondShapes,
        typography = PondTypography,
        content = content,
    )
}
