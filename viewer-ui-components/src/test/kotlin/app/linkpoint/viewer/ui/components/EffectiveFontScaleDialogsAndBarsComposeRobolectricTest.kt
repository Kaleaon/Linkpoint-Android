package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w840dp-h768dp-land")
class EffectiveFontScaleDialogsAndBarsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun confirmDestructiveDialogUsesStandardMinWidthAtDefaultScaleWithoutLargeType() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = false,
                ) {
                    ConfirmDestructiveDialog(
                        title = "Delete Item",
                        message = "Are you sure?",
                        confirmLabel = "OK",
                        dismissLabel = "No",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val confirmWidth = composeRule.onNodeWithTag("confirm_destructive_confirm")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val dismissWidth = composeRule.onNodeWithTag("confirm_destructive_dismiss")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width

        assertTrue("Expected confirm button width >= 119.dp, was $confirmWidth", confirmWidth >= 119.dp)
        assertTrue("Expected confirm button width < 135.dp at 1.0f without Large Type, was $confirmWidth", confirmWidth < 135.dp)
        assertTrue("Expected dismiss button width >= 119.dp, was $dismissWidth", dismissWidth >= 119.dp)
        assertTrue("Expected dismiss button width < 135.dp at 1.0f without Large Type, was $dismissWidth", dismissWidth < 135.dp)
    }

    @Test
    fun confirmDestructiveDialogWidensButtonsUnderInAppLargeTypeAtDefaultOsScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = true,
                ) {
                    ConfirmDestructiveDialog(
                        title = "Delete Item",
                        message = "Are you sure?",
                        confirmLabel = "OK",
                        dismissLabel = "No",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val confirmWidth = composeRule.onNodeWithTag("confirm_destructive_confirm")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val dismissWidth = composeRule.onNodeWithTag("confirm_destructive_dismiss")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width

        assertTrue("Expected confirm button width >= 139.dp under Large Type, was $confirmWidth", confirmWidth >= 139.dp)
        assertTrue("Expected dismiss button width >= 139.dp under Large Type, was $dismissWidth", dismissWidth >= 139.dp)
    }

    @Test
    fun confirmDestructiveDialogWidensButtonsAtOsFontScaleThreshold() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    baseDensity.density,
                    fontScale = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = false,
                ) {
                    ConfirmDestructiveDialog(
                        title = "Delete Item",
                        message = "Are you sure?",
                        confirmLabel = "OK",
                        dismissLabel = "No",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val confirmWidth = composeRule.onNodeWithTag("confirm_destructive_confirm")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val dismissWidth = composeRule.onNodeWithTag("confirm_destructive_dismiss")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width

        assertTrue("Expected confirm button width >= 139.dp at 1.3f OS scale, was $confirmWidth", confirmWidth >= 139.dp)
        assertTrue("Expected dismiss button width >= 139.dp at 1.3f OS scale, was $dismissWidth", dismissWidth >= 139.dp)
    }

    @Test
    fun confirmDiscardChangesDialogWidensButtonsUnderInAppLargeTypeAtDefaultOsScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = true,
                ) {
                    ConfirmDiscardChangesDialog(
                        onDiscard = {},
                        onKeepEditing = {},
                        title = "Discard?",
                        message = "Unsaved edits will be lost.",
                        discardLabel = "Yes",
                        keepEditingLabel = "No",
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val discardWidth = composeRule.onNodeWithTag("form_discard_confirm")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width
        val keepEditingWidth = composeRule.onNodeWithTag("form_discard_keep_editing")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .width

        assertTrue("Expected discard button width >= 139.dp under Large Type, was $discardWidth", discardWidth >= 139.dp)
        assertTrue("Expected keep-editing button width >= 139.dp under Large Type, was $keepEditingWidth", keepEditingWidth >= 139.dp)
    }

    @Test
    fun themedSelectionActionBarUsesSingleRowAtDefaultScaleWithoutLargeType() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = false,
                ) {
                    Box(modifier = Modifier.width(640.dp)) {
                        ThemedSelectionActionBar(
                            summary = {
                                Text("3 selected", modifier = Modifier.testTag("selection_summary"))
                            },
                            actions = {
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("selection_action"),
                                ) {
                                    Text("Move")
                                }
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val summaryBounds = composeRule.onNodeWithTag("selection_summary")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val actionBounds = composeRule.onNodeWithTag("selection_action")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected action to render to the right of summary in single-row mode, summary=$summaryBounds action=$actionBounds",
            actionBounds.left >= summaryBounds.right,
        )
        assertTrue(
            "Expected action to stay vertically aligned with summary in single-row mode, summary=$summaryBounds action=$actionBounds",
            actionBounds.top < summaryBounds.bottom,
        )
    }

    @Test
    fun themedSelectionActionBarStacksUnderInAppLargeTypeAtDefaultOsScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.0f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = true,
                ) {
                    Box(modifier = Modifier.width(640.dp)) {
                        ThemedSelectionActionBar(
                            summary = {
                                Text("3 selected", modifier = Modifier.testTag("selection_summary"))
                            },
                            actions = {
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("selection_action"),
                                ) {
                                    Text("Move")
                                }
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val summaryBounds = composeRule.onNodeWithTag("selection_summary")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val actionBounds = composeRule.onNodeWithTag("selection_action")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected actions to stack below summary under Large Type, summary=$summaryBounds action=$actionBounds",
            actionBounds.top >= summaryBounds.bottom,
        )
    }

    @Test
    fun themedSelectionActionBarStacksAtOsFontScaleThreshold() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    baseDensity.density,
                    fontScale = AdaptiveActionBarDefaults.COMPACT_FONT_SCALE_THRESHOLD,
                ),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                    largeTypeEnabled = false,
                ) {
                    Box(modifier = Modifier.width(640.dp)) {
                        ThemedSelectionActionBar(
                            summary = {
                                Text("3 selected", modifier = Modifier.testTag("selection_summary"))
                            },
                            actions = {
                                ThemedButton(
                                    onClick = {},
                                    modifier = Modifier.testTag("selection_action"),
                                ) {
                                    Text("Move")
                                }
                            },
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val summaryBounds = composeRule.onNodeWithTag("selection_summary")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val actionBounds = composeRule.onNodeWithTag("selection_action")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected actions to stack below summary at 1.3f OS fontScale, summary=$summaryBounds action=$actionBounds",
            actionBounds.top >= summaryBounds.bottom,
        )
    }
}
