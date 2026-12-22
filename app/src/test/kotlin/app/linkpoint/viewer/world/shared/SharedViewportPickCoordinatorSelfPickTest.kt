package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.ViewportHoverTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedViewportPickCoordinatorSelfPickTest {

    private companion object {
        const val SELF_AVATAR_LOCAL_ID = 100L
        const val WORN_ATTACHMENT_LOCAL_ID = 101L
        const val BACKGROUND_PRIM_LOCAL_ID = 200L
        val SELF_AVATAR_UUID: UUID = UUID(0xA001L, SELF_AVATAR_LOCAL_ID)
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

    private fun buildScene(includeWornAttachment: Boolean): SceneStore {
        val scene = SceneStore()
        // Self avatar standing at (70, 70, 27) directly along the ray from (70, 65, 27) toward +Y.
        scene.putForTest(
            SimObject(
                localId = SELF_AVATAR_LOCAL_ID,
                fullId = SELF_AVATAR_UUID,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.6f, 0.6f, 2.0f),
            ),
        )
        if (includeWornAttachment) {
            // Worn body attachment on Chest in front of the avatar torso along the center ray.
            scene.putForTest(
                SimObject(
                    localId = WORN_ATTACHMENT_LOCAL_ID,
                    fullId = UUID(0xA002L, WORN_ATTACHMENT_LOCAL_ID),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 1, // Chest (non-HUD body attachment)
                    position = Vec3(0f, -1.0f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                ),
            )
        }
        // Background world prim directly behind the self avatar at (70, 74, 27).
        scene.putForTest(
            SimObject(
                localId = BACKGROUND_PRIM_LOCAL_ID,
                fullId = UUID(0xB001L, BACKGROUND_PRIM_LOCAL_ID),
                pcode = PCode.PRIM,
                position = Vec3(70f, 74f, 27f),
                scale = Vec3(2f, 2f, 2f),
                params = PrimParams(),
            ),
        )
        return scene
    }

    private fun buildCoordinator(
        scene: SceneStore,
        cameraRig: CameraRig,
        pose: CameraPose = CameraPose(
            eye = Vec3(70f, 65f, 27f),
            center = Vec3(70f, 75f, 27f),
            up = Vec3(0f, 0f, 1f),
        ),
        heightmap: Heightmap? = null,
        mouselookSelfVisibility: () -> MouselookSelfVisibility = { MouselookSelfVisibility.HIDE_ALL },
        onWorldPick: ((PickHit) -> Unit)? = null,
        onSecondaryPick: ((PickHit) -> Unit)? = null,
        onDoubleTap: ((Vec3) -> Unit)? = null,
    ): Pair<SharedViewportPickCoordinator, SharedRenderResourcePool> {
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
            ownLocalIdProvider = { SELF_AVATAR_LOCAL_ID },
            selfAvatarIdProvider = { SELF_AVATAR_UUID },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { onWorldPick },
            onWorldSecondaryPickProvider = { onSecondaryPick },
            onDiagnosticPickProvider = { null },
            pickExecutor = Executor { it.run() },
            heightmapProvider = { heightmap },
            onWorldDoubleTapProvider = { onDoubleTap },
            mouselookSelfVisibilityProvider = mouselookSelfVisibility,
        )
        return coordinator to pool
    }

    @Test
    fun effectiveIgnoreLocalIdFiltersByCameraModeAndMouselookSelfVisibility() {
        val scene = buildScene(includeWornAttachment = false)
        val cameraRig = CameraRig()
        var visibility = MouselookSelfVisibility.HIDE_ALL
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            mouselookSelfVisibility = { visibility },
        )
        try {
            for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS, CameraMode.FREE_PAN)) {
                cameraRig.selectMode(mode)
                for (vis in MouselookSelfVisibility.entries) {
                    visibility = vis
                    assertNull(
                        "Expected null ignoreLocalId in $mode with $vis",
                        coordinator.effectiveIgnoreLocalId(),
                    )
                }
            }

            cameraRig.selectMode(CameraMode.MOUSELOOK)
            visibility = MouselookSelfVisibility.HIDE_ALL
            assertEquals(SELF_AVATAR_LOCAL_ID, coordinator.effectiveIgnoreLocalId())

            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY
            assertEquals(SELF_AVATAR_LOCAL_ID, coordinator.effectiveIgnoreLocalId())

            visibility = MouselookSelfVisibility.SHOW_ALL
            assertNull(coordinator.effectiveIgnoreLocalId())
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun thirdPersonOrbitAndFocusPickSelfAvatarAcrossAllNonDoubleTapEntrypoints() {
        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS)) {
            val scene = buildScene(includeWornAttachment = false)
            val cameraRig = CameraRig().apply { selectMode(mode) }
            val tapHits = ArrayList<PickHit>()
            val secondaryHits = ArrayList<PickHit>()
            val stylusHits = ArrayList<PickHit>()
            val hoverTargets = ArrayList<ViewportHoverTarget?>()
            val (coordinator, pool) = buildCoordinator(
                scene = scene,
                cameraRig = cameraRig,
                onWorldPick = { tapHits += it },
                onSecondaryPick = { secondaryHits += it },
            )
            try {
                assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
                assertEquals("Tap in $mode must hit self avatar", 1, tapHits.size)
                assertEquals(SELF_AVATAR_LOCAL_ID, tapHits[0].obj.localId)

                assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
                assertEquals("Secondary pick in $mode must hit self avatar", 1, secondaryHits.size)
                assertEquals(SELF_AVATAR_LOCAL_ID, secondaryHits[0].obj.localId)

                coordinator.dispatchViewportHover(
                    hoverX = 500f,
                    hoverY = 500f,
                    viewWidth = 1000,
                    viewHeight = 1000,
                    resolveHudLabel = { _, _ -> "HUD" },
                    resolveWorldLabel = { "Hit:${it.obj.localId}" },
                    postToMainThread = { it() },
                    onHoverTarget = { hoverTargets += it },
                )
                assertEquals("Hover in $mode must hit self avatar", 1, hoverTargets.size)
                assertEquals(SELF_AVATAR_LOCAL_ID, hoverTargets[0]?.localId)

                val screenHit = coordinator.pickAtScreen(500f, 500f, 1000, 1000)
                assertNotNull("pickAtScreen in $mode must hit self avatar", screenHit)
                assertEquals(SELF_AVATAR_LOCAL_ID, screenHit?.obj?.localId)

                assertTrue(
                    coordinator.dispatchStylusContextPick(500f, 500f, 1000, 1000, { it() }) { stylusHits += it },
                )
                assertEquals("Stylus pick in $mode must hit self avatar", 1, stylusHits.size)
                assertEquals(SELF_AVATAR_LOCAL_ID, stylusHits[0].obj.localId)

                val centerHit = coordinator.pickCenter(1000, 1000, 1f)
                assertNotNull("pickCenter in $mode must hit self avatar", centerHit)
                assertEquals(SELF_AVATAR_LOCAL_ID, centerHit?.obj?.localId)

                assertTrue(coordinator.dispatchAltFocusPick(500f, 500f, 1000, 1000) { it() })
                assertEquals(CameraMode.FOCUS, cameraRig.mode)
                assertEquals(SELF_AVATAR_LOCAL_ID, cameraRig.focusTarget?.localId)
            } finally {
                pool.shutdown()
            }
        }
    }

    @Test
    fun thirdPersonOrbitAndFocusPickWornBodyAttachment() {
        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS)) {
            val scene = buildScene(includeWornAttachment = true)
            val cameraRig = CameraRig().apply { selectMode(mode) }
            val tapHits = ArrayList<PickHit>()
            val secondaryHits = ArrayList<PickHit>()
            val hoverTargets = ArrayList<ViewportHoverTarget?>()
            val (coordinator, pool) = buildCoordinator(
                scene = scene,
                cameraRig = cameraRig,
                onWorldPick = { tapHits += it },
                onSecondaryPick = { secondaryHits += it },
            )
            try {
                assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
                assertEquals(1, tapHits.size)
                assertEquals(WORN_ATTACHMENT_LOCAL_ID, tapHits[0].obj.localId)

                assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
                assertEquals(1, secondaryHits.size)
                assertEquals(WORN_ATTACHMENT_LOCAL_ID, secondaryHits[0].obj.localId)

                coordinator.dispatchViewportHover(
                    hoverX = 500f,
                    hoverY = 500f,
                    viewWidth = 1000,
                    viewHeight = 1000,
                    resolveHudLabel = { _, _ -> "HUD" },
                    resolveWorldLabel = { "Hit:${it.obj.localId}" },
                    postToMainThread = { it() },
                    onHoverTarget = { hoverTargets += it },
                )
                assertEquals(1, hoverTargets.size)
                assertEquals(WORN_ATTACHMENT_LOCAL_ID, hoverTargets[0]?.localId)

                assertTrue(coordinator.dispatchAltFocusPick(500f, 500f, 1000, 1000) { it() })
                assertEquals(CameraMode.FOCUS, cameraRig.mode)
                assertEquals(WORN_ATTACHMENT_LOCAL_ID, cameraRig.focusTarget?.localId)
            } finally {
                pool.shutdown()
            }
        }
    }

    @Test
    fun mouselookSuppressesSelfAvatarAndAttachmentWhenHideAllOrHideHeadOnly() {
        for (visibility in listOf(MouselookSelfVisibility.HIDE_ALL, MouselookSelfVisibility.HIDE_HEAD_ONLY)) {
            val scene = buildScene(includeWornAttachment = true)
            val cameraRig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
            val tapHits = ArrayList<PickHit>()
            val secondaryHits = ArrayList<PickHit>()
            val stylusHits = ArrayList<PickHit>()
            val hoverTargets = ArrayList<ViewportHoverTarget?>()
            val (coordinator, pool) = buildCoordinator(
                scene = scene,
                cameraRig = cameraRig,
                mouselookSelfVisibility = { visibility },
                onWorldPick = { tapHits += it },
                onSecondaryPick = { secondaryHits += it },
            )
            try {
                assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
                assertEquals(1, tapHits.size)
                assertEquals(
                    "Mouselook ($visibility) tap must skip self and hit background prim",
                    BACKGROUND_PRIM_LOCAL_ID,
                    tapHits[0].obj.localId,
                )

                assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
                assertEquals(1, secondaryHits.size)
                assertEquals(BACKGROUND_PRIM_LOCAL_ID, secondaryHits[0].obj.localId)

                coordinator.dispatchViewportHover(
                    hoverX = 500f,
                    hoverY = 500f,
                    viewWidth = 1000,
                    viewHeight = 1000,
                    resolveHudLabel = { _, _ -> "HUD" },
                    resolveWorldLabel = { "Hit:${it.obj.localId}" },
                    postToMainThread = { it() },
                    onHoverTarget = { hoverTargets += it },
                )
                assertEquals(1, hoverTargets.size)
                assertEquals(BACKGROUND_PRIM_LOCAL_ID, hoverTargets[0]?.localId)

                val screenHit = coordinator.pickAtScreen(500f, 500f, 1000, 1000)
                assertEquals(BACKGROUND_PRIM_LOCAL_ID, screenHit?.obj?.localId)

                assertTrue(
                    coordinator.dispatchStylusContextPick(500f, 500f, 1000, 1000, { it() }) { stylusHits += it },
                )
                assertEquals(1, stylusHits.size)
                assertEquals(BACKGROUND_PRIM_LOCAL_ID, stylusHits[0].obj.localId)

                val centerHit = coordinator.pickCenter(1000, 1000, 1f)
                assertEquals(BACKGROUND_PRIM_LOCAL_ID, centerHit?.obj?.localId)
            } finally {
                pool.shutdown()
            }
        }
    }

    @Test
    fun mouselookShowAllAllowsPickingSelfAvatarAndWornAttachment() {
        val scene = buildScene(includeWornAttachment = true)
        val cameraRig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits = ArrayList<PickHit>()
        val secondaryHits = ArrayList<PickHit>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            mouselookSelfVisibility = { MouselookSelfVisibility.SHOW_ALL },
            onWorldPick = { tapHits += it },
            onSecondaryPick = { secondaryHits += it },
        )
        try {
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(1, tapHits.size)
            assertEquals(WORN_ATTACHMENT_LOCAL_ID, tapHits[0].obj.localId)

            assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
            assertEquals(1, secondaryHits.size)
            assertEquals(WORN_ATTACHMENT_LOCAL_ID, secondaryHits[0].obj.localId)

            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Hit:${it.obj.localId}" },
                postToMainThread = { it() },
                onHoverTarget = { hoverTargets += it },
            )
            assertEquals(1, hoverTargets.size)
            assertEquals(WORN_ATTACHMENT_LOCAL_ID, hoverTargets[0]?.localId)

            val centerHit = coordinator.pickCenter(1000, 1000, 1f)
            assertEquals(WORN_ATTACHMENT_LOCAL_ID, centerHit?.obj?.localId)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun doubleTapStillIgnoresSelfAvatarAndWornAttachmentsInThirdPerson() {
        val scene = SceneStore()
        // Self avatar and worn body attachment right along the downward ray toward terrain.
        scene.putForTest(
            SimObject(
                localId = SELF_AVATAR_LOCAL_ID,
                fullId = SELF_AVATAR_UUID,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.6f, 0.6f, 2.0f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = WORN_ATTACHMENT_LOCAL_ID,
                fullId = UUID(0xA002L, WORN_ATTACHMENT_LOCAL_ID),
                pcode = PCode.PRIM,
                parentId = SELF_AVATAR_LOCAL_ID,
                attachmentPoint = 5,
                position = Vec3(0f, -0.4f, 0.4f),
                scale = Vec3(0.6f, 0.6f, 0.6f),
                params = PrimParams(),
            ),
        )
        val heightmap = Heightmap().apply {
            put(TerrainPatch(4, 4, FloatArray(256) { 22f }))
        }
        val pose = CameraPose(
            eye = Vec3(70f, 65f, 32f),
            center = Vec3(70f, 75f, 22f),
            up = Vec3(0f, 0f, 1f),
        )
        val cameraRig = CameraRig().apply { selectMode(CameraMode.ORBIT) }
        val doubleTapHits = ArrayList<Vec3>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            pose = pose,
            heightmap = heightmap,
            onDoubleTap = { doubleTapHits += it },
        )
        try {
            assertTrue(coordinator.dispatchViewportDoubleTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(1, doubleTapHits.size)
            assertEquals(70f, doubleTapHits[0].x, 0.05f)
            assertEquals(75f, doubleTapHits[0].y, 0.05f)
            assertEquals(22f, doubleTapHits[0].z, 0.05f)
        } finally {
            pool.shutdown()
        }
    }
}
