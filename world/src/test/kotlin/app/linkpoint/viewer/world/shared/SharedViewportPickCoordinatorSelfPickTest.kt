package app.linkpoint.viewer.world.shared

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MouselookSelfVisibilitySnapshot
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.ViewportHoverTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
        mouselookSelfVisibilitySnapshotProvider: (() -> MouselookSelfVisibilitySnapshot)? = null,
        isHeadRiggedMesh: (UUID) -> Boolean = { false },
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
            mouselookSelfVisibilitySnapshotProvider = mouselookSelfVisibilitySnapshotProvider,
            isHeadRiggedMesh = isHeadRiggedMesh,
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
            assertTrue(coordinator.resolveMouselookSelfVisibilitySnapshot().shouldSkipSelfAvatarInPick())

            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY
            assertNull(coordinator.effectiveIgnoreLocalId())
            val hideHeadSnap = coordinator.resolveMouselookSelfVisibilitySnapshot()
            assertTrue(hideHeadSnap.isMouselook)
            assertEquals(MouselookSelfVisibility.HIDE_HEAD_ONLY, hideHeadSnap.visibility)
            assertTrue(hideHeadSnap.shouldSkipSelfAvatarInPick())

            visibility = MouselookSelfVisibility.SHOW_ALL
            assertNull(coordinator.effectiveIgnoreLocalId())
            val showAllSnap = coordinator.resolveMouselookSelfVisibilitySnapshot()
            assertTrue(showAllSnap.isMouselook)
            assertEquals(MouselookSelfVisibility.SHOW_ALL, showAllSnap.visibility)
            assertEquals(SELF_AVATAR_LOCAL_ID, showAllSnap.selfLocalId)
            assertEquals(SELF_AVATAR_UUID, showAllSnap.selfAvatarId)
            assertTrue(showAllSnap.headRiggedAttachmentRootIds.isEmpty())
            assertFalse(showAllSnap.shouldHideSelfAvatarForRender())
            assertTrue(showAllSnap.shouldSkipSelfAvatarInPick())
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

    private fun assertAllSixPickEntrypointsHit(
        coordinator: SharedViewportPickCoordinator,
        tapHits: MutableList<PickHit>,
        secondaryHits: MutableList<PickHit>,
        expectedLocalId: Long,
        label: String,
    ) {
        tapHits.clear()
        secondaryHits.clear()
        val stylusHits = ArrayList<PickHit>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()

        assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
        assertEquals("$label: tap hit count", 1, tapHits.size)
        assertEquals("$label: tap target", expectedLocalId, tapHits[0].obj.localId)

        assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
        assertEquals("$label: secondary pick hit count", 1, secondaryHits.size)
        assertEquals("$label: secondary pick target", expectedLocalId, secondaryHits[0].obj.localId)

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
        assertEquals("$label: hover hit count", 1, hoverTargets.size)
        assertEquals("$label: hover target", expectedLocalId, hoverTargets[0]?.localId)

        val screenHit = coordinator.pickAtScreen(500f, 500f, 1000, 1000)
        assertEquals("$label: screen pick target", expectedLocalId, screenHit?.obj?.localId)

        assertTrue(
            coordinator.dispatchStylusContextPick(500f, 500f, 1000, 1000, { it() }) { stylusHits += it },
        )
        assertEquals("$label: stylus pick hit count", 1, stylusHits.size)
        assertEquals("$label: stylus pick target", expectedLocalId, stylusHits[0].obj.localId)

        val centerHit = coordinator.pickCenter(1000, 1000, 1f)
        assertEquals("$label: center pick target", expectedLocalId, centerHit?.obj?.localId)
    }

    @Test
    fun mouselookSuppressesSelfAvatarAndAttachmentWhenHideAll() {
        val scene = buildScene(includeWornAttachment = true)
        val cameraRig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits = ArrayList<PickHit>()
        val secondaryHits = ArrayList<PickHit>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            mouselookSelfVisibility = { MouselookSelfVisibility.HIDE_ALL },
            onWorldPick = { tapHits += it },
            onSecondaryPick = { secondaryHits += it },
        )
        try {
            assertAllSixPickEntrypointsHit(
                coordinator = coordinator,
                tapHits = tapHits,
                secondaryHits = secondaryHits,
                expectedLocalId = BACKGROUND_PRIM_LOCAL_ID,
                label = "Mouselook HIDE_ALL",
            )
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun mouselookHideHeadOnlyPicksVisibleChestAndSkipsHeadSlotRiggedHeadAndSelfAvatarBox() {
        val headMeshId = UUID(0xD001L, 1L)
        fun addHiddenHeadAttachments(targetScene: SceneStore) {
            val skullLocalId = 102L
            val riggedHeadRootLocalId = 103L
            val riggedHeadChildLocalId = 104L
            targetScene.putForTest(
                SimObject(
                    localId = skullLocalId,
                    fullId = UUID(0xA002L, skullLocalId),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 2, // Skull (head region)
                    position = Vec3(0f, -2.0f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                ),
            )
            targetScene.putForTest(
                SimObject(
                    localId = riggedHeadRootLocalId,
                    fullId = UUID(0xA002L, riggedHeadRootLocalId),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 40, // Avatar Center (non-head slot, head-rigged mesh)
                    position = Vec3(0f, -1.8f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                    sculpt = SculptInfo(assetId = headMeshId, type = 5),
                ),
            )
            targetScene.putForTest(
                SimObject(
                    localId = riggedHeadChildLocalId,
                    fullId = UUID(0xA002L, riggedHeadChildLocalId),
                    pcode = PCode.PRIM,
                    parentId = riggedHeadRootLocalId,
                    attachmentPoint = 0,
                    position = Vec3(0f, -0.3f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                ),
            )
        }

        // 1. Visible Chest attachment is picked across all 6 entrypoints while closer head-slot
        //    and non-head rigged-head linkset prims are skipped.
        val sceneWithChest = buildScene(includeWornAttachment = true).also(::addHiddenHeadAttachments)
        val cameraRig1 = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits1 = ArrayList<PickHit>()
        val secondaryHits1 = ArrayList<PickHit>()
        val snapshot1 = MouselookSelfVisibilitySnapshot.resolve(
            scene = sceneWithChest,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_UUID,
            isHeadRiggedMesh = { it == headMeshId },
        )
        val (coordinator1, pool1) = buildCoordinator(
            scene = sceneWithChest,
            cameraRig = cameraRig1,
            mouselookSelfVisibility = { MouselookSelfVisibility.HIDE_HEAD_ONLY },
            mouselookSelfVisibilitySnapshotProvider = { snapshot1 },
            isHeadRiggedMesh = { it == headMeshId },
            onWorldPick = { tapHits1 += it },
            onSecondaryPick = { secondaryHits1 += it },
        )
        try {
            assertAllSixPickEntrypointsHit(
                coordinator = coordinator1,
                tapHits = tapHits1,
                secondaryHits = secondaryHits1,
                expectedLocalId = WORN_ATTACHMENT_LOCAL_ID,
                label = "Mouselook HIDE_HEAD_ONLY visible Chest",
            )
        } finally {
            pool1.shutdown()
        }

        // 2. Without the Chest attachment, only hidden head attachments + self avatar box sit in
        //    front of the background prim: all 6 entrypoints must skip them and hit background prim.
        val sceneWithoutChest = buildScene(includeWornAttachment = false).also(::addHiddenHeadAttachments)
        val cameraRig2 = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits2 = ArrayList<PickHit>()
        val secondaryHits2 = ArrayList<PickHit>()
        val snapshot2 = MouselookSelfVisibilitySnapshot.resolve(
            scene = sceneWithoutChest,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_UUID,
            isHeadRiggedMesh = { it == headMeshId },
        )
        val (coordinator2, pool2) = buildCoordinator(
            scene = sceneWithoutChest,
            cameraRig = cameraRig2,
            mouselookSelfVisibility = { MouselookSelfVisibility.HIDE_HEAD_ONLY },
            mouselookSelfVisibilitySnapshotProvider = { snapshot2 },
            isHeadRiggedMesh = { it == headMeshId },
            onWorldPick = { tapHits2 += it },
            onSecondaryPick = { secondaryHits2 += it },
        )
        try {
            assertAllSixPickEntrypointsHit(
                coordinator = coordinator2,
                tapHits = tapHits2,
                secondaryHits = secondaryHits2,
                expectedLocalId = BACKGROUND_PRIM_LOCAL_ID,
                label = "Mouselook HIDE_HEAD_ONLY background past self avatar and hidden heads",
            )
        } finally {
            pool2.shutdown()
        }
    }

    @Test
    fun mouselookHideHeadOnlyPicksNonHeadWornAnimeshWhileSkippingHeadSlotAnimeshAndAvatarRiggedHead() {
        val headMeshId = UUID(0xD002L, 1L)
        val headSlotAnimeshLocalId = 102L
        val avatarRiggedHeadLocalId = 103L
        val animeshRootLocalId = 104L
        val animeshChildLocalId = 105L

        val scene = buildScene(includeWornAttachment = false).apply {
            // Closer head-slot Animesh on Skull (slot 2) -> must be skipped.
            putForTest(
                SimObject(
                    localId = headSlotAnimeshLocalId,
                    fullId = UUID(0xA002L, headSlotAnimeshLocalId),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 2,
                    position = Vec3(0f, -2.1f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                    sculpt = SculptInfo(assetId = headMeshId, type = 5),
                    isAnimesh = true,
                ),
            )
            // Closer avatar-bound rigged head on Avatar Center (slot 40) -> must be skipped.
            putForTest(
                SimObject(
                    localId = avatarRiggedHeadLocalId,
                    fullId = UUID(0xA002L, avatarRiggedHeadLocalId),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 40,
                    position = Vec3(0f, -1.8f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                    sculpt = SculptInfo(assetId = headMeshId, type = 5),
                ),
            )
            // Non-head worn Animesh linkset on Chest (slot 1): root carries isAnimesh = true,
            // child prim carries head-weighted mesh (isAnimesh = false) and sits closer along the ray.
            putForTest(
                SimObject(
                    localId = animeshRootLocalId,
                    fullId = UUID(0xA002L, animeshRootLocalId),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 1,
                    position = Vec3(0f, -0.9f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                    sculpt = SculptInfo(assetId = headMeshId, type = 5),
                    isAnimesh = true,
                ),
            )
            putForTest(
                SimObject(
                    localId = animeshChildLocalId,
                    fullId = UUID(0xA002L, animeshChildLocalId),
                    pcode = PCode.PRIM,
                    parentId = animeshRootLocalId,
                    attachmentPoint = 0,
                    position = Vec3(0f, -0.3f, 0f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                    sculpt = SculptInfo(assetId = headMeshId, type = 5),
                    isAnimesh = false,
                ),
            )
        }

        val cameraRig = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits = ArrayList<PickHit>()
        val secondaryHits = ArrayList<PickHit>()
        val snapshot = MouselookSelfVisibilitySnapshot.resolve(
            scene = scene,
            isMouselook = true,
            visibility = MouselookSelfVisibility.HIDE_HEAD_ONLY,
            selfLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_UUID,
            isHeadRiggedMesh = { it == headMeshId },
        )
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            cameraRig = cameraRig,
            mouselookSelfVisibility = { MouselookSelfVisibility.HIDE_HEAD_ONLY },
            mouselookSelfVisibilitySnapshotProvider = { snapshot },
            isHeadRiggedMesh = { it == headMeshId },
            onWorldPick = { tapHits += it },
            onSecondaryPick = { secondaryHits += it },
        )
        try {
            assertAllSixPickEntrypointsHit(
                coordinator = coordinator,
                tapHits = tapHits,
                secondaryHits = secondaryHits,
                expectedLocalId = animeshChildLocalId,
                label = "Mouselook HIDE_HEAD_ONLY non-head worn Animesh",
            )
        } finally {
            pool.shutdown()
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
    fun mouselookShowAllFromMouselookEyeHitsDistantWorldPrimAndVisibleWornAttachmentAcrossAllEntrypoints() {
        // True mouselook eye pose inside the standing self avatar OBB at (70, 70, 27) with scale.z = 2.0
        // (half-height 1.0m, eyeOffsetZ = 0.835m -> eye at z = 27.835m).
        val mouselookEyePose = CameraPose(
            eye = Vec3(70f, 70f, 27.835f),
            center = Vec3(70f, 75f, 27.835f),
            up = Vec3(0f, 0f, 1f),
        )

        // 1. Without a worn attachment blocking the forward mouselook ray, all six pick entrypoints
        //    (plus stylus context pick) must skip the self avatar OBB and hit BACKGROUND_PRIM_LOCAL_ID.
        val sceneWithoutAttachment = buildScene(includeWornAttachment = false)
        val publishedShowAll1 = MouselookSelfVisibilitySnapshot.resolve(
            scene = sceneWithoutAttachment,
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
            selfLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_UUID,
        )
        val cameraRig1 = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits1 = ArrayList<PickHit>()
        val secondaryHits1 = ArrayList<PickHit>()
        val (coordinator1, pool1) = buildCoordinator(
            scene = sceneWithoutAttachment,
            cameraRig = cameraRig1,
            pose = mouselookEyePose,
            mouselookSelfVisibility = { MouselookSelfVisibility.SHOW_ALL },
            mouselookSelfVisibilitySnapshotProvider = { publishedShowAll1 },
            onWorldPick = { tapHits1 += it },
            onSecondaryPick = { secondaryHits1 += it },
        )
        try {
            assertSame(
                "SHOW_ALL mouselook must reuse matching published frame snapshot",
                publishedShowAll1,
                coordinator1.resolveMouselookSelfVisibilitySnapshot(),
            )
            assertAllSixPickEntrypointsHit(
                coordinator = coordinator1,
                tapHits = tapHits1,
                secondaryHits = secondaryHits1,
                expectedLocalId = BACKGROUND_PRIM_LOCAL_ID,
                label = "Mouselook SHOW_ALL distant background prim",
            )
            assertTrue(coordinator1.dispatchAltFocusPick(500f, 500f, 1000, 1000) { it() })
            assertEquals(CameraMode.FOCUS, cameraRig1.mode)
            assertEquals(BACKGROUND_PRIM_LOCAL_ID, cameraRig1.focusTarget?.localId)
        } finally {
            pool1.shutdown()
        }

        // 2. With a visible worn attachment placed along the forward mouselook ray,
        //    all six pick entrypoints (plus stylus context pick) must hit the worn attachment.
        val forwardAttachmentLocalId = 105L
        val sceneWithForwardAttachment = buildScene(includeWornAttachment = false).apply {
            putForTest(
                SimObject(
                    localId = forwardAttachmentLocalId,
                    fullId = UUID(0xA002L, forwardAttachmentLocalId),
                    pcode = PCode.PRIM,
                    parentId = SELF_AVATAR_LOCAL_ID,
                    attachmentPoint = 1, // Chest (non-HUD body attachment)
                    position = Vec3(0f, 1.0f, 0.5f),
                    scale = Vec3(1.2f, 1.2f, 1.2f),
                    params = PrimParams(),
                ),
            )
        }
        val publishedShowAll2 = MouselookSelfVisibilitySnapshot.resolve(
            scene = sceneWithForwardAttachment,
            isMouselook = true,
            visibility = MouselookSelfVisibility.SHOW_ALL,
            selfLocalId = SELF_AVATAR_LOCAL_ID,
            selfAvatarId = SELF_AVATAR_UUID,
        )
        val cameraRig2 = CameraRig().apply { selectMode(CameraMode.MOUSELOOK) }
        val tapHits2 = ArrayList<PickHit>()
        val secondaryHits2 = ArrayList<PickHit>()
        val (coordinator2, pool2) = buildCoordinator(
            scene = sceneWithForwardAttachment,
            cameraRig = cameraRig2,
            pose = mouselookEyePose,
            mouselookSelfVisibility = { MouselookSelfVisibility.SHOW_ALL },
            mouselookSelfVisibilitySnapshotProvider = { publishedShowAll2 },
            onWorldPick = { tapHits2 += it },
            onSecondaryPick = { secondaryHits2 += it },
        )
        try {
            assertSame(
                "SHOW_ALL mouselook must reuse matching published frame snapshot",
                publishedShowAll2,
                coordinator2.resolveMouselookSelfVisibilitySnapshot(),
            )
            assertAllSixPickEntrypointsHit(
                coordinator = coordinator2,
                tapHits = tapHits2,
                secondaryHits = secondaryHits2,
                expectedLocalId = forwardAttachmentLocalId,
                label = "Mouselook SHOW_ALL visible worn attachment",
            )
            assertTrue(coordinator2.dispatchAltFocusPick(500f, 500f, 1000, 1000) { it() })
            assertEquals(CameraMode.FOCUS, cameraRig2.mode)
            assertEquals(forwardAttachmentLocalId, cameraRig2.focusTarget?.localId)
        } finally {
            pool2.shutdown()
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
