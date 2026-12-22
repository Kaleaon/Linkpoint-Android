package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.sqrt

class PrimAlignSolverTest {

    private fun prim(
        localId: Long,
        parentId: Long = 0L,
        position: Vec3 = Vec3(128f, 128f, 25f),
        scale: Vec3 = Vec3(2f, 2f, 2f),
        rotation: Quat = Quat.IDENTITY,
        pcode: Int = PCode.PRIM,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        pcode = pcode,
        position = position,
        scale = scale,
        rotation = rotation,
    )

    @Test
    fun computePrimWorldAabbAccountsFor45DegreeYawRotation() {
        val rot45 = Quat.fromEulerDegrees(0f, 0f, 45f)
        val aabb = PrimAlignSolver.computePrimWorldAabb(
            position = Vec3(10f, 20f, 30f),
            rotation = rot45,
            scale = Vec3(2f, 2f, 4f),
        )
        val expectedHalfXY = sqrt(2f)
        assertEquals(10f - expectedHalfXY, aabb.min.x, 1e-3f)
        assertEquals(10f + expectedHalfXY, aabb.max.x, 1e-3f)
        assertEquals(20f - expectedHalfXY, aabb.min.y, 1e-3f)
        assertEquals(20f + expectedHalfXY, aabb.max.y, 1e-3f)
        assertEquals(28f, aabb.min.z, 1e-3f)
        assertEquals(32f, aabb.max.z, 1e-3f)
    }

    @Test
    fun computeLinksetWorldAabbAggregatesRotatedRootAndChildPrims() {
        val scene = SceneStore()
        // Root rotated 90 degrees around Z; child sits at local (+4, 0, 0) -> world (0, +4, 0) from root
        val root = prim(
            localId = 100L,
            position = Vec3(50f, 50f, 25f),
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.fromEulerDegrees(0f, 0f, 90f),
        )
        val child = prim(
            localId = 101L,
            parentId = 100L,
            position = Vec3(4f, 0f, 0f),
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.IDENTITY,
        )
        scene.putForTest(root)
        scene.putForTest(child)

        val aabb = PrimAlignSolver.computeLinksetWorldAabb(scene, root)
        assertNotNull(aabb)
        aabb!!
        assertEquals(49f, aabb.min.x, 1e-3f)
        assertEquals(51f, aabb.max.x, 1e-3f)
        assertEquals(49f, aabb.min.y, 1e-3f)
        assertEquals(55f, aabb.max.y, 1e-3f) // child center at y=54, scale 2 -> maxY = 55
        assertEquals(24f, aabb.min.z, 1e-3f)
        assertEquals(26f, aabb.max.z, 1e-3f)
    }

    @Test
    fun promoteLinksetRootsDeduplicatesChildrenAndIgnoresAvatars() {
        val scene = SceneStore()
        val rootA = prim(localId = 10L)
        val childA = prim(localId = 11L, parentId = 10L)
        val rootB = prim(localId = 20L)
        val avatar = prim(localId = 30L, pcode = PCode.AVATAR)
        scene.putForTest(rootA)
        scene.putForTest(childA)
        scene.putForTest(rootB)
        scene.putForTest(avatar)

        val roots = PrimAlignSolver.promoteLinksetRoots(scene, listOf(11L, 10L, 30L, 20L))
        assertEquals(listOf(10L, 20L), roots.map { it.localId })
    }

