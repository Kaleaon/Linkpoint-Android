package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.ChatMessageActionSheet
import app.linkpoint.viewer.ui.ChatMessageActionTarget
import app.linkpoint.viewer.ui.ExperienceDetailSheetContent
import app.linkpoint.viewer.ui.ExperienceDisplayItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying keyboard Escape dismissal, overlay pane traversal
 * grouping, initial heading focus, focus restoration on dispose, and 320.dp / 200% font-scale
 * footer reflow across [ThemedDialog], [ThemedBottomSheet], and [ConfirmDestructiveDialog].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedModalChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun confirmDestructiveDialogWrapsLongActionButtonsAt320DpAnd200PercentFontScale() {
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-mdpi")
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

        val confirmBtn = composeRule.onNodeWithTag("alert_confirm").assertIsDisplayed()
        assertTrue(
            "alert_confirm touch height must be >= 48.dp",
            with(composeRule.density) { confirmBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )
        val cancelBtn = composeRule.onNodeWithTag("alert_cancel").assertIsDisplayed()
        assertTrue(
            "alert_cancel touch height must be >= 48.dp",
            with(composeRule.density) { cancelBtn.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )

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

    @Test
    fun adaptiveSheetShapeMatchesPackAcrossAllLayoutPacks() {
        val checkedPacks = mutableListOf<String>()

        composeRule.setContent {
            for (pack in LayoutPacks.ALL) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = pack) {
                    val tokens = modalChromeTokens(
                        pack = pack,
                        accentColor = MaterialTheme.colorScheme.primary,
                        colorScheme = MaterialTheme.colorScheme,
                        typography = MaterialTheme.typography,
                        extra = LocalLinkpoint.current,
                        resolvedLook = LocalLinkpointLook.current,
                    )
                    assertEquals(
                        "BOTTOM_SHEET shape mismatch for pack '${pack.key}'",
                        sheetTopShapeFor(pack),
                        adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.BOTTOM_SHEET, tokens.dialogShape),
                    )
                    assertEquals(
                        "TRAILING_SIDE_SHEET shape mismatch for pack '${pack.key}'",
                        sheetLeadingEdgeShapeFor(pack),
                        adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, tokens.dialogShape),
                    )
                    assertEquals(
                        "CENTERED_MODAL shape mismatch for pack '${pack.key}'",
                        tokens.dialogShape,
                        adaptiveSheetShapeFor(pack, AdaptiveSheetPresentation.CENTERED_MODAL, tokens.dialogShape),
                    )
                    checkedPacks += pack.key
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(LayoutPacks.ALL.size, checkedPacks.size)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun chatMessageActionSheetScrollsAllActionsOnShortLandscapeAt200PercentFontScale() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            var blockClicked = false
            val target = ChatMessageActionTarget(
                messageId = 42L,
                senderId = UUID.fromString("11111111-1111-1111-1111-111111111111"),
                senderName = "Resident Longname Example",
                bodyText = "Hello from a short landscape viewport at 200% font scale.",
                isObject = false,
                isOutgoing = false,
                canSendIm = true,
                canBlock = true,
                isMuted = false,
                canTranslate = true,
            )

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = 2.0f,
                    ),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        ChatMessageActionSheet(
                            target = target,
                            onDismiss = {},
                            onOpenProfile = { _, _ -> },
                            onCopyMessage = {},
                            onToggleBlock = { _, _, _, _ -> blockClicked = true },
                            onSendIm = { _, _ -> },
                            onTranslateMessage = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithTag("chat_message_action_block")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            assertTrue("Expected bottom-most block action to be reachable and clickable", blockClicked)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun experienceDetailSheetContentScrollsAllActionsOnShortLandscapeAt200PercentFontScale() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            var blockClicked = false
            val expId = UUID.fromString("22222222-2222-2222-2222-222222222222")
            val item = ExperienceDisplayItem(
                experienceId = expId,
                summary = ExperienceSummary(
                    experienceId = expId,
                    name = "Grand Adventure Experience",
                    description = "A rich interactive world experience with HUD controls, teleports, and custom animations that spans multiple lines at large font scale.",
                    ownerId = UUID.fromString("33333333-3333-3333-3333-333333333333"),
                    ownerName = "Creator Resident",
                    maturity = 21,
                    slurl = "secondlife://AdventureRegion/128/128/25",
                ),
                isAllowed = true,
            )

            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(
                        density = baseDensity.density,
                        fontScale = 2.0f,
                    ),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = "Experience Details",
                            onClose = {},
                            closeTestTag = "experience_detail_close",
                            compactHeightScrollAdaptive = false,
                            playTransitionSound = false,
                        ) {
                            ExperienceDetailSheetContent(
                                item = item,
                                actionsEnabled = true,
                                onForget = {},
                                onBlock = { blockClicked = true },
                                onAllow = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule
                .onNodeWithTag("experience_detail_close")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule
                .onNodeWithTag("experience_detail_forget")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule
                .onNodeWithTag("experience_detail_block")
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            assertTrue("Expected ExperienceDetailSheetContent block action to be reachable and clickable", blockClicked)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun swissGridDialogRenders4DpTopAccentBarAndSectionTitleRendersDivider() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.SWISS) {
                ThemedDialog(
                    title = "Swiss Grid Settings",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    topAccentBarTestTag = "swiss_dialog_top_strip",
                ) {
                    ThemedSectionTitle(
                        title = "Grid Section",
                        modifier = Modifier.testTag("swiss_section_title"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val stripBounds = composeRule
            .onNodeWithTag("swiss_dialog_top_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Swiss Grid ThemedDialog must render a 4.dp top accent strip by default",
            4f,
            (stripBounds.bottom - stripBounds.top).value,
            0.5f,
        )

        val swissSectionBounds = composeRule
            .onNodeWithTag("swiss_section_title")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss Grid ThemedSectionTitle with bottom hairline divider must have positive height",
            (swissSectionBounds.bottom - swissSectionBounds.top) > 16.dp,
        )
    }

    @Test
    fun liquidGlassDrawCacheAsymmetricPathCachesFourCornersAndMirrorsInRtl() {
        val cache = LiquidGlassDrawCache()
        val size = Size(360f, 640f)
        val density = Density(1f)
        val trailingSideSheetRadii = SurfaceCornerRadii(
            topStart = 22.dp,
            topEnd = 0.dp,
            bottomEnd = 0.dp,
            bottomStart = 22.dp,
        )

        val ltrPathFirst = cache.asymmetricPath(
            size = size,
            cornerRadii = trailingSideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )
        assertNotNull(
            "Trailing side sheet with rounded leading and flat trailing corners must produce a non-null Path",
            ltrPathFirst,
        )
        val ltrPathSecond = cache.asymmetricPath(
            size = size,
            cornerRadii = trailingSideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
        )
        assertSame(
            "Steady-state frames with identical size and four-corner radii must reuse cached Path",
            ltrPathFirst,
            ltrPathSecond,
        )

        val rtlPath = cache.asymmetricPath(
            size = size,
            cornerRadii = trailingSideSheetRadii,
            layoutDirection = LayoutDirection.Rtl,
            density = density,
        )
        assertNotNull("RTL trailing side sheet must produce a non-null Path", rtlPath)
        assertNotSame(
            "Switching LayoutDirection from Ltr to Rtl must invalidate and mirror cached Path",
            ltrPathFirst,
            rtlPath,
        )
        assertEquals(ltrPathFirst!!.getBounds(), rtlPath!!.getBounds())

        val insetPx = 3f
        val ltrRimPath = cache.asymmetricRimPath(
            size = size,
            cornerRadii = trailingSideSheetRadii,
            layoutDirection = LayoutDirection.Ltr,
            density = density,
            insetPx = insetPx,
        )
        assertNotNull("LTR trailing side sheet must produce a non-null inset rim Path", ltrRimPath)
        val ltrRimBounds = ltrRimPath!!.getBounds()
        assertEquals(insetPx, ltrRimBounds.left, 0.01f)
        assertEquals(insetPx, ltrRimBounds.top, 0.01f)
        assertEquals(size.width - insetPx, ltrRimBounds.right, 0.01f)
        assertEquals(size.height - insetPx, ltrRimBounds.bottom, 0.01f)

        val rtlRimPath = cache.asymmetricRimPath(
            size = size,
            cornerRadii = trailingSideSheetRadii,
            layoutDirection = LayoutDirection.Rtl,
            density = density,
            insetPx = insetPx,
        )
        assertNotNull("RTL trailing side sheet must produce a non-null inset rim Path", rtlRimPath)
        assertNotSame(
            "Switching LayoutDirection from Ltr to Rtl must invalidate cached inset rim Path",
            ltrRimPath,
            rtlRimPath,
        )
        assertEquals(ltrRimBounds, rtlRimPath!!.getBounds())
    }

    @Test
    fun themedDockedSheetSurfaceRendersTrailingSideSheetAcrossShaderPacksInLtrAndRtl() {
        val packs = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.SKEUOMORPH,
        )
        var currentPack by mutableStateOf(packs.first())
        var currentDirection by mutableStateOf(LayoutDirection.Ltr)
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides currentDirection,
                LocalGlassEffectsEnabled provides glassEnabled,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                    ThemedDockedSheetSurface(
                        shape = sheetLeadingEdgeShapeFor(currentPack),
                        modifier = Modifier.testTag("trailing_side_sheet_surface"),
                    ) {
                        Text("Trailing sheet content (${currentPack.key})")
                    }
                }
            }
        }

        for (pack in packs) {
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                for (glass in listOf(true, false)) {
                    composeRule.runOnUiThread {
                        currentPack = pack
                        currentDirection = direction
                        glassEnabled = glass
                    }
                    composeRule.waitForIdle()
                    val _ = composeRule
                        .onNodeWithTag("trailing_side_sheet_surface")
                        .assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun pressThemedDialogSeparatesBodyChildrenAndRendersEditorialFooterDivider() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                ThemedDialog(
                    title = "Press Prompt",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    dismissButton = {
                        ThemedButton(onClick = {}) {
                            Text("Cancel")
                        }
                    },
                    confirmButton = {
                        ThemedButton(onClick = {}) {
                            Text("Save")
                        }
                    },
                ) {
                    Text(
                        text = "First line",
                        modifier = Modifier.testTag("press_dialog_child_1"),
                    )
                    Text(
                        text = "Second line",
                        modifier = Modifier.testTag("press_dialog_child_2"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstBounds = composeRule
            .onNodeWithTag("press_dialog_child_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val secondBounds = composeRule
            .onNodeWithTag("press_dialog_child_2")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val verticalGap = secondBounds.top - firstBounds.bottom
        assertEquals(
            "Press ThemedDialog must apply 6.dp vertical spacing between consecutive body children",
            6f,
            verticalGap.value,
            0.5f,
        )

        val dividerBounds = composeRule
            .onNodeWithTag("themed_dialog_editorial_footer_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Press ThemedDialog editorial footer hairline divider must have positive thickness",
            (dividerBounds.bottom - dividerBounds.top) >= 0.5.dp,
        )
    }

    @Test
    fun pressThemedToolPanelSeparatesBodyChildrenAndHonorsBodySpacingOverride() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.PRESS) {
                Column {
                    ThemedToolPanel(
                        title = "Press Inspector",
                        playCloseSound = false,
                        playToggleSound = false,
                    ) {
                        Text(
                            text = "Control A",
                            modifier = Modifier.testTag("press_panel_child_1"),
                        )
                        Text(
                            text = "Control B",
                            modifier = Modifier.testTag("press_panel_child_2"),
                        )
                    }
                    ThemedToolPanel(
                        title = "Press Flush Override",
                        playCloseSound = false,
                        playToggleSound = false,
                        bodySpacingOverride = 0.dp,
                    ) {
                        Text(
                            text = "Flush A",
                            modifier = Modifier.testTag("press_flush_child_1"),
                        )
                        Text(
                            text = "Flush B",
                            modifier = Modifier.testTag("press_flush_child_2"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val panelFirstBounds = composeRule
            .onNodeWithTag("press_panel_child_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val panelSecondBounds = composeRule
            .onNodeWithTag("press_panel_child_2")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Press ThemedToolPanel must apply 6.dp vertical spacing between consecutive body children",
            6f,
            (panelSecondBounds.top - panelFirstBounds.bottom).value,
            0.5f,
        )

        val flushFirstBounds = composeRule
            .onNodeWithTag("press_flush_child_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val flushSecondBounds = composeRule
            .onNodeWithTag("press_flush_child_2")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Press ThemedToolPanel must honor explicit bodySpacingOverride = 0.dp",
            0f,
            (flushSecondBounds.top - flushFirstBounds.bottom).value,
            0.5f,
        )
    }

    @Test
    fun lcarsFocusableHeaderAppliesInsetPaddingAndFocusInLtrAndRtl() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        val headerFocusRequester = FocusRequester()

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_tng"),
                    layout = LayoutPacks.LCARS,
                ) {
                    Column {
                        Text(
                            text = "LCARS TELEMETRY OVERRIDE",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.testTag("lcars_header_unpadded_ref"),
                        )
                        Text(
                            text = "LCARS TELEMETRY OVERRIDE",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier
                                .linkpointFocusableHeader(headerFocusRequester)
                                .testTag("lcars_header_padded"),
                        )
                    }
                }
            }
        }

        val expectedHorizontalDelta = AccessibleControlsDefaults.FOCUSABLE_HEADER_HORIZONTAL_PADDING * 2
        val expectedVerticalDelta = AccessibleControlsDefaults.FOCUSABLE_HEADER_VERTICAL_PADDING * 2

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            layoutDirection = direction
            composeRule.runOnIdle {
                headerFocusRequester.requestFocus()
            }
            composeRule.waitForIdle()

            val _ = composeRule
                .onNode(isHeading() and isFocusable())
                .assertIsFocused()

            val unpaddedBounds = composeRule
                .onNodeWithTag("lcars_header_unpadded_ref")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val paddedBounds = composeRule
                .onNodeWithTag("lcars_header_padded")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            val widthDelta = (paddedBounds.right - paddedBounds.left) - (unpaddedBounds.right - unpaddedBounds.left)
            val heightDelta = (paddedBounds.bottom - paddedBounds.top) - (unpaddedBounds.bottom - unpaddedBounds.top)

            assertEquals(
                "LCARS focusable header width delta in $direction must match 2x horizontal inset padding",
                expectedHorizontalDelta.value,
                widthDelta.value,
                1f,
            )
            assertEquals(
                "LCARS focusable header height delta in $direction must match 2x vertical inset padding",
                expectedVerticalDelta.value,
                heightDelta.value,
                1f,
            )
        }
    }

    @Test
    fun retroOsFocusableHeaderKeepsTextOutsideDottedHaloAtLargeFontInLtrAndRtl() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var layoutPack by mutableStateOf(LayoutPacks.RETRO_OS)
        val headerFocusRequester = FocusRequester()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                    Box(
                        modifier = Modifier
                            .testTag("focus_header_outer")
                            .linkpointFocusableHeader(headerFocusRequester),
                    ) {
                        Text(
                            text = "Ág",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.testTag("focus_header_content"),
                        )
                    }
                }
            }
        }

        for (pack in listOf(LayoutPacks.RETRO_OS, LayoutPacks.LCARS)) {
            for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnIdle {
                    layoutPack = pack
                    layoutDirection = direction
                }
                composeRule.waitForIdle()
                composeRule.runOnIdle { headerFocusRequester.requestFocus() }
                composeRule.waitForIdle()
                val outerNode = composeRule.onNodeWithTag("focus_header_outer", useUnmergedTree = true)
                val _ = outerNode.assertIsFocused()
                val outer = outerNode.getUnclippedBoundsInRoot()
                val text = composeRule.onNodeWithTag("focus_header_content", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                val expectedVertical = if (pack == LayoutPacks.RETRO_OS) 6f else 4f
                assertEquals("${pack.key} $direction clear left", 6f, (text.left - outer.left).value, 0.5f)
                assertEquals("${pack.key} $direction clear right", 6f, (outer.right - text.right).value, 0.5f)
                assertEquals("${pack.key} $direction clear top", expectedVertical, (text.top - outer.top).value, 0.5f)
                assertEquals("${pack.key} $direction clear bottom", expectedVertical, (outer.bottom - text.bottom).value, 0.5f)
            }
        }
    }

    @Test
    fun themedAlertDialogLcarsSpineMatchesHeaderInLtrRtlAndFallsBackWhenHeaderless() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var showIcon by mutableStateOf(false)
        var showTitle by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                    ThemedAlertDialog(
                        onDismissRequest = {},
                        icon = if (showIcon) {
                            { Icon(Icons.Filled.Close, contentDescription = null) }
                        } else {
                            null
                        },
                        title = if (showTitle) {
                            { Text("Update Available") }
                        } else {
                            null
                        },
                        text = { Text("A newer build is ready to install.") },
                        confirmButton = {
                            ThemedButton(onClick = {}) { Text("Install") }
                        },
                        playTransitionSound = false,
                    )
                }
            }
        }

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            composeRule.runOnIdle {
                layoutDirection = direction
                showIcon = false
                showTitle = true
            }
            composeRule.waitForIdle()
            val titleTopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
            assertNotNull("$direction title-only alert dialog must report topSweepBarHeight", titleTopSweep)
            assertTrue("$direction title-only topSweepBarHeight must be > 0.dp", titleTopSweep!! > 0.dp)

            composeRule.runOnIdle {
                showIcon = true
                showTitle = false
            }
            composeRule.waitForIdle()
            val iconTopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
            assertNotNull("$direction icon-only alert dialog must report topSweepBarHeight", iconTopSweep)
            assertTrue("$direction icon-only topSweepBarHeight must be > 0.dp", iconTopSweep!! > 0.dp)

            composeRule.runOnIdle {
                showIcon = false
                showTitle = false
            }
            composeRule.waitForIdle()
            val headerlessTopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
                .fetchSemanticsNode()
                .config
                .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
            assertNull("$direction headerless alert dialog must keep topSweepBarHeight null", headerlessTopSweep)
        }
    }

    @Test
    fun themedDialogLcarsSubtitleExcludedFromSpineAndHeaderSwitchUpdatesWithoutStaleHeight() {
        var headerMode by mutableStateOf("panel_chrome")
        var customHeaderHeightDp by mutableStateOf(96.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                ThemedDialog(
                    onDismissRequest = {},
                    headerContent = { style, focusRequester, handleDismiss ->
                        when (headerMode) {
                            "panel_chrome" -> PanelChromeHeader(
                                title = "LCARS TELEMETRY",
                                subtitle = "BELOW HEADER SUBTITLE LINE",
                                subtitleTestTag = "lcars_dialog_below_subtitle",
                                style = style,
                                accentColor = MaterialTheme.colorScheme.primary,
                                titleModifier = Modifier.linkpointFocusableHeader(focusRequester),
                                hasFocusableHeaderPadding = true,
                                onClose = handleDismiss,
                                showDividerAndBelowSubtitle = true,
                            )

                            "custom" -> Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(customHeaderHeightDp)
                                    .testTag("lcars_custom_header"),
                            )

                            else -> Box(modifier = Modifier)
                        }
                    },
                    playTransitionSound = false,
                ) {
                    Text("Dialog body content")
                }
            }
        }

        composeRule.waitForIdle()

        val spineBounds = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG).getUnclippedBoundsInRoot()
        val headerBarBounds = composeRule.onNodeWithTag("tool_panel_chrome_header_content").getUnclippedBoundsInRoot()
        val subtitleBounds = composeRule.onNodeWithTag("lcars_dialog_below_subtitle").getUnclippedBoundsInRoot()
        val panelChromeTopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
        val combinedHeaderAndSubtitleHeight = subtitleBounds.bottom - spineBounds.top
        assertNotNull("PanelChromeHeader dialog must report topSweepBarHeight", panelChromeTopSweep)
        assertEquals(
            "Standard ThemedDialog with below-header subtitle must report only PanelChromeHeader bar height",
            headerBarBounds.height.value,
            panelChromeTopSweep!!.value,
            1.5f,
        )
        assertTrue(
            "Standard ThemedDialog topSweepBarHeight ($panelChromeTopSweep) must exclude below-header subtitle ($combinedHeaderAndSubtitleHeight)",
            panelChromeTopSweep < combinedHeaderAndSubtitleHeight,
        )

        // Switch from self-reporting PanelChromeHeader to a custom 96.dp header.
        composeRule.runOnIdle {
            headerMode = "custom"
            customHeaderHeightDp = 96.dp
        }
        composeRule.waitForIdle()
        val custom96TopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
        assertNotNull("Custom header must report topSweepBarHeight after switching from PanelChromeHeader", custom96TopSweep)
        assertEquals("Custom 96.dp header height must be reported without stale PanelChromeHeader value", 96f, custom96TopSweep!!.value, 1.5f)

        // Dynamically resize custom header to 56.dp.
        composeRule.runOnIdle { customHeaderHeightDp = 56.dp }
        composeRule.waitForIdle()
        val custom56TopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
        assertNotNull("Resized custom header must report updated topSweepBarHeight", custom56TopSweep)
        assertEquals("Resized custom header must update to 56.dp", 56f, custom56TopSweep!!.value, 1.5f)

        // Switch to empty (0-height) header -> fallback stub (null).
        composeRule.runOnIdle { headerMode = "empty" }
        composeRule.waitForIdle()
        val emptyTopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
        assertNull("Empty header must reset topSweepBarHeight to null", emptyTopSweep)

        // Switch back to PanelChromeHeader -> bar-only height restored.
        composeRule.runOnIdle { headerMode = "panel_chrome" }
        composeRule.waitForIdle()
        val restoredPanelChromeTopSweep = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
            .fetchSemanticsNode()
            .config
            .getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
        assertNotNull("Restored PanelChromeHeader must report topSweepBarHeight", restoredPanelChromeTopSweep)
        assertEquals(
            "Restored PanelChromeHeader must match header bar height",
            headerBarBounds.height.value,
            restoredPanelChromeTopSweep!!.value,
            1.5f,
        )
    }

    @Test
    fun themedAlertDialogStringTitleAppliesPackCasingAndTalkBackContentDescription() {
        val rawTitle = "Linden Spend Guardrails"
        val cases = listOf(
            Triple(LayoutPacks.METRO, "linden spend guardrails", true),
            Triple(LayoutPacks.LCARS, "LINDEN SPEND GUARDRAILS", true),
            Triple(LayoutPacks.TERMINAL, "[ LINDEN SPEND GUARDRAILS ]", true),
            Triple(LayoutPacks.DEFAULT, "Linden Spend Guardrails", false),
        )
        var currentPack by mutableStateOf(cases.first().first)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = currentPack) {
                ThemedAlertDialog(
                    onDismissRequest = {},
                    title = rawTitle,
                    text = { Text("Confirm spending limits before continuing.") },
                    confirmButton = {
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier.testTag("string_alert_confirm"),
                        ) {
                            Text("Save")
                        }
                    },
                    dismissButton = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier.testTag("string_alert_cancel"),
                        ) {
                            Text("Cancel")
                        }
                    },
                    playTransitionSound = false,
                    focusKey = currentPack.key,
                )
            }
        }

        for ((pack, expectedFormattedTitle, expectContentDescriptionOverride) in cases) {
            composeRule.runOnIdle { currentPack = pack }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText(expectedFormattedTitle).assertIsDisplayed()
            val paneMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, rawTitle) and
                SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)
            val _ = composeRule.onNode(paneMatcher).assertExists()

            val headingNode = composeRule.onNode(isHeading() and isFocusable())
            val _ = headingNode.assertIsFocused()

            val headingConfig = headingNode.fetchSemanticsNode().config
            val contentDescriptions = headingConfig.getOrNull(SemanticsProperties.ContentDescription)
            if (expectContentDescriptionOverride) {
                assertEquals(
                    "Pack '${pack.key}' must set TalkBack contentDescription to raw title when formatted text differs",
                    listOf(rawTitle),
                    contentDescriptions,
                )
                val _ = composeRule.onNodeWithContentDescription(rawTitle).assertExists()
            } else {
                assertNull(
                    "Pack '${pack.key}' should not set redundant contentDescription when title is unchanged",
                    contentDescriptions,
                )
            }

            val stringConfirm = composeRule.onNodeWithTag("string_alert_confirm")
            assertTrue(
                "string_alert_confirm touch height must be >= 48.dp",
                with(composeRule.density) { stringConfirm.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
            val stringCancel = composeRule.onNodeWithTag("string_alert_cancel")
            assertTrue(
                "string_alert_cancel touch height must be >= 48.dp",
                with(composeRule.density) { stringCancel.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
            )
        }
    }
}
