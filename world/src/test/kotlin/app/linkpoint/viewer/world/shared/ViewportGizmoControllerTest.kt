package app.linkpoint.viewer.world.shared

import android.view.MotionEvent
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarRig
import app.linkpoint.core.scene.BoneRotationDeg
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.IkLimb
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PoseBoneGroup
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.WorldGizmoHaptic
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

class ViewportGizmoControllerTest {

    private val camera = CameraPose(
        eye = Vec3(10f, 4f, 2f),
        center = Vec3(10f, 10f, 1f),
        up = Vec3(0f, 0f, 1f),
    )

    private fun updateDefaultFrame(controller: ViewportGizmoController) {
        controller.updateFrame(
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            viewportWidth = 1080,
            viewportHeight = 1920,
            nowNanos = 1_000_000L,
            destroyed = false,
            cubemapPoseOverride = null,
            stereoPreviewEnabled = false,
            lastStereoEyes = null,
        )
    }

    @Test
    fun buildStudioTranslateDragStreamsThrottledUpdatesAndCommitsFinalWithHaptics() {
        val scene = SceneStore()
        val obj = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        scene.putForTest(obj)

        var nowMs = 1_000L
        val applied = mutableListOf<Triple<List<GizmoBuildTransformUpdate>, Boolean, Map<Long, Vec3>>>()
        val haptics = mutableListOf<WorldGizmoHaptic>()
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { null },
            clockMs = { nowMs },
            networkThrottleMs = 50L,
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, before -> applied += Triple(updates, isFinal, before) },
                onHapticEvent = { haptics += it },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = true,
                gridSnapMeters = 0.25f,
                selectedLocalIds = listOf(42L),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val state = controller.gizmoState.value
        assertTrue(state.active)
        val xHandle = state.handles.first { it.axis == GizmoAxis.X }

        // Grab X handle.
        assertTrue(controller.onGizmoGrabDown(xHandle.tipX, xHandle.tipY, MotionEvent.TOOL_TYPE_FINGER))
        assertEquals(WorldGizmoHaptic.AxisSelect, haptics.first())

        // Drag right along X; first move sends immediately, second move 10ms later is throttled.
        controller.onGizmoGrabMove(xHandle.tipX + 120f, xHandle.tipY)
        nowMs += 10L
        controller.onGizmoGrabMove(xHandle.tipX + 200f, xHandle.tipY)
        assertEquals("Second move within 50ms throttle window should not emit a network update", 1, applied.size)
        assertFalse(applied.first().second)

