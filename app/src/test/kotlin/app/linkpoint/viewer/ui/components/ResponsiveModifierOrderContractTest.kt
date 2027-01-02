package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChamferMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.OfflineHubTab
import app.linkpoint.viewer.ui.OfflineHubWidthMode
import app.linkpoint.viewer.ui.PersistentSidePaneMode
import app.linkpoint.viewer.ui.SplitCockpitMode
import app.linkpoint.viewer.ui.WindowPostureState
import app.linkpoint.viewer.ui.allowedSidePaneModesFor
import app.linkpoint.viewer.ui.complementaryDefaultSidePaneModeFor
import app.linkpoint.viewer.ui.formatHeadingReadout
import app.linkpoint.viewer.ui.isDetailSplitDestination
import app.linkpoint.viewer.ui.isSwitchableSecondaryPaneVisible
import app.linkpoint.viewer.ui.nextAllowedSidePaneMode
import app.linkpoint.viewer.ui.resolveEffectiveSidePaneMode
import app.linkpoint.viewer.ui.resolveNonWorldSplitMode
import app.linkpoint.viewer.ui.resolvePlacesPanelWidthPolicy
import app.linkpoint.viewer.ui.shouldCyclePersistentPaneOnKeyEvent
import app.linkpoint.viewer.ui.shouldStackPersistentBothHorizontally
import app.linkpoint.viewer.ui.widthMode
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
    fun effectiveResponsiveMaxWidthBypassesLookMeasureWhenOptedOut() {
        assertEquals(
            520.dp,
            effectiveResponsiveMaxWidth(maxWidth = 1100.dp, lookMeasure = 520.dp, respectLookMeasure = true),
        )
        assertEquals(
            760.dp,
            effectiveResponsiveMaxWidth(maxWidth = 760.dp, lookMeasure = 520.dp, respectLookMeasure = false),
        )
        assertEquals(
            840.dp,
            effectiveResponsiveMaxWidth(maxWidth = 840.dp, lookMeasure = 520.dp, respectLookMeasure = false),
        )
        assertEquals(
            1100.dp,
            effectiveResponsiveMaxWidth(maxWidth = 1100.dp, lookMeasure = 520.dp, respectLookMeasure = false),
        )
        assertEquals(
            1120.dp,
            effectiveResponsiveMaxWidth(maxWidth = 1120.dp, lookMeasure = 520.dp, respectLookMeasure = false),
        )
        assertEquals(
            1160.dp,
            effectiveResponsiveMaxWidth(maxWidth = 1160.dp, lookMeasure = 520.dp, respectLookMeasure = false),
        )
        assertEquals(
            1200.dp,
            effectiveResponsiveMaxWidth(maxWidth = 1200.dp, lookMeasure = 520.dp, respectLookMeasure = false),
        )
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(maxWidth = Dp.Unspecified, lookMeasure = 520.dp, respectLookMeasure = false),
        )
    }

    @Test
    fun panelContentWidthPolicyResolvesReadingWideGridAndFullWorkspaceUnderPress() {
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(520.dp, pressMeasure)

        // READING honors Press 520.dp measure and falls back to 760.dp when lookMeasure is null.
        assertEquals(
            520.dp,
            effectiveResponsiveMaxWidth(
                maxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.READING,
            ),
        )
        assertEquals(
            760.dp,
            effectiveResponsiveMaxWidth(
                maxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
                lookMeasure = null,
                widthPolicy = PanelContentWidthPolicy.READING,
            ),
        )

        // WIDE_GRID bypasses Press 520.dp measure while preserving explicit container maxWidth caps.
        assertEquals(
            720.dp,
            effectiveResponsiveMaxWidth(
                maxWidth = 720.dp,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
            ),
        )
        assertEquals(
            760.dp,
            effectiveResponsiveMaxWidth(
                maxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
            ),
        )
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(
                maxWidth = Dp.Unspecified,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
            ),
        )

        // FULL_WORKSPACE bypasses both Press 520.dp measure and the default 760.dp screen cap.
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(
                maxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
            ),
        )
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(
                maxWidth = DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH,
                lookMeasure = null,
                widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
            ),
        )

        // ThemedToolPanel reading-measure resolution honors both applyReadingMeasure and widthPolicy.
        assertEquals(520.dp, resolvePanelReadingMeasure(lookMeasure = pressMeasure))
        assertEquals(
            null,
            resolvePanelReadingMeasure(lookMeasure = pressMeasure, applyReadingMeasure = false),
        )
        assertEquals(
            null,
            resolvePanelReadingMeasure(lookMeasure = pressMeasure, widthPolicy = PanelContentWidthPolicy.WIDE_GRID),
        )
        assertEquals(
            null,
            resolvePanelReadingMeasure(lookMeasure = pressMeasure, widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE),
        )
    }

    @Test
    fun responsiveScreenContainerPolicyDefaultsResolveWideGridToUnspecified() {
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH, PanelContentWidthPolicy.READING.defaultMaxWidth)
        assertEquals(Dp.Unspecified, PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth)
        assertEquals(Dp.Unspecified, PanelContentWidthPolicy.FULL_WORKSPACE.defaultMaxWidth)

        assertEquals(
            520.dp,
            effectiveResponsiveMaxWidth(
                maxWidth = PanelContentWidthPolicy.READING.defaultMaxWidth,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.READING,
            ),
        )
        assertEquals(
            760.dp,
            effectiveResponsiveMaxWidth(
                maxWidth = PanelContentWidthPolicy.READING.defaultMaxWidth,
                lookMeasure = null,
                widthPolicy = PanelContentWidthPolicy.READING,
            ),
        )
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(
                maxWidth = PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
            ),
        )
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(
                maxWidth = PanelContentWidthPolicy.WIDE_GRID.defaultMaxWidth,
                lookMeasure = null,
                widthPolicy = PanelContentWidthPolicy.WIDE_GRID,
            ),
        )
        assertEquals(
            Dp.Unspecified,
            effectiveResponsiveMaxWidth(
                maxWidth = PanelContentWidthPolicy.FULL_WORKSPACE.defaultMaxWidth,
                lookMeasure = pressMeasure,
                widthPolicy = PanelContentWidthPolicy.FULL_WORKSPACE,
            ),
        )
    }

    @Test
    fun placesPanelWidthPolicyAppliesFullWorkspaceAndWideGridOnlyOnWideViewports() {
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolvePlacesPanelWidthPolicy(windowWidthDp = 1024.dp, isFullWidth = true, isTileViewActive = false),
        )
        assertEquals(
            PanelContentWidthPolicy.FULL_WORKSPACE,
            resolvePlacesPanelWidthPolicy(windowWidthDp = 1024.dp, isFullWidth = true, isTileViewActive = true),
        )
        assertEquals(
            PanelContentWidthPolicy.WIDE_GRID,
            resolvePlacesPanelWidthPolicy(windowWidthDp = 600.dp, isFullWidth = false, isTileViewActive = true),
        )
        assertEquals(
            PanelContentWidthPolicy.WIDE_GRID,
            resolvePlacesPanelWidthPolicy(windowWidthDp = 1024.dp, isFullWidth = false, isTileViewActive = true),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolvePlacesPanelWidthPolicy(windowWidthDp = 599.dp, isFullWidth = false, isTileViewActive = true),
        )
        assertEquals(
            PanelContentWidthPolicy.READING,
            resolvePlacesPanelWidthPolicy(windowWidthDp = 1024.dp, isFullWidth = false, isTileViewActive = false),
        )
    }

    @Test
    fun offlineHubTabWidthPolicyAssignsWorkspaceGridAndReadingModes() {
        assertEquals(OfflineHubWidthMode.FULL_WORKSPACE, OfflineHubTab.BUILD_STUDIO.widthMode())
        assertEquals(Dp.Unspecified, OfflineHubTab.BUILD_STUDIO.widthMode().maxWidth)
        assertFalse(OfflineHubTab.BUILD_STUDIO.widthMode().respectLookMeasure)

        assertEquals(OfflineHubWidthMode.WIDE_GRID, OfflineHubTab.OUTFITS.widthMode())
        assertEquals(Dp.Unspecified, OfflineHubTab.OUTFITS.widthMode().maxWidth)
        assertFalse(OfflineHubTab.OUTFITS.widthMode().respectLookMeasure)

        val readingTabs = listOf(
            OfflineHubTab.CHAT_LOGS,
            OfflineHubTab.LANDMARKS,
            OfflineHubTab.INVENTORY,
            OfflineHubTab.JOURNAL,
            OfflineHubTab.OUTBOX,
        )
        for (tab in readingTabs) {
            assertEquals("Expected READING width mode for $tab", OfflineHubWidthMode.READING, tab.widthMode())
            assertEquals(DEFAULT_RESPONSIVE_SCREEN_MAX_WIDTH, tab.widthMode().maxWidth)
            assertTrue("Expected respectLookMeasure=true for $tab", tab.widthMode().respectLookMeasure)
        }
    }

    @Test
    fun adaptiveSheetBreakpointsMatchReaderAndStudioSpecs() {
        // Phone (< 600.dp)
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER).presentation,
        )
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CONTENT_READER).presentation,
        )
        assertEquals(
            AdaptiveSheetPresentation.BOTTOM_SHEET,
            resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO).presentation,
        )

        // Tablet (600..1023.dp)
        val tabletMinWorldHud = resolveAdaptiveSheetSpec(600.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletMinWorldHud.presentation)
        assertEquals(340.dp, tabletMinWorldHud.maxWidth)
        assertFalse(tabletMinWorldHud.twoColumn)

        val tabletWorldHud = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletWorldHud.presentation)
        assertEquals(340.dp, tabletWorldHud.maxWidth)
        assertFalse(tabletWorldHud.twoColumn)

        val tabletReader = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.CONTENT_READER)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tabletReader.presentation)
        assertEquals(480.dp, tabletReader.maxWidth)
        assertFalse(tabletReader.twoColumn)

        val tabletMinStudio = resolveAdaptiveSheetSpec(600.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, tabletMinStudio.presentation)
        assertEquals(510.dp, tabletMinStudio.maxWidth)
        assertFalse(tabletMinStudio.twoColumn)

        val tabletStudio = resolveAdaptiveSheetSpec(720.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, tabletStudio.presentation)
        assertEquals(612.dp, tabletStudio.maxWidth)
        assertFalse(tabletStudio.twoColumn)

        val wideTabletStudio = resolveAdaptiveSheetSpec(840.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, wideTabletStudio.presentation)
        assertEquals(630.dp, wideTabletStudio.maxWidth)
        assertTrue(wideTabletStudio.twoColumn)

        val wideTabletStudioCapped = resolveAdaptiveSheetSpec(960.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, wideTabletStudioCapped.presentation)
        assertEquals(680.dp, wideTabletStudioCapped.maxWidth)
        assertTrue(wideTabletStudioCapped.twoColumn)

        // Desktop (>= 1024.dp): WORLD_HUD_DRAWER stays a 360dp trailing side drawer
        val desktopWorldHud = resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER)
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, desktopWorldHud.presentation)
        assertEquals(360.dp, desktopWorldHud.maxWidth)
        assertFalse(desktopWorldHud.twoColumn)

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

        // Landscape phones (height < 480.dp) stay in single-column BOTTOM_SHEET even when wide.
        for ((width, height) in listOf(640.dp to 360.dp, 800.dp to 360.dp, 915.dp to 412.dp)) {
            val landscapeReader = resolveAdaptiveSheetSpec(width, AdaptiveSheetArchetype.CONTENT_READER, height)
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, landscapeReader.presentation)
            assertFalse(landscapeReader.twoColumn)

            val landscapeStudio = resolveAdaptiveSheetSpec(width, AdaptiveSheetArchetype.CREATIVE_STUDIO, height)
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, landscapeStudio.presentation)
            assertFalse(landscapeStudio.twoColumn)
        }

        // Height == 480.dp preserves tablet/desktop adaptive presentation.
        assertEquals(
            AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
            resolveAdaptiveSheetSpec(600.dp, AdaptiveSheetArchetype.CONTENT_READER, 480.dp).presentation,
        )
        assertEquals(
            AdaptiveSheetPresentation.CENTERED_MODAL,
            resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO, 480.dp).presentation,
        )

        // Press reading measure (520.dp) clamps desktop CONTENT_READER from 560.dp to 520.dp
        // without changing tablet 480.dp, WORLD_HUD_DRAWER, CREATIVE_STUDIO, or foldable clamping.
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(520.dp, pressMeasure)
        val pressDesktopReader = resolveAdaptiveSheetSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, pressDesktopReader.presentation)
        assertEquals(520.dp, pressDesktopReader.maxWidth)
        assertFalse(pressDesktopReader.twoColumn)

        val pressTabletReader = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, pressTabletReader.presentation)
        assertEquals(480.dp, pressTabletReader.maxWidth)

        val pressDesktopStudio = resolveAdaptiveSheetSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            lookMeasure = pressMeasure,
        )
        assertEquals(860.dp, pressDesktopStudio.maxWidth)
        assertTrue(pressDesktopStudio.twoColumn)

        val pressDesktopWorldHud = resolveAdaptiveSheetSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, pressDesktopWorldHud.presentation)
        assertEquals(360.dp, pressDesktopWorldHud.maxWidth)

        val pressFoldableReader = resolveAdaptiveSheetSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            safePaneWidthDp = 380.dp,
            lookMeasure = pressMeasure,
        )
        assertEquals(380.dp, pressFoldableReader.maxWidth)

        // Tabletop safePaneHeightDp (< 480.dp) forces full-width BOTTOM_SHEET across all adaptive
        // archetypes even when full windowHeightDp is tall (720dp / 840dp).
        for (archetype in listOf(
            AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            AdaptiveSheetArchetype.CONTENT_READER,
            AdaptiveSheetArchetype.CREATIVE_STUDIO,
        )) {
            val tabletopSpec = resolveAdaptiveSheetSpec(
                windowWidthDp = 720.dp,
                archetype = archetype,
                windowHeightDp = 840.dp,
                safePaneWidthDp = 720.dp,
                safePaneHeightDp = 360.dp,
            )
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, tabletopSpec.presentation)
            assertEquals(Dp.Unspecified, tabletopSpec.maxWidth)
            assertFalse(tabletopSpec.twoColumn)
        }

        // safePaneHeightDp == 480.dp preserves adaptive tablet/desktop presentations.
        val tallSafePaneReader = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            windowHeightDp = 960.dp,
            safePaneWidthDp = 720.dp,
            safePaneHeightDp = 480.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tallSafePaneReader.presentation)
        assertEquals(480.dp, tallSafePaneReader.maxWidth)
    }

    @Test
    fun adaptiveDialogBreakpointsMatchStandardAndStudioSpecs() {
        // STANDARD stays 460.dp with applyReadingMeasure = true across phone, portrait tablet,
        // landscape tablet, and compact height viewports.
        for ((width, height) in listOf(
            390.dp to 844.dp,
            840.dp to 1280.dp,
            1280.dp to 800.dp,
            840.dp to 400.dp,
        )) {
            val standard = resolveAdaptiveDialogSpec(
                windowWidthDp = width,
                archetype = AdaptiveDialogArchetype.STANDARD,
                windowHeightDp = height,
            )
            assertEquals(460.dp, standard.maxWidth)
            assertEquals(680.dp, standard.maxHeight)
            assertTrue(standard.applyReadingMeasure)
            assertFalse(standard.twoColumn)
        }

        // CREATIVE_STUDIO: phone (< 600.dp) -> 460.dp, portrait tablet (600..1023.dp) -> 720.dp,
        // landscape tablet / desktop (>= 1024.dp) -> 860.dp, always applyReadingMeasure = false.
        val phoneStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 390.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 844.dp,
        )
        assertEquals(460.dp, phoneStudio.maxWidth)
        assertEquals(742.72f, phoneStudio.maxHeight.value, 0.01f)
        assertFalse(phoneStudio.applyReadingMeasure)
        assertFalse(phoneStudio.twoColumn)

        val tabletEdgeBelow = resolveAdaptiveDialogSpec(
            windowWidthDp = 599.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )
        assertEquals(460.dp, tabletEdgeBelow.maxWidth)
        assertFalse(tabletEdgeBelow.twoColumn)

        val tabletMinStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 600.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )
        assertEquals(720.dp, tabletMinStudio.maxWidth)
        assertFalse(tabletMinStudio.applyReadingMeasure)
        assertTrue(tabletMinStudio.twoColumn)

        val portraitTabletStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 1280.dp,
        )
        assertEquals(720.dp, portraitTabletStudio.maxWidth)
        assertEquals(1126.4f, portraitTabletStudio.maxHeight.value, 0.01f)
        assertFalse(portraitTabletStudio.applyReadingMeasure)
        assertTrue(portraitTabletStudio.twoColumn)

        val desktopEdgeBelow = resolveAdaptiveDialogSpec(
            windowWidthDp = 1023.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )
        assertEquals(720.dp, desktopEdgeBelow.maxWidth)
        assertTrue(desktopEdgeBelow.twoColumn)

        val desktopMinStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 768.dp,
        )
        assertEquals(860.dp, desktopMinStudio.maxWidth)
        assertFalse(desktopMinStudio.applyReadingMeasure)
        assertTrue(desktopMinStudio.twoColumn)

        val landscapeTabletStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )
        assertEquals(860.dp, landscapeTabletStudio.maxWidth)
        assertEquals(672.0f, landscapeTabletStudio.maxHeight.value, 0.01f)
        assertFalse(landscapeTabletStudio.applyReadingMeasure)
        assertTrue(landscapeTabletStudio.twoColumn)

        // Compact height (< 480.dp) keeps narrow 460.dp studio dialog width and disables two-column mode.
        val compactHeightStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 400.dp,
        )
        assertEquals(460.dp, compactHeightStudio.maxWidth)
        assertFalse(compactHeightStudio.applyReadingMeasure)
        assertFalse(compactHeightStudio.twoColumn)

        // Separating foldable safePaneWidthDp clamps both STANDARD and CREATIVE_STUDIO widths and
        // disables twoColumn when the safe pane is narrower than 600.dp.
        val foldableStandard = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.STANDARD,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 352.dp,
        )
        assertEquals(352.dp, foldableStandard.maxWidth)
        assertTrue(foldableStandard.applyReadingMeasure)
        assertFalse(foldableStandard.twoColumn)

        val foldableStudioBook = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 504.dp,
        )
        assertEquals(504.dp, foldableStudioBook.maxWidth)
        assertFalse(foldableStudioBook.applyReadingMeasure)
        assertFalse(foldableStudioBook.twoColumn)

        val foldableStudioEdgeBelow = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 599.dp,
        )
        assertEquals(599.dp, foldableStudioEdgeBelow.maxWidth)
        assertFalse(foldableStudioEdgeBelow.twoColumn)

        val foldableStudioEdgeAt = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 600.dp,
        )
        assertEquals(600.dp, foldableStudioEdgeAt.maxWidth)
        assertTrue(foldableStudioEdgeAt.twoColumn)

        val foldableStudioWidePane = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 840.dp,
        )
        assertEquals(720.dp, foldableStudioWidePane.maxWidth)
        assertTrue(foldableStudioWidePane.twoColumn)

        // Separating foldable TABLETOP safePaneHeightDp < 480.dp disables twoColumn and clamps
        // CREATIVE_STUDIO width to 460.dp even when unfolded windowWidthDp >= 840.dp and
        // windowHeightDp == 800.dp.
        val foldableStudioTabletopBelow = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 840.dp,
            safePaneHeightDp = 479.dp,
        )
        assertEquals(460.dp, foldableStudioTabletopBelow.maxWidth)
        assertFalse(foldableStudioTabletopBelow.applyReadingMeasure)
        assertFalse(foldableStudioTabletopBelow.twoColumn)

        val foldableStudioTabletopAt = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 840.dp,
            safePaneHeightDp = 480.dp,
        )
        assertEquals(720.dp, foldableStudioTabletopAt.maxWidth)
        assertTrue(foldableStudioTabletopAt.twoColumn)

        val foldableStudioTabletopZeroFallback = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneHeightDp = 0.dp,
        )
        assertEquals(860.dp, foldableStudioTabletopZeroFallback.maxWidth)
        assertTrue(foldableStudioTabletopZeroFallback.twoColumn)
    }

    @Test
    fun resolveThemedDialogMaxWidthPreservesPhoneMarginAndFullTabletWidthBudget() {
        // 360dp phone keeps 92% width margin (331.2dp) instead of overflowing to 460dp.
        val phoneStandard = resolveThemedDialogMaxWidth(
            windowWidthDp = 360.dp,
            dialogMaxWidth = 460.dp,
            widthFraction = 0.92f,
        )
        assertEquals(331.2f, phoneStandard.value, 0.01f)

        // 840dp and 1280dp tablets render STANDARD at full 460dp without 8% shrinkage.
        assertEquals(
            460.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = 840.dp,
                dialogMaxWidth = 460.dp,
                widthFraction = 0.92f,
            ),
        )
        assertEquals(
            460.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = 1280.dp,
                dialogMaxWidth = 460.dp,
                widthFraction = 0.92f,
            ),
        )

        // CREATIVE_STUDIO: 600dp keeps 92% margin (552dp), 840dp uses full 720dp, 1280dp uses full 860dp.
        val smallTabletStudio = resolveThemedDialogMaxWidth(
            windowWidthDp = 600.dp,
            dialogMaxWidth = 720.dp,
            widthFraction = 0.92f,
        )
        assertEquals(552.0f, smallTabletStudio.value, 0.01f)
        assertEquals(
            720.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = 840.dp,
                dialogMaxWidth = 720.dp,
                widthFraction = 0.92f,
            ),
        )
        assertEquals(
            860.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = 1280.dp,
                dialogMaxWidth = 860.dp,
                widthFraction = 0.92f,
            ),
        )

        // Custom wide editor (LslScriptEditorDialog: maxWidth = 920dp, widthFraction = 0.96f) uses full 920dp on 1280dp.
        assertEquals(
            920.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = 1280.dp,
                dialogMaxWidth = 920.dp,
                widthFraction = 0.96f,
            ),
        )

        // Separating foldable safePaneWidthDp is used as available width instead of full windowWidthDp.
        val foldableNarrowPane = resolveThemedDialogMaxWidth(
            windowWidthDp = 840.dp,
            dialogMaxWidth = 352.dp,
            widthFraction = 0.92f,
            safePaneWidthDp = 352.dp,
        )
        assertEquals(323.84f, foldableNarrowPane.value, 0.01f)

        val foldableBookPane = resolveThemedDialogMaxWidth(
            windowWidthDp = 1280.dp,
            dialogMaxWidth = 504.dp,
            widthFraction = 0.92f,
            safePaneWidthDp = 504.dp,
        )
        assertEquals(463.68f, foldableBookPane.value, 0.01f)

        assertEquals(
            720.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = 1280.dp,
                dialogMaxWidth = 720.dp,
                widthFraction = 0.92f,
                safePaneWidthDp = 840.dp,
            ),
        )

        // Unspecified dialogMaxWidth falls back to fractional available width; invalid available width keeps dialogMaxWidth.
        val unspecifiedCap = resolveThemedDialogMaxWidth(
            windowWidthDp = 1000.dp,
            dialogMaxWidth = Dp.Unspecified,
            widthFraction = 0.92f,
        )
        assertEquals(920.0f, unspecifiedCap.value, 0.01f)
        assertEquals(
            460.dp,
            resolveThemedDialogMaxWidth(
                windowWidthDp = Dp.Unspecified,
                dialogMaxWidth = 460.dp,
                widthFraction = 0.92f,
            ),
        )
    }

    @Test
    fun resolveThemedDialogMaxHeightClampsLandscapeTabletsAndFoldablePanesWhilePreservingTallCeiling() {
        // 1024x768 landscape tablet: clamps both default 680.dp and ViewportColorLoupeDialog 760.dp to 652.8.dp (85%).
        val tablet768Default = resolveThemedDialogMaxHeight(
            windowHeightDp = 768.dp,
            dialogMaxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
        )
        assertEquals(652.8f, tablet768Default.value, 0.01f)
        val tablet768Loupe = resolveThemedDialogMaxHeight(
            windowHeightDp = 768.dp,
            dialogMaxHeight = 760.dp,
        )
        assertEquals(652.8f, tablet768Loupe.value, 0.01f)

        // 1280x720 landscape tablet -> 612.dp; 1024x600 compact landscape tablet -> 510.dp.
        val tablet720 = resolveThemedDialogMaxHeight(
            windowHeightDp = 720.dp,
            dialogMaxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
        )
        assertEquals(612.0f, tablet720.value, 0.01f)
        val tablet600 = resolveThemedDialogMaxHeight(
            windowHeightDp = 600.dp,
            dialogMaxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
        )
        assertEquals(510.0f, tablet600.value, 0.01f)

        // Tall 840x1280 portrait tablet preserves nominal 680.dp and explicit 760.dp ceilings.
        assertEquals(
            680.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 1280.dp,
                dialogMaxHeight = ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP,
            ),
        )
        assertEquals(
            760.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 1280.dp,
                dialogMaxHeight = 760.dp,
            ),
        )

        // Separating foldable safePaneHeightDp = 420.dp clamps to 357.dp (85%) instead of 420.dp.
        val foldableTabletop = resolveThemedDialogMaxHeight(
            windowHeightDp = 880.dp,
            dialogMaxHeight = 420.dp,
            safePaneHeightDp = 420.dp,
        )
        assertEquals(357.0f, foldableTabletop.value, 0.01f)

        // Unspecified dialogMaxHeight falls back to fractional available height; invalid available height keeps dialogMaxHeight.
        val unspecifiedCap = resolveThemedDialogMaxHeight(
            windowHeightDp = 768.dp,
            dialogMaxHeight = Dp.Unspecified,
        )
        assertEquals(652.8f, unspecifiedCap.value, 0.01f)
        assertEquals(
            680.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = Dp.Unspecified,
                dialogMaxHeight = 680.dp,
            ),
        )
        assertEquals(
            680.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 0.dp,
                dialogMaxHeight = 680.dp,
            ),
        )
        assertEquals(
            680.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = (-100).dp,
                dialogMaxHeight = 680.dp,
            ),
        )
        // Out-of-range heightFraction is coerced to 0f..1f.
        assertEquals(
            680.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 768.dp,
                dialogMaxHeight = 680.dp,
                heightFraction = 1.5f,
            ),
        )
        assertEquals(
            0.dp,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 768.dp,
                dialogMaxHeight = 680.dp,
                heightFraction = -0.2f,
            ),
        )
    }

    @Test
    fun resolveThemedDialogBaseMaxWidthClampsStandardDialogsAndRespectsOptOuts() {
        val pressMeasure = 520.dp
        val standardSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.STANDARD,
            windowHeightDp = 800.dp,
        )
        val tabletStudioSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 1280.dp,
        )
        val desktopStudioSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )

        // STANDARD with explicit maxWidth > 520.dp and default applyReadingMeasure = null clamps to Press 520.dp.
        assertEquals(
            520.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 540.dp,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )
        assertEquals(
            520.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 560.dp,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )

        // Non-editorial layout packs (lookMeasure == null) preserve explicit maxWidth unchanged.
        assertEquals(
            540.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 540.dp,
                applyReadingMeasure = null,
                lookMeasure = null,
            ),
        )

        // Explicit applyReadingMeasure = false preserves wide STANDARD dialog maxWidth under Press.
        assertEquals(
            640.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 640.dp,
                applyReadingMeasure = false,
                lookMeasure = pressMeasure,
            ),
        )
        assertEquals(
            720.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 720.dp,
                applyReadingMeasure = false,
                lookMeasure = pressMeasure,
            ),
        )

        // CREATIVE_STUDIO preserves wide breakpoint and explicit widths by default under Press.
        assertEquals(
            720.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = tabletStudioSpec,
                maxWidth = null,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )
        assertEquals(
            860.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = desktopStudioSpec,
                maxWidth = null,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )
        assertEquals(
            640.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = desktopStudioSpec,
                maxWidth = 640.dp,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )

        // Explicit applyReadingMeasure = true clamps even CREATIVE_STUDIO when lookMeasure is set.
        assertEquals(
            520.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = desktopStudioSpec,
                maxWidth = null,
                applyReadingMeasure = true,
                lookMeasure = pressMeasure,
            ),
        )

        // Unspecified maxWidth stays Dp.Unspecified regardless of reading measure.
        assertEquals(
            Dp.Unspecified,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = Dp.Unspecified,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )
    }

    @Test
    fun adaptiveSheetScrimColorLeavesWorldHudDrawerTransparentAndKeepsOtherScrimsDimmed() {
        val baseScrim = Color.Black
        assertEquals(
            Color.Transparent,
            adaptiveSheetScrimColorFor(AdaptiveSheetArchetype.WORLD_HUD_DRAWER, baseScrim),
        )
        assertEquals(
            baseScrim.copy(alpha = 0.55f),
            adaptiveSheetScrimColorFor(AdaptiveSheetArchetype.CONTENT_READER, baseScrim),
        )
        assertEquals(
            baseScrim.copy(alpha = 0.55f),
            adaptiveSheetScrimColorFor(AdaptiveSheetArchetype.CREATIVE_STUDIO, baseScrim),
        )
        assertEquals(
            baseScrim.copy(alpha = 0.55f),
            adaptiveSheetScrimColorFor(AdaptiveSheetArchetype.DEFAULT, baseScrim),
        )
    }

    @Test
    fun resolveTabletModalBoundsPreservesPhoneAndCompactHeightAndClampsTabletsAndFoldables() {
        val phone = resolveTabletModalBounds(
            windowWidthDp = 412.dp,
            windowHeightDp = 891.dp,
            tabletMaxWidthDp = 680.dp,
            desktopMaxWidthDp = 760.dp,
            tabletMaxHeightDp = 680.dp,
            phoneMaxHeightDp = 760.dp,
        )
        assertFalse(phone.isBoundedTabletModal)
        assertEquals(Dp.Unspecified, phone.maxWidth)
        assertEquals(760.dp, phone.maxHeight)

        val landscapePhone = resolveTabletModalBounds(
            windowWidthDp = 915.dp,
            windowHeightDp = 412.dp,
            tabletMaxWidthDp = 680.dp,
            desktopMaxWidthDp = 760.dp,
            tabletMaxHeightDp = 680.dp,
            phoneMaxHeightDp = Dp.Unspecified,
        )
        assertFalse(landscapePhone.isBoundedTabletModal)
        assertEquals(Dp.Unspecified, landscapePhone.maxWidth)
        assertEquals(Dp.Unspecified, landscapePhone.maxHeight)

        val tablet = resolveTabletModalBounds(
            windowWidthDp = 768.dp,
            windowHeightDp = 1024.dp,
            tabletMaxWidthDp = 680.dp,
            desktopMaxWidthDp = 760.dp,
            tabletMaxHeightDp = 680.dp,
        )
        assertTrue(tablet.isBoundedTabletModal)
        assertEquals(680.dp, tablet.maxWidth)
        assertEquals(680.dp, tablet.maxHeight)

        val desktop = resolveTabletModalBounds(
            windowWidthDp = 1280.dp,
            windowHeightDp = 800.dp,
            tabletMaxWidthDp = 680.dp,
            desktopMaxWidthDp = 760.dp,
            tabletMaxHeightDp = 680.dp,
        )
        assertTrue(desktop.isBoundedTabletModal)
        assertEquals(760.dp, desktop.maxWidth)
        assertEquals(680.dp, desktop.maxHeight)

        val foldable = resolveTabletModalBounds(
            windowWidthDp = 1024.dp,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 420.dp,
            safePaneHeightDp = 500.dp,
            tabletMaxWidthDp = 680.dp,
            desktopMaxWidthDp = 760.dp,
            tabletMaxHeightDp = 680.dp,
        )
        assertTrue(foldable.isBoundedTabletModal)
        assertEquals(420.dp, foldable.maxWidth)
        assertEquals(500.dp, foldable.maxHeight)
    }

    @Test
    fun adaptiveSheetShapeForMatchesEveryLayoutPackAndPresentation() {
        val density = Density(1f)
        val probeSize = Size(400f, 600f)
        val dialogShape = RoundedCornerShape(18.dp)

        assertEquals(21, LayoutPacks.ALL.size)
        for (pack in LayoutPacks.ALL) {
            assertEquals(
                "${pack.key} BOTTOM_SHEET must reuse sheetTopShapeFor(pack)",
                sheetTopShapeFor(pack),
                adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.BOTTOM_SHEET, dialogShape),
            )
            assertEquals(
                "${pack.key} CENTERED_MODAL must reuse dialogShape",
                dialogShape,
                adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.CENTERED_MODAL, dialogShape),
            )

            val sideShape = adaptiveSheetShapeFor(
                pack,
                AdaptiveSheetPresentation.TRAILING_SIDE_SHEET,
                dialogShape,
            )
            val isSharp = pack.look.card == CardStyle.FLAT ||
                ((pack.look.card == CardStyle.BOX || pack.look.card == CardStyle.CRT) && pack.cornerSmall == 0.dp) ||
                ((pack.look.card == CardStyle.RULE || pack.look.card == CardStyle.QUIET) && pack.cornerMedium == 0.dp) ||
                (pack.look.card == CardStyle.BEVEL && LookResolver.isSharpBevel(pack)) ||
                (
                    pack.look.card !in setOf(
                        CardStyle.CAP,
                        CardStyle.CHAMFER,
                        CardStyle.BOX,
                        CardStyle.CRT,
                        CardStyle.RULE,
                        CardStyle.QUIET,
                        CardStyle.BEVEL,
                    ) && pack.isSharpCorners
                    )

            if (isSharp) {
                assertEquals(
                    "${pack.key} sharp TRAILING_SIDE_SHEET must use RectangleShape",
                    RectangleShape,
                    sideShape,
                )
            } else {
                if (pack.look.card == CardStyle.CHAMFER) {
                    assertTrue("${pack.key} TRAILING_SIDE_SHEET must use CutCornerShape", sideShape is CutCornerShape)
                } else {
                    assertTrue("${pack.key} TRAILING_SIDE_SHEET must use RoundedCornerShape", sideShape is RoundedCornerShape)
                }
                val cornerShape = sideShape as CornerBasedShape
                assertEquals(
                    "${pack.key} TRAILING_SIDE_SHEET topEnd must be 0.dp",
                    0f,
                    cornerShape.topEnd.toPx(probeSize, density),
                    0.01f,
                )
                assertEquals(
                    "${pack.key} TRAILING_SIDE_SHEET bottomEnd must be 0.dp",
                    0f,
                    cornerShape.bottomEnd.toPx(probeSize, density),
                    0.01f,
                )
                assertTrue(
                    "${pack.key} TRAILING_SIDE_SHEET topStart must be >= 0.dp",
                    cornerShape.topStart.toPx(probeSize, density) >= 0f,
                )
                assertTrue(
                    "${pack.key} TRAILING_SIDE_SHEET bottomStart must be >= 0.dp",
                    cornerShape.bottomStart.toPx(probeSize, density) >= 0f,
                )
                when {
                    pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> {
                        assertEquals(
                            "${pack.key} TRAILING_SIDE_SHEET topStart must be 0.dp",
                            0f,
                            cornerShape.topStart.toPx(probeSize, density),
                            0.01f,
                        )
                        assertEquals(
                            "${pack.key} TRAILING_SIDE_SHEET bottomStart must be 8.dp",
                            8f,
                            cornerShape.bottomStart.toPx(probeSize, density),
                            0.01f,
                        )
                    }

                    pack.look.card == CardStyle.CAP || pack.look.card == CardStyle.CHAMFER -> {
                        assertTrue(
                            "${pack.key} TRAILING_SIDE_SHEET leading corners must be > 0.dp",
                            cornerShape.topStart.toPx(probeSize, density) > 0f &&
                                cornerShape.bottomStart.toPx(probeSize, density) > 0f,
                        )
                    }
                }
            }
        }
        // Press resolves 3.dp micro-radii for both top and leading-edge sheet shapes.
        val pressTop = sheetTopShapeFor(LayoutPacks.PRESS) as RoundedCornerShape
        assertEquals(3f, pressTop.topStart.toPx(probeSize, density), 0.01f)
        assertEquals(3f, pressTop.topEnd.toPx(probeSize, density), 0.01f)
        assertEquals(0f, pressTop.bottomStart.toPx(probeSize, density), 0.01f)
        assertEquals(0f, pressTop.bottomEnd.toPx(probeSize, density), 0.01f)
        val pressLeading = sheetLeadingEdgeShapeFor(LayoutPacks.PRESS) as RoundedCornerShape
        assertEquals(3f, pressLeading.topStart.toPx(probeSize, density), 0.01f)
        assertEquals(0f, pressLeading.topEnd.toPx(probeSize, density), 0.01f)
        assertEquals(3f, pressLeading.bottomStart.toPx(probeSize, density), 0.01f)
        assertEquals(0f, pressLeading.bottomEnd.toPx(probeSize, density), 0.01f)
    }

    @Test
    fun nonWorldSplitModeAndDetailDestinationsAndCtrlKGuards() {
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(350, 0, 370, 800),
            isSeparating = true,
        )
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(0, 440, 720, 460),
            isSeparating = true,
        )
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(412f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(599.9f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(600f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(673f, WindowPostureState.FLAT, 841f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(720f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(800f, WindowPostureState.FLAT, 800f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(840f, WindowPostureState.FLAT))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(600f, WindowPostureState.FLAT, 479f))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(844f, WindowPostureState.FLAT, 384f))
        assertEquals(SplitCockpitMode.NONE, resolveNonWorldSplitMode(915f, WindowPostureState.FLAT, 412f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(840f, WindowPostureState.FLAT, 480f))
        assertEquals(SplitCockpitMode.WIDE_HORIZONTAL, resolveNonWorldSplitMode(1024f, WindowPostureState.FLAT, 768f))
        assertEquals(SplitCockpitMode.BOOK, resolveNonWorldSplitMode(720f, bookPosture))
        assertEquals(SplitCockpitMode.BOOK, resolveNonWorldSplitMode(600f, bookPosture, 412f))
        assertEquals(SplitCockpitMode.TABLETOP, resolveNonWorldSplitMode(412f, tabletopPosture))
        assertEquals(SplitCockpitMode.TABLETOP, resolveNonWorldSplitMode(600f, tabletopPosture, 412f))
        assertEquals(SplitCockpitMode.TABLETOP, resolveNonWorldSplitMode(720f, tabletopPosture))
        assertEquals(SplitCockpitMode.TABLETOP, resolveNonWorldSplitMode(960f, tabletopPosture))

        // Detail destinations (MAP routes directly through PersistentRadarMapPane; RADAR uses NonWorldDetailSidePane)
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

        // Ctrl+Shift+K guards
        assertTrue(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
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
                isShiftPressed = false,
                isAltPressed = false,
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
                isShiftPressed = false,
                isAltPressed = true,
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
                isShiftPressed = true,
                isAltPressed = true,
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
                isShiftPressed = true,
                isAltPressed = false,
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
                isShiftPressed = true,
                isAltPressed = false,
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
                isShiftPressed = true,
                isAltPressed = false,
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
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = false,
            ),
        )

        // Cmd+Shift+K guards (Meta modifier) and combined-modifier rejections
        assertTrue(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = true,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = true,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = false,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = true,
                hasOpenModal = false,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = true,
                isPersistentRadarMapVisible = true,
                isMetaPressed = true,
            ),
        )
        assertFalse(
            shouldCyclePersistentPaneOnKeyEvent(
                key = Key.K,
                type = KeyEventType.KeyDown,
                isCtrlPressed = false,
                isShiftPressed = true,
                isAltPressed = false,
                textInputFocused = false,
                hasOpenModal = false,
                isPersistentRadarMapVisible = false,
                isMetaPressed = true,
            ),
        )

        // All 12 non-world destinations expose the switchable secondary pane for Ctrl+Shift+K when visible
        val nonWorldDestinations = NavDestination.entries.filter { it != NavDestination.WORLD }
        assertEquals(12, nonWorldDestinations.size)
        val wide1024Class = app.linkpoint.viewer.ui.classifyLinkpointWindowClass(
            widthDp = 1024f,
            heightDp = 768f,
            posture = WindowPostureState.FLAT,
        )
        val landscape920Class = app.linkpoint.viewer.ui.classifyLinkpointWindowClass(
            widthDp = 920f,
            heightDp = 600f,
            posture = WindowPostureState.FLAT,
        )
        val tabletop600Class = app.linkpoint.viewer.ui.classifyLinkpointWindowClass(
            widthDp = 600f,
            heightDp = 800f,
            posture = tabletopPosture,
        )
        val phone412Class = app.linkpoint.viewer.ui.classifyLinkpointWindowClass(
            widthDp = 412f,
            heightDp = 891f,
            posture = WindowPostureState.FLAT,
        )
        for (dest in nonWorldDestinations) {
            val visibleInWide = isSwitchableSecondaryPaneVisible(
                destination = dest,
                windowClass = wide1024Class,
                containerWidthDp = 864f,
                sidePaneVisible = true,
            )
            assertTrue("Expected $dest to enable Ctrl+Shift+K in 1024x768 tablet with 864dp post-rail width", visibleInWide)
            assertTrue(
                shouldCyclePersistentPaneOnKeyEvent(
                    key = Key.K,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = true,
                    isAltPressed = false,
                    textInputFocused = false,
                    hasOpenModal = false,
                    isPersistentRadarMapVisible = visibleInWide,
                ),
            )
            assertTrue(
                "Expected $dest to enable Ctrl+Shift+K on 920x600 landscape tablet with 760dp post-rail width",
                isSwitchableSecondaryPaneVisible(
                    destination = dest,
                    windowClass = landscape920Class,
                    containerWidthDp = 760f,
                    sidePaneVisible = true,
                ),
            )
            assertFalse(
                "Expected $dest to disable Ctrl+Shift+K when post-rail width falls below 600dp",
                isSwitchableSecondaryPaneVisible(
                    destination = dest,
                    windowClass = landscape920Class,
                    containerWidthDp = 599f,
                    sidePaneVisible = true,
                ),
            )
            assertTrue(
                "Expected $dest to enable Ctrl+Shift+K in tabletop split",
                isSwitchableSecondaryPaneVisible(
                    destination = dest,
                    windowClass = tabletop600Class,
                    containerWidthDp = 600f,
                    sidePaneVisible = true,
                ),
            )
            assertFalse(
                "Expected $dest to disable Ctrl+Shift+K when side pane is collapsed",
                isSwitchableSecondaryPaneVisible(
                    destination = dest,
                    windowClass = wide1024Class,
                    containerWidthDp = 864f,
                    sidePaneVisible = false,
                ),
            )
        }
        assertFalse(
            isSwitchableSecondaryPaneVisible(
                destination = NavDestination.WORLD,
                windowClass = wide1024Class,
                containerWidthDp = 864f,
                sidePaneVisible = true,
            ),
        )
        assertFalse(
            isSwitchableSecondaryPaneVisible(
                destination = NavDestination.CHAT,
                windowClass = phone412Class,
                containerWidthDp = 412f,
                sidePaneVisible = true,
            ),
        )
    }

    @Test
    fun persistentBothHorizontalStackingAndComplementaryDefaults() {
        // 600x800dp tabletop bottom pane below mode bar (~600x329dp) stacks horizontally
        assertTrue(shouldStackPersistentBothHorizontally(availableWidthDp = 600f, availableHeightDp = 329f))
        assertTrue(shouldStackPersistentBothHorizontally(availableWidthDp = 520f, availableHeightDp = 329f))
        // Below 520dp width or square/portrait panes keep vertical stacking
        assertFalse(shouldStackPersistentBothHorizontally(availableWidthDp = 519.9f, availableHeightDp = 329f))
        assertFalse(shouldStackPersistentBothHorizontally(availableWidthDp = 520f, availableHeightDp = 520f))
        assertFalse(shouldStackPersistentBothHorizontally(availableWidthDp = 429f, availableHeightDp = 707f))
        assertFalse(shouldStackPersistentBothHorizontally(availableWidthDp = 302f, availableHeightDp = 839f))

        // Complementary defaults on RADAR and MAP
        assertEquals(PersistentSidePaneMode.MAP, complementaryDefaultSidePaneModeFor(NavDestination.RADAR))
        assertEquals(PersistentSidePaneMode.RADAR, complementaryDefaultSidePaneModeFor(NavDestination.MAP))
        for (dest in NavDestination.entries) {
            if (dest != NavDestination.RADAR && dest != NavDestination.MAP) {
                assertEquals(null, complementaryDefaultSidePaneModeFor(dest))
            }
        }

        // Allowed modes filter out duplicate primary screens on RADAR and MAP
        assertEquals(listOf(PersistentSidePaneMode.MAP), allowedSidePaneModesFor(NavDestination.RADAR))
        assertEquals(listOf(PersistentSidePaneMode.RADAR), allowedSidePaneModesFor(NavDestination.MAP))
        assertEquals(
            listOf(PersistentSidePaneMode.BOTH, PersistentSidePaneMode.RADAR, PersistentSidePaneMode.MAP),
            allowedSidePaneModesFor(NavDestination.FRIENDS),
        )
        assertEquals(PersistentSidePaneMode.MAP, nextAllowedSidePaneMode(NavDestination.RADAR, PersistentSidePaneMode.MAP))
        assertEquals(PersistentSidePaneMode.RADAR, nextAllowedSidePaneMode(NavDestination.MAP, PersistentSidePaneMode.RADAR))
        assertEquals(PersistentSidePaneMode.RADAR, nextAllowedSidePaneMode(NavDestination.FRIENDS, PersistentSidePaneMode.BOTH))

        // Effective mode applies complementary default and never duplicates RADAR or MAP
        assertEquals(
            PersistentSidePaneMode.MAP,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.RADAR,
                paneMode = PersistentSidePaneMode.BOTH,
                hasExplicitModeForDestination = false,
            ),
        )
        assertEquals(
            PersistentSidePaneMode.MAP,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.RADAR,
                paneMode = PersistentSidePaneMode.BOTH,
                hasExplicitModeForDestination = true,
            ),
        )
        assertEquals(
            PersistentSidePaneMode.RADAR,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.MAP,
                paneMode = PersistentSidePaneMode.BOTH,
                hasExplicitModeForDestination = false,
            ),
        )
        assertEquals(
            PersistentSidePaneMode.RADAR,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.MAP,
                paneMode = PersistentSidePaneMode.MAP,
                hasExplicitModeForDestination = true,
            ),
        )
        assertEquals(
            PersistentSidePaneMode.BOTH,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.CHAT,
                paneMode = PersistentSidePaneMode.BOTH,
                hasExplicitModeForDestination = false,
            ),
        )

        // North-up heading formatting from Second Life bodyYawRadians (0 = East, PI/2 = North)
        assertEquals("90° East", formatHeadingReadout(0f, "East"))
        assertEquals("0° North", formatHeadingReadout((Math.PI / 2.0).toFloat(), "North"))
        assertEquals("270° West", formatHeadingReadout(Math.PI.toFloat(), "West"))
        assertEquals("180° South", formatHeadingReadout((-Math.PI / 2.0).toFloat(), "South"))
        assertEquals("—", formatHeadingReadout(Float.NaN, "North"))
    }

    @Test
    fun compactSidePaneAllowedModesDetailDestinationsAndHeadingContract() {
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
        assertTrue(NavDestination.RADAR.isDetailSplitDestination())
        assertFalse(NavDestination.MAP.isDetailSplitDestination())

        assertEquals(listOf(PersistentSidePaneMode.MAP), allowedSidePaneModesFor(NavDestination.RADAR))
        assertEquals(listOf(PersistentSidePaneMode.RADAR), allowedSidePaneModesFor(NavDestination.MAP))
        assertEquals(
            listOf(PersistentSidePaneMode.BOTH, PersistentSidePaneMode.RADAR, PersistentSidePaneMode.MAP),
            allowedSidePaneModesFor(NavDestination.FRIENDS),
        )
        assertEquals(
            PersistentSidePaneMode.MAP,
            nextAllowedSidePaneMode(NavDestination.RADAR, PersistentSidePaneMode.BOTH),
        )
        assertEquals(
            PersistentSidePaneMode.RADAR,
            nextAllowedSidePaneMode(NavDestination.MAP, PersistentSidePaneMode.MAP),
        )
        assertEquals(
            PersistentSidePaneMode.RADAR,
            nextAllowedSidePaneMode(NavDestination.FRIENDS, PersistentSidePaneMode.BOTH),
        )
        assertEquals(
            PersistentSidePaneMode.MAP,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.RADAR,
                paneMode = PersistentSidePaneMode.BOTH,
                hasExplicitModeForDestination = true,
            ),
        )
        assertEquals(
            PersistentSidePaneMode.RADAR,
            resolveEffectiveSidePaneMode(
                destination = NavDestination.MAP,
                paneMode = PersistentSidePaneMode.MAP,
                hasExplicitModeForDestination = true,
            ),
        )
        assertEquals("90° East", formatHeadingReadout(0f, "East"))
        assertEquals("0° North", formatHeadingReadout((Math.PI / 2.0).toFloat(), "North"))
        assertEquals("270° West", formatHeadingReadout(Math.PI.toFloat(), "West"))
        assertEquals("180° South", formatHeadingReadout((-Math.PI / 2.0).toFloat(), "South"))
        assertEquals("—", formatHeadingReadout(Float.NaN, "North"))
    }
}
