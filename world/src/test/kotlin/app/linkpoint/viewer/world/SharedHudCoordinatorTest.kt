package app.linkpoint.viewer.world

import android.graphics.Rect
import android.view.View
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.HudPick
import app.linkpoint.core.scene.HudPickPrim
import app.linkpoint.core.scene.HudPrimPlacement
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.MeshLod
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.WorldHapticCue
import app.linkpoint.viewer.world.shared.HudTapOutcome
import app.linkpoint.viewer.world.shared.SharedHudControlCoordinator
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedViewportPickCoordinator
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import app.linkpoint.viewer.world.shared.SharedWornHudTracker
import app.linkpoint.viewer.world.shared.resolveEffectiveHudClickAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedHudCoordinatorTest {

    private data class RecordedTouch(
        val phase: String,
        val localId: Long,
        val faceIndex: Int,
        val position: Vec3,
        val uv: Vec3,
        val st: Vec3,
        val normal: Vec3 = Vec3.ZERO,
        val binormal: Vec3 = Vec3.ZERO,
    )

    private fun quadMeshFace(faceIndex: Int): MeshFace = MeshFace(
        faceIndex = faceIndex,
        positions = floatArrayOf(
            0f, -0.5f, -0.5f,
            0f, 0.5f, -0.5f,
            0f, 0.5f, 0.5f,
            0f, -0.5f, 0.5f,
        ),
        normals = floatArrayOf(
            -1f, 0f, 0f,
            -1f, 0f, 0f,
            -1f, 0f, 0f,
            -1f, 0f, 0f,
        ),
        uvs = floatArrayOf(
            0f,
            0f,
            1f,
            0f,
            1f,
            1f,
            0f,
            1f,
        ),
        indices = intArrayOf(0, 1, 2, 0, 2, 3),
    )

    // ---- 1. Sparse appearancesFor & ST calculation via HudLayout.pick ----

    @Test
    fun `appearancesFor builds sparse list indexed by faceIndex so HudLayout pick computes exact ST`() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        val face3Appearance = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 2.0f,
            repeatV = 3.0f,
            glow = 0f,
            offsetU = 0.25f,
            offsetV = -0.15f,
            rotation = 0f,
        )
        val defaultAppearance = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1.0f,
            repeatV = 1.0f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
        )
        val textures = TextureEntry(
            default = defaultAppearance,
            faces = mapOf(3 to face3Appearance),
        )
        val hudRoot = SimObject(
            localId = 100L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.1f, 0.5f, 0.5f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
            textures = textures,
        )
        scene.putForTest(hudRoot)

        val sparseFace = quadMeshFace(faceIndex = 3)
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (id == meshId) LlMesh.Decoded(lod = lod, faces = listOf(sparseFace), hasSkin = false, skin = null) else null
            },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val sparseAppearances = coordinator.appearancesFor(hudRoot, listOf(sparseFace))
        assertEquals(4, sparseAppearances.size)
        assertNull(sparseAppearances[0])
        assertNull(sparseAppearances[1])
        assertNull(sparseAppearances[2])
        assertEquals(face3Appearance, sparseAppearances[3])

        val hit = coordinator.pickHud(
            hudRootId = 100L,
            transform = HudLayoutTransform(),
            x = 500f,
            y = 500f,
            viewWidth = 1000,
            viewHeight = 1000,
        )
        assertNotNull("Expected center ray to pick sparse face 3", hit)
        assertEquals(3, hit!!.pick.faceIndex)
        val expectedUv = HudLayout.stCoords(hit.pick.st.x, hit.pick.st.y, face3Appearance)
        assertEquals(expectedUv.x, hit.pick.uv.x, 1e-4f)
        assertEquals(expectedUv.y, hit.pick.uv.y, 1e-4f)
        assertEquals(-1f, hit.pick.normal.x, 1e-4f)
        assertEquals(1f, hit.pick.binormal.z, 1e-4f)
    }

    // ---- 2. Geometry signature inside fingerprint ----

    @Test
    fun `fingerprint reflects backend geometrySignature changes without transform changes`() {
        val scene = SceneStore()
        var sigVersion = 1
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { o -> o.params.hashCode() * 31 + sigVersion },
        )

        val root = SimObject(localId = 10L, pcode = PCode.PRIM, params = PrimParams())
        val child = SimObject(localId = 11L, parentId = 10L, pcode = PCode.PRIM, params = PrimParams())
        val members = listOf(root, child)

        val fp1 = coordinator.fingerprint(root, members)
        sigVersion = 2
        val fp2 = coordinator.fingerprint(root, members)

        assertNotEquals("Fingerprint must change when backend geometrySignature changes", fp1, fp2)
    }

    @Test
    fun `fingerprint changes when rootObj attachmentPoint changes without transform or geometry changes`() {
        val scene = SceneStore()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val rootTopLeft = SimObject(
            localId = 10L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            params = PrimParams(),
        )
        val rootBottomRight = rootTopLeft.copy(attachmentPoint = AttachmentPoint.HUD_BOTTOM_RIGHT)
        val child = SimObject(localId = 11L, parentId = 10L, pcode = PCode.PRIM, params = PrimParams())

        val fpTopLeft = coordinator.fingerprint(rootTopLeft, listOf(rootTopLeft, child))
        val fpBottomRight = coordinator.fingerprint(rootBottomRight, listOf(rootBottomRight, child))

        assertNotEquals("Fingerprint must change when rootObj.attachmentPoint changes", fpTopLeft, fpBottomRight)
    }

    @Test
    fun `reattaching HUD to a new corner updates pickHud virtualNodes projectedHoverLabels and activateVirtualPrim`() {
        val scene = SceneStore()
        val hudId = 250L
        val rootTopLeft = SimObject(
            localId = hudId,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
            text = "Status",
            textColor = 0xFFFFFFFF.toInt(),
        )
        scene.putForTest(rootTopLeft)

        val touches = ArrayList<RecordedTouch>()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("tap", localId, faceIndex, position, uv, st, normal, binormal)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val placements = listOf(HudPrimPlacement(rootTopLeft, Vec3.ZERO, Quat.IDENTITY))
        val extents = HudLayout.extents(placements)!!
        coordinator.publishSnapshots(listOf(hudId)) { id -> if (id == hudId) placements to extents else null }

        // Initial corner: HUD_TOP_LEFT -> anchored at (0, 0) in 1000x1000 viewport, spanning [0..100, 0..100]
        val initialHit = coordinator.pickHud(hudId, HudLayoutTransform(), 50f, 50f, 1000, 1000)
        assertNotNull("Expected pickHud to hit at HUD_TOP_LEFT", initialHit)
        assertEquals(AttachmentPoint.HUD_TOP_LEFT, initialHit!!.point.id)
        assertNull(coordinator.pickHud(hudId, HudLayoutTransform(), 950f, 950f, 1000, 1000))

        val initialNodes = coordinator.virtualNodes(listOf(hudId), { HudLayoutTransform() }, 1000, 1000)
        assertEquals(1, initialNodes.size)
        assertTrue("Expected initial virtual node in top-left quadrant", initialNodes[0].centerXPx < 500f && initialNodes[0].centerYPx < 500f)

        val initialLabels = coordinator.projectedHoverLabels(listOf(hudId), { HudLayoutTransform() }, 1000, 1000)
        assertEquals(1, initialLabels.size)
        assertTrue("Expected initial hover label in top-left quadrant", initialLabels[0].screenX < 500f && initialLabels[0].screenY < 500f)

        // Move worn HUD to HUD_BOTTOM_RIGHT without republishing snapshots yet (one-frame race window)
        val rootBottomRight = rootTopLeft.copy(attachmentPoint = AttachmentPoint.HUD_BOTTOM_RIGHT)
        scene.putForTest(rootBottomRight)

        assertEquals(AttachmentPoint.HUD_BOTTOM_RIGHT, coordinator.snapshotFor(hudId)?.rootObj?.attachmentPoint)

        // pickHud must now miss the old corner and hit the new corner
        assertNull("Old HUD_TOP_LEFT corner must no longer pick after reattach", coordinator.pickHud(hudId, HudLayoutTransform(), 50f, 50f, 1000, 1000))
        val movedHit = coordinator.pickHud(hudId, HudLayoutTransform(), 950f, 950f, 1000, 1000)
        assertNotNull("Expected pickHud to hit at new HUD_BOTTOM_RIGHT corner", movedHit)
        assertEquals(AttachmentPoint.HUD_BOTTOM_RIGHT, movedHit!!.point.id)

        // virtualNodes must project to bottom-right quadrant
        val movedNodes = coordinator.virtualNodes(listOf(hudId), { HudLayoutTransform() }, 1000, 1000)
        assertEquals(1, movedNodes.size)
        assertTrue("Expected moved virtual node in bottom-right quadrant", movedNodes[0].centerXPx > 500f && movedNodes[0].centerYPx > 500f)

        // projectedHoverLabels must project to bottom-right quadrant
        val movedLabels = coordinator.projectedHoverLabels(listOf(hudId), { HudLayoutTransform() }, 1000, 1000)
        assertEquals(1, movedLabels.size)
        assertTrue("Expected moved hover label in bottom-right quadrant", movedLabels[0].screenX > 500f && movedLabels[0].screenY > 500f)

        // activateVirtualPrim at new corner must use HUD_BOTTOM_RIGHT touch position and ray-pick hit
        val activated = coordinator.activateVirtualPrim(
            visibleIds = listOf(hudId),
            transformFor = { HudLayoutTransform() },
            localId = hudId,
            centerX = 950f,
            centerY = 950f,
            viewWidth = 1000,
            viewHeight = 1000,
        )
        assertTrue(activated)
        assertEquals(1, touches.size)
        val expectedPos = HudLayout.touchPosition(
            AttachmentPoint.of(AttachmentPoint.HUD_BOTTOM_RIGHT)!!,
            950f,
            950f,
            1000f,
            1000f,
        )
        assertEquals(expectedPos.x, touches[0].position.x, 1e-4f)
        assertEquals(expectedPos.y, touches[0].position.y, 1e-4f)
        assertEquals(expectedPos.z, touches[0].position.z, 1e-4f)
        assertNotEquals("Expected ray-picked surface normal at new corner", Vec3.ZERO, touches[0].normal)

        // Transient detach race: scene.get(hudId) == null falls back safely to cached snapshot without throwing
        scene.clear()
        val fallbackSnap = coordinator.snapshotFor(hudId)
        assertNotNull("snapshotFor must fall back to cached snapshot when scene.get returns null", fallbackSnap)
        assertEquals(AttachmentPoint.HUD_TOP_LEFT, fallbackSnap!!.rootObj.attachmentPoint)
    }

    // ---- 3. Permanent asset failure gating ----

    @Test
    fun `isPermanentAssetFailure distinguishes permanently failed meshes and sculpts from pending assets`() {
        val scene = SceneStore()
        val failedMeshId = UUID.randomUUID()
        val pendingMeshId = UUID.randomUUID()
        val failedSculptId = UUID.randomUUID()
        val pendingSculptId = UUID.randomUUID()

        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { it == failedMeshId },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { it == failedSculptId },
            lodFactorProvider = { 2.0f },
            geometrySignature = { 0 },
        )

        val failedMeshObj = SimObject(localId = 1L, sculpt = SculptInfo(failedMeshId, 5))
        val pendingMeshObj = SimObject(localId = 2L, sculpt = SculptInfo(pendingMeshId, 5))
        val failedSculptObj = SimObject(localId = 3L, sculpt = SculptInfo(failedSculptId, 1))
        val pendingSculptObj = SimObject(localId = 4L, sculpt = SculptInfo(pendingSculptId, 1))
        val regularPrim = SimObject(localId = 5L, pcode = PCode.PRIM)

        assertTrue(coordinator.isPermanentAssetFailure(failedMeshObj))
        assertFalse(coordinator.isPermanentAssetFailure(pendingMeshObj))
        assertTrue(coordinator.isPermanentAssetFailure(failedSculptObj))
        assertFalse(coordinator.isPermanentAssetFailure(pendingSculptObj))
        assertFalse(coordinator.isPermanentAssetFailure(regularPrim))
    }

    // ---- 4. Dynamic MeshLod selection ----

    @Test
    fun `selectMeshLodName and cpuFacesFor use dynamic MeshLod with meshRadius and lodFactorProvider`() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        var currentLodFactor = 0.5f
        val requestedLods = ArrayList<String>()

        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (id == meshId) {
                    requestedLods += lod
                    LlMesh.Decoded(lod = lod, faces = listOf(quadMeshFace(0)), hasSkin = false, skin = null)
                } else {
                    null
                }
            },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { currentLodFactor },
            geometrySignature = { 0 },
        )

        val meshObj = SimObject(
            localId = 42L,
            pcode = PCode.PRIM,
            scale = Vec3(0.2f, 0.4f, 0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )

        val expectedLow = MeshLod.selectLodName(0f, SharedWorldPickingSupport.meshRadius(meshObj), 0.5f)
        assertEquals(expectedLow, coordinator.selectMeshLodName(meshObj))
        assertNotNull(coordinator.cpuFacesFor(meshObj))

        currentLodFactor = 3.0f
        val expectedHigh = MeshLod.selectLodName(0f, SharedWorldPickingSupport.meshRadius(meshObj), 3.0f)
        assertEquals(expectedHigh, coordinator.selectMeshLodName(meshObj))
        assertNotNull(coordinator.cpuFacesFor(meshObj))

        assertEquals(listOf(expectedLow, expectedHigh), requestedLods)

        val avatarObj = SimObject(localId = 99L, pcode = PCode.AVATAR)
        assertNull("Avatars must not produce HUD CPU faces", coordinator.cpuFacesFor(avatarObj))
    }

    @Test
    fun `cpuFacesFor applies planar UV projection to HUD meshes and sculpts while preserving non-planar UVs`() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        val sculptId = UUID.randomUUID()
        val rawMeshFaces = listOf(quadMeshFace(0))
        val sculptImg = J2kImage(
            width = 16,
            height = 16,
            components = 3,
            data = ByteArray(16 * 16 * 3) { i -> ((i * 23) and 0xFF).toByte() },
        )

        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (id == meshId) LlMesh.Decoded(lod = lod, faces = rawMeshFaces, hasSkin = false, skin = null) else null
            },
            hasMeshFailure = { false },
            requestSculpt = { it == sculptId },
            peekSculpt = { if (it == sculptId) sculptImg else null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { 0 },
        )

        val scale = Vec3(0.05f, 0.8f, 0.3f)
        val defaultTe = TextureEntry(
            FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_DEFAULT,
            ),
            emptyMap(),
        )
        val planarTe = TextureEntry(
            FaceAppearance(
                textureId = FaceAppearance.NULL_ID,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                texGen = FaceAppearance.TEX_GEN_PLANAR,
            ),
            emptyMap(),
        )

        // Non-planar HUD mesh returns rawFaces directly without extra allocations.
        val nonPlanarMeshObj = SimObject(
            localId = 101L,
            pcode = PCode.PRIM,
            scale = scale,
            sculpt = SculptInfo(assetId = meshId, type = 5),
            textures = defaultTe,
        )
        assertSame(rawMeshFaces, coordinator.cpuFacesFor(nonPlanarMeshObj))

        // Planar HUD mesh applies PlanarUvProjector.
        val planarMeshObj = nonPlanarMeshObj.copy(localId = 102L, textures = planarTe)
        val actualPlanarMesh = coordinator.cpuFacesFor(planarMeshObj)!!
        val expectedPlanarMesh = PlanarUvProjector.applyIfNeeded(rawMeshFaces, scale, planarTe)
        assertEquals(expectedPlanarMesh.size, actualPlanarMesh.size)
        for (i in expectedPlanarMesh.single().uvs.indices) {
            assertEquals(expectedPlanarMesh.single().uvs[i], actualPlanarMesh.single().uvs[i], 1e-5f)
        }

        // Non-planar HUD sculpt preserves Sculpt.build UVs.
        val nonPlanarSculptObj = SimObject(
            localId = 103L,
            pcode = PCode.PRIM,
            scale = scale,
            sculpt = SculptInfo(assetId = sculptId, type = 1),
            textures = defaultTe,
        )
        val rawSculpt = Sculpt.build(sculptImg, 1)
        val actualDefaultSculpt = coordinator.cpuFacesFor(nonPlanarSculptObj)!!
        for (i in rawSculpt.uvs.indices) {
            assertEquals(rawSculpt.uvs[i], actualDefaultSculpt.single().uvs[i], 1e-5f)
        }

        // Planar HUD sculpt applies PlanarUvProjector.
        val planarSculptObj = nonPlanarSculptObj.copy(localId = 104L, textures = planarTe)
        val actualPlanarSculpt = coordinator.cpuFacesFor(planarSculptObj)!!
        val expectedPlanarSculpt = PlanarUvProjector.applyIfNeeded(listOf(rawSculpt), scale, planarTe).single()
        for (i in expectedPlanarSculpt.uvs.indices) {
            assertEquals(expectedPlanarSculpt.uvs[i], actualPlanarSculpt.single().uvs[i], 1e-5f)
        }
    }

    // ---- 5. TalkBack virtualNodes formatting, HUD button role, and activateVirtualPrim fallback ----

    @Test
    fun `virtualNodes formats TalkBack labels with knownName hoverText rootLabel link suffix and HUD button role`() {
        val scene = SceneStore()
        val rootUuid = UUID.randomUUID()
        val childUuid = UUID.randomUUID()
        val names = mapOf(
            rootUuid to "Dance HUD",
            childUuid to "Stop",
        )
        val root = SimObject(
            localId = 200L,
            fullId = rootUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.3f, 0.2f),
            text = "Main Menu",
        )
        val child = SimObject(
            localId = 201L,
            fullId = childUuid,
            parentId = 200L,
            pcode = PCode.PRIM,
            position = Vec3(0f, -0.1f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            text = "All Animations",
        )
        scene.putForTest(root)
        scene.putForTest(child)

        val touches = ArrayList<RecordedTouch>()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = names::get,
            touchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("tap", localId, faceIndex, position, uv, st, normal, binormal)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { 0 },
        )

        val placements = listOf(
            HudPrimPlacement(root, Vec3.ZERO, Quat.IDENTITY),
            HudPrimPlacement(child, Vec3(0f, -0.1f, 0f), Quat.IDENTITY),
        )
        val extents = HudLayout.extents(placements)!!
        coordinator.publishSnapshots(listOf(200L)) { id -> if (id == 200L) placements to extents else null }

        val nodes = coordinator.virtualNodes(
            visibleIds = listOf(200L),
            transformFor = { HudLayoutTransform() },
            viewWidth = 1080,
            viewHeight = 1920,
        )
        assertEquals(2, nodes.size)
        val byId = nodes.associateBy { it.localId }
        assertEquals("Dance HUD: Main Menu (Dance HUD, Link 1)", byId[200L]!!.label)
        assertEquals("Stop: All Animations (Dance HUD, Link 2)", byId[201L]!!.label)
        assertEquals("HUD button", byId[200L]!!.roleDescription)
        assertEquals("HUD button", byId[201L]!!.roleDescription)

        // Verify activateVirtualPrim fallback uses HudLayout.stCoords when mesh geometry is streaming
        val meshAssetId = UUID.randomUUID()
        val face0 = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 2f,
            repeatV = 0.5f,
            glow = 0f,
            offsetU = 0.1f,
            offsetV = -0.2f,
        )
        val streamingMeshPrim = SimObject(
            localId = 202L,
            parentId = 200L,
            pcode = PCode.PRIM,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
            sculpt = SculptInfo(meshAssetId, 5),
            textures = TextureEntry(default = face0, faces = emptyMap()),
        )
        scene.putForTest(streamingMeshPrim)
        val streamingPlacements = listOf(
            HudPrimPlacement(root, Vec3.ZERO, Quat.IDENTITY),
            HudPrimPlacement(streamingMeshPrim, Vec3.ZERO, Quat.IDENTITY),
        )
        coordinator.publishSnapshots(listOf(200L)) { streamingPlacements to HudLayout.extents(streamingPlacements) }

        val activated = coordinator.activateVirtualPrim(
            visibleIds = listOf(200L),
            transformFor = { HudLayoutTransform() },
            localId = 202L,
            centerX = 540f,
            centerY = 960f,
            viewWidth = 1080,
            viewHeight = 1920,
        )
        assertTrue(activated)
        assertEquals(1, touches.size)
        assertEquals(202L, touches[0].localId)
        assertEquals(0, touches[0].faceIndex)
        assertEquals(Vec3(0.5f, 0.5f, 0f), touches[0].st)
        val expectedFallbackUv = HudLayout.stCoords(0.5f, 0.5f, face0)
        assertEquals(expectedFallbackUv.x, touches[0].uv.x, 1e-4f)
        assertEquals(expectedFallbackUv.y, touches[0].uv.y, 1e-4f)
        assertEquals(Vec3.ZERO, touches[0].normal)
        assertEquals(Vec3.ZERO, touches[0].binormal)

        coordinator.clearSnapshots()
    }

    // ---- 6. SharedHudControlCoordinator unified tap guard & touch-grab lifecycle ----

    @Test
    fun `dispatchHudTap unifies visibleHudIds guard, suppresses in edit mode, and falls through on miss`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val haptics = ArrayList<WorldHapticCue>()
        var tapResult = HudTapOutcome.HANDLED
        var tapInvocations = 0

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, effect -> haptics += effect },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ ->
                tapInvocations++
                tapResult
            },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        // 1. No visible HUDs -> returns null (fall through to 3D world picking)
        assertNull(controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(0, tapInvocations)

        // 2. Visible HUD + tap hits -> returns true and triggers HUD_TAP haptic
        controls.setHudVisible(300L, true)
        assertEquals(true, controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(1, tapInvocations)
        assertEquals(listOf(WorldHapticCue.HUD_TAP), haptics)

        // 3. Visible HUD + tap misses -> returns null (fall through to 3D world picking)
        tapResult = HudTapOutcome.MISS
        assertNull(controls.dispatchHudTap(null, 10f, 10f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(2, tapInvocations)

        // 3b. Visible HUD + tap consumed no-op -> returns false with no haptic and no world fallthrough
        tapResult = HudTapOutcome.CONSUMED_NO_OP
        assertEquals(false, controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(3, tapInvocations)
        assertEquals(listOf(WorldHapticCue.HUD_TAP), haptics)

        // 4. Adjust HUD edit mode suppresses tap (returns false without calling onTap)
        controls.startEditingHud(300L)
        assertEquals(false, controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(3, tapInvocations)

        // 5. Diagnostic pick mode bypasses HUD guard (returns null)
        assertNull(controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = true))
        assertEquals(3, tapInvocations)
    }

    @Test
    fun `touch grab lifecycle streams begin update end and cancels when HUD is hidden or edited`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val touches = ArrayList<RecordedTouch>()
        val haptics = ArrayList<WorldHapticCue>()
        var invalidations = 0
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!

        val initialHit = HudPickHit(
            hudRootId = 400L,
            point = hudCenterPoint,
            pick = HudPick(401L, 2, Vec3(0f, 0.1f, 0.1f), Vec3(0.2f, 0.3f, 0f), Vec3(0.2f, 0.3f, 0f), 0.1f),
            position = Vec3(0f, 0.1f, 0.1f),
        )
        val movedHit = HudPickHit(
            hudRootId = 400L,
            point = hudCenterPoint,
            pick = HudPick(401L, 2, Vec3(0f, 0.2f, 0.2f), Vec3(0.6f, 0.7f, 0f), Vec3(0.6f, 0.7f, 0f), 0.1f),
            position = Vec3(0f, 0.2f, 0.2f),
        )
        var repickResult: HudPickHit? = movedHit

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, effect -> haptics += effect },
            focusedHudNodeProvider = {
                VirtualWorldNode(
                    virtualId = WorldSurfaceView.hudVirtualId(401L),
                    boundsInParent = Rect(0, 0, 100, 100),
                    label = "Btn",
                    roleDescription = "HUD button",
                    isHudPrim = true,
                    localId = 401L,
                    centerXPx = 50f,
                    centerYPx = 50f,
                    hitPriority = 1f,
                )
            },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> initialHit },
            pickHud = { _, _, _, _, _, _ -> repickResult },
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { localId, _, _, _, _ -> localId == 401L },
            beginTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("begin", localId, faceIndex, position, uv, st, normal, binormal)
                true
            },
            updateTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("update", localId, faceIndex, position, uv, st, normal, binormal)
            },
            endTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("end", localId, faceIndex, position, uv, st, normal, binormal)
            },
        )

        controls.setHudVisible(400L, true)
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertEquals(initialHit, controls.activeHudGrab)
        assertEquals(listOf(WorldHapticCue.HUD_TAP), haptics)

        controls.onHudGrabMove(1000, 1000, 520f, 480f)
        assertEquals(movedHit, controls.activeHudGrab)

        // Repick miss falls back to HudLayout.touchPosition and emits LSL invalid sentinels
        repickResult = null
        controls.onHudGrabUp(1000, 1000, 540f, 460f)
        assertNull(controls.activeHudGrab)

        assertEquals(listOf("begin", "update", "end"), touches.map { it.phase })
        assertEquals(401L, touches[2].localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, touches[2].faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, touches[2].uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, touches[2].st)
        assertEquals(Vec3.ZERO, touches[2].normal)
        assertEquals(Vec3.ZERO, touches[2].binormal)

        // Hiding a HUD with an active grab cancels it cleanly
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        controls.setHudVisible(400L, false)
        assertNull(controls.activeHudGrab)
        assertEquals("end", touches.last().phase)

        // Focused HUD prim activation triggers haptic
        controls.setHudVisible(400L, true)
        assertTrue(controls.activateFocusedHudPrim())
        assertTrue(invalidations > 0)
    }

    @Test
    fun `onHudPan moves compact and large HUDs by identical view-space distance`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        val compactExtents = HudLayout.extents(
            listOf(
                HudPrimPlacement(
                    SimObject(localId = 501L, scale = Vec3(0.01f, 0.05f, 0.05f)),
                    Vec3.ZERO,
                    Quat.IDENTITY,
                ),
            ),
        )!!
        val largeExtents = HudLayout.extents(
            listOf(
                HudPrimPlacement(
                    SimObject(localId = 502L, scale = Vec3(0.5f, 2.0f, 1.5f)),
                    Vec3.ZERO,
                    Quat.IDENTITY,
                ),
            ),
        )!!

        val viewHeight = 1000
        val panDx = 150f
        val panDy = -100f
        val expectedDeltaViewX = panDx / (viewHeight / 2f)
        val expectedDeltaViewY = -panDy / (viewHeight / 2f)

        controls.setHudVisible(501L, true)
        controls.setHudVisible(502L, true)

        controls.startEditingHud(501L)
        val compactBefore = HudLayout.applyMatrix(
            HudLayout.fitMatrix(compactExtents, 1f, controls.hudOffsetX, controls.hudOffsetY),
            Vec3(compactExtents.min.x, compactExtents.centreY, compactExtents.centreZ),
        )
        controls.onHudPan(panDx, panDy, viewHeight)
        val compactAfter = HudLayout.applyMatrix(
            HudLayout.fitMatrix(compactExtents, 1f, controls.hudOffsetX, controls.hudOffsetY),
            Vec3(compactExtents.min.x, compactExtents.centreY, compactExtents.centreZ),
        )

        controls.startEditingHud(502L)
        val largeBefore = HudLayout.applyMatrix(
            HudLayout.fitMatrix(largeExtents, 1f, controls.hudOffsetX, controls.hudOffsetY),
            Vec3(largeExtents.min.x, largeExtents.centreY, largeExtents.centreZ),
        )
        controls.onHudPan(panDx, panDy, viewHeight)
        val largeAfter = HudLayout.applyMatrix(
            HudLayout.fitMatrix(largeExtents, 1f, controls.hudOffsetX, controls.hudOffsetY),
            Vec3(largeExtents.min.x, largeExtents.centreY, largeExtents.centreZ),
        )

        assertEquals(expectedDeltaViewX, compactAfter.x - compactBefore.x, 1e-5f)
        assertEquals(expectedDeltaViewY, compactAfter.y - compactBefore.y, 1e-5f)
        assertEquals(compactAfter.x - compactBefore.x, largeAfter.x - largeBefore.x, 1e-5f)
        assertEquals(compactAfter.y - compactBefore.y, largeAfter.y - largeBefore.y, 1e-5f)
    }

    @Test
    fun `pickAt order matches rendered Z order for stacked thick HUDs and keeps invisible click targets pickable`() {
        val scene = SceneStore()
        val backHud = SimObject(
            localId = 601L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.4f, 0.4f),
        )
        val frontInvisibleFace = FaceAppearance(
            textureId = AvatarTextureSlots.IMG_INVISIBLE,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val frontHud = SimObject(
            localId = 602L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.4f, 0.4f),
            textures = TextureEntry(default = frontInvisibleFace, faces = emptyMap()),
        )
        scene.putForTest(backHud)
        scene.putForTest(frontHud)

        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val visibleIds = listOf(601L, 602L)
        val backSnap = coordinator.snapshotFor(601L)!!
        val frontSnap = coordinator.snapshotFor(602L)!!

        // Verify rendered Z slabs match visibleIds stacking order (602L strictly in front of 601L).
        val backFit = HudLayout.fitMatrix(
            extents = backSnap.extents,
            userScale = 1f,
            offsetH = 0f,
            offsetV = 0f,
            zOffset = 0 * SharedHudPassCoordinator.HUD_LAYER_Z_STEP,
            maxDepth = SharedHudPassCoordinator.HUD_LAYER_MAX_DEPTH,
        )
        val frontFit = HudLayout.fitMatrix(
            extents = frontSnap.extents,
            userScale = 1f,
            offsetH = 0f,
            offsetV = 0f,
            zOffset = 1 * SharedHudPassCoordinator.HUD_LAYER_Z_STEP,
            maxDepth = SharedHudPassCoordinator.HUD_LAYER_MAX_DEPTH,
        )
        val backMaxZ = HudLayout.applyMatrix(backFit, Vec3(backSnap.extents.min.x, 0f, 0f)).z
        val frontMinZ = HudLayout.applyMatrix(frontFit, Vec3(frontSnap.extents.max.x, 0f, 0f)).z
        assertTrue("Front HUD slab ($frontMinZ) must sit strictly in front of back HUD ($backMaxZ)", frontMinZ > backMaxZ)

        // Tap at viewport center must hit the front-most HUD (602L) even though its texture is IMG_INVISIBLE.
        val hit = coordinator.pickAt(
            visibleIds = visibleIds,
            transformFor = { HudLayoutTransform() },
            x = 500f,
            y = 500f,
            viewWidth = 1000,
            viewHeight = 1000,
        )
        assertNotNull("Expected center tap to pick front invisible click-catcher HUD", hit)
        assertEquals(602L, hit!!.hudRootId)
        assertEquals(602L, hit.pick.localId)
    }

    @Test
    fun `cross-prim drag stays locked to initial prim on move, release, and cancel`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val touches = ArrayList<RecordedTouch>()
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!

        val initialHit = HudPickHit(
            hudRootId = 400L,
            point = hudCenterPoint,
            pick = HudPick(401L, 2, Vec3(0f, 0.1f, 0.1f), Vec3(0.2f, 0.3f, 0f), Vec3(0.25f, 0.35f, 0f), 0.1f),
            position = Vec3(0f, 0.1f, 0.1f),
        )
        val otherPrimHit = HudPickHit(
            hudRootId = 400L,
            point = hudCenterPoint,
            pick = HudPick(402L, 5, Vec3(0f, 0.4f, 0.4f), Vec3(0.8f, 0.9f, 0f), Vec3(0.85f, 0.95f, 0f), 0.1f),
            position = Vec3(0f, 0.4f, 0.4f),
        )
        val samePrimUpdatedHit = HudPickHit(
            hudRootId = 400L,
            point = hudCenterPoint,
            pick = HudPick(401L, 3, Vec3(0f, 0.15f, 0.15f), Vec3(0.5f, 0.6f, 0f), Vec3(0.55f, 0.65f, 0f), 0.1f),
            position = Vec3(0f, 0.15f, 0.15f),
        )
        var repickResult: HudPickHit? = otherPrimHit
        val requestedTargetLocalIds = ArrayList<Long?>()

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> initialHit },
            pickHud = { _, _, _, _, _, targetLocalId ->
                requestedTargetLocalIds += targetLocalId
                repickResult
            },
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("begin", localId, faceIndex, position, uv, st, normal, binormal)
                true
            },
            updateTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("update", localId, faceIndex, position, uv, st, normal, binormal)
            },
            endTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("end", localId, faceIndex, position, uv, st, normal, binormal)
            },
        )

        controls.setHudVisible(400L, true)
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))

        // Dragging onto another prim keeps activeHudGrab locked to 401L, requests targeted repick,
        // uses live touchPosition, and emits LSL invalid sentinels.
        repickResult = otherPrimHit
        controls.onHudGrabMove(1000, 1000, 600f, 400f)
        val expectedCrossPos = HudLayout.touchPosition(hudCenterPoint, 600f, 400f, 1000f, 1000f)
        assertEquals(401L, requestedTargetLocalIds.last())
        assertEquals(401L, controls.activeHudGrab?.pick?.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, controls.activeHudGrab?.pick?.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, controls.activeHudGrab?.pick?.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, controls.activeHudGrab?.pick?.st)
        assertEquals(Vec3.ZERO, controls.activeHudGrab?.pick?.normal)
        assertEquals(Vec3.ZERO, controls.activeHudGrab?.pick?.binormal)
        assertEquals(expectedCrossPos, controls.activeHudGrab?.position)
        val crossMoveTouch = touches.last()
        assertEquals("update", crossMoveTouch.phase)
        assertEquals(401L, crossMoveTouch.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, crossMoveTouch.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, crossMoveTouch.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, crossMoveTouch.st)
        assertEquals(Vec3.ZERO, crossMoveTouch.normal)
        assertEquals(Vec3.ZERO, crossMoveTouch.binormal)
        assertEquals(expectedCrossPos, crossMoveTouch.position)

        // Moving back onto the initial prim updates face, UV, and ST
        repickResult = samePrimUpdatedHit
        controls.onHudGrabMove(1000, 1000, 520f, 480f)
        assertEquals(401L, requestedTargetLocalIds.last())
        assertEquals(samePrimUpdatedHit, controls.activeHudGrab)
        val sameMoveTouch = touches.last()
        assertEquals(401L, sameMoveTouch.localId)
        assertEquals(3, sameMoveTouch.faceIndex)
        assertEquals(samePrimUpdatedHit.pick.uv, sameMoveTouch.uv)
        assertEquals(samePrimUpdatedHit.pick.st, sameMoveTouch.st)

        // Releasing off-prim still releases 401L with LSL invalid sentinels and live touchPosition
        repickResult = otherPrimHit
        controls.onHudGrabUp(1000, 1000, 650f, 350f)
        assertNull(controls.activeHudGrab)
        assertEquals(401L, requestedTargetLocalIds.last())
        val expectedUpPos = HudLayout.touchPosition(hudCenterPoint, 650f, 350f, 1000f, 1000f)
        val upTouch = touches.last()
        assertEquals("end", upTouch.phase)
        assertEquals(401L, upTouch.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, upTouch.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, upTouch.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, upTouch.st)
        assertEquals(Vec3.ZERO, upTouch.normal)
        assertEquals(Vec3.ZERO, upTouch.binormal)
        assertEquals(expectedUpPos, upTouch.position)

        // Cancelling after an off-prim move releases the original prim with off-prim sentinels rather than stale coords
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        repickResult = otherPrimHit
        controls.onHudGrabMove(1000, 1000, 700f, 300f)
        val expectedCancelPos = HudLayout.touchPosition(hudCenterPoint, 700f, 300f, 1000f, 1000f)
        controls.cancelActiveHudGrab()
        assertNull(controls.activeHudGrab)
        val cancelTouch = touches.last()
        assertEquals("end", cancelTouch.phase)
        assertEquals(401L, cancelTouch.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, cancelTouch.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, cancelTouch.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, cancelTouch.st)
        assertEquals(Vec3.ZERO, cancelTouch.normal)
        assertEquals(Vec3.ZERO, cancelTouch.binormal)
        assertEquals(expectedCancelPos, cancelTouch.position)
    }

    @Test
    fun `updateWornHuds with null ownLocalId clears visibility exits edit mode cancels grab and preserves manual hides on return`() {
        val scene = SceneStore()
        val ownAvatarId = 1L
        val hudA = SimObject(
            localId = 801L,
            fullId = UUID.randomUUID(),
            parentId = ownAvatarId,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
        )
        val hudB = SimObject(
            localId = 802L,
            fullId = UUID.randomUUID(),
            parentId = ownAvatarId,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
        )
        scene.putForTest(hudA)
        scene.putForTest(hudB)

        val multiHudState = MultiHudState()
        val touches = ArrayList<RecordedTouch>()
        var invalidations = 0
        val hudTopLeft = AttachmentPoint.of(AttachmentPoint.HUD_TOP_LEFT)!!
        val grabHit = HudPickHit(
            hudRootId = 801L,
            point = hudTopLeft,
            pick = HudPick(801L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
            position = Vec3.ZERO,
        )

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> grabHit },
            pickHud = { _, _, _, _, _, _ -> grabHit },
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("begin", localId, faceIndex, position, uv, st, normal, binormal)
                true
            },
            updateTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("update", localId, faceIndex, position, uv, st, normal, binormal)
            },
            endTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("end", localId, faceIndex, position, uv, st, normal, binormal)
            },
        )

        // Initial discovery auto-shows both HUDs; user manually hides 802L, starts a grab on 801L, and activates edit mode.
        controls.updateWornHuds(ownAvatarId)
        assertEquals(listOf(801L, 802L), controls.visibleHudIds)

        controls.setHudVisible(802L, false)
        assertEquals(listOf(801L), controls.visibleHudIds)

        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 200f, 200f))
        assertNotNull(controls.activeHudGrab)
        controls.hudEditLayoutMode = true

        val invalidationsBeforeNull = invalidations

        // Transition ownLocalId to null: clears visibility & active target, cancels grab, exits edit mode, invalidates nodes.
        controls.updateWornHuds(null)
        assertTrue(controls.wornHuds.isEmpty())
        assertTrue(controls.visibleHudIds.isEmpty())
        assertNull(multiHudState.activeEditHudId)
        assertNull(controls.displayedHudId)
        assertFalse(controls.hudEditLayoutMode)
        assertNull(controls.activeHudGrab)
        assertEquals("end", touches.last().phase)
        assertEquals(801L, touches.last().localId)
        assertEquals(invalidationsBeforeNull + 1, invalidations)

        // Repeated null update while already cleared does not spuriously invoke onVisibilityChanged().
        controls.updateWornHuds(null)
        assertEquals(invalidationsBeforeNull + 1, invalidations)

        // Avatar returns: previously visible 801L reappears, manually hidden 802L remains hidden.
        controls.updateWornHuds(ownAvatarId)
        assertEquals(listOf(801L), controls.visibleHudIds)
        assertFalse(802L in controls.visibleHudIds)
    }

    @Test
    fun `stereo preview mode blocks dispatchHudTap and onHudGrabDown completely`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        var stereoEnabled = true
        var tapCalls = 0
        var pickCalls = 0
        var beginTouchCalls = 0
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
        val hit = HudPickHit(
            hudRootId = 700L,
            point = hudCenterPoint,
            pick = HudPick(700L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
            position = Vec3.ZERO,
        )

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { stereoEnabled },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ ->
                pickCalls++
                hit
            },
            pickHud = { _, _, _, _, _, _ -> hit },
            onTap = { _, _, _, _ ->
                tapCalls++
                HudTapOutcome.HANDLED
            },
            activateVirtualPrim = { _, _, _, _, _ -> true },
            beginTouchObject = { _, _, _, _, _, _, _ ->
                beginTouchCalls++
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        controls.setHudVisible(700L, true)

        // Stereo preview ON: tap falls through (null) and grab returns false with zero HUD callbacks.
        assertNull(controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertNull(controls.activeHudGrab)
        assertEquals(0, tapCalls)
        assertEquals(0, pickCalls)
        assertEquals(0, beginTouchCalls)

        // Stereo preview OFF: tap and grab work normally.
        stereoEnabled = false
        assertEquals(true, controls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertEquals(1, tapCalls)
        assertEquals(1, pickCalls)
        assertEquals(1, beginTouchCalls)
    }

    @Test
    fun `suppressAllHudsTemporarily and restoreTemporaryHudSuppression preserve multi-HUD visibility and cancel grabs`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val endedIds = ArrayList<Long>()
        var invalidations = 0
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
        val hit = HudPickHit(
            hudRootId = 710L,
            point = hudCenterPoint,
            pick = HudPick(710L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
            position = Vec3.ZERO,
        )

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> hit },
            pickHud = { _, _, _, _, _, _ -> hit },
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { _, _, _, _, _ -> true },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { localId, _, _, _, _, _, _ -> endedIds += localId },
        )

        multiHudState.reconcileWornHuds(listOf(710L, 711L, 712L))
        controls.setHudVisible(711L, false)
        controls.focusForEditForTest(710L)
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        controls.hudEditLayoutMode = true

        val snapshot = controls.suppressAllHudsTemporarily()
        assertTrue(controls.visibleHudIds.isEmpty())
        assertNull(controls.displayedHudId)
        assertFalse(controls.hudEditLayoutMode)
        assertNull(controls.activeHudGrab)
        assertEquals(listOf(710L), endedIds)

        controls.restoreTemporaryHudSuppression(snapshot)
        assertEquals(listOf(712L, 710L), controls.visibleHudIds)
        assertEquals(710L, controls.displayedHudId)
        assertTrue(invalidations > 0)
    }

    @Test
    fun `onHudGrabDown returns false without throwing when beginTouchObject fails while disconnected`() {
        val scene = SceneStore()
        val ownAvatarId = 1L
        scene.putForTest(
            SimObject(
                localId = 901L,
                fullId = UUID.randomUUID(),
                parentId = ownAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
            ),
        )
        val multiHudState = MultiHudState()
        val hudCenter = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
        val grabHit = HudPickHit(
            hudRootId = 901L,
            point = hudCenter,
            pick = HudPick(901L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 1f),
            position = Vec3.ZERO,
        )
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> grabHit },
            pickHud = { _, _, _, _, _, _ -> grabHit },
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ ->
                throw IllegalStateException("Not connected to Second Life")
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        controls.updateWornHuds(ownAvatarId)
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertNull(controls.activeHudGrab)
    }

    @Test
    fun `pickHud, activateVirtualPrim, and grab fallbacks forward HudLayoutTransform to touchPosition`() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        val hudRoot = SimObject(
            localId = 950L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.4f, 0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        scene.putForTest(hudRoot)

        val point = AttachmentPoint.of(AttachmentPoint.HUD_TOP_LEFT)!!
        val transform = HudLayoutTransform(
            scaleFactor = 1.4f,
            offsetX = 0.18f,
            offsetY = -0.12f,
            paddingH = 0.08f,
            paddingTop = 0.06f,
            paddingBottom = 0.04f,
        )
        val viewWidth = 1600
        val viewHeight = 900
        val aspect = viewWidth.toFloat() / viewHeight.toFloat()
        val placements = listOf(HudPrimPlacement(hudRoot, Vec3.ZERO, Quat.IDENTITY))
        val extents = HudLayout.extents(placements)!!

        // Project a known HUD-local point onto the transformed landscape viewport.
        val sampleLocal = Vec3(extents.min.x, 0.05f, -0.04f)
        val fit = HudLayout.fitMatrix(
            extents = extents,
            userScale = transform.scaleFactor,
            offsetH = transform.offsetX,
            offsetV = transform.offsetY,
            anchorY = point.anchorY,
            anchorZ = point.anchorZ,
            aspect = aspect,
            paddingH = transform.paddingH,
            paddingTop = transform.paddingTop,
            paddingBottom = transform.paddingBottom,
        )
        val projected = HudLayout.applyMatrix(fit, sampleLocal)
        val px = ((projected.x / aspect) + 1f) * 0.5f * viewWidth
        val py = (1f - projected.y) * 0.5f * viewHeight
        val expectedPos = Vec3(0f, point.anchorY * aspect + sampleLocal.y, point.anchorZ + sampleLocal.z)

        val passTouches = ArrayList<RecordedTouch>()
        val passCoordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                passTouches += RecordedTouch("tap", localId, faceIndex, position, uv, st, normal, binormal)
            },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (id == meshId) LlMesh.Decoded(lod = lod, faces = listOf(quadMeshFace(0)), hasSkin = false, skin = null) else null
            },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { 0 },
        )

        // 1. pickHud returns transform-invariant touchPosition matching sampleLocal.
        val hit = passCoordinator.pickHud(
            hudRootId = 950L,
            transform = transform,
            x = px,
            y = py,
            viewWidth = viewWidth,
            viewHeight = viewHeight,
        )
        assertNotNull("Expected transformed pickHud to hit HUD prim", hit)
        assertEquals(expectedPos.y, hit!!.position.y, 1e-4f)
        assertEquals(expectedPos.z, hit.position.z, 1e-4f)

        // 2. activateVirtualPrim forwards transform into touchPosition.
        assertTrue(
            passCoordinator.activateVirtualPrim(
                visibleIds = listOf(950L),
                transformFor = { transform },
                localId = 950L,
                centerX = px,
                centerY = py,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
            ),
        )
        assertEquals(1, passTouches.size)
        assertEquals(expectedPos.y, passTouches[0].position.y, 1e-4f)
        assertEquals(expectedPos.z, passTouches[0].position.z, 1e-4f)

        // 3. SharedHudControlCoordinator onHudGrabMove and onHudGrabUp fallbacks forward hudTransformFor(grab.hudRootId).
        val multiHudState = MultiHudState()
        multiHudState.setGlobalLayout(
            globalScale = 1f,
            paddingH = transform.paddingH,
            paddingTop = transform.paddingTop,
            paddingBottom = transform.paddingBottom,
        )
        multiHudState.restore(
            displayedHudId = 950L,
            scaleFactor = transform.scaleFactor,
            offsetX = transform.offsetX,
            offsetY = transform.offsetY,
            visibleIds = listOf(950L),
            savedLayouts = mapOf(950L to transform),
            knownWornIds = listOf(950L),
        )
        val controlTouches = ArrayList<RecordedTouch>()
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { viewWidth to viewHeight },
            pickAt = { _, _, _, _ -> hit },
            pickHud = { _, _, _, _, _, _ -> null }, // Force touchPosition fallback on move & up
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                controlTouches += RecordedTouch("begin", localId, faceIndex, position, uv, st, normal, binormal)
                true
            },
            updateTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                controlTouches += RecordedTouch("update", localId, faceIndex, position, uv, st, normal, binormal)
            },
            endTouchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                controlTouches += RecordedTouch("end", localId, faceIndex, position, uv, st, normal, binormal)
            },
        )

        assertTrue(controls.onHudGrabDown(null, viewWidth, viewHeight, px, py))
        controls.onHudGrabMove(viewWidth, viewHeight, px, py)
        controls.onHudGrabUp(viewWidth, viewHeight, px, py)

        assertEquals(listOf("begin", "update", "end"), controlTouches.map { it.phase })
        assertEquals(expectedPos.y, controlTouches[1].position.y, 1e-4f)
        assertEquals(expectedPos.z, controlTouches[1].position.z, 1e-4f)
        assertEquals(expectedPos.y, controlTouches[2].position.y, 1e-4f)
        assertEquals(expectedPos.z, controlTouches[2].position.z, 1e-4f)
    }

    @Test
    fun `region transition preserves manual hide and per-HUD layout across reassigned localIds and staggered arrival`() {
        val scene = SceneStore()
        val sourceAvatarId = 10L
        val hudAAttach = UUID.randomUUID()
        val hudBAttach = UUID.randomUUID()
        val hudA = SimObject(
            localId = 811L,
            fullId = UUID.randomUUID(),
            parentId = sourceAvatarId,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            attachItemId = hudAAttach,
        )
        val hudB = SimObject(
            localId = 812L,
            fullId = UUID.randomUUID(),
            parentId = sourceAvatarId,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            attachItemId = hudBAttach,
        )
        scene.putForTest(hudA)
        scene.putForTest(hudB)

        val multiHudState = MultiHudState()
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        controls.updateWornHuds(sourceAvatarId)
        assertEquals(listOf(811L, 812L), controls.visibleHudIds)
        assertEquals(hudAAttach, controls.wornHuds.first { it.localId == 811L }.attachItemId)
        assertEquals(hudA.fullId, controls.wornHuds.first { it.localId == 811L }.fullId)

        // Customize HUD A layout and manually hide HUD B.
        controls.startEditingHud(811L)
        controls.adjustHudScale(0.30f)
        controls.nudgeHudOffset(0.15f, -0.10f)
        controls.setHudVisible(812L, false)
        assertEquals(listOf(811L), controls.visibleHudIds)

        // Region transition clears scene and drops ownLocalId to null.
        scene.clear()
        controls.updateWornHuds(null)
        assertTrue(controls.visibleHudIds.isEmpty())

        // Destination avatar root arrives before HUD ObjectUpdate packets (empty HUD list).
        val destAvatarId = 20L
        controls.updateWornHuds(destAvatarId)
        assertTrue(controls.visibleHudIds.isEmpty())

        // Staggered arrival: HUD A arrives first with a new localId and new fullId, same attachItemId.
        scene.putForTest(
            SimObject(
                localId = 1811L,
                fullId = UUID.randomUUID(),
                parentId = destAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                attachItemId = hudAAttach,
            ),
        )
        controls.updateWornHuds(destAvatarId)
        assertEquals(listOf(1811L), controls.visibleHudIds)
        assertEquals(1.30f, controls.hudTransformFor(1811L).scaleFactor, 1e-4f)
        assertEquals(0.15f, controls.hudTransformFor(1811L).offsetX, 1e-4f)
        assertEquals(-0.10f, controls.hudTransformFor(1811L).offsetY, 1e-4f)

        // HUD B arrives next with a new localId: must remain manually hidden.
        scene.putForTest(
            SimObject(
                localId = 1812L,
                fullId = UUID.randomUUID(),
                parentId = destAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = hudBAttach,
            ),
        )
        controls.updateWornHuds(destAvatarId)
        assertEquals(listOf(1811L), controls.visibleHudIds)
        assertFalse(1812L in controls.visibleHudIds)

        // Temporary detach of HUD B during an outfit swap retains its durable AttachItem manual-hide override.
        scene.clear()
        scene.putForTest(
            SimObject(
                localId = 1811L,
                fullId = UUID.randomUUID(),
                parentId = destAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
                attachItemId = hudAAttach,
            ),
        )
        controls.updateWornHuds(destAvatarId)
        assertEquals(listOf(1811L), controls.visibleHudIds)

        // Re-wearing HUD B keeps its durable manual-hide state until the resident explicitly shows it again.
        scene.putForTest(
            SimObject(
                localId = 1813L,
                fullId = UUID.randomUUID(),
                parentId = destAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                attachItemId = hudBAttach,
            ),
        )
        controls.updateWornHuds(destAvatarId)
        assertEquals(listOf(1811L), controls.visibleHudIds)
        controls.setHudVisible(1813L, true)
        assertEquals(listOf(1811L, 1813L), controls.visibleHudIds)
    }

    @Test
    fun `direct ownLocalId change clears worn tracking and preserves preferences across reassigned localIds`() {
        val scene = SceneStore()
        val sourceAvatarId = 30L
        val hudAAttach = UUID.randomUUID()
        val hudBAttach = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 911L,
                fullId = UUID.randomUUID(),
                parentId = sourceAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM_LEFT,
                attachItemId = hudAAttach,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 912L,
                fullId = UUID.randomUUID(),
                parentId = sourceAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM_RIGHT,
                attachItemId = hudBAttach,
            ),
        )

        val multiHudState = MultiHudState()
        var invalidations = 0
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        controls.updateWornHuds(sourceAvatarId)
        controls.startEditingHud(911L)
        controls.adjustHudScale(0.25f)
        controls.setHudVisible(912L, false)

        // Direct region crossing: ownLocalId jumps from 30L to 40L without an intermediate null frame,
        // and destination HUDs have not arrived yet.
        val destAvatarId = 40L
        scene.clear()
        val invalidationsBeforeSwitch = invalidations
        controls.updateWornHuds(destAvatarId)
        assertTrue(controls.visibleHudIds.isEmpty())
        assertTrue(invalidations > invalidationsBeforeSwitch)

        // Destination HUDs arrive with fresh localIds and preserved preferences.
        scene.putForTest(
            SimObject(
                localId = 1911L,
                fullId = UUID.randomUUID(),
                parentId = destAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM_LEFT,
                attachItemId = hudAAttach,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 1912L,
                fullId = UUID.randomUUID(),
                parentId = destAvatarId,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_BOTTOM_RIGHT,
                attachItemId = hudBAttach,
            ),
        )
        controls.updateWornHuds(destAvatarId)
        assertEquals(listOf(1911L), controls.visibleHudIds)
        assertFalse(1912L in controls.visibleHudIds)
        assertEquals(1.25f, controls.hudTransformFor(1911L).scaleFactor, 1e-4f)
    }

    // ---- 11. Shared Media routing in SharedHudControlCoordinator and SharedHudPassCoordinator ----

    @Test
    fun `onHudGrabDown routes first-click Shared Media face to callback without beginTouchObject or activeHudGrab`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val touches = ArrayList<RecordedTouch>()
        val haptics = ArrayList<WorldHapticCue>()
        val mediaPicks = ArrayList<PickHit>()
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!

        val mediaEntry = MediaEntry(
            homeUrl = "https://example.com/wardrobe",
            currentUrl = "https://example.com/wardrobe",
            firstClickInteract = true,
        )
        val mediaPrim = SimObject(
            localId = 510L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            mediaEntries = listOf(null, mediaEntry),
        )
        scene.putForTest(mediaPrim)

        val pickedHit = HudPickHit(
            hudRootId = 510L,
            point = hudCenterPoint,
            pick = HudPick(
                localId = 510L,
                faceIndex = 1,
                position = Vec3(0f, 0.1f, 0.2f),
                uv = Vec3(0.4f, 0.6f, 0f),
                st = Vec3(0.4f, 0.6f, 0f),
                depth = 0.1f,
                normal = Vec3(-1f, 0f, 0f),
                binormal = Vec3(0f, 0f, 1f),
            ),
            position = Vec3(0f, 0.1f, 0.2f),
        )

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, effect -> haptics += effect },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> pickedHit },
            pickHud = { _, _, _, _, _, _ -> pickedHit },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("update", id, face, pos, uv, st, n, b)
            },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
            },
            sceneObjectProvider = scene::get,
            onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
        )
        controls.setHudVisible(510L, true)

        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertNull("Media first-click must not leave an activeHudGrab", controls.activeHudGrab)
        assertTrue("Media first-click must not emit beginTouchObject", touches.isEmpty())
        assertTrue("Media first-click must defer haptics until pointer up", haptics.isEmpty())
        assertTrue("Media first-click must defer callback until pointer up", mediaPicks.isEmpty())

        controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
        assertNull("Media first-click must keep activeHudGrab null after pointer up", controls.activeHudGrab)
        assertTrue("Media first-click must not emit touch packets on pointer up", touches.isEmpty())
        assertEquals(listOf(WorldHapticCue.HUD_TAP), haptics)
        assertEquals(1, mediaPicks.size)
        assertEquals(510L, mediaPicks[0].obj.localId)
        assertEquals(1, mediaPicks[0].faceIndex)
        assertEquals(0f, mediaPicks[0].distance, 1e-4f)
        assertEquals(pickedHit.position, mediaPicks[0].worldPoint)
        assertEquals(pickedHit.pick.uv, mediaPicks[0].uv)
        assertEquals(pickedHit.pick.st, mediaPicks[0].st)
    }

    @Test
    fun `onHudGrabDown falls back to LSL grab for non-media face or firstClickInteract disabled and respects mode guards`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val touches = ArrayList<RecordedTouch>()
        val mediaPicks = ArrayList<PickHit>()
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!

        val manualOnlyEntry = MediaEntry(
            homeUrl = "https://example.com/manual",
            currentUrl = "https://example.com/manual",
            firstClickInteract = false,
        )
        val firstClickEntry = MediaEntry(
            homeUrl = "https://example.com/auto",
            currentUrl = "https://example.com/auto",
            firstClickInteract = true,
        )
        val prim = SimObject(
            localId = 520L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            mediaEntries = listOf(manualOnlyEntry, firstClickEntry, null),
        )
        scene.putForTest(prim)

        var pickedFace = 0
        var stereoPreview = false
        var diagnosticMode = false
        var mediaEnabled = true
        val focusedImpls = HashMap<Pair<UUID, Int>, ObjectMediaPlayback.MediaImplState>()
        var clearFocusCalls = 0
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { stereoPreview },
            isDiagnosticPickMode = { diagnosticMode },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ ->
                HudPickHit(
                    hudRootId = 520L,
                    point = hudCenterPoint,
                    pick = HudPick(520L, pickedFace, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
                    position = Vec3.ZERO,
                )
            },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
            },
            sceneObjectProvider = scene::get,
            mediaImplProvider = { id, face -> focusedImpls[id to face] },
            mediaEnabledProvider = { mediaEnabled },
            focusObjectMedia = { id, face ->
                focusedImpls.replaceAll { _, state -> ObjectMediaPlayback.unfocus(state) }
                val entry = scene.findByFullId(id)?.mediaEntries?.getOrNull(face)
                if (entry != null) {
                    focusedImpls[id to face] = ObjectMediaPlayback.focus(
                        focusedImpls[id to face] ?: ObjectMediaPlayback.newImpl(id, face, UUID.randomUUID(), entry),
                    )
                }
            },
            clearObjectMediaFocus = {
                clearFocusCalls++
                focusedImpls.replaceAll { _, state -> ObjectMediaPlayback.unfocus(state) }
            },
            onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
        )
        controls.setHudVisible(520L, true)

        // Face 0 has firstClickInteract = false: first tap focuses it on pointer up and consumes tap (no LSL grab)
        pickedFace = 0
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        assertTrue(touches.isEmpty())
        assertNull(controls.activeHudGrab)
        assertFalse(focusedImpls[prim.fullId!! to 0]?.focused == true)
        controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
        assertTrue(mediaPicks.isEmpty())
        assertTrue(touches.isEmpty())
        assertTrue(focusedImpls[prim.fullId!! to 0]?.focused == true)

        // Second tap on focused face 0 opens SharedMediaSheet on pointer up
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
        assertEquals(1, mediaPicks.size)
        assertEquals(0, mediaPicks[0].faceIndex)
        assertTrue(touches.isEmpty())
        mediaPicks.clear()

        // Disabling media stops both previously focused face 0 and firstClickInteract=true face 1 from opening media
        mediaEnabled = false
        pickedFace = 0
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(0, touches[0].faceIndex)
        assertFalse(focusedImpls[prim.fullId!! to 0]?.focused == true)
        controls.cancelActiveHudGrab()
        touches.clear()

        pickedFace = 1
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(1, touches[0].faceIndex)
        controls.cancelActiveHudGrab()
        touches.clear()

        // Re-enable media: focus face 0, then tap non-media face 2 -> clears focus and performs normal LSL grab
        mediaEnabled = true
        pickedFace = 0
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
        assertTrue(focusedImpls[prim.fullId!! to 0]?.focused == true)
        val clearsBeforeNonMedia = clearFocusCalls

        pickedFace = 2
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(2, touches[0].faceIndex)
        assertFalse(focusedImpls[prim.fullId!! to 0]?.focused == true)
        assertTrue(clearFocusCalls > clearsBeforeNonMedia)
        controls.cancelActiveHudGrab()
        touches.clear()

        // Face 1 has firstClickInteract = true, but suppressed by edit / diagnostic / stereo modes
        pickedFace = 1
        controls.startEditingHud(520L)
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        controls.hudEditLayoutMode = false

        diagnosticMode = true
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        diagnosticMode = false

        stereoPreview = true
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
    }

    @Test
    fun `SharedHudPassCoordinator onTap and activateVirtualPrim route qualifying Shared Media faces before touchObject`() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        val mediaPicks = ArrayList<PickHit>()
        val touches = ArrayList<RecordedTouch>()

        val firstClickEntry = MediaEntry(
            homeUrl = "https://example.com/hud-ao",
            currentUrl = "https://example.com/hud-ao",
            firstClickInteract = true,
        )
        val manualEntry = MediaEntry(
            homeUrl = "https://example.com/hud-manual",
            currentUrl = "https://example.com/hud-manual",
            firstClickInteract = false,
        )
        val mediaHud = SimObject(
            localId = 530L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.1f, 0.5f, 0.5f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
            mediaEntries = listOf(null, firstClickEntry),
        )
        val manualHud = SimObject(
            localId = 531L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.1f, 0.5f, 0.5f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
            mediaEntries = listOf(null, manualEntry),
        )
        scene.putForTest(mediaHud)
        scene.putForTest(manualHud)

        var meshAvailable = true
        var mediaEnabled = true
        val focusedImpls = HashMap<Pair<UUID, Int>, ObjectMediaPlayback.MediaImplState>()
        val face1 = quadMeshFace(faceIndex = 1)
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("touch", id, face, pos, uv, st, n, b)
            },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (meshAvailable && id == meshId) LlMesh.Decoded(lod = lod, faces = listOf(face1), hasSkin = false, skin = null) else null
            },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
            mediaImplProvider = { id, face -> focusedImpls[id to face] },
            mediaEnabledProvider = { mediaEnabled },
            focusObjectMedia = { id, face ->
                focusedImpls.replaceAll { _, state -> ObjectMediaPlayback.unfocus(state) }
                val entry = scene.findByFullId(id)?.mediaEntries?.getOrNull(face)
                if (entry != null) {
                    focusedImpls[id to face] = ObjectMediaPlayback.focus(
                        focusedImpls[id to face] ?: ObjectMediaPlayback.newImpl(id, face, UUID.randomUUID(), entry),
                    )
                }
            },
            clearObjectMediaFocus = {
                focusedImpls.replaceAll { _, state -> ObjectMediaPlayback.unfocus(state) }
            },
            onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
        )

        // 1. onTap on first-click media HUD opens media without touchObject
        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(530L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(1, mediaPicks.size)
        assertEquals(530L, mediaPicks[0].obj.localId)
        assertEquals(1, mediaPicks[0].faceIndex)
        assertTrue(touches.isEmpty())

        // 2. onTap on manual-only media HUD focuses on first tap and opens media on second tap
        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(531L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(1, mediaPicks.size)
        assertTrue(touches.isEmpty())
        assertTrue(focusedImpls[manualHud.fullId!! to 1]?.focused == true)

        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(531L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(2, mediaPicks.size)
        assertEquals(531L, mediaPicks[1].obj.localId)
        assertEquals(1, mediaPicks[1].faceIndex)
        assertTrue(touches.isEmpty())

        // 3. When mediaEnabled = false, both first-click and focused HUD faces fall back to touchObject
        mediaEnabled = false
        mediaPicks.clear()
        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(530L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertTrue(mediaPicks.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(530L, touches[0].localId)
        assertFalse(focusedImpls[manualHud.fullId!! to 1]?.focused == true)

        touches.clear()
        focusedImpls[manualHud.fullId!! to 1] = ObjectMediaPlayback.focus(
            ObjectMediaPlayback.newImpl(manualHud.fullId!!, 1, UUID.randomUUID(), manualEntry),
        )
        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(531L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertTrue(mediaPicks.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(531L, touches[0].localId)
        assertFalse(focusedImpls[manualHud.fullId!! to 1]?.focused == true)

        // 4. TalkBack activateVirtualPrim on first-click media HUD opens media when enabled, touches when disabled
        mediaEnabled = true
        mediaPicks.clear()
        touches.clear()
        assertTrue(coordinator.activateVirtualPrim(listOf(530L), { HudLayoutTransform() }, 530L, 500f, 500f, 1000, 1000))
        assertEquals(1, mediaPicks.size)
        assertEquals(530L, mediaPicks[0].obj.localId)
        assertEquals(1, mediaPicks[0].faceIndex)
        assertTrue(touches.isEmpty())

        // 5. TalkBack activateVirtualPrim while mesh geometry is still streaming still opens media on face 1
        mediaPicks.clear()
        meshAvailable = false
        assertTrue(coordinator.activateVirtualPrim(listOf(530L), { HudLayoutTransform() }, 530L, 500f, 500f, 1000, 1000))
        assertEquals(1, mediaPicks.size)
        assertEquals(530L, mediaPicks[0].obj.localId)
        assertEquals(1, mediaPicks[0].faceIndex)
        assertTrue(touches.isEmpty())

        // 6. TalkBack activateVirtualPrim while streaming with media disabled falls back to touchObject
        mediaEnabled = false
        mediaPicks.clear()
        assertTrue(coordinator.activateVirtualPrim(listOf(530L), { HudLayoutTransform() }, 530L, 500f, 500f, 1000, 1000))
        assertTrue(mediaPicks.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(530L, touches[0].localId)

        // 7. TalkBack activateVirtualPrim on manual-only media HUD while streaming focuses first, opens second
        mediaEnabled = true
        touches.clear()
        mediaPicks.clear()
        assertTrue(coordinator.activateVirtualPrim(listOf(531L), { HudLayoutTransform() }, 531L, 500f, 500f, 1000, 1000))
        assertTrue(mediaPicks.isEmpty())
        assertTrue(touches.isEmpty())
        assertTrue(focusedImpls[manualHud.fullId!! to 1]?.focused == true)

        assertTrue(coordinator.activateVirtualPrim(listOf(531L), { HudLayoutTransform() }, 531L, 500f, 500f, 1000, 1000))
        assertEquals(1, mediaPicks.size)
        assertEquals(531L, mediaPicks[0].obj.localId)
        assertEquals(1, mediaPicks[0].faceIndex)
        assertTrue(touches.isEmpty())
    }

    @Test
    fun `SharedHudControlCoordinator onHudGrabDown respects mediaEnabledProvider and two-tap focus with ViewerSession`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope = scope)
        try {
            val multiHudState = MultiHudState()
            val mediaPicks = ArrayList<PickHit>()
            val touches = ArrayList<RecordedTouch>()
            val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
            val primId = UUID.randomUUID()
            val manualFace0 = MediaEntry(
                homeUrl = "https://example.com/hud-manual-0",
                currentUrl = "https://example.com/hud-manual-0",
                firstClickInteract = false,
            )
            val firstClickFace1 = MediaEntry(
                homeUrl = "https://example.com/hud-first-1",
                currentUrl = "https://example.com/hud-first-1",
                firstClickInteract = true,
            )
            val manualFace2 = MediaEntry(
                homeUrl = "https://example.com/hud-manual-2",
                currentUrl = "https://example.com/hud-manual-2",
                firstClickInteract = false,
            )
            val prim = SimObject(
                localId = 540L,
                fullId = primId,
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.05f, 0.3f, 0.3f),
                mediaEntries = listOf(manualFace0, firstClickFace1, manualFace2, null),
            )
            session.scene.putForTest(prim)

            var pickedFace = 0
            var mediaEnabled = true
            val controls = SharedHudControlCoordinator(
                multiHudState = multiHudState,
                wornHudTracker = SharedWornHudTracker(session.scene) { null },
                isDestroyed = { false },
                isStereoPreviewEnabled = { false },
                isDiagnosticPickMode = { false },
                surfaceProvider = { null },
                invalidateVirtualNodes = {},
                performHaptic = { _, _ -> },
                focusedHudNodeProvider = { null },
                surfaceSizeProvider = { 1000 to 1000 },
                pickAt = { _, _, _, _ ->
                    HudPickHit(
                        hudRootId = 540L,
                        point = hudCenterPoint,
                        pick = HudPick(540L, pickedFace, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
                        position = Vec3.ZERO,
                    )
                },
                pickHud = { _, _, _, _, _, _ -> null },
                onTap = { _, _, _, _ -> HudTapOutcome.MISS },
                activateVirtualPrim = { _, _, _, _, _ -> false },
                beginTouchObject = { id, face, pos, uv, st, n, b ->
                    touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                    true
                },
                updateTouchObject = { _, _, _, _, _, _, _ -> },
                endTouchObject = { id, face, pos, uv, st, n, b ->
                    touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
                },
                sceneObjectProvider = session.scene::get,
                mediaImplProvider = session::mediaImplFor,
                onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
                mediaEnabledProvider = { mediaEnabled },
                focusObjectMedia = session::focusObjectMedia,
                clearObjectMediaFocus = session::clearObjectMediaFocus,
            )
            controls.setHudVisible(540L, true)

            // 1. First tap on unfocused firstClickInteract = false face focuses it on pointer up and consumes tap (no LSL touch, no media open)
            pickedFace = 0
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertNull(controls.activeHudGrab)
            assertFalse(session.mediaImplFor(primId, 0)?.focused == true)
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertTrue(session.mediaImplFor(primId, 0)?.focused == true)
            assertEquals(ObjectMediaPlayback.MediaPlaybackState.LOADING, session.mediaImplFor(primId, 0)?.state)
            assertEquals("https://example.com/hud-manual-0", session.mediaImplFor(primId, 0)?.currentUrl)

            // 2. Second tap on focused face opens SharedMediaSheet on pointer up
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertEquals(1, mediaPicks.size)
            assertEquals(0, mediaPicks[0].faceIndex)
            assertTrue(touches.isEmpty())
            mediaPicks.clear()

            // 3. Focusing a different manual media face clears focus on face 0 (single-focus) on pointer up
            pickedFace = 2
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(session.mediaImplFor(primId, 0)?.focused == true)
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertFalse(session.mediaImplFor(primId, 0)?.focused == true)
            assertTrue(session.mediaImplFor(primId, 2)?.focused == true)

            // 4. Tapping a non-media face clears focus and falls through to LSL touch
            pickedFace = 3
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(3, touches[0].faceIndex)
            assertFalse(session.mediaImplFor(primId, 2)?.focused == true)
            controls.cancelActiveHudGrab()
            touches.clear()

            // 5. Re-focus face 0, then disable media: neither firstClickInteract=true nor focused face opens media
            session.focusObjectMedia(primId, 0)
            assertTrue(session.mediaImplFor(primId, 0)?.focused == true)
            mediaEnabled = false

            pickedFace = 1
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(1, touches[0].faceIndex)
            assertFalse(session.mediaImplFor(primId, 0)?.focused == true)
            controls.cancelActiveHudGrab()
            touches.clear()

            // Even if a stale impl is focused while mediaEnabled = false, it must not open media
            session.focusObjectMedia(primId, 0)
            assertTrue(session.mediaImplFor(primId, 0)?.focused == true)
            pickedFace = 0
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(0, touches[0].faceIndex)
            assertFalse(session.mediaImplFor(primId, 0)?.focused == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SharedHudPassCoordinator onTap and activateVirtualPrim enforce mediaEnabledProvider and two-tap focus`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope = scope)
        try {
            val meshId = UUID.randomUUID()
            val mediaPicks = ArrayList<PickHit>()
            val touches = ArrayList<RecordedTouch>()
            val firstClickId = UUID.randomUUID()
            val manualId = UUID.randomUUID()

            val firstClickEntry = MediaEntry(
                homeUrl = "https://example.com/hud-ao",
                currentUrl = "https://example.com/hud-ao",
                firstClickInteract = true,
            )
            val manualEntry = MediaEntry(
                homeUrl = "https://example.com/hud-manual",
                currentUrl = "https://example.com/hud-manual",
                firstClickInteract = false,
            )
            val firstClickHud = SimObject(
                localId = 541L,
                fullId = firstClickId,
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.1f, 0.5f, 0.5f),
                sculpt = SculptInfo(assetId = meshId, type = 5),
                mediaEntries = listOf(null, firstClickEntry),
            )
            val manualHud = SimObject(
                localId = 542L,
                fullId = manualId,
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.1f, 0.5f, 0.5f),
                sculpt = SculptInfo(assetId = meshId, type = 5),
                mediaEntries = listOf(null, manualEntry),
            )
            session.scene.putForTest(firstClickHud)
            session.scene.putForTest(manualHud)

            var meshAvailable = true
            var mediaEnabled = true
            val face1 = quadMeshFace(faceIndex = 1)
            val coordinator = SharedHudPassCoordinator(
                scene = session.scene,
                knownName = { null },
                touchObject = { id, face, pos, uv, st, n, b ->
                    touches += RecordedTouch("touch", id, face, pos, uv, st, n, b)
                },
                requestMesh = {},
                peekMesh = { id, lod ->
                    if (meshAvailable && id == meshId) LlMesh.Decoded(lod = lod, faces = listOf(face1), hasSkin = false, skin = null) else null
                },
                hasMeshFailure = { false },
                requestSculpt = { false },
                peekSculpt = { null },
                hasSculptFailure = { false },
                lodFactorProvider = { 2.0f },
                geometrySignature = { it.params.hashCode() },
                mediaImplProvider = session::mediaImplFor,
                onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
                mediaEnabledProvider = { mediaEnabled },
                focusObjectMedia = session::focusObjectMedia,
                clearObjectMediaFocus = session::clearObjectMediaFocus,
            )

            // 1. Two-tap onTap on manual HUD: first tap focuses and consumes; second tap opens
            assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(542L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertTrue(session.mediaImplFor(manualId, 1)?.focused == true)

            assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(542L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
            assertEquals(1, mediaPicks.size)
            assertEquals(542L, mediaPicks[0].obj.localId)
            assertEquals(1, mediaPicks[0].faceIndex)
            assertTrue(touches.isEmpty())
            mediaPicks.clear()

            // 2. Two-tap fallback activateVirtualPrim while mesh is streaming
            session.clearObjectMediaFocus()
            meshAvailable = false
            assertTrue(coordinator.activateVirtualPrim(listOf(542L), { HudLayoutTransform() }, 542L, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertTrue(session.mediaImplFor(manualId, 1)?.focused == true)

            assertTrue(coordinator.activateVirtualPrim(listOf(542L), { HudLayoutTransform() }, 542L, 500f, 500f, 1000, 1000))
            assertEquals(1, mediaPicks.size)
            assertEquals(542L, mediaPicks[0].obj.localId)
            assertTrue(touches.isEmpty())
            mediaPicks.clear()

            // 3. mediaEnabled = false blocks both firstClickInteract=true and focused faces on onTap & activateVirtualPrim
            mediaEnabled = false
            meshAvailable = true
            assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(541L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(541L, touches[0].localId)
            touches.clear()

            session.focusObjectMedia(manualId, 1)
            assertTrue(session.mediaImplFor(manualId, 1)?.focused == true)
            assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(542L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(542L, touches[0].localId)
            assertFalse(session.mediaImplFor(manualId, 1)?.focused == true)
            touches.clear()

            meshAvailable = false
            session.focusObjectMedia(manualId, 1)
            assertTrue(session.mediaImplFor(manualId, 1)?.focused == true)
            assertTrue(coordinator.activateVirtualPrim(listOf(542L), { HudLayoutTransform() }, 542L, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(542L, touches[0].localId)
            assertFalse(session.mediaImplFor(manualId, 1)?.focused == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SharedHudControlCoordinator and SharedHudPassCoordinator gate taps on permsInteract and fall through to LSL touch`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope = scope)
        try {
            val meshId = UUID.randomUUID()
            val primId = UUID.randomUUID()
            val displayOnlyEntry = MediaEntry(
                homeUrl = "https://example.com/hud-display-only",
                currentUrl = "https://example.com/hud-display-only",
                firstClickInteract = true,
                permsInteract = 0,
            )
            val ownerOnlyManualEntry = MediaEntry(
                homeUrl = "https://example.com/hud-owner-only",
                currentUrl = "https://example.com/hud-owner-only",
                firstClickInteract = false,
                permsInteract = ObjectMediaPlayback.PERM_OWNER,
            )
            val hudPrim = SimObject(
                localId = 545L,
                fullId = primId,
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.1f, 0.5f, 0.5f),
                sculpt = SculptInfo(assetId = meshId, type = 5),
                mediaEntries = listOf(displayOnlyEntry, ownerOnlyManualEntry),
            )
            session.scene.putForTest(hudPrim)

            val mediaPicks = ArrayList<PickHit>()
            val touches = ArrayList<RecordedTouch>()
            val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
            var pickedFace = 0
            var actorRelation = true to false

            val controls = SharedHudControlCoordinator(
                multiHudState = MultiHudState(),
                wornHudTracker = SharedWornHudTracker(session.scene) { null },
                isDestroyed = { false },
                isStereoPreviewEnabled = { false },
                isDiagnosticPickMode = { false },
                surfaceProvider = { null },
                invalidateVirtualNodes = {},
                performHaptic = { _, _ -> },
                focusedHudNodeProvider = { null },
                surfaceSizeProvider = { 1000 to 1000 },
                pickAt = { _, _, _, _ ->
                    HudPickHit(
                        hudRootId = 545L,
                        point = hudCenterPoint,
                        pick = HudPick(545L, pickedFace, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
                        position = Vec3.ZERO,
                    )
                },
                pickHud = { _, _, _, _, _, _ -> null },
                onTap = { _, _, _, _ -> HudTapOutcome.MISS },
                activateVirtualPrim = { _, _, _, _, _ -> false },
                beginTouchObject = { id, face, pos, uv, st, n, b ->
                    touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                    true
                },
                updateTouchObject = { _, _, _, _, _, _, _ -> },
                endTouchObject = { id, face, pos, uv, st, n, b ->
                    touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
                },
                sceneObjectProvider = session.scene::get,
                mediaImplProvider = session::mediaImplFor,
                onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
                mediaEnabledProvider = { true },
                focusObjectMedia = session::focusObjectMedia,
                clearObjectMediaFocus = session::clearObjectMediaFocus,
                mediaActorRelationProvider = { actorRelation },
            )
            controls.setHudVisible(545L, true)

            // 1. Display-only face (permsInteract = 0) falls through to LSL touch and establishes active HUD grab.
            pickedFace = 0
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(0, touches[0].faceIndex)
            assertNotNull(controls.activeHudGrab)
            assertNull(session.mediaImplFor(primId, 0))
            controls.cancelActiveHudGrab()
            touches.clear()

            // 2. Owner-only face falls through to LSL touch when actor is not owner.
            pickedFace = 1
            actorRelation = false to false
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(1, touches[0].faceIndex)
            assertNotNull(controls.activeHudGrab)
            assertNull(session.mediaImplFor(primId, 1))
            controls.cancelActiveHudGrab()
            touches.clear()

            // 3. Owner-only face focuses and loads on pointer up when actor is owner.
            actorRelation = true to false
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertNull(controls.activeHudGrab)
            assertFalse(session.mediaImplFor(primId, 1)?.focused == true)
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertTrue(session.mediaImplFor(primId, 1)?.focused == true)
            assertEquals(ObjectMediaPlayback.MediaPlaybackState.LOADING, session.mediaImplFor(primId, 1)?.state)
            session.clearObjectMediaFocus()

            // 4. SharedHudPassCoordinator onTap and fallback activateVirtualPrim also respect permsInteract.
            var meshAvailable = true
            var activeFaceIndex = 0
            val passCoordinator = SharedHudPassCoordinator(
                scene = session.scene,
                knownName = { null },
                touchObject = { id, face, pos, uv, st, n, b ->
                    touches += RecordedTouch("touch", id, face, pos, uv, st, n, b)
                },
                requestMesh = {},
                peekMesh = { id, lod ->
                    if (meshAvailable && id == meshId) {
                        LlMesh.Decoded(lod = lod, faces = listOf(quadMeshFace(faceIndex = activeFaceIndex)), hasSkin = false, skin = null)
                    } else {
                        null
                    }
                },
                hasMeshFailure = { false },
                requestSculpt = { false },
                peekSculpt = { null },
                hasSculptFailure = { false },
                lodFactorProvider = { 2.0f },
                geometrySignature = { it.params.hashCode() },
                mediaImplProvider = session::mediaImplFor,
                onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
                mediaEnabledProvider = { true },
                focusObjectMedia = session::focusObjectMedia,
                clearObjectMediaFocus = session::clearObjectMediaFocus,
                mediaActorRelationProvider = { actorRelation },
            )

            // Display-only face onTap -> LSL touch fallthrough.
            activeFaceIndex = 0
            actorRelation = true to false
            assertEquals(HudTapOutcome.HANDLED, passCoordinator.onTap(listOf(545L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(0, touches[0].faceIndex)
            touches.clear()

            // Owner-only face onTap when non-owner -> LSL touch fallthrough.
            activeFaceIndex = 1
            actorRelation = false to false
            assertEquals(HudTapOutcome.HANDLED, passCoordinator.onTap(listOf(545L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            assertEquals(1, touches[0].faceIndex)
            touches.clear()

            // Fallback activateVirtualPrim while mesh is streaming: non-owner falls through to LSL touch.
            meshAvailable = false
            assertTrue(passCoordinator.activateVirtualPrim(listOf(545L), { HudLayoutTransform() }, 545L, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertEquals(1, touches.size)
            touches.clear()

            // Fallback activateVirtualPrim as owner focuses the owner-only face (skipping display-only face 0).
            actorRelation = true to false
            assertTrue(passCoordinator.activateVirtualPrim(listOf(545L), { HudLayoutTransform() }, 545L, 500f, 500f, 1000, 1000))
            assertTrue(mediaPicks.isEmpty())
            assertTrue(touches.isEmpty())
            assertTrue(session.mediaImplFor(primId, 1)?.focused == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SharedViewportPickCoordinator clears object media focus on empty world space tap and render engines expose sharedMediaEnabled`() {
        val filamentEngine = FakeWorldRenderEngine(RenderEngineBackend.FILAMENT)
        val glesEngine = FakeWorldRenderEngine(RenderEngineBackend.OPENGL_ES)
        assertTrue(filamentEngine.sharedMediaEnabled)
        assertTrue(glesEngine.sharedMediaEnabled)
        filamentEngine.sharedMediaEnabled = false
        glesEngine.sharedMediaEnabled = false
        assertFalse(filamentEngine.sharedMediaEnabled)
        assertFalse(glesEngine.sharedMediaEnabled)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL), scope = scope)
        try {
            val objId = UUID.randomUUID()
            session.scene.putForTest(
                SimObject(
                    localId = 543L,
                    fullId = objId,
                    mediaEntries = listOf(MediaEntry(homeUrl = "https://example.com/world", firstClickInteract = false)),
                ),
            )
            session.focusObjectMedia(objId, 0)
            assertTrue(session.mediaImplFor(objId, 0)?.focused == true)

            val multiHudState = MultiHudState()
            val hudControls = SharedHudControlCoordinator(
                multiHudState = multiHudState,
                wornHudTracker = SharedWornHudTracker(session.scene) { null },
                isDestroyed = { false },
                isStereoPreviewEnabled = { false },
                isDiagnosticPickMode = { false },
                surfaceProvider = { null },
                invalidateVirtualNodes = {},
                performHaptic = { _, _ -> },
                focusedHudNodeProvider = { null },
                surfaceSizeProvider = { 1000 to 1000 },
                pickAt = { _, _, _, _ -> null },
                pickHud = { _, _, _, _, _, _ -> null },
                onTap = { _, _, _, _ -> HudTapOutcome.MISS },
                activateVirtualPrim = { _, _, _, _, _ -> false },
                beginTouchObject = { _, _, _, _, _, _, _ -> false },
                updateTouchObject = { _, _, _, _, _, _, _ -> },
                endTouchObject = { _, _, _, _, _, _, _ -> },
            )
            val picker = SharedViewportPickCoordinator(
                scene = SceneStore(),
                cameraRig = CameraRig(),
                hudControls = hudControls,
                pickingSupport = SharedWorldPickingSupport(
                    scene = SceneStore(),
                    sharedPool = SharedRenderResourcePool(),
                    lodFactorProvider = { 1f },
                    peekMesh = { _, _ -> null },
                    requestMesh = {},
                    requestSculpt = { false },
                    peekSculpt = { null },
                ),
                isDestroyed = { false },
                isStereoPreviewEnabled = { false },
                isStereoHeadTrackingPaused = { false },
                lastStereoEyesProvider = { null },
                lastCameraPoseProvider = { CameraPose(Vec3(0f, 0f, 5f), Vec3.ZERO, Vec3(0f, 0f, 1f)) },
                targetProvider = { Vec3.ZERO },
                fovDegreesProvider = { 60f },
                isDiagnosticPickMode = { false },
                setDiagnosticPickMode = {},
                ownLocalIdProvider = { null },
                selfAvatarIdProvider = { null },
                assetBlacklistProvider = { app.linkpoint.core.scene.AssetBlacklistSnapshot.EMPTY },
                buildDiagnosticRayTargets = { _, _ -> emptyList() },
                onWorldPickProvider = { null },
                onDiagnosticPickProvider = { null },
                pickExecutor = { runnable -> runnable.run() },
                onEmptyWorldTap = session::clearObjectMediaFocus,
            )

            assertTrue(picker.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertFalse(session.mediaImplFor(objId, 0)?.focused == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SharedHudPassCoordinator onTap and activateVirtualPrim return false without throwing when touchObject throws IllegalStateException`() {
        val scene = SceneStore()
        val meshId = UUID.randomUUID()
        val hudRoot = SimObject(
            localId = 960L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.4f, 0.3f),
            sculpt = SculptInfo(assetId = meshId, type = 5),
        )
        scene.putForTest(hudRoot)

        val transform = HudLayoutTransform()
        val viewWidth = 1000
        val viewHeight = 1000
        val centerX = 500f
        val centerY = 500f

        var withMeshAttempts = 0
        val passWithMesh = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ ->
                withMeshAttempts++
                throw IllegalStateException("Not connected to Second Life")
            },
            requestMesh = {},
            peekMesh = { id, lod ->
                if (id == meshId) LlMesh.Decoded(lod = lod, faces = listOf(quadMeshFace(0)), hasSkin = false, skin = null) else null
            },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { 0 },
        )

        assertEquals(
            HudTapOutcome.MISS,
            passWithMesh.onTap(
                visibleIds = listOf(960L),
                transformFor = { transform },
                x = centerX,
                y = centerY,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
            ),
        )
        assertFalse(
            passWithMesh.activateVirtualPrim(
                visibleIds = listOf(960L),
                transformFor = { transform },
                localId = 960L,
                centerX = centerX,
                centerY = centerY,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
            ),
        )
        assertEquals(2, withMeshAttempts)

        // Also cover the default-face fallback branch in activateVirtualPrim when geometry is unavailable.
        var fallbackAttempts = 0
        val passWithoutMesh = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ ->
                fallbackAttempts++
                throw IllegalStateException("Not connected to Second Life")
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { 0 },
        )

        assertFalse(
            passWithoutMesh.activateVirtualPrim(
                visibleIds = listOf(960L),
                transformFor = { transform },
                localId = 960L,
                centerX = centerX,
                centerY = centerY,
                viewWidth = viewWidth,
                viewHeight = viewHeight,
            ),
        )
        assertEquals(1, fallbackAttempts)
    }

    @Test
    fun `SharedHudPassCoordinator session constructor guards touchObject while disconnected`() {
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = liveIoTestScope()
        try {
            val session = ViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val hudRoot = SimObject(
                localId = 961L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.05f, 0.4f, 0.3f),
            )
            session.scene.putForTest(hudRoot)

            val coordinator = SharedHudPassCoordinator(
                session = session,
                meshes = MeshFetcher(http, scope, { null }),
                sculpts = SculptFetcher(http, scope, { null }),
                lodFactorProvider = { 2.0f },
                geometrySignature = { 0 },
            )

            // Must not throw IllegalStateException when tapping or activating while disconnected.
            val _ = coordinator.onTap(
                visibleIds = listOf(961L),
                transformFor = { HudLayoutTransform() },
                x = 500f,
                y = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
            )
            val _ = coordinator.activateVirtualPrim(
                visibleIds = listOf(961L),
                transformFor = { HudLayoutTransform() },
                localId = 961L,
                centerX = 500f,
                centerY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `resolveEffectiveHudClickAction inherits non-avatar HUD root clickAction for TOUCH children without inheriting from wearing avatar`() {
        val scene = SceneStore()
        val avatar = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            clickAction = ClickAction.PAY,
        )
        val touchHudRoot = SimObject(
            localId = 700L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            clickAction = ClickAction.TOUCH,
        )
        val payHudRoot = SimObject(
            localId = 710L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            clickAction = ClickAction.PAY,
        )
        val inheritingChild = SimObject(
            localId = 711L,
            fullId = UUID.randomUUID(),
            parentId = 710L,
            pcode = PCode.PRIM,
            clickAction = ClickAction.TOUCH,
        )
        val overrideChild = SimObject(
            localId = 712L,
            fullId = UUID.randomUUID(),
            parentId = 710L,
            pcode = PCode.PRIM,
            clickAction = ClickAction.BUY,
        )
        val disabledChild = SimObject(
            localId = 713L,
            fullId = UUID.randomUUID(),
            parentId = 710L,
            pcode = PCode.PRIM,
            clickAction = ClickAction.DISABLED,
        )
        val ignoredChild = SimObject(
            localId = 714L,
            fullId = UUID.randomUUID(),
            parentId = 710L,
            pcode = PCode.PRIM,
            clickAction = ClickAction.IGNORE,
        )
        scene.putForTest(avatar)
        scene.putForTest(touchHudRoot)
        scene.putForTest(payHudRoot)
        scene.putForTest(inheritingChild)
        scene.putForTest(overrideChild)
        scene.putForTest(disabledChild)
        scene.putForTest(ignoredChild)

        assertEquals(
            "HUD root with TOUCH must never inherit wearing avatar clickAction",
            ClickAction.TOUCH,
            resolveEffectiveHudClickAction(touchHudRoot, scene),
        )
        assertEquals(ClickAction.PAY, resolveEffectiveHudClickAction(payHudRoot, scene))
        assertEquals(
            "HUD child with TOUCH must inherit HUD root clickAction",
            ClickAction.PAY,
            resolveEffectiveHudClickAction(inheritingChild, scene),
        )
        assertEquals(ClickAction.BUY, resolveEffectiveHudClickAction(overrideChild, scene))
        assertEquals(ClickAction.DISABLED, resolveEffectiveHudClickAction(disabledChild, scene))
        assertEquals(ClickAction.IGNORE, resolveEffectiveHudClickAction(ignoredChild, scene))
    }

    @Test
    fun `pickHud skips ClickAction IGNORE overlays so active HUD buttons behind them remain clickable`() {
        val scene = SceneStore()
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val backButton = SimObject(
            localId = 720L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.4f, 0.4f),
            clickAction = ClickAction.PAY,
        )
        val frontOverlayIgnored = SimObject(
            localId = 721L,
            fullId = UUID.randomUUID(),
            parentId = 720L,
            pcode = PCode.PRIM,
            position = Vec3(-0.08f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.5f, 0.5f),
            clickAction = ClickAction.IGNORE,
        )
        scene.putForTest(avatar)
        scene.putForTest(backButton)
        scene.putForTest(frontOverlayIgnored)

        val touches = ArrayList<RecordedTouch>()
        val clickActions = ArrayList<Pair<PickHit, Int>>()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("touch", id, face, pos, uv, st, n, b)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
            onHudClickActionProvider = { { hit, action -> clickActions += hit to action } },
        )

        // 1. With ClickAction.IGNORE overlay in front, pickHud passes through to the back button.
        val passThroughHit = coordinator.pickHud(720L, HudLayoutTransform(), 500f, 500f, 1000, 1000)
        assertNotNull("Expected pickHud to hit back button through IGNORE overlay", passThroughHit)
        assertEquals(720L, passThroughHit!!.pick.localId)
        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(720L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(1, clickActions.size)
        assertEquals(720L, clickActions[0].first.obj.localId)
        assertEquals(ClickAction.PAY, clickActions[0].second)
        assertTrue(touches.isEmpty())

        // 2. When the same front overlay is ClickAction.DISABLED, onTap returns CONSUMED_NO_OP with no touch or click action.
        clickActions.clear()
        scene.putForTest(frontOverlayIgnored.copy(clickAction = ClickAction.DISABLED))
        assertEquals(HudTapOutcome.CONSUMED_NO_OP, coordinator.onTap(listOf(720L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertTrue(clickActions.isEmpty())
        assertTrue(touches.isEmpty())

        // 3. When the front overlay is ClickAction.TOUCH, it inherits backButton's ClickAction.PAY.
        scene.putForTest(frontOverlayIgnored.copy(clickAction = ClickAction.TOUCH))
        val frontHit = coordinator.pickHud(720L, HudLayoutTransform(), 500f, 500f, 1000, 1000)
        assertNotNull(frontHit)
        assertEquals(721L, frontHit!!.pick.localId)
        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(listOf(720L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(1, clickActions.size)
        assertEquals(721L, clickActions[0].first.obj.localId)
        assertEquals(ClickAction.PAY, clickActions[0].second)
        assertTrue(touches.isEmpty())
    }

    @Test
    fun `onHudGrabDown routes PAY BUY OPEN PLAY OPEN_MEDIA suppresses DISABLED IGNORE SIT ZOOM and preserves media precedence and TOUCH grabs`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val touches = ArrayList<RecordedTouch>()
        val haptics = ArrayList<WorldHapticCue>()
        val mediaPicks = ArrayList<PickHit>()
        val clickActions = ArrayList<Pair<PickHit, Int>>()
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!

        val avatar = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            clickAction = ClickAction.PAY,
        )
        scene.putForTest(avatar)

        var currentRootId = 730L
        var currentLocalId = 730L
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, effect -> haptics += effect },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ ->
                HudPickHit(
                    hudRootId = currentRootId,
                    point = hudCenterPoint,
                    pick = HudPick(currentLocalId, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
                    position = Vec3(0f, 0.1f, 0.2f),
                )
            },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("update", id, face, pos, uv, st, n, b)
            },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
            },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
            onHudClickActionProvider = { { pick, action -> clickActions += pick to action } },
        )
        controls.setHudVisible(730L, true)

        // 1. Modal & media click actions route through onHudClickAction without beginTouchObject
        val routedActions = listOf(
            ClickAction.PAY,
            ClickAction.BUY,
            ClickAction.OPEN,
            ClickAction.PLAY,
            ClickAction.OPEN_MEDIA,
        )
        for (action in routedActions) {
            touches.clear()
            haptics.clear()
            clickActions.clear()
            scene.putForTest(
                SimObject(
                    localId = 730L,
                    fullId = UUID.randomUUID(),
                    parentId = 1L,
                    pcode = PCode.PRIM,
                    attachmentPoint = AttachmentPoint.HUD_CENTER,
                    clickAction = action,
                ),
            )
            currentRootId = 730L
            currentLocalId = 730L
            assertTrue("Expected action $action to be handled", controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertNull("Routed click action $action must not leave activeHudGrab", controls.activeHudGrab)
            assertTrue("Routed click action $action must not emit beginTouchObject", touches.isEmpty())
            assertTrue("Routed click action $action must defer haptics until pointer up", haptics.isEmpty())
            assertTrue("Routed click action $action must defer callback until pointer up", clickActions.isEmpty())

            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertNull("Routed click action $action must keep activeHudGrab null after pointer up", controls.activeHudGrab)
            assertTrue("Routed click action $action must not emit touch packets on pointer up", touches.isEmpty())
            assertEquals(listOf(WorldHapticCue.HUD_TAP), haptics)
            assertEquals(1, clickActions.size)
            assertEquals(action, clickActions[0].second)
        }

        // 2a. Consume-no-op actions return true to block world orbit/tap, with zero packets, zero haptics, and null activeHudGrab
        val consumeNoOpActions = listOf(
            ClickAction.DISABLED,
            ClickAction.SIT,
            ClickAction.ZOOM,
        )
        for (action in consumeNoOpActions) {
            touches.clear()
            haptics.clear()
            clickActions.clear()
            scene.putForTest(
                SimObject(
                    localId = 730L,
                    fullId = UUID.randomUUID(),
                    parentId = 1L,
                    pcode = PCode.PRIM,
                    attachmentPoint = AttachmentPoint.HUD_CENTER,
                    clickAction = action,
                ),
            )
            currentRootId = 730L
            currentLocalId = 730L
            assertTrue("Expected action $action to consume pointer", controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertNull("Consumed no-op action $action must leave activeHudGrab null", controls.activeHudGrab)
            assertTrue("Consumed no-op action $action must not emit touch packets", touches.isEmpty())
            assertTrue("Consumed no-op action $action must not fire haptics", haptics.isEmpty())
            assertTrue("Consumed no-op action $action must not invoke onHudClickAction", clickActions.isEmpty())
        }

        // 2b. ClickAction.IGNORE passes through (returns false) with zero packets and zero haptics
        touches.clear()
        haptics.clear()
        clickActions.clear()
        scene.putForTest(
            SimObject(
                localId = 730L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                clickAction = ClickAction.IGNORE,
            ),
        )
        currentRootId = 730L
        currentLocalId = 730L
        assertFalse("Expected ClickAction.IGNORE to pass through (return false)", controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertNull(controls.activeHudGrab)
        assertTrue("ClickAction.IGNORE must not emit touch packets", touches.isEmpty())
        assertTrue("ClickAction.IGNORE must not fire haptics", haptics.isEmpty())
        assertTrue("ClickAction.IGNORE must not invoke onHudClickAction", clickActions.isEmpty())

        // 3. First-click Shared Media takes precedence over ClickAction.PAY
        touches.clear()
        haptics.clear()
        mediaPicks.clear()
        clickActions.clear()
        val firstClickEntry = MediaEntry(
            homeUrl = "https://example.com/hud-media",
            currentUrl = "https://example.com/hud-media",
            firstClickInteract = true,
        )
        scene.putForTest(
            SimObject(
                localId = 730L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                clickAction = ClickAction.PAY,
                mediaEntries = listOf(firstClickEntry),
            ),
        )
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        assertTrue(clickActions.isEmpty())
        assertTrue(haptics.isEmpty())
        controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
        assertEquals(1, mediaPicks.size)
        assertTrue("First-click Shared Media must take precedence over onHudClickAction", clickActions.isEmpty())
        assertTrue(touches.isEmpty())
        assertEquals(listOf(WorldHapticCue.HUD_TAP), haptics)

        // 4. Child prim with TOUCH inherits root PAY; root with TOUCH never inherits avatar PAY
        touches.clear()
        haptics.clear()
        clickActions.clear()
        val payRoot = SimObject(
            localId = 730L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            clickAction = ClickAction.PAY,
        )
        val childBtn = SimObject(
            localId = 731L,
            fullId = UUID.randomUUID(),
            parentId = 730L,
            pcode = PCode.PRIM,
            clickAction = ClickAction.TOUCH,
        )
        scene.putForTest(payRoot)
        scene.putForTest(childBtn)
        currentRootId = 730L
        currentLocalId = 731L
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertTrue(clickActions.isEmpty())
        controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
        assertEquals(1, clickActions.size)
        assertEquals(731L, clickActions[0].first.obj.localId)
        assertEquals(ClickAction.PAY, clickActions[0].second)
        assertTrue(touches.isEmpty())

        // Root with TOUCH must start sustained grab (never inherit avatar's ClickAction.PAY)
        touches.clear()
        haptics.clear()
        clickActions.clear()
        scene.putForTest(payRoot.copy(clickAction = ClickAction.TOUCH))
        currentRootId = 730L
        currentLocalId = 730L
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertNotNull("TOUCH HUD root must establish activeHudGrab", controls.activeHudGrab)
        assertTrue(clickActions.isEmpty())
        assertEquals(listOf("begin"), touches.map { it.phase })
        controls.onHudGrabMove(1000, 1000, 520f, 500f)
        controls.onHudGrabUp(1000, 1000, 530f, 500f)
        assertEquals(listOf("begin", "update", "end"), touches.map { it.phase })
    }

    @Test
    fun `SharedHudPassCoordinator virtualNodes excludes DISABLED and IGNORE and activateVirtualPrim routes click actions`() {
        val scene = SceneStore()
        val avatar = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            clickAction = ClickAction.PAY,
        )
        val meshId = UUID.randomUUID()
        val hudRoot = SimObject(
            localId = 740L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.3f, 0.3f),
            clickAction = ClickAction.TOUCH,
        )
        val payChild = SimObject(
            localId = 741L,
            fullId = UUID.randomUUID(),
            parentId = 740L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.1f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            clickAction = ClickAction.PAY,
        )
        val openStreamingMeshChild = SimObject(
            localId = 742L,
            fullId = UUID.randomUUID(),
            parentId = 740L,
            pcode = PCode.PRIM,
            position = Vec3(0f, -0.1f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            sculpt = SculptInfo(meshId, 5),
            clickAction = ClickAction.OPEN,
        )
        val disabledChild = SimObject(
            localId = 743L,
            fullId = UUID.randomUUID(),
            parentId = 740L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            clickAction = ClickAction.DISABLED,
        )
        val ignoredChild = SimObject(
            localId = 744L,
            fullId = UUID.randomUUID(),
            parentId = 740L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, -0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            clickAction = ClickAction.IGNORE,
        )
        val sitChild = SimObject(
            localId = 745L,
            fullId = UUID.randomUUID(),
            parentId = 740L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.15f, 0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            clickAction = ClickAction.SIT,
        )
        val zoomChild = SimObject(
            localId = 746L,
            fullId = UUID.randomUUID(),
            parentId = 740L,
            pcode = PCode.PRIM,
            position = Vec3(0f, -0.15f, -0.1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            clickAction = ClickAction.ZOOM,
        )
        listOf(avatar, hudRoot, payChild, openStreamingMeshChild, disabledChild, ignoredChild, sitChild, zoomChild)
            .forEach(scene::putForTest)

        val touches = ArrayList<RecordedTouch>()
        val clickActions = ArrayList<Pair<PickHit, Int>>()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("touch", id, face, pos, uv, st, n, b)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null }, // Keep openStreamingMeshChild in streaming-mesh fallback
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
            onHudClickActionProvider = { { hit, action -> clickActions += hit to action } },
        )

        val nodes = coordinator.virtualNodes(listOf(740L), { HudLayoutTransform() }, 1000, 1000)
        val nodeIds = nodes.map { it.localId }.toSet()
        assertTrue(740L in nodeIds)
        assertTrue(741L in nodeIds)
        assertTrue(742L in nodeIds)
        assertFalse("DISABLED prim must be excluded from virtualNodes", 743L in nodeIds)
        assertFalse("IGNORE prim must be excluded from virtualNodes", 744L in nodeIds)

        // Ray-picked PAY child routes through onHudClickAction without touchObject
        val payNode = nodes.first { it.localId == 741L }
        assertTrue(
            coordinator.activateVirtualPrim(
                listOf(740L),
                { HudLayoutTransform() },
                741L,
                payNode.centerXPx,
                payNode.centerYPx,
                1000,
                1000,
            ),
        )
        assertEquals(1, clickActions.size)
        assertEquals(741L, clickActions[0].first.obj.localId)
        assertEquals(ClickAction.PAY, clickActions[0].second)
        assertTrue(touches.isEmpty())

        // Streaming-mesh OPEN child routes through onHudClickAction via fallback path
        clickActions.clear()
        val openNode = nodes.first { it.localId == 742L }
        assertTrue(
            coordinator.activateVirtualPrim(
                listOf(740L),
                { HudLayoutTransform() },
                742L,
                openNode.centerXPx,
                openNode.centerYPx,
                1000,
                1000,
            ),
        )
        assertEquals(1, clickActions.size)
        assertEquals(742L, clickActions[0].first.obj.localId)
        assertEquals(ClickAction.OPEN, clickActions[0].second)
        assertTrue(touches.isEmpty())

        // DISABLED, IGNORE, SIT, and ZOOM are suppressed on direct activateVirtualPrim calls
        clickActions.clear()
        for (suppressedId in listOf(743L, 744L, 745L, 746L)) {
            assertFalse(
                "Expected activateVirtualPrim to return false for $suppressedId",
                coordinator.activateVirtualPrim(listOf(740L), { HudLayoutTransform() }, suppressedId, 500f, 500f, 1000, 1000),
            )
        }
        assertTrue(clickActions.isEmpty())
        assertTrue(touches.isEmpty())

        // TOUCH root still triggers touchObject (never inherits wearing avatar's PAY)
        val rootNode = nodes.first { it.localId == 740L }
        assertTrue(
            coordinator.activateVirtualPrim(
                listOf(740L),
                { HudLayoutTransform() },
                740L,
                rootNode.centerXPx,
                rootNode.centerYPx,
                1000,
                1000,
            ),
        )
        assertTrue(clickActions.isEmpty())
        assertEquals(1, touches.size)
        assertEquals(740L, touches[0].localId)
    }

    @Test
    fun `SharedHudControlCoordinator enforces RLVa showhud and touchhud gates without clearing MultiHudState`() {
        val scene = SceneStore()
        val hudAlphaUuid = UUID.randomUUID()
        val hudBetaUuid = UUID.randomUUID()
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
        val hudTopRightPoint = AttachmentPoint.of(AttachmentPoint.HUD_TOP_RIGHT)!!
        val hudAlpha = SimObject(
            localId = 810L,
            fullId = hudAlphaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            scale = Vec3(0.1f, 0.4f, 0.4f),
            clickAction = ClickAction.PAY,
            mediaEntries = listOf(
                MediaEntry(
                    currentUrl = "https://example.org/hud",
                    homeUrl = "https://example.org/hud",
                    firstClickInteract = true,
                ),
            ),
        )
        val hudBeta = SimObject(
            localId = 820L,
            fullId = hudBetaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            scale = Vec3(0.1f, 0.4f, 0.4f),
            clickAction = ClickAction.TOUCH,
        )
        scene.putForTest(hudAlpha)
        scene.putForTest(hudBeta)

        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        val controller = UUID.randomUUID()
        val multiHudState = MultiHudState()
        val _ = multiHudState.showAll(listOf(810L, 820L))

        val hitAlpha = HudPickHit(
            hudRootId = 810L,
            point = hudCenterPoint,
            pick = HudPick(
                localId = 810L,
                faceIndex = 0,
                position = Vec3.ZERO,
                uv = Vec3(0.5f, 0.5f, 0f),
                st = Vec3(0.5f, 0.5f, 0f),
                depth = 1f,
                normal = Vec3(-1f, 0f, 0f),
                binormal = Vec3(0f, 1f, 0f),
            ),
            position = Vec3(0f, 0f, 0f),
        )
        val hitBeta = HudPickHit(
            hudRootId = 820L,
            point = hudTopRightPoint,
            pick = HudPick(
                localId = 820L,
                faceIndex = 0,
                position = Vec3.ZERO,
                uv = Vec3(0.5f, 0.5f, 0f),
                st = Vec3(0.5f, 0.5f, 0f),
                depth = 1f,
                normal = Vec3(-1f, 0f, 0f),
                binormal = Vec3(0f, 1f, 0f),
            ),
            position = Vec3(0f, 0f, 0f),
        )

        var invalidations = 0
        var tapCalls = 0
        var virtualCalls = 0
        var mediaPicks = 0
        var clickActions = 0
        var hudStateMutations = 0
        val touches = mutableListOf<String>()

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = {
                VirtualWorldNode(
                    virtualId = WorldSurfaceView.hudVirtualId(810L),
                    boundsInParent = Rect(0, 0, 100, 100),
                    label = "Alpha",
                    roleDescription = "HUD button",
                    isHudPrim = true,
                    localId = 810L,
                    centerXPx = 50f,
                    centerYPx = 50f,
                )
            },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, _, _, _ -> if (x < 500f) hitAlpha else hitBeta },
            pickHud = { id, _, _, _, _, _ -> if (id == 810L) hitAlpha else hitBeta },
            onTap = { _, _, _, _ ->
                tapCalls++
                HudTapOutcome.HANDLED
            },
            activateVirtualPrim = { _, _, _, _, _ ->
                virtualCalls++
                true
            },
            beginTouchObject = { id, _, _, _, _, _, _ ->
                touches += "begin:$id"
                true
            },
            updateTouchObject = { id, _, _, _, _, _, _ -> touches += "update:$id" },
            endTouchObject = { id, _, _, _, _, _, _ -> touches += "end:$id" },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            onHudMediaPickProvider = { { mediaPicks++ } },
            onHudClickActionProvider = { { _, _ -> clickActions++ } },
            canShowHudProvider = rlva::canShowHud,
            canTouchHudProvider = rlva::canTouchHud,
            onHudStateMutated = { hudStateMutations++ },
        )

        // Baseline: both HUDs visible and interactive; start a grab on hudBeta
        assertEquals(listOf(810L, 820L), controls.effectiveVisibleHudIds)
        assertTrue(controls.hitsVisibleHud(800f, 500f, 1000, 1000))
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 800f, 500f))
        assertNotNull(controls.activeHudGrab)

        // Activate @touchhud=n with exception for hudAlpha only -> sync cancels hudBeta grab & invalidates nodes
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=n,touchhud:$hudAlphaUuid=add")
        val invBeforeSync = invalidations
        assertTrue(controls.syncRlvaHudRestrictions())
        assertNull(controls.activeHudGrab)
        assertTrue(touches.contains("end:820"))
        assertTrue(invalidations > invBeforeSync)

        // hudBeta is locked: hitsVisibleHud, onHudGrabDown, dispatchHudTap all reject without sending touches
        assertFalse(controls.hitsVisibleHud(800f, 500f, 1000, 1000))
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 800f, 500f))
        assertEquals(false, controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(0, tapCalls)

        // hudAlpha is excepted: hitsVisibleHud, media pick (on pointer up), and focused activation still work
        assertTrue(controls.hitsVisibleHud(200f, 500f, 1000, 1000))
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 200f, 500f))
        assertEquals(0, mediaPicks)
        controls.onHudGrabUp(null, 1000, 1000, 200f, 500f)
        assertEquals(1, mediaPicks)
        assertTrue(controls.activateFocusedHudPrim())
        assertEquals(1, virtualCalls)

        // Enter HUD edit mode, then activate @showhud=n -> effectiveVisibleHudIds becomes empty, MultiHudState & durable revision preserved
        controls.startEditingHud(810L)
        assertTrue(controls.hudEditLayoutMode)
        val durableRevBeforeShowHud = multiHudState.durableStateRevision
        val mutationsBeforeShowHud = hudStateMutations
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=n")
        assertTrue(controls.effectiveVisibleHudIds.isEmpty())
        assertEquals(listOf(820L, 810L), controls.visibleHudIds)
        assertTrue(controls.syncRlvaHudRestrictions())
        assertFalse(controls.hudEditLayoutMode)
        assertFalse(controls.isHudEditActive())
        assertFalse(controls.hitsVisibleHud(200f, 500f, 1000, 1000))
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 200f, 500f))
        assertNull(controls.dispatchHudTap(null, 200f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertFalse(controls.activateFocusedHudPrim())
        assertFalse(controls.bringHudToFront(820L))
        controls.setHudVisible(810L, false)
        controls.toggleHudVisibility(820L)
        controls.hideAllHuds()
        controls.showAllHuds()
        controls.startEditingHud(810L)
        assertFalse(controls.hudEditLayoutMode)
        assertEquals(listOf(820L, 810L), controls.visibleHudIds)
        assertEquals(durableRevBeforeShowHud, multiHudState.durableStateRevision)
        assertEquals(mutationsBeforeShowHud, hudStateMutations)
        assertEquals(1, mediaPicks)
        assertEquals(0, clickActions)
        assertEquals(1, virtualCalls)

        // Lifting @showhud=y restores effectiveVisibleHudIds from preserved MultiHudState
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=y")
        assertEquals(listOf(820L, 810L), controls.effectiveVisibleHudIds)
        assertEquals(durableRevBeforeShowHud, multiHudState.durableStateRevision)
        assertEquals(mutationsBeforeShowHud, hudStateMutations)
    }

    @Test
    fun `SharedHudPassCoordinator enforces RLVa showhud and touchhud gates across onTap, activateVirtualPrim, virtualNodes, and projectedHoverLabels`() {
        val scene = SceneStore()
        val hudAlphaUuid = UUID.randomUUID()
        val hudBetaUuid = UUID.randomUUID()
        val meshAlphaId = UUID.randomUUID()
        val meshBetaId = UUID.randomUUID()
        val hudAlpha = SimObject(
            localId = 830L,
            fullId = hudAlphaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            scale = Vec3(0.1f, 0.4f, 0.4f),
            sculpt = SculptInfo(meshAlphaId, 5),
            text = "Alpha Status",
            textColor = 0xFFFFFFFF.toInt(),
            clickAction = ClickAction.TOUCH,
        )
        val hudBeta = SimObject(
            localId = 840L,
            fullId = hudBetaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            scale = Vec3(0.1f, 0.4f, 0.4f),
            sculpt = SculptInfo(meshBetaId, 5),
            text = "Beta Status",
            textColor = 0xFFFFFFFF.toInt(),
            clickAction = ClickAction.PAY,
        )
        scene.putForTest(hudAlpha)
        scene.putForTest(hudBeta)

        val decodedAlpha = LlMesh.Decoded(lod = "high_lod", faces = listOf(quadMeshFace(0)), hasSkin = false, skin = null)
        val decodedBeta = LlMesh.Decoded(lod = "high_lod", faces = listOf(quadMeshFace(0)), hasSkin = false, skin = null)
        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        val controller = UUID.randomUUID()
        val touches = mutableListOf<Long>()
        val clickActions = mutableListOf<Long>()
        val mediaPicks = mutableListOf<Long>()

        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { if (it == hudAlphaUuid) "Alpha HUD" else "Beta HUD" },
            touchObject = { localId, _, _, _, _, _, _ -> touches += localId },
            requestMesh = {},
            peekMesh = { id, _ ->
                when (id) {
                    meshAlphaId -> decodedAlpha
                    meshBetaId -> decodedBeta
                    else -> null
                }
            },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2f },
            geometrySignature = { it.params.hashCode() },
            onHudMediaPickProvider = { { hit -> mediaPicks += hit.obj.localId } },
            onHudClickActionProvider = { { hit, _ -> clickActions += hit.obj.localId } },
            canShowHudProvider = rlva::canShowHud,
            canTouchHudProvider = rlva::canTouchHud,
        )

        val visibleIds = listOf(830L, 840L)

        // Unrestricted: both HUDs emit virtual nodes and hover labels
        val baselineNodes = coordinator.virtualNodes(visibleIds, { HudLayoutTransform() }, 1000, 1000)
        assertEquals(setOf(830L, 840L), baselineNodes.map { it.localId }.toSet())
        val baselineLabels = coordinator.projectedHoverLabels(visibleIds, { HudLayoutTransform() }, 1000, 1000)
        assertEquals(setOf(830L, 840L), baselineLabels.map { it.localId }.toSet())

        val alphaNode = baselineNodes.first { it.localId == 830L }
        val betaNode = baselineNodes.first { it.localId == 840L }

        // @touchhud=n with @touchhud:<alpha>=add: hover labels stay visible for both, virtualNodes & taps allow only alpha
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=n,touchhud:$hudAlphaUuid=add")
        val restrictedNodes = coordinator.virtualNodes(visibleIds, { HudLayoutTransform() }, 1000, 1000)
        assertEquals(listOf(830L), restrictedNodes.map { it.localId })
        assertEquals(2, coordinator.projectedHoverLabels(visibleIds, { HudLayoutTransform() }, 1000, 1000).size)

        assertEquals(HudTapOutcome.CONSUMED_NO_OP, coordinator.onTap(visibleIds, { HudLayoutTransform() }, betaNode.centerXPx, betaNode.centerYPx, 1000, 1000))
        assertFalse(coordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 840L, betaNode.centerXPx, betaNode.centerYPx, 1000, 1000))
        assertTrue(clickActions.isEmpty())
        assertTrue(mediaPicks.isEmpty())

        assertEquals(HudTapOutcome.HANDLED, coordinator.onTap(visibleIds, { HudLayoutTransform() }, alphaNode.centerXPx, alphaNode.centerYPx, 1000, 1000))
        assertTrue(coordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 830L, alphaNode.centerXPx, alphaNode.centerYPx, 1000, 1000))
        assertEquals(listOf(830L, 830L), touches)

        // @showhud=n hides virtualNodes, hover labels, onTap, and activateVirtualPrim for all HUDs (even excepted alpha)
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=n")
        assertTrue(coordinator.virtualNodes(visibleIds, { HudLayoutTransform() }, 1000, 1000).isEmpty())
        assertTrue(coordinator.projectedHoverLabels(visibleIds, { HudLayoutTransform() }, 1000, 1000).isEmpty())
        assertEquals(HudTapOutcome.MISS, coordinator.onTap(visibleIds, { HudLayoutTransform() }, alphaNode.centerXPx, alphaNode.centerYPx, 1000, 1000))
        assertFalse(coordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 830L, alphaNode.centerXPx, alphaNode.centerYPx, 1000, 1000))
        assertEquals(2, touches.size)

        // Lifting @clear restores everything
        val _ = rlva.processCommand(controller, "Blindfold", "@clear")
        val _ = rlva.processCommand(controller, "Cuffs", "@clear")
        assertEquals(2, coordinator.virtualNodes(visibleIds, { HudLayoutTransform() }, 1000, 1000).size)
        assertEquals(2, coordinator.projectedHoverLabels(visibleIds, { HudLayoutTransform() }, 1000, 1000).size)
        assertTrue(coordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 840L, betaNode.centerXPx, betaNode.centerYPx, 1000, 1000))
        assertEquals(listOf(840L), clickActions)
    }

    @Test
    fun `ViewerSession-wired HUD coordinators enforce sharedMediaEnabled and single-focus transitions across renderers`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
            val session = ViewerSession(http = http, scope = scope)
            val hudAId = UUID.randomUUID()
            val hudBId = UUID.randomUUID()
            val manualEntryA = MediaEntry(homeUrl = "https://example.com/a", firstClickInteract = false)
            val manualEntryB = MediaEntry(homeUrl = "https://example.com/b", firstClickInteract = false)
            val hudA = SimObject(
                localId = 980L,
                fullId = hudAId,
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                scale = Vec3(0.1f, 0.5f, 0.5f),
                mediaEntries = listOf(manualEntryA),
            )
            val hudB = SimObject(
                localId = 981L,
                fullId = hudBId,
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                scale = Vec3(0.1f, 0.5f, 0.5f),
                mediaEntries = listOf(manualEntryB),
            )
            session.scene.putForTest(hudA)
            session.scene.putForTest(hudB)

            val fakeEngine = FakeWorldRenderEngine()
            val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
            var activeLocalId = 980L
            val mediaPicks = mutableListOf<PickHit>()

            val controls = SharedHudControlCoordinator(
                session = session,
                multiHudState = MultiHudState(),
                isDestroyed = { false },
                isStereoPreviewEnabled = { false },
                isDiagnosticPickMode = { false },
                isHapticsEnabled = { false },
                surfaceProvider = { null },
                pickAt = { _, _, _, _ ->
                    HudPickHit(
                        hudRootId = activeLocalId,
                        point = hudCenterPoint,
                        pick = HudPick(activeLocalId, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
                        position = Vec3.ZERO,
                    )
                },
                pickHud = { _, _, _, _, _, _ -> null },
                onTap = { _, _, _, _ -> HudTapOutcome.MISS },
                activateVirtualPrim = { _, _, _, _, _ -> false },
                onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
                mediaEnabledProvider = { fakeEngine.sharedMediaEnabled },
            )
            controls.setHudVisible(980L, true)
            controls.setHudVisible(981L, true)

            // Tap HUD A -> focuses HUD A in ViewerSession on pointer up
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertFalse(session.mediaImplFor(hudAId, 0)?.focused == true)
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertTrue(mediaPicks.isEmpty())
            assertTrue(session.mediaImplFor(hudAId, 0)?.focused == true)

            // Tap HUD B -> clears focus on HUD A and focuses HUD B on pointer up
            activeLocalId = 981L
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(session.mediaImplFor(hudAId, 0)?.focused == true)
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertTrue(mediaPicks.isEmpty())
            assertFalse(session.mediaImplFor(hudAId, 0)?.focused == true)
            assertTrue(session.mediaImplFor(hudBId, 0)?.focused == true)

            // Second tap on HUD B -> opens SharedMediaSheet on pointer up
            assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            controls.onHudGrabUp(null, 1000, 1000, 500f, 500f)
            assertEquals(1, mediaPicks.size)
            assertEquals(981L, mediaPicks[0].obj.localId)

            // Turning sharedMediaEnabled off blocks opens even while HUD B is focused and clears focus
            fakeEngine.sharedMediaEnabled = false
            mediaPicks.clear()
            assertFalse(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
            assertTrue(mediaPicks.isEmpty())
            assertFalse(session.mediaImplFor(hudBId, 0)?.focused == true)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `SharedViewportPickCoordinator clears active object media focus when tapping empty world space`() {
        val scene = SceneStore()
        var emptyTapCleared = 0
        val hudControls = SharedHudControlCoordinator(
            multiHudState = MultiHudState(),
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )
        val pickingSupport = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = SharedRenderResourcePool(),
            lodFactorProvider = { 2f },
            peekMesh = { _, _ -> null },
            requestMesh = {},
            requestSculpt = { false },
            peekSculpt = { null },
        )
        val viewportPicker = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = CameraRig(),
            hudControls = hudControls,
            pickingSupport = pickingSupport,
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isStereoHeadTrackingPaused = { false },
            lastStereoEyesProvider = { null },
            lastCameraPoseProvider = { CameraPose(eye = Vec3(0f, -5f, 2f), center = Vec3(0f, 0f, 2f), up = Vec3(0f, 0f, 1f)) },
            targetProvider = { Vec3(0f, 0f, 2f) },
            fovDegreesProvider = { 60f },
            isDiagnosticPickMode = { false },
            setDiagnosticPickMode = {},
            ownLocalIdProvider = { null },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot() },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { null },
            onDiagnosticPickProvider = { null },
            pickExecutor = { runnable -> runnable.run() },
            onEmptyWorldTap = { emptyTapCleared++ },
        )

        assertTrue(
            viewportPicker.dispatchViewportTap(
                hostView = null,
                tapX = 500f,
                tapY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                postToMainThread = { it() },
            ),
        )
        assertEquals(1, emptyTapCleared)
    }

    @Test
    fun `SharedHudControlCoordinator promotes tapped background HUD on grab, tap, edit, and panel action while respecting edit mode and RLVa`() {
        val scene = SceneStore()
        val hudAlphaUuid = UUID.randomUUID()
        val hudBetaUuid = UUID.randomUUID()
        val hudAlpha = SimObject(
            localId = 910L,
            fullId = hudAlphaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.25f, 0.25f),
        )
        val hudBeta = SimObject(
            localId = 920L,
            fullId = hudBetaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.25f, 0.25f),
        )
        scene.putForTest(hudAlpha)
        scene.putForTest(hudBeta)

        val multiHudState = MultiHudState()
        assertTrue(
            multiHudState.reconcileWornHuds(
                listOf(
                    WornHudIdentity(localId = 910L, fullId = hudAlphaUuid),
                    WornHudIdentity(localId = 920L, fullId = hudBetaUuid),
                ),
            ),
        )
        assertEquals(listOf(910L, 920L), multiHudState.visibleHudIds)

        var canShow = true
        var blockedTouchUuid: UUID? = null
        var invalidations = 0
        var durableMutations = 0
        val alphaHit = HudPickHit(
            hudRootId = 910L,
            point = AttachmentPoint.of(AttachmentPoint.HUD_TOP_LEFT)!!,
            pick = HudPick(910L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
            position = Vec3.ZERO,
        )
        val betaHit = HudPickHit(
            hudRootId = 920L,
            point = AttachmentPoint.of(AttachmentPoint.HUD_TOP_RIGHT)!!,
            pick = HudPick(920L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 0.1f),
            position = Vec3.ZERO,
        )

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, _, _, _ -> if (x < 500f) alphaHit else betaHit },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.HANDLED },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            canShowHudProvider = { canShow },
            canTouchHudProvider = { childUuid, rootUuid ->
                (childUuid == null || childUuid != blockedTouchUuid) &&
                    (rootUuid == null || rootUuid != blockedTouchUuid)
            },
            onHudStateMutated = { durableMutations++ },
        )

        val durableRevBefore = multiHudState.durableStateRevision

        // 1. Grab down on background HUD 910 promotes it to front, updates active target, and invalidates virtual nodes.
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 200f, 500f))
        assertEquals(listOf(920L, 910L), controls.visibleHudIds)
        assertEquals(910L, controls.displayedHudId)
        assertEquals(910L, multiHudState.activeEditHudId)
        assertEquals(1, invalidations)
        assertEquals(durableRevBefore, multiHudState.durableStateRevision)
        assertEquals(0, durableMutations)
        controls.cancelActiveHudGrab()

        // 2. Dispatch tap on background HUD 920 promotes it to front, updates active target, and invalidates virtual nodes.
        assertEquals(true, controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(listOf(910L, 920L), controls.visibleHudIds)
        assertEquals(920L, controls.displayedHudId)
        assertEquals(920L, multiHudState.activeEditHudId)
        assertEquals(2, invalidations)

        // 3. RLVa @touchhud blocks touching 910 -> no promotion on grab or tap.
        blockedTouchUuid = hudAlphaUuid
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 200f, 500f))
        assertEquals(false, controls.dispatchHudTap(null, 200f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(listOf(910L, 920L), controls.visibleHudIds)
        assertEquals(920L, controls.displayedHudId)
        assertEquals(920L, multiHudState.activeEditHudId)
        assertEquals(2, invalidations)
        blockedTouchUuid = null

        // 4. Adjust mode suppresses tap/grab promotion, while startEditingHud raises the edited HUD.
        controls.startEditingHud(910L)
        assertTrue(controls.hudEditLayoutMode)
        assertEquals(listOf(920L, 910L), controls.visibleHudIds)
        assertEquals(910L, controls.displayedHudId)
        assertEquals(910L, multiHudState.activeEditHudId)
        val invBeforeEditTap = invalidations
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 800f, 500f))
        assertEquals(false, controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(listOf(920L, 910L), controls.visibleHudIds)
        assertEquals(910L, controls.displayedHudId)
        assertEquals(910L, multiHudState.activeEditHudId)
        assertEquals(invBeforeEditTap, invalidations)
        controls.hudEditLayoutMode = false

        // 5. Panel bringHudToFront promotes background HUD and is a no-op when already front or hidden by @showhud=n.
        assertTrue(controls.bringHudToFront(920L))
        assertEquals(listOf(910L, 920L), controls.visibleHudIds)
        assertEquals(920L, controls.displayedHudId)
        assertEquals(920L, multiHudState.activeEditHudId)
        assertEquals(invBeforeEditTap + 1, invalidations)
        assertFalse(controls.bringHudToFront(920L))
        assertEquals(920L, controls.displayedHudId)
        assertEquals(920L, multiHudState.activeEditHudId)
        assertEquals(invBeforeEditTap + 1, invalidations)

        canShow = false
        assertFalse(controls.bringHudToFront(910L))
        assertEquals(listOf(910L, 920L), controls.visibleHudIds)
        assertEquals(920L, controls.displayedHudId)
        assertEquals(920L, multiHudState.activeEditHudId)
        assertEquals(invBeforeEditTap + 1, invalidations)
        assertEquals(durableRevBefore, multiHudState.durableStateRevision)
        assertEquals(0, durableMutations)

        // 6. Subsequent pan, pinch, and reset layout mutations target the newly promoted HUD.
        canShow = true
        assertTrue(controls.bringHudToFront(910L))
        assertEquals(listOf(920L, 910L), controls.visibleHudIds)
        assertEquals(910L, controls.displayedHudId)
        assertEquals(910L, multiHudState.activeEditHudId)

        controls.onHudPan(panDx = -100f, panDy = 50f, viewHeight = 1000)
        controls.onHudPinch(1.25f)
        val promotedTransform = controls.hudTransformFor(910L)
        val backgroundTransform = controls.hudTransformFor(920L)
        assertEquals(1.25f, promotedTransform.scaleFactor, 1e-4f)
        assertEquals(0.2f, promotedTransform.offsetX, 1e-4f)
        assertEquals(-0.1f, promotedTransform.offsetY, 1e-4f)
        assertEquals(1f, backgroundTransform.scaleFactor, 1e-4f)
        assertEquals(0f, backgroundTransform.offsetX, 1e-4f)
        assertEquals(0f, backgroundTransform.offsetY, 1e-4f)

        controls.resetHudLayout()
        val resetTransform = controls.hudTransformFor(910L)
        assertEquals(1f, resetTransform.scaleFactor, 1e-4f)
        assertEquals(0f, resetTransform.offsetX, 1e-4f)
        assertEquals(0f, resetTransform.offsetY, 1e-4f)
    }

    @Test
    fun `ViewportTouchController prevents camera orbit on DISABLED SIT ZOOM HUD prims and passes through IGNORE`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        scene.putForTest(avatar)

        val touches = ArrayList<RecordedTouch>()
        val haptics = ArrayList<WorldHapticCue>()
        val clickActions = ArrayList<Pair<PickHit, Int>>()
        val passCoordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("tap", id, face, pos, uv, st, n, b)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
            onHudClickActionProvider = { { hit, action -> clickActions += hit to action } },
        )
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, effect -> haptics += effect },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, y, w, h -> passCoordinator.pickAt(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            pickHud = { id, x, y, w, h, targetLocalId -> passCoordinator.pickHud(id, multiHudState.transformFor(id), x, y, w, h, targetLocalId) },
            onTap = { x, y, w, h -> passCoordinator.onTap(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            activateVirtualPrim = { id, cx, cy, w, h ->
                passCoordinator.activateVirtualPrim(multiHudState.visibleHudIds, multiHudState::transformFor, id, cx, cy, w, h)
            },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("update", id, face, pos, uv, st, n, b)
            },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
            },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            onHudClickActionProvider = { { hit, action -> clickActions += hit to action } },
        )

        val stubView = object : View(null) {}
        val rig = CameraRig().apply {
            yaw = 0.75f
            pitch = 0.25f
        }
        var singleTapCalls = 0
        val controller = ViewportTouchController(
            cameraRig = rig,
            touchSlopPx = 16f,
            onHudGrabDown = { v, x, y -> controls.onHudGrabDown(v, 1000, 1000, x, y) },
            onHudGrabMove = { _, x, y -> controls.onHudGrabMove(1000, 1000, x, y) },
            onHudGrabUp = { _, x, y -> controls.onHudGrabUp(1000, 1000, x, y) },
            onHudGrabCancel = { controls.onHudGrabCancel() },
            onFallbackTap = { _, _, _ -> singleTapCalls++ },
        )

        controls.setHudVisible(940L, true)

        // 1. DISABLED, SIT, and ZOOM HUD panels absorb drags with zero camera orbit, zero packets, zero haptics
        for (action in listOf(ClickAction.DISABLED, ClickAction.SIT, ClickAction.ZOOM)) {
            touches.clear()
            haptics.clear()
            clickActions.clear()
            singleTapCalls = 0
            rig.yaw = 0.75f
            rig.pitch = 0.25f

            scene.putForTest(
                SimObject(
                    localId = 940L,
                    fullId = UUID.randomUUID(),
                    parentId = 1L,
                    pcode = PCode.PRIM,
                    attachmentPoint = AttachmentPoint.HUD_CENTER,
                    position = Vec3.ZERO,
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.05f, 0.8f, 0.8f),
                    clickAction = action,
                ),
            )

            controller.dispatchDown(stubView, pointerId = 0, x = 500f, y = 500f, eventTimeMs = 1_000L)
            assertNull("activeHudGrab must remain null for $action", controls.activeHudGrab)
            controller.dispatchMove(stubView, viewHeight = 1000) { if (it == 0) 530f to 520f else null }
            controller.dispatchMove(stubView, viewHeight = 1000) { if (it == 0) 650f to 580f else null }
            controller.dispatchUp(stubView, pointerId = 0, x = 650f, y = 580f, eventTimeMs = 1_050L, invokePerformClick = {})

            assertEquals("Camera yaw must not orbit when dragging on $action HUD prim", 0.75f, rig.yaw, 1e-5f)
            assertEquals("Camera pitch must not orbit when dragging on $action HUD prim", 0.25f, rig.pitch, 1e-5f)
            assertEquals("No viewport single-tap may fire for $action HUD prim", 0, singleTapCalls)
            assertTrue("No ObjectGrab/Update/DeGrab packets may emit for $action HUD prim", touches.isEmpty())
            assertTrue("No onHudClickAction may fire for $action HUD prim", clickActions.isEmpty())
            assertTrue("No haptics may fire for $action HUD prim", haptics.isEmpty())
            assertFalse(
                "activateVirtualPrim must return false for $action",
                passCoordinator.activateVirtualPrim(listOf(940L), { HudLayoutTransform() }, 940L, 500f, 500f, 1000, 1000),
            )
        }

        // 2. ClickAction.IGNORE HUD panel passes drag through to 3D camera orbit
        touches.clear()
        haptics.clear()
        rig.yaw = 0.75f
        rig.pitch = 0.25f
        scene.putForTest(
            SimObject(
                localId = 940L,
                fullId = UUID.randomUUID(),
                parentId = 1L,
                pcode = PCode.PRIM,
                attachmentPoint = AttachmentPoint.HUD_CENTER,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.05f, 0.8f, 0.8f),
                clickAction = ClickAction.IGNORE,
            ),
        )
        assertTrue(
            "virtualNodes must omit ClickAction.IGNORE HUD prim",
            passCoordinator.virtualNodes(listOf(940L), { HudLayoutTransform() }, 1000, 1000).isEmpty(),
        )
        assertFalse(
            "activateVirtualPrim must return false for ClickAction.IGNORE",
            passCoordinator.activateVirtualPrim(listOf(940L), { HudLayoutTransform() }, 940L, 500f, 500f, 1000, 1000),
        )

        controller.dispatchDown(stubView, pointerId = 0, x = 500f, y = 500f, eventTimeMs = 2_000L)
        controller.dispatchMove(stubView, viewHeight = 1000) { if (it == 0) 530f to 520f else null }
        controller.dispatchMove(stubView, viewHeight = 1000) { if (it == 0) 650f to 580f else null }
        controller.dispatchUp(stubView, pointerId = 0, x = 650f, y = 580f, eventTimeMs = 2_050L, invokePerformClick = {})

        assertNotEquals("Camera yaw must orbit when dragging across ClickAction.IGNORE HUD prim", 0.75f, rig.yaw)
        assertTrue(touches.isEmpty())
        assertTrue(haptics.isEmpty())
    }

    @Test
    fun `SharedViewportPickCoordinator blocks world pick on DISABLED SIT ZOOM HUD prims and passes through IGNORE`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val avatar = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = Vec3(0f, -3f, 0f),
        )
        val worldBox = SimObject(
            localId = 951L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 5f, 0f),
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(),
        )
        scene.putForTest(avatar)
        scene.putForTest(worldBox)

        val touches = ArrayList<RecordedTouch>()
        val haptics = ArrayList<WorldHapticCue>()
        val clickActions = ArrayList<Pair<PickHit, Int>>()
        val passCoordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("tap", id, face, pos, uv, st, n, b)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
            onHudClickActionProvider = { { hit, action -> clickActions += hit to action } },
        )
        val hudControls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, effect -> haptics += effect },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, y, w, h -> passCoordinator.pickAt(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            pickHud = { id, x, y, w, h, targetLocalId -> passCoordinator.pickHud(id, multiHudState.transformFor(id), x, y, w, h, targetLocalId) },
            onTap = { x, y, w, h -> passCoordinator.onTap(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            activateVirtualPrim = { id, cx, cy, w, h ->
                passCoordinator.activateVirtualPrim(multiHudState.visibleHudIds, multiHudState::transformFor, id, cx, cy, w, h)
            },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            onHudClickActionProvider = { { hit, action -> clickActions += hit to action } },
        )

        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val worldHits = ArrayList<PickHit>()
        var emptyTapCount = 0
        var pickTasksEnqueued = 0
        val viewportPicker = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = CameraRig(),
            hudControls = hudControls,
            pickingSupport = support,
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isStereoHeadTrackingPaused = { false },
            lastStereoEyesProvider = { null },
            lastCameraPoseProvider = { CameraPose(Vec3(0f, 0f, 0f), Vec3(0f, 5f, 0f), Vec3(0f, 0f, 1f)) },
            targetProvider = { Vec3(0f, 5f, 0f) },
            fovDegreesProvider = { 60f },
            isDiagnosticPickMode = { false },
            setDiagnosticPickMode = {},
            ownLocalIdProvider = { 1L },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { { hit -> worldHits += hit } },
            onDiagnosticPickProvider = { null },
            pickExecutor = Executor { task ->
                pickTasksEnqueued++
                task.run()
            },
            onEmptyWorldTap = { emptyTapCount++ },
        )

        try {
            hudControls.setHudVisible(950L, true)

            // 1. DISABLED, SIT, and ZOOM HUD prims return false from dispatchHudTap and block WorldPicker.pick & onEmptyWorldTap
            for (action in listOf(ClickAction.DISABLED, ClickAction.SIT, ClickAction.ZOOM)) {
                touches.clear()
                haptics.clear()
                clickActions.clear()
                worldHits.clear()
                emptyTapCount = 0
                pickTasksEnqueued = 0

                scene.putForTest(
                    SimObject(
                        localId = 950L,
                        fullId = UUID.randomUUID(),
                        parentId = 1L,
                        pcode = PCode.PRIM,
                        attachmentPoint = AttachmentPoint.HUD_CENTER,
                        position = Vec3.ZERO,
                        rotation = Quat.IDENTITY,
                        scale = Vec3(0.05f, 0.8f, 0.8f),
                        clickAction = action,
                    ),
                )

                assertEquals(
                    "dispatchHudTap must return false for $action",
                    false,
                    hudControls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false),
                )
                assertFalse(
                    "dispatchViewportTap must return false for $action",
                    viewportPicker.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() },
                )
                assertEquals("Zero WorldPicker tasks may enqueue for $action", 0, pickTasksEnqueued)
                assertTrue("Zero world hits may fire for $action", worldHits.isEmpty())
                assertEquals("Zero onEmptyWorldTap callbacks may fire for $action", 0, emptyTapCount)
                assertTrue("Zero touch packets may emit for $action", touches.isEmpty())
                assertTrue("Zero onHudClickAction callbacks may fire for $action", clickActions.isEmpty())
                assertTrue("Zero haptics may fire for $action", haptics.isEmpty())
            }

            // 2. ClickAction.IGNORE HUD prim passes through to 3D world picking
            worldHits.clear()
            emptyTapCount = 0
            pickTasksEnqueued = 0
            scene.putForTest(
                SimObject(
                    localId = 950L,
                    fullId = UUID.randomUUID(),
                    parentId = 1L,
                    pcode = PCode.PRIM,
                    attachmentPoint = AttachmentPoint.HUD_CENTER,
                    position = Vec3.ZERO,
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.05f, 0.8f, 0.8f),
                    clickAction = ClickAction.IGNORE,
                ),
            )
            assertNull(
                "dispatchHudTap must return null for ClickAction.IGNORE so world picking runs",
                hudControls.dispatchHudTap(null, 500f, 500f, 1000, 1000, isDiagnosticPick = false),
            )
            assertTrue(viewportPicker.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(1, pickTasksEnqueued)
            assertEquals(listOf(951L), worldHits.map { it.obj.localId })
            assertEquals(0, emptyTapCount)
            assertTrue(touches.isEmpty())
            assertTrue(haptics.isEmpty())
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun `cpuFacesFor projects planar UVs for render upload while pickHud and activateVirtualPrim keep raw ST and planar UV`() {
        val scene = SceneStore()
        val planarAppearance = FaceAppearance(
            textureId = UUID.randomUUID(),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 0.5f,
            repeatV = 0.5f,
            glow = 0f,
            offsetU = 0.1f,
            offsetV = -0.05f,
            rotation = 0f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val defaultAppearance = planarAppearance.copy(texGen = FaceAppearance.TEX_GEN_DEFAULT)

        val scale = Vec3(0.05f, 0.8f, 0.2f)
        val planarRoot = SimObject(
            localId = 950L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = scale,
            params = PrimParams(),
            textures = TextureEntry(default = planarAppearance, faces = emptyMap()),
        )
        val defaultRoot = planarRoot.copy(
            localId = 951L,
            fullId = UUID.randomUUID(),
            textures = TextureEntry(default = defaultAppearance, faces = emptyMap()),
        )
        scene.putForTest(planarRoot)
        scene.putForTest(defaultRoot)

        val touches = ArrayList<RecordedTouch>()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { localId, faceIndex, position, uv, st, normal, binormal ->
                touches += RecordedTouch("tap", localId, faceIndex, position, uv, st, normal, binormal)
            },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val rawFaces = PrimVolume.build(planarRoot.params).faces
        val expectedPlanarFaces = PlanarUvProjector.applyIfNeeded(rawFaces, scale, planarRoot.textures)
        val actualPlanarFaces = coordinator.cpuFacesFor(planarRoot)!!
        val actualDefaultFaces = coordinator.cpuFacesFor(defaultRoot)!!

        assertEquals(expectedPlanarFaces.size, actualPlanarFaces.size)
        for (i in expectedPlanarFaces.indices) {
            assertEquals(expectedPlanarFaces[i].uvs.size, actualPlanarFaces[i].uvs.size)
            for (j in expectedPlanarFaces[i].uvs.indices) {
                assertEquals(expectedPlanarFaces[i].uvs[j], actualPlanarFaces[i].uvs[j], 1e-5f)
            }
        }
        assertEquals(rawFaces.size, actualDefaultFaces.size)
        for (i in rawFaces.indices) {
            for (j in rawFaces[i].uvs.indices) {
                assertEquals(rawFaces[i].uvs[j], actualDefaultFaces[i].uvs[j], 1e-5f)
            }
        }

        val planarPlacements = listOf(HudPrimPlacement(planarRoot, Vec3.ZERO, Quat.IDENTITY))
        val defaultPlacements = listOf(HudPrimPlacement(defaultRoot, Vec3.ZERO, Quat.IDENTITY))
        coordinator.publishSnapshots(listOf(950L, 951L)) { id ->
            when (id) {
                950L -> planarPlacements to HudLayout.extents(planarPlacements)
                951L -> defaultPlacements to HudLayout.extents(defaultPlacements)
                else -> null
            }
        }

        // Pick an off-center point on the HUD face so planar and default UVs diverge.
        val pickX = 620f
        val pickY = 460f
        val planarHit = coordinator.pickHud(950L, HudLayoutTransform(), pickX, pickY, 1000, 1000)
        val defaultHit = coordinator.pickHud(951L, HudLayoutTransform(), pickX, pickY, 1000, 1000)
        assertNotNull("Expected off-center ray to hit planar HUD prim", planarHit)
        assertNotNull("Expected off-center ray to hit default HUD prim", defaultHit)
        assertEquals(defaultHit!!.pick.faceIndex, planarHit!!.pick.faceIndex)

        // Raw surface ST must match TEX_GEN_DEFAULT regardless of planar mapping or prim scale.
        assertEquals(defaultHit.pick.st.x, planarHit.pick.st.x, 1e-5f)
        assertEquals(defaultHit.pick.st.y, planarHit.pick.st.y, 1e-5f)

        // Planar texture UV must diverge from default UV on a non-uniformly scaled prim and
        // match HudLayout.stCoords applied to the pre-projected planar face's interpolated UV.
        assertNotEquals(defaultHit.pick.uv.x, planarHit.pick.uv.x, 1e-3f)
        assertNotEquals(defaultHit.pick.uv.y, planarHit.pick.uv.y, 1e-3f)
        val (rayOrigin, rayDir) = HudLayout.pickRay(
            ndcX = 2f * pickX / 1000f - 1f,
            ndcY = 1f - 2f * pickY / 1000f,
            aspect = 1f,
            extents = HudLayout.extents(planarPlacements)!!,
            userScale = 1f,
            offsetH = 0f,
            offsetV = 0f,
        )
        val projectedRefHit = HudLayout.pick(
            rayOrigin,
            rayDir,
            listOf(
                HudPickPrim(
                    localId = 950L,
                    placement = planarPlacements.single(),
                    scale = scale,
                    faces = expectedPlanarFaces,
                    appearances = coordinator.appearancesFor(defaultRoot, expectedPlanarFaces),
                ),
            ),
        )!!
        assertEquals(projectedRefHit.uv.x, planarHit.pick.uv.x, 1e-5f)
        assertEquals(projectedRefHit.uv.y, planarHit.pick.uv.y, 1e-5f)

        // activateVirtualPrim must dispatch the exact same raw ST and planar-projected UV.
        val activated = coordinator.activateVirtualPrim(
            visibleIds = listOf(950L),
            transformFor = { HudLayoutTransform() },
            localId = 950L,
            centerX = pickX,
            centerY = pickY,
            viewWidth = 1000,
            viewHeight = 1000,
        )
        assertTrue(activated)
        assertEquals(1, touches.size)
        assertEquals(defaultHit.pick.st.x, touches[0].st.x, 1e-5f)
        assertEquals(defaultHit.pick.st.y, touches[0].st.y, 1e-5f)
        assertEquals(planarHit.pick.st.x, touches[0].st.x, 1e-5f)
        assertEquals(planarHit.pick.st.y, touches[0].st.y, 1e-5f)
        assertEquals(planarHit.pick.uv.x, touches[0].uv.x, 1e-5f)
        assertEquals(planarHit.pick.uv.y, touches[0].uv.y, 1e-5f)
    }

    @Test
    fun `mouselook hides HUDs by default, cancels grabs and edit mode on forced sit mouselook without mutating MultiHudState, and honors opt-in toggle and RLVa precedence`() {
        val scene = SceneStore()
        val hudAlphaUuid = UUID.randomUUID()
        val hudBetaUuid = UUID.randomUUID()
        val hudAlpha = SimObject(
            localId = 960L,
            fullId = hudAlphaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_LEFT,
            clickAction = ClickAction.TOUCH,
        )
        val hudBeta = SimObject(
            localId = 961L,
            fullId = hudBetaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
            clickAction = ClickAction.TOUCH,
        )
        scene.putForTest(hudAlpha)
        scene.putForTest(hudBeta)

        val multiHudState = MultiHudState().apply {
            restore(
                displayedHudId = 961L,
                scaleFactor = 1.25f,
                offsetX = 0.15f,
                offsetY = -0.1f,
                visibleIds = listOf(960L, 961L),
                knownWornIds = listOf(960L, 961L),
            )
        }
        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        val controller = UUID.randomUUID()
        val cameraRig = CameraRig()
        var showHudsInMouselook = false

        var invalidations = 0
        val touches = mutableListOf<String>()
        var tapCalls = 0
        var hudStateMutations = 0

        val hitAlpha = HudPickHit(
            hudRootId = 960L,
            point = AttachmentPoint.of(AttachmentPoint.HUD_TOP_LEFT)!!,
            pick = HudPick(960L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 1f, Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f)),
            position = Vec3(0f, 0.1f, 0.1f),
        )
        val hitBeta = HudPickHit(
            hudRootId = 961L,
            point = AttachmentPoint.of(AttachmentPoint.HUD_TOP_RIGHT)!!,
            pick = HudPick(961L, 0, Vec3.ZERO, Vec3(0.5f, 0.5f, 0f), Vec3(0.5f, 0.5f, 0f), 1f, Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f)),
            position = Vec3(0f, -0.1f, 0.1f),
        )

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, _, _, _ -> if (x < 500f) hitAlpha else hitBeta },
            pickHud = { id, _, _, _, _, _ -> if (id == 960L) hitAlpha else hitBeta },
            onTap = { _, _, _, _ ->
                tapCalls++
                HudTapOutcome.HANDLED
            },
            activateVirtualPrim = { _, _, _, _, _ -> true },
            beginTouchObject = { id, _, _, _, _, _, _ ->
                touches += "begin:$id"
                true
            },
            updateTouchObject = { id, _, _, _, _, _, _ -> touches += "update:$id" },
            endTouchObject = { id, _, _, _, _, _, _ -> touches += "end:$id" },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            canShowHudProvider = {
                SharedHudControlCoordinator.canShowHuds(
                    rlvaCanShowHud = rlva.canShowHud(),
                    cameraMode = cameraRig.mode,
                    showHudsInMouselook = showHudsInMouselook,
                )
            },
            canTouchHudProvider = rlva::canTouchHud,
            onHudStateMutated = { hudStateMutations++ },
        )

        // Baseline in ORBIT: both HUDs visible and interactive; start a grab on hudBeta
        assertEquals(CameraMode.ORBIT, cameraRig.mode)
        assertTrue(controls.canShowHud())
        assertEquals(listOf(960L, 961L), controls.effectiveVisibleHudIds)
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 800f, 500f))
        assertNotNull(controls.activeHudGrab)
        controls.hudEditLayoutMode = true

        val durableBeforeMouselook = multiHudState.durableStateRevision
        val mutationsBeforeMouselook = hudStateMutations
        val transformBeforeMouselook = multiHudState.transformFor(961L)

        // Forced mouselook via CameraRig.applySitCamera cancels active grab, exits edit mode,
        // invalidates virtual nodes, and hides HUDs without mutating MultiHudState.
        cameraRig.applySitCamera(
            eyeOffset = Vec3.ZERO,
            atOffset = Vec3.ZERO,
            forceMouselook = true,
            targetId = UUID.randomUUID(),
        )
        assertEquals(CameraMode.MOUSELOOK, cameraRig.mode)
        val invBeforeSync = invalidations
        assertTrue(controls.syncHudVisibilityIfChanged())
        assertFalse(controls.canShowHud())
        assertTrue(controls.effectiveVisibleHudIds.isEmpty())
        assertEquals(listOf(960L, 961L), controls.visibleHudIds)
        assertNull(controls.activeHudGrab)
        assertTrue(touches.contains("end:961"))
        assertFalse(controls.hudEditLayoutMode)
        assertFalse(controls.isHudEditActive())
        assertTrue(invalidations > invBeforeSync)

        // While hidden in mouselook, touch grabs, picks, and taps do not intercept viewport input.
        assertFalse(controls.hitsVisibleHud(800f, 500f, 1000, 1000))
        assertNull(controls.pickVisibleHudAt(800f, 500f, 1000, 1000))
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 800f, 500f))
        assertNull(controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(0, tapCalls)
        assertEquals(durableBeforeMouselook, multiHudState.durableStateRevision)
        assertEquals(mutationsBeforeMouselook, hudStateMutations)

        // Opt-in toggle re-enables HUDs in mouselook.
        showHudsInMouselook = true
        val invBeforeOptIn = invalidations
        val _ = controls.syncHudVisibilityRestrictions()
        assertTrue(invalidations > invBeforeOptIn)
        assertTrue(controls.canShowHud())
        assertEquals(listOf(960L, 961L), controls.effectiveVisibleHudIds)
        assertTrue(controls.hitsVisibleHud(800f, 500f, 1000, 1000))
        assertEquals(true, controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))
        assertEquals(1, tapCalls)

        // RLVa @showhud=n always overrides showHudsInMouselook = true.
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=n")
        assertFalse(controls.canShowHud())
        assertTrue(controls.effectiveVisibleHudIds.isEmpty())
        assertFalse(controls.hitsVisibleHud(800f, 500f, 1000, 1000))
        assertNull(controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))

        // Lifting @showhud=y and activating @touchhud=n blocks touches even with showHudsInMouselook = true.
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=y")
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=n")
        assertTrue(controls.canShowHud())
        assertFalse(controls.hitsVisibleHud(800f, 500f, 1000, 1000))
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, 800f, 500f))
        assertEquals(false, controls.dispatchHudTap(null, 800f, 500f, 1000, 1000, isDiagnosticPick = false))

        // Exiting mouselook with showHudsInMouselook = false restores the exact HUD set and transforms.
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=y")
        showHudsInMouselook = false
        assertFalse(controls.canShowHud())
        cameraRig.clearSitCamera()
        assertEquals(CameraMode.ORBIT, cameraRig.mode)
        val _ = controls.syncHudVisibilityIfChanged()
        assertTrue(controls.canShowHud())
        assertEquals(listOf(960L, 961L), controls.effectiveVisibleHudIds)
        assertEquals(transformBeforeMouselook, multiHudState.transformFor(961L))
        assertEquals(durableBeforeMouselook, multiHudState.durableStateRevision)
        assertEquals(mutationsBeforeMouselook, hudStateMutations)
    }

    @Test
    fun `SharedHudPassCoordinator enforces unified mouselook gate across pickAt, onTap, virtualNodes, and projectedHoverLabels`() {
        val scene = SceneStore()
        val hudUuid = UUID.randomUUID()
        val hudObj = SimObject(
            localId = 970L,
            fullId = hudUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            scale = Vec3(0.1f, 0.4f, 0.4f),
            text = "Combat Status",
            textColor = 0xFFFFFFFF.toInt(),
            clickAction = ClickAction.TOUCH,
        )
        scene.putForTest(hudObj)

        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        var cameraMode = CameraMode.ORBIT
        var showHudsInMouselook = false
        var touchCount = 0

        val pass = SharedHudPassCoordinator(
            scene = scene,
            knownName = { "Combat HUD" },
            touchObject = { _, _, _, _, _, _, _ -> touchCount++ },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 1f },
            geometrySignature = { 1 },
            canShowHudProvider = {
                SharedHudControlCoordinator.canShowHuds(
                    rlvaCanShowHud = rlva.canShowHud(),
                    cameraMode = cameraMode,
                    showHudsInMouselook = showHudsInMouselook,
                )
            },
            canTouchHudProvider = rlva::canTouchHud,
        )

        // In ORBIT: picking, tapping, virtualNodes, and hover labels are active
        assertNotNull(pass.pickAt(listOf(970L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(HudTapOutcome.HANDLED, pass.onTap(listOf(970L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(1, touchCount)
        assertTrue(pass.virtualNodes(listOf(970L), { HudLayoutTransform() }, 1000, 1000).isNotEmpty())
        assertTrue(pass.projectedHoverLabels(listOf(970L), { HudLayoutTransform() }, 1000, 1000).isNotEmpty())

        // In MOUSELOOK with default preference (false): all pass queries return empty / MISS / null
        cameraMode = CameraMode.MOUSELOOK
        assertNull(pass.pickAt(listOf(970L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(HudTapOutcome.MISS, pass.onTap(listOf(970L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(1, touchCount)
        assertTrue(pass.virtualNodes(listOf(970L), { HudLayoutTransform() }, 1000, 1000).isEmpty())
        assertTrue(pass.projectedHoverLabels(listOf(970L), { HudLayoutTransform() }, 1000, 1000).isEmpty())

        // Enabling showHudsInMouselook restores pass queries in MOUSELOOK
        showHudsInMouselook = true
        assertNotNull(pass.pickAt(listOf(970L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(HudTapOutcome.HANDLED, pass.onTap(listOf(970L), { HudLayoutTransform() }, 500f, 500f, 1000, 1000))
        assertEquals(2, touchCount)
        assertTrue(pass.virtualNodes(listOf(970L), { HudLayoutTransform() }, 1000, 1000).isNotEmpty())
        assertTrue(pass.projectedHoverLabels(listOf(970L), { HudLayoutTransform() }, 1000, 1000).isNotEmpty())
    }

    @Test
    fun `targeted HUD drag repick bypasses closer sibling prim and emits LSL invalid sentinels off-prim`() {
        val scene = SceneStore()
        val avatar = SimObject(localId = 1L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
        val trackId = 960L
        val knobId = 961L
        val trackPrim = SimObject(
            localId = trackId,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.4f, 0.4f),
        )
        // Knob starts offset to one side so the initial press at center hits trackPrim.
        val knobInitial = SimObject(
            localId = knobId,
            fullId = UUID.randomUUID(),
            parentId = trackId,
            pcode = PCode.PRIM,
            position = Vec3(-0.08f, -0.18f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.12f, 0.12f),
        )
        scene.putForTest(avatar)
        scene.putForTest(trackPrim)
        scene.putForTest(knobInitial)

        val passCoordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val multiHudState = MultiHudState()
        multiHudState.setVisible(trackId, true)
        val touches = ArrayList<RecordedTouch>()
        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, y, w, h -> passCoordinator.pickAt(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            pickHud = { id, x, y, w, h, targetLocalId ->
                passCoordinator.pickHud(id, multiHudState.transformFor(id), x, y, w, h, targetLocalId)
            },
            onTap = { x, y, w, h -> passCoordinator.onTap(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("update", id, face, pos, uv, st, n, b)
            },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
            },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
        )

        // 1. Initial press at viewport center hits the track prim.
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        assertEquals(trackId, touches.last().localId)
        val initialTouch = touches.last()
        assertTrue("Expected valid initial faceIndex", initialTouch.faceIndex >= 0)

        // 2. Script moves the closer child knob directly under the next drag point (x=540, y=500).
        scene.putForTest(knobInitial.copy(position = Vec3(-0.08f, 0f, 0f), scale = Vec3(0.05f, 0.5f, 0.5f)))
        // Verify untargeted pickAt / pickHud hits the closer sibling knob (preserving tap picking).
        val untargetedHit = passCoordinator.pickHud(trackId, HudLayoutTransform(), 540f, 500f, 1000, 1000)
        assertNotNull(untargetedHit)
        assertEquals(knobId, untargetedHit!!.pick.localId)
        val targetedHit = passCoordinator.pickHud(trackId, HudLayoutTransform(), 540f, 500f, 1000, 1000, targetLocalId = trackId)
        assertNotNull(targetedHit)
        assertEquals(trackId, targetedHit!!.pick.localId)

        // 3. Drag move bypasses the occluding sibling knob and delivers updated UV/ST on the grabbed track.
        controls.onHudGrabMove(1000, 1000, 540f, 500f)
        val occludedMoveTouch = touches.last()
        assertEquals("update", occludedMoveTouch.phase)
        assertEquals(trackId, occludedMoveTouch.localId)
        assertEquals(targetedHit.pick.faceIndex, occludedMoveTouch.faceIndex)
        assertEquals(targetedHit.pick.uv, occludedMoveTouch.uv)
        assertEquals(targetedHit.pick.st, occludedMoveTouch.st)
        assertEquals(targetedHit.pick.normal, occludedMoveTouch.normal)
        assertEquals(targetedHit.pick.binormal, occludedMoveTouch.binormal)
        assertNotEquals(initialTouch.st.x, occludedMoveTouch.st.x, 1e-3f)

        // 4. Dragging off the track emits TOUCH_INVALID_FACE / TOUCH_INVALID_TEXCOORD with live touchPosition.
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
        controls.onHudGrabMove(1000, 1000, 20f, 20f)
        val expectedOffMovePos = HudLayout.touchPosition(hudCenterPoint, 20f, 20f, 1000f, 1000f)
        val offMoveTouch = touches.last()
        assertEquals("update", offMoveTouch.phase)
        assertEquals(trackId, offMoveTouch.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, offMoveTouch.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, offMoveTouch.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, offMoveTouch.st)
        assertEquals(Vec3.ZERO, offMoveTouch.normal)
        assertEquals(Vec3.ZERO, offMoveTouch.binormal)
        assertEquals(expectedOffMovePos, offMoveTouch.position)

        // 5. Releasing off the track also emits LSL invalid sentinels with live touchPosition.
        controls.onHudGrabUp(1000, 1000, 10f, 10f)
        assertNull(controls.activeHudGrab)
        val expectedOffUpPos = HudLayout.touchPosition(hudCenterPoint, 10f, 10f, 1000f, 1000f)
        val offUpTouch = touches.last()
        assertEquals("end", offUpTouch.phase)
        assertEquals(trackId, offUpTouch.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, offUpTouch.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, offUpTouch.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, offUpTouch.st)
        assertEquals(Vec3.ZERO, offUpTouch.normal)
        assertEquals(Vec3.ZERO, offUpTouch.binormal)
        assertEquals(expectedOffUpPos, offUpTouch.position)

        // 6. Cancelling after an off-prim move emits the stored off-prim sentinel state rather than stale coords.
        scene.putForTest(knobInitial)
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, 500f, 500f))
        controls.onHudGrabMove(1000, 1000, 15f, 25f)
        val expectedOffCancelPos = HudLayout.touchPosition(hudCenterPoint, 15f, 25f, 1000f, 1000f)
        controls.cancelActiveHudGrab()
        assertNull(controls.activeHudGrab)
        val offCancelTouch = touches.last()
        assertEquals("end", offCancelTouch.phase)
        assertEquals(trackId, offCancelTouch.localId)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_FACE, offCancelTouch.faceIndex)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, offCancelTouch.uv)
        assertEquals(SharedHudControlCoordinator.TOUCH_INVALID_TEXCOORD, offCancelTouch.st)
        assertEquals(Vec3.ZERO, offCancelTouch.normal)
        assertEquals(Vec3.ZERO, offCancelTouch.binormal)
        assertEquals(expectedOffCancelPos, offCancelTouch.position)
    }

    @Test
    fun `commitHudLoupeTap forwards non-null view to WorldHostBridge performHaptic with HUD_TAP and handles null view or disabled haptics safely`() {
        val scene = SceneStore()
        val hudId = 910L
        val hudRoot = SimObject(
            localId = hudId,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.4f, 0.4f),
        )
        scene.putForTest(hudRoot)

        val passCoordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2.0f },
            geometrySignature = { it.params.hashCode() },
        )

        val multiHudState = MultiHudState()
        multiHudState.setVisible(hudId, true)
        val touches = ArrayList<RecordedTouch>()
        var hapticsEnabled = true
        val recordedHaptics = ArrayList<Triple<View?, WorldHapticCue, Boolean>>()
        val stubView = object : View(null) {}

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { view, cue -> WorldHostBridge.performHaptic(view, cue, hapticsEnabled) },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, y, w, h -> passCoordinator.pickAt(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            pickHud = { id, x, y, w, h, targetLocalId ->
                passCoordinator.pickHud(id, multiHudState.transformFor(id), x, y, w, h, targetLocalId)
            },
            onTap = { x, y, w, h -> passCoordinator.onTap(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("begin", id, face, pos, uv, st, n, b)
                true
            },
            updateTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("update", id, face, pos, uv, st, n, b)
            },
            endTouchObject = { id, face, pos, uv, st, n, b ->
                touches += RecordedTouch("end", id, face, pos, uv, st, n, b)
            },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
        )

        WorldHostBridge.install(
            performHaptic = { view, cue, enabled -> recordedHaptics += Triple(view, cue, enabled) },
            localeFormatter = DefaultWorldLocaleFormatter,
            renderBackendPrefsFactory = { null },
            stringProvider = WorldStringResourceProvider { key -> 0x7F990000 + key.ordinal },
        )
        try {
            // 1. Non-null view + haptics enabled -> delivers HUD_TAP with the exact attached view
            val hit = controls.commitHudLoupeTap(stubView, 1000, 1000, 500f, 500f)
            assertNotNull("Expected precision loupe tap at center to hit HUD", hit)
            assertEquals(hudId, hit!!.pick.localId)
            assertEquals(listOf("begin", "end"), touches.map { it.phase })
            assertEquals(1, recordedHaptics.size)
            assertSame(stubView, recordedHaptics[0].first)
            assertEquals(WorldHapticCue.HUD_TAP, recordedHaptics[0].second)
            assertTrue(recordedHaptics[0].third)

            // 2. Null view (e.g. before attach / after detach) -> completes safely without throwing
            touches.clear()
            recordedHaptics.clear()
            val nullViewHit = controls.commitHudLoupeTap(null, 1000, 1000, 500f, 500f)
            assertNotNull("Expected loupe tap with null view to still resolve HUD hit", nullViewHit)
            assertEquals(listOf("begin", "end"), touches.map { it.phase })
            assertEquals(1, recordedHaptics.size)
            assertNull(recordedHaptics[0].first)
            assertEquals(WorldHapticCue.HUD_TAP, recordedHaptics[0].second)
            assertTrue(recordedHaptics[0].third)

            // 3. Haptics disabled -> completes safely and forwards enabled=false
            hapticsEnabled = false
            touches.clear()
            recordedHaptics.clear()
            val disabledHit = controls.commitHudLoupeTap(stubView, 1000, 1000, 500f, 500f)
            assertNotNull("Expected loupe tap with haptics disabled to still resolve HUD hit", disabledHit)
            assertEquals(listOf("begin", "end"), touches.map { it.phase })
            assertEquals(1, recordedHaptics.size)
            assertSame(stubView, recordedHaptics[0].first)
            assertEquals(WorldHapticCue.HUD_TAP, recordedHaptics[0].second)
            assertFalse(recordedHaptics[0].third)
        } finally {
            WorldHostBridge.install(
                performHaptic = { _, _, _ -> },
                localeFormatter = DefaultWorldLocaleFormatter,
                renderBackendPrefsFactory = { null },
                stringProvider = WorldStringResourceProvider { key -> 0x7F990000 + key.ordinal },
            )
        }
    }

    private fun SharedHudControlCoordinator.focusForEditForTest(id: Long) {
        multiHudState.focusForEdit(id)
    }

    @Test
    fun `fingerprint updates when angularVelocity starts changes or stops`() {
        val scene = SceneStore()
        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 1f },
            geometrySignature = { 1 },
        )
        val staticRoot = SimObject(
            localId = 9001L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            scale = Vec3(0.05f, 0.2f, 0.2f),
        )
        val spinningRoot = staticRoot.copy(angularVelocity = Vec3(1f, 0f, 0f))
        val fasterRoot = staticRoot.copy(angularVelocity = Vec3(2f, 0f, 0f))

        val fpStatic = coordinator.fingerprint(staticRoot, listOf(staticRoot))
        val fpSpinning = coordinator.fingerprint(spinningRoot, listOf(spinningRoot))
        val fpFaster = coordinator.fingerprint(fasterRoot, listOf(fasterRoot))
        val fpStopped = coordinator.fingerprint(staticRoot, listOf(staticRoot))

        assertNotEquals(fpStatic, fpSpinning)
        assertNotEquals(fpSpinning, fpFaster)
        assertEquals(fpStatic, fpStopped)
    }

    @Test
    fun `snapshotFor and pickHud evaluate live interpolatedRelativeTransform while keeping static extents`() {
        var nowNs = 1_000_000_000L
        val scene = SceneStore(clockNanos = { nowNs })
        val hudRoot = SimObject(
            localId = 9010L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.1f, 0.1f),
            angularVelocity = Vec3((kotlin.math.PI / 2.0).toFloat(), 0f, 0f), // 90 deg/s around screen-depth X
            motionTimestampNanos = nowNs,
        )
        // Child button at +Y = 0.30 (left of center in SL HUD coords where +Y is left, +Z is up).
        val childButton = SimObject(
            localId = 9011L,
            fullId = UUID.randomUUID(),
            parentId = 9010L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0.30f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.12f, 0.12f),
        )
        scene.putForTest(hudRoot)
        scene.putForTest(childButton)

        val coordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = { null },
            touchObject = { _, _, _, _, _, _, _ -> },
            requestMesh = {},
            peekMesh = { _, _ -> null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 1f },
            geometrySignature = { 1 },
        )

        // Publish rest snapshot (mimicking HudRenderer / GlesHudPass)
        val restPlacements = listOf(hudRoot, childButton).mapNotNull { o ->
            scene.relativeTransform(o, hudRoot)?.let { (p, r) -> HudPrimPlacement(o, p, r) }
        }
        val restExtents = HudLayout.extents(restPlacements)!!
        coordinator.publishSnapshots(listOf(9010L)) { restPlacements to restExtents }

        val snap0 = coordinator.snapshotFor(9010L)!!
        assertEquals(restExtents, snap0.extents)
        val childAt0 = snap0.placements.first { it.obj.localId == 9011L }
        assertEquals(0.30f, childAt0.position.y, 1e-4f)
        assertEquals(0f, childAt0.position.z, 1e-4f)

        // Advance 1.0s (past 0.5s dead-reckoning cap): +90 deg around +X rotates (0, 0.30, 0) -> (0, 0, 0.30).
        nowNs += 1_000_000_000L
        val snap1 = coordinator.snapshotFor(9010L)!!
        assertEquals("Rest extents must not jitter when HUD prims spin", restExtents, snap1.extents)
        val childAt1 = snap1.placements.first { it.obj.localId == 9011L }
        assertEquals(0f, childAt1.position.y, 1e-3f)
        assertEquals(0.30f, childAt1.position.z, 1e-3f)

        // Picking at the live rotated position (+Z = +0.30, Y = 0) must hit childButton (9011L).
        // In a 1000x1000 viewport, HUD_CENTER maps Y=0 to x=500 and Z=+0.30 to y=500 - 300 = 200.
        val hitAtLivePos = coordinator.pickHud(
            hudRootId = 9010L,
            transform = HudLayoutTransform(),
            x = 500f,
            y = 200f,
            viewWidth = 1000,
            viewHeight = 1000,
        )
        assertNotNull("Expected pick at live rotated child position to hit", hitAtLivePos)
        assertEquals(9011L, hitAtLivePos!!.pick.localId)

        // The old rest position (Y=+0.30 -> x=200, Z=0 -> y=500) must no longer hit childButton.
        val hitAtOldPos = coordinator.pickHud(
            hudRootId = 9010L,
            transform = HudLayoutTransform(),
            x = 200f,
            y = 500f,
            viewWidth = 1000,
            viewHeight = 1000,
        )
        assertNull("Expected old rest position to miss after 90-degree spin", hitAtOldPos)
    }

    @Test
    fun `hudAngularKinematicsStepper steps spinning member matrices per frame without rebuilding geometry`() {
        val baseNs = 3_000_000_000L
        val scene = SceneStore(clockNanos = { baseNs })
        val root = SimObject(
            localId = 9020L,
            fullId = UUID.randomUUID(),
            parentId = 1L,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.1f, 0.2f, 0.2f),
            angularVelocity = Vec3((kotlin.math.PI / 2.0).toFloat(), 0f, 0f),
            motionTimestampNanos = baseNs,
        )
        scene.putForTest(root)

        val appliedMatrices = ArrayList<FloatArray>()
        val transformScratch = FloatArray(7)
        val matrixScratch = FloatArray(16)
        val members = mapOf(9020L to "entity-9020")

        val updated0 = HudAngularKinematicsStepper.step(
            spinningMemberIds = listOf(9020L),
            members = members,
            rootObj = root,
            scene = scene,
            nowNanos = baseNs,
            transformScratch = transformScratch,
            matrixScratch = matrixScratch,
            applyTransform = { _, m ->
                appliedMatrices += m.copyOf()
                true
            },
        )
        val updated1 = HudAngularKinematicsStepper.step(
            spinningMemberIds = listOf(9020L),
            members = members,
            rootObj = root,
            scene = scene,
            nowNanos = baseNs + 1_000_000_000L,
            transformScratch = transformScratch,
            matrixScratch = matrixScratch,
            applyTransform = { _, m ->
                appliedMatrices += m.copyOf()
                true
            },
        )

        assertEquals(1, updated0)
        assertEquals(1, updated1)
        assertEquals(2, appliedMatrices.size)
        // Column 1 (Y axis scaled by 0.2): at t0 -> (0, 0.2, 0), at t1 (+90 deg around X) -> (0, 0, 0.2)
        assertEquals(0.2f, appliedMatrices[0][5], 1e-4f)
        assertEquals(0f, appliedMatrices[0][6], 1e-4f)
        assertEquals(0f, appliedMatrices[1][5], 1e-3f)
        assertEquals(0.2f, appliedMatrices[1][6], 1e-3f)
    }

    @Test
    fun `HUD coordinators allow whitelisted child prim while root and sibling remain blocked under touchhud`() {
        val scene = SceneStore()
        val hudRootUuid = UUID.randomUUID()
        val allowedChildUuid = UUID.randomUUID()
        val blockedChildUuid = UUID.randomUUID()
        val meshId = UUID.randomUUID()

        val rootPrim = SimObject(
            localId = 9100L,
            fullId = hudRootUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
            sculpt = SculptInfo(meshId, 5),
            clickAction = ClickAction.TOUCH,
        )
        val allowedChild = SimObject(
            localId = 9101L,
            fullId = allowedChildUuid,
            parentId = 9100L,
            pcode = PCode.PRIM,
            position = Vec3(0.05f, -0.3f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
            sculpt = SculptInfo(meshId, 5),
            clickAction = ClickAction.TOUCH,
        )
        val blockedChild = SimObject(
            localId = 9102L,
            fullId = blockedChildUuid,
            parentId = 9100L,
            pcode = PCode.PRIM,
            position = Vec3(0.05f, 0.3f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.05f, 0.2f, 0.2f),
            sculpt = SculptInfo(meshId, 5),
            clickAction = ClickAction.TOUCH,
        )
        scene.putForTest(rootPrim)
        scene.putForTest(allowedChild)
        scene.putForTest(blockedChild)

        val decodedQuad = LlMesh.Decoded(lod = "high_lod", faces = listOf(quadMeshFace(0)), hasSkin = false, skin = null)
        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        val controller = UUID.randomUUID()
        val passTouches = mutableListOf<Long>()
        val controlTouches = mutableListOf<String>()

        val passCoordinator = SharedHudPassCoordinator(
            scene = scene,
            knownName = {
                when (it) {
                    hudRootUuid -> "Locked HUD"
                    allowedChildUuid -> "Allowed Button"
                    blockedChildUuid -> "Blocked Button"
                    else -> null
                }
            },
            touchObject = { localId, _, _, _, _, _, _ -> passTouches += localId },
            requestMesh = {},
            peekMesh = { id, _ -> if (id == meshId) decodedQuad else null },
            hasMeshFailure = { false },
            requestSculpt = { false },
            peekSculpt = { null },
            hasSculptFailure = { false },
            lodFactorProvider = { 2f },
            geometrySignature = { it.params.hashCode() },
            canShowHudProvider = rlva::canShowHud,
            canTouchHudProvider = rlva::canTouchHud,
        )

        val visibleIds = listOf(9100L)
        val baselineNodes = passCoordinator.virtualNodes(visibleIds, { HudLayoutTransform() }, 1000, 1000)
        assertEquals(setOf(9100L, 9101L, 9102L), baselineNodes.map { it.localId }.toSet())
        val rootNode = baselineNodes.first { it.localId == 9100L }
        val allowedNode = baselineNodes.first { it.localId == 9101L }
        val blockedNode = baselineNodes.first { it.localId == 9102L }

        val multiHudState = MultiHudState()
        assertTrue(multiHudState.reconcileWornHuds(listOf(WornHudIdentity(localId = 9100L, fullId = hudRootUuid))))
        var focusedNode: VirtualWorldNode? = null

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { focusedNode },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { x, y, w, h -> passCoordinator.pickAt(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            pickHud = { rootId, x, y, w, h, targetId ->
                passCoordinator.pickHud(rootId, multiHudState.transformFor(rootId), x, y, w, h, targetId)
            },
            onTap = { x, y, w, h -> passCoordinator.onTap(multiHudState.visibleHudIds, multiHudState::transformFor, x, y, w, h) },
            activateVirtualPrim = { localId, cx, cy, w, h ->
                passCoordinator.activateVirtualPrim(multiHudState.visibleHudIds, multiHudState::transformFor, localId, cx, cy, w, h)
            },
            beginTouchObject = { id, _, _, _, _, _, _ ->
                controlTouches += "begin:$id"
                true
            },
            updateTouchObject = { id, _, _, _, _, _, _ -> controlTouches += "update:$id" },
            endTouchObject = { id, _, _, _, _, _, _ -> controlTouches += "end:$id" },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            canShowHudProvider = rlva::canShowHud,
            canTouchHudProvider = rlva::canTouchHud,
        )

        // Lock HUDs globally, but whitelist only the child prim allowedChildUuid.
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=n,touchhud:$allowedChildUuid=add")

        // 1. SharedHudPassCoordinator.virtualNodes projects ONLY the whitelisted child prim.
        val restrictedNodes = passCoordinator.virtualNodes(visibleIds, { HudLayoutTransform() }, 1000, 1000)
        assertEquals(listOf(9101L), restrictedNodes.map { it.localId })

        // 2. SharedHudPassCoordinator.onTap allows the whitelisted child and consumes blocked root/sibling as NO_OP.
        assertEquals(
            HudTapOutcome.HANDLED,
            passCoordinator.onTap(visibleIds, { HudLayoutTransform() }, allowedNode.centerXPx, allowedNode.centerYPx, 1000, 1000),
        )
        assertEquals(
            HudTapOutcome.CONSUMED_NO_OP,
            passCoordinator.onTap(visibleIds, { HudLayoutTransform() }, rootNode.centerXPx, rootNode.centerYPx, 1000, 1000),
        )
        assertEquals(
            HudTapOutcome.CONSUMED_NO_OP,
            passCoordinator.onTap(visibleIds, { HudLayoutTransform() }, blockedNode.centerXPx, blockedNode.centerYPx, 1000, 1000),
        )
        assertEquals(listOf(9101L), passTouches)

        // 3. SharedHudPassCoordinator.activateVirtualPrim allows only the whitelisted child.
        assertTrue(
            passCoordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 9101L, allowedNode.centerXPx, allowedNode.centerYPx, 1000, 1000),
        )
        assertFalse(
            passCoordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 9100L, rootNode.centerXPx, rootNode.centerYPx, 1000, 1000),
        )
        assertFalse(
            passCoordinator.activateVirtualPrim(visibleIds, { HudLayoutTransform() }, 9102L, blockedNode.centerXPx, blockedNode.centerYPx, 1000, 1000),
        )
        assertEquals(listOf(9101L, 9101L), passTouches)

        // 4. SharedHudControlCoordinator: hitsVisibleHud, dispatchHudTap, commitHudLoupeTap, activateFocusedHudPrim.
        assertTrue(controls.hitsVisibleHud(allowedNode.centerXPx, allowedNode.centerYPx, 1000, 1000))
        assertFalse(controls.hitsVisibleHud(rootNode.centerXPx, rootNode.centerYPx, 1000, 1000))
        assertFalse(controls.hitsVisibleHud(blockedNode.centerXPx, blockedNode.centerYPx, 1000, 1000))

        assertEquals(true, controls.dispatchHudTap(null, allowedNode.centerXPx, allowedNode.centerYPx, 1000, 1000, isDiagnosticPick = false))
        assertEquals(false, controls.dispatchHudTap(null, rootNode.centerXPx, rootNode.centerYPx, 1000, 1000, isDiagnosticPick = false))
        assertEquals(false, controls.dispatchHudTap(null, blockedNode.centerXPx, blockedNode.centerYPx, 1000, 1000, isDiagnosticPick = false))
        assertEquals(listOf(9101L, 9101L, 9101L), passTouches)

        assertNotNull(controls.commitHudLoupeTap(null, 1000, 1000, allowedNode.centerXPx, allowedNode.centerYPx))
        assertNull(controls.commitHudLoupeTap(null, 1000, 1000, rootNode.centerXPx, rootNode.centerYPx))
        assertNull(controls.commitHudLoupeTap(null, 1000, 1000, blockedNode.centerXPx, blockedNode.centerYPx))
        assertEquals(listOf("begin:9101", "end:9101"), controlTouches)

        focusedNode = allowedNode
        assertTrue(controls.activateFocusedHudPrim())
        focusedNode = blockedNode
        assertFalse(controls.activateFocusedHudPrim())
        focusedNode = null

        // 5. SharedHudControlCoordinator: onHudGrabDown, onHudGrabMove, and syncRlvaHudRestrictions.
        controlTouches.clear()
        assertFalse(controls.onHudGrabDown(null, 1000, 1000, blockedNode.centerXPx, blockedNode.centerYPx))
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, allowedNode.centerXPx, allowedNode.centerYPx))
        assertNotNull(controls.activeHudGrab)
        controls.onHudGrabMove(1000, 1000, allowedNode.centerXPx + 2f, allowedNode.centerYPx)
        assertNotNull(controls.activeHudGrab)
        assertEquals(listOf("begin:9101", "update:9101"), controlTouches)
        assertFalse(controls.syncRlvaHudRestrictions())
        assertNotNull(controls.activeHudGrab)

        // Revoking the child exception cancels the active grab on sync/move.
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud:$allowedChildUuid=rem")
        assertTrue(controls.syncRlvaHudRestrictions())
        assertNull(controls.activeHudGrab)
        assertEquals(listOf("begin:9101", "update:9101", "end:9101"), controlTouches)

        // Re-granting the child exception allows grab again, but @touchthis on root blocks it.
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud:$allowedChildUuid=add")
        assertTrue(controls.onHudGrabDown(null, 1000, 1000, allowedNode.centerXPx, allowedNode.centerYPx))
        val _ = rlva.processCommand(controller, "Cuffs", "@touchthis:$hudRootUuid=n")
        controls.onHudGrabMove(1000, 1000, allowedNode.centerXPx, allowedNode.centerYPx)
        assertNull(controls.activeHudGrab)
    }

    @Test
    fun `onHudPinch invalidates virtual nodes when scale changes and skips when clamped or without active HUD`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        var invalidations = 0
        var nonImmediateMutations = 0

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
            onHudStateMutated = { immediate ->
                if (!immediate) nonImmediateMutations++
            },
        )

        // 1. Without an active HUD, pinch is a no-op and does not invalidate.
        controls.onHudPinch(1.25f)
        assertEquals(0, invalidations)
        assertEquals(0, nonImmediateMutations)

        // 2. Non-durable active HUD invalidates virtual nodes on scale change without durable persistence.
        controls.setHudVisible(700L, true)
        invalidations = 0
        controls.onHudPinch(1.25f)
        assertEquals(1, invalidations)
        assertEquals(0, nonImmediateMutations)

        // No-op ratio (1f) does not invalidate.
        controls.onHudPinch(1f)
        assertEquals(1, invalidations)

        // Pinching to maxScale invalidates once, then clamped subsequent pinches skip invalidation.
        controls.onHudPinch(10f)
        assertEquals(2, invalidations)
        assertEquals(MultiHudState.DEFAULT_HUD_SCALE_MAX, controls.hudTransformFor(700L).scaleFactor, 1e-4f)
        controls.onHudPinch(1.5f)
        assertEquals(2, invalidations)

        // Pinching down to minScale invalidates once, then clamped subsequent pinches skip invalidation.
        controls.onHudPinch(0.01f)
        assertEquals(3, invalidations)
        assertEquals(MultiHudState.DEFAULT_HUD_SCALE_MIN, controls.hudTransformFor(700L).scaleFactor, 1e-4f)
        controls.onHudPinch(0.5f)
        assertEquals(3, invalidations)

        // 3. Durable active HUD invalidates virtual nodes and still triggers non-immediate persistence.
        val durableUuid = UUID.randomUUID()
        assertTrue(multiHudState.reconcileWornHuds(listOf(WornHudIdentity(localId = 701L, fullId = durableUuid))))
        controls.selectHud(701L)
        invalidations = 0
        nonImmediateMutations = 0
        controls.onHudPinch(1.2f)
        assertEquals(1, invalidations)
        assertEquals(1, nonImmediateMutations)
    }

    @Test
    fun `onHudPan invalidates virtual nodes when offset changes and skips when clamped or without active HUD`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        var invalidations = 0
        var nonImmediateMutations = 0

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = { invalidations++ },
            performHaptic = { _, _ -> },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> null },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
            onHudStateMutated = { immediate ->
                if (!immediate) nonImmediateMutations++
            },
        )

        // 1. Without an active HUD, pan is a no-op and does not invalidate.
        controls.onHudPan(panDx = -50f, panDy = 25f, viewHeight = 1000)
        assertEquals(0, invalidations)
        assertEquals(0, nonImmediateMutations)

        // 2. Non-durable active HUD invalidates virtual nodes on offset change without durable persistence.
        controls.setHudVisible(710L, true)
        invalidations = 0
        controls.onHudPan(panDx = -50f, panDy = 25f, viewHeight = 1000)
        assertEquals(1, invalidations)
        assertEquals(0, nonImmediateMutations)

        // Zero-delta pan does not invalidate.
        controls.onHudPan(panDx = 0f, panDy = 0f, viewHeight = 1000)
        assertEquals(1, invalidations)

        // Panning to +maxOffset invalidates once, then clamped subsequent pans skip invalidation.
        controls.onHudPan(panDx = -10_000f, panDy = -10_000f, viewHeight = 1000)
        assertEquals(2, invalidations)
        assertEquals(MultiHudState.DEFAULT_HUD_OFFSET_MAX, controls.hudTransformFor(710L).offsetX, 1e-4f)
        assertEquals(MultiHudState.DEFAULT_HUD_OFFSET_MAX, controls.hudTransformFor(710L).offsetY, 1e-4f)
        controls.onHudPan(panDx = -500f, panDy = -500f, viewHeight = 1000)
        assertEquals(2, invalidations)

        // Panning to -maxOffset invalidates once, then clamped subsequent pans skip invalidation.
        controls.onHudPan(panDx = 20_000f, panDy = 20_000f, viewHeight = 1000)
        assertEquals(3, invalidations)
        assertEquals(-MultiHudState.DEFAULT_HUD_OFFSET_MAX, controls.hudTransformFor(710L).offsetX, 1e-4f)
        assertEquals(-MultiHudState.DEFAULT_HUD_OFFSET_MAX, controls.hudTransformFor(710L).offsetY, 1e-4f)
        controls.onHudPan(panDx = 500f, panDy = 500f, viewHeight = 1000)
        assertEquals(3, invalidations)

        // 3. Durable active HUD invalidates virtual nodes and still triggers non-immediate persistence.
        val durableUuid = UUID.randomUUID()
        assertTrue(multiHudState.reconcileWornHuds(listOf(WornHudIdentity(localId = 711L, fullId = durableUuid))))
        controls.selectHud(711L)
        invalidations = 0
        nonImmediateMutations = 0
        controls.onHudPan(panDx = -100f, panDy = 50f, viewHeight = 1000)
        assertEquals(1, invalidations)
        assertEquals(1, nonImmediateMutations)
    }

    @Test
    fun `deferred HUD media and routed click actions cancel on drag beyond slop, off-prim release, cancel, RLVa, hide, and edit mode`() {
        val scene = SceneStore()
        val multiHudState = MultiHudState()
        val rlva = app.linkpoint.core.tools.RlvaEngine(enabled = true)
        val controller = UUID.randomUUID()
        val hudCenterPoint = AttachmentPoint.of(AttachmentPoint.HUD_CENTER)!!
        val mediaUuid = UUID.randomUUID()
        val payUuid = UUID.randomUUID()
        val otherUuid = UUID.randomUUID()

        val mediaEntry = MediaEntry(
            homeUrl = "https://example.com/deferred-media",
            currentUrl = "https://example.com/deferred-media",
            firstClickInteract = true,
        )
        val mediaPrim = SimObject(
            localId = 960L,
            fullId = mediaUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            mediaEntries = listOf(mediaEntry),
        )
        val payPrim = SimObject(
            localId = 961L,
            fullId = payUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            clickAction = ClickAction.PAY,
        )
        val otherPrim = SimObject(
            localId = 962L,
            fullId = otherUuid,
            parentId = 1L,
            pcode = PCode.PRIM,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            clickAction = ClickAction.TOUCH,
        )
        scene.putForTest(mediaPrim)
        scene.putForTest(payPrim)
        scene.putForTest(otherPrim)

        fun hitFor(localId: Long): HudPickHit = HudPickHit(
            hudRootId = localId,
            point = hudCenterPoint,
            pick = HudPick(
                localId = localId,
                faceIndex = 0,
                position = Vec3.ZERO,
                uv = Vec3(0.5f, 0.5f, 0f),
                st = Vec3(0.5f, 0.5f, 0f),
                depth = 0.1f,
            ),
            position = Vec3.ZERO,
        )

        var currentPick: HudPickHit? = hitFor(960L)
        val mediaPicks = ArrayList<PickHit>()
        val clickActions = ArrayList<Pair<PickHit, Int>>()
        val recordedHaptics = ArrayList<Pair<View?, WorldHapticCue>>()
        val stubView = object : View(null) {}

        val controls = SharedHudControlCoordinator(
            multiHudState = multiHudState,
            wornHudTracker = SharedWornHudTracker(scene) { null },
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isDiagnosticPickMode = { false },
            surfaceProvider = { null },
            invalidateVirtualNodes = {},
            performHaptic = { view, cue -> recordedHaptics += view to cue },
            focusedHudNodeProvider = { null },
            surfaceSizeProvider = { 1000 to 1000 },
            pickAt = { _, _, _, _ -> currentPick },
            pickHud = { _, _, _, _, _, _ -> currentPick },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> true },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
            sceneObjectProvider = scene::get,
            linksetRootProvider = scene::linksetRoot,
            onHudMediaPickProvider = { { pick -> mediaPicks += pick } },
            onHudClickActionProvider = { { pick, action -> clickActions += pick to action } },
            canShowHudProvider = rlva::canShowHud,
            canTouchHudProvider = rlva::canTouchHud,
            touchSlopPx = 20f,
        )
        controls.setHudVisible(960L, true)
        controls.setHudVisible(961L, true)

        // 1. Release within touch slop on same prim dispatches callback, forwards View to haptics, and promotes HUD to front.
        assertEquals(listOf(960L, 961L), controls.visibleHudIds)
        currentPick = hitFor(960L)
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        assertTrue(mediaPicks.isEmpty())
        assertTrue(recordedHaptics.isEmpty())
        assertEquals("Background HUD must not be promoted until release", listOf(960L, 961L), controls.visibleHudIds)
        controls.onHudGrabMove(1000, 1000, 510f, 510f) // ~14.1px <= 20px slop
        controls.onHudGrabUp(stubView, 1000, 1000, 510f, 510f)
        assertEquals(1, mediaPicks.size)
        assertEquals(1, recordedHaptics.size)
        assertSame(stubView, recordedHaptics[0].first)
        assertEquals(WorldHapticCue.HUD_TAP, recordedHaptics[0].second)
        assertEquals(listOf(961L, 960L), controls.visibleHudIds)

        // 2. Dragging beyond touch slop cancels pending action even if finger returns to start before lift.
        mediaPicks.clear()
        recordedHaptics.clear()
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        controls.onHudGrabMove(1000, 1000, 525f, 500f) // 25px > 20px slop
        controls.onHudGrabMove(1000, 1000, 500f, 500f)
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue("Drag beyond slop must cancel pending media pick", mediaPicks.isEmpty())
        assertTrue("Drag beyond slop must not fire haptics", recordedHaptics.isEmpty())

        // 3. Releasing beyond touch slop without intermediate move also cancels pending routed click action.
        currentPick = hitFor(961L)
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        controls.onHudGrabUp(stubView, 1000, 1000, 530f, 500f)
        assertTrue("Release beyond slop must cancel pending routed click action", clickActions.isEmpty())
        assertTrue(recordedHaptics.isEmpty())

        // 4. Off-prim release (pickAt returns null or different prim) cancels pending action silently.
        currentPick = hitFor(961L)
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        currentPick = null
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())
        assertTrue(recordedHaptics.isEmpty())

        currentPick = hitFor(961L)
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        currentPick = hitFor(962L)
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())
        assertTrue(recordedHaptics.isEmpty())

        // 5. onHudGrabCancel clears pending action without firing callbacks.
        currentPick = hitFor(961L)
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        controls.onHudGrabCancel()
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())
        assertTrue(recordedHaptics.isEmpty())

        // 6. RLVa @touchhud=n mid-hold cancels pending action via syncRlvaHudRestrictions and onHudGrabUp guard.
        currentPick = hitFor(961L)
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=n")
        assertTrue(controls.syncRlvaHudRestrictions())
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())
        assertTrue(recordedHaptics.isEmpty())
        val _ = rlva.processCommand(controller, "Cuffs", "@touchhud=y")

        // Even without explicit syncRlvaHudRestrictions, @showhud=n or @touchhud=n blocks dispatch on pointer up.
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=n")
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())
        assertTrue(recordedHaptics.isEmpty())
        val _ = rlva.processCommand(controller, "Blindfold", "@showhud=y")

        // 7. Hiding the HUD, hiding all HUDs, temporary suppression, entering edit mode, or worn visibility change all cancel pending actions.
        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        controls.setHudVisible(961L, false)
        controls.setHudVisible(961L, true)
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())

        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        controls.hideAllHuds()
        controls.setHudVisible(961L, true)
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())

        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        val snapshot = controls.suppressAllHudsTemporarily()
        controls.restoreTemporaryHudSuppression(snapshot)
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())

        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        controls.startEditingHud(961L)
        controls.hudEditLayoutMode = false
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())

        assertTrue(controls.onHudGrabDown(stubView, 1000, 1000, 500f, 500f))
        val _ = multiHudState.setVisible(961L, false)
        controls.handleWornHudVisibilityChanged()
        controls.setHudVisible(961L, true)
        controls.onHudGrabUp(stubView, 1000, 1000, 500f, 500f)
        assertTrue(clickActions.isEmpty())

        // 8. commitHudLoupeTap still dispatches deferred routed click actions and forwards view for haptics.
        currentPick = hitFor(961L)
        val loupeHit = controls.commitHudLoupeTap(stubView, 1000, 1000, 500f, 500f)
        assertNotNull(loupeHit)
        assertEquals(1, clickActions.size)
        assertEquals(ClickAction.PAY, clickActions[0].second)
        assertEquals(1, recordedHaptics.size)
        assertSame(stubView, recordedHaptics[0].first)
        assertEquals(WorldHapticCue.HUD_TAP, recordedHaptics[0].second)
    }
}
