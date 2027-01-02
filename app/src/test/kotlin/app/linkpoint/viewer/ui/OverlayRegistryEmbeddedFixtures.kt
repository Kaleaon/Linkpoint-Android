package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.viewer.ViewerHost
import java.util.UUID

/**
 * Shared fixture renderers for [OverlayRegistryEmbeddedEntries] so the registry file stays
 * within its ratcheted size ceiling.
 */
internal object OverlayRegistryEmbeddedFixtures {

    private fun newFixtureInventoryUiState(configure: InventoryUiState.() -> Unit): InventoryUiState = InventoryUiState(
        initialLayoutMode = InventoryLayoutMode.LIST,
        onPersistLayoutMode = {},
        initialRecentsStripCollapsed = false,
        onPersistRecentsStripCollapsed = {},
        getLastFailedRefreshFolderId = { null },
        setLastFailedRefreshFolderId = {},
        getNotecardEditorMode = { null },
        setNotecardEditorMode = {},
        getLinkManagerRequest = { null },
        setLinkManagerRequest = {},
    ).apply(configure)

    @Composable
    fun RenderInventoryInlineDialogFixture(
        host: ViewerHost,
        configure: InventoryUiState.() -> Unit,
    ) {
        val ctx = LocalContext.current
        val scope = rememberCoroutineScope()
        val snack = remember { SnackbarHostState() }
        val inv = host.session.inventory.value
        val uiState = remember(host) { newFixtureInventoryUiState(configure) }
        val filterState = remember { InventoryFilterState() }
        InventoryScreenModalsHost(
            host = host,
            ctx = ctx,
            uiState = uiState,
            inv = inv,
            isOutfitSwapBusy = false,
            crawlProgress = InventoryCrawlProgress(),
            uiScope = scope,
            snack = snack,
            filterState = filterState,
            hasPersistedLastLogoff = false,
            trashId = OverlayFixtureFactory.UNPACK_TRASH_FOLDER_ID,
            lostAndFoundId = OverlayFixtureFactory.UNPACK_RECEIVED_FOLDER_ID,
            selectedTargets = emptyList(),
            bulkCaps = InventoryBulkCapabilities(),
            clearActiveSelection = {},
            clearSearchAndFilters = {},
            applyFindOriginalResolution = {},
            runMutation = { _, _ -> null },
            onPasteClipboard = {},
            onPasteClipboardAsLink = {},
            runBulkOperation = { _, _, _, _, _ -> },
            folders = inv.folders.values.toList(),
            items = inv.items.values.flatten(),
        )
    }

    @Composable
    fun RenderSaveToOutfitConfirmDialogFixture() {
        SaveToOutfitConfirmDialog(
            targetFolder = InventoryFolder(
                id = UUID(0L, 101L),
                parentId = UUID(0L, 100L),
                name = "Neon Nightclub",
                typeDefault = 47,
                version = 1,
            ),
            confirmEnabled = true,
            onDismiss = {},
            onConfirm = {},
        )
    }

    @Composable
    fun RenderCreateOutfitFolderDialogFixture(host: ViewerHost) {
        CreateOutfitFolderDialog(
            host = host,
            parentLabel = "My Outfits",
            confirmEnabled = true,
            onDismiss = {},
            onCreate = {},
        )
    }

    @Composable
    fun RenderMoveOutfitToFolderDialogFixture() {
        MoveOutfitToFolderDialog(
            targetFolder = InventoryFolder(
                id = UUID(0L, 101L),
                parentId = UUID(0L, 100L),
                name = "Neon Nightclub",
                typeDefault = 47,
                version = 1,
            ),
            destinations = listOf(
                OutfitMoveDestination(
                    folderId = UUID(0L, 100L),
                    label = "My Outfits",
                    depth = 0,
                    isCurrentParent = true,
                ),
                OutfitMoveDestination(
                    folderId = UUID(0L, 102L),
                    label = "Formal",
                    depth = 1,
                    isCurrentParent = false,
                ),
            ),
            confirmEnabled = true,
            onDismiss = {},
            onMove = { _, _ -> },
        )
    }
}
