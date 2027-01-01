package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.WorldLabelProjector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class MovedLodAndComplexityLabelParityTest {

    @Test
    fun `moving avatar attachment enforces AVATAR_ATTACHMENT_MIN_RADIUS and triggers sync on LOD change`() {
        val tinyAttachment = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            scale = Vec3(0.05f, 0.05f, 0.05f),
        )
        val rawRadius = SharedWorldPickingSupport.meshRadius(tinyAttachment)
        assertTrue(rawRadius < WorldRenderer.AVATAR_ATTACHMENT_MIN_RADIUS)

        // At 12m, tiny raw radius selects a much lower LOD than the attachment floor radius.
        val attachmentPos = Vec3(12f, 0f, 0f)
        val attachmentLodAt12m = MeshLod.selectLodName(
            distance = 12f,
            radius = WorldRenderer.AVATAR_ATTACHMENT_MIN_RADIUS,
            lodFactor = 1.0f,
        )
        val rawPrimLodAt12m = MeshLod.selectLodName(
            distance = 12f,
            radius = rawRadius,
            lodFactor = 1.0f,
        )
        assertTrue(
            "Attachment floor radius should produce a distinct LOD from tiny raw radius at 12m",
            attachmentLodAt12m != rawPrimLodAt12m,
        )

        // When currentMeshLod already matches the attachment LOD at 12m, no sync is needed.
        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = tinyAttachment,
                worldPos = attachmentPos,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = attachmentLodAt12m,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = true,
            ),
        )

        // When an attachment starts at a stale far LOD (e.g., lowest_lod) and moves close, sync is triggered.
        val farAttachmentLod = MeshLod.selectLodName(
            distance = 120f,
            radius = WorldRenderer.AVATAR_ATTACHMENT_MIN_RADIUS,
            lodFactor = 1.0f,
        )
        assertTrue(
            shouldForceSyncForMovedMeshLod(
                obj = tinyAttachment,
                worldPos = Vec3(2f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = farAttachmentLod,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = true,
            ),
        )
    }

    @Test
    fun `moving world animesh uses meshRadius and triggers sync when crossing LOD boundary`() {
        val animeshPrim = SimObject(
            localId = 202L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            scale = Vec3(1.0f, 1.0f, 1.0f),
        )
        val radius = SharedWorldPickingSupport.meshRadius(animeshPrim)
        val nearLod = MeshLod.selectLodName(distance = 2f, radius = radius, lodFactor = 1.0f)
        val farLod = MeshLod.selectLodName(distance = 80f, radius = radius, lodFactor = 1.0f)
        assertTrue("Expected distinct near and far LODs for world animesh", nearLod != farLod)

        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = animeshPrim,
                worldPos = Vec3(2f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = nearLod,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
            ),
        )
        assertTrue(
            shouldForceSyncForMovedMeshLod(
                obj = animeshPrim,
                worldPos = Vec3(80f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = nearLod,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
            ),
        )
    }

    @Test
    fun `telephoto FOV triggers moved-mesh LOD sync and upgrades resolveWorldMeshLod`() {
        val distantPrim = SimObject(
            localId = 303L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            scale = Vec3(1.0f, 1.0f, 1.0f),
        )
        val radius = SharedWorldPickingSupport.meshRadius(distantPrim)
        val baseLodAt20m = resolveWorldMeshLod(distance = 20f, radius = radius, lodFactor = 1.0f, fovDegrees = 60f)
        val zoomedLodAt20m = resolveWorldMeshLod(distance = 20f, radius = radius, lodFactor = 1.0f, fovDegrees = 15f)
        assertTrue(
            "Zooming FOV from 60° to 15° should upgrade resolved LOD (base=$baseLodAt20m, zoomed=$zoomedLodAt20m)",
            MeshLod.detailFromName(zoomedLodAt20m)!! > MeshLod.detailFromName(baseLodAt20m)!!,
        )

        // At 60° FOV, staying at baseLodAt20m does not force a sync.
        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = distantPrim,
                worldPos = Vec3(20f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = baseLodAt20m,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
                fovDegrees = 60f,
            ),
        )
        // At 15° FOV, the same object at 20m requires a sync to promote from baseLodAt20m.
        assertTrue(
            shouldForceSyncForMovedMeshLod(
                obj = distantPrim,
                worldPos = Vec3(20f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = baseLodAt20m,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
                fovDegrees = 15f,
            ),
        )
    }

    @Test
    fun `shouldForceSyncForMovedMeshLod skips avatars, null meshLod, and non-prim non-foliage objects while supporting foliage`() {
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR, scale = Vec3(1f, 1f, 1f))
        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = avatar,
                worldPos = Vec3(80f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = "high_lod",
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
            ),
        )

        val prim = SimObject(localId = 2L, fullId = UUID.randomUUID(), pcode = PCode.PRIM, scale = Vec3(1f, 1f, 1f))
        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = prim,
                worldPos = Vec3(80f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = null,
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
            ),
        )

        val particles = SimObject(
            localId = 3L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PARTICLE_SYSTEM,
            scale = Vec3(1f, 1f, 1f),
        )
        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = particles,
                worldPos = Vec3(80f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = "high_lod",
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
            ),
        )

        val tree = SimObject(localId = 4L, fullId = UUID.randomUUID(), pcode = PCode.TREE, scale = Vec3(1f, 1f, 1f))
        assertTrue(
            shouldForceSyncForMovedMeshLod(
                obj = tree,
                worldPos = Vec3(80f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = "high_lod",
                effectiveLodFactor = 1.0f,
                isAvatarAttachment = false,
            ),
        )
    }

    @Test
    fun `constrained device tier caps moved-object LOD to match full sync and avoids mid-range thrashing`() {
        val savedLodFactor = 2.0f
        val prim = SimObject(
            localId = 404L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            scale = Vec3(2.0f, 2.0f, 2.0f),
        )
        val radius = SharedWorldPickingSupport.meshRadius(prim)
        val constrainedLodFactor = effectiveWorldLodFactor(
            lodFactor = savedLodFactor,
            lodScaleMultiplier = 1.0f,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val midRangePos = Vec3(10f, 0f, 0f)
        val cappedMidRangeLod = MeshLod.selectLodName(
            distance = 10f,
            radius = radius,
            lodFactor = constrainedLodFactor,
        )
        val uncappedMidRangeLod = MeshLod.selectLodName(
            distance = 10f,
            radius = radius,
            lodFactor = savedLodFactor,
        )
        assertTrue(
            "Expected uncapped saved lodFactor=$savedLodFactor to select a higher LOD than CONSTRAINED capped $constrainedLodFactor at 10m (capped=$cappedMidRangeLod, uncapped=$uncappedMidRangeLod)",
            cappedMidRangeLod != uncappedMidRangeLod,
        )

        // Using the CONSTRAINED capped effectiveLodFactor matches the meshLod built during full sync,
        // so moving at mid-range does not force a sync every frame.
        assertFalse(
            shouldForceSyncForMovedMeshLod(
                obj = prim,
                worldPos = midRangePos,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = cappedMidRangeLod,
                effectiveLodFactor = constrainedLodFactor,
                isAvatarAttachment = false,
            ),
        )

        // Regression check: an uncapped lodFactor would spuriously force sync at the same mid-range position.
        assertTrue(
            shouldForceSyncForMovedMeshLod(
                obj = prim,
                worldPos = midRangePos,
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = cappedMidRangeLod,
                effectiveLodFactor = savedLodFactor,
                isAvatarAttachment = false,
            ),
        )

        // Moving across a capped LOD boundary still triggers a sync.
        assertTrue(
            shouldForceSyncForMovedMeshLod(
                obj = prim,
                worldPos = Vec3(80f, 0f, 0f),
                camX = 0f,
                camY = 0f,
                camZ = 0f,
                currentMeshLod = cappedMidRangeLod,
                effectiveLodFactor = constrainedLodFactor,
                isAvatarAttachment = false,
            ),
        )
    }

    @Test
    fun `Complexity X-Ray label severity aligns with scaled effectiveMaxAvatarComplexity`() {
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val store = SceneStore()
        store.putForTest(SimObject(localId = 1L, fullId = selfId, pcode = PCode.AVATAR, position = Vec3(8f, 0f, 2f)))
        store.putForTest(SimObject(localId = 2L, fullId = peerId, pcode = PCode.AVATAR, position = Vec3(10f, 0f, 2f)))

        val pose = CameraPose(eye = Vec3(0f, 0f, 2.5f), center = Vec3(10f, 0f, 2.5f), up = Vec3(0f, 0f, 1f))
        val names = mapOf(peerId to "Nova")
        val rawUserMaxArc = 200_000
        val effectiveMaxArc = WorldRenderOptimization.resolveEffectiveMaxAvatarComplexity(
            userMaxAvatarComplexity = rawUserMaxArc,
            avatarComplexityScale = 0.5f,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(100_000, effectiveMaxArc)

        // Score 110_000 is LOW under raw 200_000, but OVER_LIMIT under scaled effective 100_000.
        val reports = mapOf(
            2L to AvatarComplexityReport(
                avatarId = peerId,
                localId = 2L,
                score = 110_000,
                attachmentCount = 4,
                triangleEstimate = 25_000,
                isJellyDoll = false,
            ),
        )

        val rawLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            showComplexityXRay = true,
            avatarComplexityProvider = reports::get,
            maxAvatarComplexity = rawUserMaxArc,
        )
        assertEquals(AvatarComplexitySeverity.LOW, rawLabels.first { it.localId == 2L }.complexitySeverity)

        val effectiveLabels = WorldLabelProjector.projectLabels(
            scene = store,
            selfAvatarId = selfId,
            knownNameProvider = names::get,
            pose = pose,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 128f,
            selfLocalId = 1L,
            width = 1080,
            height = 2400,
            showHoverText = false,
            showAvatarNameplates = true,
            allowAvatarNames = true,
            showComplexityXRay = true,
            avatarComplexityProvider = reports::get,
            maxAvatarComplexity = effectiveMaxArc,
        )
        assertEquals(AvatarComplexitySeverity.OVER_LIMIT, effectiveLabels.first { it.localId == 2L }.complexitySeverity)
    }
}
