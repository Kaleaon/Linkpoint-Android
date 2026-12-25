package app.linkpoint.viewer.world.shared

import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.BeaconClassifier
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executor

class SharedViewportPickCoordinatorAttachmentResolutionTest {

    private companion object {
        const val SELF_AVATAR_LOCAL_ID = 100L
        const val SELF_ATTACHMENT_LOCAL_ID = 101L
        const val OTHER_AVATAR_LOCAL_ID = 200L
        const val OTHER_ATTACHMENT_LOCAL_ID = 201L

        val SELF_AVATAR_UUID: UUID = UUID(0xA001L, SELF_AVATAR_LOCAL_ID)
        val OTHER_AVATAR_UUID: UUID = UUID(0xB001L, OTHER_AVATAR_LOCAL_ID)
        val OTHER_ATTACHMENT_UUID: UUID = UUID(0xB002L, OTHER_ATTACHMENT_LOCAL_ID)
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

    private fun buildOtherResidentScene(
        attachmentFlags: Long = 0L,
        attachmentClickAction: Int = ClickAction.TOUCH,
    ): SceneStore {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = SELF_AVATAR_LOCAL_ID,
                fullId = SELF_AVATAR_UUID,
                pcode = PCode.AVATAR,
                position = Vec3(50f, 50f, 27f),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = OTHER_AVATAR_LOCAL_ID,
                fullId = OTHER_AVATAR_UUID,
                pcode = PCode.AVATAR,
                position = Vec3(70f, 70f, 27f),
                scale = Vec3(0.6f, 0.6f, 2.0f),
            ),
        )
        // Attachment mesh positioned directly in front of the resident's torso along the camera ray.
        scene.putForTest(
            SimObject(
                localId = OTHER_ATTACHMENT_LOCAL_ID,
                fullId = OTHER_ATTACHMENT_UUID,
                pcode = PCode.PRIM,
                parentId = OTHER_AVATAR_LOCAL_ID,
                attachmentPoint = 1,
                position = Vec3(0f, -1.0f, 0f),
                scale = Vec3(1.2f, 1.2f, 1.2f),
                params = PrimParams(),
                updateFlags = attachmentFlags,
                clickAction = attachmentClickAction,
            ),
        )
        return scene
    }

    private fun buildSelfAttachmentScene(): SceneStore {
        val scene = SceneStore()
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
                localId = SELF_ATTACHMENT_LOCAL_ID,
                fullId = UUID(0xA002L, SELF_ATTACHMENT_LOCAL_ID),
                pcode = PCode.PRIM,
                parentId = SELF_AVATAR_LOCAL_ID,
                attachmentPoint = 1,
                position = Vec3(0f, -1.0f, 0f),
                scale = Vec3(1.2f, 1.2f, 1.2f),
                params = PrimParams(),
            ),
        )
        return scene
    }

    private fun buildCoordinator(
        scene: SceneStore,
        onWorldPick: ((PickHit) -> Unit)? = null,
        onSecondaryPick: ((PickHit) -> Unit)? = null,
        isBuildPickMode: () -> Boolean = { false },
        isSharedMediaInteractiveOnFirstClick: (PickHit, SimObject) -> Boolean = { _, _ -> false },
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
            cameraRig = CameraRig(),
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
            isBuildModeSelectionActive = isBuildPickMode,
            isSharedMediaInteractiveOnFirstClick = isSharedMediaInteractiveOnFirstClick,
        )
        return coordinator to pool
    }

    @Test
    fun allViewportPickEntryPointsPromoteUnscriptedNonSelfAttachmentsToWearingAvatar() {
        val scene = buildOtherResidentScene()
        var primaryHit: PickHit? = null
        var secondaryHit: PickHit? = null
        var stylusHit: PickHit? = null
        var hoverTarget: ViewportHoverTarget? = null
        val (coordinator, pool) = buildCoordinator(
            scene = scene,
            onWorldPick = { primaryHit = it },
            onSecondaryPick = { secondaryHit = it },
        )
        try {
            assertTrue(coordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            assertTrue(coordinator.dispatchSecondaryPick(500f, 500f, 1000, 1000) { it() })
            assertTrue(coordinator.dispatchStylusContextPick(500f, 500f, 1000, 1000, { it() }) { stylusHit = it })
            val centerHit = coordinator.pickCenter(1000, 1000, 1f)
            coordinator.dispatchViewportHover(
                hoverX = 500f,
                hoverY = 500f,
                viewWidth = 1000,
                viewHeight = 1000,
                resolveHudLabel = { _, _ -> "HUD" },
                resolveWorldLabel = { hit -> if (hit.isAvatar) "Resident" else "Object" },
                postToMainThread = { it() },
                onHoverTarget = { hoverTarget = it },
            )

            for ((label, hit) in listOf(
                "primaryTap" to primaryHit,
                "secondaryPick" to secondaryHit,
                "stylusPick" to stylusHit,
                "pickCenter" to centerHit,
            )) {
                assertNotNull("$label must hit", hit)
                assertTrue("$label must promote unscripted attachment to avatar", hit!!.isAvatar)
                assertEquals("$label must resolve wearing avatar", OTHER_AVATAR_LOCAL_ID, hit.obj.localId)
                assertEquals(
                    "$label must retain sourceAttachmentHit",
                    OTHER_ATTACHMENT_LOCAL_ID,
                    hit.sourceAttachmentHit?.obj?.localId,
                )
            }
            assertEquals(OTHER_AVATAR_LOCAL_ID, hoverTarget?.localId)
            assertEquals("Resident", hoverTarget?.label)
        } finally {
            coordinator.shutdown()
            pool.clear()
        }
    }

    @Test
    fun scriptedAndSharedMediaNonSelfAttachmentsPreserveObjectTargetingWithWearingAvatar() {
        val scriptedScene = buildOtherResidentScene(attachmentFlags = BeaconClassifier.FLAG_HANDLE_TOUCH)
        var scriptedPrimaryHit: PickHit? = null
        val (scriptedCoordinator, scriptedPool) = buildCoordinator(
            scene = scriptedScene,
            onWorldPick = { scriptedPrimaryHit = it },
        )
        try {
            assertTrue(scriptedCoordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            val hit = scriptedPrimaryHit
            assertNotNull(hit)
            assertFalse(hit!!.isAvatar)
            assertEquals(OTHER_ATTACHMENT_LOCAL_ID, hit.obj.localId)
            assertEquals(OTHER_AVATAR_LOCAL_ID, hit.wearingAvatar?.localId)
        } finally {
            scriptedCoordinator.shutdown()
            scriptedPool.clear()
        }

        val mediaScene = buildOtherResidentScene()
        var mediaPrimaryHit: PickHit? = null
        val (mediaCoordinator, mediaPool) = buildCoordinator(
            scene = mediaScene,
            onWorldPick = { mediaPrimaryHit = it },
            isSharedMediaInteractiveOnFirstClick = { _, obj -> obj.localId == OTHER_ATTACHMENT_LOCAL_ID },
        )
        try {
            assertTrue(mediaCoordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            val hit = mediaPrimaryHit
            assertNotNull(hit)
            assertFalse(hit!!.isAvatar)
            assertEquals(OTHER_ATTACHMENT_LOCAL_ID, hit.obj.localId)
            assertEquals(OTHER_AVATAR_LOCAL_ID, hit.wearingAvatar?.localId)
        } finally {
            mediaCoordinator.shutdown()
            mediaPool.clear()
        }
    }

    @Test
    fun selfWornAttachmentsAndBuildStudioModeBypassAvatarPromotion() {
        val selfScene = buildSelfAttachmentScene()
        var selfTapHit: PickHit? = null
        val (selfCoordinator, selfPool) = buildCoordinator(
            scene = selfScene,
            onWorldPick = { selfTapHit = it },
        )
        try {
            assertTrue(selfCoordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            val hit = selfTapHit
            assertNotNull(hit)
            assertFalse(hit!!.isAvatar)
            assertEquals(SELF_ATTACHMENT_LOCAL_ID, hit.obj.localId)
            assertNull(hit.wearingAvatar)
        } finally {
            selfCoordinator.shutdown()
            selfPool.clear()
        }

        val otherScene = buildOtherResidentScene()
        var buildTapHit: PickHit? = null
        val (buildCoordinator, buildPool) = buildCoordinator(
            scene = otherScene,
            onWorldPick = { buildTapHit = it },
            isBuildPickMode = { true },
        )
        try {
            assertTrue(buildCoordinator.dispatchViewportTap(null, 500f, 500f, 1000, 1000) { it() })
            val hit = buildTapHit
            assertNotNull(hit)
            assertFalse(hit!!.isAvatar)
            assertEquals(OTHER_ATTACHMENT_LOCAL_ID, hit.obj.localId)
            assertNull(hit.wearingAvatar)
        } finally {
            buildCoordinator.shutdown()
            buildPool.clear()
        }
    }
}
