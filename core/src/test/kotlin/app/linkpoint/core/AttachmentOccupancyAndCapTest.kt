package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AttachmentBodyRegion
import app.linkpoint.core.model.AttachmentOccupancySnapshot
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class AttachmentOccupancyAndCapTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun `occupancy snapshot covers all 55 positive points and deduplicates COF links`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val watchId = UUID.randomUUID()
        val watchLinkId = UUID.randomUUID()
        val ringId = UUID.randomUUID()
        val hudId = UUID.randomUUID()
        val tempId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val watch = InventoryItem(watchId, rootId, "Mesh Watch", 6, 6, "", UUID.randomUUID())
                val watchLink = InventoryItem(watchLinkId, cofId, "Mesh Watch", 24, 6, "", watchId)
                val ring = InventoryItem(ringId, rootId, "Bento Ring", 6, 6, "", UUID.randomUUID())
                val hud = InventoryItem(hudId, rootId, "AO HUD", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(watch, ring, hud), cofId to listOf(watchLink)),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                val tempBodyFullId = UUID.randomUUID()
                val tempNoInvFullId = UUID.randomUUID()
                val tempHudFullId = UUID.randomUUID()
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                // Temporary attachment with attachItemId counts toward occupancy and the 38-item cap.
                session.scene.putForTest(
                    SimObject(
                        localId = 250L,
                        fullId = tempBodyFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 1,
                        attachItemId = tempId,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                // llAttachToAvatarTemp body prop with null attachItemId also counts toward occupancy.
                session.scene.putForTest(
                    SimObject(
                        localId = 251L,
                        fullId = tempNoInvFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 5,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )
                // Temporary HUD with null attachItemId counts toward occupancy and HUD anchors.
                session.scene.putForTest(
                    SimObject(
                        localId = 252L,
                        fullId = tempHudFullId,
                        parentId = selfLocalId,
                        attachmentPoint = AttachmentPoint.HUD_BOTTOM_RIGHT,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )

                assertTrue(session.attachInventoryItemResult(watchLink, attachmentPt = 6, add = true).isSuccess)
                assertTrue(session.attachInventoryItemResult(ring, attachmentPt = 6, add = true).isSuccess)
                assertTrue(session.attachInventoryItemResult(hud, attachmentPt = AttachmentPoint.HUD_TOP_LEFT, add = true).isSuccess)

                val snapshot = session.attachmentOccupancySnapshot()
                assertEquals(55, snapshot.slots.size)
                assertEquals(47, snapshot.bodySlots.size)
                assertEquals(8, snapshot.hudSlots.size)
                assertEquals(6, snapshot.totalWorn)
                assertEquals(2, snapshot.usedHudAnchorCount)
                assertEquals(32, snapshot.remainingCapacity)
                assertFalse(snapshot.isWarning)
                assertFalse(snapshot.isAtCap)

                val chest = snapshot.slotsByPointId[1]!!
                assertEquals(1, chest.count)
                val tempBodyEntry = chest.items.single()
                assertTrue(tempBodyEntry.isTemporary)
                assertEquals(250L, tempBodyEntry.localId)
                assertEquals(tempId, tempBodyEntry.itemId)

                val leftHand = snapshot.slotsByPointId[5]!!
                assertEquals(1, leftHand.count)
                val tempNoInvEntry = leftHand.items.single()
                assertTrue(tempNoInvEntry.isTemporary)
                assertEquals(251L, tempNoInvEntry.localId)
                assertEquals(tempNoInvFullId, tempNoInvEntry.itemId)

                val hudBottomRight = snapshot.slotsByPointId[AttachmentPoint.HUD_BOTTOM_RIGHT]!!
                assertTrue(hudBottomRight.isHud)
                assertEquals(1, hudBottomRight.count)
                val tempHudEntry = hudBottomRight.items.single()
                assertTrue(tempHudEntry.isTemporary)
                assertEquals(252L, tempHudEntry.localId)
                assertEquals(tempHudFullId, tempHudEntry.itemId)

                val rightHand = snapshot.slotsByPointId[6]!!
                assertEquals("Right Hand", rightHand.pointName)
                assertEquals(AttachmentBodyRegion.ARMS_AND_HANDS, rightHand.region)
                assertEquals(2, rightHand.count)
                assertTrue(rightHand.isStacked)
                assertEquals(setOf("Mesh Watch", "Bento Ring"), rightHand.items.map { it.name }.toSet())
                assertTrue(rightHand.items.none { it.isTemporary })

                val hudTopLeft = snapshot.slotsByPointId[AttachmentPoint.HUD_TOP_LEFT]!!
                assertTrue(hudTopLeft.isHud)
                assertEquals(1, hudTopLeft.count)
                assertEquals("AO HUD", hudTopLeft.items.single().name)
                assertFalse(hudTopLeft.items.single().isTemporary)
                assertFalse(tempId in session.wornAttachmentIds.value)
                assertFalse(tempNoInvFullId in session.wornAttachmentIds.value)
                assertFalse(tempHudFullId in session.wornAttachmentIds.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `previewAttachConflict detects replacement collision and stays clean for non-conflicting Add`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val watchId = UUID.randomUUID()
        val ringId = UUID.randomUUID()
        val braceletId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                val watch = InventoryItem(watchId, rootId, "Mesh Watch", 6, 6, "", UUID.randomUUID())
                val ring = InventoryItem(ringId, rootId, "Bento Ring", 6, 6, "", UUID.randomUUID())
                val bracelet = InventoryItem(braceletId, rootId, "Gold Bracelet", 6, 6, "", UUID.randomUUID())
                setInventory(
                    session,
                    items = mapOf(rootId to listOf(watch, ring, bracelet), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                assertTrue(session.attachInventoryItemResult(watch, attachmentPt = 6, add = true).isSuccess)
                assertTrue(session.attachInventoryItemResult(ring, attachmentPt = 6, add = true).isSuccess)

                // Add (Stack) under cap -> zero friction, no resolution required.
                val addPreview = session.previewAttachConflict(bracelet, attachmentPt = 6, add = true)
                assertFalse(addPreview.requiresResolution)
                assertFalse(addPreview.hasReplacementConflict)
                assertFalse(addPreview.exceedsAttachmentCap)
                assertEquals(3, addPreview.projectedWornCount)

                // Wear (Replace) on occupied Right Hand (6) -> previews both displaced items.
                val replacePreview = session.previewAttachConflict(bracelet, attachmentPt = 6, add = false)
                assertTrue(replacePreview.requiresResolution)
                assertTrue(replacePreview.hasReplacementConflict)
                assertFalse(replacePreview.exceedsAttachmentCap)
                assertEquals(6, replacePreview.targetPointId)
                assertEquals("Right Hand", replacePreview.targetPointName)
                assertEquals(2, replacePreview.displacedItems.size)
                assertEquals(setOf("Mesh Watch", "Bento Ring"), replacePreview.displacedItems.map { it.name }.toSet())
                assertTrue(replacePreview.canStackWithinCap)
                assertEquals(3, replacePreview.stackedProjectedCount)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `38-attachment cap blocks Add without sending packet but allows Replace and moving already-worn item`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItems = (1..AttachmentOccupancySnapshot.MAX_ATTACHMENTS).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Attachment #$idx", 6, 6, "", UUID.randomUUID())
        }
        val extraItem = InventoryItem(UUID.randomUUID(), rootId, "39th Attachment", 6, 6, "", UUID.randomUUID())

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                setInventory(
                    session,
                    items = mapOf(rootId to (wornItems + extraItem), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                // Attach 38 items across points 1..38.
                for ((index, item) in wornItems.withIndex()) {
                    val pointId = index + 1
                    val res = session.attachInventoryItemResult(item, attachmentPt = pointId, add = true)
                    assertTrue("Item ${index + 1} should attach cleanly, got $res", res.isSuccess)
                }

                val fullSnapshot = session.attachmentOccupancySnapshot()
                assertEquals(38, fullSnapshot.totalWorn)
                assertTrue(fullSnapshot.isAtCap)
                assertEquals(0, fullSnapshot.remainingCapacity)

                val preview39 = session.previewAttachConflict(extraItem, attachmentPt = 39, add = true)
                assertTrue(preview39.exceedsAttachmentCap)
                assertTrue(preview39.requiresResolution)
                assertFalse(preview39.canStackWithinCap)

                // Wait for the 38 initial UDP attach packets to land before checking the cap-block assertion.
                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "38 initial RezSingleAttachmentFromInv packets") {
                    sim.rezSingleAttachmentCount.get() >= 38
                }
                // Attempt Add at 38/38 -> returns typed AttachmentLimitReached and does NOT transmit packet.
                val sentBefore = sim.rezSingleAttachmentCount.get()
                val capResult = session.attachInventoryItemResult(extraItem, attachmentPt = 39, add = true)
                assertTrue("Expected AttachmentLimitReached, got $capResult", capResult is OutfitActionResult.AttachmentLimitReached)
                val limitResult = capResult as OutfitActionResult.AttachmentLimitReached
                assertEquals(38, limitResult.currentCount)
                assertEquals(38, limitResult.maxCount)
                assertTrue(limitResult.noticeAlreadyEmitted)
                val sentAfter = sim.rezSingleAttachmentCount.get()
                assertEquals("Must not transmit RezSingleAttachmentFromInv when at 38/38 cap", sentBefore, sentAfter)

                // Moving an already-worn item to a free slot (39) while at 38/38 is allowed.
                val movePreview = session.previewAttachConflict(wornItems.first(), attachmentPt = 39, add = true)
                assertTrue(movePreview.alreadyWorn)
                assertFalse(movePreview.exceedsAttachmentCap)
                val moveResult = session.attachInventoryItemResult(wornItems.first(), attachmentPt = 39, add = true)
                assertTrue("Moving an already-worn item at 38/38 should succeed, got $moveResult", moveResult.isSuccess)

                // Replacing an occupied point (point 2) with extraItem keeps total at 38/38 and succeeds.
                val replacePreview = session.previewAttachConflict(extraItem, attachmentPt = 2, add = false)
                assertFalse(replacePreview.exceedsAttachmentCap)
                assertTrue(replacePreview.hasReplacementConflict)
                assertEquals(1, replacePreview.displacedItems.size)
                val replaceResult = session.attachInventoryItemResult(extraItem, attachmentPt = 2, add = false)
                assertTrue("Replacing an occupied point at 38/38 should succeed, got $replaceResult", replaceResult.isSuccess)
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `temporary attachment at 37 permanent plus 1 temp blocks 39th Add and surfaces in Replace preview without COF removal`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val permanentItems = (1..37).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Permanent #$idx", 6, 6, "", UUID.randomUUID())
        }
        val extraItem = InventoryItem(UUID.randomUUID(), rootId, "39th Attachment", 6, 6, "", UUID.randomUUID())
        val tempFullId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                setInventory(
                    session,
                    items = mapOf(rootId to (permanentItems + extraItem), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                // 1 temporary attachment (llAttachToAvatarTemp with null attachItemId) on point 38.
                session.scene.putForTest(
                    SimObject(
                        localId = 380L,
                        fullId = tempFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 38,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )

                for ((index, item) in permanentItems.withIndex()) {
                    val res = session.attachInventoryItemResult(item, attachmentPt = index + 1, add = true)
                    assertTrue("Permanent item ${index + 1} should attach cleanly, got $res", res.isSuccess)
                }

                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "37 permanent RezSingleAttachmentFromInv packets") {
                    sim.rezSingleAttachmentCount.get() >= 37
                }

                val snapshot = session.attachmentOccupancySnapshot()
                assertEquals(38, snapshot.totalWorn)
                assertTrue(snapshot.isAtCap)
                assertEquals(0, snapshot.remainingCapacity)

                // Adding a 39th attachment is blocked before packet transmission.
                val addPreview = session.previewAttachConflict(extraItem, attachmentPt = 39, add = true)
                assertTrue(addPreview.exceedsAttachmentCap)
                assertTrue(addPreview.requiresResolution)
                assertFalse(addPreview.canStackWithinCap)

                val sentBefore = sim.rezSingleAttachmentCount.get()
                val capResult = session.attachInventoryItemResult(extraItem, attachmentPt = 39, add = true)
                assertTrue("Expected AttachmentLimitReached, got $capResult", capResult is OutfitActionResult.AttachmentLimitReached)
                val limitResult = capResult as OutfitActionResult.AttachmentLimitReached
                assertEquals(38, limitResult.currentCount)
                assertEquals(38, limitResult.maxCount)
                assertEquals("Must not send RezSingleAttachmentFromInv at 38/38 with temp item", sentBefore, sim.rezSingleAttachmentCount.get())

                // Replacing point 38 surfaces the temporary attachment in displacedItems with isTemporary = true
                // and does not enqueue COF removals for it.
                val replacePreview = session.previewAttachConflict(extraItem, attachmentPt = 38, add = false)
                assertFalse(replacePreview.exceedsAttachmentCap)
                assertTrue(replacePreview.hasReplacementConflict)
                assertEquals(1, replacePreview.displacedItems.size)
                val displacedTemp = replacePreview.displacedItems.single()
                assertTrue(displacedTemp.isTemporary)
                assertEquals(380L, displacedTemp.localId)
                assertEquals(tempFullId, displacedTemp.itemId)

                assertTrue(
                    "Temporary attachment must not appear in persistent COF replacement IDs",
                    session.findDisplacedAttachmentItemIds(38, excludeIds = setOf(extraItem.id)).isEmpty(),
                )
                val replaceResult = session.attachInventoryItemResult(extraItem, attachmentPt = 38, add = false)
                assertTrue("Replacing temporary attachment at 38/38 should succeed, got $replaceResult", replaceResult.isSuccess)
                assertFalse(tempFullId in session.wornAttachmentIds.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `every positive attachment point maps to a valid body or HUD region`() {
        assertEquals(55, AttachmentPoint.ALL.size)
        val bodyRegions = AttachmentBodyRegion.BODY_REGIONS.toSet()
        var bodyCount = 0
        var hudCount = 0
        for (pt in AttachmentPoint.ALL) {
            val region = AttachmentBodyRegion.forPointId(pt.id)
            if (pt.isHud) {
                assertEquals(AttachmentBodyRegion.HUD, region)
                hudCount++
            } else {
                assertTrue("Point ${pt.id} (${pt.name}) must map to a body region", region in bodyRegions)
                bodyCount++
            }
        }
        assertEquals(47, bodyCount)
        assertEquals(8, hudCount)
    }

    @Test
    fun `immediate detach-then-attach at 38 cap succeeds before KillObject for persistent and temporary null-attachItemId objects`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val permanentItems = (1..37).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Permanent #$idx", 6, 6, "", UUID.randomUUID())
        }
        val replacementForTemp = InventoryItem(UUID.randomUUID(), rootId, "Replacement For Temp", 6, 6, "", UUID.randomUUID())
        val replacementForPerm = InventoryItem(UUID.randomUUID(), rootId, "Replacement For Perm", 6, 6, "", UUID.randomUUID())
        val tempFullId = UUID.randomUUID()

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                setInventory(
                    session,
                    items = mapOf(rootId to (permanentItems + replacementForTemp + replacementForPerm), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                // Put all 37 permanent items as live SceneStore objects + 1 temporary object with null attachItemId (38/38).
                for ((idx, item) in permanentItems.withIndex()) {
                    val pointId = idx + 1
                    session.scene.putForTest(
                        SimObject(
                            localId = 300L + idx,
                            fullId = UUID.randomUUID(),
                            parentId = selfLocalId,
                            attachmentPoint = pointId,
                            attachItemId = item.id,
                        ),
                    )
                    assertTrue(session.attachInventoryItemResult(item, attachmentPt = pointId, add = true).isSuccess)
                }
                val tempLocalId = 400L
                session.scene.putForTest(
                    SimObject(
                        localId = tempLocalId,
                        fullId = tempFullId,
                        parentId = selfLocalId,
                        attachmentPoint = 38,
                        attachItemId = null,
                        updateFlags = SimObject.FLAGS_TEMPORARY_ON_REZ,
                    ),
                )

                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
                assertTrue(session.previewAttachConflict(replacementForTemp, attachmentPt = 39, add = true).exceedsAttachmentCap)

                // Detach the temporary null-attachItemId scene object without sending KillObject.
                val detachTempRes = session.detachSceneObjectInternal(tempLocalId, attachmentPointName = "")
                assertTrue("Expected temp detach success, got $detachTempRes", detachTempRes.isSuccess)
                assertTrue("SceneStore must retain temp object until KillObject", session.scene.get(tempLocalId) != null)
                assertEquals(37, session.attachmentOccupancySnapshot().totalWorn)

                val previewAfterTempDetach = session.previewAttachConflict(replacementForTemp, attachmentPt = 39, add = true)
                assertEquals(37, previewAfterTempDetach.currentWornCount)
                assertFalse(previewAfterTempDetach.exceedsAttachmentCap)
                val attachAfterTempDetach = session.attachInventoryItemResult(replacementForTemp, attachmentPt = 39, add = true)
                assertTrue("Attach after temp detach should succeed immediately, got $attachAfterTempDetach", attachAfterTempDetach.isSuccess)
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                // Detach a live persistent SceneStore attachment without sending KillObject.
                val detachedPerm = permanentItems.first()
                val detachPermRes = session.detachInventoryItemInternal(detachedPerm.id, attachmentPointName = "", syncCof = true)
                assertTrue("Expected persistent detach success, got $detachPermRes", detachPermRes.isSuccess)
                assertTrue("SceneStore must retain persistent object until KillObject", session.scene.get(300L) != null)
                assertEquals(37, session.attachmentOccupancySnapshot().totalWorn)

                val previewAfterPermDetach = session.previewAttachConflict(replacementForPerm, attachmentPt = 40, add = true)
                assertEquals(37, previewAfterPermDetach.currentWornCount)
                assertFalse(previewAfterPermDetach.exceedsAttachmentCap)
                val attachAfterPermDetach = session.attachInventoryItemResult(replacementForPerm, attachmentPt = 40, add = true)
                assertTrue("Attach after persistent detach should succeed immediately, got $attachAfterPermDetach", attachAfterPermDetach.isSuccess)
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `default-point inventory Wear and Replace at 38 attachments defer cap to simulator while Add and empty-slot Replace block`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItems = (1..38).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }
        val unseenHair = InventoryItem(UUID.randomUUID(), rootId, "Unseen Hair", 6, 6, "", UUID.randomUUID())
        val unseenMesh = InventoryItem(UUID.randomUUID(), rootId, "Unseen Mesh", 49, 6, "", UUID.randomUUID())

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                setInventory(
                    session,
                    items = mapOf(rootId to (wornItems + unseenHair + unseenMesh), cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                for ((index, item) in wornItems.withIndex()) {
                    val res = session.attachInventoryItemResult(item, attachmentPt = index + 1, add = true)
                    assertTrue("Item ${index + 1} should attach cleanly, got $res", res.isSuccess)
                }

                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "38 RezSingleAttachmentFromInv packets") {
                    sim.rezSingleAttachmentCount.get() >= 38
                }
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                // Default-point Replace preview for an unseen item defers cap to simulator.
                val defaultReplacePreview = session.previewAttachConflict(unseenHair, attachmentPt = 0, add = false)
                assertEquals(0, defaultReplacePreview.targetPointId)
                assertFalse(defaultReplacePreview.exceedsAttachmentCap)
                assertFalse(defaultReplacePreview.hasReplacementConflict)
                assertFalse(defaultReplacePreview.requiresResolution)

                // Add and explicit empty-slot Replace previews still enforce the 38-attachment cap locally.
                val addPreview = session.previewAttachConflict(unseenHair, attachmentPt = 0, add = true)
                assertTrue(addPreview.exceedsAttachmentCap)
                assertTrue(addPreview.requiresResolution)

                val emptySlotReplacePreview = session.previewAttachConflict(unseenHair, attachmentPt = 39, add = false)
                assertTrue(emptySlotReplacePreview.exceedsAttachmentCap)
                assertTrue(emptySlotReplacePreview.requiresResolution)

                val sentBeforeBlocked = sim.rezSingleAttachmentCount.get()
                val blockedAdd = session.attachInventoryItemResult(unseenHair, attachmentPt = 0, add = true)
                assertTrue("Add at 38/38 must return AttachmentLimitReached, got $blockedAdd", blockedAdd is OutfitActionResult.AttachmentLimitReached)
                val blockedEmptyReplace = session.attachInventoryItemResult(unseenHair, attachmentPt = 39, add = false)
                assertTrue(
                    "Explicit empty-slot Replace at 38/38 must return AttachmentLimitReached, got $blockedEmptyReplace",
                    blockedEmptyReplace is OutfitActionResult.AttachmentLimitReached,
                )
                assertEquals("Blocked requests must not send RezSingleAttachmentFromInv", sentBeforeBlocked, sim.rezSingleAttachmentCount.get())

                // Standard Wear (replace = true) on an unseen inventory object transmits RezSingleAttachmentFromInv with attachmentPt = 0.
                val wearResult = session.wearItemResult(unseenHair, replace = true)
                assertTrue("Default-point Wear at 38/38 should succeed, got $wearResult", wearResult.isSuccess)
                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "default-point Wear RezSingleAttachmentFromInv") {
                    sim.rezSingleAttachments.any { it.first == unseenHair.id }
                }
                assertEquals(0, sim.rezSingleAttachments.last { it.first == unseenHair.id }.second)

                // Direct default-point Replace on an unseen mesh attachment also transmits RezSingleAttachmentFromInv with attachmentPt = 0.
                val replaceResult = session.attachInventoryItemResult(unseenMesh, attachmentPt = 0, add = false)
                assertTrue("Default-point Replace at 38/38 should succeed, got $replaceResult", replaceResult.isSuccess)
                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "default-point Replace RezSingleAttachmentFromInv") {
                    sim.rezSingleAttachments.any { it.first == unseenMesh.id }
                }
                assertEquals(0, sim.rezSingleAttachments.last { it.first == unseenMesh.id }.second)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `default-point world object Replace at 38 attachments defers cap to simulator while Add and empty-slot Replace block`(): Unit = runBlocking {
        val rootId = UUID.randomUUID()
        val cofId = UUID.randomUUID()
        val wornItems = (1..38).map { idx ->
            InventoryItem(UUID.randomUUID(), rootId, "Worn #$idx", 6, 6, "", UUID.randomUUID())
        }

        val agentId = UUID.randomUUID()
        TestSim(agentId).use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(noopHttp(), scope)
            try {
                session.connect(buildLogin(sim, rootId, cofId))
                setInventory(
                    session,
                    items = mapOf(rootId to wornItems, cofId to emptyList()),
                    loaded = setOf(rootId, cofId),
                )

                val selfLocalId = 100L
                val worldObjectLocalId = 5001L
                session.scene.putForTest(SimObject(localId = selfLocalId, fullId = agentId, pcode = PCode.AVATAR))
                session.scene.putForTest(
                    SimObject(
                        localId = worldObjectLocalId,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.PRIM,
                        attachmentPoint = 0,
                    ),
                )

                for ((index, item) in wornItems.withIndex()) {
                    val res = session.attachInventoryItemResult(item, attachmentPt = index + 1, add = true)
                    assertTrue("Item ${index + 1} should attach cleanly, got $res", res.isSuccess)
                }

                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "38 RezSingleAttachmentFromInv packets") {
                    sim.rezSingleAttachmentCount.get() >= 38
                }
                assertEquals(38, session.attachmentOccupancySnapshot().totalWorn)

                // Add and explicit empty-slot Replace still block without sending ObjectAttach.
                val blockedAdd = session.attachWorldObjectResult(worldObjectLocalId, attachmentPt = 0, add = true)
                assertTrue("World Add at 38/38 must return AttachmentLimitReached, got $blockedAdd", blockedAdd is OutfitActionResult.AttachmentLimitReached)
                val blockedEmptyReplace = session.attachWorldObjectResult(worldObjectLocalId, attachmentPt = 39, add = false)
                assertTrue(
                    "World explicit empty-slot Replace at 38/38 must return AttachmentLimitReached, got $blockedEmptyReplace",
                    blockedEmptyReplace is OutfitActionResult.AttachmentLimitReached,
                )
                assertTrue("No ObjectAttach packets may be sent for blocked requests", sim.objectAttaches.isEmpty())

                // Default-point Replace for a rezzed world object transmits ObjectAttach with attachmentPt = 0.
                val defaultReplace = session.attachWorldObjectResult(worldObjectLocalId, attachmentPt = 0, add = false)
                assertTrue("Default-point world Replace at 38/38 should succeed, got $defaultReplace", defaultReplace.isSuccess)
                sim.activitySignal.awaitCondition(timeoutMs = 5_000, what = "default-point ObjectAttach") {
                    sim.objectAttaches.isNotEmpty()
                }
                assertEquals(Pair(0, listOf(worldObjectLocalId)), sim.objectAttaches.single())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private class TestSim(val agent: UUID) : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val rezSingleAttachmentCount = AtomicInteger(0)
        val rezSingleAttachments = CopyOnWriteArrayList<Pair<UUID, Int>>()
        val objectAttaches = CopyOnWriteArrayList<Pair<Int, List<Long>>>()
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
                    Msg.RezSingleAttachmentFromInv -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val itemId = r.uuid()
                        val _ = r.uuid() // OwnerID
                        val pt = r.u8()
                        val _ = rezSingleAttachments.add(itemId to pt)
                        val _ = rezSingleAttachmentCount.incrementAndGet()
                        activitySignal.signal()
                    }

                    Msg.ObjectAttach -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val pt = r.u8()
                        val count = r.u8()
                        val ids = List(count) {
                            val id = r.u32()
                            val _ = r.f32()
                            val _ = r.f32()
                            val _ = r.f32()
                            id
                        }
                        val _ = objectAttaches.add(pt to ids)
                        activitySignal.signal()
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
        sim: TestSim,
        rootId: UUID,
        cofId: UUID,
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
        ),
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
}
