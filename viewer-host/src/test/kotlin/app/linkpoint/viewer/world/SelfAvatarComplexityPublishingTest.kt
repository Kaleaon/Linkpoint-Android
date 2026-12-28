package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ui.MergedWornAttachment
import app.linkpoint.viewer.ui.matchAttachmentComplexity
import app.linkpoint.viewer.ui.sortMergedWornAttachmentsByArc
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SelfAvatarComplexityPublishingTest {

    @Test
    fun coordinatorPublishesSelfComplexityOnAttachmentAndMeshDecodeUpdatesWithoutPerFrameChurn() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val hairMeshId = UUID.randomUUID()
        val hairItemId = UUID.randomUUID()
        val bootsItemId = UUID.randomUUID()

        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = selfId,
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                attachmentPoint = 2,
                attachItemId = hairItemId,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(hairMeshId, type = 5),
            ),
        )

        val decodedTriangles = HashMap<UUID, Int>()
        val triangleLookup: (SimObject) -> Int = { obj ->
            val sculpt = obj.sculpt
            if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                decodedTriangles[sculpt.assetId] ?: AvatarComplexity.defaultTriangleEstimate(obj)
            } else {
                AvatarComplexity.defaultTriangleEstimate(obj)
            }
        }
        val names = mapOf(10L to "Cyberpunk Hair", 11L to "Neon Boots")

        val published = ArrayList<AvatarComplexityReport?>()
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.maxAvatarComplexity = 25_000
        coordinator.onSelfComplexityUpdated = { published += it }

        // Frame 1: initial self avatar with fallback 1,800 triangles.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_000_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 1L,
            nameLookup = { names[it.localId] },
        )
        assertEquals(1, published.size)
        val initial = published.last()
        assertNotNull(initial)
        assertFalse("Self avatar must never JellyDoll", initial!!.isJellyDoll)
        assertEquals(1, initial.attachments.size)
        assertEquals("Cyberpunk Hair", initial.attachments.single().displayName)
        assertEquals(initial, coordinator.selfComplexityReport())

        // Frame 2: idle frame with no structural or mesh-decode change must NOT re-publish.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_016_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 1L,
            nameLookup = { names[it.localId] },
        )
        assertEquals("Idle frame should not re-publish unchanged self complexity", 1, published.size)

        // Frame 3: mesh finishes decoding with 15,000 triangles -> re-publishes with higher ARC.
        decodedTriangles[hairMeshId] = 15_000
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_032_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 2L,
            nameLookup = { names[it.localId] },
        )
        assertEquals(2, published.size)
        val afterDecode = published.last()!!
        assertTrue(afterDecode.score > initial.score)
        assertFalse("Self avatar must never JellyDoll even above maxAvatarComplexity", afterDecode.isJellyDoll)
        assertEquals(15_000, afterDecode.attachments.single().triangleEstimate)

        // Frame 4: second attachment worn -> structuralVersion changes -> re-publishes sorted descending.
        scene.putForTest(
            SimObject(
                localId = 11L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                attachmentPoint = 7,
                attachItemId = bootsItemId,
                pcode = PCode.PRIM,
            ),
        )
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = 1_048_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 2L,
            nameLookup = { names[it.localId] },
        )
        assertEquals(3, published.size)
        val afterSecondAttachment = published.last()!!
        assertEquals(listOf(10L, 11L), afterSecondAttachment.attachments.map { it.localId })

        // Clearing coordinator publishes null.
        coordinator.clear()
        assertEquals(4, published.size)
        assertNull(published.last())
    }

    @Test
    fun matchAndSortMergedWornAttachmentsByArcUsesLocalIdOrDetachItemId() {
        val hairItemId = UUID.randomUUID()
        val coatItemId = UUID.randomUUID()
        val hudItemId = UUID.randomUUID()

        val report = AvatarComplexityReport(
            avatarId = UUID.randomUUID(),
            localId = 1L,
            score = AvatarComplexity.BASE_SYSTEM_AVATAR_COST + 42_600 + 18_400,
            attachmentCount = 2,
            triangleEstimate = 25_000,
            isJellyDoll = false,
            attachments = listOf(
                AttachmentComplexity(
                    localId = 100L,
                    attachItemId = hairItemId,
                    displayName = "Rigged Hair",
                    attachmentPoint = 2,
                    score = 42_600,
                    triangleEstimate = 17_000,
                    isMesh = true,
                ),
                AttachmentComplexity(
                    localId = 200L,
                    attachItemId = coatItemId,
                    displayName = "Velvet Coat",
                    attachmentPoint = 9,
                    score = 18_400,
                    triangleEstimate = 7_000,
                    isMesh = true,
                ),
            ),
        )

        val hudRow = MergedWornAttachment(
            key = "hud",
            name = "AO HUD",
            detachItemId = hudItemId,
            localId = 300L,
            attachmentPoint = 31,
            testTagId = hudItemId.toString(),
        )
        val coatRow = MergedWornAttachment(
            key = "coat",
            name = "Velvet Coat",
            detachItemId = coatItemId,
            localId = null,
            attachmentPoint = 9,
            testTagId = coatItemId.toString(),
        )
        val hairRow = MergedWornAttachment(
            key = "hair",
            name = "Rigged Hair",
            detachItemId = null,
            localId = 100L,
            attachmentPoint = 2,
            testTagId = hairItemId.toString(),
        )

        assertEquals(42_600, matchAttachmentComplexity(hairRow, report)?.score)
        assertEquals(18_400, matchAttachmentComplexity(coatRow, report)?.score)
        assertNull(matchAttachmentComplexity(hudRow, report))

        val sorted = sortMergedWornAttachmentsByArc(listOf(hudRow, coatRow, hairRow), report)
        assertEquals(listOf("hair", "coat", "hud"), sorted.map { it.key })
    }

    @Test
    fun coordinatorPublishesThrottledNearbyComplexitySnapshotAndClearsImmediately() {
        val scene = SceneStore()
        val selfId = UUID.randomUUID()
        val nearbyAId = UUID.randomUUID()
        val nearbyBId = UUID.randomUUID()
        val meshAId = UUID.randomUUID()

        scene.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(128f, 128f, 25f)))
        scene.putForTest(SimObject(localId = 2L, fullId = nearbyAId, pcode = PCode.AVATAR, position = Vec3(132f, 128f, 25f)))
        scene.putForTest(
            SimObject(
                localId = 20L,
                fullId = UUID.randomUUID(),
                parentId = 2L,
                attachmentPoint = 2,
                pcode = PCode.PRIM,
                sculpt = SculptInfo(meshAId, type = 5),
            ),
        )
        scene.putForTest(SimObject(localId = 3L, fullId = nearbyBId, pcode = PCode.AVATAR, position = Vec3(140f, 128f, 25f)))

        val decodedTris = HashMap<UUID, Int>()
        val triangleLookup: (SimObject) -> Int = { obj ->
            val sculpt = obj.sculpt
            if (sculpt != null && sculpt.kind == SculptKind.MESH) {
                decodedTris[sculpt.assetId] ?: AvatarComplexity.defaultTriangleEstimate(obj)
            } else {
                AvatarComplexity.defaultTriangleEstimate(obj)
            }
        }

        val snapshots = ArrayList<Map<UUID, AvatarComplexityReport>>()
        val coordinator = SharedAvatarPoseCoordinator()
        coordinator.maxAvatarComplexity = 50_000
        coordinator.onNearbyComplexityUpdated = { snapshots += it }

        val t0 = 1_000_000_000L
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = t0,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 1L,
        )
        assertEquals("Initial frame should publish nearby complexity snapshot", 1, snapshots.size)
        assertEquals(setOf(selfId, nearbyAId, nearbyBId), snapshots.last().keys)
        assertEquals(snapshots.last()[nearbyAId], coordinator.complexityReportForLocalId(2L))

        // Within 250ms throttle window, mesh decode update must be coalesced and not published immediately.
        decodedTris[meshAId] = 25_000
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = t0 + 100_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 2L,
        )
        assertEquals("Change inside 250ms throttle window should wait", 1, snapshots.size)

        // Past 250ms throttle window, pending dirty snapshot publishes updated score and JellyDoll flag.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = t0 + 300_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 2L,
        )
        assertEquals(2, snapshots.size)
        val updatedA = snapshots.last().getValue(nearbyAId)
        assertTrue("25k tris mesh should exceed 50k ARC ceiling", updatedA.score > 50_000)
        assertTrue("Bystander above ceiling should be JellyDolled", updatedA.isJellyDoll)

        // Idle frame after publish must not emit another snapshot.
        coordinator.updatePoses(
            scene = scene,
            dt = 0.016f,
            nowNanos = t0 + 700_000_000L,
            ownAvatarId = selfId,
            triangleLookup = triangleLookup,
            meshDecodeVersion = 2L,
        )
        assertEquals(2, snapshots.size)

        // Clearing coordinator publishes an empty snapshot immediately.
        coordinator.clear()
        assertEquals(3, snapshots.size)
        assertTrue(snapshots.last().isEmpty())
    }
}
