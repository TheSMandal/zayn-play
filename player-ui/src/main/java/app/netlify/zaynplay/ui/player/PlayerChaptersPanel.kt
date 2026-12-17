package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynTiles

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * (Phase 5B native Player) Chapters panel, ported from Nuvio's
 * PlayerChaptersPanel.kt. Until a chapter feed exists, chapters are
 * empty and the Chapters action never appears (see ZaynPlayerScreen.kt).
 */
@Composable
internal fun PlayerChaptersPanel(
    chapters: List<PlayerChapter>,
    currentPositionMs: Long,
    onSelect: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    PlayerSidePanel(
        onDismiss = onDismiss,
        headerGlyph = ZaynGlyph.LIST, headerColors = ZaynTiles.backup,
        header = { PanelHeaderText(PlayerStrings.panelChapters(chapters.size)) },
    ) {
        if (chapters.isEmpty()) {
            Text(
                text = PlayerStrings.NO_CHAPTERS,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
            )
            return@PlayerSidePanel
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            itemsIndexed(chapters, key = { index, _ -> index }) { index, chapter ->
                val isCurrent = PlayerChapters.indexAt(chapters, currentPositionMs) == index
                PlayerPanelRow(
                    title = chapter.title ?: PlayerStrings.chapterNumber(index + 1),
                    subtitle = formatPlaybackTime(chapter.startMs),
                    selected = isCurrent,
                    glyph = ZaynGlyph.LIST, tileColors = ZaynTiles.backup,
                    onClick = { onSelect(index) },
                )
                PlayerPanelDivider()
            }
        }
    }
}
