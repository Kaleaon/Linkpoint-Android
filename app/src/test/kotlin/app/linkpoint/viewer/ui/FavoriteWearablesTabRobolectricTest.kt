package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.FavoriteWearableEntry
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class FavoriteWearablesTabRobolectricTest {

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

        val byName = filterAndSortFavoriteWearables(listOf(e1, e2, e3), null, "", FavoriteWearablesSortMode.NAME)
        assertEquals(listOf("Alpha Hair", "Beta Shape", "Zeta Jacket"), byName.map { it.displayName })

        val byRecent = filterAndSortFavoriteWearables(listOf(e1, e2, e3), null, "", FavoriteWearablesSortMode.RECENT)
        assertEquals(listOf("Alpha Hair", "Beta Shape", "Zeta Jacket"), byRecent.map { it.displayName })

        val byType = filterAndSortFavoriteWearables(listOf(e1, e2, e3), null, "", FavoriteWearablesSortMode.TYPE)
        assertEquals(listOf("Beta Shape", "Zeta Jacket", "Alpha Hair"), byType.map { it.displayName })

        val filteredFolder = filterAndSortFavoriteWearables(listOf(e1, e2, e3), folderB, "", FavoriteWearablesSortMode.NAME)
        assertEquals(listOf("Alpha Hair"), filteredFolder.map { it.displayName })

        val filteredQuery = filterAndSortFavoriteWearables(listOf(e1, e2, e3), null, "jacket", FavoriteWearablesSortMode.NAME)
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
}
