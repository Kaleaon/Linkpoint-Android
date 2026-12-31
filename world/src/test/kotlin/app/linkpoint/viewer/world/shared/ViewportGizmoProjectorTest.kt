package app.linkpoint.viewer.world.shared

import android.view.MotionEvent
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.PrimAlignSolver
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldAabb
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
import kotlin.math.sqrt

class ViewportGizmoProjectorTest {

    private val defaultCamera = CameraPose(
        eye = Vec3(0f, -6f, 2f),
        center = Vec3(0f, 0f, 1f),
        up = Vec3(0f, 0f, 1f),
    )

    @Test
    fun projectBuildGizmoWorldAndLocalFramesProjectAllThreeAxes() {
        val rot90Z = Quat(0f, 0f, sin(PI / 4.0).toFloat(), cos(PI / 4.0).toFloat())
        val worldGizmo = ViewportGizmoProjector.projectBuildGizmo(
            pivotWorld = Vec3(0f, 0f, 1f),
            pivotRotation = rot90Z,
            mode = GizmoMode.TRANSLATE,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            locked = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        )
        assertTrue(worldGizmo.active)
        assertEquals(3, worldGizmo.handles.size)
        val worldX = worldGizmo.handles.first { it.axis == GizmoAxis.X }
        assertEquals(1f, worldX.worldAxisDir.x, 1e-4f)
        assertEquals(0f, worldX.worldAxisDir.y, 1e-4f)

        val localGizmo = ViewportGizmoProjector.projectBuildGizmo(
            pivotWorld = Vec3(0f, 0f, 1f),
            pivotRotation = rot90Z,
            mode = GizmoMode.TRANSLATE,
            coordFrame = GizmoCoordFrame.LOCAL,
            snapEnabled = false,
            locked = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        )
        val localX = localGizmo.handles.first { it.axis == GizmoAxis.X }
        assertEquals(0f, localX.worldAxisDir.x, 1e-4f)
        assertEquals(1f, localX.worldAxisDir.y, 1e-4f)
    }

    @Test
    fun projectBuildGizmoRotateModeGeneratesArcPolylines() {
        val state = ViewportGizmoProjector.projectBuildGizmo(
            pivotWorld = Vec3(0f, 0f, 1f),
            pivotRotation = Quat.IDENTITY,
            mode = GizmoMode.ROTATE,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = true,
            locked = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        )
        assertTrue(state.active)
        assertEquals(3, state.handles.size)
        for (handle in state.handles) {
            assertTrue("Rotation handle must contain arc polyline points", handle.arcPoints.size >= 16)
        }
    }

    @Test
    fun projectPoserGizmoEmitsJointPinsAndRotationArcsFromAvatarPose() {
        val avatarPose = AvatarRig.computePose(avatarScaleZ = 1.8f)
        val state = ViewportGizmoProjector.projectPoserGizmo(
            avatarWorldPos = Vec3(0f, 0f, 1f),
            avatarWorldRot = Quat.IDENTITY,
            avatarPose = avatarPose,
            boneGroup = PoseBoneGroup.HEAD_SPINE,
            selectedBoneName = "mHead",
            overriddenBones = setOf("mHead"),
            snapEnabled = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        )
        assertTrue(state.active)
        assertTrue(state.isPoserMode)
        assertEquals(PoseBoneGroup.HEAD_SPINE.joints.size, state.jointPins.size)
        assertTrue(state.jointPins.first { it.boneName == "mHead" }.selected)
        assertTrue(state.jointPins.first { it.boneName == "mHead" }.hasOverride)
        assertEquals(3, state.handles.size)
        assertTrue(state.handles.all { it.arcPoints.size >= 16 })
    }

    @Test
    fun solveRayAxisParameterRecoversExactTranslationAlongAxis() {
        val pivot = Vec3(10f, 20f, 5f)
        val axisDir = Vec3(1f, 0f, 0f)
        val rayAtStart = Ray3(origin = Vec3(10f, 15f, 5f), dir = Vec3(0f, 1f, 0f))
        val rayAtPlusTwo = Ray3(origin = Vec3(12.5f, 15f, 5f), dir = Vec3(0f, 1f, 0f))

        val t0 = ViewportGizmoProjector.solveRayAxisParameter(rayAtStart, pivot, axisDir)
        val t1 = ViewportGizmoProjector.solveRayAxisParameter(rayAtPlusTwo, pivot, axisDir)

        assertNotNull(t0)
        assertNotNull(t1)
        assertEquals(0f, t0!!, 1e-4f)
        assertEquals(2.5f, t1!!, 1e-4f)
    }

