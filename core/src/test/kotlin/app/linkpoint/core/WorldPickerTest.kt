package app.linkpoint.core

import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.HudLayout
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PlanarUvProjector
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI

class WorldPickerTest {
    private val defaultFace =
        FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )

    private fun sceneOf(vararg objects: SimObject): SceneStore = SceneStore().also { store ->
        for (o in objects) store.putForTest(o)
    }

    @Test
    fun boxFacesResolveExactFaceIndexUvAndTextureSt() {
        val customFaceTex =
            FaceAppearance(
                textureId = UUID(0, 1),
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 2f,
                repeatV = 3f,
                glow = 0f,
                offsetU = 0.25f,
                offsetV = -0.1f,
                rotation = (PI / 4.0).toFloat(),
            )
        val textures =
            TextureEntry(
                default = defaultFace,
                faces = mapOf(2 to customFaceTex),
            )
        val box =
            SimObject(
                localId = 101L,
                fullId = UUID(0xABCD, 101L),
                pcode = PCode.PRIM,
                position = Vec3(10f, 20f, 30f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 4f, 6f),
                params = PrimParams(),
                textures = textures,
            )
        val store = sceneOf(box)

        // Approach from -X toward +X off-center on the -X face.
        val rayFromMinusX = Ray3(origin = Vec3(5f, 20.5f, 30.6f), dir = Vec3(1f, 0f, 0f))
        val sideHit = WorldPicker.pick(rayFromMinusX, store)
        assertNotNull(sideHit)
        assertEquals(101L, sideHit!!.obj.localId)
        assertEquals(9f, sideHit.worldPoint.x, 1e-4f)
        assertEquals(20.5f, sideHit.worldPoint.y, 1e-4f)
        assertEquals(30.6f, sideHit.worldPoint.z, 1e-4f)
        assertTrue("ST should be within [0,1]: ${sideHit.st}", sideHit.st.x in 0f..1f && sideHit.st.y in 0f..1f)

        val expectedUv = HudLayout.stCoords(sideHit.st.x, sideHit.st.y, textures.face(sideHit.faceIndex))
        assertEquals(expectedUv.x, sideHit.uv.x, 1e-5f)
        assertEquals(expectedUv.y, sideHit.uv.y, 1e-5f)
        assertEquals(-1f, sideHit.normal.x, 1e-4f)
        assertEquals(0f, sideHit.normal.y, 1e-4f)
        assertEquals(0f, sideHit.normal.z, 1e-4f)
        assertEquals(1f, sideHit.binormal.length(), 1e-4f)
        assertEquals(0f, sideHit.normal.dot(sideHit.binormal), 1e-4f)

        // Specifically verify a face with non-trivial repeat/offset/rotation transforms UV away from ST.
        val customBox = box.copy(textures = TextureEntry(defaultFace, mapOf(sideHit.faceIndex to customFaceTex)))
        val customHit = WorldPicker.pick(rayFromMinusX, sceneOf(customBox))!!
        val transformedUv = HudLayout.stCoords(customHit.st.x, customHit.st.y, customFaceTex)
        assertEquals(transformedUv.x, customHit.uv.x, 1e-5f)
        assertEquals(transformedUv.y, customHit.uv.y, 1e-5f)
        assertNotEquals("TE repeat/offset/rotation must transform UV", customHit.st.x, customHit.uv.x, 1e-3f)

        // Approach from +Z straight down onto top center: face 0, ST ~ (0.5, 0.5), normal = +Z.
        val rayFromTop = Ray3(origin = Vec3(10f, 20f, 40f), dir = Vec3(0f, 0f, -1f))
        val topHit = WorldPicker.pick(rayFromTop, store)!!
        assertEquals(0, topHit.faceIndex)
        assertEquals(33f, topHit.worldPoint.z, 1e-4f)
        assertEquals(0.5f, topHit.st.x, 1e-3f)
        assertEquals(0.5f, topHit.st.y, 1e-3f)
        assertEquals(0f, topHit.normal.x, 1e-4f)
        assertEquals(0f, topHit.normal.y, 1e-4f)
        assertEquals(1f, topHit.normal.z, 1e-4f)
        assertEquals(1f, topHit.binormal.length(), 1e-4f)
        assertEquals(0f, topHit.normal.dot(topHit.binormal), 1e-4f)
    }

    @Test
    fun hollowPrimRayPassesThroughOpeningToObjectBehind() {
        val frontHollow =
            SimObject(
                localId = 1L,
                fullId = UUID(1, 1),
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 10f),
                scale = Vec3(4f, 4f, 1f),
                params = PrimParams(profileHollow = 0.70f),
            )
        val rearTarget =
            SimObject(
                localId = 2L,
                fullId = UUID(1, 2),
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 4f),
                scale = Vec3(2f, 2f, 1f),
                params = PrimParams(),
            )
        val store = sceneOf(frontHollow, rearTarget)

        // Ray straight down the Z axis passes cleanly through the hollow opening of #1 and hits #2!
        val centerRay = Ray3(origin = Vec3(0f, 0f, 20f), dir = Vec3(0f, 0f, -1f))
        val throughHit = WorldPicker.pick(centerRay, store)
        assertNotNull(throughHit)
        assertEquals("Ray through hollow opening must hit object behind it", 2L, throughHit!!.obj.localId)

        // Ray aimed at the solid outer rim (x = 1.8m) hits the front hollow prim (#1).
        val rimRay = Ray3(origin = Vec3(1.8f, 0f, 20f), dir = Vec3(0f, 0f, -1f))
        val rimHit = WorldPicker.pick(rimRay, store)
        assertNotNull(rimHit)
        assertEquals("Ray hitting solid rim must select front hollow prim", 1L, rimHit!!.obj.localId)
    }

    @Test
    fun meshTriangleHitTestDistinguishesSlopedPyramidFromBoundingBox() {
        val meshAssetId = UUID(0x5555, 1L)
        val positions =
            floatArrayOf(
                // +X sloped face: base (0.5,-0.5,-0.5), (0.5,0.5,-0.5), apex (0,0,0.5)
                0.5f,
                -0.5f,
                -0.5f,
                0.5f,
                0.5f,
                -0.5f,
                0.0f,
                0.0f,
                0.5f,
                // -X sloped face
                -0.5f,
                0.5f,
                -0.5f,
                -0.5f,
                -0.5f,
                -0.5f,
                0.0f,
                0.0f,
                0.5f,
            )
        val normals = FloatArray(positions.size) { if (it % 3 == 2) 1f else 0f }
        val uvs =
            floatArrayOf(
                0f,
                0f,
                1f,
                0f,
                0.5f,
                1f,
                0f,
                0f,
                1f,
                0f,
                0.5f,
                1f,
            )
        val pyramidFace =
            MeshFace(
                faceIndex = 1,
                positions = positions,
                normals = normals,
                uvs = uvs,
                indices = intArrayOf(0, 1, 2, 3, 4, 5),
            )

        val meshObj =
            SimObject(
                localId = 50L,
                fullId = UUID(0x5555, 50L),
                pcode = PCode.PRIM,
                position = Vec3(20f, 20f, 10f),
                scale = Vec3(4f, 4f, 4f), // spans [18..22, 18..22, 8..12]
                sculpt = SculptInfo(meshAssetId, type = 5),
            )
        val store = sceneOf(meshObj)
        val provider: (SimObject, Float) -> List<MeshFace>? = { o, _ ->
            if (o.sculpt?.assetId == meshAssetId) listOf(pyramidFace) else WorldPicker.primFaces(o.params)
        }

        // Ray along -X at y=20, z=10 (mid-height of pyramid: slope x is at 20 + 0.25*4 = 21.0): hits face 1!
        val slopeRay = Ray3(origin = Vec3(30f, 20f, 10f), dir = Vec3(-1f, 0f, 0f))
        val hit = WorldPicker.pick(slopeRay, store, geometryProvider = provider)
        assertNotNull(hit)
        assertEquals(50L, hit!!.obj.localId)
        assertEquals(1, hit.faceIndex)
        assertEquals(21f, hit.worldPoint.x, 1e-3f)
        assertEquals(0.5f, hit.uv.x, 1e-3f)
        assertEquals(0.5f, hit.uv.y, 1e-3f)

        // Ray along -X near upper corner (y = 21.8, z = 11.8): inside OBB [18..22, 18..22, 8..12],
        // but well outside the sloped pyramid triangles -> MUST miss!
        val upperCornerRay = Ray3(origin = Vec3(30f, 21.8f, 11.8f), dir = Vec3(-1f, 0f, 0f))
        val cornerHit = WorldPicker.pick(upperCornerRay, store, geometryProvider = provider)
        assertNull("Ray through empty corner of mesh OBB must miss pyramid triangles", cornerHit)
    }

    @Test
    fun avatarAndPendingMeshFallBackToBoundingBoxAndHudIsIgnored() {
        val avatar =
            SimObject(
                localId = 41L,
                fullId = UUID(0x99, 41L),
                pcode = PCode.AVATAR,
                position = Vec3(15f, 0f, 0f),
                scale = Vec3(0.5f, 0.6f, 1.9f),
            )
        val hudAttachment =
            SimObject(
                localId = 42L,
                fullId = UUID(0x99, 42L),
                pcode = PCode.PRIM,
                parentId = 40L,
                attachmentPoint = 31, // HUD Center 2
                position = Vec3(5f, 0f, 0f),
                scale = Vec3(2f, 2f, 2f),
            )
        val pendingMesh =
            SimObject(
                localId = 43L,
                fullId = UUID(0x99, 43L),
                pcode = PCode.PRIM,
                position = Vec3(25f, 0f, 0f),
                scale = Vec3(2f, 2f, 2f),
                sculpt = SculptInfo(UUID(0x99, 999L), type = 5),
            )
        val store = sceneOf(avatar, hudAttachment, pendingMesh)

        // Ray along +X passes through HUD position at x=5 (must ignore HUD) and hits avatar at x=15.
        val ray = Ray3(origin = Vec3(0f, 0f, 0f), dir = Vec3(1f, 0f, 0f))
        val hitAvatar = WorldPicker.pick(ray, store, geometryProvider = { _, _ -> null })
        assertNotNull(hitAvatar)
        assertEquals(41L, hitAvatar!!.obj.localId)
        assertTrue(hitAvatar.isAvatar)

        // Ignoring avatar 41 hits pendingMesh 43 via OBB fallback while its mesh asset is still downloading.
        val hitPending = WorldPicker.pick(ray, store, ignoreLocalId = 41L, geometryProvider = { _, _ -> null })
        assertNotNull(hitPending)
        assertEquals(43L, hitPending!!.obj.localId)
    }

    @Test
    fun fifteenThousandObjectRegionPickStaysWithinFrameBudget() {
        val store = SceneStore()
        for (i in 1..15_000) {
            val gx = ((i * 73) % 250) + 3f
            val gy = ((i * 137) % 250) + 3f
            val gz = 22f + ((i * 19) % 40)
            // Leave a clear corridor along (x = 128, y = 120..140, z = 25) for deterministic target placement.
            val adjX = if (kotlin.math.abs(gx - 128f) < 3f && gy in 115f..145f) gx + 8f else gx
            store.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(0x15000L, i.toLong()),
                    pcode = PCode.PRIM,
                    position = Vec3(adjX, gy, gz),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(profileCurve = i % 3),
                ),
            )
        }
        val target =
            SimObject(
                localId = 99_999L,
                fullId = UUID(0x15000L, 99_999L),
                pcode = PCode.PRIM,
                position = Vec3(128f, 134f, 25f),
                scale = Vec3(1.5f, 1.5f, 1.5f),
            )
        store.putForTest(target)
        assertEquals(15_001, store.size)

        val ray =
            WorldPicker.screenToRay(
                normX = 0.5f,
                normY = 0.5f,
                eye = Vec3(128f, 122f, 25f),
                lookAt = Vec3(128f, 134f, 25f),
                fovYDegrees = 60f,
                aspect = 16f / 9f,
            )

        var narrowphaseCalls = 0
        val hit =
            WorldPicker.pick(
                ray = ray,
                scene = store,
                geometryProvider = { obj, dist ->
                    narrowphaseCalls++
                    WorldPicker.defaultGeometryProvider(obj, dist)
                },
            )
        assertNotNull(hit)
        assertEquals(99_999L, hit!!.obj.localId)
        assertTrue(
            "Broadphase rejection must prune >99% of 15,000 objects before narrowphase (evaluated $narrowphaseCalls)",
            narrowphaseCalls in 1..16,
        )
    }

    @Test
    fun negativeScaleMeshHitsMirroredCoordinatesAndPreservesObbBounds() {
        val asymmetricWedge =
            MeshFace(
                faceIndex = 0,
                // Wedge occupies ONLY +X side in unit space [0..0.5, -0.5..0.5, -0.5..0.5].
                positions =
                floatArrayOf(
                    0.5f,
                    -0.5f,
                    -0.5f,
                    0.5f,
                    0.5f,
                    -0.5f,
                    0.5f,
                    0.5f,
                    0.5f,
                    0.5f,
                    -0.5f,
                    0.5f,
                ),
                normals = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
                indices = intArrayOf(0, 1, 2, 0, 2, 3),
            )
        val assetId = UUID(0x42, 7L)
        // With scale.x = -4f centered at x=10, unit x=+0.5 maps to world x = 10 + 0.5*(-4) = 8.0.
        val mirroredMesh =
            SimObject(
                localId = 88L,
                fullId = UUID(0x42, 88L),
                pcode = PCode.PRIM,
                position = Vec3(10f, 0f, 0f),
                scale = Vec3(-4f, 4f, 4f),
                sculpt = SculptInfo(assetId, type = 5),
            )
        val store = sceneOf(mirroredMesh)
        val provider: (SimObject, Float) -> List<MeshFace> = { _, _ -> listOf(asymmetricWedge) }

        val rayAtWorld = Ray3(origin = Vec3(0f, 0f, 0f), dir = Vec3(1f, 0f, 0f))
        val hit = WorldPicker.pick(rayAtWorld, store, geometryProvider = provider)
        assertNotNull("Ray must intersect negative-scale mesh at mirrored x=8", hit)
        assertEquals(88L, hit!!.obj.localId)
        assertEquals(8f, hit.worldPoint.x, 1e-3f)
    }

    @Test
    fun intersectMeshFacesAndPickEnforceNearPlaneThresholds() {
        val quad =
            MeshFace(
                faceIndex = 3,
                // Quad on local plane x = 0 spanning [-0.5..0.5] in Y and Z.
                positions =
                floatArrayOf(
                    0f,
                    -0.5f,
                    -0.5f,
                    0f,
                    0.5f,
                    -0.5f,
                    0f,
                    0.5f,
                    0.5f,
                    0f,
                    -0.5f,
                    0.5f,
                ),
                normals = floatArrayOf(-1f, 0f, 0f, -1f, 0f, 0f, -1f, 0f, 0f, -1f, 0f, 0f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
                indices = intArrayOf(0, 1, 2, 0, 2, 3),
            )
        val faces = listOf(quad)
        val scale = Vec3(2f, 2f, 2f)
        val dir = Vec3(1f, 0f, 0f)

        // At distance 0.03f (between 0.01f and 0.05f): default 0.05f rejects, 0.01f accepts.
        val origin03 = Vec3(-0.03f, 0f, 0f)
        assertNull(
            "Default minDist (0.05f) must reject hit at t=0.03f",
            WorldPicker.intersectMeshFaces(origin03, dir, scale, faces, maxT = 10f),
        )
        val diagHit = WorldPicker.intersectMeshFaces(origin03, dir, scale, faces, maxT = 10f, minDist = 0.01f)
        assertNotNull("minDist=0.01f must accept hit at t=0.03f", diagHit)
        assertEquals(0.03f, diagHit!!.t, 1e-4f)
        assertEquals(3, diagHit.faceIndex)

        // Below 0.01f: both thresholds reject.
        val origin005 = Vec3(-0.005f, 0f, 0f)
        assertNull(
            "minDist=0.01f must reject hit at t=0.005f",
            WorldPicker.intersectMeshFaces(origin005, dir, scale, faces, maxT = 10f, minDist = 0.01f),
        )

        // At 0.06f: default 0.05f accepts.
        val origin06 = Vec3(-0.06f, 0f, 0f)
        val defaultHit = WorldPicker.intersectMeshFaces(origin06, dir, scale, faces, maxT = 10f)
        assertNotNull("Default minDist (0.05f) must accept hit at t=0.06f", defaultHit)
        assertEquals(0.06f, defaultHit!!.t, 1e-4f)

        // WorldPicker.pick also enforces the 0.05f near-plane threshold on mesh faces.
        val assetId = UUID(0x77, 1L)
        val meshObj =
            SimObject(
                localId = 77L,
                fullId = UUID(0x77, 77L),
                pcode = PCode.PRIM,
                position = Vec3(0f, 0f, 0f),
                scale = scale,
                sculpt = SculptInfo(assetId, type = 5),
            )
        val store = sceneOf(meshObj)
        val provider: (SimObject, Float) -> List<MeshFace> = { _, _ -> faces }

        assertNull(
            "WorldPicker.pick must reject mesh hit at t=0.03f (< 0.05f)",
            WorldPicker.pick(Ray3(origin = origin03, dir = dir), store, geometryProvider = provider),
        )
        val picked = WorldPicker.pick(Ray3(origin = origin06, dir = dir), store, geometryProvider = provider)
        assertNotNull("WorldPicker.pick must accept mesh hit at t=0.06f (>= 0.05f)", picked)
        assertEquals(0.06f, picked!!.distance, 1e-4f)
        assertEquals(3, picked.faceIndex)
    }

    @Test
    fun intersectMeshFacesClampsNearZeroPositiveAndNegativeScalePreservingSign() {
        val offsetQuad =
            MeshFace(
                faceIndex = 2,
                // Quad at unit x = +0.5 spanning [-0.5..0.5] in Y and Z.
                positions =
                floatArrayOf(
                    0.5f,
                    -0.5f,
                    -0.5f,
                    0.5f,
                    0.5f,
                    -0.5f,
                    0.5f,
                    0.5f,
                    0.5f,
                    0.5f,
                    -0.5f,
                    0.5f,
                ),
                normals = floatArrayOf(1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
                indices = intArrayOf(0, 1, 2, 0, 2, 3),
            )
        val faces = listOf(offsetQuad)
        val rayOrigin = Vec3(-1f, 0f, 0f)
        val rayDir = Vec3(1f, 0f, 0f)

        // Zero scale on X clamps to +0.001f -> unit x=+0.5 maps to local x=+0.0005 -> t = 1.0005f.
        val zeroHit = WorldPicker.intersectMeshFaces(rayOrigin, rayDir, Vec3(0f, 2f, 2f), faces, maxT = 10f)
        assertNotNull("Zero scale must clamp to +0.001f instead of producing NaN", zeroHit)
        assertEquals(1.0005f, zeroHit!!.t, 1e-4f)
        assertEquals(2, zeroHit.faceIndex)

        // Negative near-zero scale on X clamps to -0.001f -> unit x=+0.5 maps to local x=-0.0005 -> t = 0.9995f.
        val negTinyHit = WorldPicker.intersectMeshFaces(rayOrigin, rayDir, Vec3(-0.0001f, 2f, 2f), faces, maxT = 10f)
        assertNotNull("Negative near-zero scale must clamp to -0.001f preserving sign", negTinyHit)
        assertEquals(0.9995f, negTinyHit!!.t, 1e-4f)
        assertEquals(2, negTinyHit.faceIndex)
    }

    @Test
    fun octreeBroadphasePreservesParityForShearedRadiusOffsetRiggedAnimeshOverflowAndAttachments() {
        // 1. Sheared prim hit near the 0.65f padded OBB boundary (x offset = 2.4m on scale.x = 4m -> > 0.5*4=2.0m, < 0.65*4=2.6m).
        val sheared = SimObject(
            localId = 501L,
            fullId = UUID(0x501, 1L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 20f, 25f),
            scale = Vec3(4f, 4f, 4f),
            params = PrimParams(shearX = 0.5f),
        )
        val shearedHit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(12.4f, 10f, 25f), dir = Vec3(0f, 1f, 0f)),
            scene = sceneOf(sheared),
            geometryProvider = { _, _ -> null },
        )
        assertNotNull("Sheared prim must be hit within 0.65f padded OBB", shearedHit)
        assertEquals(501L, shearedHit!!.obj.localId)

        // 2. radiusOffset prim hit near the 0.65f padded OBB boundary.
        val radiusOffsetPrim = SimObject(
            localId = 502L,
            fullId = UUID(0x502, 2L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 20f, 25f),
            scale = Vec3(4f, 4f, 4f),
            params = PrimParams(radiusOffset = 0.4f),
        )
        val radiusOffsetHit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(12.4f, 10f, 25f), dir = Vec3(0f, 1f, 0f)),
            scene = sceneOf(radiusOffsetPrim),
            geometryProvider = { _, _ -> null },
        )
        assertNotNull("radiusOffset prim must be hit within 0.65f padded OBB", radiusOffsetHit)
        assertEquals(502L, radiusOffsetHit!!.obj.localId)

        // 3. Small-scale rigged animesh hit near Vec3(1.5f, 1.5f, 1.8f) rigged envelope (requires 2.8f octree floor).
        val animesh = SimObject(
            localId = 503L,
            fullId = UUID(0x503, 3L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 140f, 25f),
            scale = Vec3(0.4f, 0.4f, 0.4f),
            sculpt = SculptInfo(UUID(0x503, 99L), type = 5),
            isAnimesh = true,
        )
        val animeshHit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(129.3f, 130f, 26.5f), dir = Vec3(0f, 1f, 0f)),
            scene = sceneOf(animesh),
            geometryProvider = { _, _ -> null },
            isRiggedProvider = { it.isAnimesh },
        )
        assertNotNull("Small-scale rigged animesh must be hit via 2.8f octree radius floor", animeshHit)
        assertEquals(503L, animeshHit!!.obj.localId)

        // 4. Overflow-bucket skybox prim (z = 5000f > DEFAULT_MAX_Z = 4608f).
        val skybox = SimObject(
            localId = 504L,
            fullId = UUID(0x504, 4L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 128f, 5000f),
            scale = Vec3(4f, 4f, 4f),
        )
        val skyboxHit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(128f, 128f, 4980f), dir = Vec3(0f, 0f, 1f)),
            scene = sceneOf(skybox),
        )
        assertNotNull("Overflow skybox prim must be hittable", skyboxHit)
        assertEquals(504L, skyboxHit!!.obj.localId)

        // 5. Bone-posed body attachment via custom transformProvider, ignoreLocalId, and derenderedIds.
        val avatar = SimObject(
            localId = 600L,
            fullId = UUID(0x600, 1L),
            pcode = PCode.AVATAR,
            position = Vec3(100f, 100f, 25f),
            scale = Vec3(0.5f, 0.6f, 1.8f),
        )
        val bodyAttach = SimObject(
            localId = 601L,
            fullId = UUID(0x601, 2L),
            pcode = PCode.PRIM,
            parentId = 600L,
            attachmentPoint = 5, // Left Hand
            position = Vec3(0f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        val rearPrim = SimObject(
            localId = 602L,
            fullId = UUID(0x602, 3L),
            pcode = PCode.PRIM,
            position = Vec3(105f, 115f, 25f),
            scale = Vec3(2f, 2f, 2f),
        )
        val store = sceneOf(avatar, bodyAttach, rearPrim)
        val posedAttachPos = Vec3(105f, 108f, 25f)
        val transformProvider: (SimObject) -> Pair<Vec3, Quat>? = { obj ->
            if (obj.localId == 601L) posedAttachPos to Quat.IDENTITY else store.worldTransform(obj)
        }
        val attachRay = Ray3(origin = Vec3(105f, 100f, 25f), dir = Vec3(0f, 1f, 0f))

        val attachHit = WorldPicker.pick(attachRay, store, transformProvider = transformProvider)
        assertNotNull(attachHit)
        assertEquals("Bone-posed body attachment must be hit in front of rear prim", 601L, attachHit!!.obj.localId)

        val ignoredSelfHit = WorldPicker.pick(attachRay, store, ignoreLocalId = 600L, transformProvider = transformProvider)
        assertNotNull(ignoredSelfHit)
        assertEquals("Ignoring avatar must also ignore its body attachments", 602L, ignoredSelfHit!!.obj.localId)

        val derenderedHit = WorldPicker.pick(
            attachRay,
            store,
            transformProvider = transformProvider,
            derenderedIds = setOf(bodyAttach.fullId!!),
        )
        assertNotNull(derenderedHit)
        assertEquals("Derendered body attachment must be skipped", 602L, derenderedHit!!.obj.localId)

        // 6. Ray starting inside an object's bounding box still hits the exit face.
        val insideHit = WorldPicker.pick(
            ray = Ray3(origin = Vec3(105f, 115f, 25f), dir = Vec3(0f, 1f, 0f)),
            scene = sceneOf(rearPrim),
        )
        assertNotNull("Ray starting inside prim must hit its exit face", insideHit)
        assertEquals(602L, insideHit!!.obj.localId)
    }

    @Test
    fun denseRegionQueryPickCandidatesPrunesBroadphaseAndMatchesExactTarget() {
        val store = SceneStore()
        for (i in 1..15_000) {
            val gx = ((i * 73) % 250) + 3f
            val gy = ((i * 137) % 250) + 3f
            val gz = 22f + ((i * 19) % 40)
            val adjX = if (kotlin.math.abs(gx - 128f) < 3f && gy in 115f..145f) gx + 8f else gx
            store.putForTest(
                SimObject(
                    localId = i.toLong(),
                    fullId = UUID(0x25000L, i.toLong()),
                    pcode = PCode.PRIM,
                    position = Vec3(adjX, gy, gz),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                ),
            )
        }
        val target = SimObject(
            localId = 88_888L,
            fullId = UUID(0x25000L, 88_888L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 134f, 25f),
            scale = Vec3(1.5f, 1.5f, 1.5f),
        )
        store.putForTest(target)

        val ray = Ray3(origin = Vec3(128f, 122f, 25f), dir = Vec3(0f, 1f, 0f))
        val candidates = store.queryPickCandidates(ray, minDistance = 0.05f, maxDistance = 256f)
        assertTrue(
            "Octree ray query must prune >95% of 15,001 objects before OBB evaluation (got ${candidates.size})",
            candidates.size < 500,
        )
        assertTrue("Target must be present in ray candidates", candidates.any { it.localId == 88_888L })

        val hit = WorldPicker.pick(ray, store)
        assertNotNull(hit)
        assertEquals(88_888L, hit!!.obj.localId)
    }

    @Test
    fun pickWithIgnoreAvatarsSkipsAvatarsAndHitsPrimBehindThem() {
        val avatar = SimObject(
            localId = 501L,
            fullId = UUID(0xAA01L, 501L),
            pcode = PCode.AVATAR,
            position = Vec3(20f, 25f, 25f),
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        val primBehind = SimObject(
            localId = 502L,
            fullId = UUID(0xAA01L, 502L),
            pcode = PCode.PRIM,
            position = Vec3(20f, 32f, 25f),
            scale = Vec3(3f, 1f, 3f),
            params = PrimParams(),
        )
        val store = sceneOf(avatar, primBehind)
        val ray = Ray3(origin = Vec3(20f, 20f, 25f), dir = Vec3(0f, 1f, 0f))

        // Standard single-tap pick hits the closer avatar.
        val defaultHit = WorldPicker.pick(ray, store)
        assertNotNull(defaultHit)
        assertEquals(501L, defaultHit!!.obj.localId)
        assertTrue(defaultHit.isAvatar)

        // Double-tap pick with ignoreAvatars = true skips the avatar and hits the prim behind them.
        val landHit = WorldPicker.pick(ray, store, ignoreAvatars = true)
        assertNotNull(landHit)
        assertEquals(502L, landHit!!.obj.localId)
        assertEquals(false, landHit.isAvatar)
    }

    @Test
    fun pickUsesRiggedHalfExtentsProviderForLargePosedAnimeshAndScaleAwareFallbackWhenAbsent() {
        val meshId = UUID(0xAA10L, 1L)
        // Small prim scale (1m) whose posed skeleton extends to 5.0m along +X (well beyond 3.6m).
        val posedAnimesh = SimObject(
            localId = 701L,
            fullId = UUID(0xAA10L, 701L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 140f, 25f),
            scale = Vec3(1f, 1f, 1f),
            sculpt = SculptInfo(meshId, type = 5),
            isAnimesh = true,
        )
        val store = sceneOf(posedAnimesh)
        // Ray passes 4.5m to the +X side of root (outside hardcoded 1.5m/1.8m box, inside posed 5.2m half-extent).
        val wingRay = Ray3(origin = Vec3(132.5f, 130f, 25f), dir = Vec3(0f, 1f, 0f))

        // Without posed bounds on a 1m prim, the ray at +4.5m misses the 1.5m fallback OBB.
        val missedWithoutPose = WorldPicker.pick(
            ray = wingRay,
            scene = store,
            geometryProvider = { _, _ -> null },
            isRiggedProvider = { it.localId == 701L },
        )
        assertNull("1m rigged prim without posed bounds must not match at +4.5m", missedWithoutPose)

        // With posed bounds supplied via riggedHalfExtentsProvider, the ray hits the outer limb.
        val hitWithPose = WorldPicker.pick(
            ray = wingRay,
            scene = store,
            geometryProvider = { _, _ -> null },
            isRiggedProvider = { it.localId == 701L },
            riggedHalfExtentsProvider = { obj -> if (obj.localId == 701L) Vec3(5.2f, 2.0f, 2.4f) else null },
        )
        assertNotNull("Rigged Animesh must be hit beyond 3.6m when posed bounds are supplied", hitWithPose)
        assertEquals(701L, hitWithPose!!.obj.localId)

        // Scale-aware fallback: large 8m rigged Animesh with no posed bounds yet still hits at +4.5m (8 * 0.6 = 4.8m).
        val largeAnimesh = SimObject(
            localId = 702L,
            fullId = UUID(0xAA10L, 702L),
            pcode = PCode.PRIM,
            position = Vec3(128f, 140f, 25f),
            scale = Vec3(8f, 4f, 4f),
            sculpt = SculptInfo(meshId, type = 5),
            isAnimesh = true,
        )
        val hitScaleFallback = WorldPicker.pick(
            ray = wingRay,
            scene = sceneOf(largeAnimesh),
            geometryProvider = { _, _ -> null },
            isRiggedProvider = { it.localId == 702L },
            riggedHalfExtentsProvider = { null },
        )
        assertNotNull("Scale-aware fallback OBB must cover large rigged Animesh before pose arrives", hitScaleFallback)
        assertEquals(702L, hitScaleFallback!!.obj.localId)
    }

    @Test
    fun ignoreClickActionIgnoreSkipsDirectAndInheritedIgnorePrimsWhileBlockingOnDisabled() {
        val frontIgnore = SimObject(
            localId = 801L,
            fullId = UUID(0x8000L, 1L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 5f, 10f),
            scale = Vec3(2f, 0.5f, 2f),
            params = PrimParams(),
            clickAction = ClickAction.IGNORE,
        )
        val rearVendor = SimObject(
            localId = 802L,
            fullId = UUID(0x8000L, 2L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 8f, 10f),
            scale = Vec3(2f, 0.5f, 2f),
            params = PrimParams(),
            clickAction = ClickAction.TOUCH,
        )
        val ray = Ray3(origin = Vec3(0f, 0f, 10f), dir = Vec3(0f, 1f, 0f))

        // Default behavior (ignoreClickActionIgnore = false) selects front IGNORE prim.
        val defaultHit = WorldPicker.pick(ray, sceneOf(frontIgnore, rearVendor))
        assertNotNull(defaultHit)
        assertEquals(801L, defaultHit!!.obj.localId)

        // Opt-in pass-through skips direct IGNORE prim and hits rear vendor.
        val passThroughHit = WorldPicker.pick(ray, sceneOf(frontIgnore, rearVendor), ignoreClickActionIgnore = true)
        assertNotNull(passThroughHit)
        assertEquals(802L, passThroughHit!!.obj.localId)

        // Child prim with TOUCH inheriting IGNORE from non-avatar linkset root is also skipped.
        val ignoreRoot = SimObject(
            localId = 803L,
            fullId = UUID(0x8000L, 3L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 5f, 10f),
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(),
            clickAction = ClickAction.IGNORE,
        )
        val inheritedIgnoreChild = SimObject(
            localId = 804L,
            fullId = UUID(0x8000L, 4L),
            parentId = 803L,
            pcode = PCode.PRIM,
            position = Vec3(-10f, 0f, 0f),
            scale = Vec3(2f, 0.5f, 2f),
            params = PrimParams(),
            clickAction = ClickAction.TOUCH,
        )
        val inheritedHit = WorldPicker.pick(
            ray,
            sceneOf(ignoreRoot, inheritedIgnoreChild, rearVendor),
            ignoreClickActionIgnore = true,
        )
        assertNotNull(inheritedHit)
        assertEquals(802L, inheritedHit!!.obj.localId)

        // Front DISABLED prim must NOT pass through even when ignoreClickActionIgnore = true.
        val frontDisabled = frontIgnore.copy(
            localId = 805L,
            fullId = UUID(0x8000L, 5L),
            clickAction = ClickAction.DISABLED,
        )
        val disabledHit = WorldPicker.pick(
            ray,
            sceneOf(frontDisabled, rearVendor),
            ignoreClickActionIgnore = true,
        )
        assertNotNull(disabledHit)
        assertEquals(805L, disabledHit!!.obj.localId)
    }

    @Test
    fun ignoreClickActionIgnoreNeverExcludesAvatarsAndSkipsBeforeTriangleCandidateCap() {
        val seatWithIgnore = SimObject(
            localId = 810L,
            fullId = UUID(0x8100L, 1L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 6f, 10f),
            scale = Vec3(1f, 1f, 0.5f),
            params = PrimParams(),
            clickAction = ClickAction.IGNORE,
        )
        val avatar = SimObject(
            localId = 811L,
            fullId = UUID(0x8100L, 2L),
            parentId = 810L,
            pcode = PCode.AVATAR,
            position = Vec3(0f, 0f, 1f),
            scale = Vec3(0.6f, 0.6f, 2.0f),
            clickAction = ClickAction.IGNORE,
        )
        val ignoredAttachment = SimObject(
            localId = 812L,
            fullId = UUID(0x8100L, 3L),
            parentId = 811L,
            attachmentPoint = 1,
            pcode = PCode.PRIM,
            position = Vec3(0f, -0.8f, 0f),
            scale = Vec3(1.2f, 0.4f, 1.2f),
            params = PrimParams(),
            clickAction = ClickAction.IGNORE,
        )
        val avatarRay = Ray3(origin = Vec3(0f, 0f, 11f), dir = Vec3(0f, 1f, 0f))
        val avatarHit = WorldPicker.pick(
            ray = avatarRay,
            scene = sceneOf(seatWithIgnore, avatar, ignoredAttachment),
            ignoreClickActionIgnore = true,
        )
        assertNotNull("Avatar behind an IGNORE attachment must remain pickable", avatarHit)
        assertTrue(avatarHit!!.isAvatar)
        assertEquals(811L, avatarHit.obj.localId)

        // Stack more than MAX_TRIANGLE_CANDIDATES (48) IGNORE overlays in front of a rear target.
        // Because IGNORE prims are rejected before OBB/triangle testing, they must not exhaust the cap.
        val overlays = (0 until 60).map { idx ->
            SimObject(
                localId = 900L + idx,
                fullId = UUID(0x8200L, idx.toLong()),
                pcode = PCode.PRIM,
                position = Vec3(0f, 2f + idx * 0.1f, 10f),
                scale = Vec3(2f, 0.05f, 2f),
                params = PrimParams(),
                clickAction = ClickAction.IGNORE,
            )
        }
        val rearTarget = SimObject(
            localId = 999L,
            fullId = UUID(0x8200L, 999L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 20f, 10f),
            scale = Vec3(2f, 0.5f, 2f),
            params = PrimParams(),
            clickAction = ClickAction.TOUCH,
        )
        val store = SceneStore().also { s ->
            overlays.forEach { s.putForTest(it) }
            s.putForTest(rearTarget)
        }
        val ray = Ray3(origin = Vec3(0f, 0f, 10f), dir = Vec3(0f, 1f, 0f))
        val hitThroughManyOverlays = WorldPicker.pick(ray, store, ignoreClickActionIgnore = true)
        assertNotNull("Target behind >48 IGNORE overlays must still be hit", hitThroughManyOverlays)
        assertEquals(999L, hitThroughManyOverlays!!.obj.localId)
    }

    @Test
    fun configureForTierEnforcesConstrainedCapsAndTrimMemoryEvictsOrClearsCaches() {
        try {
            WorldPicker.configureForTier(DeviceTier.STANDARD)
            WorldPicker.trimMemory(aggressive = true)
            assertEquals(WorldPicker.PRIM_CACHE_MAX_STANDARD, WorldPicker.primFaceCacheLimit)
            assertEquals(WorldPicker.FOLIAGE_CACHE_MAX_STANDARD, WorldPicker.foliageFaceCacheLimit)
            assertEquals(0, WorldPicker.primFaceCacheSize)
            assertEquals(0, WorldPicker.foliageFaceCacheSize)

            // Seed more entries than CONSTRAINED caps (64 prims, 16 foliage).
            for (i in 0 until 80) {
                val _ = WorldPicker.primFaces(PrimParams(profileHollow = i.toFloat() * 0.01f))
            }
            for (species in 0 until 20) {
                for (detailTier in 0..1) {
                    val tree = SimObject(
                        localId = 10_000L + species * 10L + detailTier,
                        fullId = UUID(0x9000L, species * 10L + detailTier),
                        pcode = PCode.TREE,
                        position = Vec3.ZERO,
                        scale = Vec3(1f, 1f, 1f),
                        treeSpecies = species,
                    )
                    val _ = WorldPicker.foliageFaces(tree, detailTier = detailTier)
                }
            }
            assertEquals(80, WorldPicker.primFaceCacheSize)
            assertTrue("Expected >16 foliage entries before downgrade", WorldPicker.foliageFaceCacheSize > WorldPicker.FOLIAGE_CACHE_MAX_CONSTRAINED)

            // Downgrade to CONSTRAINED: caps shrink and surplus entries are evicted immediately.
            WorldPicker.configureForTier(DeviceTier.CONSTRAINED)
            assertEquals(WorldPicker.PRIM_CACHE_MAX_CONSTRAINED, WorldPicker.primFaceCacheLimit)
            assertEquals(WorldPicker.FOLIAGE_CACHE_MAX_CONSTRAINED, WorldPicker.foliageFaceCacheLimit)
            assertEquals(WorldPicker.PRIM_CACHE_MAX_CONSTRAINED, WorldPicker.primFaceCacheSize)
            assertEquals(WorldPicker.FOLIAGE_CACHE_MAX_CONSTRAINED, WorldPicker.foliageFaceCacheSize)

            // Inserting new entries on CONSTRAINED must not exceed the constrained cap.
            for (i in 80 until 95) {
                val _ = WorldPicker.primFaces(PrimParams(profileHollow = i.toFloat() * 0.01f))
            }
            assertEquals(WorldPicker.PRIM_CACHE_MAX_CONSTRAINED, WorldPicker.primFaceCacheSize)

            // Non-aggressive trim evicts down to half of the active cap.
            WorldPicker.trimMemory(aggressive = false)
            assertEquals(WorldPicker.PRIM_CACHE_MAX_CONSTRAINED / 2, WorldPicker.primFaceCacheSize)
            assertEquals(WorldPicker.FOLIAGE_CACHE_MAX_CONSTRAINED / 2, WorldPicker.foliageFaceCacheSize)

            // Aggressive trim clears both caches completely.
            WorldPicker.trimMemory(aggressive = true)
            assertEquals(0, WorldPicker.primFaceCacheSize)
            assertEquals(0, WorldPicker.foliageFaceCacheSize)

            // Subsequent demand rebuilds identical prim geometry cleanly.
            val rebuilt = WorldPicker.primFaces(PrimParams())
            assertTrue(rebuilt.isNotEmpty())
            assertEquals(1, WorldPicker.primFaceCacheSize)
        } finally {
            WorldPicker.configureForTier(DeviceTier.STANDARD)
            WorldPicker.trimMemory(aggressive = true)
        }
    }

    @Test
    fun pickPreservesRawStAndComputesPlanarUvOnFlatAndCurvedPrims() {
        val planarAppearance = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 0.75f,
            repeatV = 1.25f,
            glow = 0f,
            offsetU = 0.15f,
            offsetV = -0.1f,
            rotation = 0.35f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val defaultAppearance = planarAppearance.copy(texGen = FaceAppearance.TEX_GEN_DEFAULT)
        val scale = Vec3(2.0f, 4.0f, 1.5f)
        val rotation = Quat.fromAxisAngle(Vec3(0f, 0f, 1f), 0.4f)
        val position = Vec3(20f, 30f, 15f)
        val planarTextures = TextureEntry(default = planarAppearance, faces = emptyMap())
        val defaultTextures = TextureEntry(default = defaultAppearance, faces = emptyMap())

        val cases = listOf(
            "flat box" to PrimParams(),
            "curved cylinder" to PrimParams(profileCurve = 0),
        )
        for ((label, params) in cases) {
            val rawFaces = PrimVolume.build(params).faces
            val planarFaces = PlanarUvProjector.applyIfNeeded(rawFaces, scale, planarTextures)

            val planarObj = SimObject(
                localId = 1001L,
                fullId = UUID(0x9001L, 1L),
                pcode = PCode.PRIM,
                position = position,
                rotation = rotation,
                scale = scale,
                params = params,
                textures = planarTextures,
            )
            val defaultObj = planarObj.copy(
                localId = 1002L,
                fullId = UUID(0x9001L, 2L),
                textures = defaultTextures,
            )
            val refProjectedObj = defaultObj.copy(
                localId = 1003L,
                fullId = UUID(0x9001L, 3L),
            )

            // Off-center ray in object-local frame rotated into world space so planar and default UVs diverge.
            val localOrigin = Vec3(-6f, 0.7f, 0.25f)
            val localDir = Vec3(1f, 0f, 0f)
            val ray = Ray3(
                origin = position + rotation.rotate(localOrigin),
                dir = rotation.rotate(localDir).normalized(1e-6f, localDir),
            )

            val planarHit = WorldPicker.pick(ray, sceneOf(planarObj))
            val defaultHit = WorldPicker.pick(ray, sceneOf(defaultObj))
            val refProjectedHit = WorldPicker.pick(
                ray = ray,
                scene = sceneOf(refProjectedObj),
                geometryProvider = { _, _ -> planarFaces },
            )

            assertNotNull("Expected planar hit on $label", planarHit)
            assertNotNull("Expected default hit on $label", defaultHit)
            assertNotNull("Expected projected ref hit on $label", refProjectedHit)

            assertEquals("$label faceIndex mismatch", defaultHit!!.faceIndex, planarHit!!.faceIndex)
            assertEquals("$label raw st.x must match default", defaultHit.st.x, planarHit.st.x, 1e-5f)
            assertEquals("$label raw st.y must match default", defaultHit.st.y, planarHit.st.y, 1e-5f)
            assertEquals("$label planar uv.x must match projected mesh", refProjectedHit!!.uv.x, planarHit.uv.x, 1e-5f)
            assertEquals("$label planar uv.y must match projected mesh", refProjectedHit.uv.y, planarHit.uv.y, 1e-5f)
            assertNotEquals("$label planar uv.x should diverge from default uv.x", defaultHit.uv.x, planarHit.uv.x, 1e-3f)
            assertNotEquals("$label planar uv.y should diverge from default uv.y", defaultHit.uv.y, planarHit.uv.y, 1e-3f)
        }
    }

    @Test
    fun pickProjectsPlanarUvOnObbFallbackAndBypassesAvatars() {
        val planarAppearance = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 0.5f,
            repeatV = 1.5f,
            glow = 0f,
            offsetU = -0.2f,
            offsetV = 0.3f,
            rotation = -0.25f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val defaultAppearance = planarAppearance.copy(texGen = FaceAppearance.TEX_GEN_DEFAULT)
        val scale = Vec3(2.0f, 4.0f, 1.5f)
        val position = Vec3(10f, 20f, 30f)

        val planarPrim = SimObject(
            localId = 1010L,
            fullId = UUID(0x9010L, 1L),
            pcode = PCode.PRIM,
            position = position,
            scale = scale,
            params = PrimParams(),
            textures = TextureEntry(default = planarAppearance, faces = emptyMap()),
        )
        val defaultPrim = planarPrim.copy(
            localId = 1011L,
            fullId = UUID(0x9010L, 2L),
            textures = TextureEntry(default = defaultAppearance, faces = emptyMap()),
        )

        // Off-center ray hitting the -X face of the box.
        val ray = Ray3(origin = Vec3(4f, 20.6f, 30.25f), dir = Vec3(1f, 0f, 0f))

        val triPlanarHit = WorldPicker.pick(ray, sceneOf(planarPrim))
        val obbPlanarHit = WorldPicker.pick(ray, sceneOf(planarPrim), geometryProvider = { _, _ -> null })
        val obbDefaultHit = WorldPicker.pick(ray, sceneOf(defaultPrim), geometryProvider = { _, _ -> null })

        assertNotNull(triPlanarHit)
        assertNotNull(obbPlanarHit)
        assertNotNull(obbDefaultHit)

        // OBB fallback preserves raw unprojected st.
        assertEquals(obbDefaultHit!!.st.x, obbPlanarHit!!.st.x, 1e-5f)
        assertEquals(obbDefaultHit.st.y, obbPlanarHit.st.y, 1e-5f)
        // OBB fallback planar UV matches triangle-hit planar UV on the same box face.
        assertEquals(triPlanarHit!!.uv.x, obbPlanarHit.uv.x, 1e-5f)
        assertEquals(triPlanarHit.uv.y, obbPlanarHit.uv.y, 1e-5f)
        assertNotEquals("OBB planar uv.x should diverge from default", obbDefaultHit.uv.x, obbPlanarHit.uv.x, 1e-3f)
        assertNotEquals("OBB planar uv.y should diverge from default", obbDefaultHit.uv.y, obbPlanarHit.uv.y, 1e-3f)

        // Avatar OBB hits must bypass planar projection even if textures carry TEX_GEN_PLANAR.
        val avatar = SimObject(
            localId = 1012L,
            fullId = UUID(0x9010L, 3L),
            pcode = PCode.AVATAR,
            position = Vec3(10f, 20f, 30f),
            scale = Vec3(0.5f, 0.6f, 1.9f),
            textures = TextureEntry(default = planarAppearance, faces = emptyMap()),
        )
        val avatarRay = Ray3(origin = Vec3(5f, 20.1f, 30.2f), dir = Vec3(1f, 0f, 0f))
        val avatarHit = WorldPicker.pick(avatarRay, sceneOf(avatar))
        assertNotNull(avatarHit)
        assertTrue(avatarHit!!.isAvatar)
        assertEquals("Avatar UV.x must stay raw unprojected ST", avatarHit.st.x, avatarHit.uv.x, 1e-5f)
        assertEquals("Avatar UV.y must stay raw unprojected ST", avatarHit.st.y, avatarHit.uv.y, 1e-5f)
    }

    @Test
    fun pickHandlesMixedPlanarAndDefaultFacesOnSamePrim() {
        val planarAppearance = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1.0f,
            repeatV = 1.0f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val defaultAppearance = planarAppearance.copy(texGen = FaceAppearance.TEX_GEN_DEFAULT)
        val scale = Vec3(2.0f, 4.0f, 1.5f)
        val position = Vec3(10f, 20f, 30f)

        // Face 0 (+Z top) is planar; all other faces remain TEX_GEN_DEFAULT.
        val mixedTextures = TextureEntry(
            default = defaultAppearance,
            faces = mapOf(0 to planarAppearance),
        )
        val prim = SimObject(
            localId = 1020L,
            fullId = UUID(0x9020L, 1L),
            pcode = PCode.PRIM,
            position = position,
            scale = scale,
            params = PrimParams(),
            textures = mixedTextures,
        )
        val store = sceneOf(prim)

        // Hit top face (face 0, planar) off-center at (+0.4m, +0.6m) in local X/Y.
        val topRay = Ray3(origin = Vec3(10.4f, 20.6f, 35f), dir = Vec3(0f, 0f, -1f))
        val topHit = WorldPicker.pick(topRay, store)!!
        assertEquals(0, topHit.faceIndex)
        val expectedTopPlanar = PlanarUvProjector.projectPointUv(topHit.localPoint, Vec3(0f, 0f, 1f))
        assertEquals(expectedTopPlanar.x, topHit.uv.x, 1e-5f)
        assertEquals(expectedTopPlanar.y, topHit.uv.y, 1e-5f)
        assertNotEquals("Planar top face uv.x must diverge from raw st.x", topHit.st.x, topHit.uv.x, 1e-3f)
        assertNotEquals("Planar top face uv.y must diverge from raw st.y", topHit.st.y, topHit.uv.y, 1e-3f)

        // Hit -X side face (default mapping) off-center: uv must equal default stCoords(st.x, st.y).
        val sideRay = Ray3(origin = Vec3(5f, 20.6f, 30.25f), dir = Vec3(1f, 0f, 0f))
        val sideHit = WorldPicker.pick(sideRay, store)!!
        assertNotEquals(0, sideHit.faceIndex)
        val expectedSideDefault = HudLayout.stCoords(sideHit.st.x, sideHit.st.y, defaultAppearance)
        assertEquals(expectedSideDefault.x, sideHit.uv.x, 1e-5f)
        assertEquals(expectedSideDefault.y, sideHit.uv.y, 1e-5f)
    }

    @Test
    fun pickRiggedPlanarMeshUsesUnitTriScaleWithoutDoubleScaling() {
        val planarAppearance = FaceAppearance(
            textureId = FaceAppearance.BLANK_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1.0f,
            repeatV = 1.0f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        // Posed rigged quad already in local meters on plane x = 0 spanning [-1..1] in Y and Z.
        val posedQuad = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0f,
                -1f,
                -1f,
                0f,
                1f,
                -1f,
                0f,
                1f,
                1f,
                0f,
                -1f,
                1f,
            ),
            normals = floatArrayOf(
                -1f,
                0f,
                0f,
                -1f,
                0f,
                0f,
                -1f,
                0f,
                0f,
                -1f,
                0f,
                0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
            indices = intArrayOf(0, 1, 2, 0, 2, 3),
        )
        // Non-unit obj.scale must NOT double-scale posed rigged vertices.
        val riggedObj = SimObject(
            localId = 1030L,
            fullId = UUID(0x9030L, 1L),
            pcode = PCode.PRIM,
            position = Vec3(10f, 20f, 30f),
            scale = Vec3(3f, 2f, 4f),
            sculpt = SculptInfo(UUID(0x9030L, 99L), type = 5),
            isAnimesh = true,
            textures = TextureEntry(default = planarAppearance, faces = emptyMap()),
        )
        val ray = Ray3(origin = Vec3(5f, 20.5f, 30.25f), dir = Vec3(1f, 0f, 0f))
        val hit = WorldPicker.pick(
            ray = ray,
            scene = sceneOf(riggedObj),
            geometryProvider = { _, _ -> listOf(posedQuad) },
            isRiggedProvider = { true },
        )
        assertNotNull(hit)

        // Expected planar UV at localPoint = (0, 0.5, 0.25) with normal (-1, 0, 0) at unit triScale:
        // U = (0, -1, 0) -> u = -0.5 * 2 + 0.5 = -0.5; V = (0, 0, 1) -> v = 0.25 * 2 + 0.5 = 1.0.
        val expected = PlanarUvProjector.projectPointUv(Vec3(0f, 0.5f, 0.25f), Vec3(-1f, 0f, 0f))
        assertEquals(expected.x, hit!!.uv.x, 1e-5f)
        assertEquals(expected.y, hit.uv.y, 1e-5f)
        assertEquals(0.75f, hit.st.x, 1e-5f)
        assertEquals(0.625f, hit.st.y, 1e-5f)
    }

    @Test
    fun pickUsesLocalHalfExtentsProviderBeyondSpatialIndexRadiusAndPositiveScaleForNormalizedUnitSpace() {
        val prim = SimObject(
            localId = 1040L,
            fullId = UUID(0x9040L, 1L),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            rotation = Quat.IDENTITY,
            scale = Vec3(-1f, 1f, 1f),
            params = PrimParams(),
        )
        val store = sceneOf(prim)
        // Unit-space quad mirrored to x in [-4.0, -3.0] on y = -0.5 (well beyond 1m spatial radius).
        val mirroredExtrudedFace = MeshFace(
            faceIndex = 3,
            positions = floatArrayOf(
                -4.0f, -0.5f, -0.5f,
                -3.0f, -0.5f, -0.5f,
                -3.0f, -0.5f, 0.5f,
                -4.0f, -0.5f, 0.5f,
            ),
            normals = floatArrayOf(
                0f, -1f, 0f,
                0f, -1f, 0f,
                0f, -1f, 0f,
                0f, -1f, 0f,
            ),
            uvs = floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f),
            indices = intArrayOf(0, 1, 2, 0, 2, 3),
        )
        val rayAtMirroredSide = Ray3(origin = Vec3(-3.5f, -4f, 0f), dir = Vec3(0f, 1f, 0f))
        val rayAtOppositeSide = Ray3(origin = Vec3(3.5f, -4f, 0f), dir = Vec3(0f, 1f, 0f))

        // Without localHalfExtentsProvider, spatial index and OBB reject the ray at x = -3.5.
        val missWithoutOverride = WorldPicker.pick(
            ray = rayAtMirroredSide,
            scene = store,
            geometryProvider = { _, _ -> listOf(mirroredExtrudedFace) },
        )
        assertNull(missWithoutOverride)

        // With localHalfExtentsProvider and usesNormalizedUnitSpaceProvider, the ray hits the
        // mirrored extruded face without double-mirroring onto +X.
        val hit = WorldPicker.pick(
            ray = rayAtMirroredSide,
            scene = store,
            geometryProvider = { _, _ -> listOf(mirroredExtrudedFace) },
            localHalfExtentsProvider = { obj -> if (obj.localId == prim.localId) Vec3(4.0f, 0.5f, 0.5f) else null },
            usesNormalizedUnitSpaceProvider = { obj -> obj.localId == prim.localId },
        )
        assertNotNull("Expected hit on extruded quad beyond spatial index radius", hit)
        assertEquals(prim.localId, hit!!.obj.localId)
        assertEquals(3, hit.faceIndex)
        assertEquals(-3.5f, hit.worldPoint.x, 1e-4f)
        assertEquals(-0.5f, hit.worldPoint.y, 1e-4f)

        val oppositeMiss = WorldPicker.pick(
            ray = rayAtOppositeSide,
            scene = store,
            geometryProvider = { _, _ -> listOf(mirroredExtrudedFace) },
            localHalfExtentsProvider = { obj -> if (obj.localId == prim.localId) Vec3(4.0f, 0.5f, 0.5f) else null },
            usesNormalizedUnitSpaceProvider = { obj -> obj.localId == prim.localId },
        )
        assertNull("Normalized unit-space faces must not be double-mirrored onto +X", oppositeMiss)
    }
}
