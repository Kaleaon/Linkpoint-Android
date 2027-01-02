package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventorySortOrder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class InventoryActionLogicPart4Test : InventoryActionLogicTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun capabilitiesAndShareValidationRespectRlvaRezAndShareGates() {
        val base = sampleState()
        val giftFolderId = UUID.fromString("00000000-0000-4000-8000-000000000901")
        val boxItem = InventoryItem(
            id = UUID.fromString("00000000-0000-4000-8000-000000000902"),
            parentId = giftFolderId,
            name = "Mesh Crate",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val state = base.copy(
            folders = base.folders + (giftFolderId to InventoryFolder(giftFolderId, rootId, "Gifts", -1, 1)),
            items = base.items + (giftFolderId to listOf(boxItem)),
            loaded = base.loaded + giftFolderId,
        )
        val itemTarget = InventoryTarget.Item(boxItem)
        val folderTarget = InventoryTarget.Folder(state.folders[giftFolderId]!!)

        // Default (unrestricted) allows both rez and share
        val unrestrictedItem = InventoryActionLogic.capabilitiesFor(state, itemTarget)
        assertTrue(unrestrictedItem.canRez)
        assertTrue(unrestrictedItem.canShare)
        assertNull(InventoryActionLogic.shareValidationError(state, itemTarget))

        val unrestrictedFolder = InventoryActionLogic.capabilitiesFor(state, folderTarget)
        assertFalse(unrestrictedFolder.canRez)
        assertTrue(unrestrictedFolder.canShare)
        assertNull(InventoryActionLogic.shareValidationError(state, folderTarget))

        // @rez=n disables canRez while leaving canShare intact
        val rezBlocked = InventoryActionLogic.capabilitiesFor(state, itemTarget, rlvaAllowsRez = false)
        assertFalse(rezBlocked.canRez)
        assertTrue(rezBlocked.canShare)

        // @share=n disables canShare for single item, folder, and bulk targets and returns RLVA_RESTRICTED
        val shareBlockedItem = InventoryActionLogic.capabilitiesFor(state, itemTarget, rlvaAllowsShare = false)
        assertTrue(shareBlockedItem.canRez)
        assertFalse(shareBlockedItem.canShare)
        assertEquals(
            InventoryShareBlockedReason.RLVA_RESTRICTED,
            InventoryActionLogic.shareValidationError(state, itemTarget, rlvaAllowsShare = false),
        )

        val shareBlockedFolder = InventoryActionLogic.capabilitiesFor(state, folderTarget, rlvaAllowsShare = false)
        assertFalse(shareBlockedFolder.canShare)
        assertEquals(
            InventoryShareBlockedReason.RLVA_RESTRICTED,
            InventoryActionLogic.shareValidationError(state, folderTarget, rlvaAllowsShare = false),
        )

        val bulkUnrestricted = InventoryActionLogic.bulkCapabilitiesFor(state, listOf(itemTarget, folderTarget))
        assertTrue(bulkUnrestricted.canShare)
        assertNull(InventoryActionLogic.bulkShareValidationError(state, listOf(itemTarget, folderTarget)))

        val bulkBlocked = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(itemTarget, folderTarget),
            rlvaAllowsShare = false,
        )
        assertFalse(bulkBlocked.canShare)
        assertEquals(
            InventoryShareBlockedReason.RLVA_RESTRICTED,
            InventoryActionLogic.bulkShareValidationError(state, listOf(itemTarget, folderTarget), rlvaAllowsShare = false),
        )
    }

    @Test
    fun canWearFolderAllowsPersonalAndLibraryFoldersWhileExcludingTrashAndCurrentOutfit() {
        val base = sampleState()
        val libRootId = UUID.fromString("00000000-0000-4000-8000-000000000100")
        val libOutfitsId = UUID.fromString("00000000-0000-4000-8000-000000000105")
        val libOwnerId = UUID.fromString("11111111-1111-0000-0000-000100bba000")
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val cofSubfolderId = UUID.fromString("00000000-0000-4000-8000-000000000047")

        val libRoot = InventoryFolder(libRootId, null, "Library", 8, 1)
        val libOutfits = InventoryFolder(libOutfitsId, libRootId, "Starter Outfits", 5, 1)
        val cofFolder = InventoryFolder(cofId, rootId, "Current Outfit", 46, 1)
        val cofSubfolder = InventoryFolder(cofSubfolderId, cofId, "COF Subfolder", -1, 1)

        val state = base.copy(
            libraryRootId = libRootId,
            libraryOwnerId = libOwnerId,
            folders = base.folders + mapOf(
                libRootId to libRoot,
                libOutfitsId to libOutfits,
                cofId to cofFolder,
                cofSubfolderId to cofSubfolder,
            ),
            loaded = base.loaded + setOf(libRootId, libOutfitsId, cofId, cofSubfolderId),
        )

        // Personal folders are wearable.
        assertTrue(InventoryActionLogic.canWearFolder(state, requireNotNull(state.folders[rootId])))
        assertTrue(InventoryActionLogic.canWearFolder(state, requireNotNull(state.folders[customFolderId])))
        assertTrue(InventoryActionLogic.canWearFolder(state, requireNotNull(state.folders[nestedCustomId])))

        // Read-only Library folders are wearable even though write capabilities remain disabled.
        assertTrue(InventoryActionLogic.canWearFolder(state, libRoot))
        assertTrue(InventoryActionLogic.canWearFolder(state, libOutfits))
        val libCaps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(libOutfits))
        assertFalse(libCaps.canCreateSubfolder)
        assertFalse(libCaps.canRename)
        assertFalse(libCaps.canMove)
        assertFalse(libCaps.canMoveToTrash)
        assertFalse(libCaps.canDeletePermanentlyWithConfirm)

        // Trash root and Trash descendants are not wearable.
        assertFalse(InventoryActionLogic.canWearFolder(state, requireNotNull(state.folders[trashId])))
        assertFalse(InventoryActionLogic.canWearFolder(state, requireNotNull(state.folders[trashedSubfolderId])))

        // Current Outfit root and descendants are not wearable.
        assertFalse(InventoryActionLogic.canWearFolder(state, cofFolder))
        assertFalse(InventoryActionLogic.canWearFolder(state, cofSubfolder))
    }

    @Test
    fun outfitMutationGuardsEvaluateConnectionBusyAndMandatoryFlags() {
        val activeFolderId = UUID.fromString("00000000-0000-4000-8000-000000000999")

        assertFalse(InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy = false, activeOutfitOperationFolderId = null))
        assertTrue(InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy = true, activeOutfitOperationFolderId = null))
        assertTrue(InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy = false, activeOutfitOperationFolderId = activeFolderId))
        assertTrue(InventoryActionLogic.isOutfitMutationBusy(isSessionOutfitMutationBusy = true, activeOutfitOperationFolderId = activeFolderId))

        assertTrue(InventoryActionLogic.canMutateOutfit(isConnected = true, isOutfitMutationBusy = false))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = false, isOutfitMutationBusy = false))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = true, isOutfitMutationBusy = true))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = false, isOutfitMutationBusy = true))
        assertFalse(InventoryActionLogic.canMutateOutfit(isConnected = true, isOutfitMutationBusy = false, isMandatory = true))

        assertTrue(InventoryActionLogic.canTakeOffWearable(isConnected = true, isOutfitMutationBusy = false, isMandatory = false))
        assertFalse(InventoryActionLogic.canTakeOffWearable(isConnected = true, isOutfitMutationBusy = false, isMandatory = true))
        assertFalse(InventoryActionLogic.canTakeOffWearable(isConnected = false, isOutfitMutationBusy = false, isMandatory = false))
        assertFalse(InventoryActionLogic.canTakeOffWearable(isConnected = true, isOutfitMutationBusy = true, isMandatory = false))

        assertEquals(1f, InventoryActionLogic.outfitActionAlpha(enabled = true), 0f)
        assertEquals(
            ThemedControlStateTokens.DISABLED_ALPHA,
            InventoryActionLogic.outfitActionAlpha(enabled = false),
            0f,
        )
    }

    @Test
    fun routeOutfitActionResultPairsFeedbackWithIsErrorForAllVariantsAndBlankFallback() {
        val successOutcome = InventoryActionLogic.routeOutfitActionResult(
            result = OutfitActionResult.Success(itemCount = 1, detail = "Worn"),
        ) { OutfitActionFeedback.Text("Wearing Shirt") }
        assertFalse(successOutcome.isError)
        assertEquals(OutfitActionFeedback.Text("Wearing Shirt"), successOutcome.feedback)

        val failureCases = listOf(
            OutfitActionResult.NotConnected to OutfitActionFeedback.Resource(R.string.outfits_action_not_connected),
            OutfitActionResult.BlockedByRlva("Locked by RLVa") to OutfitActionFeedback.Text("Locked by RLVa"),
            OutfitActionResult.BlockedByRlva(" ") to OutfitActionFeedback.Resource(R.string.outfits_action_blocked_by_rlva),
            OutfitActionResult.MandatoryBodyPart(WearableType.SHAPE) to OutfitActionFeedback.Resource(
                R.string.outfits_action_mandatory_body_part,
                listOf(WearableType.SHAPE.label),
            ),
            OutfitActionResult.MandatoryBodyPart(null) to OutfitActionFeedback.Resource(
                R.string.outfits_action_mandatory_body_part_generic,
            ),
            OutfitActionResult.UnsupportedItem(7, "Notecards cannot be worn.") to OutfitActionFeedback.Text("Notecards cannot be worn."),
            OutfitActionResult.UnsupportedItem(7, "") to OutfitActionFeedback.Resource(R.string.outfits_action_unsupported_item),
            OutfitActionResult.NotWorn("Shirt is not worn.") to OutfitActionFeedback.Text("Shirt is not worn."),
            OutfitActionResult.NotWorn("") to OutfitActionFeedback.Resource(R.string.outfits_action_not_worn),
            OutfitActionResult.Failed("Broken link") to OutfitActionFeedback.Text("Broken link"),
            OutfitActionResult.Failed("  ") to OutfitActionFeedback.Resource(R.string.outfits_action_failed),
        )
        for ((result, expectedFeedback) in failureCases) {
            val outcome = InventoryActionLogic.routeOutfitActionResult(result) {
                OutfitActionFeedback.Text("should not be called")
            }
            assertTrue("Expected isError=true for $result", outcome.isError)
            assertEquals(expectedFeedback, outcome.feedback)
        }

        // Blank error message falls back to contextual fallbackErrorMessage; non-blank error and success stay untouched.
        assertEquals(
            "Could not attach item.",
            InventoryActionLogic.resolveOutfitActionMessage(
                rawMessage = "   ",
                isError = true,
                fallbackErrorMessage = "Could not attach item.",
            ),
        )
        assertEquals(
            "Blocked by RLVa",
            InventoryActionLogic.resolveOutfitActionMessage(
                rawMessage = "Blocked by RLVa",
                isError = true,
                fallbackErrorMessage = "Could not attach item.",
            ),
        )
        assertEquals(
            "",
            InventoryActionLogic.resolveOutfitActionMessage(
                rawMessage = "",
                isError = false,
                fallbackErrorMessage = "Could not attach item.",
            ),
        )

        // Dispatch helper routes non-errors to onNotice and errors to onError.
        val notices = mutableListOf<String>()
        val errors = mutableListOf<String>()
        InventoryActionLogic.dispatchOutfitActionOutcome(
            outcome = FormattedOutfitActionOutcome(message = "Detached Hat.", isError = false),
            onNotice = notices::add,
            onError = errors::add,
        )
        InventoryActionLogic.dispatchOutfitActionOutcome(
            outcome = FormattedOutfitActionOutcome(message = "Locked by RLVa", isError = true),
            onNotice = notices::add,
            onError = errors::add,
        )
        assertEquals(listOf("Detached Hat."), notices)
        assertEquals(listOf("Locked by RLVa"), errors)
    }

    @Test
    fun projectItemsByAssetTypeInventoryStateExcludesTrashLibraryAndLinksTargetingThem() = runBlocking {
        val gesturesId = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val libraryGesturesId = UUID.fromString("00000000-0000-4000-8000-000000000098")
        val folders = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(gesturesId, rootId, "Gestures", 21, 1),
            InventoryFolder(trashId, rootId, "Trash", 14, 1),
            InventoryFolder(trashedSubfolderId, trashId, "Old Gestures", -1, 1),
            InventoryFolder(libraryRootId, null, "Library", 8, 1),
            InventoryFolder(libraryGesturesId, libraryRootId, "Library Gestures", 21, 1),
        ).associateBy { it.id }

        val personalGesture = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000201"),
            parentId = gesturesId,
            name = "Personal Wave",
            assetType = InventoryActionLogic.ASSET_GESTURE,
            invType = 20,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000201"),
        )
        val trashRootGesture = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000202"),
            parentId = trashId,
            name = "Trash Root Wave",
            assetType = InventoryActionLogic.ASSET_GESTURE,
            invType = 20,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000202"),
        )
        val trashSubfolderGesture = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000203"),
            parentId = trashedSubfolderId,
            name = "Trash Subfolder Wave",
            assetType = InventoryActionLogic.ASSET_GESTURE,
            invType = 20,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000203"),
        )
        val libraryGesture = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000204"),
            parentId = libraryGesturesId,
            name = "Library Wave",
            assetType = InventoryActionLogic.ASSET_GESTURE,
            invType = 20,
            description = "",
            assetId = UUID.fromString("20000000-0000-4000-8000-000000000204"),
        )
        val personalLinkToPersonal = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000205"),
            parentId = gesturesId,
            name = "Link To Personal",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 20,
            description = "",
            assetId = personalGesture.id,
        )
        val personalLinkToTrash = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000206"),
            parentId = gesturesId,
            name = "Link To Trash",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 20,
            description = "",
            assetId = trashSubfolderGesture.id,
        )
        val personalLinkToLibrary = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000207"),
            parentId = gesturesId,
            name = "Link To Library",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 20,
            description = "",
            assetId = libraryGesture.id,
        )

        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = folders,
            items = mapOf(
                gesturesId to listOf(personalGesture, personalLinkToPersonal, personalLinkToTrash, personalLinkToLibrary),
                trashId to listOf(trashRootGesture),
                trashedSubfolderId to listOf(trashSubfolderGesture),
                libraryGesturesId to listOf(libraryGesture),
            ),
        )

        val allGestures = InventoryActionLogic.projectItemsByAssetType(
            state = state,
            assetType = InventoryActionLogic.ASSET_GESTURE,
        )
        assertEquals(
            listOf("Library Wave", "Personal Wave", "Trash Root Wave", "Trash Subfolder Wave"),
            allGestures.map { it.name },
        )

        val personalOnlyGestures = InventoryActionLogic.projectItemsByAssetTypeOffMainThread(
            state = state,
            assetType = InventoryActionLogic.ASSET_GESTURE,
            excludeTrash = true,
            excludeLibrary = true,
        )
        assertEquals(listOf("Personal Wave"), personalOnlyGestures.map { it.name })

        val personalOnlyLinks = InventoryActionLogic.projectItemsByAssetType(
            state = state,
            assetType = InventoryActionLogic.ASSET_LINK,
            excludeTrash = true,
            excludeLibrary = true,
        )
        assertEquals(listOf("Link To Personal"), personalOnlyLinks.map { it.name })
    }

    @Test
    fun indexedDirectChildrenUnloadedLibraryCountAndTabContextMatchUnindexedScans() {
        val rootId = UUID(0, 1)
        val libRootId = UUID(0, 2)
        val trashId = UUID(0, 14)
        val lostAndFoundId = UUID(0, 16)
        val visibleId = UUID(0, 50)
        val folders = LinkedHashMap<UUID, InventoryFolder>(200)
        folders[rootId] = InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1)
        folders[trashId] = InventoryFolder(trashId, rootId, "Trash", typeDefault = 14, version = 1)
        folders[lostAndFoundId] = InventoryFolder(lostAndFoundId, rootId, "Lost And Found", typeDefault = 16, version = 1)
        folders[visibleId] = InventoryFolder(visibleId, rootId, "Visible", typeDefault = -1, version = 1)
        folders[libRootId] = InventoryFolder(libRootId, null, "Library", typeDefault = 8, version = 1)

        val deLocale = java.util.Locale.forLanguageTag("de")
        val visibleChildNames = listOf("Zebra", "Äpfel", "Alpha", "beta", "Öl")
        visibleChildNames.forEachIndexed { idx, name ->
            val cid = UUID(50, idx.toLong())
            folders[cid] = InventoryFolder(cid, visibleId, name, typeDefault = -1, version = 1)
        }
        val libChildIds = ArrayList<UUID>()
        for (i in 0 until 25) {
            val lid = UUID(60, i.toLong())
            folders[lid] = InventoryFolder(lid, libRootId, "Lib_$i", typeDefault = -1, version = 1)
            val _ = libChildIds.add(lid)
        }
        for (i in 0 until 100) {
            val pid = UUID(70, i.toLong())
            folders[pid] = InventoryFolder(pid, rootId, "Personal_$i", typeDefault = -1, version = 1)
        }

        val loaded = linkedSetOf(rootId, trashId, libRootId, libChildIds[0], libChildIds[1])
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libRootId,
            folders = folders,
            loaded = loaded,
        )

        val expectedDirect = state.folders.values
            .filter { it.parentId == visibleId }
            .sortedWith(InventoryActionLogic.folderNameComparator(locale = deLocale))
        assertEquals(expectedDirect, InventoryActionLogic.directChildren(state, visibleId, locale = deLocale))

        val expectedUnloadedLib = state.folders.keys.count { state.isLibraryFolder(it) && it !in state.loaded }
        assertEquals(expectedUnloadedLib, InventoryActionLogic.unloadedLibraryFolderCount(state))
        assertEquals(23, InventoryActionLogic.unloadedLibraryFolderCount(state))

        val expectedFirstPersonal = state.folders.keys.firstOrNull { !state.isLibraryFolder(it) && it !in state.loaded }
        val expectedFirstLib = state.folders.keys.firstOrNull { state.isLibraryFolder(it) && it !in state.loaded }
        val emptyVisible = InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList())

        val recentContext = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.RECENT,
            allTabFolderId = rootId,
            visible = emptyVisible.copy(isRecentView = true),
        )
        assertEquals(expectedFirstPersonal, recentContext.manualRefreshFolderId)
        assertEquals(expectedFirstPersonal, recentContext.unloadedRefreshFolderId)

        val libraryContext = InventoryActionLogic.resolveTabFolderContext(
            state = state,
            tab = InventoryTab.LIBRARY,
            allTabFolderId = libRootId,
            visible = emptyVisible,
        )
        assertEquals(expectedFirstLib, libraryContext.unloadedRefreshFolderId)
    }

    @Test
    fun activeWornItemIdsAndWornDescendantPreserveIsItemInCurrentOutfitForWornOriginals() {
        val cofId = UUID.fromString("00000000-0000-4000-8000-000000000046")
        val nestedDemoFolderId = UUID.fromString("00000000-0000-4000-8000-000000000299")
        val wornOriginal = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000291"),
            parentId = nestedDemoFolderId,
            name = "Worn Demo Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val cofLink = InventoryItem(
            id = UUID.fromString("10000000-0000-4000-8000-000000000292"),
            parentId = cofId,
            name = "Worn Demo Shirt",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornOriginal.id,
        )

        val base = sampleState()
        val state = base.copy(
            folders = base.folders + mapOf(
                cofId to InventoryFolder(cofId, rootId, "Current Outfit", 46, 1),
                nestedDemoFolderId to InventoryFolder(nestedDemoFolderId, customFolderId, "Demo Outfit", -1, 1),
            ),
            items = base.items + mapOf(
                nestedDemoFolderId to listOf(wornOriginal),
                cofId to listOf(cofLink),
            ),
            loaded = base.loaded + setOf(cofId, nestedDemoFolderId),
        )

        // isItemInCurrentOutfit stays false for worn originals outside COF so rename/copy/move/share still work.
        assertFalse(state.isItemInCurrentOutfit(wornOriginal))
        val caps = InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(wornOriginal))
        assertTrue(caps.canRename)
        assertTrue(caps.canCopy)
        assertTrue(caps.canMove)
        assertTrue(caps.canShare)

        val activeWorn = state.activeWornItemIds()
        assertTrue(wornOriginal.id in activeWorn)
        assertTrue(state.hasWornDescendant(nestedDemoFolderId, activeWorn))
        assertTrue(state.hasWornDescendant(customFolderId, activeWorn))
        assertEquals(wornOriginal, state.firstWornDescendantItem(customFolderId, activeWorn))
        assertFalse(state.hasWornDescendant(notecardsId, activeWorn))

        // Worn copyable item remains shareable even when activeWornItemIds is supplied.
        assertFalse(state.hasWornNoCopyDescendant(customFolderId, activeWorn))
        assertNull(state.firstWornNoCopyDescendantItem(customFolderId, activeWorn))
        assertTrue(
            InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Item(wornOriginal),
                activeWornItemIds = activeWorn,
            ).canShare,
        )
        assertNull(
            InventoryActionLogic.shareValidationError(
                state = state,
                target = InventoryTarget.Item(wornOriginal),
                activeWornItemIds = activeWorn,
            ),
        )
        assertTrue(
            InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Folder(state.folders[nestedDemoFolderId]!!),
                activeWornItemIds = activeWorn,
            ).canShare,
        )

        // Worn no-copy item and its ancestor folders must be blocked from sharing.
        val wornNoCopyOriginal = wornOriginal.copy(
            id = UUID.fromString("61000000-0000-4000-8000-000000000019"),
            name = "NoCopy Worn Jacket",
            ownerMask = InventoryPermissions.PERM_TRANSFER,
        )
        val noCopyState = state.copy(
            items = state.items + mapOf(
                nestedDemoFolderId to listOf(wornNoCopyOriginal),
                cofId to listOf(cofLink.copy(assetId = wornNoCopyOriginal.id)),
            ),
        )
        val noCopyActiveWorn = noCopyState.activeWornItemIds()
        assertTrue(wornNoCopyOriginal.id in noCopyActiveWorn)
        assertEquals(wornNoCopyOriginal, noCopyState.firstWornNoCopyDescendantItem(customFolderId, noCopyActiveWorn))
        assertTrue(noCopyState.hasWornNoCopyDescendant(customFolderId, noCopyActiveWorn))
        assertFalse(
            InventoryActionLogic.capabilitiesFor(
                state = noCopyState,
                target = InventoryTarget.Item(wornNoCopyOriginal),
                activeWornItemIds = noCopyActiveWorn,
            ).canShare,
        )
        assertEquals(
            InventoryShareBlockedReason.WORN_NO_COPY_ITEM,
            InventoryActionLogic.shareValidationError(
                state = noCopyState,
                target = InventoryTarget.Item(wornNoCopyOriginal),
                activeWornItemIds = noCopyActiveWorn,
            ),
        )
        assertFalse(
            InventoryActionLogic.capabilitiesFor(
                state = noCopyState,
                target = InventoryTarget.Folder(noCopyState.folders[customFolderId]!!),
                activeWornItemIds = noCopyActiveWorn,
            ).canShare,
        )
        assertEquals(
            InventoryShareBlockedReason.FOLDER_CONTAINS_WORN_NO_COPY,
            InventoryActionLogic.shareValidationError(
                state = noCopyState,
                target = InventoryTarget.Folder(noCopyState.folders[customFolderId]!!),
                activeWornItemIds = noCopyActiveWorn,
            ),
        )
        assertEquals(
            InventoryShareBlockedReason.FOLDER_CONTAINS_WORN_NO_COPY,
            InventoryActionLogic.bulkShareValidationError(
                state = noCopyState,
                targets = listOf(InventoryTarget.Folder(noCopyState.folders[customFolderId]!!)),
                activeWornItemIds = noCopyActiveWorn,
            ),
        )
    }

    @Test
    fun bulkCapabilitiesForComputesCanEditPermissionsAndUnloadedSubtree() {
        val base = sampleState()
        val customFolder = base.folders[customFolderId]!!
        val trashFolder = base.folders[trashId]!!
        val cofFolderId = UUID.fromString("62000000-0000-4000-8000-000000000046")
        val cofFolder = InventoryFolder(
            id = cofFolderId,
            parentId = rootId,
            name = "Current Outfit",
            typeDefault = 46,
            version = 1,
        )

        val editableItem = InventoryItem(
            id = UUID.fromString("62000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Autumn Coat",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val linkItem = editableItem.copy(
            id = UUID.fromString("62000000-0000-4000-8000-000000000002"),
            name = "Autumn Coat Link",
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val trashedItem = editableItem.copy(
            id = UUID.fromString("62000000-0000-4000-8000-000000000003"),
            parentId = trashId,
            name = "Trashed Coat",
        )
        val cofItem = editableItem.copy(
            id = UUID.fromString("62000000-0000-4000-8000-000000000004"),
            parentId = cofFolderId,
            name = "Worn Coat",
        )
        val libraryRootId = UUID.fromString("62000000-0000-4000-8000-000000000090")
        val libraryItem = editableItem.copy(
            id = UUID.fromString("62000000-0000-4000-8000-000000000005"),
            parentId = libraryRootId,
            name = "Library Shirt",
        )
        val state = base.copy(
            libraryRootId = libraryRootId,
            folders = base.folders + mapOf(
                cofFolderId to cofFolder,
                libraryRootId to InventoryFolder(
                    id = libraryRootId,
                    parentId = null,
                    name = "Library",
                    typeDefault = 8,
                    version = 1,
                ),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(editableItem, linkItem),
                trashId to listOf(trashedItem),
                cofFolderId to listOf(cofItem),
                libraryRootId to listOf(libraryItem),
            ),
        )

        // Read-only-only selections disable canEditPermissions
        val readOnlyCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(
                InventoryTarget.Item(linkItem),
                InventoryTarget.Item(trashedItem),
                InventoryTarget.Item(cofItem),
                InventoryTarget.Item(libraryItem),
                InventoryTarget.Folder(trashFolder),
                InventoryTarget.Folder(cofFolder),
            ),
        )
        assertFalse(readOnlyCaps.canEditPermissions)
        assertFalse(readOnlyCaps.hasUnloadedPermissionsSubtree)

        // Mixed selection with at least one editable item enables canEditPermissions
        val mixedItemCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(
                InventoryTarget.Item(linkItem),
                InventoryTarget.Item(editableItem),
            ),
        )
        assertTrue(mixedItemCaps.canEditPermissions)
        assertTrue(mixedItemCaps.hasAnyAction)
        assertFalse(mixedItemCaps.hasUnloadedPermissionsSubtree)

        // Unloaded non-protected folder enables canEditPermissions and flags hasUnloadedPermissionsSubtree
        val unloadedFolderCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(customFolder)),
        )
        assertTrue(unloadedFolderCaps.canEditPermissions)
        assertTrue(unloadedFolderCaps.hasUnloadedPermissionsSubtree)

        // Once loaded, hasUnloadedPermissionsSubtree clears
        val loadedState = state.copy(loaded = state.loaded + customFolderId + nestedCustomId)
        val loadedFolderCaps = InventoryActionLogic.bulkCapabilitiesFor(
            state = loadedState,
            targets = listOf(InventoryTarget.Folder(customFolder)),
        )
        assertTrue(loadedFolderCaps.canEditPermissions)
        assertFalse(loadedFolderCaps.hasUnloadedPermissionsSubtree)
    }

    @Test
    fun resolveBulkPermissionTargetsTraversesDeduplicatesSkipsReadOnlyAndFiltersAssetTypes() {
        val base = sampleState()
        val customFolder = base.folders[customFolderId]!!
        val clothingItem = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Coat",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val scriptItem = clothingItem.copy(
            id = UUID.fromString("63000000-0000-4000-8000-000000000002"),
            parentId = nestedCustomId,
            name = "HUD Script",
            assetType = InventoryActionLogic.ASSET_SCRIPT,
            invType = 10,
        )
        val objectItem = clothingItem.copy(
            id = UUID.fromString("63000000-0000-4000-8000-000000000003"),
            parentId = nestedCustomId,
            name = "Gift Box",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
        )
        val linkItem = clothingItem.copy(
            id = UUID.fromString("63000000-0000-4000-8000-000000000004"),
            parentId = nestedCustomId,
            name = "Coat Link",
            assetType = InventoryActionLogic.ASSET_LINK,
        )
        val state = base.copy(
            items = base.items + mapOf(
                customFolderId to listOf(clothingItem),
                nestedCustomId to listOf(scriptItem, objectItem, linkItem),
            ),
            loaded = base.loaded + customFolderId + nestedCustomId,
        )

        // Selecting both the parent folder and a direct child item deduplicates the item
        val resolution = InventoryActionLogic.resolveBulkPermissionTargets(
            state = state,
            selectedTargets = listOf(
                InventoryTarget.Folder(customFolder),
                InventoryTarget.Item(clothingItem),
            ),
        )
        assertEquals(1, resolution.selectedFolderCount)
        assertEquals(listOf(customFolderId), resolution.eligibleFolderIds)
        assertEquals(listOf(clothingItem.id, scriptItem.id, objectItem.id), resolution.editableItems.map { it.id })
        assertEquals(1, resolution.skippedReadOnlyCount)
        assertFalse(resolution.hasUnloadedSubtree)

        // Empty category set ("All") returns all editable items
        assertEquals(
            3,
            InventoryActionLogic.filterBulkPermissionItems(resolution.editableItems, emptySet()).size,
        )

        // Filtering by Clothing and Objects leaves Scripts untouched
        val filtered = InventoryActionLogic.filterBulkPermissionItems(
            resolution.editableItems,
            setOf(BulkPermissionAssetCategory.CLOTHING, BulkPermissionAssetCategory.OBJECTS),
        )
        assertEquals(listOf(clothingItem.id, objectItem.id), filtered.map { it.id })

        // Verify all 11 Firestorm categories are present
        assertEquals(11, BulkPermissionAssetCategory.entries.size)
    }

    @Test
    fun capabilitiesForDisablesPermanentDeleteForWornItemsAndWornDescendantFolders() {
        val base = sampleState()
        val wornTrashedFolderId = UUID.fromString("63000000-0000-4000-8000-000000000001")
        val linkOnlyTrashedOutfitId = UUID.fromString("63000000-0000-4000-8000-000000000002")
        val unwornTrashedFolderId = UUID.fromString("63000000-0000-4000-8000-000000000003")
        val wornItem = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000010"),
            parentId = wornTrashedFolderId,
            name = "Worn Sweater",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val linkToWornItem = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000011"),
            parentId = linkOnlyTrashedOutfitId,
            name = "Worn Sweater",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 18,
            description = "",
            assetId = wornItem.id,
        )
        val unwornItem = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000012"),
            parentId = unwornTrashedFolderId,
            name = "Unworn Hat",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val wornFolder = InventoryFolder(wornTrashedFolderId, trashId, "Worn Folder", -1, 1)
        val linkOnlyOutfit = InventoryFolder(linkOnlyTrashedOutfitId, trashId, "Saved Outfit", 47, 1)
        val unwornFolder = InventoryFolder(unwornTrashedFolderId, trashId, "Unworn Folder", -1, 1)
        val state = base.copy(
            folders = base.folders + mapOf(
                wornTrashedFolderId to wornFolder,
                linkOnlyTrashedOutfitId to linkOnlyOutfit,
                unwornTrashedFolderId to unwornFolder,
            ),
            items = base.items + mapOf(
                wornTrashedFolderId to listOf(wornItem),
                linkOnlyTrashedOutfitId to listOf(linkToWornItem),
                unwornTrashedFolderId to listOf(unwornItem),
            ),
            loaded = base.loaded + setOf(wornTrashedFolderId, linkOnlyTrashedOutfitId, unwornTrashedFolderId),
        )
        val wornWearables = mapOf(
            WearableType.SHIRT to listOf(WornWearable(WearableType.SHIRT, wornItem.id, wornItem.assetId ?: UUID.randomUUID())),
        )
        val activeWorn = state.activeWornItemIds(wornWearables = wornWearables)

        assertFalse(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(wornItem), activeWornItemIds = activeWorn)
                .canDeletePermanentlyWithConfirm,
        )
        assertFalse(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(wornFolder), activeWornItemIds = activeWorn)
                .canDeletePermanentlyWithConfirm,
        )
        assertTrue(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Folder(linkOnlyOutfit), activeWornItemIds = activeWorn)
                .canDeletePermanentlyWithConfirm,
        )
        assertTrue(
            InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(unwornItem), activeWornItemIds = activeWorn)
                .canDeletePermanentlyWithConfirm,
        )

        val mixedBulk = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(wornItem), InventoryTarget.Item(unwornItem)),
            wornWearables = wornWearables,
        )
        assertFalse(mixedBulk.canDeletePermanently)

        val unwornBulk = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(linkOnlyOutfit), InventoryTarget.Item(unwornItem)),
            wornWearables = wornWearables,
        )
        assertTrue(unwornBulk.canDeletePermanently)
    }

    @Test
    fun dateFilterSupportsSinceLogoffFallbackNewerOlderHoursDaysCombinedSearchAndActiveCount() {
        val now = 1_700_200_000L
        val lastLogoff = now - 3_600L // 1 hour ago
        val loginEpoch = now - 600L // 10 minutes ago
        val base = sampleState()

        val veryOldItem = InventoryItem(
            id = UUID.fromString("71000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Ancient Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = (now - 10L * 86_400L).toInt(), // 10 days ago
        )
        val midItem = InventoryItem(
            id = UUID.fromString("71000000-0000-4000-8000-000000000002"),
            parentId = customFolderId,
            name = "Recent Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = (now - 1_800L).toInt(), // 30 minutes ago (after logoff, before login)
        )
        val brandNewItem = InventoryItem(
            id = UUID.fromString("71000000-0000-4000-8000-000000000003"),
            parentId = nestedCustomId,
            name = "Brand New Jacket",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
            creationDate = (now - 120L).toInt(), // 2 minutes ago (after login)
        )
        val state = base.copy(
            items = mapOf(
                customFolderId to listOf(veryOldItem, midItem),
                nestedCustomId to listOf(brandNewItem),
            ),
            loaded = base.loaded + customFolderId + nestedCustomId,
        )

        // Inactive date filter preserves direct-folder browse mode and 0 active count.
        val inactiveFilter = InventoryFilterState(tab = InventoryTab.ALL)
        assertFalse(inactiveFilter.hasActiveItemFilter)
        assertTrue(InventoryActionLogic.isBrowseMode("", inactiveFilter))
        assertEquals(0, InventoryChipFilterSelection(inactiveFilter).activeFilterCount)

        // Since logoff with persisted lastLogoffEpochSec returns items created at/after lastLogoff.
        val sinceLogoffFilter = InventoryFilterState(
            tab = InventoryTab.ALL,
            dateFilter = InventoryDateFilter(sinceLogoff = true),
        )
        assertTrue(sinceLogoffFilter.hasActiveItemFilter)
        assertFalse(InventoryActionLogic.isBrowseMode("", sinceLogoffFilter))
        assertEquals(1, InventoryChipFilterSelection(sinceLogoffFilter).activeFilterCount)

        val sinceLogoffVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = sinceLogoffFilter,
            nowEpochSec = now,
            lastLogoffEpochSec = lastLogoff,
            loginEpochSec = loginEpoch,
        )
        assertTrue(sinceLogoffVisible.isGlobalSearch)
        assertTrue(
            "Filtered view must retain folders containing matching items",
            sinceLogoffVisible.folders.map { it.name }.containsAll(listOf("Builds", "Skyboxes")),
        )
        assertEquals(
            listOf("Brand New Jacket", "Recent Jacket"),
            sinceLogoffVisible.items.map { it.name },
        )

        // First-session fallback when lastLogoffEpochSec is null falls back to loginEpochSec.
        val fallbackVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = sinceLogoffFilter,
            nowEpochSec = now,
            lastLogoffEpochSec = null,
            loginEpochSec = loginEpoch,
        )
        assertEquals(listOf("Brand New Jacket"), fallbackVisible.items.map { it.name })

        // Newer than 2 hours includes midItem and brandNewItem, excludes veryOldItem.
        val newerFilter = InventoryFilterState(
            tab = InventoryTab.ALL,
            dateFilter = InventoryDateFilter(
                direction = InventoryDateDirection.NEWER_THAN,
                hoursAgo = 2,
                daysAgo = 0,
            ),
        )
        val newerVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = newerFilter,
            nowEpochSec = now,
        )
        assertEquals(listOf("Brand New Jacket", "Recent Jacket"), newerVisible.items.map { it.name })

        // Older than 1 day + 12 hours includes only veryOldItem.
        val olderFilter = InventoryFilterState(
            tab = InventoryTab.ALL,
            dateFilter = InventoryDateFilter(
                direction = InventoryDateDirection.OLDER_THAN,
                hoursAgo = 12,
                daysAgo = 1,
            ),
        )
        val olderVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "",
            filter = olderFilter,
            nowEpochSec = now,
        )
        assertEquals(listOf("Ancient Jacket"), olderVisible.items.map { it.name })

        // Combined search query + date filter on InventoryTab.ALL narrows search results.
        val combinedVisible = InventoryActionLogic.resolveVisibleEntries(
            state = state,
            currentFolderId = rootId,
            query = "jacket",
            filter = olderFilter,
            nowEpochSec = now,
        )
        assertEquals(listOf("Ancient Jacket"), combinedVisible.items.map { it.name })

        // Negative or non-numeric inputs clamp to 0.
        assertEquals(0, InventoryDateFilter.parseAgeInput("-5"))
        assertEquals(0, InventoryDateFilter.parseAgeInput("abc"))
        assertEquals(0, InventoryDateFilter.parseAgeInput(""))
        assertEquals(6, InventoryDateFilter.parseAgeInput(" 6 "))
        assertFalse(InventoryDateFilter(hoursAgo = -3, daysAgo = -1).isActive)
    }

    @Test
    fun isBrowseModeRequiresClearingAllNonQueryFiltersAfterOpeningFolderFromNonAllTab() {
        // Clearing only query while non-query filters remain active keeps isBrowseMode false.
        assertFalse(
            InventoryActionLogic.isBrowseMode(
                query = "",
                filter = InventoryFilterState(tab = InventoryTab.ALL, demosOnly = true),
            ),
        )
        assertFalse(
            InventoryActionLogic.isBrowseMode(
                query = "",
                filter = InventoryFilterState(tab = InventoryTab.ALL, assetFilter = InventoryAssetFilter.CLOTHING),
            ),
        )
        assertFalse(
            InventoryActionLogic.isBrowseMode(
                query = "",
                filter = InventoryFilterState(
                    tab = InventoryTab.ALL,
                    permissionFilters = setOf(InventoryPermissionFilter.COPYABLE),
                ),
            ),
        )
        assertFalse(
            InventoryActionLogic.isBrowseMode(
                query = "",
                filter = InventoryFilterState(tab = InventoryTab.ALL),
                selectedAssetTypes = setOf(InventoryActionLogic.ASSET_SCRIPT),
            ),
        )

        // Clearing all search and item filters restores direct-folder browse mode on ALL tab.
        assertTrue(
            InventoryActionLogic.isBrowseMode(
                query = "",
                filter = InventoryFilterState(tab = InventoryTab.ALL),
                selectedAssetTypes = emptySet(),
            ),
        )
    }

    @Test
    fun resolveSelectionAfterBulkPermissionsFailureKeepsDirectlySelectedFailedItems() {
        val base = sampleState()
        val itemA = InventoryItem(
            id = UUID.fromString("64000000-0000-4000-8000-000000000001"),
            parentId = customFolderId,
            name = "Failed Item",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val itemB = itemA.copy(
            id = UUID.fromString("64000000-0000-4000-8000-000000000002"),
            name = "Succeeded Item",
        )
        val state = base.copy(
            items = base.items + mapOf(customFolderId to listOf(itemA, itemB)),
            loaded = base.loaded + customFolderId,
        )
        val preApply = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = linkedSetOf(itemA.id, itemB.id),
        )

        val next = InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
            selectionState = preApply,
            state = state,
            failedIds = setOf(itemA.id),
        )

        assertTrue(next.isMultiSelectMode)
        assertEquals(setOf(itemA.id), next.selectedIds)
    }

    @Test
    fun resolveSelectionAfterBulkPermissionsFailureMapsSingleLevelAndNestedFolderDescendants() {
        val base = sampleState()
        val deepFolderId = UUID.fromString("64000000-0000-4000-8000-0000000000dd")
        val directChildItem = InventoryItem(
            id = UUID.fromString("64000000-0000-4000-8000-000000000011"),
            parentId = customFolderId,
            name = "Direct Child",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 18,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val deepDescendantItem = directChildItem.copy(
            id = UUID.fromString("64000000-0000-4000-8000-000000000012"),
            parentId = deepFolderId,
            name = "Deep Descendant",
        )
        val state = base.copy(
            folders = base.folders + mapOf(
                deepFolderId to InventoryFolder(deepFolderId, nestedCustomId, "Deepest", -1, 1),
            ),
            items = base.items + mapOf(
                customFolderId to listOf(directChildItem),
                deepFolderId to listOf(deepDescendantItem),
            ),
            loaded = base.loaded + setOf(customFolderId, nestedCustomId, deepFolderId),
        )
        val preApply = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = linkedSetOf(customFolderId),
        )

        val singleLevel = InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
            selectionState = preApply,
            state = state,
            failedIds = setOf(directChildItem.id),
        )
        assertTrue(singleLevel.isMultiSelectMode)
        assertEquals(setOf(customFolderId), singleLevel.selectedIds)

        val nested = InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
            selectionState = preApply,
            state = state,
            failedIds = setOf(deepDescendantItem.id, directChildItem.id),
        )
        assertTrue(nested.isMultiSelectMode)
        assertEquals(setOf(customFolderId), nested.selectedIds)
        assertFalse(deepDescendantItem.id in nested.selectedIds)
        assertFalse(directChildItem.id in nested.selectedIds)
    }

    @Test
    fun resolveSelectionAfterBulkPermissionsFailureHandlesMixedItemAndFolderSelections() {
        val base = sampleState()
        val otherFolderId = UUID.fromString("64000000-0000-4000-8000-0000000000ee")
        val directFailedItem = InventoryItem(
            id = UUID.fromString("64000000-0000-4000-8000-000000000021"),
            parentId = rootId,
            name = "Direct Failed Item",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val directSucceededItem = directFailedItem.copy(
            id = UUID.fromString("64000000-0000-4000-8000-000000000022"),
            name = "Direct Succeeded Item",
        )
        val nestedFailedItem = directFailedItem.copy(
            id = UUID.fromString("64000000-0000-4000-8000-000000000023"),
            parentId = nestedCustomId,
            name = "Nested Failed Item",
        )
        val otherFolderSucceededItem = directFailedItem.copy(
            id = UUID.fromString("64000000-0000-4000-8000-000000000024"),
            parentId = otherFolderId,
            name = "Other Folder Succeeded Item",
        )
        val state = base.copy(
            folders = base.folders + mapOf(
                otherFolderId to InventoryFolder(otherFolderId, rootId, "Other Folder", -1, 1),
            ),
            items = base.items + mapOf(
                rootId to listOf(directFailedItem, directSucceededItem),
                nestedCustomId to listOf(nestedFailedItem),
                otherFolderId to listOf(otherFolderSucceededItem),
            ),
            loaded = base.loaded + setOf(rootId, customFolderId, nestedCustomId, otherFolderId),
        )
        val preApply = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = linkedSetOf(
                directFailedItem.id,
                directSucceededItem.id,
                customFolderId,
                otherFolderId,
            ),
        )

        val next = InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
            selectionState = preApply,
            state = state,
            failedIds = setOf(directFailedItem.id, nestedFailedItem.id),
        )

        assertTrue(next.isMultiSelectMode)
        assertEquals(setOf(directFailedItem.id, customFolderId), next.selectedIds)
    }

    @Test
    fun resolveSelectionAfterBulkPermissionsFailureExitsMultiSelectWhenUnmappedOrDeletedOrCyclic() {
        val base = sampleState()
        val movedItem = InventoryItem(
            id = UUID.fromString("64000000-0000-4000-8000-000000000031"),
            parentId = landmarksId,
            name = "Moved Out Item",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val deletedItemId = UUID.fromString("64000000-0000-4000-8000-000000000032")
        val cycleA = UUID.fromString("64000000-0000-4000-8000-0000000000c1")
        val cycleB = UUID.fromString("64000000-0000-4000-8000-0000000000c2")
        val cyclicItem = movedItem.copy(
            id = UUID.fromString("64000000-0000-4000-8000-000000000033"),
            parentId = cycleA,
            name = "Cyclic Folder Item",
        )
        val state = base.copy(
            folders = base.folders + mapOf(
                cycleA to InventoryFolder(cycleA, cycleB, "Cycle A", -1, 1),
                cycleB to InventoryFolder(cycleB, cycleA, "Cycle B", -1, 1),
            ),
            items = base.items + mapOf(
                landmarksId to listOf(movedItem),
                cycleA to listOf(cyclicItem),
            ),
        )
        val preApply = InventorySelectionState(
            isMultiSelectMode = true,
            selectedIds = linkedSetOf(customFolderId, deletedItemId),
        )

        // Item moved out of selected folder + deleted directly selected item + cyclic parentId all drop cleanly
        val next = InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
            selectionState = preApply,
            state = state,
            failedIds = setOf(movedItem.id, deletedItemId, cyclicItem.id),
        )
        assertFalse(next.isMultiSelectMode)
        assertTrue(next.selectedIds.isEmpty())

        // Non-multi-select state is preserved untouched
        val nonMultiSelect = InventorySelectionState(isMultiSelectMode = false, selectedIds = emptySet())
        assertEquals(
            nonMultiSelect,
            InventoryActionLogic.resolveSelectionAfterBulkPermissionsFailure(
                selectionState = nonMultiSelect,
                state = state,
                failedIds = setOf(movedItem.id),
            ),
        )
    }

    @Test
    fun capabilitiesForAndBulkCapabilitiesDisableDestructiveActionsForActivelyWornTargets() {
        val lostAndFoundId = UUID.fromString("63000000-0000-4000-8000-000000000016")
        val outfitsRootId = UUID.fromString("63000000-0000-4000-8000-000000000048")
        val trashedSubfolderId = UUID.fromString("63000000-0000-4000-8000-000000000101")
        val linksOnlyOutfitId = UUID.fromString("63000000-0000-4000-8000-000000000102")
        val wornInTrash = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000201"),
            parentId = trashedSubfolderId,
            name = "Worn Trashed Shirt",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val wornInLostAndFound = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000202"),
            parentId = lostAndFoundId,
            name = "Returned Worn HUD",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val unwornInTrash = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000203"),
            parentId = trashId,
            name = "Old Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val linkToWorn = InventoryItem(
            id = UUID.fromString("63000000-0000-4000-8000-000000000204"),
            parentId = linksOnlyOutfitId,
            name = "Worn Trashed Shirt",
            assetType = InventoryActionLogic.ASSET_LINK,
            invType = 5,
            description = "",
            assetId = wornInTrash.id,
        )

        val base = sampleState()
        val trashedSubfolder = InventoryFolder(trashedSubfolderId, trashId, "Trashed Outfit", -1, 1)
        val lostAndFoundFolder = InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1)
        val outfitsRoot = InventoryFolder(outfitsRootId, rootId, "My Outfits", 48, 1)
        val linksOnlyOutfit = InventoryFolder(linksOnlyOutfitId, trashId, "Links Only Outfit", 47, 1)
        val state = base.copy(
            folders = base.folders + mapOf(
                lostAndFoundId to lostAndFoundFolder,
                outfitsRootId to outfitsRoot,
                trashedSubfolderId to trashedSubfolder,
                linksOnlyOutfitId to linksOnlyOutfit,
            ),
            items = base.items + mapOf(
                trashedSubfolderId to listOf(wornInTrash),
                lostAndFoundId to listOf(wornInLostAndFound),
                trashId to listOf(unwornInTrash),
                linksOnlyOutfitId to listOf(linkToWorn),
            ),
            loaded = base.loaded + setOf(lostAndFoundId, outfitsRootId, trashedSubfolderId, linksOnlyOutfitId),
        )
        val wornWearables = mapOf(
            WearableType.SHIRT to listOf(
                WornWearable(
                    wearableType = WearableType.SHIRT,
                    itemId = wornInTrash.id,
                    assetId = wornInTrash.assetId!!,
                ),
            ),
        )
        val wornAttachments = setOf(wornInLostAndFound.id)
        val activeWorn = state.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachments,
        )

        // Actively worn item cannot be permanently deleted, while unworn item in Trash can.
        val wornItemCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(wornInTrash),
            activeWornItemIds = activeWorn,
        )
        assertFalse(wornItemCaps.canDeletePermanentlyWithConfirm)
        assertTrue(wornItemCaps.canRename)
        assertTrue(wornItemCaps.canMove)

        val unwornItemCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(unwornInTrash),
            activeWornItemIds = activeWorn,
        )
        assertTrue(unwornItemCaps.canDeletePermanentlyWithConfirm)

        // Folder with worn descendant disables permanent delete; links-only outfit folder stays deletable.
        val wornFolderCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Folder(trashedSubfolder),
            activeWornItemIds = activeWorn,
        )
        assertFalse(wornFolderCaps.canDeletePermanentlyWithConfirm)

        val linksOnlyCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Folder(linksOnlyOutfit),
            activeWornItemIds = activeWorn,
        )
        assertTrue(linksOnlyCaps.canDeletePermanentlyWithConfirm)

        // Empty Trash and Empty Lost and Found are disabled when those folders contain loaded worn items.
        val trashFolder = state.folders.getValue(trashId)
        assertFalse(
            InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Folder(trashFolder),
                activeWornItemIds = activeWorn,
            ).canEmptyTrashWithConfirm,
        )
        assertTrue(
            InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Folder(trashFolder),
                activeWornItemIds = emptySet(),
            ).canEmptyTrashWithConfirm,
        )

        assertFalse(
            InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Folder(lostAndFoundFolder),
                activeWornItemIds = activeWorn,
            ).canEmptyLostAndFoundWithConfirm,
        )
        assertTrue(
            InventoryActionLogic.capabilitiesFor(
                state = state,
                target = InventoryTarget.Folder(lostAndFoundFolder),
                activeWornItemIds = emptySet(),
            ).canEmptyLostAndFoundWithConfirm,
        )

        // bulkCapabilitiesFor disables permanent delete when any selected target is worn or has a worn descendant.
        val bulkWithWorn = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(unwornInTrash), InventoryTarget.Item(wornInTrash)),
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachments,
        )
        assertFalse(bulkWithWorn.canDeletePermanently)

        val bulkWithWornFolder = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Folder(trashedSubfolder)),
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachments,
        )
        assertFalse(bulkWithWornFolder.canDeletePermanently)

        val bulkUnworn = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(unwornInTrash), InventoryTarget.Folder(linksOnlyOutfit)),
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachments,
        )
        assertTrue(bulkUnworn.canDeletePermanently)
    }

    @Test
    fun restoreToLastPositionCapabilitiesAndNoCopyGuardFollowGridRlvaAndTrashRules() {
        val lostAndFoundId = UUID.fromString("00000000-0000-4000-8000-000000000016")
        val libraryRootId = UUID.fromString("00000000-0000-4000-8000-000000000099")
        val copyObj = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000001"),
            parentId = lostAndFoundId,
            name = "Skybridge Courtyard Gazebo",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000001"),
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER,
        )
        val noCopyMesh = InventoryItem(
            id = UUID.fromString("30000000-0000-4000-8000-000000000002"),
            parentId = lostAndFoundId,
            name = "Artisan Sculpted Fountain",
            assetType = InventoryActionLogic.ASSET_MESH,
            invType = 6,
            description = "",
            assetId = UUID.fromString("40000000-0000-4000-8000-000000000002"),
            ownerMask = InventoryItem.PERM_MODIFY or InventoryItem.PERM_TRANSFER, // no-copy
        )
        val trashedObj = copyObj.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000003"),
            parentId = trashId,
            name = "Trashed Gazebo",
        )
        val libraryObj = copyObj.copy(
            id = UUID.fromString("30000000-0000-4000-8000-000000000004"),
            parentId = libraryRootId,
            name = "Library Crate",
        )
        val state = InventoryState(
            rootId = rootId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
                lostAndFoundId to InventoryFolder(lostAndFoundId, rootId, "Lost And Found", 16, 1),
                trashId to InventoryFolder(trashId, rootId, "Trash", 14, 1),
                notecardsId to InventoryFolder(notecardsId, rootId, "Notecards", 7, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
            ),
            items = mapOf(
                lostAndFoundId to listOf(copyObj, noCopyMesh),
                trashId to listOf(trashedObj),
                notecardsId to listOf(notecardItem.copy(parentId = notecardsId)),
                libraryRootId to listOf(libraryObj),
            ),
            loaded = setOf(rootId, lostAndFoundId, trashId, notecardsId, libraryRootId),
        )

        // Single-item: copyable object on Second Life
        val copyCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(copyObj),
            rlvaAllowsRez = true,
            isSecondLifeGrid = true,
        )
        assertTrue(copyCaps.canRestoreToLastPosition)
        assertFalse(copyCaps.requiresNoCopyRestoreGuard)

        // Single-item: no-copy mesh on Second Life requires guard; on OpenSim or with override it does not
        val noCopySlCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(noCopyMesh),
            rlvaAllowsRez = true,
            isSecondLifeGrid = true,
        )
        assertTrue(noCopySlCaps.canRestoreToLastPosition)
        assertTrue(noCopySlCaps.requiresNoCopyRestoreGuard)

        val noCopyOsCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(noCopyMesh),
            rlvaAllowsRez = true,
            isSecondLifeGrid = false,
        )
        assertTrue(noCopyOsCaps.canRestoreToLastPosition)
        assertFalse(noCopyOsCaps.requiresNoCopyRestoreGuard)

        val noCopyOverrideCaps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = InventoryTarget.Item(noCopyMesh),
            rlvaAllowsRez = true,
            isSecondLifeGrid = true,
            allowNoCopyRestoreToWorld = true,
        )
        assertTrue(noCopyOverrideCaps.canRestoreToLastPosition)
        assertFalse(noCopyOverrideCaps.requiresNoCopyRestoreGuard)

        // Single-item: trashed, library, non-object, and RLVa-restricted items cannot restore
        assertFalse(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(trashedObj)).canRestoreToLastPosition)
        assertFalse(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(libraryObj)).canRestoreToLastPosition)
        assertFalse(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(notecardItem.copy(parentId = notecardsId))).canRestoreToLastPosition)
        assertFalse(InventoryActionLogic.capabilitiesFor(state, InventoryTarget.Item(copyObj), rlvaAllowsRez = false).canRestoreToLastPosition)

        // Bulk selection: mixed copyable + no-copy objects on Second Life
        val mixedBulkSl = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(copyObj), InventoryTarget.Item(noCopyMesh)),
            rlvaAllowsRez = true,
            isSecondLifeGrid = true,
        )
        assertTrue(mixedBulkSl.canRestoreToLastPosition)
        assertTrue(mixedBulkSl.requiresNoCopyRestoreGuard)
        assertTrue(mixedBulkSl.hasAnyAction)

        // Bulk selection on OpenSim does not require no-copy guard
        val mixedBulkOs = InventoryActionLogic.bulkCapabilitiesFor(
            state = state,
            targets = listOf(InventoryTarget.Item(copyObj), InventoryTarget.Item(noCopyMesh)),
            rlvaAllowsRez = true,
            isSecondLifeGrid = false,
        )
        assertTrue(mixedBulkOs.canRestoreToLastPosition)
        assertFalse(mixedBulkOs.requiresNoCopyRestoreGuard)

        // Bulk selection with RLVa restriction or trashed item disables bulk restore
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(
                state = state,
                targets = listOf(InventoryTarget.Item(copyObj)),
                rlvaAllowsRez = false,
            ).canRestoreToLastPosition,
        )
        assertFalse(
            InventoryActionLogic.bulkCapabilitiesFor(
                state = state,
                targets = listOf(InventoryTarget.Item(copyObj), InventoryTarget.Item(trashedObj)),
                rlvaAllowsRez = true,
            ).canRestoreToLastPosition,
        )

        // Partition splits copyable vs guarded no-copy items on Second Life
        val slPartition = InventoryActionLogic.partitionRestoreToWorldItems(
            state = state,
            items = listOf(copyObj, noCopyMesh),
            isSecondLifeGrid = true,
        )
        assertEquals(listOf(copyObj), slPartition.copyableItems)
        assertEquals(listOf(noCopyMesh), slPartition.guardedNoCopyItems)
        assertTrue(slPartition.hasCopyable)
        assertTrue(slPartition.hasGuardedNoCopy)

        val osPartition = InventoryActionLogic.partitionRestoreToWorldItems(
            state = state,
            items = listOf(copyObj, noCopyMesh),
            isSecondLifeGrid = false,
        )
        assertEquals(listOf(copyObj, noCopyMesh), osPartition.copyableItems)
        assertTrue(osPartition.guardedNoCopyItems.isEmpty())
    }

    @Test
    fun directChildrenPinsProtectedSystemFoldersIncludingSuitcaseAndExcludesUserOutfits() {
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000501")
        val customAlphaId = UUID.fromString("00000000-0000-4000-8000-000000000502")
        val userOutfitId = UUID.fromString("00000000-0000-4000-8000-000000000503")
        val texturesId = UUID.fromString("00000000-0000-4000-8000-000000000504")
        val suitcaseId = UUID.fromString("00000000-0000-4000-8000-000000000505")
        val animationsId = UUID.fromString("00000000-0000-4000-8000-000000000506")
        val stockId = UUID.fromString("00000000-0000-4000-8000-000000000507")

        val state = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", typeDefault = 8, version = 1),
                customAlphaId to InventoryFolder(customAlphaId, rootId, "Alpha Custom", typeDefault = -1, version = 1),
                userOutfitId to InventoryFolder(userOutfitId, rootId, "Beach Outfit", typeDefault = 47, version = 1),
                texturesId to InventoryFolder(texturesId, rootId, "Textures", typeDefault = 0, version = 1),
                suitcaseId to InventoryFolder(suitcaseId, rootId, "My Suitcase", typeDefault = 100, version = 1),
                animationsId to InventoryFolder(animationsId, rootId, "Animations", typeDefault = 20, version = 1),
                stockId to InventoryFolder(stockId, rootId, "Catalog Stock", typeDefault = 54, version = 1),
            ),
            loaded = setOf(rootId),
        )

        val pinned = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            locale = java.util.Locale.US,
            sortOrder = InventorySortOrder.NAME_ASC,
            systemFoldersToTop = true,
            alwaysSortFoldersByName = true,
        )
        assertEquals(
            listOf("Animations", "My Suitcase", "Textures", "Alpha Custom", "Beach Outfit", "Catalog Stock"),
            pinned.map { it.name },
        )

        val unpinned = InventoryActionLogic.directChildren(
            state = state,
            folderId = rootId,
            locale = java.util.Locale.US,
            sortOrder = InventorySortOrder.NAME_ASC,
            systemFoldersToTop = false,
            alwaysSortFoldersByName = true,
        )
        assertEquals(
            listOf("Alpha Custom", "Animations", "Beach Outfit", "Catalog Stock", "My Suitcase", "Textures"),
            unpinned.map { it.name },
        )
    }
}
