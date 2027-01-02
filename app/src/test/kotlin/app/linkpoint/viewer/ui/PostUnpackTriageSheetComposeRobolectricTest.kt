package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.BoxUnpackCoordinator
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.TryOnPostSessionHandoff
import app.linkpoint.viewer.TryOnSandboxController
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PostUnpackTriageSheetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val clothingId = UUID.fromString("10000000-0000-4000-8000-000000000005")
    private val trashId = UUID.fromString("10000000-0000-4000-8000-000000000014")
    private val receivedId = UUID.fromString("10000000-0000-4000-8000-000000000050")
    private val unpackedFolderId = UUID.fromString("10000000-0000-4000-8000-000000000100")

    private fun setInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = state
    }

    private fun setConnectionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as MutableStateFlow<ConnectionState>
        flow.value = state
    }

    private fun setTryOnHandoff(host: ViewerHost, handoff: TryOnPostSessionHandoff?) {
        val controllerField = ViewerHost::class.java.getDeclaredField("tryOnSandboxController")
        controllerField.isAccessible = true
        val controller = controllerField.get(host) as TryOnSandboxController
        val handoffField = TryOnSandboxController::class.java.getDeclaredField("_handoff")
        handoffField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = handoffField.get(controller) as MutableStateFlow<TryOnPostSessionHandoff?>
        flow.value = handoff
    }

    private fun setUnpackProgress(host: ViewerHost, state: UnpackProgressState) {
        val domainField = ViewerHost::class.java.getDeclaredField("inventoryAppearanceDomain")
        domainField.isAccessible = true
        val domain = domainField.get(host)
        val coordField = domain.javaClass.getDeclaredField("boxUnpackCoordinator")
        coordField.isAccessible = true
        val coordinator = coordField.get(domain) as BoxUnpackCoordinator
        val progressField = BoxUnpackCoordinator::class.java.getDeclaredField("_unpackProgress")
        progressField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = progressField.get(coordinator) as MutableStateFlow<UnpackProgressState>
        flow.value = state
    }

    private fun item(
        id: UUID,
        name: String,
        assetType: Int,
        parentId: UUID = unpackedFolderId,
        canCopy: Boolean = true,
    ): InventoryItem = InventoryItem(
        id = id,
        parentId = parentId,
        name = name,
        assetType = assetType,
        invType = assetType,
        description = "",
        assetId = id,
        ownerMask = if (canCopy) InventoryItem.PERM_ALL else InventoryItem.PERM_TRANSFER,
    )

    private fun baseInventory(
        unpackedItems: List<InventoryItem> = emptyList(),
        receivedItems: List<InventoryItem> = emptyList(),
        userProtectedFolderIds: Set<UUID> = emptySet(),
    ): InventoryState {
        val folders = linkedMapOf(
            rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            clothingId to InventoryFolder(clothingId, rootId, "Clothing", 5, 1),
            trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
            receivedId to InventoryFolder(receivedId, rootId, "Received Items", 50, 1),
            unpackedFolderId to InventoryFolder(unpackedFolderId, receivedId, "Cyber Jacket Box", -1, 1),
        )
        val items = linkedMapOf<UUID, List<InventoryItem>>()
        if (unpackedItems.isNotEmpty()) {
            items[unpackedFolderId] = unpackedItems
        }
        if (receivedItems.isNotEmpty()) {
            items[receivedId] = receivedItems
        }
        return InventoryState(
            rootId = rootId,
            folders = folders,
            items = items,
            loaded = folders.keys.toSet(),
            userProtectedFolderIds = userProtectedFolderIds,
        )
    }

    private open class NoOpUndoExecutor(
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
        override suspend fun restoreFolderFromTrash(folderId: UUID): UUID = UUID(0, 0)
        override suspend fun restoreFromTrash(itemId: UUID): UUID = UUID(0, 0)
        override suspend fun restoreBulkFromTrash(folderIds: List<UUID>, itemIds: List<UUID>) = BulkInventoryResult(succeeded = 0, failed = 0)
    }

    @Test
    fun postUnpackTriageSheetAppliesLateSyncedDefaultsWhilePreservingManualToggles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        val landmark1 = item(UUID.fromString("10000000-0000-4000-8000-000000000201"), "Initial Landmark", 3, canCopy = true)
        val wearable1 = item(UUID.fromString("10000000-0000-4000-8000-000000000202"), "Cyber Jacket", 5, canCopy = true)
        val lateNotecard = item(UUID.fromString("10000000-0000-4000-8000-000000000203"), "Late Styling Guide", 7, canCopy = true)
        val lateNoCopyLandmark = item(UUID.fromString("10000000-0000-4000-8000-000000000204"), "Rare No-Copy LM", 3, canCopy = false)
        val lateSourceBox = item(
            UUID.fromString("10000000-0000-4000-8000-000000000205"),
            "Cyber Jacket Box",
            6,
            parentId = receivedId,
            canCopy = true,
        )

        setInventory(host.session, baseInventory(unpackedItems = listOf(landmark1, wearable1)))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                PostUnpackTriageSheet(
                    host = host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = lateSourceBox.id,
                    onDismiss = {},
                    onCompleted = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Initial defaults: copyable landmark is ON, wearable is OFF
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${landmark1.id}").performScrollTo().assertIsOn()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${wearable1.id}").performScrollTo().assertIsOff()

        // User manually unchecks landmark1 and checks wearable1
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${landmark1.id}").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${wearable1.id}").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${landmark1.id}").assertIsOff()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${wearable1.id}").assertIsOn()

        // Late-synced items and copyable spent box arrive
        setInventory(
            host.session,
            baseInventory(
                unpackedItems = listOf(landmark1, wearable1, lateNotecard, lateNoCopyLandmark),
                receivedItems = listOf(lateSourceBox),
            ),
        )
        composeRule.waitForIdle()

        // Manual toggles preserved
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${landmark1.id}").performScrollTo().assertIsOff()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${wearable1.id}").performScrollTo().assertIsOn()
        // Late-synced copyable clutter and spent box receive defaults; no-copy clutter stays OFF
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${lateNotecard.id}").performScrollTo().assertIsOn()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${lateNoCopyLandmark.id}").performScrollTo().assertIsOff()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_spent_box_checkbox").performScrollTo().assertIsOn()
    }

    @Test
    fun postUnpackTriageSheetDoesNotCallOnDismissDuringCompositionWhenPlanIsNull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setInventory(host.session, InventoryState())

        var inComposition = false
        var dismissedDuringComposition = false
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                inComposition = true
                PostUnpackTriageSheet(
                    host = host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = null,
                    onDismiss = {
                        if (inComposition) {
                            dismissedDuringComposition = true
                        }
                        dismissCount += 1
                    },
                    onCompleted = {},
                )
                inComposition = false
            }
        }
        composeRule.waitForIdle()

        assertFalse("onDismiss must not be invoked directly during composition", dismissedDuringComposition)
        assertEquals("LaunchedEffect should dismiss once when plan is null", 1, dismissCount)
    }

    @Test
    fun postUnpackTriageSheetShowsErrorWithoutDismissingOnTotalFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setConnectionState(host.session, ConnectionState.CONNECTED)
        setInventory(host.session, baseInventory(userProtectedFolderIds = setOf(unpackedFolderId)))

        var completedCalled = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                PostUnpackTriageSheet(
                    host = host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = null,
                    onDismiss = {},
                    onCompleted = { completedCalled = true },
                    undoExecutor = NoOpUndoExecutor { host.session.inventory.value },
                )
            }
        }
        composeRule.waitForIdle()
        // Re-apply protected folder IDs in case ViewerHost's CONNECTED collector synced empty prefs.
        host.session.setUserProtectedFolderIds(setOf(unpackedFolderId))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("post_unpack_triage_suggest_5").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertFalse("Sheet must not complete silently when entire batch fails", completedCalled)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_error").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Protected folder", substring = true).assertIsDisplayed()
    }

    @Test
    fun tryOnSandboxUiDisplaysErrorInsteadOfDismissingWhenKeepAndFileFailsOrThrows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setInventory(host.session, baseInventory(userProtectedFolderIds = setOf(unpackedFolderId)))
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.KeepAndFile(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
            ),
        )

        val throwingExecutor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID): Unit = throw IllegalStateException("Move RPC timed out")
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = throwingExecutor)
            }
        }
        composeRule.waitForIdle()

        // Zero-success pre-check failure (user-protected folder)
        val _ = composeRule.onNodeWithText("Clothing").performClick()
        composeRule.waitForIdle()

        assertNotNull("Keep & File handoff must remain open on zero-success failure", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_keep_file_folder_picker").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Protected folder", substring = true).assertIsDisplayed()

        // Unprotect folder and retry against throwing executor
        setInventory(host.session, baseInventory(userProtectedFolderIds = emptySet()))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Clothing").performClick()
        composeRule.waitForIdle()

        assertNotNull("Keep & File handoff must remain open when moveFolder throws", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.core_error_timeout), substring = true).assertIsDisplayed()

        host.dismissTryOnHandoff()
    }

    @Test
    fun tryOnSandboxUiDisplaysErrorInsteadOfDismissingWhenTrashDemoFailsOrThrows() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setInventory(host.session, baseInventory(userProtectedFolderIds = setOf(unpackedFolderId)))
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.RevertTrashPrompt(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
            ),
        )

        val throwingExecutor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun trashFolder(folderId: UUID): Unit = throw IllegalStateException("Trash RPC timed out")
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = throwingExecutor)
            }
        }
        composeRule.waitForIdle()

        // Zero-success pre-check failure (user-protected folder)
        val _ = composeRule.onNodeWithTag("try_on_revert_trash_button").performClick()
        composeRule.waitForIdle()

        assertNotNull("Trash Demo handoff must remain open on zero-success failure", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Protected folder", substring = true).assertIsDisplayed()

        // Unprotect folder and retry against throwing executor
        setInventory(host.session, baseInventory(userProtectedFolderIds = emptySet()))
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_revert_trash_button").performClick()
        composeRule.waitForIdle()

        assertNotNull("Trash Demo handoff must remain open when trashFolder throws", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(R.string.core_error_timeout), substring = true).assertIsDisplayed()

        host.dismissTryOnHandoff()
    }

    @Test
    fun tryOnSandboxUiSkipsReportingWhenScopeChangesDuringKeepAndFile() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryUndoCoordinator.clear()
        setInventory(host.session, baseInventory())
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.KeepAndFile(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
            ),
        )

        val switchingExecutor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                host.inventoryUndoCoordinator.clear()
                host.dismissTryOnHandoff()
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = switchingExecutor)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithText("Clothing").performClick()
        composeRule.waitForIdle()

        assertEquals(null, host.tryOnHandoff.value)
        assertTrue(host.inventoryUndoCoordinator.state.value.undoStack.isEmpty())
    }

    @Test
    fun tryOnSandboxUiSkipsReportingWhenScopeChangesDuringRevertTrash() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryUndoCoordinator.clear()
        setInventory(host.session, baseInventory())
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.RevertTrashPrompt(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
            ),
        )

        val switchingExecutor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun trashFolder(folderId: UUID) {
                host.inventoryUndoCoordinator.clear()
                host.dismissTryOnHandoff()
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = switchingExecutor)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_revert_trash_button").performClick()
        composeRule.waitForIdle()

        assertEquals(null, host.tryOnHandoff.value)
        assertTrue(host.inventoryUndoCoordinator.state.value.undoStack.isEmpty())
    }

    @Test
    fun tryOnActionCompletedUndoDismissesOnlyOnCleanAppliedAndSurfacesErrorOnPartialFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val secondFolderId = UUID.fromString("10000000-0000-4000-8000-000000000101")
        val twoFolderInv = baseInventory().let { inv ->
            inv.copy(
                folders = inv.folders + (secondFolderId to InventoryFolder(secondFolderId, receivedId, "Cyber Boots Demo", -1, 1)),
            )
        }
        setInventory(host.session, twoFolderInv)

        // 1. Partial failure (1 succeeded, 1 failed) keeps handoff open and surfaces try_on_handoff_error.
        host.inventoryUndoCoordinator.clear()
        val partialCommand = InventoryUndoCommand.Move(
            entries = listOf(
                InventoryUndoCommand.MovedEntry(unpackedFolderId, isFolder = true, name = "Cyber Jacket Demo", previousParentId = receivedId),
                InventoryUndoCommand.MovedEntry(secondFolderId, isFolder = true, name = "Cyber Boots Demo", previousParentId = receivedId),
            ),
            destinationFolderId = clothingId,
            destinationName = "Clothing",
        )
        host.inventoryUndoCoordinator.record(partialCommand)
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.ActionCompleted(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId, secondFolderId),
                summary = UiText.DynamicString("Filed 2 folders to Clothing"),
                undoCommand = partialCommand,
            ),
        )

        val partialBulkResult = BulkInventoryResult(succeeded = 1, failed = 1, errors = listOf("Permission denied"))
        val executor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun moveBulk(
                folderIds: List<UUID>,
                itemIds: List<UUID>,
                destinationFolderId: UUID,
            ): BulkInventoryResult = partialBulkResult
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = executor)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_handoff_undo_button").performClick()
        composeRule.waitForIdle()

        assertNotNull("Partial undo failure must keep ActionCompleted handoff open", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()

        // 2. Clean undo (0 failures, 0 missing) dismisses the handoff bar.
        host.inventoryUndoCoordinator.clear()
        val cleanCommand = InventoryUndoCommand.Move(
            entries = listOf(
                InventoryUndoCommand.MovedEntry(unpackedFolderId, isFolder = true, name = "Cyber Jacket Demo", previousParentId = receivedId),
            ),
            destinationFolderId = clothingId,
            destinationName = "Clothing",
        )
        host.inventoryUndoCoordinator.record(cleanCommand)
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.ActionCompleted(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
                summary = UiText.DynamicString("Filed 1 folder to Clothing"),
                undoCommand = cleanCommand,
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_handoff_undo_button").performClick()
        composeRule.waitForIdle()

        assertEquals(null, host.tryOnHandoff.value)
        composeRule.onNodeWithTag("try_on_handoff_bar").assertDoesNotExist()
    }

    @Test
    fun tryOnActionCompletedUndoSurfacesErrorsForStaleTargetFailedAndThrownException() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var throwOnCurrentInventory = false
        var throwOnMoveFolder = false
        val executor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override fun currentInventory(): InventoryState {
                if (throwOnCurrentInventory) throw IllegalStateException("Inventory snapshot timed out")
                return super.currentInventory()
            }

            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                if (throwOnMoveFolder) throw IllegalStateException("Move RPC failed")
            }
        }

        // 1. StaleTarget (missing folder) keeps handoff open and shows try_on_handoff_error.
        val missingFolderId = UUID.fromString("10000000-0000-4000-8000-000000000999")
        setInventory(host.session, baseInventory())
        host.inventoryUndoCoordinator.clear()
        val staleCommand = InventoryUndoCommand.Move(
            entries = listOf(
                InventoryUndoCommand.MovedEntry(missingFolderId, isFolder = true, name = "Deleted Demo", previousParentId = receivedId),
            ),
            destinationFolderId = clothingId,
            destinationName = "Clothing",
        )
        host.inventoryUndoCoordinator.record(staleCommand)
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.ActionCompleted(
                demoName = "Deleted Demo",
                folderIds = listOf(missingFolderId),
                summary = UiText.DynamicString("Filed 1 folder to Clothing"),
                undoCommand = staleCommand,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = executor)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_handoff_undo_button").performClick()
        composeRule.waitForIdle()

        assertNotNull("StaleTarget undo must keep ActionCompleted handoff open", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(FeatureInventoryR.string.inventory_undo_target_missing), substring = true).assertIsDisplayed()

        // 2. InventoryUndoOutcome.Failed keeps handoff open and shows try_on_handoff_error.
        throwOnMoveFolder = true
        host.inventoryUndoCoordinator.clear()
        val failingCommand = InventoryUndoCommand.Move(
            entries = listOf(
                InventoryUndoCommand.MovedEntry(unpackedFolderId, isFolder = true, name = "Cyber Jacket Demo", previousParentId = receivedId),
            ),
            destinationFolderId = clothingId,
            destinationName = "Clothing",
        )
        host.inventoryUndoCoordinator.record(failingCommand)
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.ActionCompleted(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
                summary = UiText.DynamicString("Filed 1 folder to Clothing"),
                undoCommand = failingCommand,
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_handoff_undo_button").performClick()
        composeRule.waitForIdle()

        assertNotNull("Failed undo must keep ActionCompleted handoff open", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()

        // 3. Unexpected exception escaping undo() keeps handoff open and shows try_on_handoff_error.
        throwOnMoveFolder = false
        throwOnCurrentInventory = true
        host.inventoryUndoCoordinator.clear()
        val throwingCommand = InventoryUndoCommand.Move(
            entries = listOf(
                InventoryUndoCommand.MovedEntry(unpackedFolderId, isFolder = true, name = "Cyber Jacket Demo", previousParentId = receivedId),
            ),
            destinationFolderId = clothingId,
            destinationName = "Clothing",
        )
        host.inventoryUndoCoordinator.record(throwingCommand)
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.ActionCompleted(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
                summary = UiText.DynamicString("Filed 1 folder to Clothing"),
                undoCommand = throwingCommand,
            ),
        )
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_handoff_undo_button").performClick()
        composeRule.waitForIdle()

        assertNotNull("Thrown exception during undo must keep ActionCompleted handoff open", host.tryOnHandoff.value)
        val _ = composeRule.onNodeWithTag("try_on_handoff_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("try_on_handoff_error").assertIsDisplayed()

        host.dismissTryOnHandoff()
    }

    @Test
    fun tryOnActionCompletedUndoSkipsReportingAndDismissalWhenScopeChanges() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setInventory(host.session, baseInventory())
        host.inventoryUndoCoordinator.clear()
        val command = InventoryUndoCommand.Move(
            entries = listOf(
                InventoryUndoCommand.MovedEntry(unpackedFolderId, isFolder = true, name = "Cyber Jacket Demo", previousParentId = receivedId),
            ),
            destinationFolderId = clothingId,
            destinationName = "Clothing",
        )
        host.inventoryUndoCoordinator.record(command)
        val replacementHandoff = TryOnPostSessionHandoff.RevertTrashPrompt(
            demoName = "New Session Demo",
            folderIds = listOf(unpackedFolderId),
        )
        setTryOnHandoff(
            host,
            TryOnPostSessionHandoff.ActionCompleted(
                demoName = "Cyber Jacket Demo",
                folderIds = listOf(unpackedFolderId),
                summary = UiText.DynamicString("Filed 1 folder to Clothing"),
                undoCommand = command,
            ),
        )

        val switchingExecutor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                host.inventoryUndoCoordinator.clear()
                setTryOnHandoff(host, replacementHandoff)
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                TryOnSandboxBannerHost(host = host, undoExecutor = switchingExecutor)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("try_on_handoff_undo_button").performClick()
        composeRule.waitForIdle()

        assertEquals(replacementHandoff, host.tryOnHandoff.value)
        host.dismissTryOnHandoff()
    }

    @Test
    fun footerActionsStackVerticallyAt360dpAndLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val jacketId = UUID.fromString("10000000-0000-4000-8000-000000000501")
        val noteId = UUID.fromString("10000000-0000-4000-8000-000000000502")
        setInventory(
            host.session,
            baseInventory(
                unpackedItems = listOf(
                    item(jacketId, "Cyber Jacket", assetType = 5),
                    item(noteId, "README Notecard", assetType = 7),
                ),
            ),
        )
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(360, 800)
            override val isWindowFocused: Boolean = true
        }

        org.robolectric.RuntimeEnvironment.setFontScale(1.5f)
        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                    LocalWindowInfo provides windowInfo,
                ) {
                    LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                        Box(modifier = Modifier.width(360.dp)) {
                            PostUnpackTriageSheet(
                                host = host,
                                folderId = unpackedFolderId,
                                sourceBoxItemId = null,
                                onDismiss = {},
                                onCompleted = {},
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm").performScrollTo()
            composeRule.waitForIdle()
            val cancelBounds = composeRule.onNodeWithTag("post_unpack_triage_cancel")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val confirmBounds = composeRule.onNodeWithTag("post_unpack_triage_confirm")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Expected confirm button to stack below cancel button at 360dp 1.5x font scale",
                confirmBounds.top >= cancelBounds.bottom - 1.dp,
            )
        } finally {
            org.robolectric.RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun inventoryUnpackStatusBannerShowsWearWarningWhileKeepingTriageActionable() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val jacketId = UUID.fromString("10000000-0000-4000-8000-000000000601")
        val noteId = UUID.fromString("10000000-0000-4000-8000-000000000602")
        val sourceBoxId = UUID.fromString("10000000-0000-4000-8000-000000000603")
        setInventory(
            host.session,
            baseInventory(
                unpackedItems = listOf(
                    item(jacketId, "Cyber Jacket", assetType = 5),
                    item(noteId, "README Notecard", assetType = 7),
                ),
                receivedItems = listOf(
                    item(sourceBoxId, "Cyber Jacket Box", assetType = 6, parentId = receivedId),
                ),
            ),
        )
        val summaryText = "Copied 2 items into \"Cyber Jacket Box\" and returned the box to Inventory."
        val warningText = "Outfit changes are restricted by RLVa"
        setUnpackProgress(
            host,
            UnpackProgressState.Done(
                itemName = "Cyber Jacket Box",
                summary = UiText.DynamicString(summaryText),
                destFolderId = unpackedFolderId,
                unpackedItemCount = 2,
                sourceBoxItemId = sourceBoxId,
                wearWarning = UiText.DynamicString(warningText),
            ),
        )
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    InventoryUnpackStatusBanner(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_unpack_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(
                app.getString(FeatureInventoryR.string.unpack_banner_done_title, "Cyber Jacket Box"),
            ).assertIsDisplayed()
            val _ = composeRule.onNodeWithText(summaryText).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_unpack_banner_wear_warning").assertIsDisplayed()
            val _ = composeRule.onNodeWithText(warningText).assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("inventory_unpack_banner_triage_file")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
                .performScrollTo()
                .assertIsDisplayed()
        } finally {
            host.dismissUnpackProgress()
        }
    }

    @Test
    fun postUnpackTriageSheetLocksDismissalDuringApplyAndUnlocksAfterFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setConnectionState(host.session, ConnectionState.CONNECTED)
        setInventory(host.session, baseInventory())

        val applyStarted = CompletableDeferred<Unit>()
        val allowFailure = CompletableDeferred<Unit>()
        val suspendedFailingExecutor = object : NoOpUndoExecutor({ host.session.inventory.value }) {
            override suspend fun moveFolder(folderId: UUID, destinationFolderId: UUID) {
                val _ = applyStarted.complete(Unit)
                allowFailure.await()
                throw IllegalStateException("Move RPC timed out")
            }
        }

        var dismissCount = 0
        var completedCount = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                PostUnpackTriageSheet(
                    host = host,
                    folderId = unpackedFolderId,
                    sourceBoxItemId = null,
                    onDismiss = { dismissCount++ },
                    onCompleted = { completedCount++ },
                    undoExecutor = suspendedFailingExecutor,
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("post_unpack_triage_suggest_5").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { applyStarted.isCompleted }
        composeRule.waitForIdle()

        // While applying, close/cancel controls are disabled and swipe-down cannot dismiss the sheet.
        val _ = composeRule.onNodeWithTag("post_unpack_triage_close").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_cancel").performScrollTo().assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").performTouchInput {
            swipeDown(startY = top + 24f, endY = bottom + 300f, durationMillis = 120L)
        }
        composeRule.waitForIdle()

        assertEquals("Dismiss must be blocked while apply is in progress", 0, dismissCount)
        assertEquals("Completed must not fire while apply is in progress", 0, completedCount)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_sheet").assertIsDisplayed()

        // Let the batch fail: error renders inside the visible sheet and dismissal unlocks.
        val _ = allowFailure.complete(Unit)
        composeRule.waitForIdle()

        assertEquals("Completed must not fire on zero-change failure", 0, completedCount)
        assertEquals("Dismiss must not fire automatically on failure", 0, dismissCount)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_error").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_close").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals("Close button must dismiss once apply finishes", 1, dismissCount)
    }

    @Test
    fun postUnpackTriageSheetGatesApplyOfflineAndRecoversOnReconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val landmark = item(UUID.fromString("10000000-0000-4000-8000-000000000701"), "Promo Landmark", 3, canCopy = true)
        val wearable = item(UUID.fromString("10000000-0000-4000-8000-000000000702"), "Cyber Jacket", 5, canCopy = true)
        setConnectionState(host.session, ConnectionState.DISCONNECTED)
        setInventory(host.session, baseInventory(unpackedItems = listOf(landmark, wearable)))

        val offlineNotice = app.getString(R.string.inventory_mutation_offline_notice)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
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

        // Offline: notice is visible, Apply is disabled, but selection controls stay interactive.
        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .performScrollTo()
            .assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_suggest_5")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${wearable.id}")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_item_${wearable.id}").assertIsOn()

        // Reconnect: notice disappears and Apply re-enables.
        setConnectionState(host.session, ConnectionState.CONNECTED)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("inventory_mutation_gate_notice").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .performScrollTo()
            .assertIsEnabled()

        // Disconnect again: notice returns and Apply disables.
        setConnectionState(host.session, ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_mutation_gate_notice")
            .assertIsDisplayed()
            .assertTextContains(offlineNotice, substring = true)
        val _ = composeRule.onNodeWithTag("post_unpack_triage_confirm")
            .assertIsNotEnabled()
    }

    @Test
    fun inventoryUnpackStatusBannerReopensFreshTriageSheetAndResetsOnFolderChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val jacket = item(UUID.fromString("10000000-0000-4000-8000-000000000801"), "Cyber Jacket", 5, canCopy = true)
        setConnectionState(host.session, ConnectionState.CONNECTED)
        setInventory(host.session, baseInventory(unpackedItems = listOf(jacket)))
        val doneState = UnpackProgressState.Done(
            itemName = "Cyber Jacket Box",
            summary = UiText.DynamicString("Unpacked 1 item"),
            destFolderId = unpackedFolderId,
            unpackedItemCount = 1,
        )
        setUnpackProgress(host, doneState)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    InventoryUnpackStatusBanner(host = host)
                }
            }
            composeRule.waitForIdle()

            // First open
            val _ = composeRule.onNodeWithTag("inventory_unpack_banner_triage_file").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("post_unpack_triage_sheet").assertIsDisplayed()

            // Close and reopen: tapping the banner button mounts a fresh visible sheet session.
            val _ = composeRule.onNodeWithTag("post_unpack_triage_close").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("post_unpack_triage_sheet").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("inventory_unpack_banner_triage_file").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("post_unpack_triage_sheet").assertIsDisplayed()

            // Changing destFolderId to null reconciles and closes the hosted sheet.
            setUnpackProgress(host, doneState.copy(destFolderId = null))
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("post_unpack_triage_sheet").assertDoesNotExist()

            // Restoring destFolderId keeps the sheet closed until explicitly tapped again.
            setUnpackProgress(host, doneState)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("post_unpack_triage_sheet").assertDoesNotExist()

            val _ = composeRule.onNodeWithTag("inventory_unpack_banner_triage_file").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("post_unpack_triage_sheet").assertIsDisplayed()
        } finally {
            host.dismissUnpackProgress()
        }
    }
}