    @Test
    fun flushAlignsRotatedAndMultiPrimLinksetsToMinCenterAndMax() {
        val scene = SceneStore()
        // Linkset 1: root at x=10, scale 2 -> [9, 11]
        val r1 = prim(localId = 1L, position = Vec3(10f, 10f, 20f), scale = Vec3(2f, 2f, 2f))
        // Linkset 2: root at x=20, scale 4 -> [18, 22], with child at local (+3, 0, 0) scale 2 -> [22, 24] => total [18, 24]
        val r2 = prim(localId = 2L, position = Vec3(20f, 10f, 20f), scale = Vec3(4f, 2f, 2f))
        val c2 = prim(localId = 3L, parentId = 2L, position = Vec3(3f, 0f, 0f), scale = Vec3(2f, 2f, 2f))
        scene.putForTest(r1)
        scene.putForTest(r2)
        scene.putForTest(c2)

        // Flush X MAX -> target max = 24. r1 currently has max=11, so delta = +13 -> target x = 23.
        val maxRes = PrimAlignSolver.solve(scene, listOf(1L, 3L), AlignMode.FLUSH, AlignAxis.X, AlignEdge.MAX)
        assertEquals(1, maxRes.moves.size)
        assertEquals(1L, maxRes.moves[0].localId)
        assertEquals(23f, maxRes.moves[0].targetPosition.x, 1e-3f)

        // Flush X MIN -> target min = 9. r2 currently has min=18, so delta = -9 -> target x = 11.
        val minRes = PrimAlignSolver.solve(scene, listOf(1L, 3L), AlignMode.FLUSH, AlignAxis.X, AlignEdge.MIN)
        assertEquals(1, minRes.moves.size)
        assertEquals(2L, minRes.moves[0].localId)
        assertEquals(11f, minRes.moves[0].targetPosition.x, 1e-3f)

        // Flush X CENTER -> selection bounds [9, 24], center = 16.5.
        // r1 center=10 -> delta=+6.5 -> x=16.5. r2 linkset center=(18+24)/2=21 -> delta=-4.5 -> x=15.5.
        val centerRes = PrimAlignSolver.solve(scene, listOf(1L, 3L), AlignMode.FLUSH, AlignAxis.X, AlignEdge.CENTER)
        val movesById = centerRes.moves.associateBy { it.localId }
        assertEquals(2, movesById.size)
        assertEquals(16.5f, movesById.getValue(1L).targetPosition.x, 1e-3f)
        assertEquals(15.5f, movesById.getValue(2L).targetPosition.x, 1e-3f)
    }

    @Test
    fun flushWithAnchorToLastRootKeepsAnchorStationary() {
        val scene = SceneStore()
        val r1 = prim(localId = 1L, position = Vec3(30f, 10f, 20f), scale = Vec3(2f, 2f, 2f)) // [29, 31]
        val r2 = prim(localId = 2L, position = Vec3(10f, 10f, 20f), scale = Vec3(2f, 2f, 2f)) // [9, 11] (anchor)
        scene.putForTest(r1)
        scene.putForTest(r2)

        val res = PrimAlignSolver.solve(
            scene = scene,
            selectedLocalIds = listOf(1L, 2L),
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
            anchorToLastRoot = true,
        )
        assertEquals(1, res.moves.size)
        assertEquals(1L, res.moves[0].localId)
        assertEquals(10f, res.moves[0].targetPosition.x, 1e-3f)
    }

    @Test
    fun stackPacksOverlappingCratesEdgeToEdgeAlongZWithoutOverlap() {
        val scene = SceneStore()
        // Three crates overlapping in XY and Z, heights 2, 4, 2
        val c1 = prim(localId = 1L, position = Vec3(100f, 100f, 21f), scale = Vec3(2f, 2f, 2f)) // z: [20, 22]
        val c2 = prim(localId = 2L, position = Vec3(100.5f, 100f, 23f), scale = Vec3(2f, 2f, 4f)) // z: [21, 25]
        val c3 = prim(localId = 3L, position = Vec3(100f, 100.5f, 24f), scale = Vec3(2f, 2f, 2f)) // z: [23, 25]
        scene.putForTest(c1)
        scene.putForTest(c2)
        scene.putForTest(c3)

        val res = PrimAlignSolver.solve(scene, listOf(1L, 2L, 3L), AlignMode.STACK, AlignAxis.Z, AlignEdge.MIN)
        val finalPos = mapOf(1L to c1.position, 2L to c2.position, 3L to c3.position).toMutableMap()
        for (m in res.moves) {
            finalPos[m.localId] = m.targetPosition
        }
        // c1 stays at z=21 [20, 22]
        // c2 packs flush on top: minZ=22 -> center z=24 [22, 26]
        // c3 packs flush on top of c2: minZ=26 -> center z=27 [26, 28]
        assertEquals(21f, finalPos.getValue(1L).z, 1e-3f)
        assertEquals(24f, finalPos.getValue(2L).z, 1e-3f)
        assertEquals(27f, finalPos.getValue(3L).z, 1e-3f)
    }

