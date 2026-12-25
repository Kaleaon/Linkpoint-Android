package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.HudPick
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.HudPickHit
import app.linkpoint.viewer.world.MultiHudState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedViewportPickCoordinatorMouseGuardTest {

    @Test
    fun hudEditActiveBlocksSecondaryAndAltFocusPicksWithoutMutatingCameraOrPicking() {
        val scene = SceneStore()
        val rig = CameraRig().apply { selectMode(CameraMode.ORBIT) }
        val multiHudState = MultiHudState()
        var pickAtCalls = 0
        var secondaryPickCallbacks = 0

        val hudControls = SharedHudControlCoordinator(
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
            pickAt = { _, _, _, _ ->
                pickAtCalls++
                HudPickHit(
                    hudRootId = 900L,
                    point = AttachmentPoint(id = AttachmentPoint.HUD_CENTER, name = "HUD Center", isHud = true),
                    position = Vec3.ZERO,
                    pick = HudPick(
                        localId = 901L,
                        faceIndex = 0,
                        position = Vec3.ZERO,
                        uv = Vec3.ZERO,
                        st = Vec3.ZERO,
                        depth = 0.5f,
                    ),
                )
            },
            pickHud = { _, _, _, _, _, _ -> null },
            onTap = { _, _, _, _ -> HudTapOutcome.MISS },
            activateVirtualPrim = { _, _, _, _, _ -> false },
            beginTouchObject = { _, _, _, _, _, _, _ -> false },
            updateTouchObject = { _, _, _, _, _, _, _ -> },
            endTouchObject = { _, _, _, _, _, _, _ -> },
        )

        // Activate HUD edit mode on a displayed HUD.
        hudControls.restoreHudLayout(displayedHudId = 900L, scaleFactor = 1f, offsetX = 0f, offsetY = 0f)
        hudControls.hudEditLayoutMode = true
        assertTrue(hudControls.isHudEditActive())

        val pose = CameraPose(
            eye = Vec3(0f, -5f, 2f),
            center = Vec3(0f, 0f, 2f),
            up = Vec3(0f, 0f, 1f),
        )
        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val coordinator = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = rig,
            hudControls = hudControls,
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
            ownLocalIdProvider = { null },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { null },
            onWorldSecondaryPickProvider = { { _: PickHit -> secondaryPickCallbacks++ } },
            onDiagnosticPickProvider = { null },
            pickExecutor = Executor { it.run() },
        )

        try {
            assertFalse(
                "dispatchSecondaryPick must return false when HUD edit is active",
                coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() },
            )
            assertEquals(0, pickAtCalls)
            assertEquals(0, secondaryPickCallbacks)

            assertFalse(
                "dispatchAltFocusPick must return false when HUD edit is active",
                coordinator.dispatchAltFocusPick(500f, 500f, 1000, 1000) { it() },
            )
            assertEquals("HUD edit must block entering FOCUS mode on Alt+Primary", CameraMode.ORBIT, rig.mode)

            // A valid in-flight world pick can finish after HUD edit is activated.
            scene.putForTest(
                SimObject(
                    localId = 700L,
                    fullId = UUID(0L, 700L),
                    pcode = PCode.PRIM,
                    position = Vec3(0f, 0f, 2f),
                    scale = Vec3(2f, 2f, 2f),
                    params = PrimParams(),
                ),
            )
            val deliveries = ArrayList<() -> Unit>()
            hudControls.hudEditLayoutMode = false
            assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { deliveries += it })
            assertEquals(1, deliveries.size)
            hudControls.hudEditLayoutMode = true
            deliveries.removeAt(0).invoke()
            assertEquals(0, secondaryPickCallbacks)

            hudControls.hudEditLayoutMode = false
            assertTrue(coordinator.dispatchAltFocusPick(500f, 500f, 1000, 1000) { deliveries += it })
            assertEquals(1, deliveries.size)
            val previousTarget = rig.focusTarget
            hudControls.hudEditLayoutMode = true
            deliveries.removeAt(0).invoke()
            assertEquals(previousTarget, rig.focusTarget)
        } finally {
            pool.clear()
        }
    }
}
