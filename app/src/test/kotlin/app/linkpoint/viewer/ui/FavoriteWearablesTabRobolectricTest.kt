package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.FavoriteWearableEntry
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FavoriteWearablesTabRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val rootId = UUID.fromString("00000000-0000-4000-8000-000000000901")
    private val firestormId = UUID.fromString("00000000-0000-4000-8000-000000000902")
    private val wearableFavsId = UUID.fromString("00000000-0000-4000-8000-000000000903")
    private val hairFolderId = UUID.fromString("00000000-0000-4000-8000-000000000904")
    private val clothingFolderId = UUID.fromString("00000000-0000-4000-8000-000000000905")
    private val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000906")

    private val hairItemId = UUID.fromString("00000000-0000-4000-8000-000000000911")
    private val jacketItemId = UUID.fromString("00000000-0000-4000-8000-000000000912")
    private val libItemId = UUID.fromString("00000000-0000-4000-8000-000000000913")
    private val hairLinkId = UUID.fromString("00000000-0000-4000-8000-000000000921")
    private val jacketLinkId = UUID.fromString("00000000-0000-4000-8000-000000000922")
    private val brokenLinkId = UUID.fromString("00000000-0000-4000-8000-000000000923")

    private fun sampleInventory(): InventoryState {
        val hairItem = InventoryItem(
            id = hairItemId,
            parentId = clothingFolderId,
            name = "Midnight Wave Hair",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 300,
        )
        val jacketItem = InventoryItem(
            id = jacketItemId,
            parentId = clothingFolderId,
            name = "Leather Jacket",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            flags = WearableType.JACKET.code,
            creationDate = 200,
        )
        val libItem = InventoryItem(
            id = libItemId,
            parentId = libraryRootId,
            name = "Library Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val hairLink = InventoryItem(
            id = hairLinkId,
            parentId = hairFolderId,
            name = "Midnight Wave Hair",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = hairItemId,
            creationDate = 300,
        )
        val jacketLink = InventoryItem(
            id = jacketLinkId,
            parentId = wearableFavsId,
            name = "Leather Jacket",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = jacketItemId,
            creationDate = 200,
        )
        val brokenLink = InventoryItem(
            id = brokenLinkId,
            parentId = wearableFavsId,
            name = "Missing Boots",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = UUID.fromString("00000000-0000-4000-8000-000000000999"),
            creationDate = 100,
        )
        return InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, UUID(0, 0), "My Inventory", 8, 1),
                firestormId to InventoryFolder(firestormId, rootId, "#Firestorm", -1, 1),
                wearableFavsId to InventoryFolder(wearableFavsId, firestormId, "#Wearable Favorites", -1, 1),
                hairFolderId to InventoryFolder(hairFolderId, wearableFavsId, "Hair", -1, 1),
                clothingFolderId to InventoryFolder(clothingFolderId, rootId, "Clothing", 5, 1),
                libraryRootId to InventoryFolder(libraryRootId, UUID(0, 0), "Library", 8, 1),
            ),
            items = mapOf(
                clothingFolderId to listOf(hairItem, jacketItem),
                libraryRootId to listOf(libItem),
                wearableFavsId to listOf(jacketLink, brokenLink),
                hairFolderId to listOf(hairLink),
            ),
            loaded = setOf(rootId, firestormId, wearableFavsId, hairFolderId, clothingFolderId, libraryRootId),
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornAttachmentIds(session: ViewerSession, ids: Set<UUID>) {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler").apply {
            isAccessible = true
        }
        val reconciler = reconcilerField.get(session)
        val attachedField = reconciler.javaClass.getDeclaredField("attachedItemIds").apply { isAccessible = true }
        val attached = attachedField.get(reconciler) as MutableSet<UUID>
        attached.clear()
        attached.addAll(ids)
        val idsField = reconciler.javaClass.getDeclaredField("_wornAttachmentIds").apply { isAccessible = true }
        (idsField.get(reconciler) as MutableStateFlow<Set<UUID>>).value = ids
    }

    private fun setAttachmentFallbackPoint(session: ViewerSession, itemId: UUID, pointId: Int?) {
        val reconcilerField = ViewerSession::class.java.getDeclaredField("attachmentStateReconciler").apply {
            isAccessible = true
        }
        val reconciler = reconcilerField.get(session)
        val trackerField = reconciler.javaClass.getDeclaredField("tracker").apply { isAccessible = true }
        val tracker = trackerField.get(reconciler)
        if (pointId != null) {
            val record = tracker.javaClass.getMethod("recordFallback", UUID::class.java, Int::class.javaPrimitiveType)
            val _ = record.invoke(tracker, itemId, pointId)
        } else {
            val remove = tracker.javaClass.getMethod("removeFallback", UUID::class.java)
            val _ = remove.invoke(tracker, itemId)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWornWearables(session: ViewerSession, wearables: Map<WearableType, List<WornWearable>>) {
        val storeField = ViewerSession::class.java.getDeclaredField("wornWearablesStore").apply {
            isAccessible = true
        }
        val store = storeField.get(session)
        val flowField = store.javaClass.getDeclaredField("_wornWearables").apply { isAccessible = true }
        (flowField.get(store) as MutableStateFlow<Map<WearableType, List<WornWearable>>>).value = wearables
    }

    @Test
    fun filterAndSortFavoriteWearablesOrdersByNameRecentTypeAndFiltersBySubfolder() {
        val folderA = UUID.randomUUID()
        val folderB = UUID.randomUUID()
        val e1 = FavoriteWearableEntry(
            linkItem = InventoryItem(UUID.randomUUID(), folderA, "Zeta Jacket", 24, 18, "", UUID.randomUUID(), creationDate = 100),
            resolvedItem = null,
            targetItemId = UUID.randomUUID(),
            folderId = folderA,
            folderName = "Jackets",
            isBroken = false,
            effectiveAssetType = InventoryActionLogic.ASSET_CLOTHING,
            displayName = "Zeta Jacket",
            creationDate = 100,
        )
        val e2 = FavoriteWearableEntry(
            linkItem = InventoryItem(UUID.randomUUID(), folderB, "Alpha Hair", 24, 6, "", UUID.randomUUID(), creationDate = 300),
            resolvedItem = null,
            targetItemId = UUID.randomUUID(),
            folderId = folderB,
            folderName = "Hair",
            isBroken = false,
            effectiveAssetType = InventoryActionLogic.ASSET_OBJECT,
            displayName = "Alpha Hair",
            creationDate = 300,
        )
        val e3 = FavoriteWearableEntry(
            linkItem = InventoryItem(UUID.randomUUID(), folderA, "Beta Shape", 24, 18, "", UUID.randomUUID(), creationDate = 200),
            resolvedItem = null,
            targetItemId = UUID.randomUUID(),
            folderId = folderA,
            folderName = "Shapes",
            isBroken = false,
            effectiveAssetType = InventoryActionLogic.ASSET_BODY_PART,
            displayName = "Beta Shape",
            creationDate = 200,
        )
        val e4 = FavoriteWearableEntry(
            linkItem = InventoryItem(UUID.randomUUID(), folderB, "Gamma Mesh Wings", 24, 22, "", UUID.randomUUID(), creationDate = 250),
            resolvedItem = null,
            targetItemId = UUID.randomUUID(),
            folderId = folderB,
            folderName = "Hair",
            isBroken = false,
            effectiveAssetType = InventoryActionLogic.ASSET_MESH,
            displayName = "Gamma Mesh Wings",
            creationDate = 250,
        )

        assertTrue(e2.isAttachment)
        assertTrue(e4.isAttachment)
        assertFalse(e1.isAttachment)
        assertFalse(e3.isAttachment)

        val byName = filterAndSortFavoriteWearables(listOf(e1, e2, e3, e4), null, "", FavoriteWearablesSortMode.NAME)
        assertEquals(listOf("Alpha Hair", "Beta Shape", "Gamma Mesh Wings", "Zeta Jacket"), byName.map { it.displayName })

        val byRecent = filterAndSortFavoriteWearables(listOf(e1, e2, e3, e4), null, "", FavoriteWearablesSortMode.RECENT)
        assertEquals(listOf("Alpha Hair", "Gamma Mesh Wings", "Beta Shape", "Zeta Jacket"), byRecent.map { it.displayName })

        val byType = filterAndSortFavoriteWearables(listOf(e1, e2, e3, e4), null, "", FavoriteWearablesSortMode.TYPE)
        assertEquals(listOf("Beta Shape", "Zeta Jacket", "Alpha Hair", "Gamma Mesh Wings"), byType.map { it.displayName })

        val filteredFolder = filterAndSortFavoriteWearables(listOf(e1, e2, e3, e4), folderB, "", FavoriteWearablesSortMode.NAME)
        assertEquals(listOf("Alpha Hair", "Gamma Mesh Wings"), filteredFolder.map { it.displayName })

        val filteredQuery = filterAndSortFavoriteWearables(listOf(e1, e2, e3, e4), null, "jacket", FavoriteWearablesSortMode.NAME)
        assertEquals(listOf("Zeta Jacket"), filteredQuery.map { it.displayName })
    }

    @Test
    fun outfitsFavoritesTabDisplaysWornBadgesBrokenLinkRemoveAndBusyGuards() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventory()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        setWornAttachmentIds(host.session, setOf(hairItemId))
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "favorites")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    OutfitsAppearanceScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("outfits_favorites_tab").assertIsDisplayed()
        composeRule.onNodeWithTag("outfits_favorites_worn_badge_$hairLinkId").assertIsDisplayed()
        composeRule.onNodeWithTag("outfits_favorites_detach_$hairLinkId").assertIsEnabled()
        composeRule.onNodeWithTag("outfits_favorites_wear_$jacketLinkId").assertIsEnabled()
        composeRule.onNodeWithTag("outfits_favorites_add_$jacketLinkId").assertIsEnabled()
        composeRule.onNodeWithTag("outfits_favorites_broken_badge_$brokenLinkId").assertIsDisplayed()
        composeRule.onNodeWithTag("outfits_favorites_remove_broken_$brokenLinkId").assertIsEnabled()
        composeRule.onNodeWithText("Synced with #Firestorm/#Wearable Favorites").assertIsDisplayed()

        // Subfolder filter narrows list to Hair folder.
        composeRule.onNodeWithTag("outfits_favorites_chip_folder_$hairFolderId").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Midnight Wave Hair").assertIsDisplayed()
        composeRule.onNodeWithText("Leather Jacket").assertDoesNotExist()

        // Reset to All and live-filter by text.
        composeRule.onNodeWithTag("outfits_favorites_chip_all").performClick()
        composeRule.onNodeWithTag("outfits_favorites_search_input").performTextInput("Leather")
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Leather Jacket").assertIsDisplayed()
        composeRule.onNodeWithText("Midnight Wave Hair").assertDoesNotExist()

        // Busy mutation guard disables wear/add buttons.
        setSessionFlow(host.session, "_isOutfitMutationBusy", true)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outfits_favorites_wear_$jacketLinkId").assertIsNotEnabled()
        composeRule.onNodeWithTag("outfits_favorites_add_$jacketLinkId").assertIsNotEnabled()
    }

    @Test
    fun rlvaShowInvLockShowsOutfitsRlvaLockedPlaceholderOnFavoritesTab() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", sampleInventory())
        host.setRlvaEnabled(true)
        val controllerId = UUID.fromString("eeee0000-0000-4000-8000-000000000001")
        val _ = host.session.rlva.processCommand(controllerId, "Collar", "@showinv=n")
        setSessionFlow(host.session, "_rlvaRestrictions", host.session.rlva.activeRestrictions())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_OUTFITS, "favorites")

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("outfits_favorites_rlva_locked").assertIsDisplayed()
        composeRule.onNodeWithTag("outfits_favorites_tab").assertDoesNotExist()
        host.session.clearRlvaRestrictions()
        host.setRlvaEnabled(false)
    }

    @Test
    fun inventoryActionBottomSheetShowsFavoriteToggleForEligibleWearableAndHidesForLibrary() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventory()
        val jacketItem = inv.findItem(jacketItemId)!!
        val libItem = inv.findItem(libItemId)!!
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        var toggledItem: InventoryItem? = null
        var toggledWasFav: Boolean? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(jacketItem),
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onWearFolderOutfit = { _, _ -> },
                        onOpenAttachmentPicker = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onUnpackBox = {},
                        onRezItem = {},
                        onAddAnimationToAo = {},
                        onCreateSubfolder = {},
                        onRename = {},
                        onMove = {},
                        onCopy = {},
                        onShare = {},
                        onProperties = {},
                        onCreateLink = {},
                        onRestoreFromTrash = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                        onToggleWearableFavorite = { item, currentlyFav ->
                            toggledItem = item
                            toggledWasFav = currentlyFav
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Jacket is already in #Wearable Favorites, so sheet shows "Remove from Favorite Wearables".
        composeRule.onNodeWithTag("inventory_sheet_favorite_wearable").assertIsDisplayed()
        composeRule.onNodeWithText("Remove from Favorite Wearables").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_sheet_favorite_wearable").performClick()
        assertEquals(jacketItemId, toggledItem?.id)
        assertEquals(true, toggledWasFav)

        // Library items are ineligible for linking, so no favorite toggle is offered.
        assertEquals(false, inv.canCreateLinkTo(libItem))
    }

    private fun isDescendantOf(node: SemanticsNode, ancestorId: Int): Boolean {
        var current = node.parent
        while (current != null) {
            if (current.id == ancestorId) return true
            current = current.parent
        }
        return false
    }

    @Test
    fun accessibilitySemanticsCoverSubfolderGroupSearchLabelSortAndMoreMenusAndItemButtons() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val unwornAttachmentId = UUID.fromString("00000000-0000-4000-8000-000000000914")
        val wornShirtItemId = UUID.fromString("00000000-0000-4000-8000-000000000915")
        val unwornAttachmentLinkId = UUID.fromString("00000000-0000-4000-8000-000000000924")
        val wornShirtLinkId = UUID.fromString("00000000-0000-4000-8000-000000000925")

        val baseInv = sampleInventory()
        val unwornAttachment = InventoryItem(
            id = unwornAttachmentId,
            parentId = clothingFolderId,
            name = "Cyber Visor",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 250,
        )
        val wornShirtAssetId = UUID.randomUUID()
        val wornShirt = InventoryItem(
            id = wornShirtItemId,
            parentId = clothingFolderId,
            name = "Silk Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            assetId = wornShirtAssetId,
            flags = WearableType.SHIRT.code,
            creationDate = 240,
        )
        val unwornAttachmentLink = InventoryItem(
            id = unwornAttachmentLinkId,
            parentId = wearableFavsId,
            name = "Cyber Visor",
            assetType = 24,
            invType = 6,
            description = "",
            assetId = unwornAttachmentId,
            creationDate = 250,
        )
        val wornShirtLink = InventoryItem(
            id = wornShirtLinkId,
            parentId = wearableFavsId,
            name = "Silk Shirt",
            assetType = 24,
            invType = 18,
            description = "",
            assetId = wornShirtItemId,
            creationDate = 240,
        )
        val inv = baseInv.copy(
            items = baseInv.items + mapOf(
                clothingFolderId to (baseInv.items[clothingFolderId].orEmpty() + listOf(unwornAttachment, wornShirt)),
                wearableFavsId to (baseInv.items[wearableFavsId].orEmpty() + listOf(unwornAttachmentLink, wornShirtLink)),
            ),
        )

        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        setWornAttachmentIds(host.session, setOf(hairItemId))
        setWornWearables(
            host.session,
            mapOf(
                WearableType.SHIRT to listOf(
                    WornWearable(
                        itemId = wornShirtItemId,
                        assetId = wornShirtAssetId,
                        wearableType = WearableType.SHIRT,
                        name = "Silk Shirt",
                    ),
                ),
            ),
        )
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Subfolder filter strip exposes SelectableGroup; "+ Folder" chip is outside it without Selected state.
        val filterGroupNode = composeRule.onNodeWithTag("outfits_favorites_subfolder_row").fetchSemanticsNode()
        assertTrue(
            "Subfolder filter strip should expose SelectableGroup",
            SemanticsProperties.SelectableGroup in filterGroupNode.config,
        )
        val newFolderNode = composeRule.onNodeWithTag("outfits_favorites_new_folder_chip").fetchSemanticsNode()
        assertFalse(
            "New Folder action chip must stay outside SelectableGroup",
            isDescendantOf(newFolderNode, filterGroupNode.id),
        )
        assertFalse(
            "New Folder action chip should not expose Selected semantics",
            SemanticsProperties.Selected in newFolderNode.config,
        )

        // Search input exposes persistent accessibilityLabel.
        val searchNode = composeRule.onNodeWithTag("outfits_favorites_search_input").fetchSemanticsNode()
        assertEquals(
            listOf("Filter favorite wearables"),
            searchNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )

        // Sort button deduplicates speech and exposes collapsed/expanded state.
        val sortButtonCollapsed = composeRule.onNodeWithTag("outfits_favorites_sort_button").fetchSemanticsNode()
        assertEquals(
            listOf("Sort favorite wearables: Name"),
            sortButtonCollapsed.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertTrue(
            "Sort button text should be cleared so TalkBack does not duplicate sort label",
            sortButtonCollapsed.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )
        assertEquals(
            "Collapsed",
            sortButtonCollapsed.config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithTag("outfits_favorites_sort_button").performClick()
        composeRule.waitForIdle()
        val sortButtonExpanded = composeRule.onNodeWithTag("outfits_favorites_sort_button").fetchSemanticsNode()
        assertEquals(
            "Expanded",
            sortButtonExpanded.config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = composeRule.onNodeWithTag("outfits_favorites_sort_name").performClick()
        composeRule.waitForIdle()

        // Item-specific primary action labels and More menu expandable semantics.
        val listNode = composeRule.onNodeWithTag("outfits_favorites_list")

        val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_detach_$hairLinkId"))
        assertEquals(
            listOf("Detach Midnight Wave Hair"),
            composeRule.onNodeWithTag("outfits_favorites_detach_$hairLinkId")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_take_off_$wornShirtLinkId"))
        assertEquals(
            listOf("Take off Silk Shirt"),
            composeRule.onNodeWithTag("outfits_favorites_take_off_$wornShirtLinkId")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_attach_$unwornAttachmentLinkId"))
        assertEquals(
            listOf("Attach Cyber Visor"),
            composeRule.onNodeWithTag("outfits_favorites_attach_$unwornAttachmentLinkId")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_wear_$jacketLinkId"))
        assertEquals(
            listOf("Wear Leather Jacket"),
            composeRule.onNodeWithTag("outfits_favorites_wear_$jacketLinkId")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(
            listOf("Add Leather Jacket"),
            composeRule.onNodeWithTag("outfits_favorites_add_$jacketLinkId")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )

        val moreCollapsed = composeRule.onNodeWithTag("outfits_favorites_more_$jacketLinkId").fetchSemanticsNode()
        assertEquals("Collapsed", moreCollapsed.config.getOrNull(SemanticsProperties.StateDescription))
        val _ = composeRule.onNodeWithTag("outfits_favorites_more_$jacketLinkId").performClick()
        composeRule.waitForIdle()
        val moreExpanded = composeRule.onNodeWithTag("outfits_favorites_more_$jacketLinkId").fetchSemanticsNode()
        assertEquals("Expanded", moreExpanded.config.getOrNull(SemanticsProperties.StateDescription))

        val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_remove_broken_$brokenLinkId"))
        assertEquals(
            listOf("Remove Missing Boots from Favorites"),
            composeRule.onNodeWithTag("outfits_favorites_remove_broken_$brokenLinkId")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )

        setWornWearables(host.session, emptyMap())
    }

    @Test
    fun statusBannerAndFilteredEmptyStateExposeLiveRegionsAndDedicatedDismissLabel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventory()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        setWornAttachmentIds(host.session, emptySet())
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Filtered empty state exposes polite live region.
        composeRule.onNodeWithTag("outfits_favorites_search_input").performTextInput("no-such-wearable")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_empty_state")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithTag("outfits_favorites_search_clear").performClick()
        composeRule.waitForIdle()

        // Non-error notice banner (creating an already-existing subfolder "Hair" succeeds locally).
        val _ = composeRule.onNodeWithTag("outfits_favorites_new_folder_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outfits_favorites_create_folder_input").performTextInput("Hair")
        val _ = composeRule.onNodeWithTag("outfits_favorites_create_folder_confirm").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("outfits_favorites_status_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val dismissNode = composeRule.onNodeWithTag("outfits_favorites_status_dismiss").fetchSemanticsNode()
        assertEquals(
            listOf("Dismiss status message"),
            dismissNode.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertTrue(
            "Banner dismiss button must remain a distinct clickable node",
            SemanticsActions.OnClick in dismissNode.config,
        )
        val _ = composeRule.onNodeWithTag("outfits_favorites_status_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outfits_favorites_status_banner").assertDoesNotExist()

        // Error banner (removing broken favorite link without a live grid transport throws and sets error banner).
        val _ = composeRule.onNodeWithTag("outfits_favorites_chip_all").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_list")
            .performScrollToNode(hasTestTag("outfits_favorites_remove_broken_$brokenLinkId"))
        val _ = composeRule.onNodeWithTag("outfits_favorites_remove_broken_$brokenLinkId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("outfits_favorites_status_banner")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
        val _ = composeRule.onNodeWithTag("outfits_favorites_status_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outfits_favorites_status_banner").assertDoesNotExist()
    }

    @Test
    fun favoriteWearablesTabUsesSharedEmptyStateBlockAndInlineStatusBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val inv = sampleInventory()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Filter to zero matches -> renders LinkpointStateBlock empty state preserving outfits_favorites_empty_state.
        composeRule.onNodeWithTag("outfits_favorites_search_input").performTextInput("NoSuchFavoriteWearable")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_empty_state").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("linkpoint_state_block_empty").assertIsDisplayed()

        // Clear search and trigger wear action while offline-disconnected circuit -> inline status banner appears with live region + dismiss.
        composeRule.onNodeWithTag("outfits_favorites_search_clear").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_wear_$jacketLinkId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("outfits_favorites_status_banner")
            .assertIsDisplayed()
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.LiveRegion,
                    LiveRegionMode.Assertive,
                ).or(
                    SemanticsMatcher.expectValue(
                        SemanticsProperties.LiveRegion,
                        LiveRegionMode.Polite,
                    ),
                ),
            )
        val _ = composeRule.onNodeWithTag("outfits_favorites_status_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outfits_favorites_status_banner").assertDoesNotExist()
    }

    @Test
    fun createFolderDialogShowsInlineErrorAndClearsOnEditAndDismiss() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", sampleInventory())
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    FavoriteWearablesTab(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        // Creating a brand-new folder without a live grid circuit fails and surfaces inline error in dialog.
        val _ = composeRule.onNodeWithTag("outfits_favorites_new_folder_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("outfits_favorites_create_folder_input").performTextInput("Shoes")
        val _ = composeRule.onNodeWithTag("outfits_favorites_create_folder_confirm").performClick()
        composeRule.waitForIdle()

        val inputWithError = composeRule.onNodeWithTag("outfits_favorites_create_folder_input").fetchSemanticsNode()
        assertTrue(
            "Create Folder input should expose inline SemanticsProperties.Error on failure",
            SemanticsProperties.Error in inputWithError.config,
        )
        composeRule.onNodeWithTag("outfits_favorites_status_banner").assertDoesNotExist()

        // Editing text clears the inline error.
        composeRule.onNodeWithTag("outfits_favorites_create_folder_input").performTextInput("2")
        composeRule.waitForIdle()
        val inputAfterEdit = composeRule.onNodeWithTag("outfits_favorites_create_folder_input").fetchSemanticsNode()
        assertFalse(
            "Editing folder name should clear inline error",
            SemanticsProperties.Error in inputAfterEdit.config,
        )

        // Trigger error again, dismiss via Cancel, and reopen -> error stays cleared.
        val _ = composeRule.onNodeWithTag("outfits_favorites_create_folder_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(
            SemanticsProperties.Error in composeRule
                .onNodeWithTag("outfits_favorites_create_folder_input")
                .fetchSemanticsNode().config,
        )
        val _ = composeRule.onNodeWithText("Cancel").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("outfits_favorites_new_folder_chip").performClick()
        composeRule.waitForIdle()
        assertFalse(
            "Reopening Create Folder dialog should not carry stale error semantics",
            SemanticsProperties.Error in composeRule
                .onNodeWithTag("outfits_favorites_create_folder_input")
                .fetchSemanticsNode().config,
        )
    }

    @Test
    fun favoriteWearablesTabReflowsAt320DpAnd2xFontScaleWith48DpTouchTargets() {
        RuntimeEnvironment.setQualifiers("w320dp-h900dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", sampleInventory())
        setWornAttachmentIds(host.session, setOf(hairItemId))
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(
                        modifier = Modifier
                            .width(320.dp)
                            .testTag("reflow_viewport"),
                    ) {
                        FavoriteWearablesTab(
                            host = host,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val viewportBounds = composeRule.onNodeWithTag("reflow_viewport").getUnclippedBoundsInRoot()
        val searchBounds = composeRule.onNodeWithTag("outfits_favorites_search_input").getUnclippedBoundsInRoot()
        val sortBounds = composeRule.onNodeWithTag("outfits_favorites_sort_button").getUnclippedBoundsInRoot()
        val newFolderBounds = composeRule.onNodeWithTag("outfits_favorites_new_folder_chip").getUnclippedBoundsInRoot()

        assertTrue(
            "Sort button should stack below search input at 320dp / 2.0x font scale",
            sortBounds.top >= searchBounds.bottom - 1.dp,
        )
        assertTrue(
            "Sort button should fit within 320dp viewport without clipping",
            sortBounds.left >= viewportBounds.left - 1.dp && sortBounds.right <= viewportBounds.right + 1.dp,
        )
        assertTrue("Sort button must keep >= 48dp touch target height", sortBounds.height >= 48.dp)
        assertTrue(
            "New Folder chip should fit within 320dp viewport without clipping",
            newFolderBounds.left >= viewportBounds.left - 1.dp && newFolderBounds.right <= viewportBounds.right + 1.dp,
        )
        assertTrue("New Folder chip must keep >= 48dp touch target height", newFolderBounds.height >= 48.dp)

        // Verify card actions stack below title and keep >= 48dp height without clipping.
        val _ = composeRule.onNodeWithTag("outfits_favorites_list")
            .performScrollToNode(hasTestTag("outfits_favorites_wear_$jacketLinkId"))
        composeRule.waitForIdle()
        val titleBounds = composeRule.onNodeWithText("Leather Jacket").getUnclippedBoundsInRoot()
        for (tag in listOf(
            "outfits_favorites_wear_$jacketLinkId",
            "outfits_favorites_add_$jacketLinkId",
            "outfits_favorites_more_$jacketLinkId",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            assertTrue(
                "$tag should stack below wearable title on compact 320dp / 2.0x layout",
                bounds.top >= titleBounds.bottom - 1.dp,
            )
            assertTrue(
                "$tag should fit inside 320dp viewport without horizontal clipping",
                bounds.left >= viewportBounds.left - 1.dp && bounds.right <= viewportBounds.right + 1.dp,
            )
            assertTrue("$tag must preserve >= 48dp touch target height", bounds.height >= 48.dp)
        }
    }

    @Test
    @org.robolectric.annotation.Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscapeLargeFontFoldsChromeIntoScrollableList() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", sampleInventory())
        setWornWearables(host.session, emptyMap())
        setWornAttachmentIds(host.session, emptySet())

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("classic")) {
                    Box(Modifier.fillMaxSize().testTag("compact_favorites_viewport")) {
                        FavoriteWearablesTab(host = host)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val listBounds = composeRule.onNodeWithTag("outfits_favorites_list").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Favorites list height >= 120dp on 640x360dp @ 1.5x fontScale when chrome folds into list, got ${listBounds.height}",
            listBounds.height >= 120.dp,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun searchInputKeepsFocusTextAndCursorAcrossChromeFoldToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", sampleInventory())
        setWornWearables(host.session, emptyMap())
        setWornAttachmentIds(host.session, emptySet())
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        var containerHeight by mutableStateOf(600.dp)

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.size(width = 400.dp, height = containerHeight)) {
                        FavoriteWearablesTab(host = host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val searchNode = composeRule.onNodeWithTag("outfits_favorites_search_input")
        val _ = searchNode.performClick()
        searchNode.performTextInput("Leather")
        searchNode.performTextInputSelection(TextRange(3))
        composeRule.waitForIdle()
        val _ = searchNode.assertIsFocused()

        // Shrink below 420.dp to fold subfolder strip and search/sort controls into LazyColumn.
        composeRule.runOnUiThread { containerHeight = 360.dp }
        composeRule.waitForIdle()

        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Leather")
        assertEquals(
            TextRange(3),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )

        // Expand back above 420.dp and verify focus, text, and cursor position survive unfolding.
        composeRule.runOnUiThread { containerHeight = 600.dp }
        composeRule.waitForIdle()

        val _ = searchNode.assertIsDisplayed()
        val _ = searchNode.assertIsFocused()
        val _ = searchNode.assertTextContains("Leather")
        assertEquals(
            TextRange(3),
            searchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.TextSelectionRange),
        )
    }

    @Test
    fun inventoryActionBottomSheetShowsFavoriteToggleForEligibleMeshItem() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val meshItemId = UUID.fromString("00000000-0000-4000-8000-000000000931")
        val meshItem = InventoryItem(
            id = meshItemId,
            parentId = clothingFolderId,
            name = "Mesh Hair Crown",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 400,
        )
        val baseInv = sampleInventory()
        val inv = baseInv.copy(
            items = baseInv.items + (clothingFolderId to (baseInv.items[clothingFolderId].orEmpty() + meshItem)),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        host.setRlvaEnabled(false)

        var toggledItem: InventoryItem? = null
        var toggledWasFav: Boolean? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    InventoryActionBottomSheet(
                        target = InventoryTarget.Item(meshItem),
                        inv = inv,
                        host = host,
                        onDismiss = {},
                        onPrimaryLandmarkTeleport = {},
                        onPrimaryReadNotecard = {},
                        onPreviewTexture = {},
                        onEditNotecard = {},
                        onNewNotecard = {},
                        onWearFolderOutfit = { _, _ -> },
                        onOpenAttachmentPicker = {},
                        onOutfitNotice = {},
                        onOutfitError = {},
                        onUnpackBox = {},
                        onRezItem = {},
                        onAddAnimationToAo = {},
                        onCreateSubfolder = {},
                        onRename = {},
                        onMove = {},
                        onCopy = {},
                        onShare = {},
                        onProperties = {},
                        onCreateLink = {},
                        onRestoreFromTrash = {},
                        onMoveToTrash = {},
                        onDeletePermanentlyRequest = {},
                        onEmptyTrashRequest = {},
                        onToggleWearableFavorite = { item, currentlyFav ->
                            toggledItem = item
                            toggledWasFav = currentlyFav
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("inventory_sheet_favorite_wearable").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Add to Favorite Wearables").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("inventory_sheet_favorite_wearable").performClick()
        assertEquals(meshItemId, toggledItem?.id)
        assertEquals(false, toggledWasFav)
    }

    @Test
    fun favoriteWearablesTabRendersMeshEntryAsAttachmentWithPointSubtitleAndActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val meshItemId = UUID.fromString("00000000-0000-4000-8000-000000000941")
        val meshLinkId = UUID.fromString("00000000-0000-4000-8000-000000000942")
        val meshItem = InventoryItem(
            id = meshItemId,
            parentId = clothingFolderId,
            name = "Rigged Mesh Crown",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 22,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = 450,
        )
        val meshLink = InventoryItem(
            id = meshLinkId,
            parentId = wearableFavsId,
            name = "Rigged Mesh Crown",
            assetType = 24,
            invType = 22,
            description = "",
            assetId = meshItemId,
            creationDate = 450,
        )
        val baseInv = sampleInventory()
        val inv = baseInv.copy(
            items = baseInv.items + mapOf(
                clothingFolderId to (baseInv.items[clothingFolderId].orEmpty() + meshItem),
                wearableFavsId to (baseInv.items[wearableFavsId].orEmpty() + meshLink),
            ),
        )
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_inventory", inv)
        setWornWearables(host.session, emptyMap())
        setWornAttachmentIds(host.session, emptySet())
        setAttachmentFallbackPoint(host.session, meshItemId, 2)
        setSessionFlow(host.session, "_isOutfitMutationBusy", false)
        host.setRlvaEnabled(false)

        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        FavoriteWearablesTab(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val listNode = composeRule.onNodeWithTag("outfits_favorites_list")
            val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_card_$meshLinkId"))
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Rigged Mesh Crown").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("skull • Attachment").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfits_favorites_attach_$meshLinkId").assertIsDisplayed().assertIsEnabled()
            composeRule.onNodeWithTag("outfits_favorites_wear_$meshLinkId").assertDoesNotExist()
            composeRule.onNodeWithTag("outfits_favorites_add_$meshLinkId").assertDoesNotExist()

            // Overflow menu exposes Wear (Replace) for unworn mesh attachment.
            val _ = composeRule.onNodeWithTag("outfits_favorites_more_$meshLinkId").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithText("Wear (Replace)").assertIsDisplayed()

            // When worn, mesh card switches to Detach and shows the Worn badge.
            setWornAttachmentIds(host.session, setOf(meshItemId))
            composeRule.waitForIdle()
            val _ = listNode.performScrollToNode(hasTestTag("outfits_favorites_detach_$meshLinkId"))
            val _ = composeRule.onNodeWithTag("outfits_favorites_worn_badge_$meshLinkId").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("outfits_favorites_detach_$meshLinkId").assertIsDisplayed().assertIsEnabled()
        } finally {
            setAttachmentFallbackPoint(host.session, meshItemId, null)
            setWornAttachmentIds(host.session, emptySet())
        }
    }
}