    @Test
    fun solveRayPlaneAngleDegRecoversExactSignedRotationAroundPlaneNormal() {
        val pivot = Vec3(0f, 0f, 0f)
        val normal = Vec3(0f, 0f, 1f)
        val refTangent = Vec3(1f, 0f, 0f)

        val ray0 = Ray3(origin = Vec3(2f, 0f, 5f), dir = Vec3(0f, 0f, -1f))
        val ray90 = Ray3(origin = Vec3(0f, 2f, 5f), dir = Vec3(0f, 0f, -1f))
        val rayNeg45 = Ray3(origin = Vec3(2f, -2f, 5f), dir = Vec3(0f, 0f, -1f))

        assertEquals(0f, ViewportGizmoProjector.solveRayPlaneAngleDeg(ray0, pivot, normal, refTangent)!!, 1e-3f)
        assertEquals(90f, ViewportGizmoProjector.solveRayPlaneAngleDeg(ray90, pivot, normal, refTangent)!!, 1e-3f)
        assertEquals(-45f, ViewportGizmoProjector.solveRayPlaneAngleDeg(rayNeg45, pivot, normal, refTangent)!!, 1e-3f)
        assertEquals(90f, ViewportGizmoProjector.shortestAngleDeltaDeg(170f, -100f), 1e-3f)
    }

    @Test
    fun computeScaleRatioAndApplyAxisScaleRespectBoundsAndSnap() {
        val ratio = ViewportGizmoProjector.computeScaleRatio(deltaMeters = 0.5f, handleLengthMeters = 1.0f)
        assertEquals(1.5f, ratio, 1e-4f)

        val scaled = ViewportGizmoProjector.applyAxisScale(
            baseScale = Vec3(1f, 2f, 3f),
            axis = GizmoAxis.X,
            ratio = ratio,
            snapStep = 0.25f,
        )
        assertEquals(1.5f, scaled.x, 1e-4f)
        assertEquals(2f, scaled.y, 1e-4f)
        assertEquals(3f, scaled.z, 1e-4f)

        val clampedMax = ViewportGizmoProjector.applyAxisScale(
            baseScale = Vec3(50f, 1f, 1f),
            axis = GizmoAxis.X,
            ratio = 2f,
        )
        assertEquals(ViewportGizmoProjector.MAX_PRIM_SCALE_METERS, clampedMax.x, 1e-4f)

        val clampedMin = ViewportGizmoProjector.applyAxisScale(
            baseScale = Vec3(0.02f, 1f, 1f),
            axis = GizmoAxis.X,
            ratio = 0.05f,
        )
        assertEquals(ViewportGizmoProjector.MIN_PRIM_SCALE_METERS, clampedMin.x, 1e-4f)
    }

    @Test
    fun quantizeSnapAndZeroCrossingBehaveDeterministically() {
        val q1 = ViewportGizmoProjector.quantizeSnap(0.38f, 0.25f)
        assertEquals(0.5f, q1.value, 1e-4f)
        assertEquals(2, q1.stepIndex)

        val qZero = ViewportGizmoProjector.quantizeSnap(-0.05f, 0.25f)
        assertEquals(0f, qZero.value, 1e-4f)
        assertEquals(0, qZero.stepIndex)

        assertTrue(ViewportGizmoProjector.crossedZero(-2f, 1f))
        assertTrue(ViewportGizmoProjector.crossedZero(3f, 0f))
        assertFalse(ViewportGizmoProjector.crossedZero(0f, 2f))
        assertFalse(ViewportGizmoProjector.crossedZero(2f, 5f))
    }

