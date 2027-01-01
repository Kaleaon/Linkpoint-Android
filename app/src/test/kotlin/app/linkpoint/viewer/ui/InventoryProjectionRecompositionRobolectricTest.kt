package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class InventoryProjectionRecompositionRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000001101")
    private val objectsId = UUID.fromString("00000000-0000-4000-8000-000000001102")
    private val inboxId = UUID.fromString("00000000-0000-4000-8000-000000001103")
    private val notecardsId = UUID.fromString("00000000-0000-4000-8000-000000001104")
    private val creatorId = UUID.fromString("00000000-0000-4000-8000-000000001111")
    private val bystanderId = UUID.fromString("00000000-0000-4000-8000-000000001122")

    @Suppress("UNCHECKED_CAST")
    private fun <T> sessionMutableFlow(session: ViewerSession, fieldName: String): MutableStateFlow<T> {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<T>
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> inventoryStateMutableFlow(session: ViewerSession, fieldName: String): MutableStateFlow<T> {
        val stateField = ViewerSession::class.java.getDeclaredField("inventoryState")
        stateField.isAccessible = true
        val inventoryState = stateField.get(session)
        val flowField = inventoryState.javaClass.getDeclaredField(fieldName)
        flowField.isAccessible = true
        return flowField.get(inventoryState) as MutableStateFlow<T>
    }

    @Suppress("UNCHECKED_CAST")
    private fun sceneMutableFlow(scene: SceneStore, fieldName: String): MutableStateFlow<Long> {
        val field = SceneStore::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(scene) as MutableStateFlow<Long>
    }

    private fun baseFolders(): Map<UUID, InventoryFolder> = mapOf(
        rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
        objectsId to InventoryFolder(objectsId, rootId, "Objects", 6, 1),
        inboxId to InventoryFolder(inboxId, rootId, "Received Items", 50, 1),
        notecardsId to InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
    )

    private fun sampleItem(
        folderId: UUID,
        name: String,
        assetType: Int = InventoryActionLogic.ASSET_OBJECT,
        invType: Int = 6,
        creator: UUID = UUID(0L, 0L),
    ): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = folderId,
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = UUID.randomUUID(),
        creatorId = creator,
    )

    @Test
    fun subViewBarHostIgnoresUnrelatedCrawlBatchesAndUpdatesInboxBadge() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val invFlow = sessionMutableFlow<InventoryState>(host.session, "_inventory")
        val receivedCountFlow = inventoryStateMutableFlow<Int>(host.session, "_receivedItemsCount")
        val initialInv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(objectsId to listOf(sampleItem(objectsId, "Chair"))),
            loaded = setOf(rootId, objectsId, inboxId),
        )
        invFlow.value = initialInv
        sessionMutableFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED

        var showResolved by mutableStateOf(false)
        var showBarHost by mutableStateOf(false)
        var resolvedStateRecompositions = 0
        var latestInboxBadge = -1

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    if (showResolved) {
                        val resolved = rememberResolvedSubViewState(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                        )
                        SideEffect {
                            resolvedStateRecompositions++
                            latestInboxBadge = resolved?.badgeCounts?.get("inbox") ?: -1
                        }
                    }
                    if (showBarHost) {
                        SubViewBarHost(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_INVENTORY,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Measure subscription delta after host startup settles: rememberResolvedSubViewState
        // subscribes to receivedItemsCount instead of full session.inventory.
        val invSubsBefore = invFlow.subscriptionCount.value
        val countSubsBefore = receivedCountFlow.subscriptionCount.value
        showResolved = true
        composeRule.waitForIdle()
        assertEquals(invSubsBefore, invFlow.subscriptionCount.value)
        assertEquals(countSubsBefore + 1, receivedCountFlow.subscriptionCount.value)
        assertEquals(0, latestInboxBadge)

        showBarHost = true
        composeRule.waitForIdle()
        assertEquals(countSubsBefore + 2, receivedCountFlow.subscriptionCount.value)

        val baselineRecompositions = resolvedStateRecompositions

        // Unrelated crawl commits into Objects must trigger zero recompositions.
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (objectsId to listOf(sampleItem(objectsId, "Chair"), sampleItem(objectsId, "Table"))),
        )
        composeRule.waitForIdle()
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (notecardsId to listOf(sampleItem(notecardsId, "ReadMe", assetType = 7, invType = 7))),
            loaded = invFlow.value.loaded + notecardsId,
        )
        composeRule.waitForIdle()
        assertEquals(baselineRecompositions, resolvedStateRecompositions)
        assertEquals(0, latestInboxBadge)

        // Updating Received Items count updates the badge cleanly.
        invFlow.value = invFlow.value.copy(
            items = invFlow.value.items + (
                inboxId to listOf(
                    sampleItem(inboxId, "Gift 1"),
                    sampleItem(inboxId, "Gift 2"),
                )
                ),
        )
        composeRule.waitForIdle()
        assertEquals(2, latestInboxBadge)
    }

    @Test
    fun inventoryScreenIgnoresBystanderKnownNamesAndReturnsResolvedCreatorMatches() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.inventoryNavigation.reset()
        host.inventoryUndoCoordinator.clear()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val invFlow = sessionMutableFlow<InventoryState>(host.session, "_inventory")
        val knownNamesFlow = sessionMutableFlow<Map<UUID, String>>(host.session, "_knownNames")
        val creatorRevFlow = inventoryStateMutableFlow<Long>(host.session, "_inventoryCreatorNamesRevision")

        knownNamesFlow.value = emptyMap()
        invFlow.value = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                objectsId to listOf(sampleItem(objectsId, "Mystic Lantern", creator = creatorId)),
            ),
            loaded = setOf(rootId, objectsId),
        )
        sessionMutableFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED

        val knownNamesSubsBefore = knownNamesFlow.subscriptionCount.value
        val creatorRevSubsBefore = creatorRevFlow.subscriptionCount.value
        var rootRecompositions = 0

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(
                    LocalSnackbarHostState provides snack,
                    LocalInventoryCompositionObserver provides { rootRecompositions++ },
                ) {
                    InventoryScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // InventoryScreen never subscribes to raw knownNames, and does not subscribe to
        // inventoryCreatorNamesRevision in browse mode.
        assertEquals(knownNamesSubsBefore, knownNamesFlow.subscriptionCount.value)
        assertEquals(creatorRevSubsBefore, creatorRevFlow.subscriptionCount.value)

        val browseBaseline = rootRecompositions
        knownNamesFlow.value = mapOf(bystanderId to "Bystander Resident")
        composeRule.waitForIdle()
        assertEquals(browseBaseline, rootRecompositions)

        // Blank-query non-browse mode (Recent tab) still ignores knownNames and creator revision.
        host.inventoryNavigation.selectTab("recent")
        composeRule.waitForIdle()
        assertEquals(knownNamesSubsBefore, knownNamesFlow.subscriptionCount.value)
        assertEquals(creatorRevSubsBefore, creatorRevFlow.subscriptionCount.value)

        val blankQueryBaseline = rootRecompositions
        knownNamesFlow.value = mapOf(bystanderId to "Bystander Updated")
        composeRule.waitForIdle()
        assertEquals(blankQueryBaseline, rootRecompositions)

        // Switch back to All and type a non-blank creator search query.
        host.inventoryNavigation.selectTab("all")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input").performTextInput("ZeldaMaker")
        composeRule.waitForIdle()

        // Active search subscribes to inventoryCreatorNamesRevision, never raw knownNames.
        assertEquals(knownNamesSubsBefore, knownNamesFlow.subscriptionCount.value)
        assertEquals(creatorRevSubsBefore + 1, creatorRevFlow.subscriptionCount.value)
        assertEquals(0, composeRule.onAllNodesWithText("Mystic Lantern").fetchSemanticsNodes().size)

        val searchBaseline = rootRecompositions
        val revBeforeBystander = host.session.inventoryCreatorNamesRevision.value
        knownNamesFlow.value = mapOf(
            bystanderId to "Another Bystander",
            UUID.randomUUID() to "Crowd Avatar",
        )
        composeRule.waitForIdle()
        assertEquals(revBeforeBystander, host.session.inventoryCreatorNamesRevision.value)
        assertEquals(searchBaseline, rootRecompositions)

        // Resolving the actual creator advances inventoryCreatorNamesRevision and surfaces the item
        // while keeping InventoryScreen unsubscribed from raw knownNames.
        knownNamesFlow.value = knownNamesFlow.value + (creatorId to "ZeldaMaker")
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithText("Mystic Lantern").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Mystic Lantern").assertIsDisplayed()
        assertTrue(host.session.inventoryCreatorNamesRevision.value > revBeforeBystander)
        assertEquals(knownNamesSubsBefore, knownNamesFlow.subscriptionCount.value)
    }

    @Test
    fun inventoryActionBottomSheetScopesSceneSubscriptionToAttachableItems() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        sessionMutableFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED

        val notecard = sampleItem(
            folderId = notecardsId,
            name = "Welcome Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
        )
        val meshObject = sampleItem(
            folderId = objectsId,
            name = "Cyber Visor",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(
                notecardsId to listOf(notecard),
                objectsId to listOf(meshObject),
            ),
            loaded = setOf(rootId, notecardsId, objectsId),
        )
        sessionMutableFlow<InventoryState>(host.session, "_inventory").value = inv

        val structuralFlow = sceneMutableFlow(host.session.scene, "_structuralRevision")
        val selfAttachFlow = sceneMutableFlow(host.session.scene, "_selfAttachmentRevision")
        var showSheet by mutableStateOf(false)

        // Non-attachable notecard collects neither structuralRevision nor selfAttachmentRevision.
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(notecard),
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onNewScript = {},
                        onNewGesture = {},
                        onNewMaterial = {},
                        onNewClothes = {},
                        onNewBodyParts = {},
                        onNewSettings = {},
                        onWearFolderOutfit = { _, _ -> },
                        onTryOnFolderOutfit = {},
                        onRemoveFolderOutfit = {},
                        onOpenAttachmentPicker = {},
                        onRezItem = {},
                        onRestoreToLastPosition = {},
                        onUnpackBox = {},
                        onUnpackAndTryOnBox = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onAddAnimationToAo = {},
                        onShare = {},
                        onProperties = {},
                        onCopy = {},
                        onCopyToSuitcase = { _, _ -> },
                        onMoveToSuitcase = { _, _ -> },
                        onCreateLink = {},
                        onCopyToClipboard = {},
                        onPasteIntoFolder = {},
                        onPasteLinkIntoFolder = {},
                        onRestoreFromTrash = {},
                        onCreateSubfolder = {},
                        onToggleProtection = { _, _ -> },
                        onRename = {},
                        onMove = {},
                        onUngroupFolder = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val structuralSubsBefore = structuralFlow.subscriptionCount.value
        val selfAttachSubsBefore = selfAttachFlow.subscriptionCount.value
        showSheet = true
        composeRule.waitForIdle()
        assertEquals(structuralSubsBefore, structuralFlow.subscriptionCount.value)
        assertEquals(selfAttachSubsBefore, selfAttachFlow.subscriptionCount.value)

        // Updating an unrelated region object bumps structuralRevision, not selfAttachmentRevision.
        val selfAttachBeforeRegionUpdate = host.session.scene.selfAttachmentRevision.value
        host.session.scene.putForTest(
            SimObject(
                localId = 9001L,
                fullId = UUID.randomUUID(),
                parentId = 0L,
            ),
        )
        composeRule.waitForIdle()
        assertEquals(selfAttachBeforeRegionUpdate, host.session.scene.selfAttachmentRevision.value)
    }

    @Test
    fun inventoryActionBottomSheetCollectsSelfAttachmentRevisionForAttachableObject() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        sessionMutableFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED

        val meshObject = sampleItem(
            folderId = objectsId,
            name = "Cyber Visor",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(objectsId to listOf(meshObject)),
            loaded = setOf(rootId, objectsId),
        )
        sessionMutableFlow<InventoryState>(host.session, "_inventory").value = inv

        val structuralFlow = sceneMutableFlow(host.session.scene, "_structuralRevision")
        val selfAttachFlow = sceneMutableFlow(host.session.scene, "_selfAttachmentRevision")
        var showSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(meshObject),
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onNewScript = {},
                        onNewGesture = {},
                        onNewMaterial = {},
                        onNewClothes = {},
                        onNewBodyParts = {},
                        onNewSettings = {},
                        onWearFolderOutfit = { _, _ -> },
                        onTryOnFolderOutfit = {},
                        onRemoveFolderOutfit = {},
                        onOpenAttachmentPicker = {},
                        onRezItem = {},
                        onRestoreToLastPosition = {},
                        onUnpackBox = {},
                        onUnpackAndTryOnBox = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onAddAnimationToAo = {},
                        onShare = {},
                        onProperties = {},
                        onCopy = {},
                        onCopyToSuitcase = { _, _ -> },
                        onMoveToSuitcase = { _, _ -> },
                        onCreateLink = {},
                        onCopyToClipboard = {},
                        onPasteIntoFolder = {},
                        onPasteLinkIntoFolder = {},
                        onRestoreFromTrash = {},
                        onCreateSubfolder = {},
                        onToggleProtection = { _, _ -> },
                        onRename = {},
                        onMove = {},
                        onUngroupFolder = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        val structuralSubsBefore = structuralFlow.subscriptionCount.value
        val selfAttachSubsBefore = selfAttachFlow.subscriptionCount.value
        showSheet = true
        composeRule.waitForIdle()
        assertEquals(structuralSubsBefore, structuralFlow.subscriptionCount.value)
        assertEquals(selfAttachSubsBefore + 1, selfAttachFlow.subscriptionCount.value)
    }

    @Test
    fun inventoryModalsHostAttachmentDialogsCollectSelfAttachmentRevisionOnly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        sessionMutableFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED

        val attachItem = sampleItem(
            folderId = objectsId,
            name = "Gold Bracelet",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )
        val inv = InventoryState(
            rootId = rootId,
            folders = baseFolders(),
            items = mapOf(objectsId to listOf(attachItem)),
            loaded = setOf(rootId, objectsId),
        )
        sessionMutableFlow<InventoryState>(host.session, "_inventory").value = inv

        val structuralFlow = sceneMutableFlow(host.session.scene, "_structuralRevision")
        val selfAttachFlow = sceneMutableFlow(host.session.scene, "_selfAttachmentRevision")
        var showDialogs by mutableStateOf(false)

        composeRule.setContent {
            val ctx = LocalContext.current
            val uiScope = rememberCoroutineScope()
            val snack = remember { SnackbarHostState() }
            val uiState = remember {
                InventoryUiState(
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
                )
            }
            uiState.attachPickerItem = if (showDialogs) attachItem else null
            uiState.pendingAttachConflict = if (showDialogs) {
                AttachConflictPreview(
                    item = attachItem,
                    resolvedTargetId = attachItem.id,
                    targetPointId = 6,
                    targetPointName = "Right Hand",
                    add = false,
                    currentWornCount = 1,
                    projectedWornCount = 1,
                    alreadyWorn = false,
                    displacedItems = emptyList(),
                    exceedsAttachmentCap = false,
                )
            } else {
                null
            }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                InventoryScreenModalsHost(
                    host = host,
                    ctx = ctx,
                    uiState = uiState,
                    inv = inv,
                    isOutfitSwapBusy = false,
                    crawlProgress = InventoryCrawlProgress(),
                    uiScope = uiScope,
                    snack = snack,
                    filterState = InventoryFilterState(),
                    hasPersistedLastLogoff = false,
                    trashId = null,
                    lostAndFoundId = null,
                    selectedTargets = emptyList(),
                    bulkCaps = InventoryActionLogic.bulkCapabilitiesFor(inv, emptyList()),
                    clearActiveSelection = {},
                    clearSearchAndFilters = {},
                    applyFindOriginalResolution = {},
                    runMutation = { _, _ -> null },
                    onPasteClipboard = {},
                    onPasteClipboardAsLink = {},
                    runBulkOperation = { _, _, _, _, _ -> },
                    folders = emptyList(),
                    items = listOf(attachItem),
                )
            }
        }
        composeRule.waitForIdle()
        val structuralSubsBefore = structuralFlow.subscriptionCount.value
        val selfAttachSubsBefore = selfAttachFlow.subscriptionCount.value
        showDialogs = true
        composeRule.waitForIdle()

        // Both AttachmentPointPickerDialog and AttachmentConflictResolverSheet collect
        // selfAttachmentRevision instead of region-wide structuralRevision.
        assertEquals(structuralSubsBefore, structuralFlow.subscriptionCount.value)
        assertEquals(selfAttachSubsBefore + 2, selfAttachFlow.subscriptionCount.value)
    }
}
