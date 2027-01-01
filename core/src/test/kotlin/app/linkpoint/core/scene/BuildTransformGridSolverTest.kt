package app.linkpoint.core.scene

import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class BuildTransformGridSolverTest {

    @Test
    fun coordinateFrameNextCyclesWorldLocalReference() {
        assertEquals(BuildCoordinateFrame.LOCAL, BuildCoordinateFrame.WORLD.next())
        assertEquals(BuildCoordinateFrame.REFERENCE, BuildCoordinateFrame.LOCAL.next())
        assertEquals(BuildCoordinateFrame.WORLD, BuildCoordinateFrame.REFERENCE.next())
    }

    @Test
    fun worldLocalAndReferenceFrameConversionsRoundTrip() {
        val objPos = Vec3(128.5f, 96.0f, 24.2f)
        val objRot = Quat.fromEulerDegrees(0f, 0f, 37f)
        val refPos = Vec3(100.0f, 80.0f, 20.0f)
        val refRot = Quat.fromEulerDegrees(15f, -20f, 60f)

        val worldBasis = BuildTransformGridSolver.resolveFrameBasis(
            frame = BuildCoordinateFrame.WORLD,
            objectPosition = objPos,
            objectRotation = objRot,
        )
        assertEquals(Vec3.ZERO, worldBasis.origin)
        assertEquals(Quat.IDENTITY, worldBasis.rotation)

        val localBasis = BuildTransformGridSolver.resolveFrameBasis(
            frame = BuildCoordinateFrame.LOCAL,
            objectPosition = objPos,
            objectRotation = objRot,
        )
        val worldPoint = Vec3(131.2f, 99.4f, 27.8f)
        val localPoint = BuildTransformGridSolver.worldToFramePosition(worldPoint, localBasis)
        val backFromLocal = BuildTransformGridSolver.frameToWorldPosition(localPoint, localBasis)
        assertVec3Equals(worldPoint, backFromLocal, 1e-4f)

        val refBasis = BuildTransformGridSolver.resolveFrameBasis(
            frame = BuildCoordinateFrame.REFERENCE,
            objectPosition = objPos,
            objectRotation = objRot,
            referencePosition = refPos,
            referenceRotation = refRot,
        )
        val refPoint = BuildTransformGridSolver.worldToFramePosition(worldPoint, refBasis)
        val backFromRef = BuildTransformGridSolver.frameToWorldPosition(refPoint, refBasis)
        assertVec3Equals(worldPoint, backFromRef, 1e-4f)

        val frameDelta = BuildTransformGridSolver.worldToFrameDelta(Vec3(2f, -3f, 4f), refBasis)
        val backDelta = BuildTransformGridSolver.frameToWorldDelta(frameDelta, refBasis)
        assertVec3Equals(Vec3(2f, -3f, 4f), backDelta, 1e-4f)

        val frameRot = BuildTransformGridSolver.worldToFrameRotation(objRot, refBasis)
        val backRot = BuildTransformGridSolver.frameToWorldRotation(frameRot, refBasis)
        val testVec = Vec3(1f, 2f, 3f)
        assertVec3Equals(objRot.rotate(testVec), backRot.rotate(testVec), 1e-4f)
    }

    @Test
    fun gridQuantizationSubUnitSnappingAndRotationStep() {
        val standard = BuildGridSettings(
            snapEnabled = true,
            gridUnitMeters = 0.25f,
            snapToSubUnits = false,
            rotationStepDegrees = 15f,
            decimalPrecision = 3,
        )
        assertEquals(0.25f, standard.effectiveLinearStepMeters, 1e-6f)
        assertEquals(1.25f, BuildTransformGridSolver.snapScalar(1.19f, standard), 1e-6f)
        assertEquals(1.0f, BuildTransformGridSolver.snapScalar(1.11f, standard), 1e-6f)

        val subUnit = standard.copy(snapToSubUnits = true)
        assertEquals(0.125f, subUnit.effectiveLinearStepMeters, 1e-6f)
        assertEquals(1.125f, BuildTransformGridSolver.snapScalar(1.14f, subUnit), 1e-6f)

        val snappedRot = BuildTransformGridSolver.snapRotationDegrees(Vec3(7.6f, 22.4f, 38.0f), standard)
        assertVec3Equals(Vec3(15f, 15f, 45f), snappedRot, 1e-4f)

        val disabled = standard.copy(snapEnabled = false)
        assertEquals(1.19f, BuildTransformGridSolver.snapScalar(1.19f, disabled), 1e-6f)
        assertVec3Equals(Vec3(7.6f, 22.4f, 38.0f), BuildTransformGridSolver.snapRotationDegrees(Vec3(7.6f, 22.4f, 38.0f), disabled), 1e-6f)
    }

    @Test
    fun settingsSanitizationClampsToFirestormBounds() {
        val raw = BuildGridSettings(
            gridUnitMeters = 12.0f,
            rotationStepDegrees = 400.0f,
            decimalPrecision = 99,
        ).sanitized()
        assertEquals(BuildGridSettings.MAX_GRID_UNIT_METERS, raw.gridUnitMeters, 1e-6f)
        assertEquals(BuildGridSettings.MAX_ROTATION_STEP_DEGREES, raw.rotationStepDegrees, 1e-6f)
        assertEquals(BuildGridSettings.MAX_DECIMAL_PRECISION, raw.decimalPrecision)

        val low = BuildGridSettings(
            gridUnitMeters = -1.0f,
            rotationStepDegrees = 0.0f,
            decimalPrecision = -2,
        ).sanitized()
        assertEquals(BuildGridSettings.MIN_GRID_UNIT_METERS, low.gridUnitMeters, 1e-6f)
        assertEquals(BuildGridSettings.MIN_ROTATION_STEP_DEGREES, low.rotationStepDegrees, 1e-6f)
        assertEquals(BuildGridSettings.MIN_DECIMAL_PRECISION, low.decimalPrecision)
    }

    @Test
    fun nudgingRotatedWallAlongLocalXMovesExactlyByGridUnitWithoutDrift() {
        val startPos = Vec3(128.5f, 96.0f, 24.2f)
        val rot37 = Quat.fromEulerDegrees(0f, 0f, 37f)
        val settings = BuildGridSettings(
            frame = BuildCoordinateFrame.LOCAL,
            snapEnabled = true,
            gridUnitMeters = 0.25f,
            snapToSubUnits = false,
        )
        val localBasis = BuildTransformGridSolver.resolveFrameBasis(
            frame = BuildCoordinateFrame.LOCAL,
            objectPosition = startPos,
            objectRotation = rot37,
        )
        val moved = BuildTransformGridSolver.nudgePositionAlongFrameAxis(
            worldPosition = startPos,
            axis = TransformAxis.X,
            direction = 1,
            basis = localBasis,
            stepMeters = 0.1f,
            settings = settings,
        )
        val rad = 37.0 * PI / 180.0
        val expected = Vec3(
            x = startPos.x + (0.25 * cos(rad)).toFloat(),
            y = startPos.y + (0.25 * sin(rad)).toFloat(),
            z = startPos.z,
        )
        assertVec3Equals(expected, moved, 1e-4f)
    }

    @Test
    fun singleSideStretchOffsetsCenterAlongActiveFrameKeepingOppositeFaceAnchored() {
        val pos = Vec3(10.0f, 20.0f, 5.0f)
        val rot90Z = Quat.fromEulerDegrees(0f, 0f, 90f)
        val currentScale = Vec3(2.0f, 1.0f, 1.0f)
        val targetScale = Vec3(4.0f, 1.0f, 1.0f)

        // Stretch Both Sides ON: center does not move.
        val bothSides = BuildTransformGridSolver.computeStretchTransform(
            currentPosition = pos,
            currentScale = currentScale,
            targetScale = targetScale,
            objectRotation = rot90Z,
            frame = BuildCoordinateFrame.LOCAL,
            stretchBothSides = true,
        )
        assertVec3Equals(pos, bothSides.position, 1e-5f)
        assertVec3Equals(Vec3.ZERO, bothSides.positionOffset, 1e-5f)

        // Stretch Both Sides OFF in LOCAL frame (rotated 90 deg around Z):
        // Local +X points along World +Y, so lengthening X by +2m shifts center by +1m in World Y.
        val singleSideLocal = BuildTransformGridSolver.computeStretchTransform(
            currentPosition = pos,
            currentScale = currentScale,
            targetScale = targetScale,
            objectRotation = rot90Z,
            frame = BuildCoordinateFrame.LOCAL,
            stretchBothSides = false,
        )
        assertVec3Equals(Vec3(10.0f, 21.0f, 5.0f), singleSideLocal.position, 1e-4f)
        // Verify opposite (-X local) face world position stayed at (10, 19, 5):
        val oldMinFace = pos + rot90Z.rotate(Vec3(-currentScale.x * 0.5f, 0f, 0f))
        val newMinFace = singleSideLocal.position + rot90Z.rotate(Vec3(-targetScale.x * 0.5f, 0f, 0f))
        assertVec3Equals(oldMinFace, newMinFace, 1e-4f)
    }

    @Test
    fun stretchTexturesScalesDefaultMappedFacesAndSkipsPlanarFaces() {
        val texId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        val defaultFace = FaceAppearance(
            textureId = texId,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1.0f,
            repeatV = 2.0f,
            glow = 0f,
            texGen = FaceAppearance.TEX_GEN_DEFAULT,
            materialId = matId,
            hasMedia = true,
        )
        val planarFace = defaultFace.copy(
            repeatU = 0.5f,
            repeatV = 0.5f,
            texGen = FaceAppearance.TEX_GEN_PLANAR,
        )
        val entry = TextureEntry(defaultFace, mapOf(1 to planarFace))

        val stretched = BuildTransformGridSolver.computeStretchedTextureEntry(
            entry = entry,
            previousScale = Vec3(2.0f, 1.0f, 1.0f),
            nextScale = Vec3(4.0f, 1.0f, 1.0f),
            faceCount = 6,
        )
        // Face 0 (+Z top): U along X (2x), V along Y (1x)
        assertEquals(2.0f, stretched.face(0).repeatU, 1e-4f)
        assertEquals(2.0f, stretched.face(0).repeatV, 1e-4f)
        assertTrue(stretched.face(0).hasMedia)
        assertEquals(matId, stretched.face(0).materialId)

        // Face 1 (+Y north): Planar mapped -> untouched!
        assertEquals(0.5f, stretched.face(1).repeatU, 1e-4f)
        assertEquals(0.5f, stretched.face(1).repeatV, 1e-4f)
        assertEquals(FaceAppearance.TEX_GEN_PLANAR, stretched.face(1).texGen)

        // Face 2 (+X east): U along Y (1x), V along Z (1x)
        assertEquals(1.0f, stretched.face(2).repeatU, 1e-4f)
        assertEquals(2.0f, stretched.face(2).repeatV, 1e-4f)

        // Face 3 (-Y south): U along X (2x), V along Z (1x)
        assertEquals(2.0f, stretched.face(3).repeatU, 1e-4f)
        assertEquals(2.0f, stretched.face(3).repeatV, 1e-4f)
        assertFalse(stretched.face(3).texGen == FaceAppearance.TEX_GEN_PLANAR)
    }

    @Test
    fun extractPrimSnapTargetsCoversRotatedBoxVerticesEdgesFacesNormalsAndCustomPivots() {
        val boxMesh = PrimVolume.build(PrimParams())
        val pos = Vec3(10f, 20f, 5f)
        val rot90Z = Quat.fromEulerDegrees(0f, 0f, 90f)
        val scale = Vec3(4f, 2f, 2f) // After +90 deg Z: X span is [-1, +1] -> [9, 11], Y span is [-2, +2] -> [18, 22], Z is [4, 6]
        val targets = BuildTransformGridSolver.extractPrimSnapTargets(
            mesh = boxMesh,
            position = pos,
            rotation = rot90Z,
            scale = scale,
            sourceLocalId = 42L,
            customLocalPivots = listOf(Vec3(1f, 0f, 0f)), // Rotates to world (10, 21, 5)
        )

        val vertices = targets.filter { it.kind == GeometrySnapKind.VERTEX }
        val edges = targets.filter { it.kind == GeometrySnapKind.EDGE_MIDPOINT }
        val faceCenters = targets.filter { it.kind == GeometrySnapKind.FACE_CENTER }
        val faceNormals = targets.filter { it.kind == GeometrySnapKind.FACE_NORMAL }
        val pivots = targets.filter { it.kind == GeometrySnapKind.PIVOT }

        // Corner (9, 18, 4) and opposite corner (11, 22, 6) must be present.
        assertTrue(vertices.any { (it.position - Vec3(9f, 18f, 4f)).length() < 1e-3f })
        assertTrue(vertices.any { (it.position - Vec3(11f, 22f, 6f)).length() < 1e-3f })
        // Top-east edge midpoint at (11, 20, 6) must be present.
        assertTrue(edges.any { (it.position - Vec3(11f, 20f, 6f)).length() < 1e-3f })
        // All 6 faces have face centers and face normals.
        assertEquals(6, faceCenters.size)
        assertEquals(6, faceNormals.size)
        // Local +X face (faceIndex 2) rotated +90 deg Z points along +Y with center (10, 22, 5).
        val plusYFace = faceNormals.first { it.faceIndex == 2 }
        assertVec3Equals(Vec3(10f, 22f, 5f), plusYFace.position, 1e-3f)
        assertNotNull(plusYFace.normal)
        assertVec3Equals(Vec3(0f, 1f, 0f), plusYFace.normal!!, 1e-3f)
        // Custom local pivot (1, 0, 0) rotated +90 deg Z lands at (10, 21, 5).
        assertEquals(1, pivots.size)
        assertVec3Equals(Vec3(10f, 21f, 5f), pivots[0].position, 1e-3f)
        assertTrue(targets.all { it.sourceLocalId == 42L })
    }

    @Test
    fun extractPrimSnapTargetsSkipsDegenerateTrianglesAndFallsBackToAabbWhenMeshUnavailable() {
        // Mesh with one valid triangle in z=0 and one degenerate zero-area triangle.
        val mixedFace = MeshFace(
            faceIndex = 0,
            positions = floatArrayOf(
                0f, 0f, 0f,
                1f, 0f, 0f,
                0f, 1f, 0f,
                5f, 5f, 5f, // Collinear / zero-area triangle
                5f, 5f, 5f,
                6f, 6f, 6f,
            ),
            normals = FloatArray(18),
            uvs = FloatArray(12),
            indices = intArrayOf(0, 1, 2, 3, 4, 5),
        )
        val targets = BuildTransformGridSolver.extractPrimSnapTargets(
            mesh = PrimMesh(listOf(mixedFace)),
            position = Vec3.ZERO,
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
            enabledKinds = setOf(GeometrySnapKind.FACE_CENTER, GeometrySnapKind.FACE_NORMAL),
        )
        assertEquals(2, targets.size)
        val centerTarget = targets.first { it.kind == GeometrySnapKind.FACE_CENTER }
        assertVec3Equals(Vec3(1f / 3f, 1f / 3f, 0f), centerTarget.position, 1e-4f)
        assertVec3Equals(Vec3(0f, 0f, 1f), centerTarget.normal!!, 1e-4f)

        // Null mesh falls back to WorldAabb corners (8), edge midpoints (12), face centers (6), face normals (6), and pivot (1).
        val fallback = BuildTransformGridSolver.extractPrimSnapTargets(
            mesh = null,
            position = Vec3(2f, 4f, 6f),
            rotation = Quat.IDENTITY,
            scale = Vec3(2f, 2f, 2f),
        )
        assertEquals(8, fallback.count { it.kind == GeometrySnapKind.VERTEX })
        assertEquals(12, fallback.count { it.kind == GeometrySnapKind.EDGE_MIDPOINT })
        assertEquals(6, fallback.count { it.kind == GeometrySnapKind.FACE_CENTER })
        assertEquals(6, fallback.count { it.kind == GeometrySnapKind.FACE_NORMAL })
        assertEquals(1, fallback.count { it.kind == GeometrySnapKind.PIVOT })
    }

    @Test
    fun findNearestSnapTargetRespectsRadiusAndBreaksTiesDeterministically() {
        val pivot = GeometrySnapTarget(GeometrySnapKind.PIVOT, Vec3(1f, 0f, 0f), sourceLocalId = 1L)
        val faceCenter = GeometrySnapTarget(GeometrySnapKind.FACE_CENTER, Vec3(1f, 0f, 0f), Vec3(0f, 0f, 1f), sourceLocalId = 1L, faceIndex = 0)
        val vertexRight = GeometrySnapTarget(GeometrySnapKind.VERTEX, Vec3(1f, 0f, 0f), sourceLocalId = 2L)
        val vertexLeft = GeometrySnapTarget(GeometrySnapKind.VERTEX, Vec3(-1f, 0f, 0f), sourceLocalId = 3L)

        // Outside snap radius -> null
        assertNull(
            BuildTransformGridSolver.findNearestSnapTarget(
                queryPoint = Vec3.ZERO,
                candidates = listOf(pivot, faceCenter, vertexRight, vertexLeft),
                snapRadius = 0.5f,
            ),
        )

        // At equal distance 1.0m from origin: VERTEX beats FACE_CENTER/PIVOT, and (-1,0,0) beats (1,0,0) by X coordinate.
        val match = BuildTransformGridSolver.findNearestSnapTarget(
            queryPoint = Vec3.ZERO,
            candidates = listOf(pivot, faceCenter, vertexRight, vertexLeft),
            snapRadius = 1.5f,
        )
        assertNotNull(match)
        assertEquals(vertexLeft, match!!.target)
        assertEquals(1.0f, match.distance, 1e-5f)

        // Filtering to FACE_CENTER and PIVOT at identical position: FACE_CENTER beats PIVOT by kind ordinal.
        val kindTie = BuildTransformGridSolver.findNearestSnapTarget(
            queryPoint = Vec3(1f, 0f, 0f),
            candidates = listOf(pivot, faceCenter),
            snapRadius = 0.5f,
            allowedKinds = setOf(GeometrySnapKind.FACE_CENTER, GeometrySnapKind.PIVOT),
        )
        assertNotNull(kindTie)
        assertEquals(faceCenter, kindTie!!.target)
    }

    @Test
    fun selectionFilterSettingsSanitizeDistanceBoundsAndDefaults() {
        val defaults = BuildGridSettings()
        assertFalse(defaults.selectOwnedOnly)
        assertFalse(defaults.selectMovableOnly)
        assertTrue(defaults.limitSelectDistance)
        assertEquals(128.0f, defaults.maxSelectDistanceMeters, 1e-6f)
        assertTrue(defaults.hasActiveSelectionFilters)
        assertFalse(defaults.copy(limitSelectDistance = false).hasActiveSelectionFilters)

        val high = BuildGridSettings(maxSelectDistanceMeters = 999f).sanitized()
        assertEquals(BuildGridSettings.MAX_MAX_SELECT_DISTANCE_METERS, high.maxSelectDistanceMeters, 1e-6f)

        val low = BuildGridSettings(maxSelectDistanceMeters = 0.1f).sanitized()
        assertEquals(BuildGridSettings.MIN_MAX_SELECT_DISTANCE_METERS, low.maxSelectDistanceMeters, 1e-6f)

        val nan = BuildGridSettings(maxSelectDistanceMeters = Float.NaN).sanitized()
        assertEquals(BuildGridSettings.DEFAULT_MAX_SELECT_DISTANCE_METERS, nan.maxSelectDistanceMeters, 1e-6f)
    }

    @Test
    fun selectionFilterEvaluatorEnforcesOwnershipMovabilityAndDistance() {
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val avatarPos = Vec3(100f, 100f, 20f)

        val myPrimId = UUID(0L, 101L)
        val otherPrimId = UUID(0L, 102L)
        val myPrim = SimObject(
            localId = 101L,
            fullId = myPrimId,
            ownerId = selfId,
            position = Vec3(110f, 100f, 20f),
        )
        val otherPrim = SimObject(
            localId = 102L,
            fullId = otherPrimId,
            ownerId = otherId,
            position = Vec3(105f, 100f, 20f),
        )
        val farPrim = SimObject(
            localId = 103L,
            fullId = UUID(0L, 103L),
            ownerId = selfId,
            position = Vec3(240f, 100f, 20f),
        )

        val ownedOnly = BuildGridSettings(selectOwnedOnly = true, limitSelectDistance = false)
        // Ownership resolved from SimObject.ownerId fallback when ObjectInspectInfo is absent.
        val myEval = BuildSelectionFilterEvaluator.evaluate(myPrim, ownedOnly, selfId, null, avatarPos)
        assertTrue(myEval.allowed)
        assertTrue(myEval.needsPropertiesRequest)

        val otherEval = BuildSelectionFilterEvaluator.evaluate(otherPrim, ownedOnly, selfId, null, avatarPos)
        assertFalse(otherEval.allowed)
        assertEquals(BuildSelectionRejectReason.NOT_OWNED, otherEval.rejectReason)

        // Cached ObjectInspectInfo.ownerId overrides missing SimObject.ownerId.
        val unknownOwnerPrim = myPrim.copy(ownerId = null)
        val cachedMine = ObjectInspectInfo(
            objectId = myPrimId,
            ownerId = selfId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
        )
        assertTrue(
            BuildSelectionFilterEvaluator.evaluate(unknownOwnerPrim, ownedOnly, selfId, cachedMine, avatarPos).allowed,
        )

        // Movable-only rejects locked owned prims and uncached non-owned prims.
        val movableOnly = BuildGridSettings(selectMovableOnly = true, limitSelectDistance = false)
        val lockedMine = cachedMine.copy(ownerMask = ObjectPermissionsLogic.PERM_COPY)
        val lockedEval = BuildSelectionFilterEvaluator.evaluate(myPrim, movableOnly, selfId, lockedMine, avatarPos)
        assertFalse(lockedEval.allowed)
        assertEquals(BuildSelectionRejectReason.NOT_MOVABLE, lockedEval.rejectReason)

        val uncachedOtherEval = BuildSelectionFilterEvaluator.evaluate(otherPrim, movableOnly, selfId, null, avatarPos)
        assertFalse(uncachedOtherEval.allowed)
        assertEquals(BuildSelectionRejectReason.NOT_MOVABLE, uncachedOtherEval.rejectReason)
        assertTrue(uncachedOtherEval.needsPropertiesRequest)

        val everyoneMovableOther = ObjectInspectInfo(
            objectId = otherPrimId,
            ownerId = otherId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            everyoneMask = ObjectPermissionsLogic.PERM_MOVE,
        )
        assertTrue(
            BuildSelectionFilterEvaluator.evaluate(otherPrim, movableOnly, selfId, everyoneMovableOther, avatarPos).allowed,
        )

        val groupMovableOther = ObjectInspectInfo(
            objectId = otherPrimId,
            ownerId = otherId,
            groupId = groupId,
            ownerMask = ObjectPermissionsLogic.PERM_ALL,
            groupMask = ObjectPermissionsLogic.PERM_MOVE,
        )
        assertFalse(
            BuildSelectionFilterEvaluator.evaluate(otherPrim, movableOnly, selfId, groupMovableOther, avatarPos, isGroupMember = false).allowed,
        )
        assertTrue(
            BuildSelectionFilterEvaluator.evaluate(otherPrim, movableOnly, selfId, groupMovableOther, avatarPos, isGroupMember = true).allowed,
        )

        // Distance limit rejects prims beyond maxSelectDistanceMeters and allows when disabled.
        val limitedDist = BuildGridSettings(limitSelectDistance = true, maxSelectDistanceMeters = 128f)
        val farEval = BuildSelectionFilterEvaluator.evaluate(farPrim, limitedDist, selfId, cachedMine, avatarPos)
        assertFalse(farEval.allowed)
        assertEquals(BuildSelectionRejectReason.OUT_OF_RANGE, farEval.rejectReason)

        val unlimitedDist = limitedDist.copy(limitSelectDistance = false)
        assertTrue(BuildSelectionFilterEvaluator.evaluate(farPrim, unlimitedDist, selfId, cachedMine, avatarPos).allowed)
    }

    @Test
    fun worldPickerCandidateFilterSkipsFilteredPrimAndHitsEligiblePrimBehindIt() {
        val selfId = UUID.randomUUID()
        val otherId = UUID.randomUUID()
        val scene = SceneStore()
        val frontOther = SimObject(
            localId = 201L,
            fullId = UUID(0L, 201L),
            ownerId = otherId,
            position = Vec3(5f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        val backMine = SimObject(
            localId = 202L,
            fullId = UUID(0L, 202L),
            ownerId = selfId,
            position = Vec3(10f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
        )
        scene.putForTest(frontOther)
        scene.putForTest(backMine)

        val ray = Ray3(origin = Vec3(0f, 0f, 0f), dir = Vec3(1f, 0f, 0f))
        val unfiltered = WorldPicker.pick(ray = ray, scene = scene)
        assertNotNull(unfiltered)
        assertEquals(frontOther.localId, unfiltered!!.obj.localId)

        val settings = BuildGridSettings(selectOwnedOnly = true, limitSelectDistance = true, maxSelectDistanceMeters = 50f)
        val filtered = WorldPicker.pick(
            ray = ray,
            scene = scene,
            candidateFilter = { candidate ->
                BuildSelectionFilterEvaluator.isSelectable(
                    obj = candidate,
                    settings = settings,
                    selfAgentId = selfId,
                    inspectInfo = null,
                    originPosition = ray.origin,
                    objectPosition = candidate.position,
                )
            },
        )
        assertNotNull(filtered)
        assertEquals(backMine.localId, filtered!!.obj.localId)
    }

    @Test
    fun displayOverlayTogglesDefaultOffAndSurviveSanitization() {
        val defaults = BuildGridSettings()
        assertFalse(defaults.showLightRadius)
        assertFalse(defaults.showHiddenSelection)

        val enabled = defaults.copy(
            showLightRadius = true,
            showHiddenSelection = true,
            gridUnitMeters = 99f,
        ).sanitized()
        assertTrue(enabled.showLightRadius)
        assertTrue(enabled.showHiddenSelection)
        assertEquals(BuildGridSettings.MAX_GRID_UNIT_METERS, enabled.gridUnitMeters, 1e-6f)
    }

    @Test
    fun editAxisAtRootDefaultsOffAndSurvivesSanitization() {
        val defaults = BuildGridSettings()
        assertFalse(defaults.editAxisAtRoot)

        val enabled = defaults.copy(
            editAxisAtRoot = true,
            gridUnitMeters = 99f,
        ).sanitized()
        assertTrue(enabled.editAxisAtRoot)
        assertEquals(BuildGridSettings.MAX_GRID_UNIT_METERS, enabled.gridUnitMeters, 1e-6f)
    }

    private fun assertVec3Equals(expected: Vec3, actual: Vec3, eps: Float) {
        assertEquals("x mismatch", expected.x, actual.x, eps)
        assertEquals("y mismatch", expected.y, actual.y, eps)
        assertEquals("z mismatch", expected.z, actual.z, eps)
    }
}
