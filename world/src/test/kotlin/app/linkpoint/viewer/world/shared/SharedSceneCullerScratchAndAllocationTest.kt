package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

class SharedSceneCullerScratchAndAllocationTest {

    private fun buildRichScene(): Triple<SceneStore, List<SimObject>, UUID> {
        val scene = SceneStore()
        val all = ArrayList<SimObject>()
        val selfAvatarId = UUID(0x1111L, 1L)

        // Self avatar at (128, 128, 25)
        val selfAv = SimObject(
            localId = 1L,
            fullId = selfAvatarId,
            pcode = PCode.AVATAR,
            position = Vec3(128f, 128f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(selfAv)
        all += selfAv

        val selfHeadMeshId = UUID(0x2222L, 10L)
        val selfHeadAtt = SimObject(
            localId = 10L,
            fullId = UUID(0x2222L, 11L),
            parentId = 1L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.7f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.3f, 0.3f, 0.3f),
            attachmentPoint = 2, // skull
            sculpt = SculptInfo(selfHeadMeshId, type = 5),
        )
        scene.putForTest(selfHeadAtt)
        all += selfHeadAtt

        // Visible avatar in front (+Y)
        val frontAv = SimObject(
            localId = 2L,
            fullId = UUID(0x1111L, 2L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 148f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(frontAv)
        all += frontAv

        val frontAtt = SimObject(
            localId = 20L,
            fullId = UUID(0x2222L, 20L),
            parentId = 2L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.4f, 0.4f, 0.4f),
            attachmentPoint = 1,
        )
        scene.putForTest(frontAtt)
        all += frontAtt

        // Behind-camera avatar (-Y, beyond 8m near guard) -> reflection-only when probe/mirror covers it
        val rearAv = SimObject(
            localId = 3L,
            fullId = UUID(0x1111L, 3L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 108f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(rearAv)
        all += rearAv

        val rearAtt = SimObject(
            localId = 30L,
            fullId = UUID(0x2222L, 30L),
            parentId = 3L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.4f, 0.4f, 0.4f),
            attachmentPoint = 1,
        )
        scene.putForTest(rearAtt)
        all += rearAtt

        // Distant avatar beyond draw distance -> culled
        val farAv = SimObject(
            localId = 4L,
            fullId = UUID(0x1111L, 4L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 250f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(farAv)
        all += farAv

        // World prims/meshes: visible, tiny size-culled, rear reflection-only, distant
        val visiblePrim = SimObject(
            localId = 100L,
            fullId = UUID(0x3333L, 100L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 155f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 2f, 2f),
        )
        val tinyPrim = SimObject(
            localId = 101L,
            fullId = UUID(0x3333L, 101L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 190f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.05f, 0.05f),
        )
        val rearWall = SimObject(
            localId = 102L,
            fullId = UUID(0x3333L, 102L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 110f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(4f, 0.5f, 4f),
        )
        val farPrim = SimObject(
            localId = 103L,
            fullId = UUID(0x3333L, 103L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 245f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        // Animesh root + offset mesh child
        val animeshRoot = SimObject(
            localId = 200L,
            fullId = UUID(0x4444L, 200L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 160f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1.5f, 1.5f, 2.0f),
            sculpt = SculptInfo(UUID(0x4444L, 201L), type = 5),
            isAnimesh = true,
        )
        val animeshChild = SimObject(
            localId = 201L,
            fullId = UUID(0x4444L, 202L),
            parentId = 200L,
            pcode = PCode.PRIM,
            position = Vec3(0.5f, 0.5f, 0.5f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.8f, 0.8f, 0.8f),
            sculpt = SculptInfo(UUID(0x4444L, 203L), type = 5),
        )
        for (o in listOf(visiblePrim, tinyPrim, rearWall, farPrim, animeshRoot, animeshChild)) {
            scene.putForTest(o)
            all += o
        }

        return Triple(scene, all, selfAvatarId)
    }

    @Test
    fun `reused Scratch matches fresh calls across both overloads with reflections, mouselook, and size culling`() {
        val (scene, all, selfAvatarId) = buildRichScene()
        val eye = Vec3(128f, 128f, 27f)
        val mainCuller = FrustumCuller.fromCamera(
            CameraPose(eye = eye, center = Vec3(128f, 160f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val rearCuller = FrustumCuller.fromCamera(
            CameraPose(eye = eye, center = Vec3(128f, 96f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val probeVolume = LocalProbeCullingVolume(probeLocalId = 999L, center = Vec3(128f, 115f, 25f), radiusMeters = 20f)
        val scratch = SharedSceneCuller.Scratch()
        val filter = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)
        val headMeshId = UUID(0x2222L, 10L)

        // Run multiple passes with varying configurations reusing the exact same Scratch.
        val configs = listOf(
            Triple(false, 0f, false),
            Triple(true, 6f, true),
            Triple(false, 6f, true),
            Triple(true, 0f, false),
        )
        for ((mouselook, minPx, withReflections) in configs) {
            val refl = if (withReflections) rearCuller else null
            val probe = if (withReflections) probeVolume else null

            val listFresh = SharedSceneCuller.collectCandidates(
                all = all,
                scene = scene,
                camX = eye.x,
                camY = eye.y,
                camZ = eye.z,
                drawDistanceMeters = 96f,
                culler = mainCuller,
                filter = filter,
                selfLocalId = 1L,
                isMouselook = mouselook,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = minPx,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                isHeadRiggedMesh = { it == headMeshId },
                reflectionCuller = refl,
                localProbeVolume = probe,
                scratch = null,
            )
            val listReused = SharedSceneCuller.collectCandidates(
                all = all,
                scene = scene,
                camX = eye.x,
                camY = eye.y,
                camZ = eye.z,
                drawDistanceMeters = 96f,
                culler = mainCuller,
                filter = filter,
                selfLocalId = 1L,
                isMouselook = mouselook,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = minPx,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                isHeadRiggedMesh = { it == headMeshId },
                reflectionCuller = refl,
                localProbeVolume = probe,
                scratch = scratch,
            )
            assertEquals(listFresh, listReused)

            val indexedFresh = SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = eye.x,
                camY = eye.y,
                camZ = eye.z,
                drawDistanceMeters = 96f,
                culler = mainCuller,
                filter = filter,
                selfLocalId = 1L,
                isMouselook = mouselook,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = minPx,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                isHeadRiggedMesh = { it == headMeshId },
                reflectionCuller = refl,
                localProbeVolume = probe,
                scratch = null,
            )
            val indexedReused = SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = eye.x,
                camY = eye.y,
                camZ = eye.z,
                drawDistanceMeters = 96f,
                culler = mainCuller,
                filter = filter,
                selfLocalId = 1L,
                isMouselook = mouselook,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = minPx,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                isHeadRiggedMesh = { it == headMeshId },
                reflectionCuller = refl,
                localProbeVolume = probe,
                scratch = scratch,
            )
            assertEquals(indexedFresh, indexedReused)
            assertEquals(
                listReused.candidates.map { it.obj.localId to it.reflectionOnly }.toSet(),
                indexedReused.candidates.map { it.obj.localId to it.reflectionOnly }.toSet(),
            )
            for (candidates in listOf(listReused.candidates, indexedReused.candidates)) {
                for (i in 1 until candidates.size) {
                    val prev = candidates[i - 1]
                    val curr = candidates[i]
                    assertTrue(
                        "Candidates must be sorted by (priorityTier, distSq): prev=$prev curr=$curr",
                        prev.priorityTier < curr.priorityTier ||
                            (prev.priorityTier == curr.priorityTier && prev.distSq <= curr.distSq),
                    )
                }
            }
            assertEquals(listReused.culledAvatarIds, indexedReused.culledAvatarIds)
        }
    }

    @Test
    fun `culledAvatarIds returns emptySet singleton when no avatars are culled`() {
        val scene = SceneStore()
        val av = SimObject(
            localId = 1L,
            fullId = UUID(0x1L, 1L),
            pcode = PCode.AVATAR,
            position = Vec3(128f, 130f, 25f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(av)
        val scratch = SharedSceneCuller.Scratch()

        val listResult = SharedSceneCuller.collectCandidates(
            all = listOf(av),
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 64f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = 1L,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
        )
        val indexedResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 25f,
            drawDistanceMeters = 64f,
            culler = null,
            filter = RenderDebugFilter(),
            selfLocalId = 1L,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            scratch = scratch,
        )

        assertSame(emptySet<Long>(), listResult.culledAvatarIds)
        assertSame(emptySet<Long>(), indexedResult.culledAvatarIds)
    }

    @Test
    fun `reused Scratch returns fresh snapshot collections and clears internal buffers after each pass`() {
        val (scene, all, selfAvatarId) = buildRichScene()
        val eye = Vec3(128f, 128f, 27f)
        val mainCuller = FrustumCuller.fromCamera(
            CameraPose(eye = eye, center = Vec3(128f, 160f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val rearCuller = FrustumCuller.fromCamera(
            CameraPose(eye = eye, center = Vec3(128f, 96f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val scratch = SharedSceneCuller.Scratch()

        val first = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = eye.x,
            camY = eye.y,
            camZ = eye.z,
            drawDistanceMeters = 96f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = 1L,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfAvatarId,
            reflectionCuller = rearCuller,
            scratch = scratch,
        )
        assertTrue("Expected internal visibleWorld scratch to be cleared", scratch.visibleWorld.isEmpty())
        assertTrue("Expected internal visibleReflectionWorld scratch to be cleared", scratch.visibleReflectionWorld.isEmpty())
        assertTrue("Expected internal mainWorldIds scratch to be cleared", scratch.mainWorldIds.isEmpty())
        assertTrue("Expected internal reflectionOnlyAvatarIds scratch to be cleared", scratch.reflectionOnlyAvatarIds.isEmpty())

        val second = SharedSceneCuller.collectCandidates(
            all = all,
            scene = scene,
            camX = eye.x,
            camY = eye.y,
            camZ = eye.z,
            drawDistanceMeters = 96f,
            culler = mainCuller,
            filter = RenderDebugFilter(),
            selfLocalId = 1L,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            selfAvatarId = selfAvatarId,
            reflectionCuller = rearCuller,
            scratch = scratch,
        )
        assertTrue("Expected internal reflectionOnlyAvatarIds scratch to be cleared", scratch.reflectionOnlyAvatarIds.isEmpty())
        assertNotSame(first.candidates, second.candidates)
        assertNotSame(first.culledAvatarIds, second.culledAvatarIds)
        assertTrue("Expected non-empty culledAvatarIds for snapshot isolation check", first.culledAvatarIds.isNotEmpty())
    }

    @Test
    fun `culled deep linksets incur zero per-hop worldTransform allocations`() {
        val mxBean = ManagementFactory.getThreadMXBean()
        if (mxBean !is com.sun.management.ThreadMXBean ||
            !mxBean.isThreadAllocatedMemorySupported ||
            !mxBean.isThreadAllocatedMemoryEnabled
        ) {
            return
        }

        fun buildCulledLinksetScene(chainDepth: Int, count: Int): Pair<SceneStore, List<SimObject>> {
            val scene = SceneStore()
            val leaves = ArrayList<SimObject>(count)
            val rot = Quat(0f, 0f, sin(0.25f), cos(0.25f))
            // Keep parent IDs inside JVM LongCache (1..127) so ConcurrentHashMap<Long, SimObject>
            // lookups do not box Long keys and any delta strictly reflects Pair/Vec3/Quat allocations.
            val sharedChainCount = 20
            val chainTailIds = LongArray(sharedChainCount)
            var nextParentId = 1L
            if (chainDepth > 1) {
                for (c in 0 until sharedChainCount) {
                    var parentId = 0L
                    for (d in 0 until chainDepth - 1) {
                        val id = nextParentId++
                        val pos = if (d == 0) Vec3(128f + (c % 10), 80f - (c / 10), 25f) else Vec3(0.1f, 0.1f, 0.1f)
                        scene.putForTest(
                            SimObject(
                                localId = id,
                                fullId = UUID(0x7000L, id),
                                parentId = parentId,
                                pcode = PCode.PRIM,
                                position = pos,
                                rotation = rot,
                                scale = Vec3(0.5f, 0.5f, 0.5f),
                            ),
                        )
                        parentId = id
                    }
                    chainTailIds[c] = parentId
                }
            }
            for (i in 0 until count) {
                val id = 1_000L + i
                val parentId = if (chainDepth > 1) chainTailIds[i % sharedChainCount] else 0L
                val pos = if (chainDepth > 1) Vec3(0.1f, 0.1f, 0.1f) else Vec3(128f + (i % 10), 80f - (i / 10), 25f)
                val leaf = SimObject(
                    localId = id,
                    fullId = UUID(0x7000L, id),
                    parentId = parentId,
                    pcode = PCode.PRIM,
                    position = pos,
                    rotation = rot,
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                )
                scene.putForTest(leaf)
                leaves += leaf
            }
            return scene to leaves
        }

        val count = 200
        val (shallowScene, shallowLeaves) = buildCulledLinksetScene(chainDepth = 1, count = count)
        val (deepScene, deepLeaves) = buildCulledLinksetScene(chainDepth = 4, count = count)
        val eye = Vec3(128f, 128f, 27f)
        val culler = FrustumCuller.fromCamera(
            CameraPose(eye = eye, center = Vec3(128f, 160f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val filter = RenderDebugFilter()
        val scratch = SharedSceneCuller.Scratch()
        val tid = Thread.currentThread().threadId()

        fun runListPass(scene: SceneStore, objects: List<SimObject>) {
            val res = SharedSceneCuller.collectCandidates(
                all = objects,
                scene = scene,
                camX = eye.x,
                camY = eye.y,
                camZ = eye.z,
                drawDistanceMeters = 128f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                minScreenSizePx = 4f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                scratch = scratch,
            )
            assertEquals(0, res.candidates.size)
            assertSame(emptySet<Long>(), res.culledAvatarIds)
        }

        // Warm up both paths so JIT compilation does not skew the measured pass.
        repeat(60) {
            runListPass(shallowScene, shallowLeaves)
            runListPass(deepScene, deepLeaves)
        }

        val beforeShallow = mxBean.getThreadAllocatedBytes(tid)
        runListPass(shallowScene, shallowLeaves)
        val shallowBytes = mxBean.getThreadAllocatedBytes(tid) - beforeShallow

        val beforeDeep = mxBean.getThreadAllocatedBytes(tid)
        runListPass(deepScene, deepLeaves)
        val deepBytes = mxBean.getThreadAllocatedBytes(tid) - beforeDeep

        // Pre-cull worldTransform on 200 depth-4 linksets would allocate >50 KB more than depth-1.
        // With worldPosition, depth-4 allocates no extra per-hop Pair/Vec3/Quat objects.
        assertTrue(
            "Expected zero per-hop transform allocations for culled linksets " +
                "(shallow=${shallowBytes}B, deep=${deepBytes}B)",
            deepBytes <= shallowBytes + 2_048L && deepBytes < 16_384L,
        )
    }
}
