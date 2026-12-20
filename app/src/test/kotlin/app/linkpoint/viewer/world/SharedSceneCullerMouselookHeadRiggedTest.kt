package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedSceneCullerMouselookHeadRiggedTest {
    private fun meshAttachment(
        localId: Long,
        parentId: Long,
        meshAssetId: UUID,
        attachmentPoint: Int,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        pcode = PCode.PRIM,
        position = Vec3.ZERO,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.3f, 0.3f, 0.3f),
        params = PrimParams(),
        sculpt = SculptInfo(assetId = meshAssetId, type = 5),
        attachmentPoint = attachmentPoint,
    )

    private fun avatar(
        localId: Long,
        fullId: UUID = UUID(1L, localId),
        pos: Vec3 = Vec3(128f, 128f, 25f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = fullId,
        parentId = 0L,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
        params = PrimParams(),
    )

    @Test
    fun bothCullerOverloadsHideSelfHeadRiggedMeshesOnNonHeadSlotsInHideHeadOnlyMouselook() {
        val selfAv = avatar(localId = 1L)
        val otherAv = avatar(localId = 2L, pos = Vec3(130f, 128f, 25f))

        val headMeshId = UUID(10L, 1L)
        val hairMeshId = UUID(10L, 2L)
        val bodyMeshId = UUID(10L, 3L)

        // Self rigged mesh head on Avatar Center (40) and hair on Pelvis (10)
        val selfHeadOnCenter = meshAttachment(localId = 10L, parentId = selfAv.localId, meshAssetId = headMeshId, attachmentPoint = 40)
        val selfHairOnPelvis = meshAttachment(localId = 11L, parentId = selfAv.localId, meshAssetId = hairMeshId, attachmentPoint = 10)
        // Self mesh body on Avatar Center (40) - not head-rigged, must stay visible
        val selfBodyOnCenter = meshAttachment(localId = 12L, parentId = selfAv.localId, meshAssetId = bodyMeshId, attachmentPoint = 40)
        // Other avatar's rigged mesh head on Avatar Center (40) - must stay visible
        val otherHeadOnCenter = meshAttachment(localId = 20L, parentId = otherAv.localId, meshAssetId = headMeshId, attachmentPoint = 40)

        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(otherAv)
            putForTest(selfHeadOnCenter)
            putForTest(selfHairOnPelvis)
            putForTest(selfBodyOnCenter)
            putForTest(otherHeadOnCenter)
        }

        val headRiggedIds = setOf(headMeshId, hairMeshId)
        val isHeadRigged: (UUID) -> Boolean = { it in headRiggedIds }
        val hideHead = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)
        val showAll = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.SHOW_ALL)
        val isolatedHead = hideHead.copy(isolatedLocalId = selfHeadOnCenter.localId)

        fun collectBoth(filter: RenderDebugFilter, isMouselook: Boolean): Pair<Set<Long>, Set<Long>> {
            val indexed = SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = 126f,
                camY = 128f,
                camZ = 26f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfAv.localId,
                isMouselook = isMouselook,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                isHeadRiggedMesh = isHeadRigged,
            ).candidates.map { it.obj.localId }.toSet()

            val linear = SharedSceneCuller.collectCandidates(
                all = scene.snapshot(),
                scene = scene,
                camX = 126f,
                camY = 128f,
                camZ = 26f,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfAv.localId,
                isMouselook = isMouselook,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                isHeadRiggedMesh = isHeadRigged,
            ).candidates.map { it.obj.localId }.toSet()

            return indexed to linear
        }

        // HIDE_HEAD_ONLY in mouselook: hide self rigged head/hair, keep self body and other avatar's head.
        val (indexedHide, linearHide) = collectBoth(hideHead, isMouselook = true)
        for (ids in listOf(indexedHide, linearHide)) {
            assertFalse("Self head-rigged mesh on Avatar Center must be hidden", selfHeadOnCenter.localId in ids)
            assertFalse("Self head-rigged hair on Pelvis must be hidden", selfHairOnPelvis.localId in ids)
            assertTrue("Self non-head mesh body on Avatar Center must stay visible", selfBodyOnCenter.localId in ids)
            assertTrue("Other avatar's head-rigged mesh must stay visible", otherHeadOnCenter.localId in ids)
        }

        // Outside mouselook: self rigged head/hair stay visible.
        val (indexedThirdPerson, linearThirdPerson) = collectBoth(hideHead, isMouselook = false)
        for (ids in listOf(indexedThirdPerson, linearThirdPerson)) {
            assertTrue(selfHeadOnCenter.localId in ids)
            assertTrue(selfHairOnPelvis.localId in ids)
            assertTrue(selfBodyOnCenter.localId in ids)
        }

        // SHOW_ALL in mouselook: self rigged head/hair stay visible.
        val (indexedShowAll, linearShowAll) = collectBoth(showAll, isMouselook = true)
        for (ids in listOf(indexedShowAll, linearShowAll)) {
            assertTrue(selfHeadOnCenter.localId in ids)
            assertTrue(selfHairOnPelvis.localId in ids)
            assertTrue(selfBodyOnCenter.localId in ids)
        }

        // isolatedLocalId overrides HIDE_HEAD_ONLY even for self head-rigged mesh in mouselook.
        val (indexedIsolated, linearIsolated) = collectBoth(isolatedHead, isMouselook = true)
        for (ids in listOf(indexedIsolated, linearIsolated)) {
            assertTrue(selfHeadOnCenter.localId in ids)
            assertFalse(selfBodyOnCenter.localId in ids)
        }
    }

    @Test
    fun backgroundFramePrepWorkerInvalidatesCacheWhenMeshDecodeVersionAdvances() {
        val cam = Vec3(128f, 128f, 25f)
        val filter = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)
        val prepared = BackgroundFramePrepWorker.PreparedScene(
            sceneVersion = 10L,
            camPos = cam,
            drawDistanceMeters = 128f,
            isMouselook = true,
            filter = filter,
            selfLocalId = 1L,
            meshDecodeVersion = 5L,
            culling = SceneCullingResult(emptyList(), 0, 0, 0, emptySet()),
        )
        assertTrue(prepared.matches(10L, cam, 128f, true, filter, 1L, meshDecodeVersion = 5L))
        assertFalse(prepared.matches(10L, cam, 128f, true, filter, 1L, meshDecodeVersion = 6L))

        val selfAv = avatar(localId = 1L)
        val headMeshId = UUID(20L, 1L)
        val selfHead = meshAttachment(localId = 10L, parentId = selfAv.localId, meshAssetId = headMeshId, attachmentPoint = 40)
        val scene = SceneStore().apply {
            putForTest(selfAv)
            putForTest(selfHead)
        }
        val worker = BackgroundFramePrepWorker("test-head-rigged-prep")
        try {
            worker.schedule(
                scene = scene,
                camPos = cam,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfAv.localId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                meshDecodeVersion = 1L,
                isHeadRiggedMesh = { it == headMeshId },
            )
            assertTrue(worker.awaitIdleForTest(2_000L))
            val fresh = worker.consumeIfFresh(
                sceneVersion = scene.structuralVersion,
                camPos = cam,
                drawDistanceMeters = 128f,
                isMouselook = true,
                filter = filter,
                selfLocalId = selfAv.localId,
                meshDecodeVersion = 1L,
            )
            assertNotNull("Expected prepared scene to be consumable at matching meshDecodeVersion", fresh)
            assertFalse(
                "Background worker must forward isHeadRiggedMesh and hide self head-rigged mesh",
                fresh!!.candidates.any { it.obj.localId == selfHead.localId },
            )

            // Reschedule at version 1 and verify consumeIfFresh rejects version 2.
            worker.schedule(
                scene = scene,
                camPos = cam,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfAv.localId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                meshDecodeVersion = 1L,
                isHeadRiggedMesh = { false },
            )
            assertTrue(worker.awaitIdleForTest(2_000L))
            assertNull(
                "Advancing meshDecodeVersion must invalidate cached prepared scene",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = cam,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = filter,
                    selfLocalId = selfAv.localId,
                    meshDecodeVersion = 2L,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }
}