        // Release always commits final transform with pre-drag beforePositions snapshot.
        nowMs += 10L
        controller.onGizmoGrabUp(xHandle.tipX + 240f, xHandle.tipY)
        assertEquals(2, applied.size)
        val (finalUpdates, isFinal, beforePositions) = applied.last()
        assertTrue(isFinal)
        assertEquals(Vec3(10f, 10f, 1f), beforePositions[42L])
        val movedPos = finalUpdates.first().position!!
        assertTrue("Object should have translated along +X", movedPos.x > 10.2f)
        assertNull(controller.gizmoState.value.activeHandle)
        assertNull(controller.gizmoState.value.deltaLabel)
        assertTrue("Snap crossing should emit GizmoSnapDetent", haptics.any { it is WorldGizmoHaptic.SnapDetent })
    }

    @Test
    fun buildStudioLockedObjectRejectsGizmoGrab() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 99L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 10f, 1f),
            ),
        )
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                isObjectLocked = true,
                selectedLocalIds = listOf(99L),
            ),
        )
        updateDefaultFrame(controller)
        val xHandle = controller.gizmoState.value.handles.first { it.axis == GizmoAxis.X }
        assertFalse(controller.onGizmoGrabDown(xHandle.tipX, xHandle.tipY, MotionEvent.TOOL_TYPE_FINGER))
    }

    @Test
    fun poserModeSelectsJointPinAndDragsClampedRotationArc() {
        val scene = SceneStore()
        val avatar = SimObject(
            localId = 7L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = Vec3(10f, 10f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(avatar)

        val selectedBones = mutableListOf<String>()
        val poseDrags = mutableListOf<Triple<String, BoneRotationDeg, Boolean>>()
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { 7L },
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onPoserSelectBone = { selectedBones += it },
                onPoserBoneDrag = { bone, rot, isFinal -> poseDrags += Triple(bone, rot, isFinal) },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.AVATAR_POSER,
                poserGroup = PoseBoneGroup.HEAD_SPINE,
                selectedBoneName = "mHead",
                avatarPoseState = AvatarPoseState(enabled = true),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        // Tap mChest pin to switch active bone.
        val chestPin = controller.gizmoState.value.jointPins.first { it.boneName == "mChest" }
        assertTrue(controller.onGizmoGrabDown(chestPin.screenX, chestPin.screenY, MotionEvent.TOOL_TYPE_STYLUS))
        assertEquals(listOf("mChest"), selectedBones)

        // Grab an arc point on the newly selected bone and drag, then release.
        val arcHandle = controller.gizmoState.value.handles.first()
        val startPt = arcHandle.arcPoints.first()
        val midPt = arcHandle.arcPoints[arcHandle.arcPoints.size / 4]
        assertTrue(controller.onGizmoGrabDown(startPt.first, startPt.second, MotionEvent.TOOL_TYPE_STYLUS))
        controller.onGizmoGrabMove(midPt.first, midPt.second)
        controller.onGizmoGrabUp(midPt.first, midPt.second)

        assertTrue(poseDrags.any { !it.third })
        assertTrue(poseDrags.last().third)
        val finalRot = poseDrags.last().second
        assertTrue(finalRot.pitchDeg in -120f..120f)
        assertTrue(finalRot.yawDeg in -120f..120f)
        assertTrue(finalRot.rollDeg in -120f..120f)
    }

    @Test
    fun stylusHoverHighlightsHandleAndClearsOnExit() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 10f, 1f),
            ),
        )
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(10L),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)
        val xHandle = controller.gizmoState.value.handles.first { it.axis == GizmoAxis.X }

        val hovered = controller.onStylusHover(MotionEvent.ACTION_HOVER_MOVE, xHandle.tipX, xHandle.tipY)
        assertNotNull(hovered)
        assertEquals(GizmoHandleId.Axis(GizmoAxis.X), controller.gizmoState.value.hoveredHandle)

        val exited = controller.onStylusHover(MotionEvent.ACTION_HOVER_EXIT, xHandle.tipX, xHandle.tipY)
        assertNull(exited)
        assertNull(controller.gizmoState.value.hoveredHandle)
    }

    @Test
    fun measureModeStaysActiveWithoutSelectionAndHidesTransformHandles() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 10f, 1f),
            ),
        )
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.MEASURE,
                selectedLocalIds = emptyList(),
                density = 2f,
            ),
        )
        assertTrue("Configured mode must gate input before the camera frame arrives", controller.isMeasureMode)
        updateDefaultFrame(controller)

        val measureState = controller.gizmoState.value
        assertTrue(measureState.active)
        assertEquals(GizmoMode.MEASURE, measureState.mode)
        assertTrue(measureState.handles.isEmpty())
        assertNotNull(measureState.measureState)

        // Switching back to TRANSLATE with a selected prim restores transform handles.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                selectedLocalIds = listOf(10L),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)
        assertFalse(controller.isMeasureMode)
        val translateState = controller.gizmoState.value
        assertTrue(translateState.active)
        assertEquals(3, translateState.handles.size)
        assertNull(translateState.measureState)
    }

    @Test
    fun enteringMeasureDuringDetentSuppressesLateTransformCallbackAndRelease() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 42L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 10f, 1f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        var nowMs = 1_000L
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { null },
            clockMs = { nowMs },
            networkThrottleMs = 50L,
        )
        val config = ViewportGizmoConfig(
            kind = ViewportGizmoKind.BUILD_STUDIO,
            mode = GizmoMode.TRANSLATE,
            snapEnabled = true,
            gridSnapMeters = 0.25f,
            selectedLocalIds = listOf(42L),
            density = 2f,
        )
        var modeSwitched = false
        val applied = mutableListOf<List<GizmoBuildTransformUpdate>>()
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, _, _ -> applied += updates },
                onHapticEvent = { event ->
                    if (event is WorldGizmoHaptic.SnapDetent) {
                        controller.configure(config.copy(mode = GizmoMode.MEASURE))
                        modeSwitched = true
                    }
                },
            ),
        )
        controller.configure(config)
        updateDefaultFrame(controller)
        val handle = controller.gizmoState.value.handles.first { it.axis == GizmoAxis.X }
        assertTrue(controller.onGizmoGrabDown(handle.tipX, handle.tipY, MotionEvent.TOOL_TYPE_FINGER))
        // The first move seeds the snap cursor and emits a legitimate Translate update.
        controller.onGizmoGrabMove(handle.tipX + 120f, handle.tipY)
        assertEquals(1, applied.size)
        assertFalse(modeSwitched)
        nowMs += 60L // The next crossing is eligible for an immediate network update.
        controller.onGizmoGrabMove(handle.tipX + 240f, handle.tipY)
        assertTrue("Detent must switch configuration before the pending callback", modeSwitched)
        assertTrue(controller.isMeasureMode)
        val positionAtModeEntry = scene.get(42L)?.position
        controller.onGizmoGrabUp(handle.tipX + 300f, handle.tipY)
        assertEquals("No additional transform callback may escape into Measure", 1, applied.size)
        assertEquals(positionAtModeEntry, scene.get(42L)?.position)
    }

    @Test
    fun measureModeComputesMultiSelectClearanceSpansViaLinksetAabb() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 1L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(8.5f, 10f, 1f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 2L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(11.5f, 10f, 1f),
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.MEASURE,
                selectedLocalIds = listOf(1L, 2L),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val spans = controller.gizmoState.value.measureState?.clearanceSpans.orEmpty()
        assertEquals(1, spans.size)
        assertEquals(GizmoAxis.X, spans.first().axis)
        assertEquals(2.0f, spans.first().gapMeters, 1e-3f)
    }

    @Test
    fun measurePinDragIsReadOnlyWorksOnLockedObjectsAndSupportsSnapAndCancel() {
        val scene = SceneStore()
        val initialPrimPos = Vec3(10f, 10f, 1f)
        scene.putForTest(
            SimObject(
                localId = 42L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = initialPrimPos,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val appliedTransforms = mutableListOf<List<GizmoBuildTransformUpdate>>()
        val pinDrags = mutableListOf<Triple<MeasurePinId, Vec3, Boolean>>()
        val haptics = mutableListOf<WorldGizmoHaptic>()
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, _, _ -> appliedTransforms += updates },
                onMeasurePinDrag = { pin, point, isFinal -> pinDrags += Triple(pin, point, isFinal) },
                onHapticEvent = { haptics += it },
            ),
        )
        val startA = Vec3(9.5f, 10f, 1f)
        val startB = Vec3(10.5f, 10f, 1f)
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.MEASURE,
                snapEnabled = true,
                gridSnapMeters = 0.25f,
                isObjectLocked = true,
                selectedLocalIds = listOf(42L),
                density = 2f,
                measurePointA = startA,
                measurePointB = startB,
            ),
        )
        updateDefaultFrame(controller)

        val pinA = controller.gizmoState.value.measureState?.ruler?.pointA!!
        assertTrue(
            "Measure pin drag must succeed even on locked objects",
            controller.onGizmoGrabDown(pinA.screenX, pinA.screenY, MotionEvent.TOOL_TYPE_FINGER),
        )
        assertEquals(WorldGizmoHaptic.AxisSelect, haptics.first())

        controller.onGizmoGrabMove(pinA.screenX - 180f, pinA.screenY)
        controller.onGizmoGrabUp(pinA.screenX - 200f, pinA.screenY)

        assertTrue("Expected live drag updates", pinDrags.any { it.first == MeasurePinId.POINT_A && !it.third })
        assertTrue("Expected final drag commit", pinDrags.last().first == MeasurePinId.POINT_A && pinDrags.last().third)
        assertTrue("Snapped drag should emit SnapDetent", haptics.any { it is WorldGizmoHaptic.SnapDetent })
        assertTrue("Measure mode must never emit prim transform updates", appliedTransforms.isEmpty())
        assertEquals("SceneStore prim position must remain untouched", initialPrimPos, scene.get(42L)?.position)

        // Re-grab and cancel should restore the pre-drag point of the second drag.
        pinDrags.clear()
        val updatedPinA = controller.gizmoState.value.measureState?.ruler?.pointA!!
        assertTrue(controller.onGizmoGrabDown(updatedPinA.screenX, updatedPinA.screenY, MotionEvent.TOOL_TYPE_FINGER))
        controller.onGizmoGrabMove(updatedPinA.screenX + 150f, updatedPinA.screenY)
        controller.onGizmoGrabCancel()
        assertEquals(updatedPinA.worldPoint, pinDrags.last().second)
        assertFalse(pinDrags.last().third)
        assertTrue(appliedTransforms.isEmpty())
    }

    @Test
    fun lightRadiusSphereProjectsThreeOrthogonalRingsAndSkipsInvalidRadius() {
        val scene = SceneStore()
        val validLight = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 12f, 1f),
            scale = Vec3(1f, 1f, 1f),
            light = LightParams(
                colorR = 0.95f,
                colorG = 0.65f,
                colorB = 0.2f,
                intensity = 0.9f,
                radius = 3.5f,
                falloff = 0.75f,
                cutoff = 0f,
            ),
        )
        val zeroRadiusLight = SimObject(
            localId = 102L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(12f, 12f, 1f),
            scale = Vec3(1f, 1f, 1f),
            light = LightParams.DEFAULT.copy(radius = 0f),
        )
        val nanRadiusLight = SimObject(
            localId = 103L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(8f, 12f, 1f),
            scale = Vec3(1f, 1f, 1f),
            light = LightParams.DEFAULT.copy(radius = Float.NaN),
        )
        scene.putForTest(validLight)
        scene.putForTest(zeroRadiusLight)
        scene.putForTest(nanRadiusLight)

        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(101L, 102L, 103L),
                buildMultiSelectMode = true,
                showLightRadius = true,
                showHiddenSelection = false,
            ),
        )
        updateDefaultFrame(controller)

        val state = controller.gizmoState.value
        assertTrue(state.active)
        assertEquals(1, state.lightRadiusSpheres.size)
        val sphere = state.lightRadiusSpheres.first()
        assertEquals(101L, sphere.localId)
        assertEquals(3.5f, sphere.radiusMeters, 1e-4f)
        assertEquals(0.95f, sphere.colorR, 1e-4f)
        assertEquals(3, sphere.rings.size)
        assertTrue(sphere.rings.all { it.points.size >= 10 })
        assertNotNull(sphere.labelScreenX)
        assertNotNull(sphere.labelScreenY)
        assertTrue(state.hiddenSelectionOutlines.isEmpty())
    }

    @Test
    fun lightRadiusSphereNearPlaneClippingSplitsContoursCleanly() {
        val sphere = ViewportGizmoProjector.projectLightRadiusSphere(
            localId = 201L,
            centerWorld = Vec3(10f, 6f, 1f),
            light = LightParams.DEFAULT.copy(radius = 10f),
            pose = camera,
            fovDegrees = 60f,
            nearPlane = 0.1f,
            farPlane = 256f,
            width = 1080,
            height = 1920,
        )
        assertNotNull(sphere)
        assertTrue("Expected at least one clipped ring crossing near plane", sphere!!.rings.any { !it.closed })
        for (ring in sphere.rings) {
            assertTrue(ring.points.size >= 2)
            assertTrue(ring.points.all { (x, y) -> x.isFinite() && y.isFinite() })
        }
    }

    @Test
    fun multiPrimLinksetProjectsChildLightAndHiddenSelectionWireframeEdgesWithBounds() {
        val scene = SceneStore()
        val root = SimObject(
            localId = 301L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 11f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1.5f, 1.0f, 2.0f),
        )
        val childLight = SimObject(
            localId = 302L,
            fullId = UUID.randomUUID(),
            parentId = 301L,
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 1.2f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.4f, 0.4f, 0.4f),
            light = LightParams.DEFAULT.copy(radius = 5f),
        )
        scene.putForTest(root)
        scene.putForTest(childLight)

        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(301L),
                showLightRadius = true,
                showHiddenSelection = true,
            ),
        )
        updateDefaultFrame(controller)

        val state = controller.gizmoState.value
        assertEquals(listOf(302L), state.lightRadiusSpheres.map { it.localId })
        assertEquals(setOf(301L, 302L), state.hiddenSelectionOutlines.map { it.localId }.toSet())
        for (outline in state.hiddenSelectionOutlines) {
            assertEquals("Full visible OBB should project 12 edges", 12, outline.edges.size)
        }

        // Verify Edit Linked mode restricts overlays to the explicitly selected prim.
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = listOf(301L),
                buildEditLinkedMode = true,
                showLightRadius = true,
                showHiddenSelection = true,
            ),
        )
        updateDefaultFrame(controller)
        val editLinkedState = controller.gizmoState.value
        assertTrue(editLinkedState.lightRadiusSpheres.isEmpty())
        assertEquals(listOf(301L), editLinkedState.hiddenSelectionOutlines.map { it.localId })

        // Verify bounded counts cap large multi-selections.
        val manyIds = ArrayList<Long>(50)
        for (i in 1..50) {
            val id = 1000L + i
            manyIds += id
            scene.putForTest(
                SimObject(
                    localId = id,
                    fullId = UUID.randomUUID(),
                    pcode = PCode.PRIM,
                    position = Vec3(8f + (i % 5) * 0.8f, 12f + (i / 5) * 0.8f, 1f),
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    light = LightParams.DEFAULT.copy(radius = 2f),
                ),
            )
        }
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                selectedLocalIds = manyIds,
                buildMultiSelectMode = true,
                showLightRadius = true,
                showHiddenSelection = true,
            ),
        )
        updateDefaultFrame(controller)
        val cappedState = controller.gizmoState.value
        assertEquals(ViewportGizmoProjector.MAX_PROJECTED_LIGHT_SPHERES, cappedState.lightRadiusSpheres.size)
        assertEquals(ViewportGizmoProjector.MAX_PROJECTED_HIDDEN_OUTLINES, cappedState.hiddenSelectionOutlines.size)
    }

    @Test
    fun referenceFrameResolvesReferencePrimRotationAndFallsBackToWorldWhenRemoved() {
        val scene = SceneStore()
        val rot90Z = Quat(0f, 0f, sin(PI / 4.0).toFloat(), cos(PI / 4.0).toFloat())
        val selectedPrim = SimObject(
            localId = 501L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(10f, 10f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(1f, 1f, 1f),
        )
        val referencePrim = SimObject(
            localId = 502L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(12f, 10f, 1f),
            rotation = rot90Z,
            scale = Vec3(1f, 1f, 1f),
        )
        scene.putForTest(selectedPrim)
        scene.putForTest(referencePrim)

        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.REFERENCE,
                selectedLocalIds = listOf(501L),
                referenceObjectLocalId = 502L,
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val refState = controller.gizmoState.value
        assertTrue(refState.active)
        assertEquals(GizmoCoordFrame.REFERENCE, refState.coordFrame)
        val refX = refState.handles.first { it.axis == GizmoAxis.X }
        assertEquals(0f, refX.worldAxisDir.x, 1e-4f)
        assertEquals(1f, refX.worldAxisDir.y, 1e-4f)

        // Removing the reference prim from SceneStore must fall back cleanly to WORLD axes.
        assertTrue(scene.removeObjectLocal(502L))
        updateDefaultFrame(controller)
        val fallbackState = controller.gizmoState.value
        assertTrue(fallbackState.active)
        val fallbackX = fallbackState.handles.first { it.axis == GizmoAxis.X }
        assertEquals(1f, fallbackX.worldAxisDir.x, 1e-4f)
        assertEquals(0f, fallbackX.worldAxisDir.y, 1e-4f)
    }

    @Test
    fun configuredGridSnapMetersQuantizesTranslateDrag() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = 601L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(10f, 10f, 1f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1f, 1f, 1f),
            ),
        )
        val applied = mutableListOf<List<GizmoBuildTransformUpdate>>()
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { null },
            clockMs = { 1_000L },
            networkThrottleMs = 0L,
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, _ ->
                    if (isFinal) applied += updates
                },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.TRANSLATE,
                coordFrame = GizmoCoordFrame.WORLD,
                snapEnabled = true,
                gridSnapMeters = 0.5f,
                angleSnapDegrees = 30f,
                scaleSnapMeters = 0.5f,
                selectedLocalIds = listOf(601L),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val xHandle = controller.gizmoState.value.handles.first { it.axis == GizmoAxis.X }
        assertTrue(controller.onGizmoGrabDown(xHandle.tipX, xHandle.tipY, MotionEvent.TOOL_TYPE_FINGER))
        controller.onGizmoGrabMove(xHandle.tipX + 180f, xHandle.tipY)
        controller.onGizmoGrabUp(xHandle.tipX + 180f, xHandle.tipY)

        assertEquals(1, applied.size)
        val movedPos = applied.single().single().position!!
        val deltaX = movedPos.x - 10f
        assertTrue("Expected positive translation along +X", deltaX > 0.25f)
        val remainder = kotlin.math.abs((deltaX / 0.5f) - kotlin.math.round(deltaX / 0.5f))
        assertEquals("Translation delta must quantize to configured 0.5m gridSnapMeters", 0f, remainder, 1e-4f)
    }

    @Test
    fun poserIkModeDragsEffectorAndEmitsSolvedLimbRotations() {
        val scene = SceneStore()
        val avatar = SimObject(
            localId = 17L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = Vec3(10f, 10f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(avatar)

        val ikSolves = mutableListOf<Pair<Map<String, BoneRotationDeg>, Boolean>>()
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { 17L },
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onPoserIkSolve = { rotations, isFinal ->
                    ikSolves += rotations to isFinal
                },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.AVATAR_POSER,
                poserGroup = PoseBoneGroup.LEFT_ARM,
                selectedBoneName = "mWristLeft",
                avatarPoseState = AvatarPoseState(enabled = true),
                poserIkMode = true,
                groundedFeet = setOf(IkLimb.LEFT_LEG),
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val leftArmEffector = controller.gizmoState.value.ikEffectors.first { it.limb == IkLimb.LEFT_ARM }
        assertTrue(
            controller.onGizmoGrabDown(
                leftArmEffector.screenX,
                leftArmEffector.screenY,
                MotionEvent.TOOL_TYPE_STYLUS,
            ),
        )
        controller.onGizmoGrabMove(leftArmEffector.screenX + 60f, leftArmEffector.screenY - 90f)
        controller.onGizmoGrabUp(leftArmEffector.screenX + 60f, leftArmEffector.screenY - 90f)

        assertTrue("Expected live IK drag callback before release", ikSolves.any { !it.second })
        assertTrue("Expected final IK commit callback on release", ikSolves.last().second)
        val (finalRotations, _) = ikSolves.last()
        assertTrue("Solved IK map must include upper arm bone", IkLimb.LEFT_ARM.upperBone in finalRotations)
        assertTrue("Solved IK map must include forearm bone", IkLimb.LEFT_ARM.midBone in finalRotations)
        finalRotations.values.forEach { rot ->
            assertTrue(rot.pitchDeg in -120f..120f)
            assertTrue(rot.yawDeg in -120f..120f)
            assertTrue(rot.rollDeg in -120f..120f)
        }
    }

    @Test
    fun poserIkDragCancelRestoresBaselineRotations() {
        val scene = SceneStore()
        val avatar = SimObject(
            localId = 18L,
            fullId = UUID.randomUUID(),
            pcode = PCode.AVATAR,
            position = Vec3(10f, 10f, 1f),
            rotation = Quat.IDENTITY,
            scale = Vec3(0.5f, 0.5f, 1.8f),
        )
        scene.putForTest(avatar)

        val baselineShoulder = BoneRotationDeg(pitchDeg = 10f, yawDeg = 5f, rollDeg = -15f)
        val baselineElbow = BoneRotationDeg(pitchDeg = 0f, yawDeg = 0f, rollDeg = -20f)
        val ikSolves = mutableListOf<Pair<Map<String, BoneRotationDeg>, Boolean>>()
        val controller = ViewportGizmoController(
            scene = scene,
            ownLocalIdProvider = { 18L },
            avatarPoseProvider = { AvatarRig.computePose(1.8f) },
        )
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onPoserIkSolve = { rotations, isFinal ->
                    ikSolves += rotations to isFinal
                },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.AVATAR_POSER,
                poserGroup = PoseBoneGroup.RIGHT_ARM,
                selectedBoneName = "mWristRight",
                avatarPoseState = AvatarPoseState(
                    enabled = true,
                    rotations = mapOf(
                        IkLimb.RIGHT_ARM.upperBone to baselineShoulder,
                        IkLimb.RIGHT_ARM.midBone to baselineElbow,
                    ),
                ),
                poserIkMode = true,
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val rightArmEffector = controller.gizmoState.value.ikEffectors.first { it.limb == IkLimb.RIGHT_ARM }
        assertTrue(
            controller.onGizmoGrabDown(
                rightArmEffector.screenX,
                rightArmEffector.screenY,
                MotionEvent.TOOL_TYPE_STYLUS,
            ),
        )
        controller.onGizmoGrabMove(rightArmEffector.screenX - 50f, rightArmEffector.screenY - 70f)
        controller.onGizmoGrabCancel()

        assertTrue(ikSolves.isNotEmpty())
        val (restored, isFinal) = ikSolves.last()
        assertFalse(isFinal)
        assertEquals(baselineShoulder, restored[IkLimb.RIGHT_ARM.upperBone])
        assertEquals(baselineElbow, restored[IkLimb.RIGHT_ARM.midBone])
        assertNull(controller.gizmoState.value.activeHandle)
    }

    @Test
    fun editAxisAtRootDefaultUsesSelectionCentroidInMultiSelect() {
        val scene = SceneStore()
        val primA = SimObject(
            localId = 301L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(8f, 10f, 1f),
            rotation = Quat.IDENTITY,
        )
        val primB = SimObject(
            localId = 302L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(12f, 10f, 1f),
            rotation = Quat.IDENTITY,
        )
        scene.putForTest(primA)
        scene.putForTest(primB)

        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.ROTATE,
                coordFrame = GizmoCoordFrame.WORLD,
                buildMultiSelectMode = true,
                selectedLocalIds = listOf(301L, 302L),
                editAxisAtRoot = false,
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        val pivot = controller.gizmoState.value.pivotWorld
        assertEquals(10f, pivot.x, 1e-4f)
        assertEquals(10f, pivot.y, 1e-4f)
        assertEquals(1f, pivot.z, 1e-4f)
    }

    @Test
    fun editAxisAtRootAnchorsMultiSelectPivotAndOrbitsAroundRootPrim() {
        val scene = SceneStore()
        val primA = SimObject(
            localId = 311L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(12f, 10f, 1f),
            rotation = Quat.IDENTITY,
        )
        val rootPrim = SimObject(
            localId = 312L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(8f, 10f, 1f),
            rotation = Quat.IDENTITY,
        )
        scene.putForTest(primA)
        scene.putForTest(rootPrim)

        val applied = mutableListOf<Pair<List<GizmoBuildTransformUpdate>, Boolean>>()
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, _ -> applied += updates to isFinal },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.ROTATE,
                coordFrame = GizmoCoordFrame.WORLD,
                buildMultiSelectMode = true,
                selectedLocalIds = listOf(311L, 312L),
                editAxisAtRoot = true,
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        // Pivot must anchor on targets.last() (rootPrim at x=8), not centroid (x=10).
        val state = controller.gizmoState.value
        assertTrue(state.active)
        assertEquals(8f, state.pivotWorld.x, 1e-4f)
        assertEquals(10f, state.pivotWorld.y, 1e-4f)
        assertEquals(1f, state.pivotWorld.z, 1e-4f)

        val zHandle = state.handles.first { it.axis == GizmoAxis.Z }
        val startPt = zHandle.arcPoints.first()
        val endPt = zHandle.arcPoints[zHandle.arcPoints.size / 4]
        assertTrue(controller.onGizmoGrabDown(startPt.first, startPt.second, MotionEvent.TOOL_TYPE_STYLUS))
        controller.onGizmoGrabMove(endPt.first, endPt.second)
        controller.onGizmoGrabUp(endPt.first, endPt.second)

        val finalUpdates = applied.last().first
        val rootUpdate = finalUpdates.first { it.localId == 312L }
        val otherUpdate = finalUpdates.first { it.localId == 311L }

        // Root prim stays anchored at its world position while rotating.
        assertNotNull(rootUpdate.position)
        assertEquals(8f, rootUpdate.position!!.x, 1e-3f)
        assertEquals(10f, rootUpdate.position!!.y, 1e-3f)
        assertEquals(1f, rootUpdate.position!!.z, 1e-3f)

        // Other prim orbits around rootPrim, preserving its 4m radius while changing position.
        assertNotNull(otherUpdate.position)
        val dx = otherUpdate.position!!.x - 8f
        val dy = otherUpdate.position!!.y - 10f
        val radius = kotlin.math.sqrt(dx * dx + dy * dy)
        assertEquals(4f, radius, 1e-2f)
        assertTrue("Other prim must move along its orbit around the root prim", kotlin.math.abs(dy) > 0.1f)
    }

    @Test
    fun editAxisAtRootInEditLinkedModeOrbitsChildAroundLinksetRoot() {
        val scene = SceneStore()
        val root = SimObject(
            localId = 321L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            parentId = 0L,
            position = Vec3(9f, 10f, 1f),
            rotation = Quat.IDENTITY,
        )
        val child = SimObject(
            localId = 322L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            parentId = 321L,
            position = Vec3(2f, 0f, 0f),
            rotation = Quat.IDENTITY,
        )
        scene.putForTest(root)
        scene.putForTest(child)

        val applied = mutableListOf<Pair<List<GizmoBuildTransformUpdate>, Boolean>>()
        val controller = ViewportGizmoController(scene = scene, ownLocalIdProvider = { null })
        controller.setCallbacks(
            ViewportGizmoCallbacks(
                onBuildTransformApply = { updates, isFinal, _ -> applied += updates to isFinal },
            ),
        )
        controller.configure(
            ViewportGizmoConfig(
                kind = ViewportGizmoKind.BUILD_STUDIO,
                mode = GizmoMode.ROTATE,
                coordFrame = GizmoCoordFrame.WORLD,
                buildEditLinkedMode = true,
                selectedLocalIds = listOf(322L),
                editAxisAtRoot = true,
                density = 2f,
            ),
        )
        updateDefaultFrame(controller)

        // Pivot must resolve to the linkset root prim (9, 10, 1), not the child's world position (11, 10, 1).
        val state = controller.gizmoState.value
        assertTrue(state.active)
        assertEquals(9f, state.pivotWorld.x, 1e-4f)
        assertEquals(10f, state.pivotWorld.y, 1e-4f)
        assertEquals(1f, state.pivotWorld.z, 1e-4f)

        val zHandle = state.handles.first { it.axis == GizmoAxis.Z }
        val startPt = zHandle.arcPoints.first()
        val endPt = zHandle.arcPoints[zHandle.arcPoints.size / 4]
        assertTrue(controller.onGizmoGrabDown(startPt.first, startPt.second, MotionEvent.TOOL_TYPE_STYLUS))
        controller.onGizmoGrabMove(endPt.first, endPt.second)
        controller.onGizmoGrabUp(endPt.first, endPt.second)

        val childUpdate = applied.last().first.single()
        assertEquals(322L, childUpdate.localId)
        assertNotNull("Edit Linked child with editAxisAtRoot must emit an orbited local position", childUpdate.position)
        val localPos = childUpdate.position!!
        val radius = kotlin.math.sqrt(localPos.x * localPos.x + localPos.y * localPos.y)
        assertEquals(2f, radius, 1e-2f)
        assertTrue("Child prim must orbit around root in local coordinates", kotlin.math.abs(localPos.y) > 0.05f)
    }
}
