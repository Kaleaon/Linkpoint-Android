package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.WindowPostureState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedDialogViewportHeightComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun landscapeTabletClampsDefaultAndExplicitMaxHeightDialogsToViewportFraction() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedDialog(
                    title = "Viewport Color Loupe",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("clamped_dialog_surface"),
                    maxWidth = 640.dp,
                    maxHeight = 760.dp,
                    confirmButton = {
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier.testTag("clamped_dialog_confirm"),
                        ) {
                            Text("Apply")
                        }
                    },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1200.dp)
                            .testTag("clamped_dialog_tall_body"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val dialogBounds = composeRule.onNodeWithTag("clamped_dialog_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("clamped_dialog_confirm").assertIsDisplayed()

        // 768.dp * 0.85f = 652.8.dp; allow 2.dp rounding tolerance for px/dp conversion.
        assertTrue(
            "Expected dialog height <= 654.dp on 1024x768 landscape tablet, was ${dialogBounds.height}",
            dialogBounds.height <= 654.dp,
        )
        assertTrue(
            "Expected tall dialog to use most of the 85% budget (> 600.dp), was ${dialogBounds.height}",
            dialogBounds.height >= 600.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun fillMaxHeightDialogPreservesFullVerticalSpaceOnLandscapeTablet() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedDialog(
                    title = "Fullscreen Editor",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("fullscreen_dialog_surface"),
                    fillMaxHeight = true,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1200.dp),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val dialogBounds = composeRule.onNodeWithTag("fullscreen_dialog_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected fillMaxHeight=true dialog to exceed 85% cap (652.8.dp), was ${dialogBounds.height}",
            dialogBounds.height > 660.dp,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun tallPortraitTabletPreservesExplicitMaxHeightCeiling() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedDialog(
                    title = "Tall Portrait Loupe",
                    onDismissRequest = {},
                    modifier = Modifier.testTag("portrait_dialog_surface"),
                    maxWidth = 640.dp,
                    maxHeight = 760.dp,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1200.dp),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val dialogBounds = composeRule.onNodeWithTag("portrait_dialog_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // 1200.dp * 0.85f = 1020.dp > 760.dp, so explicit 760.dp cap is preserved.
        assertTrue(
            "Expected explicit 760.dp ceiling on tall portrait tablet, was ${dialogBounds.height}",
            dialogBounds.height in 750.dp..762.dp,
        )
    }

    @Test
    @Config(qualifiers = "w600dp-h800dp-port")
    fun separatingTabletopFoldableClampsDialogToSafePaneHeightFraction() {
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 390, right = 600, bottom = 410),
            isSeparating = true,
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    ThemedDialog(
                        title = "Tabletop Dialog",
                        onDismissRequest = {},
                        modifier = Modifier.testTag("tabletop_dialog_surface"),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(800.dp),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dialogBounds = composeRule.onNodeWithTag("tabletop_dialog_surface")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // Safe pane height is 390.dp (density=1f), 85% = 331.5.dp.
        assertTrue(
            "Expected tabletop dialog height <= 334.dp (85% of 390.dp pane), was ${dialogBounds.height}",
            dialogBounds.height <= 334.dp,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portrait800x1280CreativeStudioSheetUsesFull640dpWidthUnderPressAnd88PercentHeight() {
        var observedApplyReadingMeasure: Boolean? = null
        var observedTwoColumn: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Studio Portrait",
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                ) {
                    val spec = LocalAdaptiveSheetSpec.current
                    observedApplyReadingMeasure = spec.applyReadingMeasure
                    observedTwoColumn = spec.twoColumn
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1400.dp)
                            .testTag("portrait_studio_sheet_body"),
                    ) {
                        Text("Tall Studio Content")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse("Expected single-column CREATIVE_STUDIO on 800dp portrait", observedTwoColumn == true)
        assertFalse("Expected applyReadingMeasure=false for CREATIVE_STUDIO", observedApplyReadingMeasure == true)

        val modalBounds = composeRule.onNodeWithTag("adaptive_centered_modal")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("portrait_studio_sheet_body", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected portrait 800dp CREATIVE_STUDIO modal width (${modalBounds.width}) to reach ~640.dp",
            modalBounds.width >= 636.dp && modalBounds.width <= 642.dp,
        )
        assertTrue(
            "Expected portrait 800dp CREATIVE_STUDIO body width (${bodyBounds.width}) to exceed Press 520.dp reading measure",
            bodyBounds.width > 560.dp,
        )
        // 88% of 1280dp = 1126.4dp (well above the legacy 680dp cap)
        assertTrue(
            "Expected portrait 800x1280 CREATIVE_STUDIO modal height (${modalBounds.height}) to exceed 680.dp and cap near 1126.4.dp",
            modalBounds.height > 1000.dp && modalBounds.height <= 1128.dp,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portrait800x1280CreativeStudioDialogScalesTo88Percent() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedDialog(
                    title = "Portrait Studio Dialog",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    modifier = Modifier.testTag("portrait_800_studio_dialog"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1400.dp),
                    ) {
                        Text("Tall Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val studioDialogBounds = composeRule.onNodeWithTag("portrait_800_studio_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 800x1280 CREATIVE_STUDIO dialog height (${studioDialogBounds.height}) to exceed 680.dp and cap near 1126.4.dp",
            studioDialogBounds.height > 1000.dp && studioDialogBounds.height <= 1128.dp,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portrait800x1280StandardDialogStaysCappedAt680dp() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedDialog(
                    title = "Standard Portrait Dialog",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    archetype = AdaptiveDialogArchetype.STANDARD,
                    modifier = Modifier.testTag("portrait_800_standard_dialog"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1400.dp),
                    ) {
                        Text("Tall Standard Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val standardBounds = composeRule.onNodeWithTag("portrait_800_standard_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected 800x1280 STANDARD dialog height (${standardBounds.height}) to stay capped at 680.dp",
            standardBounds.height > 0.dp && standardBounds.height <= 682.dp,
        )
    }

    @Test
    @Config(qualifiers = "w800dp-h1280dp-port")
    fun portrait900x1440CreativeStudioDialogScalesTo88Percent() {
        RuntimeEnvironment.setQualifiers("w900dp-h1440dp-port")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedDialog(
                    title = "Tall Portrait Studio Dialog",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    modifier = Modifier.testTag("portrait_900_studio_dialog"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1600.dp),
                    ) {
                        Text("Tall 900x1440 Dialog Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val studioBounds = composeRule.onNodeWithTag("portrait_900_studio_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // 88% of 1440dp = 1267.2dp
        assertTrue(
            "Expected 900x1440 CREATIVE_STUDIO dialog height (${studioBounds.height}) to exceed 680.dp and cap near 1267.2.dp",
            studioBounds.height > 1150.dp && studioBounds.height <= 1269.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun landscape1024x768CreativeStudioDialogClampsTo84PercentWithScrimMargin() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedDialog(
                    title = "Landscape Studio Dialog",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
                    modifier = Modifier.testTag("landscape_1024_studio_dialog"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1200.dp),
                    ) {
                        Text("Landscape Tall Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val landscapeBounds = composeRule.onNodeWithTag("landscape_1024_studio_dialog")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // 84% of 768dp = 645.12dp, preserving >= 120dp vertical scrim margin
        assertTrue(
            "Expected 1024x768 CREATIVE_STUDIO dialog height (${landscapeBounds.height}) to clamp near 645.12.dp",
            landscapeBounds.height > 500.dp && landscapeBounds.height <= 647.dp,
        )
    }
}