    @Test
    fun hitTestEnforcesFinger48dpMinimumAndTighterStylusRadius() {
        val density = 2f
        val fingerRadius = ViewportGizmoProjector.hitRadiusPx(MotionEvent.TOOL_TYPE_FINGER, density)
        val stylusRadius = ViewportGizmoProjector.hitRadiusPx(MotionEvent.TOOL_TYPE_STYLUS, density)
        assertTrue("Finger radius must be >= 48dp", fingerRadius >= 48f * density)
        assertTrue("Stylus radius must be tighter than finger radius", stylusRadius < fingerRadius)

        val state = ViewportGizmoProjector.projectBuildGizmo(
            pivotWorld = Vec3(0f, 0f, 1f),
            pivotRotation = Quat.IDENTITY,
            mode = GizmoMode.TRANSLATE,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            locked = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = density,
        )
        val xHandle = state.handles.first { it.axis == GizmoAxis.X }
        // Point 35dp away from X tip: inside finger 48dp radius, outside stylus 22dp radius.
        val offsetPx = 35f * density
        val fingerHit = ViewportGizmoProjector.hitTestHandle(state, xHandle.tipX + offsetPx, xHandle.tipY, fingerRadius)
        val stylusHit = ViewportGizmoProjector.hitTestHandle(state, xHandle.tipX + offsetPx, xHandle.tipY, stylusRadius)
        val miss = ViewportGizmoProjector.hitTestHandle(state, 10f, 10f, fingerRadius)

        assertEquals(GizmoHandleId.Axis(GizmoAxis.X), fingerHit)
        assertNull(stylusHit)
        assertNull(miss)
    }

    @Test
    fun projectMeasureGizmoComputesEuclideanAndLocalFrameDeltas() {
        val rot90Z = Quat(0f, 0f, sin(PI / 4.0).toFloat(), cos(PI / 4.0).toFloat())
        val pointA = Vec3(0f, 0f, 1f)
        val pointB = Vec3(1.5f, 2.0f, 2.0f)
        val expectedDistance = sqrt(1.5f * 1.5f + 2.0f * 2.0f + 1.0f * 1.0f)

        val worldState = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = pointA,
            pointBWorld = pointB,
            linksetBounds = emptyList(),
            selectedBaseWorld = null,
            pivotRotation = rot90Z,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            showAvatarSilhouette = false,
            avatarHeightMeters = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        )
        assertTrue(worldState.active)
        assertEquals(GizmoMode.MEASURE, worldState.mode)
        assertTrue(worldState.handles.isEmpty())
        val worldRuler = worldState.measureState?.ruler
        assertNotNull(worldRuler)
        assertTrue(worldRuler!!.hasSegment)
        assertEquals(expectedDistance, worldRuler.totalMeters, 1e-4f)
        assertEquals(1.5f, worldRuler.deltaX, 1e-4f)
        assertEquals(2.0f, worldRuler.deltaY, 1e-4f)
        assertEquals(1.0f, worldRuler.deltaZ, 1e-4f)
        assertNotNull(worldRuler.endTickAStart)
        assertNotNull(worldRuler.endTickBEnd)

