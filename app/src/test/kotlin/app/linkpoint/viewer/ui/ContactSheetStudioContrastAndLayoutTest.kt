package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.StudioBackdropMode
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.theme.CanonicalPalettes
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import android.graphics.Color as AndroidColor

@RunWith(RobolectricTestRunner::class)
class ContactSheetStudioContrastAndLayoutTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun emptySlotTextMeetsWcagContrastAcrossAll64PalettesAndStudioBackdrops() {
        assertEquals(64, CanonicalPalettes.ALL.size)
        val layout = LayoutPacks.DEFAULT

        for (highContrast in listOf(false, true)) {
            val expectedFloor = ColorContrast.textFloor(highContrast)
            for (palette in CanonicalPalettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                for (backdrop in StudioBackdropMode.entries) {
                    val backdropColor = resolveContactSheetBackdropColor(backdrop, cs)
                    val textColor = resolveContactSheetEmptySlotTextColor(
                        backdropColor = backdropColor,
                        colorScheme = cs,
                        highContrast = highContrast,
                    )
                    val ratio = ColorContrast.contrastRatio(textColor, backdropColor)
                    assertTrue(
                        "[${palette.key}][$backdrop][hc=$highContrast] Empty-slot text contrast " +
                            "$ratio must be >= $expectedFloor",
                        ratio >= expectedFloor - 0.01,
                    )
                    if (backdrop == StudioBackdropMode.CHROMA_GREEN) {
                        val luminance = ColorContrast.relativeLuminance(textColor)
                        assertTrue(
                            "[${palette.key}][CHROMA_GREEN][hc=$highContrast] Expected dark foreground " +
                                "on bright chroma green, got luminance=$luminance",
                            luminance < 0.2,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun tileBordersRetakeAccentAndSelectedChipBorderMeetWcagChromeContrastAcrossAll64Palettes() {
        assertEquals(64, CanonicalPalettes.ALL.size)
        val layout = LayoutPacks.DEFAULT

        for (highContrast in listOf(false, true)) {
            val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in CanonicalPalettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, highContrast = highContrast)
                val look = LookResolver.resolve(
                    layout = layout,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    highContrast = highContrast,
                )

                val selectedChipContainer = cs.subtleContainerTint(
                    tone = ContainerTone.PRIMARY,
                    highContrast = highContrast,
                )
                val selectedChipBorder = resolveContactSheetSelectedChipBorderColor(
                    colorScheme = cs,
                    chipContainerColor = selectedChipContainer,
                    highContrast = highContrast,
                )
                val compositedChip = ColorContrast.compositeOver(selectedChipContainer, cs.surface)
                val chipBorderRatio = ColorContrast.contrastRatio(selectedChipBorder, compositedChip)
                assertTrue(
                    "[${palette.key}][hc=$highContrast] Selected grid chip border contrast " +
                        "$chipBorderRatio must be >= $expectedChromeFloor",
                    chipBorderRatio >= expectedChromeFloor - 0.01,
                )

                val retakeSurface = cs.hudOverlaySurface(look)
                for (backdrop in StudioBackdropMode.entries) {
                    val backdropColor = resolveContactSheetBackdropColor(backdrop, cs)

                    val selectedTileBorder = look.resolveInteractiveBorderColor(
                        color = cs.primary,
                        containerColor = backdropColor,
                    )
                    val selectedTileRatio = ColorContrast.compositedContrastRatio(
                        selectedTileBorder,
                        backdropColor,
                    )
                    assertTrue(
                        "[${palette.key}][$backdrop][hc=$highContrast] Selected tile border contrast " +
                            "$selectedTileRatio must be >= $expectedChromeFloor",
                        selectedTileRatio >= expectedChromeFloor - 0.01,
                    )

                    val swapTileBorder = look.resolveInteractiveBorderColor(
                        color = cs.tertiary,
                        containerColor = backdropColor,
                    )
                    val swapTileRatio = ColorContrast.compositedContrastRatio(
                        swapTileBorder,
                        backdropColor,
                    )
                    assertTrue(
                        "[${palette.key}][$backdrop][hc=$highContrast] Swap tile border contrast " +
                            "$swapTileRatio must be >= $expectedChromeFloor",
                        swapTileRatio >= expectedChromeFloor - 0.01,
                    )

                    val retakeAccent = resolveContactSheetRetakeAccentColor(
                        colorScheme = cs,
                        retakeSurface = retakeSurface,
                        backdropColor = backdropColor,
                        highContrast = highContrast,
                    )
                    val compositedRetake = ColorContrast.compositeOver(retakeSurface, backdropColor)
                    val retakeOpaqueRatio = ColorContrast.contrastRatio(retakeAccent, retakeSurface.copy(alpha = 1f))
                    val retakeCompositedRatio = ColorContrast.contrastRatio(retakeAccent, compositedRetake)
                    assertTrue(
                        "[${palette.key}][$backdrop][hc=$highContrast] Retake accent contrast " +
                            "(opaque=$retakeOpaqueRatio, composited=$retakeCompositedRatio) " +
                            "must be >= $expectedChromeFloor",
                        retakeOpaqueRatio >= expectedChromeFloor - 0.01 &&
                            retakeCompositedRatio >= expectedChromeFloor - 0.01,
                    )
                }
            }
        }
    }

    @Test
    fun tileActionLayoutModeSolverAdaptsToCellWidthAndSingleTileEdgeCase() {
        assertEquals(
            ContactSheetTileActionLayoutMode.LABELED_HORIZONTAL,
            resolveContactSheetTileActionLayoutMode(
                cellWidth = 163.dp,
                hasSwapAction = true,
                minTouchTarget = 48.dp,
                horizontalPadding = 4.dp,
                gap = 4.dp,
            ),
        )
        assertEquals(
            ContactSheetTileActionLayoutMode.ICON_ONLY_HORIZONTAL,
            resolveContactSheetTileActionLayoutMode(
                cellWidth = 108.dp,
                hasSwapAction = true,
                minTouchTarget = 48.dp,
                horizontalPadding = 4.dp,
                gap = 4.dp,
            ),
        )
        assertEquals(
            ContactSheetTileActionLayoutMode.ICON_ONLY_VERTICAL,
            resolveContactSheetTileActionLayoutMode(
                cellWidth = 80.5.dp,
                hasSwapAction = true,
                minTouchTarget = 48.dp,
                horizontalPadding = 4.dp,
                gap = 4.dp,
            ),
        )
        // Single-tile edge case: never stacks vertically when swap is hidden.
        assertEquals(
            ContactSheetTileActionLayoutMode.ICON_ONLY_HORIZONTAL,
            resolveContactSheetTileActionLayoutMode(
                cellWidth = 80.5.dp,
                hasSwapAction = false,
                minTouchTarget = 48.dp,
                horizontalPadding = 4.dp,
                gap = 4.dp,
            ),
        )
    }

    @Test
    fun lookbook2x2At360dpKeepsLabeledRetakeAnd48dpSwapTargets() {
        val tiles = buildTestTiles(TurnaroundPreset.LOOKBOOK_4)
        var retaken: Int? = null
        var swapped: Int? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = CanonicalPalettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp).padding(horizontal = 16.dp)) {
                        ContactSheetGridPreview(
                            tiles = tiles,
                            preset = TurnaroundPreset.LOOKBOOK_4,
                            studioBackdrop = StudioBackdropMode.STUDIO_WHITE,
                            showAngleLabels = true,
                            selectedTileIndex = 0,
                            swapSourceIndex = null,
                            retakingTileIndex = null,
                            controlsEnabled = true,
                            onTileTap = {},
                            onRetakeTile = { retaken = it },
                            onToggleSwapTile = { swapped = it },
                        )
                    }
                }
            }

