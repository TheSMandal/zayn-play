package app.netlify.zaynplay.ui.home

import androidx.compose.ui.graphics.Color

/**
 * (TEST BUILD ONLY — Liquid Glass themes, owner preview
 * zayn-play-futuristic-theme-preview v6: 5 Dark + 5 Dim Light.)
 * Replaces the old Dark/Light pair in this test tree: the stored
 * `theme` setting is "glass1".."glass10" (legacy "dark" -> 1,
 * "light" -> 6). MainActivity sets [currentId] from the stored
 * pref before onCreate; every module palette/brush derives from
 * [current]. Dim Light themes apply MODE_NIGHT_NO, Dark themes
 * MODE_NIGHT_YES (ThemePrefs), so isSystemInDarkTheme() still
 * matches the chosen family.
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
)

private fun c(hex: Long) = Color(hex)

val GLASS_THEMES: List<GlassTheme> = listOf(
    // ---- Dark 1-5 ----
    GlassTheme("glass1", "Crystal Clear", true,
        c(0xFF16233C), c(0xFF05070D), c(0xFF0E1A2E),
        c(0xFF24344F), c(0xFF101B2E), c(0xFF1A2942),
        c(0xFF1E2C46), c(0xFF0C1526),
        c(0xFFBAE6FD), c(0xFF38BDF8),
        c(0xFFF2F8FF), c(0xFFB9CBE0), c(0xFF7186A0),
        Color.White.copy(alpha = 0.16f), c(0xFF06202F)),
    GlassTheme("glass2", "Aurora Frost", true,
        c(0xFF0C2B20), c(0xFF04100C), c(0xFF0A241B),
        c(0xFF173D2E), c(0xFF0A2018), c(0xFF123327),
        c(0xFF14382A), c(0xFF081B13),
        c(0xFFA7F3D0), c(0xFF2DD4BF),
        c(0xFFF0FFF8), c(0xFFB2D8C6), c(0xFF6E9482),
        Color.White.copy(alpha = 0.16f), c(0xFF04241A)),
    GlassTheme("glass3", "Midnight Onyx", true,
        c(0xFF1B1B1F), c(0xFF060607), c(0xFF111114),
        c(0xFF2E2E34), c(0xFF19191D), c(0xFF232329),
        c(0xFF26262C), c(0xFF151518),
        c(0xFFFFFFFF), c(0xFFA9A9B3),
        c(0xFFFFFFFF), c(0xFFC9C9CF), c(0xFF6E6E76),
        Color.White.copy(alpha = 0.14f), c(0xFF0A0A0B)),
    GlassTheme("glass4", "Ocean Aqua", true,
        c(0xFF07344A), c(0xFF02141D), c(0xFF06304A),
        c(0xFF0E4258), c(0xFF062A3E), c(0xFF0A384E),
        c(0xFF0C3A50), c(0xFF04222F),
        c(0xFFA5F3FC), c(0xFF0EA5E9),
        c(0xFFF0FBFF), c(0xFFA9CFE0), c(0xFF6390A6),
        Color.White.copy(alpha = 0.16f), c(0xFF03222F)),
    GlassTheme("glass5", "Sunset Peach", true,
        c(0xFF33181C), c(0xFF140709), c(0xFF2E1610),
        c(0xFF452227), c(0xFF241114), c(0xFF3A1C1B),
        c(0xFF3D2024), c(0xFF1E0E11),
        c(0xFFFED7AA), c(0xFFFB923C),
        c(0xFFFFF6EF), c(0xFFE0C2B2), c(0xFFA07A6E),
        Color.White.copy(alpha = 0.16f), c(0xFF2F1503)),
    // ---- Dim Light 6-10 (soft grey glass, dark ink) ----
    GlassTheme("glass6", "Dim Lavender", false,
        c(0xFFF1EEFA), c(0xFFDCD6F0), c(0xFFE9E4F7),
        c(0xFFFFFFFF), c(0xFFE6E0F5), c(0xFFF4F1FC),
        c(0xFFFFFFFF), c(0xFFE0D9F2),
        c(0xFF8B7CF6), c(0xFF6D5DF0),
        c(0xFF211C38), c(0xFF57506E), c(0xFF948DB0),
        c(0xFF211C38).copy(alpha = 0.14f), c(0xFFFFFFFF)),
    GlassTheme("glass7", "Dim Mint", false,
        c(0xFFEDF7F0), c(0xFFD5EBDD), c(0xFFE4F2E9),
        c(0xFFFFFFFF), c(0xFFDFF0E5), c(0xFFF2FAF4),
        c(0xFFFFFFFF), c(0xFFD8EDDF),
        c(0xFF35B57F), c(0xFF1E8F62),
        c(0xFF122A1E), c(0xFF476354), c(0xFF84A491),
        c(0xFF122A1E).copy(alpha = 0.14f), c(0xFFFFFFFF)),
    GlassTheme("glass8", "Dim Rose", false,
        c(0xFFFAEFF2), c(0xFFF0DCE2), c(0xFFF6E6EB),
        c(0xFFFFFFFF), c(0xFFF5E2E8), c(0xFFFCF3F5),
        c(0xFFFFFFFF), c(0xFFF2DCE3),
        c(0xFFE87A97), c(0xFFD64F74),
        c(0xFF33161F), c(0xFF6E4753), c(0xFFAC8590),
        c(0xFF33161F).copy(alpha = 0.14f), c(0xFFFFFFFF)),
    GlassTheme("glass9", "Dim Pearl", false,
        c(0xFFF4F5F8), c(0xFFE1E4EA), c(0xFFEBEDF2),
        c(0xFFFFFFFF), c(0xFFE8EAF0), c(0xFFF7F8FA),
        c(0xFFFFFFFF), c(0xFFE3E6ED),
        c(0xFF66788F), c(0xFF42536A),
        c(0xFF161B24), c(0xFF4C5666), c(0xFF8B94A4),
        c(0xFF161B24).copy(alpha = 0.14f), c(0xFFFFFFFF)),
    GlassTheme("glass10", "Dim Peach", false,
        c(0xFFFBF2E8), c(0xFFF3E2D0), c(0xFFF8EBDC),
        c(0xFFFFFFFF), c(0xFFF6E7D6), c(0xFFFDF6ED),
        c(0xFFFFFFFF), c(0xFFF4E3D0),
        c(0xFFF09A52), c(0xFFE07B39),
        c(0xFF33200F), c(0xFF6E5540), c(0xFFAC927C),
        c(0xFF33200F).copy(alpha = 0.14f), c(0xFFFFFFFF)),
)

object GlassThemes {
    /** Set by MainActivity from the stored pref before onCreate. */
    var currentId: String = "glass1"

    val current: GlassTheme
        get() = GLASS_THEMES.firstOrNull { it.id == currentId } ?: GLASS_THEMES[0]

    /** Legacy migration: "dark"/unset -> 1, "light" -> 6. */
    fun idForPref(pref: String?): String = when {
        pref == "light" -> "glass6"
        GLASS_THEMES.any { it.id == pref } -> pref!!
        else -> "glass1"
    }

    fun isDimPref(pref: String?): Boolean =
        GLASS_THEMES.firstOrNull { it.id == idForPref(pref) }?.dark == false

    /** Fixed-dark overlays (player popups, long-press sheet) stay
     *  dark even in a Dim Light theme: fall back to theme 3. */
    fun effective(forceDark: Boolean): GlassTheme =
        if (forceDark && !current.dark) GLASS_THEMES[2] else current
}