        val localState = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = pointA,
            pointBWorld = pointB,
            linksetBounds = emptyList(),
            selectedBaseWorld = null,
            pivotRotation = rot90Z,
            coordFrame = GizmoCoordFrame.LOCAL,
            snapEnabled = false,
            showAvatarSilhouette = false,
            avatarHeightMeters = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        )
        val localRuler = localState.measureState?.ruler
        assertNotNull(localRuler)
        assertEquals(expectedDistance, localRuler!!.totalMeters, 1e-4f)
        // Rotating (+1.5, +2.0, +1.0) by inverse of +90 deg Z maps +Y -> +X and +X -> -Y.
        assertEquals(2.0f, localRuler.deltaX, 1e-3f)
        assertEquals(-1.5f, localRuler.deltaY, 1e-3f)
        assertEquals(1.0f, localRuler.deltaZ, 1e-3f)
    }

    @Test
    fun computeAabbClearanceSpansComputesFaceToFaceGapsAndHandlesOverlaps() {
        val boxA = WorldAabb(min = Vec3(0f, 0f, 0f), max = Vec3(1f, 1f, 1f))
        val boxB = WorldAabb(min = Vec3(3f, 0f, 0f), max = Vec3(4f, 1f, 1f))
        val singleAxis = ViewportGizmoProjector.computeAabbClearanceSpans(1L, boxA, 2L, boxB)
        assertEquals(1, singleAxis.size)
        assertEquals(GizmoAxis.X, singleAxis.first().axis)
        assertEquals(2.0f, singleAxis.first().gapMeters, 1e-4f)
        assertEquals(1.0f, singleAxis.first().startWorld.x, 1e-4f)
        assertEquals(3.0f, singleAxis.first().endWorld.x, 1e-4f)

        // Separated on both X (1.5m) and Z (2.5m): emits both axis clearance spans.
        val boxHigh = WorldAabb(min = Vec3(2.5f, 0f, 3.5f), max = Vec3(3.5f, 1f, 4.5f))
        val multiAxis = ViewportGizmoProjector.computeAabbClearanceSpans(1L, boxA, 3L, boxHigh)
        assertEquals(2, multiAxis.size)
        assertEquals(1.5f, multiAxis.first { it.axis == GizmoAxis.X }.gapMeters, 1e-4f)
        assertEquals(2.5f, multiAxis.first { it.axis == GizmoAxis.Z }.gapMeters, 1e-4f)

        // Overlapping AABBs produce no clearance gap.
        val overlapping = WorldAabb(min = Vec3(0.5f, 0.5f, 0.5f), max = Vec3(1.5f, 1.5f, 1.5f))
        assertTrue(ViewportGizmoProjector.computeAabbClearanceSpans(1L, boxA, 4L, overlapping).isEmpty())

        // Verify rotated linkset bounds via PrimAlignSolver.computeLinksetWorldAabb.
        val scene = SceneStore()
        val rot45Z = Quat(0f, 0f, sin(PI / 8.0).toFloat(), cos(PI / 8.0).toFloat())
        val p1 = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1f),
            rotation = rot45Z,
            scale = Vec3(2f, 2f, 1f),
        )
        val p2 = SimObject(
            localId = 2L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(4f, 0f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        scene.putForTest(p1)
        scene.putForTest(p2)
        val aabb1 = PrimAlignSolver.computeLinksetWorldAabb(scene, p1)!!
        val aabb2 = PrimAlignSolver.computeLinksetWorldAabb(scene, p2)!!
        val rotatedSpans = ViewportGizmoProjector.computeAabbClearanceSpans(1L, aabb1, 2L, aabb2)
        assertEquals(1, rotatedSpans.size)
        // Rotated 2x2 box half-extent along X is sqrt(2) ~= 1.4142; box2 min X is 3.5 -> gap ~= 2.0858.
        val expectedGap = 3.5f - sqrt(2f)
        assertEquals(expectedGap, rotatedSpans.first().gapMeters, 1e-3f)
    }

    @Test
    fun projectMeasureGizmoAvatarSilhouetteScalesWithPresetsAndFlagsLowClearance() {
        assertEquals(2.0f, ViewportGizmoProjector.nextAvatarHeightPreset(1.8f), 1e-4f)
        assertEquals(2.2f, ViewportGizmoProjector.nextAvatarHeightPreset(2.0f), 1e-4f)
        assertEquals(1.8f, ViewportGizmoProjector.nextAvatarHeightPreset(2.2f), 1e-4f)

        val screenHeights = ViewportGizmoProjector.AVATAR_HEIGHT_PRESETS_METERS.map { preset ->
            val state = ViewportGizmoProjector.projectMeasureGizmo(
                pointAWorld = Vec3(0f, 0f, 0f),
                pointBWorld = null,
                linksetBounds = emptyList(),
                selectedBaseWorld = null,
                pivotRotation = Quat.IDENTITY,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = false,
                showAvatarSilhouette = true,
                avatarHeightMeters = preset,
                pose = defaultCamera,
                fovDegrees = 60f,
                nearPlane = 0.1f,
                farPlane = 256f,
                width = 1080,
                height = 1920,
                density = 2f,
            )
            val silhouette = state.measureState?.avatarSilhouette
            assertNotNull(silhouette)
            assertEquals(preset, silhouette!!.heightMeters, 1e-4f)
            silhouette.screenHeightPx
        }
        assertTrue("2.0m silhouette must project taller than 1.8m", screenHeights[1] > screenHeights[0])
        assertTrue("2.2m silhouette must project taller than 2.0m", screenHeights[2] > screenHeights[1])

        // Vertical ruler delta 1.5m vs 2.0m avatar height -> insufficient clearance.
        val lowRuler = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = Vec3(0f, 0f, 0f),
            pointBWorld = Vec3(0f, 0f, 1.5f),
            linksetBounds = emptyList(),
            selectedBaseWorld = null,
            pivotRotation = Quat.IDENTITY,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            showAvatarSilhouette = true,
            avatarHeightMeters = 2.0f,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        ).measureState?.avatarSilhouette!!
        assertTrue(lowRuler.clearanceInsufficient)
        assertEquals(1.5f, lowRuler.measuredVerticalClearanceMeters!!, 1e-4f)

        // Vertical Z clearance span 1.9m between floor and ceiling slabs: insufficient for 2.0m, sufficient for 1.8m.
        val floorAabb = WorldAabb(min = Vec3(-1f, -1f, -0.5f), max = Vec3(1f, 1f, 0f))
        val ceilingAabb = WorldAabb(min = Vec3(-1f, -1f, 1.9f), max = Vec3(1f, 1f, 2.4f))
        val tightFor20 = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = null,
            pointBWorld = null,
            linksetBounds = listOf(1L to floorAabb, 2L to ceilingAabb),
            selectedBaseWorld = Vec3(0f, 0f, 0f),
            pivotRotation = Quat.IDENTITY,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            showAvatarSilhouette = true,
            avatarHeightMeters = 2.0f,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        ).measureState?.avatarSilhouette!!
        assertTrue(tightFor20.clearanceInsufficient)

        val clearFor18 = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = null,
            pointBWorld = null,
            linksetBounds = listOf(1L to floorAabb, 2L to ceilingAabb),
            selectedBaseWorld = Vec3(0f, 0f, 0f),
            pivotRotation = Quat.IDENTITY,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            showAvatarSilhouette = true,
            avatarHeightMeters = 1.8f,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
        ).measureState?.avatarSilhouette!!
        assertFalse(clearFor18.clearanceInsufficient)
    }

    @Test
    fun hitTestHandleSupportsMeasurePinsWithFingerAndStylusRadii() {
        val density = 2f
        val fingerRadius = ViewportGizmoProjector.hitRadiusPx(MotionEvent.TOOL_TYPE_FINGER, density)
        val stylusRadius = ViewportGizmoProjector.hitRadiusPx(MotionEvent.TOOL_TYPE_STYLUS, density)
        val state = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = Vec3(-1f, 0f, 1f),
            pointBWorld = Vec3(1f, 0f, 1f),
            linksetBounds = emptyList(),
            selectedBaseWorld = null,
            pivotRotation = Quat.IDENTITY,
            coordFrame = GizmoCoordFrame.WORLD,
            snapEnabled = false,
            showAvatarSilhouette = false,
            avatarHeightMeters = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = density,
        )
        val ruler = state.measureState?.ruler!!
        val pinA = ruler.pointA!!
        val pinB = ruler.pointB!!
        val offsetPx = 35f * density

        assertEquals(
            GizmoHandleId.MeasurePin(MeasurePinId.POINT_A),
            ViewportGizmoProjector.hitTestHandle(state, pinA.screenX - offsetPx, pinA.screenY, fingerRadius),
        )
        assertNull(
            ViewportGizmoProjector.hitTestHandle(state, pinA.screenX - offsetPx, pinA.screenY, stylusRadius),
        )
        assertEquals(
            GizmoHandleId.MeasurePin(MeasurePinId.POINT_B),
            ViewportGizmoProjector.hitTestHandle(state, pinB.screenX, pinB.screenY, stylusRadius),
        )
        assertNull(ViewportGizmoProjector.hitTestHandle(state, 10f, 10f, fingerRadius))
    }

    @Test
    fun projectBuildGizmoReferenceFrameUsesReferenceRotationAndFallsBackToWorld() {
        val refRot90Z = Quat(0f, 0f, sin(PI / 4.0).toFloat(), cos(PI / 4.0).toFloat())
        val refGizmo = ViewportGizmoProjector.projectBuildGizmo(
            pivotWorld = Vec3(0f, 0f, 1f),
            pivotRotation = Quat.IDENTITY,
            mode = GizmoMode.TRANSLATE,
            coordFrame = GizmoCoordFrame.REFERENCE,
            snapEnabled = false,
            locked = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
            referenceRotation = refRot90Z,
        )
        assertTrue(refGizmo.active)
        assertEquals(GizmoCoordFrame.REFERENCE, refGizmo.coordFrame)
        val refX = refGizmo.handles.first { it.axis == GizmoAxis.X }
        assertEquals(0f, refX.worldAxisDir.x, 1e-4f)
        assertEquals(1f, refX.worldAxisDir.y, 1e-4f)

        val fallbackGizmo = ViewportGizmoProjector.projectBuildGizmo(
            pivotWorld = Vec3(0f, 0f, 1f),
            pivotRotation = refRot90Z,
            mode = GizmoMode.TRANSLATE,
            coordFrame = GizmoCoordFrame.REFERENCE,
            snapEnabled = false,
            locked = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
            referenceRotation = null,
        )
        val fallbackX = fallbackGizmo.handles.first { it.axis == GizmoAxis.X }
        assertEquals(1f, fallbackX.worldAxisDir.x, 1e-4f)
        assertEquals(0f, fallbackX.worldAxisDir.y, 1e-4f)
    }

    @Test
    fun projectMeasureGizmoReferenceFrameTransformsDeltasAndFallsBackToWorld() {
        val refRot90Z = Quat(0f, 0f, sin(PI / 4.0).toFloat(), cos(PI / 4.0).toFloat())
        val refMeasure = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = Vec3(0f, 0f, 1f),
            pointBWorld = Vec3(0f, 2f, 1f),
            linksetBounds = emptyList(),
            selectedBaseWorld = null,
            pivotRotation = Quat.IDENTITY,
            coordFrame = GizmoCoordFrame.REFERENCE,
            snapEnabled = false,
            showAvatarSilhouette = false,
            avatarHeightMeters = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
            referenceRotation = refRot90Z,
        )
        val refRuler = refMeasure.measureState?.ruler!!
        assertEquals(2f, refRuler.deltaX, 1e-3f)
        assertEquals(0f, refRuler.deltaY, 1e-3f)
        assertEquals(0f, refRuler.deltaZ, 1e-3f)

        val fallbackMeasure = ViewportGizmoProjector.projectMeasureGizmo(
            pointAWorld = Vec3(0f, 0f, 1f),
            pointBWorld = Vec3(0f, 2f, 1f),
            linksetBounds = emptyList(),
            selectedBaseWorld = null,
            pivotRotation = refRot90Z,
            coordFrame = GizmoCoordFrame.REFERENCE,
            snapEnabled = false,
            showAvatarSilhouette = false,
            avatarHeightMeters = ViewportGizmoProjector.DEFAULT_AVATAR_HEIGHT_METERS,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
            referenceRotation = null,
        )
        val fallbackRuler = fallbackMeasure.measureState?.ruler!!
        assertEquals(0f, fallbackRuler.deltaX, 1e-3f)
        assertEquals(2f, fallbackRuler.deltaY, 1e-3f)
    }

    @Test
    fun gizmoCoordFrameMapsAllBuildCoordinateFrames() {
        assertEquals(GizmoCoordFrame.WORLD, GizmoCoordFrame.fromBuildCoordinateFrame(BuildCoordinateFrame.WORLD))
        assertEquals(GizmoCoordFrame.LOCAL, GizmoCoordFrame.fromBuildCoordinateFrame(BuildCoordinateFrame.LOCAL))
        assertEquals(GizmoCoordFrame.REFERENCE, GizmoCoordFrame.fromBuildCoordinateFrame(BuildCoordinateFrame.REFERENCE))
    }

    @Test
    fun projectPoserGizmoInIkModeEmitsAndHitTestsFourLimbEffectors() {
        val avatarPose = AvatarRig.computePose(avatarScaleZ = 1.8f)
        val state = ViewportGizmoProjector.projectPoserGizmo(
            avatarWorldPos = Vec3(0f, 0f, 1f),
            avatarWorldRot = Quat.IDENTITY,
            avatarPose = avatarPose,
            boneGroup = PoseBoneGroup.LEFT_ARM,
            selectedBoneName = "mWristLeft",
            overriddenBones = emptySet(),
            snapEnabled = false,
            pose = defaultCamera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
            density = 2f,
            ikMode = true,
            groundedFeet = setOf(IkLimb.LEFT_LEG),
        )
        assertTrue(state.active)
        assertTrue(state.poserIkMode)
        assertEquals(4, state.ikEffectors.size)
        val leftFoot = state.ikEffectors.first { it.limb == IkLimb.LEFT_LEG }
        val rightArm = state.ikEffectors.first { it.limb == IkLimb.RIGHT_ARM }
        assertTrue(leftFoot.grounded)
        assertFalse(rightArm.grounded)

        val hitRadius = ViewportGizmoProjector.hitRadiusPx(MotionEvent.TOOL_TYPE_STYLUS, 2f)
        val hit = ViewportGizmoProjector.hitTestHandle(state, rightArm.screenX, rightArm.screenY, hitRadius)
        assertEquals(GizmoHandleId.IkEffector(rightArm.limb, rightArm.boneName, rightArm.displayName), hit)
    }
}
