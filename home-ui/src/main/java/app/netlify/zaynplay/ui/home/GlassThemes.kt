package app.netlify.zaynplay.ui.home

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/**
 * (TEST BUILD ONLY — Liquid Glass, owner preview
 * zayn-play-futuristic-theme-preview v6: 5 Dark + 5 Dim Light.)
 * Tokens are the preview's EXACT values: accent/accent2 and the
 * wallpaper linear endpoints per theme; ink #FFFFFF dark /
 * #141824 dim, sub rgba(235,235,245,.66) / rgba(20,24,36,.68),
 * onink #101014 / #FFFFFF. bg1/bg2 = wallpaper top/bottom,
 * bg3 = dominant radial-glow colour. card/chip are the glass
 * material itself: translucent white (preview .g gradient
 * .30/.10/.18 dark, .50/.24/.37 dim — see LiquidGlass.kt, which
 * draws the full specular material; these alphas are the
 * mid-stops for plain colour call sites).
 */
data class GlassTheme(
    val id: String,
    val name: String,
    val dark: Boolean,
    val bg1: Color, val bg2: Color, val bg3: Color,
    val card1: Color, val card2: Color, val card3: Color,
    val chip1: Color, val chip2: Color,
    val accent1: Color, val accent2: Color,
    val ink: Color, val muted: Color, val faint: Color,
    val line: Color, val onAccent: Color,
) {
    /** Text/icon on an ink-filled surface (preview --onink). */
    val onInk: Color get() = if (dark) Color(0xFF101014) else Color.White
}

private fun c(hex: Long) = Color(hex)

val GLASS_THEMES: List<GlassTheme> = listOf(
    // ---- Dark 1-5 ----
    GlassTheme("glass1", "Crystal Clear", true,
        c(0xFF0D1626), c(0xFF070B14), c(0xFF2B4A7A),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f),
        c(0xFF64D2FF), c(0xFF0A84FF),
        c(0xFFFFFFFFFF), c(0xFFA8A8B8), c(0xFF8E8EA8),
        Color.White.copy(alpha = 0.28f), c(0xFF101014)),
    GlassTheme("glass2", "Aurora Frost", true,
        c(0xFF07131C), c(0xFF050A12), c(0xFF14532D),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f),
        c(0xFF30D158), c(0xFF64D2FF),
        c(0xFFFFFFFFFF), c(0xFFA8A8B8), c(0xFF8E8EA8),
        Color.White.copy(alpha = 0.28f), c(0xFF101014)),
    GlassTheme("glass3", "Midnight Onyx", true,
        c(0xFF141311), c(0xFF080807), c(0xFF4A3A1E),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f),
        c(0xFFE8C476), c(0xFFB8862F),
        c(0xFFFFFFFFFF), c(0xFFA8A8B8), c(0xFF8E8EA8),
        Color.White.copy(alpha = 0.28f), c(0xFF101014)),
    GlassTheme("glass4", "Ocean Aqua", true,
        c(0xFF06202E), c(0xFF041018), c(0xFF0A4A5E),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f),
        c(0xFF40C8E0), c(0xFF0A84FF),
        c(0xFFFFFFFFFF), c(0xFFA8A8B8), c(0xFF8E8EA8),
        Color.White.copy(alpha = 0.28f), c(0xFF101014)),
    GlassTheme("glass5", "Sunset Peach", true,
        c(0xFF1E0F16), c(0xFF100810), c(0xFF5E2434),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.14f),
        Color.White.copy(alpha = 0.2f), Color.White.copy(alpha = 0.08f),
        c(0xFFFF9F0A), c(0xFFFF375F),
        c(0xFFFFFFFFFF), c(0xFFA8A8B8), c(0xFF8E8EA8),
        Color.White.copy(alpha = 0.28f), c(0xFF101014)),
    // ---- Dim Light 6-10 ----
    GlassTheme("glass6", "Dim Lavender", false,
        c(0xFFD3CDE4), c(0xFFACA4C6), c(0xFFA78BFA),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.32f),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f),
        c(0xFF7D2AE8), c(0xFFA03DF0),
        c(0xFF141824), c(0xFF4A5064), c(0xFF7A8094),
        Color.White.copy(alpha = 0.65f), c(0xFFFFFFFF)),
    GlassTheme("glass7", "Dim Mint", false,
        c(0xFFC9DBD1), c(0xFFA2BCAE), c(0xFF5ED6A4),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.32f),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f),
        c(0xFF0A7A42), c(0xFF087F8C),
        c(0xFF141824), c(0xFF4A5064), c(0xFF7A8094),
        Color.White.copy(alpha = 0.65f), c(0xFFFFFFFF)),
    GlassTheme("glass8", "Dim Rose", false,
        c(0xFFE0CCD4), c(0xFFC0A5B4), c(0xFFFF8AA3),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.32f),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f),
        c(0xFFD81B4C), c(0xFF7D2AE8),
        c(0xFF141824), c(0xFF4A5064), c(0xFF7A8094),
        Color.White.copy(alpha = 0.65f), c(0xFFFFFFFF)),
    GlassTheme("glass9", "Dim Pearl", false,
        c(0xFFD2D8E6), c(0xFFAEB7CA), c(0xFF64BEFF),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.32f),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f),
        c(0xFF0066D6), c(0xFF5E5CE6),
        c(0xFF141824), c(0xFF4A5064), c(0xFF7A8094),
        Color.White.copy(alpha = 0.65f), c(0xFFFFFFFF)),
    GlassTheme("glass10", "Dim Peach", false,
        c(0xFFE3D0C0), c(0xFFC4A892), c(0xFFFFB266),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f), Color.White.copy(alpha = 0.32f),
        Color.White.copy(alpha = 0.42f), Color.White.copy(alpha = 0.22f),
        c(0xFFC93400), c(0xFFD81B4C),
        c(0xFF141824), c(0xFF4A5064), c(0xFF7A8094),
        Color.White.copy(alpha = 0.65f), c(0xFFFFFFFF)),
)

object GlassThemes {
    // (TEST instant themes) Snapshot-backed so a theme pick
    // recomposes every screen at once — no activity recreate.
    var currentId: String by mutableStateOf("glass1")
    val current: GlassTheme
        get() = GLASS_THEMES.firstOrNull { it.id == currentId } ?: GLASS_THEMES[0]
    fun idForPref(pref: String?): String = when {
        pref == "light" -> "glass6"
        GLASS_THEMES.any { it.id == pref } -> pref!!
        else -> "glass1"
    }
    fun isDimPref(pref: String?): Boolean =
        GLASS_THEMES.firstOrNull { it.id == idForPref(pref) }?.dark == false
    fun effective(forceDark: Boolean): GlassTheme =
        if (forceDark && !current.dark) GLASS_THEMES[2] else current
}
