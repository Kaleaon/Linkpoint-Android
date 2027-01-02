package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryGuardException
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TrashBlockedAction
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * In-world Gestures quick-play sheet: one-tap play / activate / deactivate rows plus
 * the link through to the canonical Gestures Manager under More. The sheet must not
 * grow manager controls (search, bulk, edit) of its own.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldGesturesSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleData(): Pair<List<ActiveGesture>, List<InventoryItem>> {
        val waveId = UUID.randomUUID()
        val clapId = UUID.randomUUID()
        val active = listOf(
            ActiveGesture(
                itemId = waveId,
                assetId = UUID.randomUUID(),
                name = "Dance Wave",
                trigger = "/wave",
                replaceWith = "waves enthusiastically",
                steps = listOf(GestureStep.Chat("Hi!")),
                loaded = true,
            ),
        )
        val inv = listOf(
            InventoryItem(
                id = waveId,
                parentId = UUID.randomUUID(),
                name = "Dance Wave",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "",
                assetId = active[0].assetId,
            ),
            InventoryItem(
                id = clapId,
                parentId = UUID.randomUUID(),
                name = "Quiet Clap",
                assetType = InventoryActionLogic.ASSET_GESTURE,
                invType = 20,
                description = "Gentle applause",
                assetId = UUID.randomUUID(),
            ),
        )
        return active to inv
    }

    @Test
    fun quickPlayRowsInvokeCallbacksAndManagerLink() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val clapId = inv[1].id
        var playedActive: UUID? = null
        var playedInventory: UUID? = null
        var activated: UUID? = null
        var deactivated: UUID? = null
        var managerOpened = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    onPlayActive = { playedActive = it.itemId },
                    onPlayInventory = { playedInventory = it.id },
                    onActivate = { activated = it.id },
                    onDeactivate = { deactivated = it },
                    onOpenManager = { managerOpened = true },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Active Gestures (1)").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Inventory Gestures (2)").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("world_gesture_play_$waveId")
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        assertEquals(waveId, playedActive)

        val _ = composeRule.onNodeWithTag("world_gesture_item_play_$clapId").performClick()
        assertEquals(clapId, playedInventory)

        // Inactive inventory gesture activates; the active one deactivates.
        val _ = composeRule.onNodeWithTag("world_gesture_item_toggle_$clapId").performClick()
        assertEquals(clapId, activated)
        val _ = composeRule.onNodeWithTag("world_gesture_deactivate_$waveId").performClick()
        assertEquals(waveId, deactivated)

        val _ = composeRule.onNodeWithTag("world_gestures_open_manager")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(managerOpened)
    }

    @Test
    fun disabledGesturesShowBannerAndDisablePlay() {
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val clapId = inv[1].id

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    gesturesEnabled = false,
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_disabled_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gesture_play_$waveId").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("world_gesture_item_play_$clapId").assertIsNotEnabled()
        // Activation state stays manageable while playback is paused.
        val _ = composeRule.onNodeWithTag("world_gesture_item_toggle_$clapId").assertIsEnabled()
    }

    @Test
    fun emptyStateExplainsWhereGesturesComeFrom() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = emptyList(),
                    inventoryGestures = emptyList(),
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Active Gestures (0)").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "No active gestures yet. Activate a gesture from your inventory below.",
        ).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Inventory Gestures (0)").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gestures_open_manager").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun modeBarWrapsAllThreeChipsWithoutClippingAt320dpAnd2xFontScale() {
        val (active, inv) = sampleData()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                ) {
                    Box(modifier = Modifier.width(320.dp)) {
                        WorldGesturesSheetContent(
                            activeGestures = active,
                            inventoryGestures = inv,
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_mode_bar").assertIsDisplayed()
        val soundboardBounds = composeRule.onNodeWithTag("world_gestures_mode_soundboard")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("world_gestures_mode_list")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val quickBounds = composeRule.onNodeWithTag("world_gestures_quick_strip_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Soundboard chip ($soundboardBounds) to stay unclipped within 320.dp",
            soundboardBounds.right <= 320.dp + 1.dp,
        )
        assertTrue(
            "Expected List chip ($listBounds) to stay unclipped within 320.dp",
            listBounds.right <= 320.dp + 1.dp,
        )
        assertTrue(
            "Expected Quick bar chip ($quickBounds) to stay unclipped within 320.dp",
            quickBounds.right <= 320.dp + 1.dp,
        )
        assertTrue(
            "Expected Soundboard ($soundboardBounds) and List ($listBounds) chips not to overlap horizontally",
            listBounds.left >= soundboardBounds.right - 1.dp || listBounds.top >= soundboardBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected List ($listBounds) and Quick bar ($quickBounds) chips not to overlap horizontally",
            quickBounds.left >= listBounds.right - 1.dp || quickBounds.top >= listBounds.bottom - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun modeBarWrapsQuickBarOntoSecondRowWhenWidthCannotFitThreeChips() {
        val (active, inv) = sampleData()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(200.dp)) {
                    WorldGesturesSheetContent(
                        activeGestures = active,
                        inventoryGestures = inv,
                        embeddedInSheet = true,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val soundboardBounds = composeRule.onNodeWithTag("world_gestures_mode_soundboard")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val quickBounds = composeRule.onNodeWithTag("world_gestures_quick_strip_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Quick bar ($quickBounds) to wrap below Soundboard ($soundboardBounds) when width is 200.dp",
            quickBounds.top >= soundboardBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Quick bar ($quickBounds) to remain unclipped within 200.dp",
            quickBounds.right <= 200.dp + 1.dp,
        )
    }

    // Mirror c1172 / iOS s2097: world-gestures status error is a
    // ThemedInline ERROR banner (assertive, no bottom action),
    // dismissible via its trailing action, tag kept.
    @Test
    fun actionErrorBannerDisplaysAndDismissesCleanly() {
        val (active, inv) = sampleData()
        var errorMessage by mutableStateOf<String?>("Could not play gesture.")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldGesturesSheetContent(
                    activeGestures = active,
                    inventoryGestures = inv,
                    actionError = errorMessage,
                    onDismissActionError = { errorMessage = null },
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Could not play gesture.").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_gestures_action_error_dismiss").performClick()
        composeRule.onNodeWithTag("world_gestures_action_error_banner").assertDoesNotExist()
    }

    @Test
    fun sheetMapsDisconnectTrashedItemAndNullMessageErrorsToLocalizedBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val (active, inv) = sampleData()
        val waveId = active[0].itemId
        val clapItem = inv[1]
        val rootId = UUID.randomUUID()
        val gesturesFolderId = UUID.randomUUID()
        val seededInvItems = inv.map { it.copy(parentId = gesturesFolderId) }
        seedSessionGestures(
            session = app.host.session,
            active = active,
            inventory = InventoryState(
                rootId = rootId,
                folders = mapOf(
                    rootId to InventoryFolder(id = rootId, parentId = null, name = "My Inventory", typeDefault = 8, version = 1),
                    gesturesFolderId to InventoryFolder(id = gesturesFolderId, parentId = rootId, name = "Gestures", typeDefault = 21, version = 1),
                ),
                items = mapOf(gesturesFolderId to seededInvItems),
                loaded = setOf(rootId, gesturesFolderId),
            ),
        )
        app.host.setGesturesEnabled(true)

        var mode by mutableStateOf("disconnect")
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                when (mode) {
                    "disconnect" -> WorldGesturesSheet(
                        host = app.host,
                        onOpenManager = {},
                        embeddedInSheet = true,
                    )

                    "trashed" -> WorldGesturesSheet(
                        host = app.host,
                        onOpenManager = {},
                        embeddedInSheet = true,
                        playInventoryAction = { item ->
                            throw InventoryGuardException(
                                noticeReason = SessionNoticeReason.ItemInTrashBeforeAction(
                                    itemName = item.name,
                                    action = TrashBlockedAction.PLAY_GESTURE,
                                ),
                                message = "Restore \"${item.name}\" from Trash before playing it.",
                            )
                        },
                    )

                    else -> WorldGesturesSheet(
                        host = app.host,
                        onOpenManager = {},
                        embeddedInSheet = true,
                        playActiveAction = { throw IllegalStateException() },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1) Disconnected session maps raw "Not connected to Second Life" to localized core_notice_not_connected.
        val _ = composeRule.onNodeWithTag("world_gestures_mode_list").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_play_$waveId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Not connected to a simulator.").assertIsDisplayed()
        composeRule.onNodeWithText("Not connected to Second Life").assertDoesNotExist()

        // 2) InventoryGuardException maps to localized ItemInTrashBeforeAction copy.
        composeRule.runOnUiThread { mode = "trashed" }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_mode_list").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_item_play_${clapItem.id}").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(
            "Cannot play gesture ${clapItem.name} while it is in Trash.",
        ).assertIsDisplayed()

        // 3) Null-message exception falls back to R.string.core_error_generic instead of disappearing silently.
        composeRule.runOnUiThread { mode = "null_message" }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_mode_list").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gesture_play_$waveId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_gestures_action_error_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Something went wrong. Please try again.").assertIsDisplayed()
    }

    @Suppress("UNCHECKED_CAST")
    private fun seedSessionGestures(
        session: ViewerSession,
        active: List<ActiveGesture>,
        inventory: InventoryState,
    ) {
        val activeField = ViewerSession::class.java.getDeclaredField("_activeGestures")
        activeField.isAccessible = true
        (activeField.get(session) as MutableStateFlow<List<ActiveGesture>>).value = active

        val invField = ViewerSession::class.java.getDeclaredField("_inventory")
        invField.isAccessible = true
        (invField.get(session) as MutableStateFlow<InventoryState>).value = inventory
    }
}
