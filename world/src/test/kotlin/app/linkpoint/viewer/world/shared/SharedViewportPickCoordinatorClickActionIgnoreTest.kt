package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.BeaconClassifier
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.MultiHudState
import app.linkpoint.viewer.world.ViewportHoverTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedViewportPickCoordinatorClickActionIgnoreTest {

    private companion object {
        const val IGNORE_FRONT_LOCAL_ID = 301L
        const val REAR_VENDOR_LOCAL_ID = 302L
        const val DISABLED_FRONT_LOCAL_ID = 303L
        const val IGNORE_ROOT_LOCAL_ID = 304L
        const val IGNORE_CHILD_LOCAL_ID = 305L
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

    private fun buildCoordinator(
        scene: SceneStore,
        cameraRig: CameraRig = CameraRig().apply { selectMode(CameraMode.ORBIT) },
        isBuildModeSelectionActive: () -> Boolean = { false },
        buildPickCandidateFilterProvider: () -> ((SimObject, Vec3) -> Boolean)? = { null },
        onWorldPick: ((PickHit) -> Unit)? = null,
        onSecondaryPick: ((PickHit) -> Unit)? = null,
        onDoubleTap: ((Vec3) -> Unit)? = null,
        isReadOnlyMeasureMode: () -> Boolean = { false },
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
            ownLocalIdProvider = { null },
            selfAvatarIdProvider = { null },
            assetBlacklistProvider = { AssetBlacklistSnapshot.EMPTY },
            buildDiagnosticRayTargets = { _, _ -> emptyList() },
            onWorldPickProvider = { onWorldPick },
            onWorldSecondaryPickProvider = { onSecondaryPick },
            onDiagnosticPickProvider = { null },
            pickExecutor = Executor { it.run() },
            onWorldDoubleTapProvider = { onDoubleTap },
            buildPickCandidateFilterProvider = buildPickCandidateFilterProvider,
            isBuildModeSelectionActive = isBuildModeSelectionActive,
            isReadOnlyMeasureMode = isReadOnlyMeasureMode,
        )
        return coordinator to pool
    }

    private fun sceneWithFrontAndRear(
        frontClickAction: Int,
        frontLocalId: Long = IGNORE_FRONT_LOCAL_ID,
        rearUpdateFlags: Long = 0L,
    ): SceneStore = SceneStore().apply {
        putForTest(
            SimObject(
                localId = frontLocalId,
                fullId = UUID(0xC001L, frontLocalId),
                pcode = PCode.PRIM,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(2f, 0.5f, 2f),
                params = PrimParams(),
                clickAction = frontClickAction,
            ),
        )
        putForTest(
            SimObject(
                localId = REAR_VENDOR_LOCAL_ID,
                fullId = UUID(0xC002L, REAR_VENDOR_LOCAL_ID),
                pcode = PCode.PRIM,
                position = Vec3(70f, 74f, 27f),
                scale = Vec3(2f, 0.5f, 2f),
                params = PrimParams(),
                clickAction = ClickAction.TOUCH,
                updateFlags = rearUpdateFlags,
            ),
        )
    }

    @Test
    fun normalPlayTapHoverAndCenterPassThroughDirectAndInheritedIgnorePrims() {
        val directScene = sceneWithFrontAndRear(ClickAction.IGNORE)
        val tapHits = ArrayList<PickHit>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()
        val (coordinator, pool) = buildCoordinator(
            scene = directScene,
            isBuildModeSelectionActive = { false },
            onWorldPick = { tapHits += it },
        )
        try {
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(1, tapHits.size)
            assertEquals(REAR_VENDOR_LOCAL_ID, tapHits.single().obj.localId)

            val centerHit = coordinator.pickCenter(1000, 1000, 1f)
            assertNotNull(centerHit)
            assertEquals(REAR_VENDOR_LOCAL_ID, centerHit!!.obj.localId)

            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Obj ${it.obj.localId}" },
                postToMainThread = { it() },
                onHoverTarget = { hoverTargets += it },
            )
            assertEquals(1, hoverTargets.size)
            assertEquals(REAR_VENDOR_LOCAL_ID, hoverTargets.single()?.localId)
        } finally {
            pool.shutdown()
        }

        // Verify linkset-inherited ClickAction.IGNORE child prim also passes through.
        val inheritedScene = SceneStore().apply {
            putForTest(
                SimObject(
                    localId = IGNORE_ROOT_LOCAL_ID,
                    fullId = UUID(0xC003L, IGNORE_ROOT_LOCAL_ID),
                    pcode = PCode.PRIM,
                    position = Vec3(80f, 70f, 27f),
                    scale = Vec3(1f, 1f, 1f),
                    params = PrimParams(),
                    clickAction = ClickAction.IGNORE,
                ),
            )
            putForTest(
                SimObject(
                    localId = IGNORE_CHILD_LOCAL_ID,
                    fullId = UUID(0xC004L, IGNORE_CHILD_LOCAL_ID),
                    parentId = IGNORE_ROOT_LOCAL_ID,
                    pcode = PCode.PRIM,
                    position = Vec3(-10f, 0f, 0f),
                    scale = Vec3(2f, 0.5f, 2f),
                    params = PrimParams(),
                    clickAction = ClickAction.TOUCH,
                ),
            )
            putForTest(
                SimObject(
                    localId = REAR_VENDOR_LOCAL_ID,
                    fullId = UUID(0xC002L, REAR_VENDOR_LOCAL_ID),
                    pcode = PCode.PRIM,
                    position = Vec3(70f, 74f, 27f),
                    scale = Vec3(2f, 0.5f, 2f),
                    params = PrimParams(),
                    clickAction = ClickAction.TOUCH,
                ),
            )
        }
        val inheritedHits = ArrayList<PickHit>()
        val (inheritedCoord, inheritedPool) = buildCoordinator(
            scene = inheritedScene,
            isBuildModeSelectionActive = { false },
            onWorldPick = { inheritedHits += it },
        )
        try {
            assertTrue(inheritedCoord.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(REAR_VENDOR_LOCAL_ID, inheritedHits.single().obj.localId)
        } finally {
            inheritedPool.shutdown()
        }
    }

    @Test
    fun buildModeSelectionKeepsIgnorePrimsSelectableWithAndWithoutBuildFilters() {
        val scene = sceneWithFrontAndRear(ClickAction.IGNORE)
        var buildModeActive = true
        var activeFilter: ((SimObject, Vec3) -> Boolean)? = null
        val tapHits = ArrayList<PickHit>()
        val hoverTargets = ArrayList<ViewportHoverTarget?>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            isBuildModeSelectionActive = { buildModeActive },
            buildPickCandidateFilterProvider = { activeFilter },
            onWorldPick = { tapHits += it },
        )
        try {
            // Build Mode active without selection filters selects the front IGNORE prim.
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(IGNORE_FRONT_LOCAL_ID, tapHits.last().obj.localId)

            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { "Obj ${it.obj.localId}" },
                postToMainThread = { it() },
                onHoverTarget = { hoverTargets += it },
            )
            assertEquals(IGNORE_FRONT_LOCAL_ID, hoverTargets.last()?.localId)

            // Build Mode active WITH a permissive selection filter still selects the front IGNORE prim.
            activeFilter = { _, _ -> true }
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(IGNORE_FRONT_LOCAL_ID, tapHits.last().obj.localId)

            // Turning Build Mode off (and clearing filter) restores IGNORE pass-through.
            buildModeActive = false
            activeFilter = null
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(REAR_VENDOR_LOCAL_ID, tapHits.last().obj.localId)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun measurePicksFilteredPrimWithoutDispatchingContextOrLandActions() {
        val scene = sceneWithFrontAndRear(ClickAction.IGNORE)
        var measuring = true
        val tapHits = ArrayList<PickHit>()
        val secondaryHits = ArrayList<PickHit>()
        val stylusHits = ArrayList<PickHit>()
        val doubleTapPoints = ArrayList<Vec3>()
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            isBuildModeSelectionActive = { true },
            buildPickCandidateFilterProvider = { { obj, _ -> obj.localId != IGNORE_FRONT_LOCAL_ID } },
            onWorldPick = { tapHits += it },
            onSecondaryPick = { secondaryHits += it },
            onDoubleTap = { doubleTapPoints += it },
            isReadOnlyMeasureMode = { measuring },
        )
        try {
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(IGNORE_FRONT_LOCAL_ID, tapHits.single().obj.localId)
            assertFalse(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
            assertFalse(coordinator.dispatchStylusContextPick(500f, 500f, 1000, 1000, { it() }) { stylusHits += it })
            assertFalse(coordinator.dispatchViewportDoubleTap(null, 500f, 500f, 1000, 1000) { it() })
            assertTrue(secondaryHits.isEmpty())
            assertTrue(stylusHits.isEmpty())
            assertTrue(doubleTapPoints.isEmpty())

            // A delayed measurement pick must not fall through to normal actions after exit.
            val posted = mutableListOf<() -> Unit>()
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { posted += it })
            measuring = false
            posted.single().invoke()
            assertEquals(1, tapHits.size)

            // Explicit exit restores the selection filter and standard interaction routes.
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(REAR_VENDOR_LOCAL_ID, tapHits.last().obj.localId)
            assertTrue(coordinator.dispatchViewportDoubleTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(1, doubleTapPoints.size)
        } finally {
            pool.shutdown()
        }
    }

    @Test
    fun secondaryStylusScreenAltFocusDoubleTapAndDisabledBlockStayIntact() {
        val ignoreScene = sceneWithFrontAndRear(ClickAction.IGNORE)
        val cameraRig = CameraRig().apply { selectMode(CameraMode.ORBIT) }
        val secondaryHits = ArrayList<PickHit>()
        val stylusHits = ArrayList<PickHit>()
        val doubleTapPoints = ArrayList<Vec3>()
        val (coordinator, pool) = buildCoordinator(
            scene = ignoreScene,
            cameraRig = cameraRig,
            isBuildModeSelectionActive = { false },
            onSecondaryPick = { secondaryHits += it },
            onDoubleTap = { doubleTapPoints += it },
        )
        try {
            assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
            assertEquals(IGNORE_FRONT_LOCAL_ID, secondaryHits.single().obj.localId)

            assertTrue(
                coordinator.dispatchStylusContextPick(500f, 500f, 1000, 1000, { it() }) {
                    stylusHits += it
                },
            )
            assertEquals(IGNORE_FRONT_LOCAL_ID, stylusHits.single().obj.localId)

            val screenHit = coordinator.pickAtScreen(500f, 500f, 1000, 1000)
            assertNotNull(screenHit)
            assertEquals(IGNORE_FRONT_LOCAL_ID, screenHit!!.obj.localId)

            assertTrue(coordinator.dispatchAltFocusPick(500f, 500f, 1000, 1000) { it() })
            assertEquals(IGNORE_FRONT_LOCAL_ID, cameraRig.focusTarget?.localId)

            assertTrue(coordinator.dispatchViewportDoubleTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(1, doubleTapPoints.size)
            assertTrue(
                "Double-tap landing must hit front IGNORE prim at y~69.75, got ${doubleTapPoints.single()}",
                doubleTapPoints.single().y < 71f,
            )
        } finally {
            pool.shutdown()
        }

        // Front ClickAction.DISABLED prim must still block normal taps and center picks.
        val disabledScene = sceneWithFrontAndRear(ClickAction.DISABLED, frontLocalId = DISABLED_FRONT_LOCAL_ID)
        val disabledTapHits = ArrayList<PickHit>()
        val (disabledCoord, disabledPool) = buildCoordinator(
            scene = disabledScene,
            isBuildModeSelectionActive = { false },
            onWorldPick = { disabledTapHits += it },
        )
        try {
            assertTrue(disabledCoord.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertEquals(DISABLED_FRONT_LOCAL_ID, disabledTapHits.single().obj.localId)
            assertEquals(DISABLED_FRONT_LOCAL_ID, disabledCoord.pickCenter(1000, 1000, 1f)?.obj?.localId)
        } finally {
            disabledPool.shutdown()
        }
    }

    @Test
    fun pickAtScreenSkipsIgnorePrimsOnlyWhenRequestedAndDisabledStillBlocks() {
        val directScene = sceneWithFrontAndRear(ClickAction.IGNORE)
        val (directCoord, directPool) = buildCoordinator(scene = directScene)
        try {
            // Default four-argument pickAtScreen still hits front ClickAction.IGNORE prim.
            val defaultHit = directCoord.pickAtScreen(500f, 500f, 1000, 1000)
            assertNotNull(defaultHit)
            assertEquals(IGNORE_FRONT_LOCAL_ID, defaultHit!!.obj.localId)

            // Opt-in ignoreClickActionIgnore = true skips the front ClickAction.IGNORE prim.
            val filteredHit = directCoord.pickAtScreen(500f, 500f, 1000, 1000, ignoreClickActionIgnore = true)
            assertNotNull(filteredHit)
            assertEquals(REAR_VENDOR_LOCAL_ID, filteredHit!!.obj.localId)
        } finally {
            directPool.shutdown()
        }

        // Front ClickAction.DISABLED prim continues to block even when ignoreClickActionIgnore = true.
        val disabledScene = sceneWithFrontAndRear(ClickAction.DISABLED, frontLocalId = DISABLED_FRONT_LOCAL_ID)
        val (disabledCoord, disabledPool) = buildCoordinator(scene = disabledScene)
        try {
            val disabledHit = disabledCoord.pickAtScreen(500f, 500f, 1000, 1000, ignoreClickActionIgnore = true)
            assertNotNull(disabledHit)
            assertEquals(DISABLED_FRONT_LOCAL_ID, disabledHit!!.obj.localId)
        } finally {
            disabledPool.shutdown()
        }
    }

    @Test
    fun touchGrabPassesThroughIgnorePrimForHoldDragAndReleaseAndBlocksOnDisabled() {
        data class TouchEvent(
            val phase: String,
            val localId: Long,
            val faceIndex: Int,
            val uv: Vec3,
            val st: Vec3,
        )

        val ignoreScene = sceneWithFrontAndRear(
            frontClickAction = ClickAction.IGNORE,
            rearUpdateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH,
        )
        val (viewportPicker, pool) = buildCoordinator(scene = ignoreScene)
        try {
            var nowMs = 1_000L
            val events = mutableListOf<TouchEvent>()
            val touchGrab = SharedInWorldTouchGrabCoordinator(
                viewportPicker = viewportPicker,
                isDestroyed = { false },
                isDiagnosticPickMode = { false },
                sceneObjectProvider = ignoreScene::get,
                performHaptic = { _, _ -> },
                beginTouchObject = { localId, faceIndex, _, uv, st, _, _ ->
                    events += TouchEvent("begin", localId, faceIndex, uv, st)
                    true
                },
                updateTouchObject = { localId, faceIndex, _, uv, st, _, _ ->
                    events += TouchEvent("update", localId, faceIndex, uv, st)
                    true
                },
                endTouchObject = { localId, faceIndex, _, uv, st, _, _ ->
                    events += TouchEvent("end", localId, faceIndex, uv, st)
                },
                nowMsProvider = { nowMs },
                updateMinIntervalMs = 50L,
            )

            // Hold passes through front ClickAction.IGNORE prim and grabs rear scripted prim.
            assertTrue(touchGrab.onWorldGrabHold(1000, 1000, 500f, 500f))
            assertTrue(touchGrab.hasActiveGrab)
            assertEquals(1, events.size)
            assertEquals("begin", events[0].phase)
            assertEquals(REAR_VENDOR_LOCAL_ID, events[0].localId)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_FACE, events[0].faceIndex)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[0].uv)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[0].st)

            // Drag repick passes through front ClickAction.IGNORE prim and updates UV/ST.
            nowMs = 1_060L
            touchGrab.onWorldGrabMove(1000, 1000, 530f, 500f)
            assertEquals(2, events.size)
            assertEquals("update", events[1].phase)
            assertEquals(REAR_VENDOR_LOCAL_ID, events[1].localId)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_FACE, events[1].faceIndex)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[1].uv)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[1].st)
            assertNotEquals(events[0].uv, events[1].uv)
            assertNotEquals(events[0].st, events[1].st)

            // Release repick passes through front ClickAction.IGNORE prim with valid UV/ST.
            touchGrab.onWorldGrabUp(1000, 1000, 550f, 510f)
            assertFalse(touchGrab.hasActiveGrab)
            assertEquals(3, events.size)
            assertEquals("end", events[2].phase)
            assertEquals(REAR_VENDOR_LOCAL_ID, events[2].localId)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_FACE, events[2].faceIndex)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[2].uv)
            assertNotEquals(SharedInWorldTouchGrabCoordinator.TOUCH_INVALID_TEXCOORD, events[2].st)
            assertNotEquals(events[1].uv, events[2].uv)
            assertNotEquals(events[1].st, events[2].st)
        } finally {
            pool.shutdown()
        }

        // Front ClickAction.DISABLED prim must still block touch grab start behind it.
        val disabledScene = sceneWithFrontAndRear(
            frontClickAction = ClickAction.DISABLED,
            frontLocalId = DISABLED_FRONT_LOCAL_ID,
            rearUpdateFlags = BeaconClassifier.FLAG_HANDLE_TOUCH,
        )
        val (disabledPicker, disabledPool) = buildCoordinator(scene = disabledScene)
        try {
            val begunIds = mutableListOf<Long>()
            val touchGrab = SharedInWorldTouchGrabCoordinator(
                viewportPicker = disabledPicker,
                isDestroyed = { false },
                isDiagnosticPickMode = { false },
                sceneObjectProvider = disabledScene::get,
                performHaptic = { _, _ -> },
                beginTouchObject = { localId, _, _, _, _, _, _ ->
                    begunIds += localId
                    true
                },
                updateTouchObject = { _, _, _, _, _, _, _ -> true },
                endTouchObject = { _, _, _, _, _, _, _ -> },
            )
            assertFalse(touchGrab.onWorldGrabHold(1000, 1000, 500f, 500f))
            assertFalse(touchGrab.hasActiveGrab)
            assertTrue(begunIds.isEmpty())
        } finally {
            disabledPool.shutdown()
        }
    }
}