    @Test
    fun stackAllowsNonOverlappingPerpendicularFootprintsToShareBaseEdge() {
        val scene = SceneStore()
        // Two boxes far apart on X so they don't overlap in XY; stacking on Z MIN snaps both to min Z=20
        val b1 = prim(localId = 1L, position = Vec3(10f, 10f, 21f), scale = Vec3(2f, 2f, 2f)) // z: [20, 22]
        val b2 = prim(localId = 2L, position = Vec3(30f, 10f, 31f), scale = Vec3(2f, 2f, 2f)) // z: [30, 32]
        scene.putForTest(b1)
        scene.putForTest(b2)

        val res = PrimAlignSolver.solve(scene, listOf(1L, 2L), AlignMode.STACK, AlignAxis.Z, AlignEdge.MIN)
        assertEquals(1, res.moves.size)
        assertEquals(2L, res.moves[0].localId)
        assertEquals(21f, res.moves[0].targetPosition.z, 1e-3f)
    }

    @Test
    fun distributeSpacesThreeOrMoreLinksetsWithEqualGaps() {
        val scene = SceneStore()
        // Outer bounds on Y: [10, 12] and [28, 30] -> total span 20, sizes 2+2+2=6 -> equal gap = 7
        val a = prim(localId = 1L, position = Vec3(50f, 11f, 20f), scale = Vec3(2f, 2f, 2f)) // y: [10, 12]
        val b = prim(localId = 2L, position = Vec3(50f, 15f, 20f), scale = Vec3(2f, 2f, 2f)) // y: [14, 16]
        val c = prim(localId = 3L, position = Vec3(50f, 29f, 20f), scale = Vec3(2f, 2f, 2f)) // y: [28, 30]
        scene.putForTest(a)
        scene.putForTest(b)
        scene.putForTest(c)

        val res = PrimAlignSolver.solve(scene, listOf(1L, 2L, 3L), AlignMode.DISTRIBUTE, AlignAxis.Y, AlignEdge.CENTER)
        assertEquals(1, res.moves.size)
        assertEquals(2L, res.moves[0].localId)
        // New minY = 10 + 2 + 7 = 19 -> center y = 20 ([19, 21]), gap to c [28, 30] is 7
        assertEquals(20f, res.moves[0].targetPosition.y, 1e-3f)
    }

    @Test
    fun lockedObjectsAreSkippedAndReported() {
        val scene = SceneStore()
        val movable = prim(localId = 1L, position = Vec3(10f, 10f, 20f), scale = Vec3(2f, 2f, 2f))
        val locked = prim(localId = 2L, position = Vec3(30f, 10f, 20f), scale = Vec3(2f, 2f, 2f))
        scene.putForTest(movable)
        scene.putForTest(locked)

        val res = PrimAlignSolver.solve(
            scene = scene,
            selectedLocalIds = listOf(1L, 2L),
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MIN,
            isMovable = { it.localId != 2L },
        )
        assertEquals(1, res.eligibleLinksetCount)
        assertEquals(1, res.skippedLockedCount)
        assertEquals(2, res.totalLinksetCount)
        assertTrue(res.moves.none { it.localId == 2L })
        assertFalse(res.moves.any { it.localId == 2L })
    }

    @Test
    fun targetPositionsAreClampedToValidRegionBounds() {
        val scene = SceneStore()
        // Root at x=255 with child extending past 256, and another root at x=250
        val r1 = prim(localId = 1L, position = Vec3(250f, 10f, 20f), scale = Vec3(2f, 2f, 2f))
        val r2 = prim(localId = 2L, position = Vec3(255f, 10f, 20f), scale = Vec3(10f, 2f, 2f)) // maxX = 260
        scene.putForTest(r1)
        scene.putForTest(r2)

        val res = PrimAlignSolver.solve(
            scene = scene,
            selectedLocalIds = listOf(1L, 2L),
            mode = AlignMode.FLUSH,
            axis = AlignAxis.X,
            edge = AlignEdge.MAX,
        )
        assertEquals(1, res.moves.size)
        // Unclamped target would be 259, must be clamped to 256
        assertEquals(256f, res.moves[0].targetPosition.x, 1e-3f)
    }

