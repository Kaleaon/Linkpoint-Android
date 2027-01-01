package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotecardEditorFindReplaceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureInventoryR.string.commerce_notecard_new_title
            },
            pluralProvider = { name ->
                val id = app.resources.getIdentifier(name, "plurals", app.packageName)
                if (id != 0) id else FeatureInventoryR.plurals.commerce_notecard_body_too_large
            },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @After
    fun resetResourceBridge() {
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { 0 },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    private fun sampleItem(): InventoryItem = InventoryItem(
        id = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"),
        parentId = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb"),
        name = "Vendor_Config_v3",
        assetType = InventoryActionLogic.ASSET_NOTECARD,
        invType = 7,
        description = "",
        assetId = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc"),
        ownerMask = InventoryPermissions.PERM_CMT,
        baseMask = InventoryPermissions.PERM_CMT,
    )

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun findAndReplaceUpdatesSelectionPreservesEmbeddedTokensAndSupportsShortcuts() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val marker0 = String(Character.toChars(0x100000))
            val embedded = listOf(
                NotecardEmbeddedItem(
                    extCharIndex = 0,
                    itemId = UUID.fromString("11111111-1111-4111-8111-111111111111"),
                    name = "Store channel_id Landmark",
                    assetType = 3,
                    invType = 3,
                ),
            )
            val initialRawBody = "channel_id = -84210\n$marker0\nowner_channel_id = -84211\nfallback_channel_id = -84212"
            val dismissed = AtomicBoolean(false)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardEditorDialog(
                        host = host,
                        mode = NotecardEditMode.Edit(
                            item = sampleItem(),
                            initialText = initialRawBody,
                            embeddedItems = embedded,
                            embeddedItemCount = embedded.size,
                        ),
                        onSaved = {},
                        onDismiss = { dismissed.set(true) },
                    )
                }
            }
            composeRule.waitForIdle()

            // Open Find & Replace via header Search button.
            val searchBtn = composeRule.onNodeWithTag("notecard_editor_search_button")
            val _ = searchBtn.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val _ = searchBtn.performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_find_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("notecard_editor_replace_button").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("notecard_editor_replace_all_button").assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

            // Search for "channel_id" -> 3 non-token matches (skips "channel_id" inside embedded token).
            composeRule.onNodeWithTag("notecard_editor_find_input").performTextInput("channel_id")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("notecard_editor_find_counter").assertTextContains("1 / 3")

            // Verify body editor selection jumped to first match (0..10).
            val bodyNode = composeRule.onNodeWithTag("notecard_editor_body_input")
            val selectionAfterFind = bodyNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange)
            assertEquals(TextRange(0, 10), selectionAfterFind)

            // Enter replacement text and replace active match once.
            composeRule.onNodeWithTag("notecard_editor_replace_input").performTextInput("broadcast_ch")
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("notecard_editor_replace_button").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_find_counter").assertTextContains("1 / 2")
            val textAfterSingleReplace = bodyNode.fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            assertTrue(textAfterSingleReplace.startsWith("broadcast_ch = -84210"))
            assertTrue(textAfterSingleReplace.contains("[[Embedded #0: Store channel_id Landmark]]"))

            // Replace All updates remaining non-token occurrences while keeping the embedded token intact.
            val _ = composeRule.onNodeWithTag("notecard_editor_replace_all_button").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_find_counter").assertTextContains("0 / 0")
            val textAfterReplaceAll = bodyNode.fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            assertTrue(textAfterReplaceAll.contains("owner_broadcast_ch = -84211"))
            assertTrue(textAfterReplaceAll.contains("fallback_broadcast_ch = -84212"))
            assertTrue(textAfterReplaceAll.contains("[[Embedded #0: Store channel_id Landmark]]"))

            // Escape closes find bar without dismissing the editor dialog.
            val _ = composeRule.onNodeWithTag("notecard_editor_find_input").performKeyInput {
                pressKey(Key.Escape)
            }
            composeRule.waitForIdle()
            assertFalse(dismissed.get())
            assertEquals(0, composeRule.onAllNodesWithTag("notecard_editor_find_bar").fetchSemanticsNodes().size)

            // Ctrl+F from focused editor body re-opens the find bar.
            val _ = bodyNode.requestFocus()
            composeRule.waitForIdle()
            val _ = bodyNode.performKeyPress(
                ComposeKeyEvent(
                    AndroidKeyEvent(
                        0L,
                        0L,
                        AndroidKeyEvent.ACTION_DOWN,
                        AndroidKeyEvent.KEYCODE_F,
                        0,
                        AndroidKeyEvent.META_CTRL_ON,
                    ),
                ),
            )
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("notecard_editor_find_bar").assertIsDisplayed()
        } finally {
            host.close()
        }
    }

    @Test
    fun replaceAllExceedingMaxUtf8BytesSurfacesSizeErrorBannerWithoutMutatingBody() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            val initialBody = "x".repeat(20_000)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    NotecardEditorDialog(
                        host = host,
                        mode = NotecardEditMode.Edit(
                            item = sampleItem(),
                            initialText = initialBody,
                        ),
                        onSaved = {},
                        onDismiss = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_search_button").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("notecard_editor_find_input").performTextInput("x")
            composeRule.onNodeWithTag("notecard_editor_replace_input").performTextInput("1234")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_replace_all_button").performClick()
            composeRule.waitForIdle()

            // Size error banner must appear and original body must remain intact.
            val _ = composeRule.onNodeWithTag("notecard_editor_size_error")
                .performScrollTo()
                .assertIsDisplayed()
            val bodyText = composeRule.onNodeWithTag("notecard_editor_body_input")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            assertEquals(initialBody.length, bodyText.length)
            assertTrue(NotecardParser.utf8ByteCount(bodyText) <= NotecardParser.MAX_NOTECARD_BODY_BYTES)
        } finally {
            host.close()
        }
    }

    @Test
    fun narrowViewportStacksFindReplaceControlsWithMinimumTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val host = ViewerHost(app)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(340.dp)) {
                        NotecardEditorDialog(
                            host = host,
                            mode = NotecardEditMode.Edit(
                                item = sampleItem(),
                                initialText = "alpha beta alpha",
                            ),
                            onSaved = {},
                            onDismiss = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_search_button").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("notecard_editor_find_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("notecard_editor_find_match_case").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("notecard_editor_find_prev").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("notecard_editor_find_next").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("notecard_editor_find_close").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("notecard_editor_replace_button").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("notecard_editor_replace_all_button").assertHeightIsAtLeast(48.dp)
        } finally {
            host.close()
        }
    }
}
