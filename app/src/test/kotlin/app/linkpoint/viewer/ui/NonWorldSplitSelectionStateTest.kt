package app.linkpoint.viewer.ui

import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConferenceChatEntry
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

class NonWorldSplitSelectionStateTest {

    @Test
    fun objectInspectorIdentityRejectsRecycledAndUnknownLocalIds() {
        val original = UUID.randomUUID()
        val replacement = UUID.randomUUID()
        assertTrue(matchesObjectInspectorIdentity(original, original))
        assertEquals(false, matchesObjectInspectorIdentity(original, replacement))
        assertEquals(false, matchesObjectInspectorIdentity(original, null))
        assertEquals(false, matchesObjectInspectorIdentity(null, replacement))
        assertEquals(false, matchesObjectInspectorIdentity(UUID(0L, 0L), UUID(0L, 0L)))
        val selection = NonWorldSplitSelectionState()
        val scene = SceneStore()
        selection.selectObject(sampleAreaSearchItem(localId = 42L).copy(fullId = original))
        scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 42L, fullId = original))
        selection.pruneStaleObject(scene)
        assertNotNull(selection.selectedObjectSnapshot)
        scene.putForTest(app.linkpoint.core.scene.SimObject(localId = 42L, fullId = replacement))
        selection.pruneStaleObject(scene)
        assertNull(selection.selectedObjectSnapshot)
        assertNull(selection.selectedObjectLocalId)
    }

    @Test
    fun clearAllResetsEveryDestinationSelection() {
        val state = NonWorldSplitSelectionState()
        val peerId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val muteId = UUID.randomUUID()

        state.selectChatThread(ChatDetailSelection.Im(peerId, "Alice Resident"))
        state.selectInventoryItemId(itemId)
        state.requestOpenInventoryItem(itemId)
        state.selectOutfitFolder(folderId)
        state.selectObject(sampleAreaSearchItem(localId = 42L))
        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerId)
        state.selectTransaction(99L)
        state.selectMuteEntry(MuteEntry(id = muteId, name = "Spam Bot", type = MuteType.OBJECT))

        state.clearAll()

        assertEquals(ChatDetailSelection.Local, state.selectedChatThread)
        assertNull(state.selectedInventoryItemId)
        assertNull(state.pendingInventoryOpenRequest)
        assertNull(state.selectedOutfitFolderId)
        assertNull(state.selectedObjectLocalId)
        assertNull(state.selectedObjectSnapshot)
        assertEquals("general", state.selectedParcelTabKey)
        assertNull(state.selectedParcelObjectOwnerId)
        assertNull(state.selectedTransactionId)
        assertNull(state.selectedMuteEntry)
    }

    @Test
    fun pruneStaleSelectionsClearsDeletedItemsAndKeepsLiveItems() {
        val state = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val muteId = UUID.randomUUID()
        val soundId = UUID.randomUUID()

        val liveItem = InventoryItem(
            id = itemId,
            parentId = rootId,
            name = "Mesh Jacket",
            assetType = 6,
            invType = 6,
            description = "Tailored jacket",
            assetId = UUID.randomUUID(),
        )
        val liveInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 0),
                outfitId to InventoryFolder(id = outfitId, parentId = rootId, name = "Casual", typeDefault = 47, version = 0),
            ),
            items = mapOf(rootId to listOf(liveItem)),
        )
        val liveNotice = PaymentNotice(
            id = 77L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Creator Shop",
            isResident = true,
            amount = 250,
            timestampMs = 1_700_000_000_000L,
        )
        val liveMute = MuteEntry(id = muteId, name = "Noisy Prim", type = MuteType.OBJECT)
        val liveBlacklist = AssetBlacklistSnapshot(
            temporaryEntries = listOf(
                AssetBlacklistEntry(
                    id = soundId,
                    name = "Looping Siren",
                    type = AssetBlacklistType.SOUND,
                    regionName = "Sandbox",
                    timestampMs = 1_700_000_000_000L,
                ),
            ),
            permanentEntries = emptyList(),
        )

        state.selectInventoryItem(liveItem)
        state.selectOutfitFolder(outfitId)
        state.selectObject(sampleAreaSearchItem(localId = 123L))
        state.selectTransaction(liveNotice.id)
        state.selectMuteEntry(liveMute)

        // Live items remain selected
        state.pruneStaleInventory(liveInventory)
        state.pruneStaleTransaction(listOf(liveNotice))
        state.pruneStaleMute(listOf(liveMute), liveBlacklist)
        assertEquals(itemId, state.selectedInventoryItemId)
        assertEquals(outfitId, state.selectedOutfitFolderId)
        assertEquals(liveNotice.id, state.selectedTransactionId)
        assertEquals(MuteDetailSelection.Mute(muteId, "Noisy Prim", MuteType.OBJECT), state.selectedMuteEntry)

        // Removed items are pruned cleanly
        state.pruneStaleInventory(InventoryState())
        state.pruneStaleObject(SceneStore())
        state.pruneStaleTransaction(emptyList())
        state.pruneStaleMute(emptyList(), AssetBlacklistSnapshot())
        assertNull(state.selectedInventoryItemId)
        assertNull(state.selectedOutfitFolderId)
        assertNull(state.selectedObjectLocalId)
        assertNull(state.selectedObjectSnapshot)
        assertNull(state.selectedTransactionId)
        assertNull(state.selectedMuteEntry)

        // Sound selection is preserved when present and pruned when removed
        state.selectBlockedSound(soundId = soundId, isPermanent = false)
        state.pruneStaleMute(emptyList(), liveBlacklist)
        assertEquals(MuteDetailSelection.Sound(soundId, isPermanent = false), state.selectedMuteEntry)
        state.pruneStaleMute(emptyList(), AssetBlacklistSnapshot())
        assertNull(state.selectedMuteEntry)
    }

    @Test
    fun inventoryOpenItemRequest_generatesMonotonicNoncesConsumesMatchingAndPrunesStale() {
        val state = NonWorldSplitSelectionState()
        val rootId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val liveItem = InventoryItem(
            id = itemId,
            parentId = rootId,
            name = "Welcome Note",
            assetType = InventoryActionLogic.ASSET_NOTECARD,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
        )
        val liveInventory = InventoryState(
            rootId = rootId,
            folders = mapOf(
                rootId to InventoryFolder(id = rootId, parentId = UUID(0L, 0L), name = "My Inventory", typeDefault = 8, version = 0),
            ),
            items = mapOf(rootId to listOf(liveItem)),
        )

        state.requestOpenInventoryItem(itemId)
        val first = state.pendingInventoryOpenRequest
        assertNotNull(first)
        assertEquals(itemId, first!!.itemId)

        // Requesting the same item again produces a distinct nonce so repeated taps re-trigger.
        state.requestOpenInventoryItem(itemId)
        val second = state.pendingInventoryOpenRequest
        assertNotNull(second)
        assertTrue(second!!.nonce > first.nonce)

        // Consuming an older request does not clear a newer pending request.
        state.consumeInventoryOpenRequest(first)
        assertEquals(second, state.pendingInventoryOpenRequest)

        // Live item stays pending across prune; deleted item is pruned.
        state.pruneStaleInventory(liveInventory)
        assertEquals(second, state.pendingInventoryOpenRequest)
        state.pruneStaleInventory(InventoryState())
        assertNull(state.pendingInventoryOpenRequest)

        // Consuming the matching request clears it.
        state.requestOpenInventoryItem(itemId)
        val third = state.pendingInventoryOpenRequest!!
        state.consumeInventoryOpenRequest(third)
        assertNull(state.pendingInventoryOpenRequest)
    }

    @Test
    fun chatDetailSelectionDraftStorageKey_isolatesThreadsAndIgnoresDisplayNameChanges() {
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val groupId = UUID.randomUUID()

        val localKey = ChatDetailSelection.Local.draftStorageKey()
        val imAKey1 = ChatDetailSelection.Im(peerA, "Alice").draftStorageKey()
        val imAKey2 = ChatDetailSelection.Im(peerA, "Alice Resident").draftStorageKey()
        val imBKey = ChatDetailSelection.Im(peerB, "Bob").draftStorageKey()
        val confKey = ChatDetailSelection.Conference(sessionId, "Room").draftStorageKey()
        val groupKey = ChatDetailSelection.Group(groupId, "Builders").draftStorageKey()

        assertEquals(imAKey1, imAKey2)
        assertNotEquals(localKey, imAKey1)
        assertNotEquals(imAKey1, imBKey)
        assertNotEquals(imAKey1, confKey)
        assertNotEquals(confKey, groupKey)
        assertNotEquals(localKey, groupKey)
    }

    @Test
    fun selectChatDetailMessages_localKeepsLocalAndObjectImInChronologicalOrder() {
        val peerId = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Alice",
                text = "Hello local",
                timestampMs = 1000L,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.IM,
                fromId = peerId,
                fromName = "Alice",
                text = "Private IM",
                sessionId = peerId,
                timestampMs = 2000L,
            ),
            ChatEntry(
                id = 3L,
                kind = ChatKind.OBJECT_IM,
                fromId = UUID.fromString("00000000-0000-4000-8000-000000000102"),
                fromName = "Greeter Prim",
                text = "Welcome to sandbox",
                timestampMs = 3000L,
            ),
            ChatEntry(
                id = 4L,
                kind = ChatKind.SYSTEM,
                fromId = null,
                fromName = "System",
                text = "Teleport complete",
                timestampMs = 4000L,
            ),
        )

        val result = selectChatDetailMessages(
            selection = ChatDetailSelection.Local,
            chat = chat,
            conferenceChat = emptyMap(),
            groupChat = emptyMap(),
            selfId = null,
        )

        assertEquals(
            listOf(
                ChatDetailMessage(fromName = "Alice", text = "Hello local", timestampMs = 1000L),
                ChatDetailMessage(fromName = "Greeter Prim", text = "Welcome to sandbox", timestampMs = 3000L),
            ),
            result,
        )
    }

    @Test
    fun selectChatDetailMessages_imUsesXorSessionKeyAndIgnoresRawPeerOrOtherPeers() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000010")
        val peerA = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val peerB = UUID.fromString("00000000-0000-4000-8000-000000000022")
        val sessionA = Messages.imSessionId(selfId, peerA)
        val sessionB = Messages.imSessionId(selfId, peerB)

        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Alice",
                text = "Incoming from Alice",
                sessionId = sessionA,
                outgoing = false,
                timestampMs = 1000L,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Alice",
                text = "Wrong raw peerId key",
                sessionId = peerA,
                outgoing = false,
                timestampMs = 1500L,
            ),
            ChatEntry(
                id = 3L,
                kind = ChatKind.IM,
                fromId = peerB,
                fromName = "Bob",
                text = "Other peer IM",
                sessionId = sessionB,
                outgoing = false,
                timestampMs = 2000L,
            ),
            ChatEntry(
                id = 4L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Me Resident",
                text = "Outgoing reply to Alice",
                sessionId = sessionA,
                outgoing = true,
                timestampMs = 3000L,
            ),
            ChatEntry(
                id = 5L,
                kind = ChatKind.LOCAL,
                fromId = peerA,
                fromName = "Alice",
                text = "Local line with same sessionId",
                sessionId = sessionA,
                timestampMs = 3500L,
            ),
        )

        val result = selectChatDetailMessages(
            selection = ChatDetailSelection.Im(peerA, "Alice"),
            chat = chat,
            conferenceChat = emptyMap(),
            groupChat = emptyMap(),
            selfId = selfId,
        )

        assertEquals(
            listOf(
                ChatDetailMessage(fromName = "Alice", text = "Incoming from Alice", timestampMs = 1000L),
                ChatDetailMessage(fromName = "Me Resident", text = "Outgoing reply to Alice", timestampMs = 3000L),
            ),
            result,
        )
    }

    @Test
    fun selectChatDetailMessages_imWithNullSelfIdFallsBackSafelyWithoutCrashing() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000010")
        val peerA = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val xorSession = Messages.imSessionId(selfId, peerA)

        val xorOnlyChat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Alice",
                text = "Connected session IM",
                sessionId = xorSession,
                timestampMs = 1000L,
            ),
        )

        val emptyWhenXorOnly = selectChatDetailMessages(
            selection = ChatDetailSelection.Im(peerA, "Alice"),
            chat = xorOnlyChat,
            conferenceChat = emptyMap(),
            groupChat = emptyMap(),
            selfId = null,
        )
        assertTrue(emptyWhenXorOnly.isEmpty())

        val fallbackChat = listOf(
            ChatEntry(
                id = 2L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Alice",
                text = "Offline fallback IM",
                sessionId = peerA,
                timestampMs = 2000L,
            ),
        )
        val fallbackResult = selectChatDetailMessages(
            selection = ChatDetailSelection.Im(peerA, "Alice"),
            chat = fallbackChat,
            conferenceChat = emptyMap(),
            groupChat = emptyMap(),
            selfId = null,
        )
        assertEquals(
            listOf(ChatDetailMessage(fromName = "Alice", text = "Offline fallback IM", timestampMs = 2000L)),
            fallbackResult,
        )
    }

    @Test
    fun selectChatDetailMessages_conferenceAndGroupReadIsolatedStreams() {
        val confA = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val confB = UUID.fromString("00000000-0000-4000-8000-000000000202")
        val groupA = UUID.fromString("00000000-0000-4000-8000-000000000301")
        val groupB = UUID.fromString("00000000-0000-4000-8000-000000000302")
        val senderId = UUID.fromString("00000000-0000-4000-8000-000000000401")

        val conferenceChat = mapOf(
            confA to listOf(
                ConferenceChatEntry(
                    id = 1L,
                    sessionId = confA,
                    fromId = senderId,
                    fromName = "Cara",
                    text = "Conference A line 1",
                    outgoing = false,
                    timestampMs = 1000L,
                ),
                ConferenceChatEntry(
                    id = 2L,
                    sessionId = confA,
                    fromId = null,
                    fromName = "Me",
                    text = "Conference A reply",
                    outgoing = true,
                    timestampMs = 2000L,
                ),
            ),
            confB to listOf(
                ConferenceChatEntry(
                    id = 3L,
                    sessionId = confB,
                    fromId = senderId,
                    fromName = "Dan",
                    text = "Conference B line",
                    outgoing = false,
                    timestampMs = 3000L,
                ),
            ),
        )
        val groupChat = mapOf(
            groupA to listOf(
                GroupChatEntry(
                    id = 10L,
                    groupId = groupA,
                    fromId = senderId,
                    fromName = "Eve",
                    text = "Group A announcement",
                    outgoing = false,
                    timestampMs = 4000L,
                ),
                GroupChatEntry(
                    id = 11L,
                    groupId = groupA,
                    fromId = null,
                    fromName = "Me",
                    text = "Group A reply",
                    outgoing = true,
                    timestampMs = 5000L,
                ),
            ),
            groupB to listOf(
                GroupChatEntry(
                    id = 12L,
                    groupId = groupB,
                    fromId = senderId,
                    fromName = "Frank",
                    text = "Group B line",
                    outgoing = false,
                    timestampMs = 6000L,
                ),
            ),
        )

        val confResult = selectChatDetailMessages(
            selection = ChatDetailSelection.Conference(confA, "Design Sync"),
            chat = emptyList(),
            conferenceChat = conferenceChat,
            groupChat = groupChat,
            selfId = null,
        )
        assertEquals(
            listOf(
                ChatDetailMessage(fromName = "Cara", text = "Conference A line 1", timestampMs = 1000L),
                ChatDetailMessage(fromName = "Me", text = "Conference A reply", timestampMs = 2000L),
            ),
            confResult,
        )

        val groupResult = selectChatDetailMessages(
            selection = ChatDetailSelection.Group(groupA, "Builders"),
            chat = emptyList(),
            conferenceChat = conferenceChat,
            groupChat = groupChat,
            selfId = null,
        )
        assertEquals(
            listOf(
                ChatDetailMessage(fromName = "Eve", text = "Group A announcement", timestampMs = 4000L),
                ChatDetailMessage(fromName = "Me", text = "Group A reply", timestampMs = 5000L),
            ),
            groupResult,
        )
    }

    @Test
    fun selectChatDetailMessages_truncatesToMostRecentEightAndHandlesEmptyStreams() {
        val selfId = UUID.fromString("00000000-0000-4000-8000-000000000010")
        val peerId = UUID.fromString("00000000-0000-4000-8000-000000000021")
        val imSession = Messages.imSessionId(selfId, peerId)
        val confId = UUID.fromString("00000000-0000-4000-8000-000000000201")
        val groupId = UUID.fromString("00000000-0000-4000-8000-000000000301")

        val localAndImChat = (1..12).flatMap { index ->
            listOf(
                ChatEntry(
                    id = index.toLong(),
                    kind = ChatKind.LOCAL,
                    fromId = peerId,
                    fromName = "LocalUser",
                    text = "Local #$index",
                    timestampMs = index * 100L,
                ),
                ChatEntry(
                    id = 100L + index,
                    kind = ChatKind.IM,
                    fromId = peerId,
                    fromName = "ImUser",
                    text = "IM #$index",
                    sessionId = imSession,
                    timestampMs = index * 100L,
                ),
            )
        }
        val conferenceChat = mapOf(
            confId to (1..10).map { index ->
                ConferenceChatEntry(
                    id = index.toLong(),
                    sessionId = confId,
                    fromId = peerId,
                    fromName = "ConfUser",
                    text = "Conf #$index",
                    timestampMs = index * 100L,
                )
            },
        )
        val groupChat = mapOf(
            groupId to (1..11).map { index ->
                GroupChatEntry(
                    id = index.toLong(),
                    groupId = groupId,
                    fromId = peerId,
                    fromName = "GroupUser",
                    text = "Group #$index",
                    timestampMs = index * 100L,
                )
            },
        )

        assertEquals(
            (5..12).map { "Local #$it" },
            selectChatDetailMessages(
                selection = ChatDetailSelection.Local,
                chat = localAndImChat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = selfId,
            ).map { it.text },
        )
        assertEquals(
            (5..12).map { "IM #$it" },
            selectChatDetailMessages(
                selection = ChatDetailSelection.Im(peerId, "ImUser"),
                chat = localAndImChat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = selfId,
            ).map { it.text },
        )
        assertEquals(
            (3..10).map { "Conf #$it" },
            selectChatDetailMessages(
                selection = ChatDetailSelection.Conference(confId, "Room"),
                chat = emptyList(),
                conferenceChat = conferenceChat,
                groupChat = emptyMap(),
                selfId = selfId,
            ).map { it.text },
        )
        assertEquals(
            (4..11).map { "Group #$it" },
            selectChatDetailMessages(
                selection = ChatDetailSelection.Group(groupId, "Builders"),
                chat = emptyList(),
                conferenceChat = emptyMap(),
                groupChat = groupChat,
                selfId = selfId,
            ).map { it.text },
        )

        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.Conference(UUID.randomUUID(), "Empty"),
                chat = emptyList(),
                conferenceChat = conferenceChat,
                groupChat = groupChat,
                selfId = selfId,
            ).isEmpty(),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.Group(UUID.randomUUID(), "Empty"),
                chat = emptyList(),
                conferenceChat = conferenceChat,
                groupChat = groupChat,
                selfId = selfId,
            ).isEmpty(),
        )
    }

    @Test
    fun inventoryDetailPrimaryActionLabelRes_mapsViewableTypesAndLeavesWearablesPrimary() {
        assertEquals(
            R.string.notecard_action_teleport,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_LANDMARK_TELEPORT_CONFIRM),
        )
        assertEquals(
            FeatureSocialR.string.social_info_read,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_NOTECARD_READER),
        )
        assertEquals(
            R.string.notecard_action_preview,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_TEXTURE_PREVIEW),
        )
        assertEquals(
            FeatureSocialR.string.social_info_edit,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_SCRIPT_EDITOR),
        )
        assertEquals(
            R.string.media_action_play,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_SOUND_PREVIEW),
        )
        assertEquals(
            R.string.notecard_action_preview,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_ANIMATION_PREVIEW),
        )
        assertEquals(
            R.string.notecard_action_open,
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_LINKED_FOLDER),
        )
        assertNull(
            inventoryDetailPrimaryActionLabelRes(InventoryPrimaryTapDecision.OPEN_ACTION_SHEET),
        )
    }

    @Test
    fun chatDetailSelectionListStates_haveDistinctDraftKeysAndEmptyMessages() {
        val localKey = ChatDetailSelection.Local.draftStorageKey()
        val imListKey = ChatDetailSelection.ImList.draftStorageKey()
        val groupListKey = ChatDetailSelection.GroupList.draftStorageKey()

        assertNotEquals(localKey, imListKey)
        assertNotEquals(localKey, groupListKey)
        assertNotEquals(imListKey, groupListKey)

        val peerId = UUID.randomUUID()
        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = peerId,
                fromName = "Speaker",
                text = "Local line",
                timestampMs = 1_000L,
            ),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.ImList,
                chat = chat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = null,
            ).isEmpty(),
        )
        assertTrue(
            selectChatDetailMessages(
                selection = ChatDetailSelection.GroupList,
                chat = chat,
                conferenceChat = emptyMap(),
                groupChat = emptyMap(),
                selfId = null,
            ).isEmpty(),
        )
    }

    @Test
    fun selectedParcelKey_combinesTabKeyAndObjectOwnerId() {
        val state = NonWorldSplitSelectionState()
        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()

        assertEquals(ParcelDetailSelectionKey("general", null), state.selectedParcelKey)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerA)
        val firstKey = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("objects", ownerA), firstKey)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerB)
        val secondOwnerKey = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("objects", ownerB), secondOwnerKey)
        assertNotEquals(firstKey, secondOwnerKey)

        state.selectParcelContext(tabKey = "media", objectOwnerId = ownerB)
        val secondTabKey = state.selectedParcelKey
        assertEquals(ParcelDetailSelectionKey("media", ownerB), secondTabKey)
        assertNotEquals(secondOwnerKey, secondTabKey)

        state.clearAll()
        assertEquals(ParcelDetailSelectionKey("general", null), state.selectedParcelKey)
    }

    @Test
    fun objectDetailMuteGuards_hideSelfAvatarAndUseAgentFlagForAvatars() {
        val targetId = UUID.randomUUID()
        assertEquals(false, canShowObjectDetailMuteAction(targetId = null, isSelfAvatar = false))
        assertEquals(false, canShowObjectDetailMuteAction(targetId = targetId, isSelfAvatar = true))
        assertEquals(true, canShowObjectDetailMuteAction(targetId = targetId, isSelfAvatar = false))

        assertEquals(false, resolveObjectDetailMuteIsObject(isAvatar = true))
        assertEquals(true, resolveObjectDetailMuteIsObject(isAvatar = false))
    }

    @Test
    fun parcelDetailTabLabelRes_mapsKnownTabsAndDefaultsToGeneral() {
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_general, parcelDetailTabLabelRes("general"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_media, parcelDetailTabLabelRes("media"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_permissions, parcelDetailTabLabelRes("permissions"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_objects, parcelDetailTabLabelRes("objects"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_access, parcelDetailTabLabelRes("access"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_terraform, parcelDetailTabLabelRes("terraform"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_estate, parcelDetailTabLabelRes("estate"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_experiences, parcelDetailTabLabelRes("experiences"))
        assertEquals(FeatureWorldToolsR.string.enum_parcel_admin_tab_general, parcelDetailTabLabelRes("unknown"))
    }

    @Test
    fun resolveNonWorldDetailSelectionKey_tracksParcelCompositeKeyAndRadarAvatarId() {
        val state = NonWorldSplitSelectionState()
        val ownerA = UUID.randomUUID()
        val ownerB = UUID.randomUUID()
        val avatarA = UUID.randomUUID()
        val avatarB = UUID.randomUUID()

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerA)
        val parcelKeyA = resolveNonWorldDetailSelectionKey(NavDestination.PARCEL, state)
        assertEquals(ParcelDetailSelectionKey("objects", ownerA), parcelKeyA)

        state.selectParcelContext(tabKey = "objects", objectOwnerId = ownerB)
        val parcelKeyB = resolveNonWorldDetailSelectionKey(NavDestination.PARCEL, state)
        assertEquals(ParcelDetailSelectionKey("objects", ownerB), parcelKeyB)
        assertNotEquals(parcelKeyA, parcelKeyB)

        state.selectParcelContext(tabKey = "media", objectOwnerId = ownerB)
        val parcelKeyMedia = resolveNonWorldDetailSelectionKey(NavDestination.PARCEL, state)
        assertEquals(ParcelDetailSelectionKey("media", ownerB), parcelKeyMedia)
        assertNotEquals(parcelKeyB, parcelKeyMedia)

        assertNull(resolveNonWorldDetailSelectionKey(NavDestination.RADAR, state))
        state.selectRadarAvatar(avatarA)
        assertEquals(avatarA, resolveNonWorldDetailSelectionKey(NavDestination.RADAR, state))
        state.selectRadarAvatar(avatarB)
        assertEquals(avatarB, resolveNonWorldDetailSelectionKey(NavDestination.RADAR, state))
    }

    private fun sampleAreaSearchItem(localId: Long): AreaSearchItem = AreaSearchItem(
        localId = localId,
        fullId = UUID.randomUUID(),
        name = "Test Table",
        hoverText = null,
        ownerName = "Builder Resident",
        isAvatar = false,
        isAttachment = false,
        isScripted = true,
        isLight = false,
        worldPos = Vec3(128f, 128f, 25f),
        distanceMeters = 4.5f,
    )
}