    @Test
    fun extractLinksetSnapTargetsTransformsRotatedChildrenAndCustomPivots() {
        val scene = SceneStore()
        val root = prim(
            localId = 10L,
            position = Vec3(40f, 50f, 20f),
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.fromEulerDegrees(0f, 0f, 90f),
        )
        val child = prim(
            localId = 11L,
            parentId = 10L,
            position = Vec3(3f, 0f, 0f), // World center: (40, 53, 20)
            scale = Vec3(2f, 2f, 2f),
            rotation = Quat.IDENTITY,
        )
        scene.putForTest(root)
        scene.putForTest(child)

        val targets = PrimAlignSolver.extractLinksetSnapTargets(
            scene = scene,
            root = root,
            customRootLocalPivots = listOf(Vec3(0f, 2f, 0f)), // Rotates +90 deg Z to (-2, 0, 0) -> world (38, 50, 20)
        )
        assertTrue(targets.any { it.sourceLocalId == 10L && it.kind == GeometrySnapKind.VERTEX })
        assertTrue(targets.any { it.sourceLocalId == 11L && it.kind == GeometrySnapKind.FACE_CENTER && (it.position - Vec3(40f, 54f, 20f)).length() < 1e-3f })
        val pivot = targets.firstOrNull { it.kind == GeometrySnapKind.PIVOT }
        assertNotNull(pivot)
        assertEquals(38f, pivot!!.position.x, 1e-3f)
        assertEquals(50f, pivot.position.y, 1e-3f)
        assertEquals(20f, pivot.position.z, 1e-3f)
    }

