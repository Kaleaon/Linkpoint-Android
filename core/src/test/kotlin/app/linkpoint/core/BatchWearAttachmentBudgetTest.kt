package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.AttachmentSlotOccupancy
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OccupiedAttachmentEntry
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

class BatchWearAttachmentBudgetTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `budgeter admits under-cap and exact-cap items and truncates overflow deterministically`() {
        val wornIds = (1..34).map { UUID.randomUUID() }
        val occupancy = syntheticOccupancy(knownByPoint = wornIds.mapIndexed { idx, id -> (idx + 1) to listOf(id) }.toMap())
        val incoming = (1..10).map { UUID.randomUUID() }

        val underCap = BatchAttachmentBudgeter.budget(
            candidates = incoming.take(2),
            occupancy = occupancy,
            canonicalIdOf = { it },
        )
        assertEquals(incoming.take(2), underCap.admitted)
        assertTrue(underCap.skipped.isEmpty())
        assertFalse(underCap.limitExceeded)
        assertEquals(36, underCap.projectedWornCount)

        val exactCap = BatchAttachmentBudgeter.budget(
            candidates = incoming.take(4),
            occupancy = occupancy,
            canonicalIdOf = { it },
        )
        assertEquals(incoming.take(4), exactCap.admitted)
        assertTrue(exactCap.skipped.isEmpty())
        assertFalse(exactCap.limitExceeded)
        assertEquals(38, exactCap.projectedWornCount)