            val retakeNode = composeRule.onNodeWithTag("contact_sheet_retake_tile_0")
            val swapNode = composeRule.onNodeWithTag("contact_sheet_swap_tile_0")

            val _ = retakeNode
                .assertIsDisplayed()
                .assertTextContains("Retake Angle")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = swapNode
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            val retakeBounds = retakeNode.getUnclippedBoundsInRoot()
            val swapBounds = swapNode.getUnclippedBoundsInRoot()
            assertTrue(
                "2x2 wide cell should place Retake left of Swap without overlap: " +
                    "retake=$retakeBounds swap=$swapBounds",
                retakeBounds.right <= swapBounds.left + 0.5.dp,
            )

            val _ = retakeNode.performClick()
            val _ = swapNode.performClick()
            assertEquals(0, retaken)
            assertEquals(0, swapped)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun vendor3x2At360dpUsesIconOnlyRetakeAndPreserves48dpTargets() {
        val tiles = buildTestTiles(TurnaroundPreset.VENDOR_6)
        var retaken: Int? = null
        var swapped: Int? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = CanonicalPalettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp).padding(horizontal = 16.dp)) {
                        ContactSheetGridPreview(
                            tiles = tiles,
                            preset = TurnaroundPreset.VENDOR_6,
                            studioBackdrop = StudioBackdropMode.CHROMA_GREEN,
                            showAngleLabels = true,
                            selectedTileIndex = 0,
                            swapSourceIndex = null,
                            retakingTileIndex = null,
                            controlsEnabled = true,
                            onTileTap = {},
                            onRetakeTile = { retaken = it },
                            onToggleSwapTile = { swapped = it },
                        )
                    }
                }
            }

            val retakeNode = composeRule.onNodeWithTag("contact_sheet_retake_tile_0")
            val swapNode = composeRule.onNodeWithTag("contact_sheet_swap_tile_0")

            val _ = retakeNode
                .assertIsDisplayed()
                .assertContentDescriptionEquals("Retake Angle")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = swapNode
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            val _ = retakeNode.performClick()
            val _ = swapNode.performClick()
            assertEquals(0, retaken)
            assertEquals(0, swapped)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun orbit4x2At360dpStacksRetakeAndSwapVerticallyWith48dpTargets() {
        val tiles = buildTestTiles(TurnaroundPreset.ORBIT_360_8)
        var retaken: Int? = null
        var swapped: Int? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = CanonicalPalettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp).padding(horizontal = 16.dp)) {
                        ContactSheetGridPreview(
                            tiles = tiles,
                            preset = TurnaroundPreset.ORBIT_360_8,
                            studioBackdrop = StudioBackdropMode.STUDIO_BLACK,
                            showAngleLabels = true,
                            selectedTileIndex = 0,
                            swapSourceIndex = null,
                            retakingTileIndex = null,
                            controlsEnabled = true,
                            onTileTap = {},
                            onRetakeTile = { retaken = it },
                            onToggleSwapTile = { swapped = it },
                        )
                    }
                }
            }

            val retakeNode = composeRule.onNodeWithTag("contact_sheet_retake_tile_0")
            val swapNode = composeRule.onNodeWithTag("contact_sheet_swap_tile_0")

            val _ = retakeNode
                .assertIsDisplayed()
                .assertContentDescriptionEquals("Retake Angle")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = swapNode
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            val retakeBounds = retakeNode.getUnclippedBoundsInRoot()
            val swapBounds = swapNode.getUnclippedBoundsInRoot()
            assertTrue(
                "4x2 narrow cell should stack Retake above Swap without overlap: " +
                    "retake=$retakeBounds swap=$swapBounds",
                retakeBounds.bottom <= swapBounds.top + 0.5.dp,
            )

            val _ = retakeNode.performClick()
            val _ = swapNode.performClick()
            assertEquals(0, retaken)
            assertEquals(0, swapped)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun singleTileHidesSwapAndKeeps48dpRetakeTargetOnNarrowCell() {
        val tiles = buildTestTiles(TurnaroundPreset.ORBIT_360_8).take(1)
        var retaken: Int? = null

        try {
            composeRule.setContent {
                LinkpointTheme(palette = CanonicalPalettes.ALL.first()) {
                    Box(modifier = Modifier.width(360.dp).padding(horizontal = 16.dp)) {
                        ContactSheetGridPreview(
                            tiles = tiles,
                            preset = TurnaroundPreset.ORBIT_360_8,
                            studioBackdrop = StudioBackdropMode.SOFT_SLATE,
                            showAngleLabels = true,
                            selectedTileIndex = 0,
                            swapSourceIndex = null,
                            retakingTileIndex = null,
                            controlsEnabled = true,
                            onTileTap = {},
                            onRetakeTile = { retaken = it },
                            onToggleSwapTile = {},
                        )
                    }
                }
            }

            composeRule.onNodeWithTag("contact_sheet_swap_tile_0").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("contact_sheet_retake_tile_0")
                .assertIsDisplayed()
                .assertContentDescriptionEquals("Retake Angle")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            assertEquals(0, retaken)
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    private fun buildTestTiles(preset: TurnaroundPreset): List<ContactSheetTile> {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(preset, rig.captureRailAnchorPose())
        return plan.angles.mapIndexed { idx, angle ->
            val bmp = createBitmap(80, 100, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(AndroidColor.rgb(180 + (idx * 5) % 60, 190, 210))
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
    }
}
