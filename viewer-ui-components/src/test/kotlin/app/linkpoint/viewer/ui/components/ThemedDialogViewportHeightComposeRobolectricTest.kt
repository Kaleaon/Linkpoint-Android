package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.DevicePostureKind
import app.linkpoint.viewer.ui.HingeBoundsPx
import app.linkpoint.viewer.ui.LocalWindowPosture
import app.linkpoint.viewer.ui.WindowPostureState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
}