    @Test
    fun solveGeometrySnapAlignSupportsTranslationFaceNormalOpposeMatchAndRegionClamping() {
        // Source box at (10, 10, 10) scale (2, 2, 2); top face center (10, 10, 11) with normal +Z.
        val sourceRoot = prim(localId = 1L, position = Vec3(10f, 10f, 10f), scale = Vec3(2f, 2f, 2f))
        val sourceTopFace = GeometrySnapTarget(
            kind = GeometrySnapKind.FACE_NORMAL,
            position = Vec3(10f, 10f, 11f),
            normal = Vec3(0f, 0f, 1f),
            sourceLocalId = 1L,
            faceIndex = 0,
        )
        // Destination wall face at (20, 10, 10) with normal +X.
        val destWallFace = GeometrySnapTarget(
            kind = GeometrySnapKind.FACE_NORMAL,
            position = Vec3(20f, 10f, 10f),
            normal = Vec3(1f, 0f, 0f),
            sourceLocalId = 2L,
            faceIndex = 2,
        )

        // OPPOSE: source normal (+Z) rotates to -X; rotated source face offset becomes (-1, 0, 0),
        // so root center must move to (21, 10, 10) so the mating face sits flush at (20, 10, 10).
        val opposeMove = PrimAlignSolver.solveGeometrySnapAlign(
            root = sourceRoot,
            sourceTarget = sourceTopFace,
            destinationTarget = destWallFace,
            faceNormalMode = FaceNormalAlignMode.OPPOSE,
        )
        assertNotNull(opposeMove)
        opposeMove!!
        val rotatedNormal = opposeMove.targetRotation.rotate(Vec3(0f, 0f, 1f))
        assertEquals(-1f, rotatedNormal.x, 1e-4f)
        assertEquals(0f, rotatedNormal.y, 1e-4f)
        assertEquals(0f, rotatedNormal.z, 1e-4f)
        assertEquals(21f, opposeMove.targetPosition.x, 1e-3f)
        assertEquals(10f, opposeMove.targetPosition.y, 1e-3f)
        assertEquals(10f, opposeMove.targetPosition.z, 1e-3f)

        // MATCH: source normal (+Z) rotates to +X; root center lands at (19, 10, 10).
        val matchMove = PrimAlignSolver.solveGeometrySnapAlign(
            root = sourceRoot,
            sourceTarget = sourceTopFace,
            destinationTarget = destWallFace,
            faceNormalMode = FaceNormalAlignMode.MATCH,
        )!!
        val matchedNormal = matchMove.targetRotation.rotate(Vec3(0f, 0f, 1f))
        assertEquals(1f, matchedNormal.x, 1e-4f)
        assertEquals(19f, matchMove.targetPosition.x, 1e-3f)

        // 180-degree anti-parallel normal alignment (normal +Z opposing +Z -> -Z) produces valid unit rotation.
        val flipDest = GeometrySnapTarget(
            kind = GeometrySnapKind.FACE_NORMAL,
            position = Vec3(10f, 10f, 15f),
            normal = Vec3(0f, 0f, 1f),
            sourceLocalId = 3L,
            faceIndex = 0,
        )
        val flipMove = PrimAlignSolver.solveGeometrySnapAlign(
            root = sourceRoot,
            sourceTarget = sourceTopFace,
            destinationTarget = flipDest,
            faceNormalMode = FaceNormalAlignMode.OPPOSE,
        )!!
        val flippedNormal = flipMove.targetRotation.rotate(Vec3(0f, 0f, 1f))
        assertEquals(-1f, flippedNormal.z, 1e-4f)
        assertEquals(16f, flipMove.targetPosition.z, 1e-3f)

        // Region bounds clamping and locked root skipping.
        val nearEdgeDest = GeometrySnapTarget(GeometrySnapKind.VERTEX, Vec3(260f, -5f, 5000f))
        val clamped = PrimAlignSolver.solveGeometrySnapAlign(
            root = sourceRoot,
            sourceTarget = GeometrySnapTarget(GeometrySnapKind.PIVOT, sourceRoot.position),
            destinationTarget = nearEdgeDest,
            faceNormalMode = FaceNormalAlignMode.NONE,
        )!!
        assertEquals(256f, clamped.targetPosition.x, 1e-3f)
        assertEquals(0f, clamped.targetPosition.y, 1e-3f)
        assertEquals(4096f, clamped.targetPosition.z, 1e-3f)

        assertNull(
            PrimAlignSolver.solveGeometrySnapAlign(
                root = sourceRoot,
                sourceTarget = sourceTopFace,
                destinationTarget = destWallFace,
                isMovable = { false },
            ),
        )
    }

    @Test
    fun solveNearestSnapAlignSnapsLinksetFacesWithinRadius() {
        val scene = SceneStore()
        // Destination box centered at (10, 10, 10), scale 2 -> +X face center at (11, 10, 10).
        val dest = prim(localId = 1L, position = Vec3(10f, 10f, 10f), scale = Vec3(2f, 2f, 2f))
        // Source box centered at (12.15, 10, 10), scale 2 -> -X face center at (11.15, 10, 10), 0.15m away.
        val src = prim(localId = 2L, position = Vec3(12.15f, 10f, 10f), scale = Vec3(2f, 2f, 2f))
        scene.putForTest(dest)
        scene.putForTest(src)

        val move = PrimAlignSolver.solveNearestSnapAlign(
            scene = scene,
            sourceLocalId = 2L,
            destinationLocalIds = listOf(1L),
            snapRadius = 0.25f,
            sourceKinds = setOf(GeometrySnapKind.FACE_CENTER),
            destinationKinds = setOf(GeometrySnapKind.FACE_CENTER),
            faceNormalMode = FaceNormalAlignMode.OPPOSE,
        )
        assertNotNull(move)
        assertEquals(2L, move!!.localId)
        // Moving source center from 12.15 to 12.0 brings its -X face flush onto dest's +X face at x=11.0.
        assertEquals(12f, move.targetPosition.x, 1e-3f)
        assertEquals(10f, move.targetPosition.y, 1e-3f)
        assertEquals(10f, move.targetPosition.z, 1e-3f)
    }
}
