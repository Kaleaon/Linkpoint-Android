package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.ViewportHoverTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedViewportPickCoordinatorHoverSuppressionTest {

    private companion object {
        const val INTERACTIVE_PRIM_LOCAL_ID = 401L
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

    private fun sceneWithInteractivePrim(): SceneStore = SceneStore().apply {
        putForTest(
            SimObject(
                localId = INTERACTIVE_PRIM_LOCAL_ID,
                fullId = UUID(0xD001L, INTERACTIVE_PRIM_LOCAL_ID),
                pcode = PCode.PRIM,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(2f, 0.5f, 2f),
                params = PrimParams(),
                clickAction = ClickAction.TOUCH,
            ),
        )
    }

    private fun buildCoordinator(
        scene: SceneStore,
        pickExecutor: Executor,
    ): Pair<SharedViewportPickCoordinator, SharedRenderResourcePool> {
        val pose = CameraPose(
            eye = Vec3(70f, 65f, 27f),
            center = Vec3(70f, 75f, 27f),
            up = Vec3(0f, 0f, 1f),
        )
        val pool = SharedRenderResourcePool()
        val support = SharedWorldPickingSupport(scene, pool, { 1f }, { _, _ -> null }, {}, { false }, { null })
        val coordinator = SharedViewportPickCoordinator(
            scene = scene,
            cameraRig = CameraRig().apply { selectMode(CameraMode.ORBIT) },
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
            ownLocalIdProvider = { null },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { null },
            onWorldSecondaryPickProvider = { null },
            onDiagnosticPickProvider = { null },
            pickExecutor = pickExecutor,
        )
        return coordinator to pool
    }

    @Test
    fun suppressedHoverSkipsPickExecutorAndClearsTarget() {
        val scene = sceneWithInteractivePrim()
        val queuedTasks = ArrayList<Runnable>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            pickExecutor = Executor { queuedTasks += it },
        )
        try {
            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Obj ${it.obj.localId}" },
                postToMainThread = { it() },
                onHoverTarget = { hoverTargets += it },
                isHoverSuppressed = { true },
            )
            assertTrue(
                "Suppressed hover must schedule zero work on pickExecutor",
                queuedTasks.isEmpty(),
            )
            assertEquals(1, hoverTargets.size)
            assertNull("Suppressed hover must report null target", hoverTargets.single())
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun clearHoverCancelsInFlightPickBeforeMainThreadDelivery() {
        val scene = sceneWithInteractivePrim()
        val queuedTasks = ArrayList<Runnable>()
        val mainThreadPosts = ArrayList<() -> Unit>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            pickExecutor = Executor { queuedTasks += it },
        )
        try {
            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Obj ${it.obj.localId}" },
                postToMainThread = { mainThreadPosts += it },
                onHoverTarget = { hoverTargets += it },
                isHoverSuppressed = { false },
            )
            assertEquals(1, queuedTasks.size)

            // Run the background raycast, then clear hover before the main-thread post runs.
            queuedTasks.single().run()
            assertEquals(1, mainThreadPosts.size)

            coordinator.clearHover()
            mainThreadPosts.single().invoke()

            assertTrue(
                "In-flight hover pick must be dropped after clearHover()",
                hoverTargets.isEmpty(),
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun lateHoverCallbackIsDroppedWhenSuppressionTurnsOnMidFlightAndResumesWhenCleared() {
        val scene = sceneWithInteractivePrim()
        val queuedTasks = ArrayList<Runnable>()
        val mainThreadPosts = ArrayList<() -> Unit>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()
        var suppressed = false
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            pickExecutor = Executor { queuedTasks += it },
        )
        try {
            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Obj ${it.obj.localId}" },
                postToMainThread = { mainThreadPosts += it },
                onHoverTarget = { hoverTargets += it },
                isHoverSuppressed = { suppressed },
            )
            assertEquals(1, queuedTasks.size)
            queuedTasks.removeAt(0).run()
            assertEquals(1, mainThreadPosts.size)

            // Suppression turns on before the main-thread post executes.
            suppressed = true
            mainThreadPosts.removeAt(0).invoke()
            assertTrue(
                "Late hover callback must be dropped when suppression is active",
                hoverTargets.isEmpty(),
            )

            // Clearing suppression allows hover picking to resume normally.
            suppressed = false
            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Obj ${it.obj.localId}" },
                postToMainThread = { mainThreadPosts += it },
                onHoverTarget = { hoverTargets += it },
                isHoverSuppressed = { suppressed },
            )
            assertEquals(1, queuedTasks.size)
            queuedTasks.removeAt(0).run()
            assertEquals(1, mainThreadPosts.size)
            mainThreadPosts.removeAt(0).invoke()

            assertEquals(1, hoverTargets.size)
            assertNotNull(hoverTargets.single())
            assertEquals(INTERACTIVE_PRIM_LOCAL_ID, hoverTargets.single()?.localId)
        } finally {
            pool.shutdown()
        }
    }
}
