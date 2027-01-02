package app.linkpoint.viewer.ui.components

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LayoutPacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM contract tests verifying [resolveAdaptiveSheetSpec] and [resolveAdaptiveDialogSpec]
 * across phone, foldable, mid-tablet (600..839dp), wide-tablet (840..1023dp), and desktop
 * (>= 1024dp) viewports, including viewport scrim clearance, foldable `safePaneWidthDp`
 * clamping, and Press editorial reading measure invariants.
 */
class CreativeStudioOverlayArchetypeContractTest {

    @Test
    fun creativeStudioSheetSplitsAt840dpWithClearanceAcrossTabletsAndDesktop() {
        // Phone (< 600.dp) -> BOTTOM_SHEET single column
        val phone = resolveAdaptiveSheetSpec(412.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO)
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, phone.presentation)
        assertEquals(Dp.Unspecified, phone.maxWidth)
        assertFalse(phone.twoColumn)

        // Mid-tablet (600..839.dp) -> single-column CENTERED_MODAL capped at min(640.dp, 85% viewport)
        val midCases = listOf(
            600.dp to 510.dp,
            720.dp to 612.dp,
            760.dp to 640.dp,
            839.dp to 640.dp,
        )
        for ((viewportWidth, expectedWidth) in midCases) {
            val spec = resolveAdaptiveSheetSpec(viewportWidth, AdaptiveSheetArchetype.CREATIVE_STUDIO)
            assertEquals("Expected CENTERED_MODAL at $viewportWidth", AdaptiveSheetPresentation.CENTERED_MODAL, spec.presentation)
            assertEquals("Expected $expectedWidth maxWidth at $viewportWidth", expectedWidth, spec.maxWidth)
            assertFalse("Expected twoColumn=false below 840dp at $viewportWidth", spec.twoColumn)
            val marginRatio = (viewportWidth.value - spec.maxWidth.value) / viewportWidth.value
            assertTrue(
                "Expected >= 15% total viewport margin at $viewportWidth, got $marginRatio",
                marginRatio >= 0.15f - 0.001f,
            )
        }

        // Wide tablet (840..1023.dp) -> two-column TRAILING_SIDE_SHEET capped at min(840.dp, viewport - 32.dp)
        val wideCases = listOf(
            840.dp to 808.dp,
            872.dp to 840.dp,
            920.dp to 840.dp,
            1023.dp to 840.dp,
        )
        for ((viewportWidth, expectedWidth) in wideCases) {
            val spec = resolveAdaptiveSheetSpec(viewportWidth, AdaptiveSheetArchetype.CREATIVE_STUDIO)
            assertEquals("Expected TRAILING_SIDE_SHEET at $viewportWidth", AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, spec.presentation)
            assertEquals("Expected $expectedWidth maxWidth at $viewportWidth", expectedWidth, spec.maxWidth)
            assertTrue("Expected twoColumn=true at $viewportWidth", spec.twoColumn)
            val leadingClearance = viewportWidth - spec.maxWidth
            assertTrue(
                "Expected >= 32.dp leading viewport clearance at $viewportWidth, got $leadingClearance",
                leadingClearance >= 32.dp,
            )
        }

