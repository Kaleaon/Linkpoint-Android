package app.linkpoint.viewer.ui.components

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.PersistentSidePaneMode
import app.linkpoint.viewer.ui.SplitCockpitMode
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.isDetailSplitDestination
import app.linkpoint.viewer.ui.resolveNonWorldSplitMode
import app.linkpoint.viewer.ui.shouldCyclePersistentPaneOnKeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Static guardrail and pure-logic contract tests for responsive layout primitives:
 * 1. Rejects any Compose modifier chain in `viewer/ui/` that places `fillMaxSize(...)` or
 *    `fillMaxWidth(...)` directly before `widthIn(max = ...)`, which turns the width cap into a
 *    no-op on wide screens.
 * 2. Verifies [effectiveResponsiveMaxWidth], [resolveAdaptiveSheetSpec], [resolveNonWorldSplitMode],
 *    [PersistentSidePaneMode], [NavDestination.isDetailSplitDestination], and
 *    [shouldCyclePersistentPaneOnKeyEvent].
 */
class ResponsiveModifierOrderContractTest {

    private fun resolveUiDir(): File {
        val candidates = listOf(
            File("src/main/kotlin/app/linkpoint/viewer/ui"),
            File("app/src/main/kotlin/app/linkpoint/viewer/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate viewer/ui directory from ${File(".").absolutePath}")
    }

    @Test
    fun noInvertedFillMaxBeforeWidthInRemainsInUiSources() {
        val uiDir = resolveUiDir()
        val invertedChainRegex = Regex(
            pattern = """\b(?:fillMaxSize|fillMaxWidth)\s*\([^)]*\)\s*\.\s*widthIn\s*\(\s*[^)]*\bmax\s*=""",
            options = setOf(RegexOption.MULTILINE),
        )
        val violations = mutableListOf<String>()

        uiDir.walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .sortedBy { it.path }
            .forEach { file ->
                val content = Files.readString(file.toPath())
                invertedChainRegex.findAll(content).forEach { match ->
                    val line = content.substring(0, match.range.first).count { it == '\n' } + 1
                    val relPath = uiDir.toPath().relativize(file.toPath()).toString().replace('\\', '/')
                    val snippet = match.value.replace(Regex("""\s+"""), " ")
                    violations += "$relPath:$line: $snippet"
                }
            }

        assertTrue(
            "Found inverted fillMaxSize()/fillMaxWidth() before widthIn(max = ...) in viewer/ui/ " +
                "(place widthIn(max = ...) before fillMaxWidth()/fillMaxSize() or use ResponsiveScreenContainer):\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun effectiveResponsiveMaxWidthHonorsSmallerOfCapAndLookMeasure() {
        assertEquals(520.dp, effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = 520.dp))
        assertEquals(480.dp, effectiveResponsiveMaxWidth(maxWidth = 480.dp, lookMeasure = 520.dp))
        assertEquals(520.dp, effectiveResponsiveMaxWidth(maxWidth = Dp.Unspecified, lookMeasure = 520.dp))
        assertEquals(760.dp, effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = null))
        assertEquals(Dp.Unspecified, effectiveResponsiveMaxWidth(maxWidth = Dp.Unspecified, lookMeasure = null))
    }

    @Test
    fun adaptiveSheetBreakpointsMatchReaderAndStudioSpecs() {
        // Phone (< 600.dp)
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CONTENT_READER).presentation,
        )
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO).presentation,
        )

        // Tablet (600..1023.dp)
        val tabletReader = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.CONTENT_READER)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletReader.presentation)
        assertEquals(480.dp, tabletReader.maxWidth)
        assertFalse(tabletReader.twoColumn)

        val tabletStudio = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletStudio.presentation)
        assertEquals(720.dp, tabletStudio.maxWidth)
        assertTrue(tabletStudio.twoColumn)

        // Desktop (>= 1024.dp)
        val desktopReader = resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CONTENT_READER)
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, desktopReader.presentation)
        assertEquals(560.dp, desktopReader.maxWidth)

        val desktopStudio = resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, desktopStudio.presentation)
        assertEquals(860.dp, desktopStudio.maxWidth)
        assertTrue(desktopStudio.twoColumn)

        // Default archetype preserves bottom sheet at all sizes
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(1280.dp, AdaptiveSheetArchetype.DEFAULT).presentation,
        )
    }

    @Test
    fun nonWorldSplitModeAndDetailDestinationsAndCtrlKGuards() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(350, 0, 370, 800),
            isSeparating = true,
        )
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(412f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(720f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(840f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.BOOK, resolveNonWorldSplitMode(720f, bookPosture))

        // Detail destinations
        val expectedDetail = setOf(
            NavDestination.CHAT,
            NavDestination.INVENTORY,
            NavDestination.RADAR,
            NavDestination.OUTFITS,
            NavDestination.OBJECTS,
            NavDestination.PARCEL,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
        )
        for (dest in NavDestination.entries) {
            assertEquals(dest in expectedDetail, dest.isDetailSplitDestination())
        }

        // Mode cycling
        assertEquals(PersistentSidePaneMode.RADAR, PersistentSidePaneMode.BOTH.next())
        assertEquals(PersistentSidePaneMode.MAP, PersistentSidePaneMode.RADAR.next())
        assertEquals(PersistentSidePaneMode.BOTH, PersistentSidePaneMode.MAP.next())

        // Ctrl+K guards
        assertTrue(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = true,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                textInputFocused = false,
                hasOpenModal = true,
                isPersistentRadarMapVisible = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
            ),
        )
    }
}
