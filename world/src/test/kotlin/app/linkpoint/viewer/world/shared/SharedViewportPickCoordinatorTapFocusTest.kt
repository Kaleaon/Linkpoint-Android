package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.world.MultiHudState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedViewportPickCoordinatorTapFocusTest {

    private companion object {
        const val SUBJECT_AVATAR_ID = 301L
        const val FAR_PRIM_ID = 302L
        val SUBJECT_AVATAR_UUID: UUID = UUID(0xC001L, SUBJECT_AVATAR_ID)
    }

    private fun buildHudControls(scene: SceneStore): SharedHudControlCoordinator = SharedHudControlCoordinator(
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

    private fun buildFlatHeightmap(elevation: Float): Heightmap {
        val hm = Heightmap()
        val heights = FloatArray(16 * 16) { elevation }
        for (px in 0 until 16) {
            for (py in 0 until 16) {
                hm.put(TerrainPatch(px, py, heights))
            }
        }
        return hm
    }

    @Test
    fun tapFocusRaycastsAvatarAndDoesNotMoveCameraOrTriggerWorldPick() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = SUBJECT_AVATAR_ID,
                fullId = SUBJECT_AVATAR_UUID,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.8f, 0.8f, 2.0f),
            ),
        )
        val cameraRig = CameraRig().apply {
            yaw = 0.25f
            pitch = 0.1f
            distance = 5.0f
        }
        val pose = CameraPose(
            eye = Vec3(70f, 65f, 27f),
            center = Vec3(70f, 75f, 27f),
            up = Vec3(0f, 0f, 1f),
        )
        var tapFocusResult: DofTapFocusPickResult? = null
        var worldPickHit: PickHit? = null
        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val coordinator = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            hudControls = buildHudControls(scene),
            pickingSupport = support,
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isStereoHeadTrackingPaused = { false },
            lastStereoEyesProvider = { null },
            lastCameraPoseProvider = { pose },
            targetProvider = { pose.center },
            fovDegreesProvider = { 60f },
            isDiagnosticPickMode = { false },
            setDiagnosticPickMode = {},
            ownLocalIdProvider = { 1L },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { { worldPickHit = it } },
            onWorldSecondaryPickProvider = { null },
            onDiagnosticPickProvider = { null },
            isTapFocusPickMode = { true },
            onTapFocusPickProvider = { { tapFocusResult = it } },
            pickExecutor = Executor { it.run() },
            heightmapProvider = { null },
        )
        try {
            val _ = coordinator.dispatchViewportTap(
                hostView = null,
                tapX = 500f,
                tapY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                postToMainThread = { it() },
            )

            val result = tapFocusResult
            assertNotNull("Expected tap-to-focus hit on avatar", result)
            assertEquals(SUBJECT_AVATAR_ID, result!!.localId)
            assertEquals(SUBJECT_AVATAR_UUID, result.fullId)
            assertTrue(result.isAvatar)
            assertFalse(result.isTerrain)
            assertTrue("Expected distance ~4.6m, got ${result.distanceMeters}", result.distanceMeters in 4.0f..5.5f)
            assertEquals(0.5f, result.screenNormX, 1e-4f)
            assertEquals(0.5f, result.screenNormY, 1e-4f)
            assertNull("Tap-to-focus must intercept before normal world pick", worldPickHit)
            // Camera rig remains untouched.
            assertEquals(CameraMode.ORBIT, cameraRig.mode)
            assertEquals(0.25f, cameraRig.yaw, 1e-4f)
            assertEquals(0.1f, cameraRig.pitch, 1e-4f)
            assertEquals(5.0f, cameraRig.distance, 1e-4f)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun tapFocusFallsBackToTerrainAndClampsFarObjectDistances() {
        val scene = SceneStore()
        // Place a very distant prim (80m away) directly along center ray.
        scene.putForTest(
            SimObject(
                localId = FAR_PRIM_ID,
                fullId = UUID(0xC002L, FAR_PRIM_ID),
                pcode = PCode.PRIM,
                position = Vec3(70f, 145f, 27f),
                scale = Vec3(10f, 10f, 10f),
                params = PrimParams(),
            ),
        )
        val cameraRig = CameraRig()
        val forwardPose = CameraPose(
            eye = Vec3(70f, 65f, 27f),
            center = Vec3(70f, 75f, 27f),
            up = Vec3(0f, 0f, 1f),
        )
        val terrainPose = CameraPose(
            eye = Vec3(70f, 65f, 30f),
            center = Vec3(70f, 70f, 20f),
            up = Vec3(0f, 0f, 1f),
        )
        var currentPose = forwardPose
        var tapFocusResult: DofTapFocusPickResult? = null
        val heightmap = buildFlatHeightmap(elevation = 20f)
        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val coordinator = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            hudControls = buildHudControls(scene),
            pickingSupport = support,
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isStereoHeadTrackingPaused = { false },
            lastStereoEyesProvider = { null },
            lastCameraPoseProvider = { currentPose },
            targetProvider = { currentPose.center },
            fovDegreesProvider = { 60f },
            isDiagnosticPickMode = { false },
            setDiagnosticPickMode = {},
            ownLocalIdProvider = { 1L },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { null },
            onWorldSecondaryPickProvider = { null },
            onDiagnosticPickProvider = { null },
            isTapFocusPickMode = { true },
            onTapFocusPickProvider = { { tapFocusResult = it } },
            pickExecutor = Executor { it.run() },
            heightmapProvider = { heightmap },
        )
        try {
            // Far prim at 80m must clamp to MAX_TAP_FOCUS_DISTANCE_METERS (40m).
            val _ = coordinator.dispatchViewportTap(
                hostView = null,
                tapX = 500f,
                tapY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                postToMainThread = { it() },
            )
            assertNotNull(tapFocusResult)
            assertEquals(CinematicLook.TAP_FOCUS_MAX_DISTANCE_METERS, tapFocusResult!!.distanceMeters, 1e-4f)
            assertFalse(tapFocusResult!!.isTerrain)

            // Looking downward at terrain with no object in the way hits terrain.
            tapFocusResult = null
            currentPose = terrainPose
            val _ = coordinator.dispatchViewportTap(
                hostView = null,
                tapX = 500f,
                tapY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                postToMainThread = { it() },
            )
            assertNotNull("Expected terrain fallback hit", tapFocusResult)
            assertTrue(tapFocusResult!!.isTerrain)
            assertNull(tapFocusResult!!.localId)
            assertTrue("Expected terrain hit ~11.18m, got ${tapFocusResult!!.distanceMeters}", tapFocusResult!!.distanceMeters in 10.5f..12.0f)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun diagnosticAndMeasureModesTakePrecedenceOverTapFocusMode() {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = SUBJECT_AVATAR_ID,
                fullId = SUBJECT_AVATAR_UUID,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.8f, 0.8f, 2.0f),
            ),
        )
        val cameraRig = CameraRig()
        val pose = CameraPose(
            eye = Vec3(70f, 65f, 27f),
            center = Vec3(70f, 75f, 27f),
            up = Vec3(0f, 0f, 1f),
        )
        var diagnosticCalled = false
        var diagnosticPickMode = true
        var tapFocusResult: DofTapFocusPickResult? = null
        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val coordinator = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            hudControls = buildHudControls(scene),
            pickingSupport = support,
            isDestroyed = { false },
            isStereoPreviewEnabled = { false },
            isStereoHeadTrackingPaused = { false },
            lastStereoEyesProvider = { null },
            lastCameraPoseProvider = { pose },
            targetProvider = { pose.center },
            fovDegreesProvider = { 60f },
            isDiagnosticPickMode = { diagnosticPickMode },
            setDiagnosticPickMode = { diagnosticPickMode = it },
            ownLocalIdProvider = { 1L },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { null },
            onWorldSecondaryPickProvider = { null },
            onDiagnosticPickProvider = { { diagnosticCalled = true } },
            isTapFocusPickMode = { true },
            onTapFocusPickProvider = { { tapFocusResult = it } },
            pickExecutor = Executor { it.run() },
            heightmapProvider = { null },
        )
        try {
            val _ = coordinator.dispatchViewportTap(
                hostView = null,
                tapX = 500f,
                tapY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                postToMainThread = { it() },
            )
            assertTrue("Diagnostic pick mode must take precedence over tap-to-focus", diagnosticCalled)
            assertNull("Tap-to-focus must not fire when diagnostic pick mode is active", tapFocusResult)
        } finally {
            pool.shutdown()
        }
    }
}