        // Desktop / large tablet (>= 1024.dp) -> two-column CENTERED_MODAL at 1040.dp
        for (viewportWidth in listOf(1024.dp, 1280.dp)) {
            val spec = resolveAdaptiveSheetSpec(viewportWidth, AdaptiveSheetArchetype.CREATIVE_STUDIO)
            assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, spec.presentation)
            assertEquals(1040.dp, spec.maxWidth)
            assertTrue(spec.twoColumn)
        }
    }

    @Test
    fun creativeStudioSheetPreservesCompactHeightFoldableClampingAndPeerArchetypes() {
        // Compact height (< 480.dp) stays BOTTOM_SHEET single-column across all widths
        for (viewportWidth in listOf(600.dp, 720.dp, 840.dp, 1024.dp)) {
            val compact = resolveAdaptiveSheetSpec(
                windowWidthDp = viewportWidth,
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                windowHeightDp = 412.dp,
            )
            assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, compact.presentation)
            assertEquals(Dp.Unspecified, compact.maxWidth)
            assertFalse(compact.twoColumn)
        }

        // Separating foldable safePaneWidthDp clamps width and disables twoColumn when < 600.dp
        val foldable840 = resolveAdaptiveSheetSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = 410.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, foldable840.presentation)
        assertEquals(410.dp, foldable840.maxWidth)
        assertFalse(foldable840.twoColumn)

        val foldable1024 = resolveAdaptiveSheetSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            safePaneWidthDp = 504.dp,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, foldable1024.presentation)
        assertEquals(504.dp, foldable1024.maxWidth)
        assertFalse(foldable1024.twoColumn)

        // Press reading measure (520.dp) clamps CONTENT_READER at 1024dp without clamping CREATIVE_STUDIO
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(520.dp, pressMeasure)
        assertEquals(
            520.dp,
            resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CONTENT_READER, lookMeasure = pressMeasure).maxWidth,
        )
        assertEquals(
            808.dp,
            resolveAdaptiveSheetSpec(840.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO, lookMeasure = pressMeasure).maxWidth,
        )
        assertEquals(
            1040.dp,
            resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.CREATIVE_STUDIO, lookMeasure = pressMeasure).maxWidth,
        )

        // WORLD_HUD_DRAWER remains 340dp on tablets and 360dp on desktop
        assertEquals(340.dp, resolveAdaptiveSheetSpec(840.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER).maxWidth)
        assertEquals(360.dp, resolveAdaptiveSheetSpec(1024.dp, AdaptiveSheetArchetype.WORLD_HUD_DRAWER).maxWidth)
    }

    @Test
    fun safePaneHeightBelowCompactThresholdFallsBackToBottomSheetAcrossArchetypes() {
        val archetypes = listOf(
            AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
            AdaptiveSheetArchetype.CONTENT_READER,
            AdaptiveSheetArchetype.CREATIVE_STUDIO,
        )
        for (archetype in archetypes) {
            for ((windowWidth, windowHeight) in listOf(600.dp to 720.dp, 720.dp to 840.dp, 1024.dp to 840.dp)) {
                val tabletop = resolveAdaptiveSheetSpec(
                    windowWidthDp = windowWidth,
                    archetype = archetype,
                    windowHeightDp = windowHeight,
                    safePaneWidthDp = windowWidth,
                    safePaneHeightDp = 340.dp,
                )
                assertEquals(
                    "Expected BOTTOM_SHEET for $archetype at ${windowWidth}x$windowHeight with 340dp safe pane",
                    AdaptiveSheetPresentation.BOTTOM_SHEET,
                    tabletop.presentation,
                )
                assertEquals(Dp.Unspecified, tabletop.maxWidth)
                assertFalse(tabletop.twoColumn)
            }
        }

        // Tall safe pane height (>= 480.dp) preserves adaptive presentation and BOOK width clamping
        val tallStudio = resolveAdaptiveSheetSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            windowHeightDp = 960.dp,
            safePaneWidthDp = 410.dp,
            safePaneHeightDp = 480.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tallStudio.presentation)
        assertEquals(410.dp, tallStudio.maxWidth)
        assertFalse(tallStudio.twoColumn)

        // Unspecified or non-positive safePaneHeightDp falls back to windowHeightDp
        val zeroSafeHeight = resolveAdaptiveSheetSpec(
            windowWidthDp = 720.dp,
            archetype = AdaptiveSheetArchetype.CONTENT_READER,
            windowHeightDp = 840.dp,
            safePaneHeightDp = 0.dp,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, zeroSafeHeight.presentation)
        assertEquals(480.dp, zeroSafeHeight.maxWidth)
    }

    @Test
    fun adaptiveDialogSafePaneHeightClampsTabletopToSingleColumnAndPreservesFallbacks() {
        // TABLETOP: safePaneHeightDp < 480.dp disables twoColumn and keeps 460.dp standard max width
        // even on wide unfolded tablet/desktop viewports.
        for ((windowWidth, windowHeight) in listOf(600.dp to 800.dp, 840.dp to 800.dp, 1280.dp to 800.dp)) {
            for (safePaneHeight in listOf(340.dp, 388.dp, 479.dp)) {
                val tabletop = resolveAdaptiveDialogSpec(
                    windowWidthDp = windowWidth,
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    windowHeightDp = windowHeight,
                    safePaneWidthDp = windowWidth,
                    safePaneHeightDp = safePaneHeight,
                )
                assertEquals(
                    "Expected standard maxWidth at ${windowWidth}x$windowHeight with safePaneHeight=$safePaneHeight",
                    ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP,
                    tabletop.maxWidth,
                )
                assertFalse(
                    "Expected twoColumn=false at ${windowWidth}x$windowHeight with safePaneHeight=$safePaneHeight",
                    tabletop.twoColumn,
                )
                assertFalse(tabletop.applyReadingMeasure)
            }
        }

        // Narrow safePaneWidthDp still clamps maxWidth below 460.dp when safePaneHeightDp is also compact.
        val narrowCompact = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 360.dp,
            safePaneHeightDp = 340.dp,
        )
        assertEquals(360.dp, narrowCompact.maxWidth)
        assertFalse(narrowCompact.twoColumn)

        // safePaneHeightDp == 480.dp and > 480.dp preserve tablet/desktop twoColumn studio layout.
        val atThresholdTablet = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 840.dp,
            safePaneHeightDp = 480.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP, atThresholdTablet.maxWidth)
        assertTrue(atThresholdTablet.twoColumn)

        val aboveThresholdDesktop = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 1280.dp,
            safePaneHeightDp = 600.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP, aboveThresholdDesktop.maxWidth)
        assertTrue(aboveThresholdDesktop.twoColumn)

        // BOOK posture (tall safePaneHeightDp >= 480.dp, narrow safePaneWidthDp < 600.dp) preserves width clamping.
        val bookPosture = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
            safePaneWidthDp = 410.dp,
            safePaneHeightDp = 800.dp,
        )
        assertEquals(410.dp, bookPosture.maxWidth)
        assertFalse(bookPosture.twoColumn)

        // Non-positive and Unspecified safePaneHeightDp fall back to windowHeightDp.
        for (fallbackHeight in listOf(Dp.Unspecified, 0.dp, (-16).dp)) {
            val tallWindow = resolveAdaptiveDialogSpec(
                windowWidthDp = 840.dp,
                archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                windowHeightDp = 800.dp,
                safePaneHeightDp = fallbackHeight,
            )
            assertEquals(ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP, tallWindow.maxWidth)
            assertTrue(tallWindow.twoColumn)

            val shortWindow = resolveAdaptiveDialogSpec(
                windowWidthDp = 840.dp,
                archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                windowHeightDp = 400.dp,
                safePaneHeightDp = fallbackHeight,
            )
            assertEquals(ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP, shortWindow.maxWidth)
            assertFalse(shortWindow.twoColumn)
        }

        // Phone viewport remains single-column 460.dp regardless of tall safePaneHeightDp.
        val phone = resolveAdaptiveDialogSpec(
            windowWidthDp = 390.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 844.dp,
            safePaneHeightDp = 844.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STANDARD_MAX_WIDTH_DP, phone.maxWidth)
        assertFalse(phone.twoColumn)
    }

    @Test
    fun pressReadingMeasureRespectsCreativeStudioAndExplicitOptOut() {
        val pressMeasure = LayoutPacks.PRESS.look.measure
        assertEquals(520.dp, pressMeasure)

        // CREATIVE_STUDIO expands to 720.dp on tablet and 860.dp on desktop under Press.
        val tabletStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 800.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 900.dp,
        )
        assertEquals(
            ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = tabletStudio,
                lookMeasure = pressMeasure,
            ),
        )
        assertTrue(tabletStudio.twoColumn)

        val desktopStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 800.dp,
        )
        assertEquals(
            ADAPTIVE_DIALOG_STUDIO_DESKTOP_MAX_WIDTH_DP,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = desktopStudio,
                lookMeasure = pressMeasure,
            ),
        )
        assertTrue(desktopStudio.twoColumn)

        // Explicit maxWidth = 540.dp with applyReadingMeasure = false (e.g. ReportAbuseDialog) is not clamped to 520.dp.
        val standardSpec = resolveAdaptiveDialogSpec(
            windowWidthDp = 1280.dp,
            archetype = AdaptiveDialogArchetype.STANDARD,
            windowHeightDp = 800.dp,
        )
        assertEquals(
            540.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 540.dp,
                applyReadingMeasure = false,
                lookMeasure = pressMeasure,
            ),
        )

        // Default STANDARD dialog with maxWidth = 540.dp still clamps to Press's 520.dp reading measure.
        assertEquals(
            520.dp,
            resolveThemedDialogBaseMaxWidth(
                adaptiveDialogSpec = standardSpec,
                maxWidth = 540.dp,
                applyReadingMeasure = null,
                lookMeasure = pressMeasure,
            ),
        )
    }

    @Test
    fun creativeStudioSheetAlwaysOptsOutOfReadingMeasureWhileOtherArchetypesKeepIt() {
        val pressMeasure = LayoutPacks.PRESS.look.measure
        val viewports = listOf(
            412.dp to 915.dp,
            600.dp to 960.dp,
            800.dp to 1280.dp,
            840.dp to 1280.dp,
            900.dp to 1440.dp,
            1024.dp to 768.dp,
            800.dp to 400.dp,
        )
        for ((width, height) in viewports) {
            val studio = resolveAdaptiveSheetSpec(
                windowWidthDp = width,
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                windowHeightDp = height,
                lookMeasure = pressMeasure,
            )
            assertFalse(
                "Expected CREATIVE_STUDIO applyReadingMeasure=false at ${width}x$height",
                studio.applyReadingMeasure,
            )
            for (other in listOf(
                AdaptiveSheetArchetype.DEFAULT,
                AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                AdaptiveSheetArchetype.CONTENT_READER,
            )) {
                val spec = resolveAdaptiveSheetSpec(
                    windowWidthDp = width,
                    archetype = other,
                    windowHeightDp = height,
                    lookMeasure = pressMeasure,
                )
                assertTrue(
                    "Expected $other applyReadingMeasure=true at ${width}x$height",
                    spec.applyReadingMeasure,
                )
            }
        }

        // Portrait 800x1280 tablet single-column CREATIVE_STUDIO uses full 640.dp without reading measure.
        val portrait800 = resolveAdaptiveSheetSpec(
            windowWidthDp = 800.dp,
            archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
            windowHeightDp = 1280.dp,
            lookMeasure = pressMeasure,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, portrait800.presentation)
        assertEquals(640.dp, portrait800.maxWidth)
        assertFalse(portrait800.twoColumn)
        assertFalse(portrait800.applyReadingMeasure)
    }

    @Test
    fun centeredModalMaxHeightForScalesProportionallyByArchetypeAndFormFactorWithFallback() {
        // Portrait tablets: CREATIVE_STUDIO uses 88% (1126.4dp on 800x1280, 1267.2dp on 900x1440).
        assertEquals(
            1126.4f,
            centeredModalMaxHeightFor(
                windowHeightDp = 1280.dp,
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                windowWidthDp = 800.dp,
            ).value,
            0.01f,
        )
        assertEquals(
            1267.2f,
            centeredModalMaxHeightFor(
                windowHeightDp = 1440.dp,
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                windowWidthDp = 900.dp,
            ).value,
            0.01f,
        )
        // Desktop (>= 1024dp): CREATIVE_STUDIO uses 84% (645.12dp on 1024x768).
        assertEquals(
            645.12f,
            centeredModalMaxHeightFor(
                windowHeightDp = 768.dp,
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                windowWidthDp = 1024.dp,
            ).value,
            0.01f,
        )

        // CONTENT_READER: 90% on tablets, 82% on desktop.
        assertEquals(
            1152.0f,
            centeredModalMaxHeightFor(
                windowHeightDp = 1280.dp,
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                windowWidthDp = 800.dp,
            ).value,
            0.01f,
        )
        assertEquals(
            629.76f,
            centeredModalMaxHeightFor(
                windowHeightDp = 768.dp,
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                windowWidthDp = 1024.dp,
            ).value,
            0.01f,
        )

        // Other centered modals (DEFAULT / WORLD_HUD_DRAWER) use 85%.
        assertEquals(
            1088.0f,
            centeredModalMaxHeightFor(
                windowHeightDp = 1280.dp,
                archetype = AdaptiveSheetArchetype.DEFAULT,
                windowWidthDp = 800.dp,
            ).value,
            0.01f,
        )
        assertEquals(
            652.8f,
            centeredModalMaxHeightFor(windowHeightDp = 768.dp).value,
            0.01f,
        )

        // Non-positive and Unspecified heights preserve 680.dp fallback.
        for (invalidHeight in listOf(0.dp, (-100).dp, Dp.Unspecified)) {
            assertEquals(
                CENTERED_MODAL_FALLBACK_MAX_HEIGHT_DP,
                centeredModalMaxHeightFor(
                    windowHeightDp = invalidHeight,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                    windowWidthDp = 800.dp,
                ),
            )
        }
    }

    @Test
    fun creativeStudioDialogScalesProportionallyWhileStandardDialogKeeps680dpCeiling() {
        val portrait800 = resolveAdaptiveDialogSpec(
            windowWidthDp = 800.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 1280.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STUDIO_TABLET_MAX_WIDTH_DP, portrait800.maxWidth)
        assertEquals(ADAPTIVE_DIALOG_STUDIO_TABLET_HEIGHT_FRACTION, portrait800.heightFraction, 0.001f)
        assertEquals(1126.4f, portrait800.maxHeight.value, 0.01f)
        assertEquals(
            1126.4f,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 1280.dp,
                dialogMaxHeight = portrait800.maxHeight,
                heightFraction = portrait800.heightFraction,
            ).value,
            0.01f,
        )

        val portrait900 = resolveAdaptiveDialogSpec(
            windowWidthDp = 900.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 1440.dp,
        )
        assertEquals(1267.2f, portrait900.maxHeight.value, 0.01f)
        assertEquals(
            1267.2f,
            resolveThemedDialogMaxHeight(
                windowHeightDp = 1440.dp,
                dialogMaxHeight = portrait900.maxHeight,
                heightFraction = portrait900.heightFraction,
            ).value,
            0.01f,
        )

        val landscape1024 = resolveAdaptiveDialogSpec(
            windowWidthDp = 1024.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 768.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STUDIO_DESKTOP_HEIGHT_FRACTION, landscape1024.heightFraction, 0.001f)
        assertEquals(645.12f, landscape1024.maxHeight.value, 0.01f)

        // Foldable safePaneHeightDp scales proportionally against the safe pane height.
        val foldableStudio = resolveAdaptiveDialogSpec(
            windowWidthDp = 840.dp,
            archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
            windowHeightDp = 1280.dp,
            safePaneHeightDp = 500.dp,
        )
        assertEquals(440.0f, foldableStudio.maxHeight.value, 0.01f)

        // STANDARD dialogs retain the 680.dp ceiling and 0.85f height fraction.
        val standardPortrait = resolveAdaptiveDialogSpec(
            windowWidthDp = 800.dp,
            archetype = AdaptiveDialogArchetype.STANDARD,
            windowHeightDp = 1280.dp,
        )
        assertEquals(ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP, standardPortrait.maxHeight)
        assertEquals(ADAPTIVE_DIALOG_STANDARD_HEIGHT_FRACTION, standardPortrait.heightFraction, 0.001f)
        assertTrue(standardPortrait.applyReadingMeasure)

        // Non-positive and Unspecified heights preserve 680.dp fallback for headless tests.
        for (invalidHeight in listOf(0.dp, (-64).dp, Dp.Unspecified)) {
            val fallbackSpec = resolveAdaptiveDialogSpec(
                windowWidthDp = 800.dp,
                archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                windowHeightDp = invalidHeight,
            )
            assertEquals(ADAPTIVE_DIALOG_STANDARD_MAX_HEIGHT_DP, fallbackSpec.maxHeight)
        }
    }
}
