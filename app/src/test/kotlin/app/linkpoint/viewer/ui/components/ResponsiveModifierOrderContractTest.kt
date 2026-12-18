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

/**
 * Pure-logic contract tests for responsive layout primitives:
 * verifies [effectiveResponsiveMaxWidth], [resolveAdaptiveSheetSpec], [resolveNonWorldSplitMode],
 * [PersistentSidePaneMode], [NavDestination.isDetailSplitDestination], and
 * [shouldCyclePersistentPaneOnKeyEvent].
 *
 * The static modifier-order check (`fillMaxSize`/`fillMaxWidth` before `widthIn(max = ...)`)
 * is enforced in CI preflight by `tools/ci/check_kotlin_source_invariants.py`.
 */
class ResponsiveModifierOrderContractTest {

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