        val overflow = BatchAttachmentBudgeter.budget(
            candidates = incoming,
            occupancy = occupancy,
            canonicalIdOf = { it },
        )
        assertEquals(incoming.take(4), overflow.admitted)
        assertEquals(incoming.drop(4), overflow.skipped)
        assertTrue(overflow.limitExceeded)
        assertEquals(6, overflow.skippedCount)
        assertEquals(38, overflow.projectedWornCount)
    }

    @Test
    fun `budgeter treats already-worn items and batch duplicates as zero-slot cost at 38 cap`() {
        val wornIds = (1..38).map { UUID.randomUUID() }
        val occupancy = syntheticOccupancy(knownByPoint = wornIds.mapIndexed { idx, id -> (idx + 1) to listOf(id) }.toMap())
        val newItem = UUID.randomUUID()

        val result = BatchAttachmentBudgeter.budget(
            candidates = listOf(wornIds[0], wornIds[5], wornIds[0], newItem),
            occupancy = occupancy,
            canonicalIdOf = { it },
        )
        assertEquals(listOf(wornIds[0], wornIds[5], wornIds[0]), result.admitted)
        assertEquals(listOf(newItem), result.skipped)
        assertTrue(result.limitExceeded)
        assertEquals(38, result.projectedWornCount)

        val occupancy37 = syntheticOccupancy(knownByPoint = wornIds.take(37).mapIndexed { idx, id -> (idx + 1) to listOf(id) }.toMap())
        val dupResult = BatchAttachmentBudgeter.budget(
            candidates = listOf(newItem, newItem),
            occupancy = occupancy37,
            canonicalIdOf = { it },
        )
        assertEquals(listOf(newItem, newItem), dupResult.admitted)
        assertTrue(dupResult.skipped.isEmpty())
        assertFalse(dupResult.limitExceeded)
        assertEquals(38, dupResult.projectedWornCount)
    }

    @Test
    fun `budgeter accounts for known-point replacement displacement and stacks subsequent items on same point`() {
        val rhOld1 = UUID.randomUUID()
        val rhOld2 = UUID.randomUUID()
        val otherWorn = (1..36).map { UUID.randomUUID() }
        val byPoint = LinkedHashMap<Int, List<UUID>>().apply {
            put(6, listOf(rhOld1, rhOld2))
            otherWorn.forEachIndexed { idx, id ->
                val pt = if (idx + 1 >= 6) idx + 2 else idx + 1
                put(pt, listOf(id))
            }
        }
        val occupancy = syntheticOccupancy(knownByPoint = byPoint)
        assertEquals(38, occupancy.totalWorn)

        data class Cand(val id: UUID, val pt: Int?)
        val rhNew1 = Cand(UUID.randomUUID(), 6)
        val rhNew2 = Cand(UUID.randomUUID(), 6)
        val unk1 = Cand(UUID.randomUUID(), null)
        val unk2 = Cand(UUID.randomUUID(), null)

        // rhNew1 replaces rhOld1 + rhOld2 (38 - 2 + 1 = 37).
        // rhNew2 stacks on already-cleared pt 6 (37 + 1 = 38).
        // unk1 and unk2 overflow and are skipped.
        val result = BatchAttachmentBudgeter.budget(
            candidates = listOf(rhNew1, rhNew2, unk1, unk2),
            occupancy = occupancy,
            canonicalIdOf = { it.id },
            replacePointOf = { it.pt },
        )
        assertEquals(listOf(rhNew1, rhNew2), result.admitted)
        assertEquals(listOf(unk1, unk2), result.skipped)
        assertEquals(38, result.projectedWornCount)
    }

    @Test
    fun `budgeter counts temporary attachments toward 38 cap and accounts for temporary Replace displacement`() {
        val permanentIds = (1..36).map { UUID.randomUUID() }
        val temp1 = OccupiedAttachmentEntry(
            itemId = UUID.randomUUID(),
            name = "Temp Prop 1",
            localId = 501L,
            isTemporary = true,
        )
        val temp2 = OccupiedAttachmentEntry(
            itemId = UUID.randomUUID(),
            name = "Temp Prop 2",
            localId = 502L,
            isTemporary = true,
        )
        val slots = AttachmentPoint.ALL.map { pt ->
            val items = when {
                pt.id == 6 -> listOf(temp1, temp2)
                pt.id in 1..5 -> listOf(OccupiedAttachmentEntry(permanentIds[pt.id - 1], "Item #${pt.id}"))
                pt.id in 7..37 -> listOf(OccupiedAttachmentEntry(permanentIds[pt.id - 2], "Item #${pt.id - 1}"))
                else -> emptyList()
            }
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = AttachmentPoints.nameOf(pt.id),
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = items,
            )
        }
        val occupancy = AttachmentOccupancySnapshot(
            totalWorn = 38,
            slots = slots,
            unknownPointItems = emptyList(),
        )

        data class Cand(val id: UUID, val pt: Int?)
        val blockedAdd = Cand(UUID.randomUUID(), null)
        val blockedResult = BatchAttachmentBudgeter.budget(
            candidates = listOf(blockedAdd),
            occupancy = occupancy,
            canonicalIdOf = { it.id },
            replacePointOf = { it.pt },
        )
        assertTrue(blockedResult.admitted.isEmpty())
        assertEquals(listOf(blockedAdd), blockedResult.skipped)
        assertTrue(blockedResult.limitExceeded)
        assertEquals(38, blockedResult.projectedWornCount)

        // Replacing point 6 displaces both temporary items (38 - 2 + 1 = 37), leaving room for 1 more item.
        val replaceTemp = Cand(UUID.randomUUID(), 6)
        val fitsAfterReplace = Cand(UUID.randomUUID(), null)
        val overflowAfterReplace = Cand(UUID.randomUUID(), null)
        val replaceResult = BatchAttachmentBudgeter.budget(
            candidates = listOf(replaceTemp, fitsAfterReplace, overflowAfterReplace),
            occupancy = occupancy,
            canonicalIdOf = { it.id },
            replacePointOf = { it.pt },
        )
        assertEquals(listOf(replaceTemp, fitsAfterReplace), replaceResult.admitted)
        assertEquals(listOf(overflowAfterReplace), replaceResult.skipped)
        assertEquals(38, replaceResult.projectedWornCount)
    }

    @Test
    fun `full outfit additive wear enforces 38 cap with partial-fit truncation, single notice, and aligned COF links`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val wornItems = (1..34).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }
        val incomingShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = outfitFolderId,
            name = "Outfit Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            flags = WearableType.SHIRT.code,
            assetId = UUID.randomUUID(),
        )
        val incomingAttachments = (1..10).map { idx ->
            InventoryItem(UUID.randomUUID(), outfitFolderId, "Outfit Attach #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId, outfitFolderId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to wornItems,
                        cofId to emptyList(),
                        outfitFolderId to (listOf(incomingShirt) + incomingAttachments),
                    ),
                    loaded = setOf(rootId, cofId, outfitsId, outfitFolderId),
                )

                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }
                assertEquals(34, session.attachmentOccupancySnapshot().totalWorn)
                sim.clearRecorded()
                notices.clear()

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = false)
                assertTrue("Expected Success with partial fit, got $result", result is OutfitActionResult.Success)
                assertEquals(5, (result as OutfitActionResult.Success).itemCount) // 1 wearable + 4 attachments

                val expectedAdmittedIds = incomingAttachments.take(4).map { it.id }
                val expectedSkippedIds = incomingAttachments.drop(4).map { it.id }.toSet()

                assertEquals(expectedAdmittedIds, sim.allRezzedAttachmentIds())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                val linkedIds = sim.linkedInventoryTargetIds()
                assertTrue("Wearable should be linked in COF", incomingShirt.id in linkedIds)
                for (id in expectedAdmittedIds) {
                    assertTrue("Admitted attachment $id should be linked in COF", id in linkedIds)
                }
                for (id in expectedSkippedIds) {
                    assertFalse("Skipped attachment $id must not be linked in COF", id in linkedIds)
                }

                val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals("Expected exactly one AttachmentLimitReached notice", 1, capNotices.size)
                val reason = capNotices.single().typedReason as SessionNoticeReason.AttachmentLimitReached
                assertEquals(38, reason.currentCount)
                assertEquals(38, reason.maxCount)
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `replace outfit swap from 30 live scene attachments to 30 incoming attachments succeeds before KillObject`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val incomingOutfitId = UUID.randomUUID()
        val outgoingPermanent = (1..28).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Outgoing #$idx", 6, 6, "", UUID.randomUUID())
        }
        val incomingAttachments = (1..30).map { idx ->
            InventoryItem(UUID.randomUUID(), incomingOutfitId, "Incoming #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId, incomingOutfitId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to outgoingPermanent,
                        cofId to emptyList(),
                        incomingOutfitId to incomingAttachments,
                    ),
                    loaded = setOf(rootId, cofId, outfitsId, incomingOutfitId),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                for ((idx, item) in outgoingPermanent.withIndex()) {
                    val pointId = idx + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 500L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pointId,
                            attachItemId = item.id,
                        ),
                    )
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = pointId, add = true).isSuccess)
                }
                // Add 2 live temporary attachments (one with null attachItemId, one with null fullId+attachItemId) -> 30 total.
                session.scene.putForTest(
                    SimObject(
                        localId = 601L,
                        fullId = UUID.randomUUID(),
                        parentId = selfLocalId,
                        attachmentPoint = 29,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = 602L,
                        fullId = null,
                        parentId = selfLocalId,
                        attachmentPoint = 30,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                assertEquals(30, session.attachmentOccupancySnapshot().totalWorn)
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= outgoingPermanent.size &&
                        sim.linkedInventoryTargetIds().size >= outgoingPermanent.size
                }
                sim.clearRecorded()
                notices.clear()

                // Replace Outfit while all 30 outgoing SimObjects remain in SceneStore (no KillObject yet).
                val result = session.wearOutfitFolderResult(incomingOutfitId, replace = true)
                assertTrue("Expected full Replace Outfit success, got $result", result is OutfitActionResult.Success)
                assertEquals(30, (result as OutfitActionResult.Success).itemCount)
                sim.awaitCondition("incoming attach packets received") {
                    sim.allRezzedAttachmentIds().size >= incomingAttachments.size
                }
                assertEquals(incomingAttachments.map { it.id }, sim.allRezzedAttachmentIds())
                assertEquals(30, session.attachmentOccupancySnapshot().totalWorn)
                val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertTrue("Expected zero AttachmentLimitReached notices, got $capNotices", capNotices.isEmpty())
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `try-on revert near 38 cap detaches try-on items and restores all baseline attachments before KillObject`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val baselineItems = (1..35).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Baseline #$idx", 6, 6, "", UUID.randomUUID())
        }
        val tryOnItems = (1..8).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "TryOn #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to (baselineItems + tryOnItems),
                        cofId to emptyList(),
                    ),
                    loaded = setOf(rootId, cofId, outfitsId),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                for ((idx, item) in baselineItems.withIndex()) {
                    val pointId = idx + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 700L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pointId,
                            attachItemId = item.id,
                        ),
                    )
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = pointId, add = true).isSuccess)
                }
                sim.awaitCondition("baseline attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= baselineItems.size &&
                        sim.linkedInventoryTargetIds().size >= baselineItems.size
                }
                val _ = withTimeout(5_000L) {
                    session.inventory.first { it.items[cofId].orEmpty().size >= baselineItems.size }
                }
                val snapshot = session.captureTryOnSnapshot()
                assertEquals(35, snapshot.attachmentsByItemId.size)

                // Simulate try-on session: detach 5 baseline items (points 31..35) and attach 8 try-on items -> 38/38 live in SceneStore.
                for (idx in 30 until 35) {
                    val _ = session.detachInventoryItemInternal(baselineItems[idx].id, attachmentPointName = "", syncCof = false)
                    // Simulate simulator KillObject for the 5 displaced baseline items so they must be restored.
                    session.scene.putForTest(
                        SimObject(
                            localId = 700L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = 0L,
                            attachmentPoint = 0,
                            attachItemId = null,
                        ),
                    )
                }
                // Keep COF aligned with the 30 remaining baseline items so collectCurrentAttachments sees the 5 displaced items as unworn.
                setInventory(
                    session,
                    items = mapOf(
                        rootId to (baselineItems + tryOnItems),
                        cofId to emptyList(),
                    ),
                    loaded = setOf(rootId, cofId, outfitsId),
                )
                for ((idx, item) in tryOnItems.withIndex()) {
                    val pointId = 31 + idx
                    session.scene.putForTest(
                        SimObject(
                            localId = 800L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pointId,
                            attachItemId = item.id,
                        ),
                    )
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = pointId, add = true).isSuccess)
                }
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                sim.awaitCondition("try-on attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= baselineItems.size + tryOnItems.size &&
                        sim.linkedInventoryTargetIds().size >= baselineItems.size + tryOnItems.size
                }
                sim.clearRecorded()
                notices.clear()

                // Revert try-on session before KillObject arrives for the 8 detached try-on items.
                // Pre-detach (38) + 5 baseline restores = 43 > 38, but post-detach (30) + 5 = 35 <= 38.
                val revertResult = session.revertToTryOnSnapshotResultImpl(snapshot)
                assertTrue("Expected Try-On Revert full success, got $revertResult", revertResult.isFullRevert)
                assertTrue("Expected no skipped attachments, got ${revertResult.skippedAttachmentIds}", revertResult.skippedAttachmentIds.isEmpty())
                assertEquals(8, revertResult.detachedAttachmentCount)
                assertEquals(5, revertResult.restoredAttachmentCount)
                assertEquals(35, session.attachmentOccupancySnapshot().totalWorn)
                val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertTrue("Expected zero AttachmentLimitReached notices on revert, got $capNotices", capNotices.isEmpty())
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `full outfit additive wear at 38 cap returns AttachmentLimitReached and skips packets when zero items apply`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val wornItems = (1..38).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }
        val extraAttachments = (1..3).map { idx ->
            InventoryItem(UUID.randomUUID(), outfitFolderId, "Extra #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId, outfitFolderId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(rootId to wornItems, cofId to emptyList(), outfitFolderId to extraAttachments),
                    loaded = setOf(rootId, cofId, outfitsId, outfitFolderId),
                )

                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }
                sim.clearRecorded()
                notices.clear()

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = false)
                assertTrue("Expected AttachmentLimitReached, got $result", result is OutfitActionResult.AttachmentLimitReached)
                val limit = result as OutfitActionResult.AttachmentLimitReached
                assertEquals(38, limit.currentCount)
                assertEquals(38, limit.maxCount)
                assertTrue(limit.noticeAlreadyEmitted)
                assertTrue("Must not send rez packets when zero attachments fit", sim.allRezzedAttachmentIds().isEmpty())
                assertTrue("Must not link skipped attachments into COF", sim.linkedInventoryTargetIds().isEmpty())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals(1, capNotices.size)
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `full outfit additive wear at 38 cap allows already-worn incoming attachments without consuming slots`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val wornItems = (1..38).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }
        val linkToWorn1 = InventoryItem(UUID.randomUUID(), outfitFolderId, "Link Worn #1", ViewerSession.AT_LINK, 6, "", wornItems[0].id)
        val linkToWorn2 = InventoryItem(UUID.randomUUID(), outfitFolderId, "Link Worn #2", ViewerSession.AT_LINK, 6, "", wornItems[1].id)

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId, outfitFolderId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(rootId to wornItems, cofId to emptyList(), outfitFolderId to listOf(linkToWorn1, linkToWorn2)),
                    loaded = setOf(rootId, cofId, outfitsId, outfitFolderId),
                )

                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }
                sim.clearRecorded()
                notices.clear()

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = false)
                assertTrue("Already-worn incoming attachments must succeed at 38/38, got $result", result is OutfitActionResult.Success)
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertTrue("Must not emit AttachmentLimitReached for already-worn items", capNotices.isEmpty())
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `full outfit replace wear counts RLVa-locked surviving attachments toward 38 cap`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val wornItems = (1..38).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Old #$idx", 6, 6, "", UUID.randomUUID())
        }
        val newOutfitAttachments = (1..36).map { idx ->
            InventoryItem(UUID.randomUUID(), outfitFolderId, "New #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId, outfitFolderId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(rootId to wornItems, cofId to emptyList(), outfitFolderId to newOutfitAttachments),
                    loaded = setOf(rootId, cofId, outfitsId, outfitFolderId),
                )

                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }

                // Lock points 1..5 via RLVa so 5 worn attachments survive replace-mode detach.
                session.rlva.enabled = true
                val lockObjId = UUID.randomUUID()
                val lockCmds = (1..5).joinToString(",") { pt ->
                    "remattach:${AttachmentPoints.nameOf(pt).lowercase()}=n"
                }
                val _ = session.rlva.processCommand(lockObjId, "LockController", "@$lockCmds")

                sim.clearRecorded()
                notices.clear()

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected Success with 33 fitted attachments, got $result", result is OutfitActionResult.Success)
                assertEquals(33, (result as OutfitActionResult.Success).itemCount)

                val expectedAdmitted = newOutfitAttachments.take(33).map { it.id }
                val expectedSkipped = newOutfitAttachments.drop(33).map { it.id }.toSet()

                assertEquals(expectedAdmitted, sim.allRezzedAttachmentIds())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                val linkedIds = sim.linkedInventoryTargetIds()
                for (id in expectedAdmitted) {
                    assertTrue("Admitted attachment $id should be linked in COF", id in linkedIds)
                }
                for (id in expectedSkipped) {
                    assertFalse("Skipped attachment $id must not be linked in COF", id in linkedIds)
                }

                val capNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals(1, capNotices.size)
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `full outfit replace wear with 38 RLVa-locked survivors returns AttachmentLimitReached`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val outfitFolderId = UUID.randomUUID()
        val wornItems = (1..38).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Locked #$idx", 6, 6, "", UUID.randomUUID())
        }
        val incomingAttachments = (1..3).map { idx ->
            InventoryItem(UUID.randomUUID(), outfitFolderId, "BlockedNew #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(buildLogin(sim, rootId, cofId, outfitsId, outfitFolderId))
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(rootId to wornItems, cofId to emptyList(), outfitFolderId to incomingAttachments),
                    loaded = setOf(rootId, cofId, outfitsId, outfitFolderId),
                )

                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }

                session.rlva.enabled = true
                val _ = session.rlva.processCommand(UUID.randomUUID(), "FullLock", "@remattach=n")
                sim.clearRecorded()
                notices.clear()

                val result = session.wearOutfitFolderResult(outfitFolderId, replace = true)
                assertTrue("Expected AttachmentLimitReached, got $result", result is OutfitActionResult.AttachmentLimitReached)
                val limit = result as OutfitActionResult.AttachmentLimitReached
                assertEquals(38, limit.currentCount)
                assertTrue(limit.noticeAlreadyEmitted)
                assertTrue(sim.allRezzedAttachmentIds().isEmpty())
                assertTrue(sim.linkedInventoryTargetIds().isEmpty())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `folder outfit wear enforces 38 cap with partial-fit truncation, zero-fit AttachmentLimitReached, and already-worn dedup`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val packFolderId = UUID.randomUUID()
        val overflowFolderId = UUID.randomUUID()
        val alreadyWornFolderId = UUID.randomUUID()

        val wornItems = (1..35).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }
        val packShirt = InventoryItem(
            id = UUID.randomUUID(),
            parentId = packFolderId,
            name = "Pack Shirt",
            assetType = 5,
            invType = 18,
            description = "",
            flags = WearableType.SHIRT.code,
            assetId = UUID.randomUUID(),
        )
        val packAttachments = (1..6).map { idx ->
            InventoryItem(UUID.randomUUID(), packFolderId, "Pack Attach #$idx", 6, 6, "", UUID.randomUUID())
        }
        val overflowAttachments = (1..4).map { idx ->
            InventoryItem(UUID.randomUUID(), overflowFolderId, "Overflow #$idx", 6, 6, "", UUID.randomUUID())
        }
        val alreadyWornLinks = listOf(
            InventoryItem(UUID.randomUUID(), alreadyWornFolderId, "Already #1", ViewerSession.AT_LINK, 6, "", wornItems[0].id),
            InventoryItem(UUID.randomUUID(), alreadyWornFolderId, "Already #2", ViewerSession.AT_LINK, 6, "", wornItems[1].id),
        )

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        outfitsId,
                        packFolderId,
                        extraFolders = listOf(
                            InventoryFolder(overflowFolderId, rootId, "Overflow Pack", -1, 1),
                            InventoryFolder(alreadyWornFolderId, rootId, "Already Worn Pack", -1, 1),
                        ),
                    ),
                )
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to wornItems,
                        cofId to emptyList(),
                        packFolderId to (listOf(packShirt) + packAttachments),
                        overflowFolderId to overflowAttachments,
                        alreadyWornFolderId to alreadyWornLinks,
                    ),
                    loaded = setOf(rootId, cofId, outfitsId, packFolderId, overflowFolderId, alreadyWornFolderId),
                )

                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }
                sim.clearRecorded()
                notices.clear()

                // 1) Partial-fit overflow: 35 worn + 1 shirt + 6 attachments -> shirt + first 3 attachments fit.
                val partialResult = session.wearFolderOutfitItemsResult(packFolderId)
                assertTrue("Expected Success, got $partialResult", partialResult is OutfitActionResult.Success)
                assertEquals(4, (partialResult as OutfitActionResult.Success).itemCount)
                val expectedAdmitted = packAttachments.take(3).map { it.id }
                val expectedSkipped = packAttachments.drop(3).map { it.id }.toSet()
                sim.awaitCondition("folder wear rez packets") { sim.allRezzedAttachmentIds().size >= 3 }
                assertEquals(expectedAdmitted, sim.allRezzedAttachmentIds())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                sim.awaitCondition("folder wear COF links") { sim.linkedInventoryTargetIds().size >= 4 }
                val linkedIds = sim.linkedInventoryTargetIds()
                assertTrue(packShirt.id in linkedIds)
                for (id in expectedAdmitted) assertTrue(id in linkedIds)
                for (id in expectedSkipped) assertFalse(id in linkedIds)
                val partialNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals(1, partialNotices.size)

                // 2) All-over-cap at 38/38 -> returns AttachmentLimitReached with notice emitted and zero packets/links.
                sim.clearRecorded()
                notices.clear()
                val overflowResult = session.wearFolderOutfitItemsResult(overflowFolderId)
                assertTrue("Expected AttachmentLimitReached, got $overflowResult", overflowResult is OutfitActionResult.AttachmentLimitReached)
                val limitResult = overflowResult as OutfitActionResult.AttachmentLimitReached
                assertEquals(38, limitResult.currentCount)
                assertEquals(38, limitResult.maxCount)
                assertTrue(limitResult.noticeAlreadyEmitted)
                assertTrue(sim.allRezzedAttachmentIds().isEmpty())
                assertTrue(sim.linkedInventoryTargetIds().isEmpty())
                val overflowNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals(1, overflowNotices.size)

                // 3) Already-worn incoming attachments at 38/38 -> succeed without emitting cap notice.
                sim.clearRecorded()
                notices.clear()
                val alreadyResult = session.wearFolderOutfitItemsResult(alreadyWornFolderId)
                assertTrue("Expected Success for already-worn items, got $alreadyResult", alreadyResult is OutfitActionResult.Success)
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                val alreadyNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertTrue(alreadyNotices.isEmpty())
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `rlva shared folder attach enforces 38 cap across known-point replacements and unknown-point items`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val outfitsId = UUID.randomUUID()
        val rlvRootId = UUID.randomUUID()
        val attachOverFolderId = UUID.randomUUID()
        val attachOverKnownSubId = UUID.randomUUID()
        val replaceFolderId = UUID.randomUUID()
        val replaceKnownSubId = UUID.randomUUID()
        val alreadyWornRlvFolderId = UUID.randomUUID()

        val wornItems = (1..35).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }
        val known1 = InventoryItem(UUID.randomUUID(), attachOverKnownSubId, "Known #1", 6, 6, "", UUID.randomUUID())
        val known2 = InventoryItem(UUID.randomUUID(), attachOverKnownSubId, "Known #2", 6, 6, "", UUID.randomUUID())
        val unk1 = InventoryItem(UUID.randomUUID(), attachOverFolderId, "Unknown #1", 6, 6, "", UUID.randomUUID())
        val unk2 = InventoryItem(UUID.randomUUID(), attachOverFolderId, "Unknown #2", 6, 6, "", UUID.randomUUID())
        val unk3 = InventoryItem(UUID.randomUUID(), attachOverFolderId, "Unknown #3", 6, 6, "", UUID.randomUUID())

        val repKnown = InventoryItem(UUID.randomUUID(), replaceKnownSubId, "Replace RH", 6, 6, "", UUID.randomUUID())
        val repUnk1 = InventoryItem(UUID.randomUUID(), replaceFolderId, "Rep Unknown #1", 6, 6, "", UUID.randomUUID())
        val repUnk2 = InventoryItem(UUID.randomUUID(), replaceFolderId, "Rep Unknown #2", 6, 6, "", UUID.randomUUID())
        val repUnk3 = InventoryItem(UUID.randomUUID(), replaceFolderId, "Rep Unknown #3", 6, 6, "", UUID.randomUUID())
        val alreadyRlvLink = InventoryItem(UUID.randomUUID(), alreadyWornRlvFolderId, "Already RLV", ViewerSession.AT_LINK, 6, "", wornItems[0].id)

        val agentId = UUID.randomUUID()
        CapturingTestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            val notices = Collections.synchronizedList(mutableListOf<ViewerNotice>())
            val collector = launch(Dispatchers.Unconfined) { session.notices.collect { notices += it } }
            try {
                session.connect(
                    buildLogin(
                        sim,
                        rootId,
                        cofId,
                        outfitsId,
                        extraFolders = listOf(
                            InventoryFolder(rlvRootId, rootId, "#RLV", -1, 1),
                            InventoryFolder(attachOverFolderId, rlvRootId, "PackOver", -1, 1),
                            InventoryFolder(attachOverKnownSubId, attachOverFolderId, "Gloves (right hand)", -1, 1),
                            InventoryFolder(replaceFolderId, rlvRootId, "PackReplace", -1, 1),
                            InventoryFolder(replaceKnownSubId, replaceFolderId, "Gloves (right hand)", -1, 1),
                            InventoryFolder(alreadyWornRlvFolderId, rlvRootId, "PackAlready", -1, 1),
                        ),
                    ),
                )
                waitForWearablesSynced(session)
                setInventory(
                    session,
                    items = mapOf(
                        rootId to wornItems,
                        cofId to emptyList(),
                        rlvRootId to emptyList(),
                        attachOverFolderId to listOf(unk1, unk2, unk3),
                        attachOverKnownSubId to listOf(known1, known2),
                        replaceFolderId to listOf(repUnk1, repUnk2, repUnk3),
                        replaceKnownSubId to listOf(repKnown),
                        alreadyWornRlvFolderId to listOf(alreadyRlvLink),
                    ),
                    loaded = setOf(
                        rootId,
                        cofId,
                        outfitsId,
                        rlvRootId,
                        attachOverFolderId,
                        attachOverKnownSubId,
                        replaceFolderId,
                        replaceKnownSubId,
                        alreadyWornRlvFolderId,
                    ),
                )

                // Wear 35 items on points 1..35 (Right Hand = pt 6 has 1 item: wornItems[5]).
                for ((idx, item) in wornItems.withIndex()) {
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = idx + 1, add = true).isSuccess)
                }
                sim.awaitCondition("initial attach packets drained") {
                    sim.allRezzedAttachmentIds().size >= wornItems.size &&
                        sim.linkedInventoryTargetIds().size >= wornItems.size
                }
                assertEquals(35, session.attachmentOccupancySnapshot().totalWorn)

                session.rlva.enabled = true
                val controllerId = UUID.randomUUID()
                sim.clearRecorded()
                notices.clear()

                // 1) @attachallover:PackOver=force -> 35 worn + 2 known + 3 unknown -> 2 known + 1 unknown fit (total = 38), 2 skipped.
                val overEffects = session.rlva.processCommand(controllerId, "Controller", "@attachallover:PackOver=force")
                session.dispatchRlvaEffects(overEffects)
                sim.awaitCondition("RLVa attachoverall rez packets") { sim.allRezzedAttachmentIds().size >= 3 }
                sim.awaitCondition("RLVa attachoverall COF links") { sim.linkedInventoryTargetIds().size >= 3 }

                assertEquals(listOf(known1.id, known2.id, unk1.id), sim.allRezzedAttachmentIds())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                val overLinked = sim.linkedInventoryTargetIds()
                assertTrue(known1.id in overLinked)
                assertTrue(known2.id in overLinked)
                assertTrue(unk1.id in overLinked)
                assertFalse("Skipped unk2 must not be linked into COF", unk2.id in overLinked)
                assertFalse("Skipped unk3 must not be linked into COF", unk3.id in overLinked)
                val overNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals(1, overNotices.size)

                // Now Right Hand (pt 6) has 3 stacked items: wornItems[5], known1, known2. Total worn = 38.
                assertEquals(3, session.attachmentOccupancySnapshot().slotsByPointId[6]!!.count)

                // 2) @attachall:PackReplace=force -> repKnown replaces 3 items on Right Hand (38 - 3 + 1 = 36),
                // freeing 2 slots so repUnk1 and repUnk2 fit (total = 38), while repUnk3 is skipped!
                sim.clearRecorded()
                notices.clear()
                val replaceEffects = session.rlva.processCommand(controllerId, "Controller", "@attachall:PackReplace=force")
                session.dispatchRlvaEffects(replaceEffects)
                sim.awaitCondition("RLVa attachall rez packets") { sim.allRezzedAttachmentIds().size >= 3 }
                sim.awaitCondition("RLVa attachall COF links") { sim.linkedInventoryTargetIds().size >= 3 }

                assertEquals(listOf(repKnown.id, repUnk1.id, repUnk2.id), sim.allRezzedAttachmentIds())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                val repLinked = sim.linkedInventoryTargetIds()
                assertTrue(repKnown.id in repLinked)
                assertTrue(repUnk1.id in repLinked)
                assertTrue(repUnk2.id in repLinked)
                assertFalse("Skipped repUnk3 must not be linked into COF", repUnk3.id in repLinked)
                val repNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertEquals(1, repNotices.size)

                // 3) @attachover:PackAlready=force at 38/38 -> already-worn item admitted with zero cap notice.
                sim.clearRecorded()
                notices.clear()
                val alreadyEffects = session.rlva.processCommand(controllerId, "Controller", "@attachover:PackAlready=force")
                session.dispatchRlvaEffects(alreadyEffects)
                sim.awaitCondition("RLVa already-worn rez packet") { sim.allRezzedAttachmentIds().size >= 1 }
                assertEquals(listOf(wornItems[0].id), sim.allRezzedAttachmentIds())
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                val alreadyNotices = notices.filterIsInstance<ViewerNotice.Error>()
                    .filter { it.typedReason is SessionNoticeReason.AttachmentLimitReached }
                assertTrue("Must not emit AttachmentLimitReached for already-worn RLVa item", alreadyNotices.isEmpty())
            } finally {
                collector.cancel()
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun syntheticOccupancy(
        knownByPoint: Map<Int, List<UUID>>,
        unknownIds: List<UUID> = emptyList(),
    ): AttachmentOccupancySnapshot {
        val slots = AttachmentPoint.ALL.map { pt ->
            val items = knownByPoint[pt.id].orEmpty().map { id ->
                OccupiedAttachmentEntry(itemId = id, name = "Item-$id")
            }
            AttachmentSlotOccupancy(
                pointId = pt.id,
                pointName = AttachmentPoints.nameOf(pt.id),
                isHud = pt.isHud,
                region = AttachmentBodyRegion.forPointId(pt.id),
                items = items,
            )
        }
        val unknown = unknownIds.map { id -> OccupiedAttachmentEntry(itemId = id, name = "Unknown-$id") }
        val total = slots.sumOf { it.count } + unknown.size
        return AttachmentOccupancySnapshot(
            totalWorn = total,
            maxAttachments = AttachmentOccupancySnapshot.MAX_ATTACHMENTS,
            slots = slots,
            unknownPointItems = unknown,
        )
    }

    private suspend fun waitForWearablesSynced(session: ViewerSession) {
        val _ = session.wearablesSynced.awaitState(what = "wearables synced") { it }
    }

    private suspend fun CapturingTestSim.awaitCondition(
        what: String,
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean,
    ) {
        recordedSignal.awaitCondition(timeoutMs = timeoutMs, what = what, predicate = predicate)
        assertTrue("Condition timed out: $what", predicate())
    }

    private class CapturingTestSim(val agent: UUID) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val rezzedAttachmentIds = CopyOnWriteArrayList<UUID>()
        val linkedTargetIds = CopyOnWriteArrayList<UUID>()

        /** Signalled whenever a recorded packet list changes, for event-driven awaits. */
        val recordedSignal = TestSignal()

        @Volatile var running = true
        private var seq = 0

        @Volatile private var client: java.net.SocketAddress? = null

        fun clearRecorded() {
            rezzedAttachmentIds.clear()
            linkedTargetIds.clear()
            recordedSignal.signal()
        }

        fun allRezzedAttachmentIds(): List<UUID> = rezzedAttachmentIds.toList()

        fun linkedInventoryTargetIds(): Set<UUID> = linkedTargetIds.toSet()

        private val thread = Thread {
            val buf = ByteArray(16384)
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
                    Msg.RezSingleAttachmentFromInv -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val itemId = r.uuid()
                        rezzedAttachmentIds += itemId
                        recordedSignal.signal()
                    }

                    Msg.RezMultipleAttachmentsFromInv -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val _ = r.uuid() // CompoundMsgID
                        val _ = r.u8() // TotalObjects
                        val _ = r.bool() // FirstDetachAll
                        val count = r.u8()
                        repeat(count) {
                            val itemId = r.uuid()
                            val _ = r.uuid() // OwnerID
                            val _ = r.u8() // AttachmentPt
                            val _ = r.u32()
                            val _ = r.u32()
                            val _ = r.u32()
                            val _ = r.u32()
                            val _ = r.str1()
                            val _ = r.str1()
                            rezzedAttachmentIds += itemId
                            recordedSignal.signal()
                        }
                    }

                    Msg.LinkInventoryItem -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // AgentID
                        val _ = r.uuid() // SessionID
                        val callbackId = r.u32()
                        val folderId = r.uuid()
                        val transactionId = r.uuid()
                        val targetId = r.uuid() // OldItemID
                        val assetType = r.s8()
                        val invType = r.s8()
                        val name = r.str1()
                        val description = r.str1()
                        linkedTargetIds += targetId
                        recordedSignal.signal()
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
                                    .uuid(targetId)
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
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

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
        sim: CapturingTestSim,
        rootId: UUID,
        cofId: UUID,
        outfitsId: UUID,
        outfitFolderId: UUID? = null,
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
        inventorySkeleton = buildList {
            add(InventoryFolder(rootId, null, "My Inventory", 8, 1))
            add(InventoryFolder(cofId, rootId, "Current Outfit", ViewerSession.FT_CURRENT_OUTFIT, 1))
            add(InventoryFolder(outfitsId, rootId, "My Outfits", 48, 1))
            if (outfitFolderId != null) {
                add(InventoryFolder(outfitFolderId, outfitsId, "Test Outfit", -1, 1))
            }
            addAll(extraFolders)
        },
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
        val flow = field.get(session) as MutableStateFlow<InventoryState>
        flow.value = current.copy(items = items, loaded = loaded)
    }
}
