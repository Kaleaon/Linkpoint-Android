package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SaveOutfitResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.OverridePayload
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaEffect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class AttachmentStateReconcilerTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    // ---- Requirement 7: AttachmentPoint.fromState bit 0x80 mask ------------------------------------

    @Test
    fun `AttachmentPoint fromState masks bit 0x80 when wire state byte has bit 0x08 set`() {
        // HUD Center (35 = 0x23) -> nibble swap = 0x32; with bit 0x08 set in wire byte = 0x3A.
        assertEquals(AttachmentPoint.HUD_CENTER, AttachmentPoint.fromState(0x32))
        assertEquals(AttachmentPoint.HUD_CENTER, AttachmentPoint.fromState(0x3A))
        assertTrue(AttachmentPoint.isHud(AttachmentPoint.fromState(0x3A)))

        // Chest (1 = 0x01) -> nibble swap = 0x10; with bit 0x08 set in wire byte = 0x18.
        assertEquals(1, AttachmentPoint.fromState(0x10))
        assertEquals(1, AttachmentPoint.fromState(0x18))

        // Neck (39 = 0x27) -> nibble swap = 0x72; with bit 0x08 set in wire byte = 0x7A.
        assertEquals(39, AttachmentPoint.fromState(0x72))
        assertEquals(39, AttachmentPoint.fromState(0x7A))

        // Point 0 with bit 0x08 set -> 0x08 swaps to 0x80, masked with 0x7F -> 0.
        assertEquals(0, AttachmentPoint.fromState(0x08))
    }

    // ---- Requirement 4, 5, 6: SceneStore avatar-scoped index, lifecycle, and child cleanup ---------

    @Test
    fun `SceneStore scopes attachItemId lookups by avatar owner without collisions`() {
        val store = SceneStore()
        val selfAvatarId = UUID.randomUUID()
        val otherAvatarId = UUID.randomUUID()
        val sharedItemId = UUID.randomUUID()

        val selfLocalId = 100L
        val otherLocalId = 200L
        val selfAttachLocalId = 101L
        val otherAttachLocalId = 201L

        store.putForTest(SimObject(localId = selfLocalId, fullId = selfAvatarId, pcode = PCode.AVATAR))
        store.putForTest(SimObject(localId = otherLocalId, fullId = otherAvatarId, pcode = PCode.AVATAR))

        // Local avatar attaches shared item on Chest (1).
        store.putForTest(
            SimObject(
                localId = selfAttachLocalId,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 1,
                attachItemId = sharedItemId,
            ),
        )
        // Remote avatar attaches the same inventory item UUID on Right Hand (6).
        store.putForTest(
            SimObject(
                localId = otherAttachLocalId,
                fullId = UUID.randomUUID(),
                parentId = otherLocalId,
                attachmentPoint = 6,
                attachItemId = sharedItemId,
            ),
        )

        val selfFound = store.findByAttachItemId(sharedItemId, ownerLocalId = selfLocalId)
        val otherFound = store.findByAttachItemId(sharedItemId, ownerLocalId = otherLocalId)
        assertEquals(selfAttachLocalId, selfFound?.localId)
        assertEquals(1, selfFound?.attachmentPoint)
        assertEquals(otherAttachLocalId, otherFound?.localId)
        assertEquals(6, otherFound?.attachmentPoint)

        // WornAttachmentTracker resolves local avatar's point without interference from remote avatar.
        val tracker = WornAttachmentTracker()
        assertEquals(1, tracker.resolvePointId(sharedItemId, store, selfAvatarId))

        // Killing the remote avatar's attachment never removes the local avatar's entry.
        store.process(Received(Msg.KillObject, WireWriter().u8(1).u32(otherAttachLocalId).toByteArray()))
        assertNull(store.findByAttachItemId(sharedItemId, ownerLocalId = otherLocalId))
        val selfStillFound = store.findByAttachItemId(sharedItemId, ownerLocalId = selfLocalId)
        assertEquals(selfAttachLocalId, selfStillFound?.localId)
        assertEquals(1, tracker.resolvePointId(sharedItemId, store, selfAvatarId))
    }

    @Test
    fun `pending unknown-point replace batch shares clearedAttachmentPoints expires on timeout and clears on transition or clearAll`() {
        var nowMs = 1_000L
        val reconciler = AttachmentStateReconciler(
            clock = { nowMs },
            unknownPointReplaceWindowMs = 5_000L,
        )
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val priorPoint6Item = UUID.randomUUID()
        val priorPoint5Item = UUID.randomUUID()
        val batchItem1 = UUID.randomUUID()
        val batchItem2 = UUID.randomUUID()
        val batchItem3 = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(SimObject(localId = 101L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 6, attachItemId = priorPoint6Item))
        scene.putForTest(SimObject(localId = 102L, fullId = UUID.randomUUID(), parentId = selfLocalId, attachmentPoint = 5, attachItemId = priorPoint5Item))

        val snapshot = reconciler.snapshotPreBatchWornAttachments(scene, selfId) { it }
        assertTrue(priorPoint6Item in snapshot.preBatchWornItemIds)
        assertTrue(101L in snapshot.preBatchSceneLocalIds)

        // Point 5 already cleared by known-point pass; point 6 not yet cleared.
        reconciler.registerPendingUnknownPointReplaceBatch(
            unknownPointItemIds = setOf(batchItem1, batchItem2, batchItem3),
            allBatchItemIds = setOf(batchItem1, batchItem2, batchItem3),
            clearedAttachmentPoints = setOf(5),
            preBatchSnapshot = snapshot,
        )

        // Confirming batchItem1 on already-cleared point 5 emits no replace match.
        assertTrue(reconciler.consumePendingUnknownPointReplaceMatches(setOf(batchItem1), attachmentPoint = 5).isEmpty())

        // Confirming batchItem2 on point 6 emits one match; confirming batchItem3 on point 6 emits none.
        val firstMatch = reconciler.consumePendingUnknownPointReplaceMatches(setOf(batchItem2), attachmentPoint = 6)
        assertEquals(1, firstMatch.size)
        assertEquals(6, firstMatch.single().attachmentPoint)
        assertTrue(reconciler.consumePendingUnknownPointReplaceMatches(setOf(batchItem3), attachmentPoint = 6).isEmpty())

        // Timeout expiration prevents stale batches from matching later.
        reconciler.registerPendingUnknownPointReplaceBatch(
            unknownPointItemIds = setOf(batchItem1, batchItem2),
            allBatchItemIds = setOf(batchItem1, batchItem2),
            clearedAttachmentPoints = emptySet(),
            preBatchSnapshot = snapshot,
        )
        nowMs += 6_000L
        assertTrue(reconciler.consumePendingUnknownPointReplaceMatches(setOf(batchItem1), attachmentPoint = 6).isEmpty())

        // Region transition clears pending replace batches.
        reconciler.registerPendingUnknownPointReplaceBatch(
            unknownPointItemIds = setOf(batchItem1, batchItem2),
            allBatchItemIds = setOf(batchItem1, batchItem2),
            clearedAttachmentPoints = emptySet(),
            preBatchSnapshot = snapshot,
        )
        val _ = reconciler.beginRegionTransition(scene, selfId) { it }
        assertTrue(reconciler.consumePendingUnknownPointReplaceMatches(setOf(batchItem1), attachmentPoint = 6).isEmpty())

        // clearAll (logout/disconnect) clears pending replace batches.
        reconciler.registerPendingUnknownPointReplaceBatch(
            unknownPointItemIds = setOf(batchItem1, batchItem2),
            allBatchItemIds = setOf(batchItem1, batchItem2),
            clearedAttachmentPoints = emptySet(),
            preBatchSnapshot = snapshot,
        )
        reconciler.clearAll()
        assertTrue(reconciler.consumePendingUnknownPointReplaceMatches(setOf(batchItem1), attachmentPoint = 6).isEmpty())
    }

    @Test
    fun `onSimulatorDetached tracks early detach during active pendingOptimisticCofAdds until consumed or reattached`() {
        val reconciler = AttachmentStateReconciler()
        val item1 = UUID.randomUUID()
        val item2 = UUID.randomUUID()

        reconciler.recordBatchPendingAttach(
            itemIds = setOf(item1, item2),
            optimisticCofAddItemIds = setOf(item1, item2),
        )
        assertTrue(reconciler.hasAnyPendingOptimisticCofAdd(setOf(item1)))

        reconciler.onSimulatorDetached(setOf(item1))
        assertFalse(reconciler.isPendingOptimisticCofAdd(item1))
        assertEquals(setOf(item1), reconciler.consumeDetachedDuringPendingOptimisticCofAdds(setOf(item1, item2)))
        assertTrue(reconciler.consumeDetachedDuringPendingOptimisticCofAdds(setOf(item1, item2)).isEmpty())

        // Re-attaching clears any recorded early detach.
        reconciler.onSimulatorDetached(setOf(item2))
        reconciler.onSimulatorAttached(item2, fullId = UUID.randomUUID(), attachmentPoint = 6) { it }
        assertTrue(reconciler.consumeDetachedDuringPendingOptimisticCofAdds(setOf(item2)).isEmpty())
    }

    @Test
    fun `itemIdsAtPoint and temporaryObjectsAtPoint filter optimistic detaches until cleared or expired`() {
        var nowMs = 10_000L
        val reconciler = AttachmentStateReconciler(
            clock = { nowMs },
            optimisticCofDedupWindowMs = 10_000L,
        )
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val persistentId = UUID.randomUUID()
        val persistentFullId = UUID.randomUUID()
        val tempWithItemId = UUID.randomUUID()
        val tempWithItemFullId = UUID.randomUUID()
        val tempNullItemFullId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = persistentFullId,
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = persistentId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 202L,
                fullId = tempWithItemFullId,
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = tempWithItemId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 203L,
                fullId = tempNullItemFullId,
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = null,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 204L,
                fullId = null,
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = null,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )

        assertEquals(setOf(persistentId), reconciler.itemIdsAtPoint(6, scene, selfId))
        assertEquals(setOf(202L, 203L, 204L), reconciler.temporaryObjectsAtPoint(6, scene, selfId).map { it.localId }.toSet())

        // Persistent optimistic detach filters itemIdsAtPoint while SceneStore still holds the live SimObject.
        reconciler.recordDetach(setOf(persistentId), recordOptimisticCofRemoval = false)
        assertTrue(reconciler.isRecentlyDetached(persistentId))
        assertTrue(reconciler.itemIdsAtPoint(6, scene, selfId).isEmpty())
        assertNotNull("SceneStore must remain simulator-authoritative", scene.get(201L))

        // Re-attaching immediately clears optimistic detach and restores the item to itemIdsAtPoint.
        reconciler.recordAttach(setOf(persistentId), attachmentPt = 6)
        assertFalse(reconciler.isRecentlyDetached(persistentId))
        assertEquals(setOf(persistentId), reconciler.itemIdsAtPoint(6, scene, selfId))

        // recordBatchPendingAttach also clears optimistic detach.
        reconciler.recordDetach(setOf(persistentId), recordOptimisticCofRemoval = false)
        assertTrue(reconciler.itemIdsAtPoint(6, scene, selfId).isEmpty())
        reconciler.recordBatchPendingAttach(setOf(persistentId), scene = scene, selfId = selfId)
        assertFalse(reconciler.isRecentlyDetached(persistentId))
        assertEquals(setOf(persistentId), reconciler.itemIdsAtPoint(6, scene, selfId))

        // Temporary objects are filtered by attachItemId, fullId, and localId (even when both UUIDs are null).
        reconciler.recordDetach(setOf(tempWithItemId), recordOptimisticCofRemoval = false)
        reconciler.recordDetach(setOf(tempNullItemFullId), recordOptimisticCofRemoval = false)
        reconciler.recordDetach(emptyList(), recordOptimisticCofRemoval = false, localIdsToClear = listOf(204L))
        assertTrue(reconciler.isRecentlyDetachedLocalId(204L))
        assertTrue(reconciler.temporaryObjectsAtPoint(6, scene, selfId).isEmpty())

        // onSimulatorDetached clears matching UUID and localId optimistic detach entries.
        reconciler.onSimulatorDetached(
            idsToClear = setOf(tempWithItemId, tempNullItemFullId),
            localIdsToClear = setOf(204L),
        )
        assertFalse(reconciler.isRecentlyDetached(tempWithItemId))
        assertFalse(reconciler.isRecentlyDetached(tempNullItemFullId))
        assertFalse(reconciler.isRecentlyDetachedLocalId(204L))
        assertEquals(setOf(202L, 203L, 204L), reconciler.temporaryObjectsAtPoint(6, scene, selfId).map { it.localId }.toSet())

        // onSimulatorAttached clears matching UUID and localId optimistic detach entries.
        reconciler.recordDetach(setOf(persistentId, persistentFullId), recordOptimisticCofRemoval = false, localIdsToClear = listOf(201L))
        assertTrue(reconciler.isRecentlyDetachedLocalId(201L))
        reconciler.onSimulatorAttached(persistentId, fullId = persistentFullId, attachmentPoint = 6, localId = 201L) { it }
        assertFalse(reconciler.isRecentlyDetached(persistentId))
        assertFalse(reconciler.isRecentlyDetached(persistentFullId))
        assertFalse(reconciler.isRecentlyDetachedLocalId(201L))

        // Dedup window expiry automatically self-heals dropped/rejected detaches for both UUIDs and localIds.
        reconciler.recordDetach(setOf(persistentId), recordOptimisticCofRemoval = false, localIdsToClear = listOf(204L))
        assertTrue(reconciler.itemIdsAtPoint(6, scene, selfId).isEmpty())
        assertFalse(204L in reconciler.temporaryObjectsAtPoint(6, scene, selfId).map { it.localId })
        nowMs += 10_001L
        assertFalse(reconciler.isRecentlyDetached(persistentId))
        assertFalse(reconciler.isRecentlyDetachedLocalId(204L))
        assertEquals(setOf(persistentId), reconciler.itemIdsAtPoint(6, scene, selfId))
        assertTrue(204L in reconciler.temporaryObjectsAtPoint(6, scene, selfId).map { it.localId })

        // beginRegionTransition and clearAll clear both UUID and localId optimistic detaches.
        reconciler.recordDetach(setOf(persistentId), recordOptimisticCofRemoval = false, localIdsToClear = listOf(204L))
        val _ = reconciler.beginRegionTransition(scene, selfId) { it }
        assertFalse(reconciler.isRecentlyDetached(persistentId))
        assertFalse(reconciler.isRecentlyDetachedLocalId(204L))

        reconciler.recordDetach(setOf(persistentId), recordOptimisticCofRemoval = false, localIdsToClear = listOf(204L))
        reconciler.clearAll()
        assertFalse(reconciler.isRecentlyDetached(persistentId))
        assertFalse(reconciler.isRecentlyDetachedLocalId(204L))
    }

    @Test
    fun `SceneStore preserves attachItemId across point changes and emits Detached on transition to point 0`() {
        val store = SceneStore()
        val selfAvatarId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val attachFullId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachLocalId = 500L

        store.putForTest(SimObject(localId = selfLocalId, fullId = selfAvatarId, pcode = PCode.AVATAR))

        // Initial ObjectUpdate: attached to Chest (1) with AttachItemID NameValue.
        store.process(
            Received(
                Msg.ObjectUpdate,
                encodeFullAttachmentUpdate(
                    localId = attachLocalId,
                    fullId = attachFullId,
                    parentId = selfLocalId,
                    stateByte = encodeAttachmentState(1),
                    nameValue = "AttachItemID STRING RW SV $attachItemId",
                ),
            ),
        )
        val initialEvents = store.drainAttachmentLifecycleEvents(selfLocalId)
        assertEquals(1, initialEvents.size)
        assertTrue(initialEvents.single() is SceneStore.AttachmentLifecycleEvent.Attached)
        assertEquals(attachItemId, store.get(attachLocalId)?.attachItemId)

        // Point change to Neck (39) WITHOUT repeating NameValue: attachItemId must be preserved.
        store.process(
            Received(
                Msg.ObjectUpdate,
                encodeFullAttachmentUpdate(
                    localId = attachLocalId,
                    fullId = attachFullId,
                    parentId = selfLocalId,
                    stateByte = encodeAttachmentState(39),
                    nameValue = "",
                ),
            ),
        )
        val afterPointChange = store.get(attachLocalId)
        assertNotNull(afterPointChange)
        assertEquals(39, afterPointChange!!.attachmentPoint)
        assertEquals(attachItemId, afterPointChange.attachItemId)
        val moveEvents = store.drainAttachmentLifecycleEvents(selfLocalId)
        assertEquals(1, moveEvents.size)
        val movedAttached = moveEvents.single() as SceneStore.AttachmentLifecycleEvent.Attached
        assertEquals(39, movedAttached.attachmentPoint)
        assertEquals(attachItemId, movedAttached.attachItemId)

        // Transition to attachmentPoint == 0 (detached): must emit Detached lifecycle event.
        store.process(
            Received(
                Msg.ObjectUpdate,
                encodeFullAttachmentUpdate(
                    localId = attachLocalId,
                    fullId = attachFullId,
                    parentId = selfLocalId,
                    stateByte = 0,
                    nameValue = "",
                ),
            ),
        )
        val detachEvents = store.drainAttachmentLifecycleEvents(selfLocalId)
        assertEquals(1, detachEvents.size)
        val detached = detachEvents.single() as SceneStore.AttachmentLifecycleEvent.Detached
        assertEquals(attachLocalId, detached.localId)
        assertEquals(39, detached.attachmentPoint)
        assertEquals(attachItemId, detached.attachItemId)
    }

    @Test
    fun `SceneStore recursively removes descendant child prims and auxiliary entries on ObjectChange Killed`() {
        val store = SceneStore()
        val rootFullId = UUID.randomUUID()
        val childFullId = UUID.randomUUID()
        val grandChildFullId = UUID.randomUUID()
        val rootId = 10L
        val childId = 11L
        val grandChildId = 12L

        store.putForTest(
            SimObject(
                localId = rootId,
                fullId = rootFullId,
                position = Vec3(10f, 10f, 20f),
                velocity = Vec3(1f, 0f, 0f),
            ),
        )
        store.putForTest(
            SimObject(
                localId = childId,
                fullId = childFullId,
                parentId = rootId,
                position = Vec3(1f, 0f, 0f),
                angularVelocity = Vec3(0f, 0f, 1f),
            ),
        )
        store.putForTest(
            SimObject(
                localId = grandChildId,
                fullId = grandChildFullId,
                parentId = childId,
                position = Vec3(0f, 1f, 0f),
            ),
        )
        store.applyOverride(OverridePayload(childId.toInt(), listOf(0 to MaterialOverride())))
        store.applyOverride(OverridePayload(grandChildId.toInt(), listOf(0 to MaterialOverride())))

        assertNotNull(store.get(childId))
        assertNotNull(store.get(grandChildId))
        assertNotNull(store.findByFullId(childFullId))
        assertNotNull(store.findByFullId(grandChildFullId))
        assertNotNull(store.overridesFor(childId))
        assertTrue(store.activeMovingCount() >= 2)

        store.process(Received(Msg.KillObject, WireWriter().u8(1).u32(rootId).toByteArray()))

        assertNull(store.get(rootId))
        assertNull(store.get(childId))
        assertNull(store.get(grandChildId))
        assertNull(store.findByFullId(rootFullId))
        assertNull(store.findByFullId(childFullId))
        assertNull(store.findByFullId(grandChildFullId))
        assertNull(store.overridesFor(childId))
        assertNull(store.overridesFor(grandChildId))
        assertEquals(0, store.activeMovingCount())
        assertEquals(0, store.trackedParentCountForTest())
        val killed = store.drainKilledFullIds()
        assertTrue(rootFullId in killed)
        assertTrue(childFullId in killed)
        assertTrue(grandChildFullId in killed)
    }

    // ---- Requirement 1 & 3: AvatarAppearance attachments + region switch reconciliation ------------

    @Test
    fun `region switch reconciles AvatarAppearance attachments, drops temporary item, and releases only lost RLVa locks`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val permItemId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val permObjFullId = UUID.randomUUID()
        val tempObjFullId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(noopHttp(), scope)
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val permItem = InventoryItem(permItemId, rootId, "Permanent Collar", 6, 6, "", UUID.randomUUID())
                    val tempItem = InventoryItem(tempItemId, rootId, "Temp Cuff", 6, 6, "", UUID.randomUUID())
                    setInventory(
                        session,
                        items = mapOf(rootId to listOf(permItem, tempItem), cofId to emptyList()),
                        loaded = setOf(rootId, cofId),
                    )

                    val selfLocalId = 100L
                    val permLocalId = 200L
                    val tempLocalId = 201L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = permLocalId,
                            fullId = permObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = 39, // Neck
                            attachItemId = permItemId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = tempLocalId,
                            fullId = tempObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = 5, // Left Hand
                            attachItemId = tempItemId,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(setOf(permItemId), attachmentPt = 39)
                    session.attachmentStateReconciler.recordAttach(setOf(tempItemId), attachmentPt = 5)
                    assertEquals(setOf(permItemId, tempItemId), session.wornAttachmentIds.value)

                    // Both attachments set RLVa restrictions before crossing.
                    session.setRlvaEnabled(true)
                    applyRlvaCommand(session, permObjFullId, "Permanent Collar", "@detach=n")
                    applyRlvaCommand(session, tempObjFullId, "Temp Cuff", "@fly=n")
                    assertFalse(session.rlva.canFly())
                    assertTrue(session.rlva.isAnyObjectDetachLocked(setOf(permObjFullId)))

                    // Switch to region 2 (teleport / region crossing).
                    val priorEpoch = session.attachmentStateReconciler.currentTransitionEpoch()
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim2.test/seed",
                        startCapabilities = false,
                    )
                    assertTrue(session.attachmentStateReconciler.currentTransitionEpoch() > priorEpoch)

                    // Region 2 sends AvatarAppearance containing ONLY the permanent attachment.
                    sim2.inject(
                        encodeAvatarAppearance(
                            avatarId = agentId,
                            cofVersion = 2,
                            attachments = listOf(permItemId to 39),
                        ),
                    )
                    // Region 2 sends ObjectUpdate for local avatar and permanent attachment (temp attachment is gone).
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = permLocalId,
                                fullId = permObjFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(39),
                                nameValue = "AttachItemID STRING RW SV $permItemId",
                            ),
                            true,
                        ),
                    )

                    val _ = session.wornAttachmentIds.awaitState(what = "temp attachment pruned after region switch") { worn ->
                        permItemId in worn && tempItemId !in worn
                    }

                    // AvatarAppearanceState stores the authoritative simulator attachment list.
                    val appearance = session.scene.avatarAppearance(agentId)
                    assertNotNull(appearance)
                    assertEquals(listOf(permItemId to 39), appearance!!.attachments)

                    // Permanent attachment's RLVa lock survives; temporary attachment's @fly=n is released!
                    val _ = session.rlvaRestrictions.awaitState(what = "lost temp attachment RLVa lock released") {
                        session.rlva.canFly()
                    }
                    assertTrue(
                        "Surviving permanent attachment RLVa lock must be preserved",
                        session.rlva.isAnyObjectDetachLocked(setOf(permObjFullId)),
                    )
                    assertTrue(
                        "Lost temporary attachment RLVa restriction must be released",
                        session.rlva.canFly(),
                    )
                    assertNull(session.resolveAttachmentPointName(tempItemId))
                    assertEquals("neck", session.resolveAttachmentPointName(permItemId))
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `region switch bounded grace window prunes unconfirmed temporary attachment even without AvatarAppearance`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val tempObjFullId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(noopHttp(), scope)
                session.regionTransitionAttachmentGraceMs = 150L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 201L,
                            fullId = tempObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = 5,
                            attachItemId = tempItemId,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(setOf(tempItemId), attachmentPt = 5)
                    session.setRlvaEnabled(true)
                    applyRlvaCommand(session, tempObjFullId, "Temp Cuff", "@fly=n")
                    assertFalse(session.rlva.canFly())

                    // Cross to region 2 which never sends AvatarAppearance or the temp attachment.
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim2.test/seed",
                        startCapabilities = false,
                    )

                    val _ = session.wornAttachmentIds.awaitState(what = "temp attachment pruned after grace window") { worn ->
                        tempItemId !in worn
                    }
                    val _ = session.rlvaRestrictions.awaitState(what = "lost temp attachment RLVa lock released after grace window") {
                        session.rlva.canFly()
                    }
                    assertTrue("RLVa restriction from lost temp attachment must be released after grace window", session.rlva.canFly())
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `region switch holds transition for broadcast object UUIDs before ObjectUpdate and preserves surviving HUDs and RLVa locks`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val permItemId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val oldPermObjFullId = UUID.randomUUID()
        val newPermObjFullId = UUID.randomUUID()
        val tempObjFullId = UUID.randomUUID()
        val oldHudObjFullId = UUID.randomUUID()
        val newHudObjFullId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(noopHttp(), scope)
                session.regionTransitionAttachmentGraceMs = 30_000L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 200L,
                            fullId = oldPermObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = 39, // Neck
                            attachItemId = permItemId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 201L,
                            fullId = tempObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = 5, // Left Hand
                            attachItemId = tempItemId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 202L,
                            fullId = oldHudObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = AttachmentPoint.HUD_CENTER,
                            attachItemId = hudItemId,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(setOf(permItemId), attachmentPt = 39)
                    session.attachmentStateReconciler.recordAttach(setOf(tempItemId), attachmentPt = 5)
                    session.attachmentStateReconciler.recordAttach(setOf(hudItemId), attachmentPt = AttachmentPoint.HUD_CENTER)

                    session.setRlvaEnabled(true)
                    applyRlvaCommand(session, oldPermObjFullId, "Permanent Collar", "@detach=n")
                    applyRlvaCommand(session, tempObjFullId, "Temp Cuff", "@fly=n")
                    applyRlvaCommand(session, oldHudObjFullId, "Status HUD", "@sit=n")
                    assertFalse(session.rlva.canFly())
                    assertFalse(session.rlva.canSit())

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim2.test/seed",
                        startCapabilities = false,
                    )

                    // Region 2 sends broadcast AvatarAppearance with the re-rezzed body object's raw fullId (HUD omitted),
                    // followed by the local avatar ObjectUpdate BEFORE any attachment ObjectUpdates arrive.
                    sim2.inject(
                        encodeAvatarAppearance(
                            avatarId = agentId,
                            cofVersion = 2,
                            attachments = listOf(newPermObjFullId to 39),
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId),
                            true,
                        ),
                    )
                    session.scene.awaitSceneValue(what = "avatar and appearance observed in region 2") { scene ->
                        if (scene.findByFullId(agentId) != null && scene.avatarAppearance(agentId) != null) Unit else null
                    }

                    // Raw object UUID must NEVER enter wornAttachmentIds or WornAttachmentTracker,
                    // and the HUD + its RLVa lock must NOT be prematurely pruned.
                    assertFalse("Raw object fullId must not enter wornAttachmentIds", newPermObjFullId in session.wornAttachmentIds.value)
                    assertNull(session.resolveAttachmentPointName(newPermObjFullId))
                    assertTrue("Prior HUD must survive while awaiting attachment ObjectUpdates", hudItemId in session.wornAttachmentIds.value)
                    assertFalse("Prior HUD RLVa lock must remain active", session.rlva.canSit())
                    assertTrue("Transition must hold until pending objects and prior HUDs resolve", tempItemId in session.wornAttachmentIds.value)

                    // Body attachment ObjectUpdate arrives with AttachItemID -> resolves newPermObjFullId,
                    // but transition still holds for prior HUD confirmation.
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 300L,
                                fullId = newPermObjFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(39),
                                nameValue = "AttachItemID STRING RW SV $permItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.scene.awaitSceneValue(what = "re-rezzed body attachment observed") { scene ->
                        scene.findByFullId(newPermObjFullId)
                    }
                    assertFalse(newPermObjFullId in session.wornAttachmentIds.value)
                    assertTrue("HUD must remain worn before its ObjectUpdate arrives", hudItemId in session.wornAttachmentIds.value)
                    assertFalse("HUD RLVa lock must still be active before HUD ObjectUpdate", session.rlva.canSit())

                    // HUD ObjectUpdate arrives -> satisfies priorHudIds gate and finalizes early (without waiting 30s).
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 302L,
                                fullId = newHudObjFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(AttachmentPoint.HUD_CENTER),
                                nameValue = "AttachItemID STRING RW SV $hudItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "temp attachment pruned once HUD confirms") { worn ->
                        tempItemId !in worn
                    }
                    val _ = session.rlvaRestrictions.awaitState(what = "lost temp attachment RLVa lock released once HUD confirms") {
                        session.rlva.canFly()
                    }

                    assertEquals(setOf(permItemId, hudItemId), session.wornAttachmentIds.value)
                    assertTrue("Surviving body attachment RLVa lock must be preserved", session.rlva.isAnyObjectDetachLocked(setOf(oldPermObjFullId)))
                    assertFalse("Surviving HUD RLVa lock must be preserved", session.rlva.canSit())
                    assertTrue("Lost temp attachment RLVa lock must be released", session.rlva.canFly())
                    assertEquals("neck", session.resolveAttachmentPointName(permItemId))
                    assertEquals("hud center", session.resolveAttachmentPointName(hudItemId))
                    assertNull(session.resolveAttachmentPointName(tempItemId))
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `region switch prunes lost HUD and releases its RLVa lock when grace timeout expires`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val permItemId = UUID.randomUUID()
        val lostHudItemId = UUID.randomUUID()
        val permObjFullId = UUID.randomUUID()
        val lostHudObjFullId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(noopHttp(), scope)
                session.regionTransitionAttachmentGraceMs = 200L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val selfLocalId = 100L
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    session.scene.putForTest(
                        SimObject(
                            localId = 200L,
                            fullId = permObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = 39,
                            attachItemId = permItemId,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 202L,
                            fullId = lostHudObjFullId,
                            parentId = selfLocalId,
                            attachmentPoint = AttachmentPoint.HUD_TOP,
                            attachItemId = lostHudItemId,
                        ),
                    )
                    session.attachmentStateReconciler.recordAttach(setOf(permItemId), attachmentPt = 39)
                    session.attachmentStateReconciler.recordAttach(setOf(lostHudItemId), attachmentPt = AttachmentPoint.HUD_TOP)
                    session.setRlvaEnabled(true)
                    applyRlvaCommand(session, permObjFullId, "Permanent Collar", "@detach=n")
                    applyRlvaCommand(session, lostHudObjFullId, "Lost HUD", "@fly=n")
                    assertFalse(session.rlva.canFly())

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim2.test/seed",
                        startCapabilities = false,
                    )

                    // Region 2 sends AvatarAppearance with the surviving body attachment's object UUID (unchanged fullId)
                    // and its ObjectUpdate, but the HUD never arrives.
                    sim2.inject(
                        encodeAvatarAppearance(
                            avatarId = agentId,
                            cofVersion = 2,
                            attachments = listOf(permObjFullId to 39),
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 200L,
                                fullId = permObjFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(39),
                                nameValue = "AttachItemID STRING RW SV $permItemId",
                            ),
                            true,
                        ),
                    )

                    val _ = session.wornAttachmentIds.awaitState(what = "lost HUD pruned after grace timeout") { worn ->
                        lostHudItemId !in worn
                    }
                    val _ = session.rlvaRestrictions.awaitState(what = "lost HUD RLVa lock released on grace timeout") {
                        session.rlva.canFly()
                    }
                    assertEquals(setOf(permItemId), session.wornAttachmentIds.value)
                    assertTrue("Lost HUD RLVa lock must be released on grace timeout", session.rlva.canFly())
                    assertTrue(
                        "Surviving body attachment RLVa lock must be preserved",
                        session.rlva.isAnyObjectDetachLocked(setOf(permObjFullId)),
                    )
                    assertNull(session.resolveAttachmentPointName(lostHudItemId))
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `reconciler maps prior object UUIDs, skips unknown raw UUIDs, and finalizes early on mid-transition HUD detach`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val permItemId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val newItemId = UUID.randomUUID()
        val permObjFullId = UUID.randomUUID()
        val tempObjFullId = UUID.randomUUID()
        val hudObjFullId = UUID.randomUUID()
        val unknownObjFullId = UUID.randomUUID()
        val identity: (Set<UUID>) -> Set<UUID> = { it }

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = permObjFullId,
                parentId = selfLocalId,
                attachmentPoint = 39,
                attachItemId = permItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = tempObjFullId,
                parentId = selfLocalId,
                attachmentPoint = 5,
                attachItemId = tempItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 202L,
                fullId = hudObjFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = hudItemId,
            ),
        )
        reconciler.recordAttach(setOf(permItemId), attachmentPt = 39)
        reconciler.recordAttach(setOf(tempItemId), attachmentPt = 5)
        reconciler.recordAttach(setOf(hudItemId), attachmentPt = AttachmentPoint.HUD_CENTER)

        val _ = reconciler.beginRegionTransition(scene, selfId, identity)
        scene.clear()
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))

        // AvatarAppearance arrives before attachment ObjectUpdates with:
        // - permObjFullId (known from priorItemIdsByObjectId -> maps back to permItemId)
        // - unknownObjFullId (new object fullId -> skipped from wornAttachmentIds, tracked in pendingAppearanceFullIds)
        val appearanceResult = reconciler.onAvatarAppearanceAttachments(
            attachments = listOf(permObjFullId to 39, unknownObjFullId to 6),
            scene = scene,
            selfId = selfId,
            expandIds = identity,
        )
        assertFalse("Transition must not finalize while unknownObjFullId and prior HUD are pending", appearanceResult.completed)
        assertFalse("Prior object fullId must not enter wornAttachmentIds", permObjFullId in reconciler.wornAttachmentIds.value)
        assertFalse("Unknown object fullId must not enter wornAttachmentIds", unknownObjFullId in reconciler.wornAttachmentIds.value)
        assertNull(reconciler.resolvePointId(unknownObjFullId, scene, selfId))
        assertEquals(39, reconciler.resolvePointId(permItemId, scene, selfId))

        // ObjectUpdate resolves unknownObjFullId -> removes from pendingAppearanceFullIds,
        // but prior HUD is still neither confirmed nor detached.
        reconciler.onSimulatorAttached(
            attachItemId = newItemId,
            fullId = unknownObjFullId,
            attachmentPoint = 6,
            expandIds = identity,
        )
        val afterBodyAttach = reconciler.onSceneObjectsObserved(scene, selfId, identity)
        assertFalse("Transition must still wait for prior HUD confirmation or detach", afterBodyAttach.completed)

        // User detaches the prior HUD mid-transition -> satisfies priorHudIds gate and finalizes early.
        reconciler.recordDetach(setOf(hudItemId), recordOptimisticCofRemoval = false)
        val afterHudDetach = reconciler.onSceneObjectsObserved(scene, selfId, identity)
        assertTrue("Transition must finalize early once prior HUD is detached", afterHudDetach.completed)
        assertTrue(tempItemId in afterHudDetach.prunedItemIds)
        assertTrue(tempObjFullId in afterHudDetach.rlvaReleaseIds)
        assertEquals(setOf(permItemId, newItemId), reconciler.wornAttachmentIds.value)
    }

    // ---- Requirement 8: Default-point replacement, batch outfit attach, RLVa shared folder ---------

    @Test
    fun `default-point replacement resolves known point or defers cleanup to simulator Detached event`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val oldItemId = UUID.randomUUID()
        val newKnownPointItemId = UUID.randomUUID()
        val newUnknownPointItemId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val oldItem = InventoryItem(oldItemId, rootId, "Old Jacket", 6, 6, "", UUID.randomUUID())
                val newKnownItem = InventoryItem(newKnownPointItemId, rootId, "New Jacket", 6, 6, "", UUID.randomUUID())
                val newUnknownItem = InventoryItem(newUnknownPointItemId, rootId, "Mystery Attachment", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(oldItem, newKnownItem, newUnknownItem), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                val oldLocalId = 200L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = oldLocalId,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 1, // Chest
                        attachItemId = oldItemId,
                    ),
                )

                // Attach oldItem on Chest (1) and record fallback point 1 for newKnownItem (known from prior wear).
                assertTrue(session.attachInventoryItemResult(oldItem, attachmentPt = 1, add = false).isSuccess)
                session.attachmentStateReconciler.tracker.recordFallback(newKnownPointItemId, 1)

                // Default-point replacement (attachmentPt = 0, add = false) with known point resolves Chest (1)
                // and immediately displaces oldItem from wornAttachmentIds and fallback tracker.
                assertTrue(session.attachInventoryItemResult(newKnownItem, attachmentPt = 0, add = false).isSuccess)
                assertFalse("Displaced item must be removed from wornAttachmentIds", oldItemId in session.wornAttachmentIds.value)
                assertTrue(newKnownPointItemId in session.wornAttachmentIds.value)
                assertEquals("chest", session.resolveAttachmentPointName(newKnownPointItemId))
                // Once simulator kills oldLocalId, resolveAttachmentPointName(oldItemId) is null (no stale fallback).
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(oldLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "oldItem killed") { if (it.get(oldLocalId) == null) Unit else null }
                assertNull(session.resolveAttachmentPointName(oldItemId))

                // Default-point replacement with unknown point registers pending unknown-point entry
                // and defers displaced cleanup to simulator KillObject / Detached event.
                assertTrue(session.attachInventoryItemResult(newUnknownItem, attachmentPt = 0, add = false).isSuccess)
                assertTrue(newUnknownPointItemId in session.wornAttachmentIds.value)
                assertTrue(newUnknownPointItemId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds())

                // Simulator confirms newUnknownItem on Skull (2) and kills old object -> pending promoted!
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = 205L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(2),
                            nameValue = "AttachItemID STRING RW SV $newUnknownPointItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "newUnknownItem confirmed on Skull") { scene ->
                    scene.findByAttachItemId(newUnknownPointItemId, ownerLocalId = selfLocalId)
                }
                val _ = session.attachmentStateReconciler.pendingUnknownPointIds.awaitState(
                    what = "newUnknownItem promoted out of pending unknown-point",
                ) { newUnknownPointItemId !in it }
                assertFalse(newUnknownPointItemId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds())
                assertEquals("skull", session.resolveAttachmentPointName(newUnknownPointItemId))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `batch outfit attach registers pending unknown-point entries until simulator confirms real points`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitId = UUID.randomUUID()
        val hatItemId = UUID.randomUUID()
        val swordItemId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(InventoryFolder(outfitId, rootId, "Adventurer", -1, 1)),
                    ),
                )
                val hatItem = InventoryItem(hatItemId, outfitId, "Wizard Hat", 6, 6, "", UUID.randomUUID())
                val swordItem = InventoryItem(swordItemId, outfitId, "Iron Sword", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to emptyList(), cofId to emptyList(), outfitId to listOf(hatItem, swordItem)),
                    loaded = setOf(rootId, cofId, outfitId),
                )
                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))

                val res = session.wearOutfitFolderResult(outfitId, replace = false)
                assertTrue("Expected outfit attach success, got $res", res is OutfitActionResult.Success)
                assertTrue(hatItemId in session.wornAttachmentIds.value)
                assertTrue(swordItemId in session.wornAttachmentIds.value)
                val pending = session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds()
                assertTrue("Batch attach must register hat as pending unknown-point", hatItemId in pending)
                assertTrue("Batch attach must register sword as pending unknown-point", swordItemId in pending)
                // Must NOT have stored bogus point 0 or 0x80.
                assertNull(session.resolveAttachmentPointName(hatItemId))

                // Simulator confirms hat on Skull (2) -> promoted out of pending into WornAttachmentTracker.
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = 301L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(2),
                            nameValue = "AttachItemID STRING RW SV $hatItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "hat attached on Skull") { scene ->
                    scene.findByAttachItemId(hatItemId, ownerLocalId = selfLocalId)
                }
                val _ = session.attachmentStateReconciler.pendingUnknownPointIds.awaitState(
                    what = "hat promoted out of pending unknown-point",
                ) { hatItemId !in it }
                assertFalse(hatItemId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds())
                assertEquals("skull", session.resolveAttachmentPointName(hatItemId))
                assertTrue(swordItemId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `RLVa shared folder attach and detach synchronize wornAttachmentIds, WornAttachmentTracker, and restrictions`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val cuffsFolderId = UUID.randomUUID()
        val cuffItemId = UUID.randomUUID()
        val cuffFullId = UUID.randomUUID()
        val controllerId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(
                            InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                            InventoryFolder(cuffsFolderId, rlvRootId, "Cuffs", -1, 1),
                        ),
                    ),
                )
                val cuffItem = InventoryItem(cuffItemId, cuffsFolderId, "Wrist Cuff", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(
                        rootId to emptyList(),
                        cofId to emptyList(),
                        rlvRootId to emptyList(),
                        cuffsFolderId to listOf(cuffItem),
                    ),
                    loaded = setOf(rootId, cofId, rlvRootId, cuffsFolderId),
                )
                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                session.setRlvaEnabled(true)

                // Send @attach:Cuffs=force via OwnerSay chat.
                sim.inject(
                    encodeOwnerSay(
                        sourceId = controllerId,
                        ownerId = agentId,
                        fromName = "RLV Controller",
                        message = "@attach:Cuffs=force",
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "RLVa shared attach tracked") { cuffItemId in it }
                assertTrue(cuffItemId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds())

                // Simulator rezzes the cuff on Left Hand (5) and cuff sets @fly=n.
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = 401L,
                            fullId = cuffFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW SV $cuffItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "cuff rezzed") { it.findByAttachItemId(cuffItemId, ownerLocalId = selfLocalId) }
                assertEquals("left hand", session.resolveAttachmentPointName(cuffItemId))
                applyRlvaCommand(session, cuffFullId, "Wrist Cuff", "@fly=n")
                assertFalse(session.rlva.canFly())

                // Send @detach:Cuffs=force via OwnerSay chat.
                sim.inject(
                    encodeOwnerSay(
                        sourceId = controllerId,
                        ownerId = agentId,
                        fromName = "RLV Controller",
                        message = "@detach:Cuffs=force",
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "RLVa shared detach cleared") { cuffItemId !in it }
                val _ = session.rlvaRestrictions.awaitState(what = "detached cuff RLVa restriction released") {
                    session.rlva.canFly()
                }
                assertTrue("Detached cuff must release its RLVa restriction", session.rlva.canFly())
                assertFalse(cuffItemId in session.attachmentStateReconciler.snapshotPendingUnknownPointItemIds())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    // ---- Simulator-initiated permanent attachment COF reconciliation ------------------------------

    @Test
    fun `simulator-initiated permanent attachment without recordWorldAttach links into COF and persists in saved and updated outfits`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val existingOutfitId = UUID.randomUUID()
        val savedOutfitId = UUID.randomUUID()
        val scriptedItemId = UUID.randomUUID()
        val scriptedObjFullId = UUID.randomUUID()
        val worldObjFullId = UUID.randomUUID()
        val worldItemId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val worldLocalId = 300L

        val createdLinksByFolder = java.util.concurrent.ConcurrentHashMap<UUID, CopyOnWriteArrayList<UUID>>()
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "POST" && url.startsWith("https://sim.test/ais/category/$myOutfitsId?tid=") -> {
                    val respXml = Llsd.toXml(
                        mapOf(
                            "category_id" to myOutfitsId,
                            "_embedded" to mapOf(
                                "categories" to mapOf(
                                    savedOutfitId.toString() to mapOf(
                                        "category_id" to savedOutfitId,
                                        "parent_id" to myOutfitsId,
                                        "name" to "Scripted Outfit",
                                        "type_default" to 47,
                                    ),
                                ),
                            ),
                        ),
                    )
                    HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                }

                method == "POST" && url.startsWith("https://sim.test/ais/category/") -> {
                    val folderId = UUID.fromString(url.substringAfter("/ais/category/").substringBefore('?'))
                    val parsed = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                    val reqLinks = (parsed?.get("links") as? List<*>).orEmpty()
                    val embeddedLinks = LinkedHashMap<String, Any>()
                    val bucket = createdLinksByFolder.computeIfAbsent(folderId) { CopyOnWriteArrayList() }
                    for (entry in reqLinks) {
                        val map = entry as? Map<*, *> ?: continue
                        val linkedId = map["linked_id"] as? UUID ?: continue
                        val newLinkId = UUID.randomUUID()
                        bucket += linkedId
                        embeddedLinks[newLinkId.toString()] = mapOf(
                            "item_id" to newLinkId,
                            "linked_id" to linkedId,
                        )
                    }
                    val respXml = Llsd.toXml(
                        mapOf(
                            "category_id" to folderId,
                            "_embedded" to mapOf("links" to embeddedLinks),
                        ),
                    )
                    HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                }

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") ->
                    HttpResponse(200, ByteArray(0))

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(
                            InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                            InventoryFolder(existingOutfitId, myOutfitsId, "Existing Outfit", 47, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                val scriptedItem = InventoryItem(scriptedItemId, rootId, "Experience HUD", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(scriptedItem),
                        cofId to emptyList(),
                        myOutfitsId to emptyList(),
                        existingOutfitId to emptyList(),
                    ),
                    loaded = setOf(rootId, cofId, myOutfitsId, existingOutfitId),
                )
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(SimObject(localId = worldLocalId, fullId = worldObjFullId, parentId = 0L))

                // Settle initial login region transition via AvatarAppearance before scripted attach arrives.
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                session.scene.awaitSceneValue(what = "initial login appearance") { scene ->
                    if (scene.avatarAppearance(agentId) != null) Unit else null
                }
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }

                // Simulator attaches a permanent scripted item with NO prior recordWorldAttach call.
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = 501L,
                            fullId = scriptedObjFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(AttachmentPoint.HUD_CENTER),
                            nameValue = "AttachItemID STRING RW SV $scriptedItemId",
                        ),
                        true,
                    ),
                )

                val _ = session.inventory.awaitState(what = "scripted permanent attachment linked in COF") { inv ->
                    inv.items[cofId].orEmpty().any { it.assetType == ViewerSession.AT_LINK && it.assetId == scriptedItemId }
                }
                assertEquals(
                    "Scripted permanent attachment must create exactly one COF link",
                    1,
                    createdLinksByFolder[cofId]?.count { it == scriptedItemId } ?: 0,
                )

                // Saving a new outfit includes the scripted permanent attachment.
                val saveResult = session.saveCurrentOutfitResult("Scripted Outfit")
                assertTrue("Expected SaveOutfitResult.Success, got $saveResult", saveResult is SaveOutfitResult.Success)
                assertTrue(
                    "Saved outfit must link scripted permanent attachment",
                    scriptedItemId in createdLinksByFolder[savedOutfitId].orEmpty(),
                )

                // Updating an existing outfit in place also includes the scripted permanent attachment.
                val updateResult = session.updateCurrentOutfitInPlace(existingOutfitId)
                assertTrue("Expected OutfitActionResult.Success, got $updateResult", updateResult is OutfitActionResult.Success)
                assertTrue(
                    "Updated outfit must link scripted permanent attachment",
                    scriptedItemId in createdLinksByFolder[existingOutfitId].orEmpty(),
                )

                // Local world attach still clears pendingWorldAttaches when confirmed and links into COF.
                assertTrue(session.attachWorldObject(worldLocalId, attachmentPt = 5, add = true))
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = worldLocalId,
                            fullId = worldObjFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW SV $worldItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.inventory.awaitState(what = "world attachment linked in COF") { inv ->
                    inv.items[cofId].orEmpty().any { it.assetType == ViewerSession.AT_LINK && it.assetId == worldItemId }
                }
                assertNull(
                    "Confirmed world attach must consume its pendingWorldAttaches entry",
                    session.attachmentStateReconciler.consumePendingWorldAttach(worldLocalId, worldObjFullId),
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `temporary attachment never queues COF link addition and is pruned on detach`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val tempObjFullId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val tempLocalId = 601L
        val cofPostCount = java.util.concurrent.atomic.AtomicInteger(0)

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId") -> {
                    cofPostCount.incrementAndGet()
                    HttpResponse(200, """{"item_id":"${UUID.randomUUID()}"}""".toByteArray(Charsets.UTF_8))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                setInventory(
                    session,
                    items = mapOf(rootId to emptyList(), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))

                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = tempLocalId,
                            fullId = tempObjFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW SV $tempItemId",
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "temporary attachment observed") { it.get(tempLocalId) }
                kotlinx.coroutines.delay(150)

                assertEquals("Temporary attachment must never queue a COF link addition", 0, cofPostCount.get())
                assertTrue(session.inventory.value.items[cofId].orEmpty().isEmpty())
                assertFalse(tempItemId in session.wornAttachmentIds.value)

                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(tempLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "temporary attachment killed") { if (it.get(tempLocalId) == null) Unit else null }
                assertFalse(tempItemId in session.wornAttachmentIds.value)
                assertEquals(0, cofPostCount.get())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `saveCurrentOutfitResult and updateCurrentOutfitInPlace include unlinked live permanent attachments and exclude stale detached COF links and temporary props`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val myOutfitsId = UUID.randomUUID()
        val savedOutfitId = UUID.randomUUID()
        val existingOutfitId = UUID.randomUUID()
        val loginAttachmentId = UUID.randomUUID()
        val staleDetachedAttachmentId = UUID.randomUUID()
        val staleExistingLinkId = UUID.randomUUID()
        val tempAttachmentId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val createdLinksByFolder = java.util.concurrent.ConcurrentHashMap<UUID, CopyOnWriteArrayList<UUID>>()
        val deletedItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "POST" && url.startsWith("https://sim.test/ais/category/$myOutfitsId?tid=") -> {
                    val respXml = Llsd.toXml(
                        mapOf(
                            "category_id" to myOutfitsId,
                            "_embedded" to mapOf(
                                "categories" to mapOf(
                                    savedOutfitId.toString() to mapOf(
                                        "category_id" to savedOutfitId,
                                        "parent_id" to myOutfitsId,
                                        "name" to "Reconciled Outfit",
                                        "type_default" to 47,
                                    ),
                                ),
                            ),
                        ),
                    )
                    HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                }

                method == "POST" && url.startsWith("https://sim.test/ais/category/") -> {
                    val folderId = UUID.fromString(url.substringAfter("/ais/category/").substringBefore('?'))
                    val parsed = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                    val reqLinks = (parsed?.get("links") as? List<*>).orEmpty()
                    val embeddedLinks = LinkedHashMap<String, Any>()
                    val bucket = createdLinksByFolder.computeIfAbsent(folderId) { CopyOnWriteArrayList() }
                    for (entry in reqLinks) {
                        val map = entry as? Map<*, *> ?: continue
                        val linkedId = map["linked_id"] as? UUID ?: continue
                        val newLinkId = UUID.randomUUID()
                        bucket += linkedId
                        embeddedLinks[newLinkId.toString()] = mapOf(
                            "item_id" to newLinkId,
                            "linked_id" to linkedId,
                        )
                    }
                    val respXml = Llsd.toXml(
                        mapOf(
                            "category_id" to folderId,
                            "_embedded" to mapOf("links" to embeddedLinks),
                        ),
                    )
                    HttpResponse(201, respXml.toByteArray(Charsets.UTF_8))
                }

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val deletedId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedItemIds += deletedId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        extraFolders = listOf(
                            InventoryFolder(myOutfitsId, rootId, "My Outfits", 48, 1),
                            InventoryFolder(existingOutfitId, myOutfitsId, "Existing Outfit", 47, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }

                val loginItem = InventoryItem(loginAttachmentId, rootId, "Mesh Hair", 6, 6, "", UUID.randomUUID())
                val staleItem = InventoryItem(staleDetachedAttachmentId, rootId, "Detached Scarf", 6, 6, "", UUID.randomUUID())
                val tempItem = InventoryItem(tempAttachmentId, rootId, "Temp Prop", 6, 6, "", UUID.randomUUID())

                // 1) Before COF loads, login permanent attachment arrives -> tracked without COF writes.
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(loginItem, staleItem, tempItem)),
                    loaded = setOf(rootId), // cofId intentionally NOT loaded yet
                )
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                session.scene.awaitSceneValue(what = "initial login appearance") { scene ->
                    if (scene.avatarAppearance(agentId) != null) Unit else null
                }
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = 701L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(2),
                            nameValue = "AttachItemID STRING RW SV $loginAttachmentId",
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "login attachment tracked while COF unloaded") {
                    loginAttachmentId in it
                }
                assertTrue("No COF links should be written while COF is unloaded", createdLinksByFolder[cofId].orEmpty().isEmpty())

                // 2) COF loads containing ONLY a stale detached attachment link (missing loginAttachmentId),
                //    and a temporary-on-rez prop is also worn in the scene.
                val staleCofLink = InventoryItem(UUID.randomUUID(), cofId, "Detached Scarf", ViewerSession.AT_LINK, 6, "", staleDetachedAttachmentId)
                val staleExistingLink = InventoryItem(staleExistingLinkId, existingOutfitId, "Detached Scarf", ViewerSession.AT_LINK, 6, "", staleDetachedAttachmentId)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(loginItem, staleItem, tempItem),
                        cofId to listOf(staleCofLink),
                        myOutfitsId to emptyList(),
                        existingOutfitId to listOf(staleExistingLink),
                    ),
                    loaded = setOf(rootId, cofId, myOutfitsId, existingOutfitId),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = 702L,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW SV $tempAttachmentId",
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "temporary prop observed") { it.get(702L) }

                // 3) saveCurrentOutfitResult includes live permanent login attachment and omits stale COF link + temp prop.
                val saveResult = session.saveCurrentOutfitResult("Reconciled Outfit")
                assertTrue("Expected SaveOutfitResult.Success, got $saveResult", saveResult is SaveOutfitResult.Success)
                assertEquals(
                    listOf(loginAttachmentId),
                    createdLinksByFolder[savedOutfitId].orEmpty(),
                )

                // 4) updateCurrentOutfitInPlace adds missing live permanent attachment, removes stale detached link, and omits temp prop.
                val updateResult = session.updateCurrentOutfitInPlace(existingOutfitId)
                assertTrue("Expected OutfitActionResult.Success, got $updateResult", updateResult is OutfitActionResult.Success)
                assertEquals(
                    listOf(loginAttachmentId),
                    createdLinksByFolder[existingOutfitId].orEmpty(),
                )
                assertTrue(
                    "Stale detached attachment link must be deleted from updated outfit folder",
                    staleExistingLinkId in deletedItemIds,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `permanent attachments arriving before COF loads or during active region transition do not enqueue COF writes`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val loginItemId = UUID.randomUUID()
        val transitionItemId = UUID.randomUUID()
        val postTransitionItemId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val cofCreatedTargets = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "POST" && url.startsWith("https://sim.test/ais/category/$cofId?tid=") -> {
                    val parsed = Llsd.parseXml(body ?: ByteArray(0)) as? Map<*, *>
                    val reqLinks = (parsed?.get("links") as? List<*>).orEmpty()
                    val embeddedLinks = LinkedHashMap<String, Any>()
                    for (entry in reqLinks) {
                        val map = entry as? Map<*, *> ?: continue
                        val linkedId = map["linked_id"] as? UUID ?: continue
                        val newLinkId = UUID.randomUUID()
                        cofCreatedTargets += linkedId
                        embeddedLinks[newLinkId.toString()] = mapOf(
                            "item_id" to newLinkId,
                            "linked_id" to linkedId,
                        )
                    }
                    HttpResponse(
                        201,
                        Llsd.toXml(
                            mapOf(
                                "category_id" to cofId,
                                "_embedded" to mapOf("links" to embeddedLinks),
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.regionTransitionAttachmentGraceMs = 30_000L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }

                    // 1) Before COF finishes loading (even after initial login transition settles),
                    // simulator-confirmed attachments are tracked as worn but skip COF writes.
                    setInventory(
                        session,
                        items = mapOf(rootId to emptyList()),
                        loaded = setOf(rootId), // cofId intentionally NOT loaded yet
                    )
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    sim1.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                    session.scene.awaitSceneValue(what = "initial login appearance") { scene ->
                        if (scene.avatarAppearance(agentId) != null) Unit else null
                    }
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 201L,
                                fullId = UUID.randomUUID(),
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(1),
                                nameValue = "AttachItemID STRING RW SV $loginItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "login attachment tracked while COF unloaded") {
                        loginItemId in it
                    }
                    kotlinx.coroutines.delay(150)
                    assertTrue("Must not enqueue COF writes before COF loads: $cofCreatedTargets", cofCreatedTargets.isEmpty())

                    // 2) Mark COF loaded, then enter a region transition: re-rezzed attachments must not enqueue COF writes.
                    setInventory(
                        session,
                        items = mapOf(rootId to emptyList(), cofId to emptyList()),
                        loaded = setOf(rootId, cofId),
                    )
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim.test/seed",
                        startCapabilities = true,
                    )
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap after region switch") { it["InventoryAPIv3"] != null }
                    assertTrue(session.attachmentStateReconciler.hasActiveRegionTransition())
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 202L,
                                fullId = UUID.randomUUID(),
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(39),
                                nameValue = "AttachItemID STRING RW SV $transitionItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "transition attachment tracked") {
                        transitionItemId in it
                    }
                    kotlinx.coroutines.delay(150)
                    assertTrue("Must not enqueue COF writes during active region transition: $cofCreatedTargets", cofCreatedTargets.isEmpty())

                    // 3) Complete the region transition via AvatarAppearance; subsequent scripted attach DOES link into COF.
                    sim2.inject(
                        encodeAvatarAppearance(
                            avatarId = agentId,
                            cofVersion = 2,
                            attachments = listOf(transitionItemId to 39),
                        ),
                    )
                    session.scene.awaitSceneValue(what = "region transition appearance") { scene ->
                        if (scene.avatarAppearance(agentId)?.cofVersion == 2) Unit else null
                    }
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "region transition finalized") { !it }
                    assertTrue("Finalizing transition must not enqueue COF writes: $cofCreatedTargets", cofCreatedTargets.isEmpty())

                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 203L,
                                fullId = UUID.randomUUID(),
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(6),
                                nameValue = "AttachItemID STRING RW SV $postTransitionItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.inventory.awaitState(what = "post-transition scripted attachment linked in COF") { inv ->
                        inv.items[cofId].orEmpty().any { it.assetType == ViewerSession.AT_LINK && it.assetId == postTransitionItemId }
                    }
                    assertEquals(listOf(postTransitionItemId), cofCreatedTargets.toList())
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `SceneStore drainKilledObjects classifies attached roots, attached child prims, and world objects`() {
        val store = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachRootLocalId = 201L
        val attachChildLocalId = 202L
        val worldRootLocalId = 301L
        val worldChildLocalId = 302L
        val attachItemId = UUID.randomUUID()
        val attachRootFullId = UUID.randomUUID()
        val attachChildFullId = UUID.randomUUID()
        val worldRootFullId = UUID.randomUUID()
        val worldChildFullId = UUID.randomUUID()

        store.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        store.putForTest(
            SimObject(
                localId = attachRootLocalId,
                fullId = attachRootFullId,
                parentId = selfLocalId,
                attachmentPoint = 5,
                attachItemId = attachItemId,
            ),
        )
        store.putForTest(
            SimObject(
                localId = attachChildLocalId,
                fullId = attachChildFullId,
                parentId = attachRootLocalId,
                attachmentPoint = 0,
            ),
        )
        store.putForTest(SimObject(localId = worldRootLocalId, fullId = worldRootFullId, parentId = 0L))
        store.putForTest(SimObject(localId = worldChildLocalId, fullId = worldChildFullId, parentId = worldRootLocalId))
        val _ = store.drainAttachmentLifecycleEvents(selfLocalId)

        // 1) Killing a world linkset classifies both root and child as non-attached.
        val _ = store.process(
            Received(
                Msg.KillObject,
                WireWriter().u8(1).u32(worldRootLocalId).toByteArray(),
            ),
        )
        val worldBatch = store.drainKilledObjects()
        assertEquals(setOf(worldRootFullId, worldChildFullId), worldBatch.allFullIds)
        assertEquals(setOf(worldRootFullId, worldChildFullId), worldBatch.nonAttachedFullIds)
        assertTrue(worldBatch.attachedFullIds.isEmpty())

        // 2) Killing an attached child prim individually classifies it as attached.
        val _ = store.process(
            Received(
                Msg.KillObject,
                WireWriter().u8(1).u32(attachChildLocalId).toByteArray(),
            ),
        )
        val childBatch = store.drainKilledObjects()
        assertEquals(setOf(attachChildFullId), childBatch.allFullIds)
        assertEquals(setOf(attachChildFullId), childBatch.attachedFullIds)
        assertTrue(childBatch.nonAttachedFullIds.isEmpty())

        // 3) Re-add the child prim and kill the attachment root: both root and child are attached,
        // and the Detached lifecycle event carries descendantFullIds.
        store.putForTest(
            SimObject(
                localId = attachChildLocalId,
                fullId = attachChildFullId,
                parentId = attachRootLocalId,
                attachmentPoint = 0,
            ),
        )
        val _ = store.process(
            Received(
                Msg.KillObject,
                WireWriter().u8(1).u32(attachRootLocalId).toByteArray(),
            ),
        )
        val rootBatch = store.drainKilledObjects()
        assertEquals(setOf(attachRootFullId, attachChildFullId), rootBatch.allFullIds)
        assertEquals(setOf(attachRootFullId, attachChildFullId), rootBatch.attachedFullIds)
        assertTrue(rootBatch.nonAttachedFullIds.isEmpty())
        val detached = store.drainAttachmentLifecycleEvents(selfLocalId).single() as SceneStore.AttachmentLifecycleEvent.Detached
        assertEquals(attachRootFullId, detached.fullId)
        assertEquals(setOf(attachChildFullId), detached.descendantFullIds)
    }

    @Test
    fun `KillObject during active CrossedRegion handoff preserves COF link and worn attachment root and child RLVa locks while releasing world object locks`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItemId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()
        val attachRootFullId = UUID.randomUUID()
        val attachChildFullId = UUID.randomUUID()
        val worldObjFullId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachRootLocalId = 201L
        val attachChildLocalId = 202L
        val worldLocalId = 301L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            val handoffGate = kotlinx.coroutines.CompletableDeferred<Unit>()
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                val wornItem = InventoryItem(wornItemId, rootId, "RLV Collar", 6, 6, "", UUID.randomUUID())
                val cofLink = InventoryItem(cofLinkId, cofId, "RLV Collar", ViewerSession.AT_LINK, 6, "", wornItemId)
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(wornItem), cofId to listOf(cofLink)),
                    loaded = setOf(rootId, cofId),
                )
                session.setRlvaEnabled(true)
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(SimObject(localId = worldLocalId, fullId = worldObjFullId, parentId = 0L))

                // Settle initial login transition so only the CrossedRegion handoff guard is active below.
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }

                // Rez worn attachment root + child prim.
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = attachRootLocalId,
                            fullId = attachRootFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW SV $wornItemId",
                        ),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = attachChildLocalId,
                            fullId = attachChildFullId,
                            parentId = attachRootLocalId,
                            stateByte = 0,
                            nameValue = "",
                            pcode = PCode.PRIM,
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "worn attachment tracked") { wornItemId in it }
                val _ = session.scene.awaitSceneValue(what = "child prim tracked") { it.get(attachChildLocalId) }

                // Apply RLVa restrictions from root prim, child prim, and non-attached world object.
                applyRlvaCommand(session, attachRootFullId, "RLV Collar Root", "@fly=n")
                applyRlvaCommand(session, attachChildFullId, "RLV Collar Child", "@tplm=n")
                applyRlvaCommand(session, worldObjFullId, "World Cage", "@sit=n")
                assertFalse(session.rlva.canFly())
                assertFalse(session.rlva.canTeleportLandmark())
                assertFalse(session.rlva.canSit())

                // Simulate an active CrossedRegion handoff in regionHandoffCoordinator (teleport flags remain IDLE/false).
                val _ = session.regionHandoffCoordinator.submit(
                    scope = scope,
                    target = RegionHandoffTarget(ip = "127.0.0.1", port = 9999, seedCapability = "https://sim2.test/seed"),
                ) {
                    handoffGate.await()
                    true
                }
                assertNotNull(session.regionHandoffCoordinator.inFlightDestination())
                assertFalse(session.attachmentStateReconciler.hasActiveRegionTransition())

                // Departing region sends KillObject for world object, child prim, and attachment root.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(worldLocalId).toByteArray(), true))
                val _ = session.rlvaRestrictions.awaitState(what = "world object RLVa lock released immediately during handoff") {
                    session.rlva.canSit()
                }
                assertTrue("Killed world object must release RLVa lock immediately even during handoff", session.rlva.canSit())

                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(attachChildLocalId).toByteArray(), true))
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(attachRootLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "attachment root removed from scene") { if (it.get(attachRootLocalId) == null) Unit else null }
                kotlinx.coroutines.delay(150)

                assertTrue("COF link must NOT be deleted during active CrossedRegion handoff: $deletedCofItemIds", deletedCofItemIds.isEmpty())
                assertTrue(
                    "COF must retain worn attachment link during active CrossedRegion handoff",
                    session.inventory.value.items[cofId].orEmpty().any { it.id == cofLinkId },
                )
                assertTrue("Worn attachment must stay tracked during active CrossedRegion handoff", wornItemId in session.wornAttachmentIds.value)
                assertFalse("Attachment root RLVa lock must survive KillObject during CrossedRegion handoff", session.rlva.canFly())
                assertFalse("Attachment child prim RLVa lock must survive KillObject during CrossedRegion handoff", session.rlva.canTeleportLandmark())
            } finally {
                handoffGate.complete(Unit)
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `KillObject during post-arrival active region transition grace window preserves COF and RLVa locks until finalizeTransition prunes unconfirmed items`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItemId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()
        val lostItemId = UUID.randomUUID()
        val attachRootFullId = UUID.randomUUID()
        val attachChildFullId = UUID.randomUUID()
        val lostRootFullId = UUID.randomUUID()
        val lostChildFullId = UUID.randomUUID()
        val worldObjFullId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachRootLocalId = 201L
        val attachChildLocalId = 202L
        val lostRootLocalId = 203L
        val lostChildLocalId = 204L
        val worldLocalId = 301L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.regionTransitionAttachmentGraceMs = 30_000L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                    val wornItem = InventoryItem(wornItemId, rootId, "RLV Collar", 6, 6, "", UUID.randomUUID())
                    val cofLink = InventoryItem(cofLinkId, cofId, "RLV Collar", ViewerSession.AT_LINK, 6, "", wornItemId)
                    setInventory(
                        session,
                        items = mapOf(rootId to listOf(wornItem), cofId to listOf(cofLink)),
                        loaded = setOf(rootId, cofId),
                    )
                    session.setRlvaEnabled(true)
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))

                    // Settle initial login transition and wear two multi-prim attachments on sim1.
                    sim1.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }

                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = attachRootLocalId,
                                fullId = attachRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(5),
                                nameValue = "AttachItemID STRING RW SV $wornItemId",
                            ),
                            true,
                        ),
                    )
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = attachChildLocalId,
                                fullId = attachChildFullId,
                                parentId = attachRootLocalId,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = lostRootLocalId,
                                fullId = lostRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(6),
                                nameValue = "AttachItemID STRING RW SV $lostItemId",
                            ),
                            true,
                        ),
                    )
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = lostChildLocalId,
                                fullId = lostChildFullId,
                                parentId = lostRootLocalId,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "both worn attachments tracked on sim1") {
                        wornItemId in it && lostItemId in it
                    }
                    session.scene.awaitSceneValue(what = "both child prims tracked on sim1") { scene ->
                        if (scene.get(attachChildLocalId) != null && scene.get(lostChildLocalId) != null) Unit else null
                    }

                    applyRlvaCommand(session, attachRootFullId, "RLV Collar Root", "@fly=n")
                    applyRlvaCommand(session, attachChildFullId, "RLV Collar Child", "@tplm=n")
                    applyRlvaCommand(session, lostRootFullId, "Lost Cuff Root", "@sendchat=n")
                    applyRlvaCommand(session, lostChildFullId, "Lost Cuff Child", "@recvim=n")
                    assertFalse(session.rlva.canFly())
                    assertFalse(session.rlva.canTeleportLandmark())
                    assertFalse(session.rlva.canSendChat())
                    assertFalse(session.rlva.canReceiveIm())

                    // Enter sim2: post-arrival grace window is active (regionHandoffCoordinator is idle, hasActiveRegionTransition is true).
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim.test/seed",
                        startCapabilities = true,
                    )
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap on sim2") { it["InventoryAPIv3"] != null }
                    assertTrue(session.attachmentStateReconciler.hasActiveRegionTransition())
                    assertNull(session.regionHandoffCoordinator.inFlightDestination())

                    // Avatar + worn attachment + world object appear on sim2 during the grace window; lostItemId never re-attaches.
                    sim2.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = attachRootLocalId,
                                fullId = attachRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(5),
                                nameValue = "AttachItemID STRING RW SV $wornItemId",
                            ),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = attachChildLocalId,
                                fullId = attachChildFullId,
                                parentId = attachRootLocalId,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = worldLocalId,
                                fullId = worldObjFullId,
                                parentId = 0L,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    session.scene.awaitSceneValue(what = "sim2 child prim and world obj present") { scene ->
                        if (scene.get(attachChildLocalId) != null && scene.get(worldLocalId) != null) Unit else null
                    }
                    applyRlvaCommand(session, worldObjFullId, "Sim2 World Trap", "@sit=n")
                    assertFalse(session.rlva.canSit())

                    // Killing the world object during the grace window releases its RLVa lock immediately.
                    sim2.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(worldLocalId).toByteArray(), true))
                    val _ = session.rlvaRestrictions.awaitState(what = "world object RLVa lock released during grace window") {
                        session.rlva.canSit()
                    }
                    assertTrue(session.rlva.canSit())

                    // Killing the worn attachment during the grace window must NOT mutate COF or clear RLVa locks.
                    sim2.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(attachRootLocalId).toByteArray(), true))
                    session.scene.awaitSceneValue(what = "sim2 attachment removed") { if (it.get(attachRootLocalId) == null) Unit else null }
                    kotlinx.coroutines.delay(150)

                    assertTrue("Must not delete COF links during active transition grace window: $deletedCofItemIds", deletedCofItemIds.isEmpty())
                    assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == cofLinkId })
                    assertFalse("Worn root RLVa lock must remain active during grace window", session.rlva.canFly())
                    assertFalse("Worn child prim RLVa lock must remain active during grace window", session.rlva.canTeleportLandmark())
                    assertFalse("Unconfirmed root RLVa lock must remain active until finalizeTransition()", session.rlva.canSendChat())
                    assertFalse("Unconfirmed child prim RLVa lock must remain active until finalizeTransition()", session.rlva.canReceiveIm())

                    // When AvatarAppearance arrives without lostItemId, finalizeTransition() prunes lostItemId and releases its root + child RLVa locks.
                    sim2.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 2, attachments = listOf(wornItemId to 5)))
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "sim2 transition finalized") { !it }
                    val _ = session.rlvaRestrictions.awaitState(what = "unconfirmed attachment RLVa locks released on finalizeTransition") {
                        session.rlva.canSendChat() && session.rlva.canReceiveIm()
                    }
                    assertTrue("Unconfirmed root RLVa lock must be released by finalizeTransition()", session.rlva.canSendChat())
                    assertTrue("Unconfirmed child prim RLVa lock must be released by finalizeTransition()", session.rlva.canReceiveIm())
                    assertFalse("Unconfirmed attachment must be pruned from wornAttachmentIds", lostItemId in session.wornAttachmentIds.value)
                    assertTrue("Confirmed worn attachment must remain tracked", wornItemId in session.wornAttachmentIds.value)
                    assertFalse("Confirmed worn attachment root RLVa lock must remain active", session.rlva.canFly())
                    assertFalse("Confirmed worn attachment child RLVa lock must remain active", session.rlva.canTeleportLandmark())
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `stationary KillObject outside a transition removes COF link and releases worn attachment root and child prim RLVa locks immediately`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItemId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()
        val attachRootFullId = UUID.randomUUID()
        val attachChildFullId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachRootLocalId = 201L
        val attachChildLocalId = 202L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                val wornItem = InventoryItem(wornItemId, rootId, "RLV Collar", 6, 6, "", UUID.randomUUID())
                val cofLink = InventoryItem(cofLinkId, cofId, "RLV Collar", ViewerSession.AT_LINK, 6, "", wornItemId)
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(wornItem), cofId to listOf(cofLink)),
                    loaded = setOf(rootId, cofId),
                )
                session.setRlvaEnabled(true)
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))

                // Settle initial login transition so we are stationary outside any transition.
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }

                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = attachRootLocalId,
                            fullId = attachRootFullId,
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW SV $wornItemId",
                        ),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = attachChildLocalId,
                            fullId = attachChildFullId,
                            parentId = attachRootLocalId,
                            stateByte = 0,
                            nameValue = "",
                            pcode = PCode.PRIM,
                        ),
                        true,
                    ),
                )
                val _ = session.wornAttachmentIds.awaitState(what = "worn attachment tracked") { wornItemId in it }
                val _ = session.scene.awaitSceneValue(what = "child prim tracked") { it.get(attachChildLocalId) }

                applyRlvaCommand(session, attachRootFullId, "RLV Collar Root", "@fly=n")
                applyRlvaCommand(session, attachChildFullId, "RLV Collar Child", "@tplm=n")
                assertFalse(session.rlva.canFly())
                assertFalse(session.rlva.canTeleportLandmark())

                // Stationary KillObject for attachment root removes COF link and releases both root and child RLVa locks.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(attachRootLocalId).toByteArray(), true))
                val _ = session.wornAttachmentIds.awaitState(what = "stationary detach removed worn attachment") { wornItemId !in it }
                val _ = session.rlvaRestrictions.awaitState(what = "stationary detach released root and child RLVa locks") {
                    session.rlva.canFly() && session.rlva.canTeleportLandmark()
                }
                val _ = session.inventory.awaitState(what = "stationary detach removed COF link") { inv ->
                    inv.items[cofId].orEmpty().none { it.id == cofLinkId }
                }
                assertTrue("Root RLVa lock must be released on stationary detach", session.rlva.canFly())
                assertTrue("Child prim RLVa lock must be released on stationary detach", session.rlva.canTeleportLandmark())
                assertEquals(listOf(cofLinkId), deletedCofItemIds.toList())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `planBatchAttach partitions live and tracked worn items, deduplicates targets, and ignores temporary or remote attachments`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val otherAvatarId = UUID.randomUUID()
        val selfLocalId = 100L
        val otherLocalId = 200L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(SimObject(localId = otherLocalId, fullId = otherAvatarId, pcode = PCode.AVATAR))

        val liveBodyId = UUID.randomUUID()
        val liveHudId = UUID.randomUUID()
        val trackedOnlyId = UUID.randomUUID()
        val tempAttachId = UUID.randomUUID()
        val remoteOnlyId = UUID.randomUUID()
        val unwornId = UUID.randomUUID()

        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 1,
                attachItemId = liveBodyId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = liveHudId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 103L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = tempAttachId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = otherLocalId,
                attachmentPoint = 5,
                attachItemId = remoteOnlyId,
            ),
        )

        reconciler.recordAttach(itemIds = listOf(trackedOnlyId), attachmentPt = 39)

        data class Candidate(val linkId: UUID, val targetId: UUID)
        val firstLiveBody = Candidate(UUID.randomUUID(), liveBodyId)
        val duplicateLiveBody = Candidate(UUID.randomUUID(), liveBodyId)
        val hudCandidate = Candidate(UUID.randomUUID(), liveHudId)
        val trackedCandidate = Candidate(UUID.randomUUID(), trackedOnlyId)
        val tempCandidate = Candidate(UUID.randomUUID(), tempAttachId)
        val remoteCandidate = Candidate(UUID.randomUUID(), remoteOnlyId)
        val firstUnworn = Candidate(UUID.randomUUID(), unwornId)
        val duplicateUnworn = Candidate(UUID.randomUUID(), unwornId)
        val nullCandidate = Candidate(UUID.randomUUID(), Messages.NULL_UUID)

        val plan = reconciler.planBatchAttach(
            candidates = listOf(
                firstLiveBody,
                duplicateLiveBody,
                hudCandidate,
                trackedCandidate,
                tempCandidate,
                remoteCandidate,
                firstUnworn,
                duplicateUnworn,
                nullCandidate,
            ),
            scene = scene,
            selfId = selfId,
            targetIdOf = { it.targetId },
        )

        assertEquals(
            "Only unworn, temporary-only, and remote-only targets (deduplicated) should be rezzed",
            listOf(tempCandidate, remoteCandidate, firstUnworn),
            plan.itemsToRez,
        )
        assertEquals(
            "Live non-temporary self-attachments and tracked attachedItemIds (deduplicated) should be preserved",
            listOf(firstLiveBody, hudCandidate, trackedCandidate),
            plan.alreadyWornItems,
        )
    }

    @Test
    fun `planBatchAttach honors forceRezTargetIds for live-scene items while deduplicating`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))

        val movedItemId = UUID.randomUUID()
        val untouchedWornId = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = movedItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 2,
                attachItemId = untouchedWornId,
            ),
        )

        data class Candidate(val linkId: UUID, val targetId: UUID)
        val firstMoved = Candidate(UUID.randomUUID(), movedItemId)
        val duplicateMoved = Candidate(UUID.randomUUID(), movedItemId)
        val untouched = Candidate(UUID.randomUUID(), untouchedWornId)

        val plan = reconciler.planBatchAttach(
            candidates = listOf(firstMoved, duplicateMoved, untouched),
            scene = scene,
            selfId = selfId,
            targetIdOf = { it.targetId },
            forceRezTargetIds = setOf(movedItemId),
        )

        assertEquals(listOf(firstMoved), plan.itemsToRez)
        assertEquals(listOf(untouched), plan.alreadyWornItems)
    }

    @Test
    fun `recordBatchPendingAttach skips pendingUnknownPointItemIds for items with known tracker or live scene points`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))

        val trackerKnownId = UUID.randomUUID()
        val liveKnownTargetId = UUID.randomUUID()
        val liveKnownLinkId = UUID.randomUUID()
        val tempOnlyId = UUID.randomUUID()
        val unknownNewId = UUID.randomUUID()

        reconciler.recordAttach(itemIds = listOf(trackerKnownId), attachmentPt = 39)
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = liveKnownTargetId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = UUID.randomUUID(),
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = tempOnlyId,
                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
            ),
        )

        reconciler.recordBatchPendingAttach(
            itemIds = listOf(trackerKnownId, liveKnownTargetId, liveKnownLinkId, tempOnlyId, unknownNewId),
            scene = scene,
            selfId = selfId,
            resolveTargetId = { id -> if (id == liveKnownLinkId) liveKnownTargetId else id },
        )

        val pending = reconciler.snapshotPendingUnknownPointItemIds()
        assertFalse("Item with fallback point in WornAttachmentTracker must not be pending", trackerKnownId in pending)
        assertFalse("Item with live non-temporary point in SceneStore must not be pending", liveKnownTargetId in pending)
        assertFalse("Link resolving to live non-temporary point must not be pending", liveKnownLinkId in pending)
        assertTrue("Temporary-only scene attachment must remain pending when inventory item is requested", tempOnlyId in pending)
        assertTrue("Unworn unknown-point attachment must be recorded as pending", unknownNewId in pending)
        assertEquals(setOf(tempOnlyId, unknownNewId), pending)
    }

    @Test
    fun `recordBatchPendingAttach populates pendingOptimisticCofAdds, ignores NULL_UUID, and clearPendingOptimisticCofAdds removes only requested IDs`() {
        val reconciler = AttachmentStateReconciler()
        val idA = UUID.randomUUID()
        val idB = UUID.randomUUID()
        val unrelatedId = UUID.randomUUID()

        reconciler.markPendingOptimisticCofAdd(unrelatedId)
        reconciler.recordBatchPendingAttach(
            itemIds = listOf(idA, idB, Messages.NULL_UUID),
            optimisticCofAddItemIds = listOf(idA, Messages.NULL_UUID, idB),
        )

        assertTrue("Batch target idA must be tracked in pendingOptimisticCofAdds", reconciler.isPendingOptimisticCofAdd(idA))
        assertTrue("Batch target idB must be tracked in pendingOptimisticCofAdds", reconciler.isPendingOptimisticCofAdd(idB))
        assertFalse("NULL_UUID must never be added to pendingOptimisticCofAdds", reconciler.isPendingOptimisticCofAdd(Messages.NULL_UUID))
        assertTrue("Unrelated optimistic COF add must remain tracked", reconciler.isPendingOptimisticCofAdd(unrelatedId))

        reconciler.clearPendingOptimisticCofAdds(listOf(idA, idB))

        assertFalse("Batch target idA must be cleared", reconciler.isPendingOptimisticCofAdd(idA))
        assertFalse("Batch target idB must be cleared", reconciler.isPendingOptimisticCofAdd(idB))
        assertTrue("Unrelated optimistic COF add must not be cleared", reconciler.isPendingOptimisticCofAdd(unrelatedId))
    }

    @Test
    fun `beginRegionTransition clears paused simulator detached events while preserving deferred COF removals and HUD grace window`() {
        var now = 1_000L
        val reconciler = AttachmentStateReconciler(clock = { now })
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 100L
        val hudItemId = UUID.randomUUID()
        val hudFullId = UUID.randomUUID()
        val deferredCofItemId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = hudFullId,
                parentId = selfLocalId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = hudItemId,
            ),
        )
        reconciler.onSimulatorAttached(
            attachItemId = hudItemId,
            fullId = hudFullId,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            expandIds = { it },
        )
        reconciler.enqueueDeferredCofRemovals(listOf(deferredCofItemId))
        reconciler.enqueuePausedSimulatorDetached(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = 101L,
                fullId = hudFullId,
                parentId = selfLocalId,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                attachItemId = hudItemId,
                isTemporary = false,
            ),
        )
        assertTrue(reconciler.hasPausedSimulatorDetached())
        assertTrue(reconciler.hasPendingDeferredCofRemovals())

        val _ = reconciler.beginRegionTransition(scene, selfId) { it }

        assertFalse("beginRegionTransition must clear buffered paused detaches", reconciler.hasPausedSimulatorDetached())
        assertTrue(
            "collectLifecycleEventsForReconcile must not return departing-region detaches after beginRegionTransition",
            reconciler.collectLifecycleEventsForReconcile(scene, selfLocalId, canProcessLifecycle = true).isEmpty(),
        )
        assertTrue("Deferred COF removals must survive beginRegionTransition", reconciler.hasPendingDeferredCofRemovals())

        // Destination scene starts empty; AvatarAppearance omits HUDs, so HUD grace window must stay active.
        scene.clear()
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        now += 1_000L
        val outcome = reconciler.onAvatarAppearanceAttachments(
            attachments = emptyList(),
            scene = scene,
            selfId = selfId,
            expandIds = { it },
        )
        assertFalse("Unrezzed prior HUD must keep region transition grace window active", outcome.completed)
        assertTrue(reconciler.hasActiveRegionTransition())
        assertTrue(hudItemId in reconciler.wornAttachmentIds.value)
    }

    @Test
    fun `recordBatchPendingAttach evicts buffered paused detaches matching raw, resolved target, or optimistic COF IDs`() {
        val reconciler = AttachmentStateReconciler()
        val linkItemId = UUID.randomUUID()
        val resolvedTargetId = UUID.randomUUID()
        val rawItemId = UUID.randomUUID()
        val optimisticOnlyId = UUID.randomUUID()
        val unrelatedItemId = UUID.randomUUID()
        val unrelatedFullId = UUID.randomUUID()

        reconciler.enqueuePausedSimulatorDetached(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = 201L,
                fullId = UUID.randomUUID(),
                parentId = 10L,
                attachmentPoint = 5,
                attachItemId = linkItemId,
            ),
        )
        reconciler.enqueuePausedSimulatorDetached(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = 202L,
                fullId = UUID.randomUUID(),
                parentId = 10L,
                attachmentPoint = 6,
                attachItemId = resolvedTargetId,
            ),
        )
        reconciler.enqueuePausedSimulatorDetached(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = 203L,
                fullId = UUID.randomUUID(),
                parentId = 10L,
                attachmentPoint = 7,
                attachItemId = rawItemId,
            ),
        )
        reconciler.enqueuePausedSimulatorDetached(
            SceneStore.AttachmentLifecycleEvent.Detached(
                localId = 204L,
                fullId = UUID.randomUUID(),
                parentId = 10L,
                attachmentPoint = 8,
                attachItemId = optimisticOnlyId,
            ),
        )
        val unrelatedEvent = SceneStore.AttachmentLifecycleEvent.Detached(
            localId = 205L,
            fullId = unrelatedFullId,
            parentId = 10L,
            attachmentPoint = 9,
            attachItemId = unrelatedItemId,
        )
        reconciler.enqueuePausedSimulatorDetached(unrelatedEvent)
        assertTrue(reconciler.hasPausedSimulatorDetached())

        reconciler.recordBatchPendingAttach(
            itemIds = listOf(linkItemId, rawItemId, Messages.NULL_UUID),
            resolveTargetId = { id -> if (id == linkItemId) resolvedTargetId else id },
            optimisticCofAddItemIds = listOf(optimisticOnlyId, Messages.NULL_UUID),
        )

        assertTrue("Unrelated buffered detach must remain queued", reconciler.hasPausedSimulatorDetached())
        assertEquals(listOf(unrelatedEvent), reconciler.drainPausedSimulatorDetached())
    }

    @Test
    fun `paused departing-region HUD detach before region transition preserves HUD grace window, RLVa locks, and COF links`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudCofLinkId = UUID.randomUUID()
        val hudObjFullId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val hudLocalId = 201L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                    val hudItem = InventoryItem(hudItemId, rootId, "RLVa HUD", 6, 6, "", UUID.randomUUID())
                    val hudCofLink = InventoryItem(hudCofLinkId, cofId, "RLVa HUD", ViewerSession.AT_LINK, 6, "", hudItemId)
                    setInventory(
                        session,
                        items = mapOf(
                            rootId to listOf(hudItem),
                            cofId to listOf(hudCofLink),
                        ),
                        loaded = setOf(rootId, cofId),
                    )

                    sim1.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = hudLocalId,
                                fullId = hudObjFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(AttachmentPoint.HUD_CENTER),
                                nameValue = "AttachItemID STRING RW SV $hudItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "HUD worn on sim1") { hudItemId in it }
                    session.setRlvaEnabled(true)
                    applyRlvaCommand(session, hudObjFullId, "RLVa HUD", "@detach=n,fly=n")
                    assertTrue(session.rlva.isObjectDetachLocked(hudObjFullId))
                    assertFalse(session.rlva.canFly())

                    // Pause lifecycle processing via teleportInFlight and receive departing-region KillObject for the HUD.
                    session.teleportAskedAt = session.monotonicClock()
                    assertTrue(session.teleportInFlight)
                    session.onMessage(Received(Msg.KillObject, WireWriter().u8(1).u32(hudLocalId).toByteArray()))
                    assertTrue("Departing-region HUD detach should buffer while paused", session.attachmentStateReconciler.hasPausedSimulatorDetached())

                    // Transition to sim2; beginRegionTransition must clear the stale paused detach buffer.
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim.test/seed",
                        startCapabilities = true,
                    )
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap on sim2") { it["InventoryAPIv3"] != null }
                    session.teleportAskedAt = 0L
                    assertFalse("Paused detach buffer must be empty after region transition", session.attachmentStateReconciler.hasPausedSimulatorDetached())

                    // Destination avatar + AvatarAppearance (omitting HUDs) must NOT finalize early or strip HUD/RLVa/COF.
                    sim2.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                    sim2.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                    val _ = session.scene.awaitSceneValue(what = "self avatar on sim2") { it.findByFullId(agentId) }
                    session.reconcileAttachmentLifecycle()

                    assertTrue(
                        "Unrezzed HUD must stay protected by the 5,000 ms transition grace window",
                        session.attachmentStateReconciler.hasActiveRegionTransition(),
                    )
                    assertTrue("HUD must remain worn during transition grace window", hudItemId in session.wornAttachmentIds.value)
                    assertTrue("HUD @detach=n lock must remain intact", session.rlva.isObjectDetachLocked(hudObjFullId))
                    assertFalse("HUD @fly=n lock must remain intact", session.rlva.canFly())
                    assertTrue("COF links must not be deleted by stale departing-region detach", deletedCofItemIds.isEmpty())
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `omitted or truncated AvatarAppearance AttachmentBlock preserves region transition grace window and RLVa locks`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val selfLocalId = 100L
        val collarItemId = UUID.randomUUID()
        val collarObjFullId = UUID.randomUUID()

        fun encodeOmittedAttachmentBlock(cofVersion: Int): Outgoing = Outgoing(
            Msg.AvatarAppearance,
            WireWriter()
                .uuid(agentId)
                .bool(false)
                .bin2(ByteArray(0)) // TextureEntry
                .u8(0) // VisualParam count
                .u8(1) // AppearanceData count
                .u8(1) // AppearanceVersion
                .s32(cofVersion)
                .u32(0L) // Flags
                .u8(1) // AppearanceHover count
                .vec3(0f, 0f, 0.20f)
                .toByteArray(),
            true,
        )

        fun encodeTruncatedAttachmentBlock(cofVersion: Int): Outgoing = Outgoing(
            Msg.AvatarAppearance,
            WireWriter()
                .uuid(agentId)
                .bool(false)
                .bin2(ByteArray(0)) // TextureEntry
                .u8(0) // VisualParam count
                .u8(1) // AppearanceData count
                .u8(1) // AppearanceVersion
                .s32(cofVersion)
                .u32(0L) // Flags
                .u8(1) // AppearanceHover count
                .vec3(0f, 0f, 0.20f)
                .u8(1) // AttachmentBlock count = 1
                .uuid(collarObjFullId) // missing 1-byte attachment point -> truncated
                .toByteArray(),
            true,
        )

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val session = createTestViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.regionTransitionAttachmentGraceMs = 30_000L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = 201L,
                                fullId = collarObjFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(1),
                                nameValue = "AttachItemID STRING RW SV $collarItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "collar tracked in sim1") { collarItemId in it }
                    sim1.inject(
                        encodeAvatarAppearance(
                            avatarId = agentId,
                            cofVersion = 1,
                            attachments = listOf(collarObjFullId to 1),
                        ),
                    )
                    val _ = session.scene.awaitSceneValue(what = "sim1 appearance with collar") { s ->
                        s.avatarAppearance(agentId)?.takeIf { it.cofVersion == 1 && it.attachments == listOf(collarObjFullId to 1) }
                    }
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }
                    session.setRlvaEnabled(true)
                    applyRlvaCommand(session, collarObjFullId, "RLV Collar", "@detach=n")
                    assertTrue(session.rlva.isAnyObjectDetachLocked(setOf(collarObjFullId)))

                    // Enter region transition to sim2 without re-rezzing the collar yet.
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "",
                        startCapabilities = false,
                    )
                    assertTrue(session.attachmentStateReconciler.hasActiveRegionTransition())
                    // Populate self avatar in sim2's scene so early finalization depends strictly on AttachmentBlock presence.
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                    // Re-seed cached attachments on sim2's fresh scene so we can also verify SceneStore preservation.
                    val _ = session.scene.applyAvatarAppearance(
                        avatarId = agentId,
                        textureEntryBytes = ByteArray(0),
                        visualParams = ByteArray(0),
                        appearanceVersion = 1,
                        cofVersion = 1,
                        hoverHeight = Vec3(0f, 0f, 0.20f),
                        attachments = listOf(collarObjFullId to 1),
                    )

                    // 1) AvatarAppearance omitting AttachmentBlock must NOT finalize transition or prune attachments/RLVa locks.
                    sim2.inject(encodeOmittedAttachmentBlock(cofVersion = 2))
                    val afterOmitted = session.scene.awaitSceneValue(what = "sim2 cofVersion 2") { s ->
                        s.avatarAppearance(agentId)?.takeIf { it.cofVersion == 2 }
                    }
                    assertEquals(listOf(collarObjFullId to 1), afterOmitted.attachments)
                    assertTrue(
                        "Omitted AttachmentBlock must keep region transition grace window active",
                        session.attachmentStateReconciler.hasActiveRegionTransition(),
                    )
                    assertTrue("Omitted AttachmentBlock must preserve worn collar", collarItemId in session.wornAttachmentIds.value)
                    assertTrue("Omitted AttachmentBlock must preserve RLVa lock", session.rlva.isAnyObjectDetachLocked(setOf(collarObjFullId)))

                    // 2) AvatarAppearance with truncated AttachmentBlock must also preserve transition, cached attachments, and RLVa lock.
                    sim2.inject(encodeTruncatedAttachmentBlock(cofVersion = 3))
                    val afterTruncated = session.scene.awaitSceneValue(what = "sim2 cofVersion 3") { s ->
                        s.avatarAppearance(agentId)?.takeIf { it.cofVersion == 3 }
                    }
                    assertEquals(listOf(collarObjFullId to 1), afterTruncated.attachments)
                    assertTrue(
                        "Truncated AttachmentBlock must keep region transition grace window active",
                        session.attachmentStateReconciler.hasActiveRegionTransition(),
                    )
                    assertTrue("Truncated AttachmentBlock must preserve worn collar", collarItemId in session.wornAttachmentIds.value)
                    assertTrue("Truncated AttachmentBlock must preserve RLVa lock", session.rlva.isAnyObjectDetachLocked(setOf(collarObjFullId)))

                    // 3) Explicit empty AttachmentBlock (attachCount == 0) must finalize the transition early as before.
                    sim2.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 4, attachments = emptyList()))
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "explicit empty AttachmentBlock finalizes transition") { !it }
                    val _ = session.wornAttachmentIds.awaitState(what = "explicit empty AttachmentBlock prunes unconfirmed collar") { collarItemId !in it }
                    val _ = session.rlvaRestrictions.awaitState(what = "explicit empty AttachmentBlock releases unconfirmed collar RLVa lock") {
                        !session.rlva.isAnyObjectDetachLocked(setOf(collarObjFullId))
                    }
                    assertTrue(session.scene.avatarAppearance(agentId)?.attachments.orEmpty().isEmpty())
                    assertFalse("Explicit empty AttachmentBlock must prune unconfirmed collar", collarItemId in session.wornAttachmentIds.value)
                    assertFalse("Explicit empty AttachmentBlock must release unconfirmed collar RLVa lock", session.rlva.isAnyObjectDetachLocked(setOf(collarObjFullId)))
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `temporary attachment detach during active region transition releases RLVa locks immediately without mutating COF`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItemId = UUID.randomUUID()
        val cofLinkId = UUID.randomUUID()
        val tempRootFullId = UUID.randomUUID()
        val tempChildFullId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val tempRootLocalId = 250L
        val tempChildLocalId = 251L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.regionTransitionAttachmentGraceMs = 30_000L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                    val wornItem = InventoryItem(wornItemId, rootId, "Permanent Collar", 6, 6, "", UUID.randomUUID())
                    val cofLink = InventoryItem(cofLinkId, cofId, "Permanent Collar", ViewerSession.AT_LINK, 6, "", wornItemId)
                    setInventory(
                        session,
                        items = mapOf(rootId to listOf(wornItem), cofId to listOf(cofLink)),
                        loaded = setOf(rootId, cofId),
                    )
                    session.setRlvaEnabled(true)
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))

                    // Settle initial login transition on sim1, then transition to sim2 so grace window is active.
                    sim1.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }

                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim.test/seed",
                        startCapabilities = true,
                    )
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap on sim2") { it["InventoryAPIv3"] != null }
                    assertTrue(session.attachmentStateReconciler.hasActiveRegionTransition())

                    // Attach a temporary multi-prim attachment on sim2 during the active region transition.
                    sim2.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = tempRootLocalId,
                                fullId = tempRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(5),
                                nameValue = "AttachItemID STRING RW SV $tempItemId",
                                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                            ),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = tempChildLocalId,
                                fullId = tempChildFullId,
                                parentId = tempRootLocalId,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                                updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                            ),
                            true,
                        ),
                    )
                    session.scene.awaitSceneValue(what = "temp attachment root and child present on sim2") { scene ->
                        if (scene.get(tempRootLocalId) != null && scene.get(tempChildLocalId) != null) Unit else null
                    }

                    applyRlvaCommand(session, tempRootFullId, "Temp HUD Root", "@fly=n")
                    applyRlvaCommand(session, tempChildFullId, "Temp HUD Child", "@tplm=n")
                    assertFalse(session.rlva.canFly())
                    assertFalse(session.rlva.canTeleportLandmark())

                    // Detach the temporary attachment while the region transition is still active.
                    sim2.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(tempRootLocalId).toByteArray(), true))
                    val _ = session.rlvaRestrictions.awaitState(what = "temp attachment RLVa locks released during transition") {
                        session.rlva.canFly() && session.rlva.canTeleportLandmark()
                    }
                    assertTrue("Temporary attachment root RLVa lock must release immediately during transition", session.rlva.canFly())
                    assertTrue("Temporary attachment child RLVa lock must release immediately during transition", session.rlva.canTeleportLandmark())
                    assertTrue("Region transition must still be active", session.attachmentStateReconciler.hasActiveRegionTransition())
                    assertTrue("Temporary attachment detach must never delete COF links: $deletedCofItemIds", deletedCofItemIds.isEmpty())
                    assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == cofLinkId })
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `scripted detach after confirmation during active region transition prunes worn state and releases locks but preserves COF links`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val detachedItemId = UUID.randomUUID()
        val detachedCofLinkId = UUID.randomUUID()
        val keptItemId = UUID.randomUUID()
        val keptCofLinkId = UUID.randomUUID()
        val sim1DetachedRootFullId = UUID.randomUUID()
        val sim2DetachedRootFullId = UUID.randomUUID()
        val sim2DetachedChildFullId = UUID.randomUUID()
        val sim2KeptRootFullId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val detachedRootLocalId = 201L
        val detachedChildLocalId = 202L
        val keptRootLocalId = 203L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                session.regionTransitionAttachmentGraceMs = 30_000L
                try {
                    session.connect(buildLogin(sim1, rootId, cofId))
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                    val detachedItem = InventoryItem(detachedItemId, rootId, "Scripted Attachment", 6, 6, "", UUID.randomUUID())
                    val detachedCofLink = InventoryItem(detachedCofLinkId, cofId, "Scripted Attachment", ViewerSession.AT_LINK, 6, "", detachedItemId)
                    val keptItem = InventoryItem(keptItemId, rootId, "Kept Attachment", 6, 6, "", UUID.randomUUID())
                    val keptCofLink = InventoryItem(keptCofLinkId, cofId, "Kept Attachment", ViewerSession.AT_LINK, 6, "", keptItemId)
                    setInventory(
                        session,
                        items = mapOf(
                            rootId to listOf(detachedItem, keptItem),
                            cofId to listOf(detachedCofLink, keptCofLink),
                        ),
                        loaded = setOf(rootId, cofId),
                    )
                    session.setRlvaEnabled(true)
                    session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))

                    // Settle initial login transition and wear both items on sim1.
                    sim1.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial login transition finalized") { !it }

                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = detachedRootLocalId,
                                fullId = sim1DetachedRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(5),
                                nameValue = "AttachItemID STRING RW SV $detachedItemId",
                            ),
                            true,
                        ),
                    )
                    sim1.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = keptRootLocalId,
                                fullId = UUID.randomUUID(),
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(6),
                                nameValue = "AttachItemID STRING RW SV $keptItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "both items worn on sim1") {
                        detachedItemId in it && keptItemId in it
                    }

                    // Enter sim2: active post-arrival region transition grace window.
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = sim2.socket.localPort,
                        seedCapability = "https://sim.test/seed",
                        startCapabilities = true,
                    )
                    val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap on sim2") { it["InventoryAPIv3"] != null }
                    assertTrue(session.attachmentStateReconciler.hasActiveRegionTransition())

                    // Both attachments arrive on sim2 (confirming them in confirmedItemIds) with new sim2 object UUIDs.
                    sim2.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = detachedRootLocalId,
                                fullId = sim2DetachedRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(5),
                                nameValue = "AttachItemID STRING RW SV $detachedItemId",
                            ),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = detachedChildLocalId,
                                fullId = sim2DetachedChildFullId,
                                parentId = detachedRootLocalId,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = keptRootLocalId,
                                fullId = sim2KeptRootFullId,
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(6),
                                nameValue = "AttachItemID STRING RW SV $keptItemId",
                            ),
                            true,
                        ),
                    )
                    session.scene.awaitSceneValue(what = "sim2 attachments present") { scene ->
                        if (scene.get(detachedChildLocalId) != null && scene.get(keptRootLocalId) != null) Unit else null
                    }

                    applyRlvaCommand(session, sim2DetachedRootFullId, "Sim2 Scripted Root", "@fly=n")
                    applyRlvaCommand(session, sim2DetachedChildFullId, "Sim2 Scripted Child", "@tplm=n")
                    assertFalse(session.rlva.canFly())
                    assertFalse(session.rlva.canTeleportLandmark())

                    // Script detaches detachedItemId during the grace window after it was already confirmed on sim2.
                    val sentinelLocalId = 909L
                    sim2.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(detachedRootLocalId).toByteArray(), true))
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = sentinelLocalId,
                                fullId = UUID.randomUUID(),
                                parentId = 0L,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    session.scene.awaitSceneValue(what = "detached root removed and subsequent packet processed on sim2") {
                        if (it.get(detachedRootLocalId) == null && it.get(sentinelLocalId) != null) Unit else null
                    }

                    // During the grace window, COF and RLVa locks remain deferred until finalization.
                    assertTrue("COF link must not be deleted before finalization: $deletedCofItemIds", deletedCofItemIds.isEmpty())
                    assertFalse("Root RLVa lock must remain until finalization", session.rlva.canFly())
                    assertFalse("Child RLVa lock must remain until finalization", session.rlva.canTeleportLandmark())

                    // AvatarAppearance arrives without detachedItemId, finalizing the transition.
                    sim2.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 2, attachments = listOf(keptItemId to 6)))
                    val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "sim2 transition finalized") { !it }
                    val _ = session.wornAttachmentIds.awaitState(what = "detached item pruned from wornAttachmentIds") {
                        detachedItemId !in it && keptItemId in it
                    }
                    val _ = session.rlvaRestrictions.awaitState(what = "detached item root and child RLVa locks released at finalization") {
                        session.rlva.canFly() && session.rlva.canTeleportLandmark()
                    }
                    // Wait for a later simulator event, then cross the COF mutation lock
                    // so any earlier queued cleanup would have completed before assertions.
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullObjectUpdate(
                                localId = sentinelLocalId + 1,
                                fullId = UUID.randomUUID(),
                                parentId = 0L,
                                stateByte = 0,
                                nameValue = "",
                                pcode = PCode.PRIM,
                            ),
                            true,
                        ),
                    )
                    session.scene.awaitSceneValue(what = "packet after transition finalization") {
                        if (it.get(sentinelLocalId + 1) != null) Unit else null
                    }
                    session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {}
                    assertTrue("Transition must not delete either COF link: $deletedCofItemIds", deletedCofItemIds.isEmpty())
                    assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == detachedCofLinkId })
                    assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == keptCofLinkId })
                    assertFalse("Detached item must not remain worn", detachedItemId in session.wornAttachmentIds.value)
                    assertTrue("Kept item must remain worn", keptItemId in session.wornAttachmentIds.value)

                    // A legitimate reattach after finalization must keep its original COF link.
                    sim2.inject(
                        Outgoing(
                            Msg.ObjectUpdate,
                            encodeFullAttachmentUpdate(
                                localId = detachedRootLocalId,
                                fullId = UUID.randomUUID(),
                                parentId = selfLocalId,
                                stateByte = encodeAttachmentState(5),
                                nameValue = "AttachItemID STRING RW SV $detachedItemId",
                            ),
                            true,
                        ),
                    )
                    val _ = session.wornAttachmentIds.awaitState(what = "detached item genuinely reattached") {
                        detachedItemId in it && keptItemId in it
                    }
                    session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {}
                    assertTrue(deletedCofItemIds.isEmpty())
                    assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == detachedCofLinkId })
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `reconciler deferred transition detach clears on AvatarAppearance re-confirmation and records only explicit detach candidates`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 10L
        val reconfirmedItemId = UUID.randomUUID()
        val reconfirmedRootFullId = UUID.randomUUID()
        val reconfirmedChildFullId = UUID.randomUUID()
        val detachedItemId = UUID.randomUUID()
        val detachedRootFullId = UUID.randomUUID()
        val detachedChildFullId = UUID.randomUUID()
        val unconfirmedTimeoutItemId = UUID.randomUUID()
        val unconfirmedRootFullId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        scene.putForTest(
            SimObject(
                localId = 101L,
                fullId = reconfirmedRootFullId,
                parentId = selfLocalId,
                attachmentPoint = 5,
                attachItemId = reconfirmedItemId,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 102L,
                fullId = unconfirmedRootFullId,
                parentId = selfLocalId,
                attachmentPoint = 6,
                attachItemId = unconfirmedTimeoutItemId,
            ),
        )
        reconciler.onSimulatorAttached(reconfirmedItemId, reconfirmedRootFullId, 5) { it }
        reconciler.onSimulatorAttached(detachedItemId, detachedRootFullId, 7) { it }
        reconciler.onSimulatorAttached(unconfirmedTimeoutItemId, unconfirmedRootFullId, 6) { it }

        // Start region transition and clear scene for new region.
        val epoch = reconciler.beginRegionTransition(scene, selfId) { it }
        scene.clear()
        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))

        // Confirm both reconfirmedItemId and detachedItemId on the new sim, then record simulator detaches for both.
        reconciler.onSimulatorAttached(reconfirmedItemId, reconfirmedRootFullId, 5) { it }
        reconciler.onSimulatorAttached(detachedItemId, detachedRootFullId, 7) { it }
        assertTrue(
            reconciler.recordTransitionSimulatorDetached(
                idsToClear = setOf(reconfirmedItemId),
                fullId = reconfirmedRootFullId,
                descendantFullIds = setOf(reconfirmedChildFullId),
            ),
        )
        assertTrue(
            reconciler.recordTransitionSimulatorDetached(
                idsToClear = setOf(detachedItemId),
                fullId = detachedRootFullId,
                descendantFullIds = setOf(detachedChildFullId),
            ),
        )

        // AvatarAppearance re-confirms reconfirmedItemId (and has an unresolved fullId so transition stays open until timeout).
        val pendingFullId = UUID.randomUUID()
        val interim = reconciler.onAvatarAppearanceAttachments(
            attachments = listOf(reconfirmedItemId to 5, pendingFullId to 8),
            scene = scene,
            selfId = selfId,
            expandIds = { it },
        )
        assertFalse(interim.completed)

        // Grace timeout finalizes the transition.
        val result = reconciler.onTransitionGraceTimeout(epoch, scene, selfId) { it }
        assertTrue(result.completed)

        // Re-confirmed item survives with no pruning, no RLVa release, and no COF removal.
        assertTrue(reconfirmedItemId in reconciler.wornAttachmentIds.value)
        assertFalse(reconfirmedItemId in result.prunedItemIds)
        assertFalse(reconfirmedRootFullId in result.rlvaReleaseIds)
        assertFalse(reconfirmedChildFullId in result.rlvaReleaseIds)
        assertFalse(reconfirmedItemId in result.deferredCofRemovalCandidates)

        // Explicitly detached item is pruned, releases root + child RLVa locks, and records a deferred candidate (not permission to mutate COF).
        assertFalse(detachedItemId in reconciler.wornAttachmentIds.value)
        assertTrue(detachedItemId in result.prunedItemIds)
        assertTrue(detachedItemId in result.rlvaReleaseIds)
        assertTrue(detachedRootFullId in result.rlvaReleaseIds)
        assertTrue(detachedChildFullId in result.rlvaReleaseIds)
        assertTrue(detachedItemId in result.deferredCofRemovalCandidates)

        // Unconfirmed timeout item without explicit Detached event is pruned and releases RLVa locks, but is NOT a deferred COF removal candidate.
        assertFalse(unconfirmedTimeoutItemId in reconciler.wornAttachmentIds.value)
        assertTrue(unconfirmedTimeoutItemId in result.prunedItemIds)
        assertTrue(unconfirmedRootFullId in result.rlvaReleaseIds)
        assertFalse(unconfirmedTimeoutItemId in result.deferredCofRemovalCandidates)
        assertEquals(epoch, result.completedEpoch)
        assertTrue(reconciler.isCurrentCompletedTransition(epoch))

        val newerEpoch = reconciler.beginRegionTransition(scene, selfId) { it }
        assertFalse(reconciler.isCurrentCompletedTransition(epoch))
        val newerResult = reconciler.onTransitionGraceTimeout(newerEpoch, scene, selfId) { it }
        assertEquals(newerEpoch, newerResult.completedEpoch)
        assertTrue(reconciler.isCurrentCompletedTransition(newerEpoch))
        reconciler.clearAll()
        assertFalse(reconciler.isCurrentCompletedTransition(newerEpoch))
    }

    @Test
    fun `abortRegionTransition clears matching active transition without pruning prior worn items and ignores mismatched epochs`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 10L
        val itemA = UUID.randomUUID()
        val itemB = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        reconciler.onSimulatorAttached(itemA, UUID.randomUUID(), 5) { it }
        reconciler.onSimulatorAttached(itemB, UUID.randomUUID(), 6) { it }

        val epoch = reconciler.beginRegionTransition(scene, selfId) { it }
        assertTrue(reconciler.hasActiveRegionTransition())
        assertTrue(reconciler.regionTransitionActive.value)

        // Mismatched epoch must not clear the active transition.
        assertFalse(reconciler.abortRegionTransition(epoch + 99L))
        assertTrue(reconciler.hasActiveRegionTransition())
        assertTrue(reconciler.regionTransitionActive.value)

        // Matching epoch clears transition state without pruning worn items or fallback points.
        assertTrue(reconciler.abortRegionTransition(epoch))
        assertFalse(reconciler.hasActiveRegionTransition())
        assertFalse(reconciler.regionTransitionActive.value)
        assertTrue(itemA in reconciler.wornAttachmentIds.value)
        assertTrue(itemB in reconciler.wornAttachmentIds.value)
        assertEquals(5, reconciler.resolvePointId(itemA, scene, selfId))
        assertEquals(6, reconciler.resolvePointId(itemB, scene, selfId))

        // Second abort on an already-cleared transition is a safe no-op.
        assertFalse(reconciler.abortRegionTransition(epoch))
    }

    @Test
    fun `deferred COF removal queue survives beginRegionTransition, cancels on re-attach or appearance confirmation, and clears on clearAll`() {
        val reconciler = AttachmentStateReconciler()
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val selfLocalId = 10L
        val reattachedLocalId = UUID.randomUUID()
        val reattachedBatchId = UUID.randomUUID()
        val reattachedSimId = UUID.randomUUID()
        val reconfirmedAppearanceId = UUID.randomUUID()
        val survivingRemovalId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = selfLocalId, fullId = selfId, pcode = PCode.AVATAR))
        reconciler.enqueueDeferredCofRemovals(
            listOf(
                reattachedLocalId,
                reattachedBatchId,
                reattachedSimId,
                reconfirmedAppearanceId,
                survivingRemovalId,
                Messages.NULL_UUID,
            ),
        )
        assertTrue(reconciler.hasPendingDeferredCofRemovals())

        // A back-to-back region transition must preserve queued deferred COF removals.
        val _ = reconciler.beginRegionTransition(scene, selfId) { it }
        assertTrue(reconciler.hasPendingDeferredCofRemovals())

        reconciler.recordAttach(listOf(reattachedLocalId), attachmentPt = 5)
        reconciler.recordBatchPendingAttach(listOf(reattachedBatchId), scene = scene, selfId = selfId)
        reconciler.onSimulatorAttached(reattachedSimId, UUID.randomUUID(), 6) { it }
        val _ = reconciler.onAvatarAppearanceAttachments(
            attachments = listOf(reconfirmedAppearanceId to 7),
            scene = scene,
            selfId = selfId,
            expandIds = { it },
        )

        // Only the item that was never re-attached or re-confirmed remains queued.
        assertEquals(setOf(survivingRemovalId), reconciler.drainDeferredCofRemovals())
        assertFalse(reconciler.hasPendingDeferredCofRemovals())
        assertTrue(reconciler.drainDeferredCofRemovals().isEmpty())

        // clearAll drops any queued deferred COF removals on disconnect/teardown.
        reconciler.enqueueDeferredCofRemovals(listOf(survivingRemovalId))
        assertTrue(reconciler.hasPendingDeferredCofRemovals())
        reconciler.clearAll()
        assertFalse(reconciler.hasPendingDeferredCofRemovals())
        assertTrue(reconciler.drainDeferredCofRemovals().isEmpty())
    }

    @Test
    fun `deferred transition detach while teleport blocked preserves COF links across a second region transition`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val detachedItemId = UUID.randomUUID()
        val detachedCofLinkId = UUID.randomUUID()
        val keptItemId = UUID.randomUUID()
        val keptCofLinkId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val detachedRootLocalId = 201L
        val keptRootLocalId = 202L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    deletedCofItemIds += itemId
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            TestSim(agentId).use { sim2 ->
                TestSim(agentId).use { sim3 ->
                    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                    val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                    session.regionTransitionAttachmentGraceMs = 30_000L
                    try {
                        session.connect(buildLogin(sim1, rootId, cofId))
                        val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                        val detachedItem = InventoryItem(detachedItemId, rootId, "Detached Attachment", 6, 6, "", UUID.randomUUID())
                        val detachedCofLink = InventoryItem(detachedCofLinkId, cofId, "Detached Attachment", ViewerSession.AT_LINK, 6, "", detachedItemId)
                        val keptItem = InventoryItem(keptItemId, rootId, "Kept Attachment", 6, 6, "", UUID.randomUUID())
                        val keptCofLink = InventoryItem(keptCofLinkId, cofId, "Kept Attachment", ViewerSession.AT_LINK, 6, "", keptItemId)
                        setInventory(
                            session,
                            items = mapOf(
                                rootId to listOf(detachedItem, keptItem),
                                cofId to listOf(detachedCofLink, keptCofLink),
                            ),
                            loaded = setOf(rootId, cofId),
                        )

                        // Wear both items on sim1.
                        sim1.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                        sim1.inject(
                            Outgoing(
                                Msg.ObjectUpdate,
                                encodeFullAttachmentUpdate(
                                    localId = detachedRootLocalId,
                                    fullId = UUID.randomUUID(),
                                    parentId = selfLocalId,
                                    stateByte = encodeAttachmentState(5),
                                    nameValue = "AttachItemID STRING RW SV $detachedItemId",
                                ),
                                true,
                            ),
                        )
                        sim1.inject(
                            Outgoing(
                                Msg.ObjectUpdate,
                                encodeFullAttachmentUpdate(
                                    localId = keptRootLocalId,
                                    fullId = UUID.randomUUID(),
                                    parentId = selfLocalId,
                                    stateByte = encodeAttachmentState(6),
                                    nameValue = "AttachItemID STRING RW SV $keptItemId",
                                ),
                                true,
                            ),
                        )
                        val _ = session.wornAttachmentIds.awaitState(what = "both items worn on sim1") {
                            detachedItemId in it && keptItemId in it
                        }

                        // Enter sim2, confirm both attachments, and detach detachedItemId during grace window.
                        session.enterSimulator(
                            ip = "127.0.0.1",
                            port = sim2.socket.localPort,
                            seedCapability = "https://sim.test/seed",
                            startCapabilities = true,
                        )
                        val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap on sim2") { it["InventoryAPIv3"] != null }
                        sim2.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                        sim2.inject(
                            Outgoing(
                                Msg.ObjectUpdate,
                                encodeFullAttachmentUpdate(
                                    localId = detachedRootLocalId,
                                    fullId = UUID.randomUUID(),
                                    parentId = selfLocalId,
                                    stateByte = encodeAttachmentState(5),
                                    nameValue = "AttachItemID STRING RW SV $detachedItemId",
                                ),
                                true,
                            ),
                        )
                        sim2.inject(
                            Outgoing(
                                Msg.ObjectUpdate,
                                encodeFullAttachmentUpdate(
                                    localId = keptRootLocalId,
                                    fullId = UUID.randomUUID(),
                                    parentId = selfLocalId,
                                    stateByte = encodeAttachmentState(6),
                                    nameValue = "AttachItemID STRING RW SV $keptItemId",
                                ),
                                true,
                            ),
                        )
                        session.scene.awaitSceneValue(what = "sim2 attachments present") { scene ->
                            if (scene.get(detachedRootLocalId) != null && scene.get(keptRootLocalId) != null) Unit else null
                        }

                        val sentinelLocalId = 909L
                        sim2.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(detachedRootLocalId).toByteArray(), true))
                        sim2.inject(
                            Outgoing(
                                Msg.ObjectUpdate,
                                encodeFullObjectUpdate(
                                    localId = sentinelLocalId,
                                    fullId = UUID.randomUUID(),
                                    parentId = 0L,
                                    stateByte = 0,
                                    nameValue = "",
                                    pcode = PCode.PRIM,
                                ),
                                true,
                            ),
                        )
                        session.scene.awaitSceneValue(what = "detached root removed on sim2") {
                            if (it.get(detachedRootLocalId) == null && it.get(sentinelLocalId) != null) Unit else null
                        }

                        // Simulate a second teleport starting just as sim2's transition finalizes, blocking COF mutation.
                        session.teleportProtocolStage = TeleportProtocolStage.AWAITING_TELEPORT_START
                        sim2.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 2, attachments = listOf(keptItemId to 6)))
                        val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "sim2 transition finalized") { !it }
                        val _ = session.wornAttachmentIds.awaitState(what = "detached item pruned on sim2") {
                            detachedItemId !in it && keptItemId in it
                        }

                        // Deferred transition detach must prune worn state without queueing or deleting COF links.
                        assertTrue("COF deletion must not run on transition finalization", deletedCofItemIds.isEmpty())
                        assertFalse("Deferred transition detach must not enqueue COF deletion", session.attachmentStateReconciler.hasPendingDeferredCofRemovals())

                        // Back-to-back teleport to sim3 settles without deleting either COF link.
                        session.enterSimulator(
                            ip = "127.0.0.1",
                            port = sim3.socket.localPort,
                            seedCapability = "https://sim.test/seed",
                            startCapabilities = true,
                        )
                        session.teleportProtocolStage = TeleportProtocolStage.IDLE
                        val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap on sim3") { it["InventoryAPIv3"] != null }
                        assertFalse(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())

                        sim3.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                        sim3.inject(
                            Outgoing(
                                Msg.ObjectUpdate,
                                encodeFullAttachmentUpdate(
                                    localId = keptRootLocalId,
                                    fullId = UUID.randomUUID(),
                                    parentId = selfLocalId,
                                    stateByte = encodeAttachmentState(6),
                                    nameValue = "AttachItemID STRING RW SV $keptItemId",
                                ),
                                true,
                            ),
                        )
                        session.scene.awaitSceneValue(what = "sim3 kept attachment present") { scene ->
                            if (scene.get(keptRootLocalId) != null) Unit else null
                        }
                        sim3.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 3, attachments = listOf(keptItemId to 6)))
                        val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "sim3 transition finalized") { !it }

                        session.appearanceBakeCoordinator.runCofMutationAndSync(triggerSync = false) {}
                        assertTrue("Neither COF link may be deleted across region transitions: $deletedCofItemIds", deletedCofItemIds.isEmpty())
                        assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == detachedCofLinkId })
                        assertTrue(session.inventory.value.items[cofId].orEmpty().any { it.id == keptCofLinkId })
                        assertFalse(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())
                    } finally {
                        session.logout()
                        scope.cancel()
                    }
                }
            }
        }
    }

    @Test
    fun `re-attaching a queued deferred COF removal item before flush cancels its COF link deletion`() = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val reattachedItemId = UUID.randomUUID()
        val reattachedCofLinkId = UUID.randomUUID()
        val agentId = UUID.randomUUID()
        val selfLocalId = 100L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = request("POST", url, body, contentType, headers, timeoutMs, maxResponseBytes)

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                url == "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    deletedCofItemIds += UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim1 ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLogin(sim1, rootId, cofId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                val item = InventoryItem(reattachedItemId, rootId, "Reattached Item", 6, 6, "", UUID.randomUUID())
                val cofLink = InventoryItem(reattachedCofLinkId, cofId, "Reattached Item", ViewerSession.AT_LINK, 6, "", reattachedItemId)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to listOf(item),
                        cofId to listOf(cofLink),
                    ),
                    loaded = setOf(rootId, cofId),
                )
                sim1.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim1.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }

                // Block COF mutation via RECONNECTING state: applying a finalized transition outcome with
                // deferredCofRemovalCandidates must NOT enqueue COF deletion.
                val currentEpoch = session.attachmentStateReconciler.currentTransitionEpoch()
                session._state.value = ConnectionState.RECONNECTING
                session.applyTransitionReconcileOutcome(
                    AttachmentStateReconciler.TransitionReconcileResult(
                        completed = true,
                        prunedItemIds = setOf(reattachedItemId),
                        deferredCofRemovalCandidates = setOf(reattachedItemId),
                        completedEpoch = currentEpoch,
                    ),
                )
                assertFalse(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())
                assertTrue(deletedCofItemIds.isEmpty())

                // Explicitly queueing a deferred COF removal while blocked and re-attaching before flush cancels it.
                session.flushDeferredCofRemovals(setOf(reattachedItemId))
                assertTrue(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())
                assertTrue(deletedCofItemIds.isEmpty())

                // Re-attach the item before the session returns to CONNECTED and flushes.
                session.attachmentStateReconciler.recordAttach(listOf(reattachedItemId), attachmentPt = 5)
                assertFalse(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())

                // Even if an alias were still queued, flushDeferredCofRemovals skips currently worn items.
                session.attachmentStateReconciler.enqueueDeferredCofRemovals(listOf(reattachedItemId))
                session._state.value = ConnectionState.CONNECTED
                session.flushDeferredCofRemovals()
                assertFalse(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())
                assertTrue("Re-attached item COF link must not be deleted", deletedCofItemIds.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `detachSceneObjectInternal before COF loads records no optimistic token and deletes COF link on early load and reconcile`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()
        val hudCofLinkId = UUID.randomUUID()
        val selfLocalId = 100L
        val hudLocalId = 201L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()
        val deleteSignal = TestSignal()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    val _ = deletedCofItemIds.add(itemId)
                    deleteSignal.signal()
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLoginWithoutCof(sim, rootId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                assertNull("COF must be absent before inventory loads", session.currentOutfitFolderId())

                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                val _ = session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = hudLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(AttachmentPoint.HUD_CENTER),
                            nameValue = "AttachItemID STRING RW DS $hudItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "HUD attached") { it.get(hudLocalId) }
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = listOf(hudItemId to AttachmentPoint.HUD_CENTER)))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }

                val detachResult = session.detachSceneObjectInternal(hudLocalId, "")
                assertTrue("detachSceneObjectInternal should succeed", detachResult.isSuccess)
                assertTrue(
                    "detachSceneObjectInternal without COF must enqueue deferred COF removal",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )
                assertFalse(
                    "detachSceneObjectInternal without COF must not record a false optimistic COF removal token",
                    session.attachmentStateReconciler.consumeOptimisticCofRemoval(hudItemId),
                )

                // COF loads within the 10-second dedup window while the scene object is still present.
                val cofLink = InventoryItem(hudCofLinkId, cofId, "HUD", ViewerSession.AT_LINK, 6, "", hudItemId)
                val _ = session.applyFetchedInventoryFolderBatches(
                    listOf(
                        ParsedFolderBatch(
                            folderUpdates = listOf(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)),
                            newItems = mapOf(cofId to listOf(cofLink)),
                            fetchedFolderVersions = mapOf(cofId to 1),
                        ),
                    ),
                )

                // Simulator KillObject arrives and reconcileAttachmentLifecycle removes the COF link.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(hudLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "HUD killed") { if (it.get(hudLocalId) == null) Unit else null }
                val _ = deleteSignal.awaitValue(what = "HUD COF link deleted after reconcile") {
                    hudCofLinkId.takeIf { it in deletedCofItemIds }
                }
                assertTrue("Expected HUD COF link deletion", hudCofLinkId in deletedCofItemIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `detachInventoryItemInternal before COF loads enqueues deferred removal and flushes when COF loads late`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val attachCofLinkId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachLocalId = 202L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()
        val deleteSignal = TestSignal()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    val _ = deletedCofItemIds.add(itemId)
                    deleteSignal.signal()
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLoginWithoutCof(sim, rootId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                assertNull("COF must be absent before inventory loads", session.currentOutfitFolderId())

                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                val _ = session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = attachLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW DS $attachItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "attachment present") { it.get(attachLocalId) }
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = listOf(attachItemId to 5)))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }

                val detachResult = session.detachInventoryItemInternal(attachItemId, "", syncCof = true)
                assertTrue("detachInventoryItemInternal should succeed", detachResult.isSuccess)
                assertTrue(
                    "detachInventoryItemInternal without COF must enqueue deferred COF removal",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )
                assertFalse(
                    "detachInventoryItemInternal without COF must not record a false optimistic COF removal token",
                    session.attachmentStateReconciler.consumeOptimisticCofRemoval(attachItemId),
                )

                // Simulator KillObject arrives while COF is still absent.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(attachLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "attachment killed") { if (it.get(attachLocalId) == null) Unit else null }
                assertTrue("No COF DELETE can occur before COF loads", deletedCofItemIds.isEmpty())
                assertTrue(
                    "Deferred COF removal must stay queued while COF is absent",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )

                // COF loads later via applyFetchedInventoryFolderBatches and flushes the deferred removal.
                val cofLink = InventoryItem(attachCofLinkId, cofId, "Bracelet", ViewerSession.AT_LINK, 6, "", attachItemId)
                val _ = session.applyFetchedInventoryFolderBatches(
                    listOf(
                        ParsedFolderBatch(
                            folderUpdates = listOf(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)),
                            newItems = mapOf(cofId to listOf(cofLink)),
                            fetchedFolderVersions = mapOf(cofId to 1),
                        ),
                    ),
                )
                val _ = deleteSignal.awaitValue(what = "deferred COF link deleted when COF loaded") {
                    attachCofLinkId.takeIf { it in deletedCofItemIds }
                }
                assertTrue("Expected deferred COF link deletion on late COF load", attachCofLinkId in deletedCofItemIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `simulator Detached event while COF is absent enqueues deferred removal and flushes on COF load`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val attachCofLinkId = UUID.randomUUID()
        val selfLocalId = 100L
        val attachLocalId = 203L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()
        val deleteSignal = TestSignal()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    val _ = deletedCofItemIds.add(itemId)
                    deleteSignal.signal()
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLoginWithoutCof(sim, rootId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                val _ = session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = attachLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW DS $attachItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "attachment present") { it.get(attachLocalId) }
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = listOf(attachItemId to 5)))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }

                // Simulator-initiated detach (no local detach call) while COF is still null.
                sim.inject(Outgoing(Msg.KillObject, WireWriter().u8(1).u32(attachLocalId).toByteArray(), true))
                session.scene.awaitSceneValue(what = "attachment killed") { if (it.get(attachLocalId) == null) Unit else null }
                val _ = session.wornAttachmentIds.awaitState(what = "attachment cleared from worn set") { attachItemId !in it }
                assertTrue(
                    "reconcileAttachmentLifecycle must enqueue deferred COF removal when cofId is null",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )

                val cofLink = InventoryItem(attachCofLinkId, cofId, "Script-Detached Item", ViewerSession.AT_LINK, 6, "", attachItemId)
                val _ = session.applyFetchedInventoryFolderBatches(
                    listOf(
                        ParsedFolderBatch(
                            folderUpdates = listOf(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)),
                            newItems = mapOf(cofId to listOf(cofLink)),
                            fetchedFolderVersions = mapOf(cofId to 1),
                        ),
                    ),
                )
                val _ = deleteSignal.awaitValue(what = "COF link deleted after COF load") {
                    attachCofLinkId.takeIf { it in deletedCofItemIds }
                }
                assertTrue("Expected COF link deletion after simulator detach + late COF load", attachCofLinkId in deletedCofItemIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `detach before COF loads then reattach before COF loads preserves COF link when COF loads`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val attachCofLinkId = UUID.randomUUID()
        val selfLocalId = 100L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val _ = deletedCofItemIds.add(UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?')))
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLoginWithoutCof(sim, rootId))
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                val _ = session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }

                val detachResult = session.detachInventoryItemInternal(attachItemId, "", syncCof = true)
                assertTrue(detachResult.isSuccess)
                assertTrue(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())

                // Re-attach the same item before COF finishes loading.
                session.attachmentStateReconciler.recordAttach(listOf(attachItemId), attachmentPt = 5)
                assertFalse(
                    "recordAttach must clear pending deferred removal for re-attached item",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )

                // Even if an alias remained queued, COF load flush must skip the currently worn item.
                session.attachmentStateReconciler.enqueueDeferredCofRemovals(listOf(attachItemId))
                val cofLink = InventoryItem(attachCofLinkId, cofId, "Reattached Hat", ViewerSession.AT_LINK, 6, "", attachItemId)
                val _ = session.applyFetchedInventoryFolderBatches(
                    listOf(
                        ParsedFolderBatch(
                            folderUpdates = listOf(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)),
                            newItems = mapOf(cofId to listOf(cofLink)),
                            fetchedFolderVersions = mapOf(cofId to 1),
                        ),
                    ),
                )
                assertFalse(session.attachmentStateReconciler.hasPendingDeferredCofRemovals())
                assertTrue("COF link must remain intact for re-attached item", deletedCofItemIds.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `temporary attachment detach before COF loads never records optimistic or deferred COF removal`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val tempItemId = UUID.randomUUID()
        val normalItemId = UUID.randomUUID()
        val selfLocalId = 100L
        val tempLocalId = 204L
        val normalLocalId = 205L

        TestSim(agentId).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(noopHttp(), scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(buildLoginWithoutCof(sim, rootId))
                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                val _ = session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = tempLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW DS $tempItemId",
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "temp attachment present") { it.get(tempLocalId) }

                val tempDetach = session.detachSceneObjectInternal(tempLocalId, "")
                assertTrue(tempDetach.isSuccess)
                assertFalse(
                    "Temporary attachment detach must never enqueue deferred COF removal",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )
                assertFalse(
                    "Temporary attachment detach must never record optimistic COF removal",
                    session.attachmentStateReconciler.consumeOptimisticCofRemoval(tempItemId),
                )

                // Batch detach with both a normal attachment and a temporary attachment must only enqueue the normal one.
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = tempLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(5),
                            nameValue = "AttachItemID STRING RW DS $tempItemId",
                            updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                        ),
                        true,
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullAttachmentUpdate(
                            localId = normalLocalId,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            stateByte = encodeAttachmentState(6),
                            nameValue = "AttachItemID STRING RW DS $normalItemId",
                        ),
                        true,
                    ),
                )
                val _ = session.scene.awaitSceneValue(what = "normal attachment present") { it.get(normalLocalId) }
                val batchResult = session.detachAttachmentsBatchResult(includeBody = true, includeHuds = true)
                assertTrue(batchResult.isSuccess)
                assertFalse(session.attachmentStateReconciler.consumeOptimisticCofRemoval(normalItemId))
                assertFalse(session.attachmentStateReconciler.consumeOptimisticCofRemoval(tempItemId))
                val queued = session.attachmentStateReconciler.drainDeferredCofRemovals()
                assertTrue("Batch detach without COF must queue non-temporary item", normalItemId in queued)
                assertFalse("Batch detach without COF must not queue temporary item", tempItemId in queued)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `rlva shared-folder detach before COF loads guards optimistic token and flushes deferred removal on COF load`() = runBlocking {
        val agentId = UUID.randomUUID()
        val rootId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val attachItemId = UUID.randomUUID()
        val attachCofLinkId = UUID.randomUUID()
        val selfLocalId = 100L
        val deletedCofItemIds = CopyOnWriteArrayList<UUID>()
        val deleteSignal = TestSignal()

        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("InventoryAPIv3" to "https://sim.test/ais")).toByteArray(Charsets.UTF_8),
                )

                else -> HttpResponse(404, ByteArray(0))
            }

            override suspend fun request(
                method: String,
                url: String,
                body: ByteArray?,
                contentType: String?,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when {
                method == "DELETE" && url.startsWith("https://sim.test/ais/item/") -> {
                    val itemId = UUID.fromString(url.substringAfter("/ais/item/").substringBefore('?'))
                    val _ = deletedCofItemIds.add(itemId)
                    deleteSignal.signal()
                    HttpResponse(200, ByteArray(0))
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }

        TestSim(agentId).use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
            val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            try {
                session.connect(
                    buildLoginWithoutCof(
                        sim = sim,
                        rootId = rootId,
                        extraFolders = listOf(
                            InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                            InventoryFolder(outfitFolderId, rlvRootId, "Collar", -1, 1),
                        ),
                    ),
                )
                val _ = session.capabilities.awaitState(what = "InventoryAPIv3 cap") { it["InventoryAPIv3"] != null }
                assertNull("COF must be absent before inventory loads", session.currentOutfitFolderId())

                val rlvAttachment = InventoryItem(attachItemId, outfitFolderId, "Collar Attachment", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(
                        rootId to emptyList(),
                        rlvRootId to emptyList(),
                        outfitFolderId to listOf(rlvAttachment),
                    ),
                    loaded = setOf(rootId, rlvRootId, outfitFolderId),
                )
                sim.inject(Outgoing(Msg.ObjectUpdate, encodeFullAvatarUpdate(localId = selfLocalId, fullId = agentId), true))
                val _ = session.scene.awaitSceneValue(what = "self avatar present") { it.get(selfLocalId) }
                sim.inject(encodeAvatarAppearance(avatarId = agentId, cofVersion = 1, attachments = emptyList()))
                val _ = session.attachmentStateReconciler.regionTransitionActive.awaitState(what = "initial transition finalized") { !it }

                session.dispatchRlvaSharedDetachLocked(RlvaEffect.DetachSharedFolder(subPath = "Collar", recursive = false))
                assertTrue(
                    "RLVa shared-folder detach without COF must enqueue deferred COF removal",
                    session.attachmentStateReconciler.hasPendingDeferredCofRemovals(),
                )
                assertFalse(
                    "RLVa shared-folder detach without COF must not record a false optimistic COF removal token",
                    session.attachmentStateReconciler.consumeOptimisticCofRemoval(attachItemId),
                )

                val cofLink = InventoryItem(attachCofLinkId, cofId, "Collar Attachment", ViewerSession.AT_LINK, 6, "", attachItemId)
                val _ = session.applyFetchedInventoryFolderBatches(
                    listOf(
                        ParsedFolderBatch(
                            folderUpdates = listOf(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1)),
                            newItems = mapOf(cofId to listOf(cofLink)),
                            fetchedFolderVersions = mapOf(cofId to 1),
                        ),
                    ),
                )
                val _ = deleteSignal.awaitValue(what = "RLVa deferred COF link deleted on COF load") {
                    attachCofLinkId.takeIf { it in deletedCofItemIds }
                }
                assertTrue("Expected RLVa shared-folder deferred COF link deletion", attachCofLinkId in deletedCofItemIds)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    // ---- Test helpers ------------------------------------------------------------------------------

    private class TestSim(val agent: UUID) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val activitySignal = TestSignal()

        @Volatile var running = true
        private var seq = 0

        @Volatile private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(8192)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64((1000L * 256L shl 32) or (1000L * 256L))
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.AgentWearablesRequest -> {
                        val r = WireReader(p.body)
                        val reqAgent = r.uuid()
                        val reqSession = r.uuid()
                        send(
                            Outgoing(
                                Msg.AgentWearablesUpdate,
                                WireWriter().uuid(reqAgent).uuid(reqSession).u32(1L).u8(0).toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.LinkInventoryItem -> {
                        val r = WireReader(p.body)
                        r.uuid()
                        r.uuid()
                        val callbackId = r.u32()
                        val folderId = r.uuid()
                        val transactionId = r.uuid()
                        val oldItemId = r.uuid()
                        val assetType = r.u8()
                        val invType = r.u8()
                        val name = r.str1()
                        val description = r.str1()
                        val linkId = UUID.randomUUID()
                        send(
                            Outgoing(
                                Msg.UpdateCreateInventoryItem,
                                WireWriter()
                                    .uuid(agent)
                                    .bool(true)
                                    .uuid(transactionId)
                                    .u8(1)
                                    .uuid(linkId)
                                    .uuid(folderId)
                                    .u32(callbackId)
                                    .uuid(agent)
                                    .uuid(agent)
                                    .uuid(Messages.NULL_UUID)
                                    .u32(0x7FFFFFFFL)
                                    .u32(0x7FFFFFFFL)
                                    .u32(0L)
                                    .u32(0L)
                                    .u32(0x7FFFFFFFL)
                                    .bool(false)
                                    .uuid(oldItemId)
                                    .u8(assetType and 0xFF)
                                    .u8(invType and 0xFF)
                                    .u32(0L)
                                    .u8(0)
                                    .s32(0)
                                    .str1(name)
                                    .str1(description)
                                    .s32(0)
                                    .u32(0L)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }
                }
                activitySignal.signal()
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun inject(m: Outgoing) = send(m)

        private fun send(m: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (m.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) PacketCodec.encodeZeroCoded(s, flags, m.id, m.body) else PacketCodec.encode(s, flags, m.id, m.body)
            socket.send(DatagramPacket(bytes, bytes.size, c))
        }

        override fun close() {
            running = false
            socket.close()
        }
    }

    private fun noopHttp(): Http = object : Http {
        override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int) = HttpResponse(404, ByteArray(0))
        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
    }

    private fun buildLogin(
        sim: TestSim,
        rootId: UUID,
        cofId: UUID,
        extraFolders: List<InventoryFolder> = emptyList(),
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Ava",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
            InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1),
        ) + extraFolders,
    )

    private fun buildLoginWithoutCof(
        sim: TestSim,
        rootId: UUID,
        extraFolders: List<InventoryFolder> = emptyList(),
    ): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://sim.test/seed",
        firstName = "Ava",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = rootId.toString(),
        mfaHash = null,
        raw = emptyMap(),
        inventorySkeleton = listOf(
            InventoryFolder(rootId, null, "My Inventory", 8, 1),
        ) + extraFolders,
    )

    private fun setInventory(
        session: ViewerSession,
        items: Map<UUID, List<InventoryItem>>,
        loaded: Set<UUID>,
    ) {
        val current = session.inventory.value
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val flow = field.get(session) as kotlinx.coroutines.flow.MutableStateFlow<InventoryState>
        flow.value = current.copy(items = items, loaded = loaded)
    }

    private fun encodeAttachmentState(pointId: Int): Int {
        val p = pointId and 0x7F
        return ((p and 0x0F) shl 4) or ((p and 0xF0) shr 4)
    }

    private fun encodeFullAvatarUpdate(localId: Long, fullId: UUID): ByteArray = encodeFullObjectUpdate(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        stateByte = 0,
        nameValue = "",
        pcode = PCode.AVATAR,
    )

    private fun encodeFullAttachmentUpdate(
        localId: Long,
        fullId: UUID,
        parentId: Long,
        stateByte: Int,
        nameValue: String,
        updateFlags: Long = 0L,
    ): ByteArray = encodeFullObjectUpdate(
        localId = localId,
        fullId = fullId,
        parentId = parentId,
        stateByte = stateByte,
        nameValue = nameValue,
        pcode = PCode.PRIM,
        updateFlags = updateFlags,
    )

    private fun encodeFullObjectUpdate(
        localId: Long,
        fullId: UUID,
        parentId: Long,
        stateByte: Int,
        nameValue: String,
        pcode: Int,
        updateFlags: Long = 0L,
    ): ByteArray = WireWriter()
        .u64(0L).u16(0) // RegionHandle, TimeDilation
        .u8(1) // 1 ObjectData block
        .u32(localId).u8(stateByte)
        .uuid(fullId).u32(0L) // FullID, CRC
        .u8(pcode).u8(3).u8(0) // PCode, Material, ClickAction
        .vec3(0.5f, 0.5f, 0.5f) // Scale
        .bin1(ByteArray(0)) // ObjectData (motion)
        .u32(parentId)
        .u32(updateFlags) // UpdateFlags
        .u8(0x10).u8(1) // PathCurve, ProfileCurve
        .u16(0).u16(0) // PathBegin, PathEnd
        .u8(100).u8(100) // PathScaleX/Y
        .u8(0).u8(0) // PathShearX/Y
        .u8(0).u8(0).u8(0) // Twist, TwistBegin, RadiusOffset
        .u8(0).u8(0) // TaperX/Y
        .u8(0).u8(0) // Revolutions, Skew
        .u16(0).u16(0).u16(0) // ProfileBegin, ProfileEnd, Hollow
        .bin2(ByteArray(0)).bin1(ByteArray(0)) // TextureEntry, TextureAnim
        .str2(nameValue).bin2(ByteArray(0)) // NameValue, Data
        .str1("").bytes(ByteArray(4)).str1("") // Text, TextColor, MediaURL
        .bin1(ByteArray(0)) // PSBlock
        .bin1(ByteArray(0)) // ExtraParams
        .uuid(Messages.NULL_UUID).uuid(Messages.NULL_UUID).f32(0f).u8(0).f32(0f) // Sound
        .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f) // Joint
        .toByteArray()

    private fun encodeAvatarAppearance(
        avatarId: UUID,
        cofVersion: Int,
        attachments: List<Pair<UUID, Int>>,
    ): Outgoing {
        val w = WireWriter()
            .uuid(avatarId)
            .bool(false)
            .bin2(ByteArray(0)) // TextureEntry
            .u8(0) // VisualParam count
            .u8(1) // AppearanceData count
            .u8(1) // AppearanceVersion
            .s32(cofVersion)
            .u32(0L) // Flags
            .u8(1) // AppearanceHover count
            .vec3(0f, 0f, 0f)
            .u8(attachments.size)
        for ((id, pt) in attachments) {
            w.uuid(id).u8(pt)
        }
        return Outgoing(Msg.AvatarAppearance, w.toByteArray(), true)
    }

    private fun applyRlvaCommand(
        session: ViewerSession,
        objectId: UUID,
        objectName: String,
        command: String,
    ) {
        val _ = session.rlva.processCommand(objectId, objectName, command)
        // Publish updated restrictions to session.rlvaRestrictions so StateFlow equality
        // conflation cannot suppress subsequent release updates awaited by tests.
        session.setRlvaEnabled(true)
    }

    private fun encodeOwnerSay(
        sourceId: UUID,
        ownerId: UUID,
        fromName: String,
        message: String,
    ): Outgoing = Outgoing(
        Msg.ChatFromSimulator,
        WireWriter()
            .str1(fromName)
            .uuid(sourceId)
            .uuid(ownerId)
            .u8(2) // CHAT_SOURCE_OBJECT
            .u8(8) // CHAT_TYPE_OWNER
            .u8(1) // AUDIBLE_FULLY
            .vec3(128f, 128f, 25f)
            .str2(message)
            .toByteArray(),
        true,
    )
}
