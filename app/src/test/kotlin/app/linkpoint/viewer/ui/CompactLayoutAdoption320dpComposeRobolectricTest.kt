package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.CompanionAltState
import app.linkpoint.viewer.CompanionInboxItem
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.RoleplayPersona
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

/**
 * Verifies compact-layout primitive adoption on a `320x533dp` flip-phone viewport across
 * [McpControlCenterScreen], [PersonaStudioSheet], [ChatLogHistorySheet], [AltMonitorSheetContent],
 * and [PostUnpackTriageSheet].
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h533dp")
class CompactLayoutAdoption320dpComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val maxSheetHeightDp = 533.dp * 0.85f + 1.dp

    @Test
    fun mcpControlCenterStacksAppFunctionsBadgeAndTokenActionRowsAt320dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setExternalRoutineIntentEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                McpControlCenterScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // AppFunctions card: synced-count badge stacks below the title at 320dp.
        val _ = composeRule.onNodeWithTag("mcp_control_center_list")
            .performScrollToNode(hasTestTag("mcp_app_functions_card"))
        composeRule.waitForIdle()
        val appFunctionsTitleBounds = composeRule
            .onNodeWithText("On-Device AI Agents (AppFunctions)")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val appFunctionsBadgeBounds = composeRule
            .onNodeWithTag("mcp_app_functions_synced_count")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected AppFunctions synced badge (${appFunctionsBadgeBounds.top}) to stack below title (${appFunctionsTitleBounds.bottom}) at 320dp",
            appFunctionsBadgeBounds.top >= appFunctionsTitleBounds.bottom - 1.dp,
        )

        // Bearer token action row: Reveal and Rotate buttons stack vertically with >= 48dp touch targets.
        scrollNodeIntoViewport("mcp_control_center_list", "mcp_rotate_token_button")
        val revealBounds = composeRule.onNodeWithTag("mcp_reveal_token_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val rotateBounds = composeRule.onNodeWithTag("mcp_rotate_token_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Rotate Token button (${rotateBounds.top}) to stack below Reveal Token button (${revealBounds.bottom}) at 320dp",
            rotateBounds.top >= revealBounds.bottom - 1.dp,
        )

        // External routine intent card: Copy and Rotate buttons stack vertically with >= 48dp touch targets.
        scrollNodeIntoViewport("mcp_control_center_list", "mcp_external_routine_intent_rotate")
        val copyBounds = composeRule.onNodeWithTag("mcp_external_routine_intent_copy")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val intentRotateBounds = composeRule.onNodeWithTag("mcp_external_routine_intent_rotate")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected External Routine Rotate button (${intentRotateBounds.top}) to stack below Copy button (${copyBounds.bottom}) at 320dp",
            intentRotateBounds.top >= copyBounds.bottom - 1.dp,
        )
    }

    private fun scrollNodeIntoViewport(listTag: String, targetTag: String) {
        val _ = composeRule.onNodeWithTag(listTag).performScrollToNode(hasTestTag(targetTag))
        composeRule.waitForIdle()
        repeat(8) {
            val bounds = composeRule.onNodeWithTag(targetTag).getUnclippedBoundsInRoot()
            if (bounds.top >= 0.dp && bounds.bottom <= 533.dp) return
            val _ = composeRule.onNodeWithTag(listTag).performTouchInput {
                swipeUp(
                    startY = centerY + (height * 0.25f),
                    endY = centerY - (height * 0.25f),
                    durationMillis = 300L,
                )
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun personaStudioSheetFitsViewportAndStacksHeaderActionsAt320dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.saveRoleplayPersona(RoleplayPersona(id = "p-1", displayName = "Captain Lyra"))
        host.saveRoleplayPersona(RoleplayPersona(id = "p-2", displayName = "Archivist Vex"))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PersonaStudioSheet(
                    host = host,
                    onDismiss = {},
                    onOpenIcLogExport = {},
                )
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Persona Studio")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val exportBounds = composeRule.onNodeWithTag("persona_studio_export_ic_log")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val newBounds = composeRule.onNodeWithTag("persona_studio_new_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val listBounds = composeRule.onNodeWithTag("persona_studio_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Export IC Log button (${exportBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            exportBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected + New button (${newBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            newBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected PersonaStudioSheet list to receive positive scrollable height, got ${listBounds.height}",
            listBounds.height > 0.dp,
        )
        assertTrue(
            "Expected PersonaStudioSheet list bottom (${listBounds.bottom}) to fit within 533dp viewport",
            listBounds.bottom <= 533.dp + 1.dp,
        )
    }

    @Test
    fun chatLogHistorySheetFitsViewportAndStacksHeaderButtonsAt320dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatLogHistorySheet(
                    host = host,
                    onDismiss = {},
                )
            }
        }
        composeRule.waitForIdle()

        val titleBounds = composeRule.onNodeWithText("Chat & IM Logs")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val saveBounds = composeRule.onNodeWithTag("chat_logs_save_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val shareBounds = composeRule.onNodeWithTag("chat_logs_share_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val clearBounds = composeRule.onNodeWithTag("chat_logs_clear_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("chat_logs_body_list")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected Save button (${saveBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            saveBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Share button (${shareBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            shareBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Clear button (${clearBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            clearBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected ChatLogHistorySheet scrollable body to have positive height, got ${bodyBounds.height}",
            bodyBounds.height > 0.dp,
        )
        assertTrue(
            "Expected ChatLogHistorySheet body bottom (${bodyBounds.bottom}) to fit within 533dp viewport",
            bodyBounds.bottom <= 533.dp + 1.dp,
        )
    }

    @Test
    fun altMonitorSheetContentFitsViewportAndStacksHeadlineActionsAt320dp() {
        val lunaId = UUID.randomUUID()
        val ariaProfile = SavedAccountProfile(
            gridKey = Grid.AGNI.key,
            gridLabel = Grid.AGNI.label,
            residentName = "Aria.Trader",
            startLocation = "last",
        )
        val alts = listOf(
            CompanionAltState(
                accountScope = ariaProfile.normalizedIdentity(),
                profile = ariaProfile,
                gridLabel = Grid.AGNI.label,
                connectionState = ConnectionState.CONNECTED,
                unreadCount = 2,
                selectedReplyPeerId = lunaId,
                selectedReplyPeerName = "Luna.Sterling",
                items = listOf(
                    CompanionInboxItem.Payment(
                        notice = PaymentNotice(
                            id = 501L,
                            direction = PaymentDirection.INCOMING,
                            status = PaymentStatus.RECEIVED,
                            targetId = UUID.randomUUID(),
                            targetName = "Marcus.Vane",
                            isResident = true,
                            amount = 1500,
                            description = "Purchased Cybernetic Wing Pack",
                            timestampMs = System.currentTimeMillis() - 60_000L,
                        ),
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AltMonitorSheetContent(
                    alts = alts,
                    selectedAccountScope = alts.first().accountScope,
                    onSelectAlt = {},
                    onManageAlts = {},
                    onClose = {},
                    onPromoteTo3d = {},
                    onDisconnect = {},
                    onAcceptOffer = { _, _ -> true },
                    onDeclineOffer = { _, _ -> true },
                    onSelectReplyPeer = { _, _, _ -> },
                    onSendReply = { _, _, _, _ -> true },
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("alt_monitor_sheet_content")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("alt_monitor_header_title")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val manageBounds = composeRule.onNodeWithTag("alt_monitor_manage_alts_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("alt_monitor_close_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val feedBounds = composeRule.onNodeWithTag("alt_monitor_inbox_feed")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("alt_monitor_composer_bar").assertIsDisplayed()

        assertTrue(
            "Expected AltMonitorSheet height (${sheetBounds.height}) <= $maxSheetHeightDp",
            sheetBounds.height <= maxSheetHeightDp,
        )
        assertTrue(
            "Expected Manage Alts (${manageBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            manageBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected Close button (${closeBounds.top}) to stack below title (${titleBounds.bottom}) at 320dp",
            closeBounds.top >= titleBounds.bottom - 1.dp,
        )
        assertTrue(
            "Expected AltMonitor inbox feed to have positive height, got ${feedBounds.height}",
            feedBounds.height > 0.dp,
        )
    }

    @Test
    fun postUnpackTriageSheetFitsViewportAndStacksFooterButtonsAt320dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val clothingId = UUID.fromString("20000000-0000-4000-8000-000000000005")
        val trashId = UUID.fromString("20000000-0000-4000-8000-000000000014")
        val receivedId = UUID.fromString("20000000-0000-4000-8000-000000000050")
        val unpackedFolderId = UUID.fromString("20000000-0000-4000-8000-000000000100")
        val landmarkId = UUID.fromString("20000000-0000-4000-8000-000000000201")

        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                receivedId to InventoryFolder(receivedId, rootId, "Received Items", 50, 1),
                unpackedFolderId to InventoryFolder(unpackedFolderId, receivedId, "Cyber Jacket Box", -1, 1),
            ),
            items = linkedMapOf(
                unpackedFolderId to listOf(
                    InventoryItem(
                        id = landmarkId,
                        parentId = unpackedFolderId,
                        name = "Mainstore Landmark",
                        assetType = 3,
                        invType = 3,
                        description = "",
                        assetId = landmarkId,
                        ownerMask = InventoryItem.PERM_ALL,
                    ),
                ),
            ),
            loaded = setOf(rootId, clothingId, trashId, receivedId, unpackedFolderId),
        )
        setInventory(host.session, state)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PostUnpackTriageSheet(
                    host = host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = null,
                    onDismiss = {},
                    onCompleted = {},
                    undoExecutor = NoOpUndoExecutor { host.session.inventory.value },
                )
            }
        }
        composeRule.waitForIdle()

        val sheetBounds = composeRule.onNodeWithTag("post_unpack_triage_sheet")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bodyBounds = composeRule.onNodeWithTag("post_unpack_triage_body")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Expected PostUnpackTriageSheet height (${sheetBounds.height}) <= $maxSheetHeightDp",
            sheetBounds.height <= maxSheetHeightDp,
        )
        assertTrue(
            "Expected PostUnpackTriageSheet body to have positive height, got ${bodyBounds.height}",
            bodyBounds.height > 0.dp,
        )

        val confirmBounds = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        val cancelBounds = composeRule.onNodeWithTag("post_unpack_triage_cancel")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Confirm button (${confirmBounds.top}) to stack below Cancel button (${cancelBounds.bottom}) at 320dp",
            confirmBounds.top >= cancelBounds.bottom - 1.dp,
        )
    }

    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private class NoOpUndoExecutor(
        private val invProvider: () -> InventoryState,
    ) : InventoryUndoExecutor {
        override fun currentInventory(): InventoryState = invProvider()
        override suspend fun renameFolder(folderId: UUID, newName: String) = Unit
        override suspend fun renameItem(itemId: UUID, newName: String) = Unit
        override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) = Unit
        override suspend fun moveItem(itemId: UUID, destinationFolderId: UUID) = Unit
        override suspend fun moveBulk(folderIds: List<UUID>, itemIds: List<UUID>, destinationFolderId: UUID) = BulkInventoryResult(succeeded = 0, failed = 0)
        override suspend fun trashFolder(folderId: UUID) = Unit
        override suspend fun trashItem(itemId: UUID) = Unit
        override suspend fun trashBulk(folderIds: List<UUID>, itemIds: List<UUID>) = BulkInventoryResult(succeeded = 0, failed = 0)
        override suspend fun restoreFolderFromTrash(folderId: UUID): UUID = folderId
        override suspend fun restoreFromTrash(itemId: UUID): UUID = itemId
        override suspend fun restoreBulkFromTrash(folderIds: List<UUID>, itemIds: List<UUID>) = BulkInventoryResult(succeeded = 0, failed = 0)
    }
}
