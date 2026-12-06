package com.hsbg.tracker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 선술집(밥의 가게) 느낌: 어두운 나무색 바탕 + 금색 강조. 게임 직후 밤에 보는 앱이라 다크만 둔다. */
object Hs {
    val Bg = Color(0xFF14110E)
    val Surface = Color(0xFF1E1A15)
    val Surface2 = Color(0xFF2A241C)
    val Line = Color(0xFF3A3127)
    val Gold = Color(0xFFF1C040)
    val GoldDim = Color(0xFF9C7A22)
    val Text = Color(0xFFF2EBDD)
    val Muted = Color(0xFFA89B86)
    val Faint = Color(0xFF6E6354)
    val Up = Color(0xFF5CC98A)
    val Down = Color(0xFFE5685A)

    fun tierColor(tier: String): Color = when (tier) {
        "S" -> Color(0xFFFF7A59)
        "A" -> Gold
        "B" -> Color(0xFF7FC4FF)
        "C" -> Color(0xFF9AA5B1)
        else -> Color(0xFF6B7280)
    }

    /** 1~8등 막대 색: 1등 금색 → 4등 초록 → 5~8등 붉은 계열. */
    fun placeColor(place: Int): Color = when (place) {
        1 -> Gold
        2, 3, 4 -> Up
        else -> Down.copy(alpha = 0.55f + (8 - place) * 0.1f)
    }

    /** 선술집 등급 1~7 색. */
    fun tavernTierColor(tier: Int?): Color = when (tier) {
        1 -> Color(0xFF9AA5B1); 2 -> Color(0xFF5CC98A); 3 -> Color(0xFF7FC4FF); 4 -> Color(0xFFB78CFF)
        5 -> Color(0xFFFF9F43); 6 -> Color(0xFFFF6B6B); 7 -> Gold; else -> Faint
    }
}

private val Scheme = darkColorScheme(
    primary = Hs.Gold,
    onPrimary = Color(0xFF231A06),
    secondary = Hs.GoldDim,
    background = Hs.Bg,
    onBackground = Hs.Text,
    surface = Hs.Surface,
    onSurface = Hs.Text,
    surfaceVariant = Hs.Surface2,
    onSurfaceVariant = Hs.Muted,
    surfaceContainer = Hs.Surface,
    surfaceContainerHigh = Hs.Surface2,
    surfaceContainerHighest = Hs.Surface2,
    surfaceContainerLow = Hs.Surface,
    outline = Hs.Line,
    outlineVariant = Hs.Line,
    error = Hs.Down,
    secondaryContainer = Color(0xFF3B2F17),
    onSecondaryContainer = Hs.Gold,
)

private val Type = Typography().let { t ->
    t.copy(
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.Bold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.Bold, fontSize = 20.sp),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = TextStyle(fontSize = 11.sp, letterSpacing = 0.sp),
    )
}

@Composable
fun HsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Type, content = content)
}
