package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests verifying keyboard Escape dismissal, overlay pane traversal
 * grouping, initial heading focus, focus restoration on dispose, and 320.dp / 200% font-scale
 * footer reflow across [ThemedDialog], [ThemedBottomSheet], and [ConfirmDestructiveDialog].
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ThemedModalChromeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedDialogSetsOverlayPaneFocusesHeadingHandlesEscapeAndRestoresFocus() {
        var showDialog by mutableStateOf(true)
        var dismissCount = 0
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedButton(
                    onClick = { showDialog = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("dialog_trigger"),
                ) {
                    Text("Open")
                }
                if (showDialog) {
                    ThemedDialog(
                        title = "Settings Confirmation",
                        onDismissRequest = {
                            dismissCount++
                            showDialog = false
                        },
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    ) {
                        Text("Body content")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Settings Confirmation") and
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
        val _ = composeRule.onNode(paneMatcher).assertExists()

        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()

        val _ = headingNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("dialog_trigger").assertIsFocused()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedDialogIgnoresEscapeWhenDismissOnBackPressIsFalse() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedDialog(
                    title = "Locked Dialog",
                    onDismissRequest = { dismissCount++ },
                    properties = DialogProperties(
                        dismissOnBackPress = false,
                        usePlatformDefaultWidth = false,
                    ),
                    playTransitionSound = false,
                ) {
                    Text("Locked body")
                }
            }
        }

        composeRule.waitForIdle()
        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()
        val _ = headingNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(0, dismissCount)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetTitledSetsOverlayPaneFocusesHeadingHandlesEscapeAndRestoresFocus() {
        var showSheet by mutableStateOf(true)
        var dismissCount = 0
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedButton(
                    onClick = { showSheet = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("sheet_trigger"),
                ) {
                    Text("Open Sheet")
                }
                if (showSheet) {
                    ThemedBottomSheet(
                        title = "Inventory Properties",
                        onDismissRequest = {
                            dismissCount++
                            showSheet = false
                        },
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    ) {
                        Text("Item details")
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Inventory Properties") and
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
        val _ = composeRule.onNode(paneMatcher).assertExists()

        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()

        val _ = headingNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("sheet_trigger").assertIsFocused()
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetUntitledFocusesFallbackAnchorAndRespectsCanDismissOnEscape() {
        var dismissCount = 0
        var canDismiss by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedBottomSheet(
                    onDismissRequest = { dismissCount++ },
                    paneTitleText = "Custom Sheet",
                    canDismiss = canDismiss,
                    playTransitionSound = false,
                ) {
                    Text("Untitled Sheet Body")
                }
            }
        }

        composeRule.waitForIdle()

        val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Custom Sheet") and
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
        val _ = composeRule.onNode(paneMatcher).assertExists()

        val focusedNode = composeRule.onNode(isFocused())
        val _ = focusedNode.assertExists()

        // Escape must do nothing when canDismiss == false
        val _ = focusedNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)

        // Escape must dismiss when canDismiss == true
        composeRule.runOnUiThread { canDismiss = true }
        composeRule.waitForIdle()

        val _ = composeRule.onNode(isFocused()).performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetDelegatedInnerPanelSetsPaneTitleFocusesInnerHeadingAndHandlesEscape() {
        var showSheet by mutableStateOf(true)
        var dismissCount = 0
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ThemedButton(
                    onClick = { showSheet = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("delegated_sheet_trigger"),
                ) {
                    Text("Open World Tools")
                }
                if (showSheet) {
                    ThemedBottomSheet(
                        onDismissRequest = {
                            dismissCount++
                            showSheet = false
                        },
                        paneTitleText = "World Tools",
                        delegateHeaderFocus = true,
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    ) {
                        ThemedToolPanel(
                            title = "World Tools",
                            onClose = {
                                dismissCount++
                                showSheet = false
                            },
                            embeddedInSheet = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Tools body")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "World Tools") and
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
        val _ = composeRule.onNode(paneMatcher).assertExists()

        // Focus must land directly on the inner ThemedToolPanel heading, not an unlabeled outer wrapper.
        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()

        val _ = headingNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("delegated_sheet_trigger").assertIsFocused()
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetCustomHeaderBindsFocusableHeadingAnd48DpCloseButton() {
        var dismissCount = 0
        var showSheet by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    ThemedBottomSheet(
                        onDismissRequest = {
                            dismissCount++
                            showSheet = false
                        },
                        paneTitleText = "Evening Gown",
                        delegateHeaderFocus = true,
                        playTransitionSound = false,
                    ) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            val headerFocusRequester = LocalPanelHeaderFocusRequester.current
                            Text(
                                text = "Evening Gown",
                                modifier = if (headerFocusRequester != null) {
                                    Modifier.linkpointFocusableHeader(headerFocusRequester)
                                } else {
                                    Modifier.linkpointHeading()
                                },
                            )
                            ThemedIconButton(
                                onClick = {
                                    dismissCount++
                                    showSheet = false
                                },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("custom_sheet_close"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = "Close Evening Gown",
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Evening Gown") and
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
        val _ = composeRule.onNode(paneMatcher).assertExists()

        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()

        val closeButton = composeRule.onNodeWithContentDescription("Close Evening Gown")
        val _ = closeButton
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun confirmDestructiveDialogWrapsLongActionButtonsAt320DpAnd200PercentFontScale() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            var activeLabel by mutableStateOf<String?>("Remove Passwords")
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = 2.0f,
                    ),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        val label = activeLabel
                        if (label != null) {
                            ConfirmDestructiveDialog(
                                title = "Confirm Action",
                                message = "This action cannot be undone.",
                                confirmLabel = label,
                                dismissLabel = "Cancel",
                                onConfirm = {},
                                onDismiss = { activeLabel = null },
                            )
                        }
                    }
                }
            }

            for (confirmLabel in listOf("Remove Passwords", "Switch & Wipe")) {
                composeRule.runOnUiThread { activeLabel = confirmLabel }
                composeRule.waitForIdle()

                val dismissBtn = composeRule.onNodeWithTag("confirm_destructive_dismiss")
                val confirmBtn = composeRule.onNodeWithTag("confirm_destructive_confirm")

                val _ = dismissBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                val _ = confirmBtn.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithText(confirmLabel).assertIsDisplayed()

                val dismissBounds = dismissBtn.getUnclippedBoundsInRoot()
                val confirmBounds = confirmBtn.getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected '$confirmLabel' button ($confirmBounds) to wrap below Cancel button ($dismissBounds) at 320.dp and 200% font scale",
                    confirmBounds.top >= dismissBounds.bottom,
                )
            }
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedAlertDialogSetsOverlayPaneFocusesHeadingHandlesEscapeAndRestoresFocus() {
        var showDialog by mutableStateOf(true)
        var dismissCount = 0
        val triggerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.ALL.first()) {
                ThemedButton(
                    onClick = { showDialog = true },
                    modifier = Modifier
                        .focusRequester(triggerFocusRequester)
                        .testTag("alert_trigger"),
                ) {
                    Text("Open Alert")
                }
                if (showDialog) {
                    ThemedAlertDialog(
                        onDismissRequest = {
                            dismissCount++
                            showDialog = false
                        },
                        paneTitleText = "Delete Routine",
                        title = { Text("Delete Routine") },
                        text = { Text("Are you sure you want to delete this routine?") },
                        confirmButton = {
                            ThemedButton(
                                onClick = { showDialog = false },
                                modifier = Modifier.testTag("alert_confirm"),
                            ) {
                                Text("Delete")
                            }
                        },
                        dismissButton = {
                            ThemedButton(
                                onClick = { showDialog = false },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier.testTag("alert_cancel"),
                            ) {
                                Text("Cancel")
                            }
                        },
                        restoreFocusRequester = triggerFocusRequester,
                        playTransitionSound = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()

        val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Delete Routine") and
            SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
        val _ = composeRule.onNode(paneMatcher).assertExists()

        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()

        val _ = composeRule.onNodeWithTag("alert_confirm").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("alert_cancel").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val _ = headingNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
        val _ = composeRule.onNodeWithTag("alert_trigger").assertIsFocused()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedAlertDialogIgnoresEscapeWhenNonDismissible() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedAlertDialog(
                    onDismissRequest = { dismissCount++ },
                    canDismiss = false,
                    properties = DialogProperties(
                        dismissOnBackPress = false,
                        dismissOnClickOutside = false,
                        usePlatformDefaultWidth = false,
                    ),
                    title = { Text("Downloading Update") },
                    text = { Text("Please wait while the update downloads.") },
                    confirmButton = {},
                    playTransitionSound = false,
                )
            }
        }

        composeRule.waitForIdle()
        val headingNode = composeRule.onNode(isHeading() and isFocusable())
        val _ = headingNode.assertIsFocused()
        val _ = headingNode.performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()

        assertEquals(0, dismissCount)
    }

    @Test
    fun themedAlertDialogSupportsScrollableBodyAndCustomScrollOptOut() {
        var optOutScroll by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedAlertDialog(
                    onDismissRequest = {},
                    scrollableBody = !optOutScroll,
                    title = { Text("Spend Guardrails") },
                    text = {
                        if (optOutScroll) {
                            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                                repeat(12) { idx ->
                                    Text("Custom scroll item $idx")
                                }
                            }
                        } else {
                            Column {
                                repeat(12) { idx ->
                                    Text("Default scroll item $idx")
                                }
                            }
                        }
                    },
                    confirmButton = {
                        ThemedButton(onClick = {}) { Text("Save") }
                    },
                    playTransitionSound = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Default scroll item 0").assertIsDisplayed()

        composeRule.runOnUiThread { optOutScroll = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("Custom scroll item 0").assertIsDisplayed()
    }
}
