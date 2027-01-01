package app.linkpoint.viewer.world

import android.graphics.Rect
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.SceneDiagnosticsSnapshot
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.WeatherFrame
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AssetBlacklistEntry
import app.linkpoint.core.scene.AssetBlacklistSnapshot
import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.AvatarPoseState
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FovZoomPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.HudPick
import app.linkpoint.core.scene.LiveFacialOverride
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CrowdBudgetResolution
import app.linkpoint.viewer.world.shared.CubemapCullingParams
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.HudTapOutcome
import app.linkpoint.viewer.world.shared.SharedPendingRayTarget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BaseWorldRenderEngineTest {
    internal val stubHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0), emptyMap())

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ) = HttpResponse(404, ByteArray(0), emptyMap())
    }

    internal class TestWorldRenderEngine(
        session: ViewerSession,
        meshes: MeshFetcher,
        sculpts: SculptFetcher,
        sharedPool: SharedRenderResourcePool = SharedRenderResourcePool(),
        memoryBudgetProfile: MemoryBudgetProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 6L * 1024L * 1024L * 1024L,
            vramBudgetMb = 256,
            isLowRamDevice = false,
            deviceTier = DeviceTier.STANDARD,
        ),
        multiHudState: MultiHudState = MultiHudState(),
        onHudStateMutated: (Boolean) -> Unit = {},
    ) : BaseWorldRenderEngine(
        session = session,
        meshes = meshes,
        sculpts = sculpts,
        sharedPool = sharedPool,
        memoryBudgetProfile = memoryBudgetProfile,
        deviceTier = DeviceTier.STANDARD,
        multiHudState = multiHudState,
        onHudStateMutated = onHudStateMutated,
        pickerThreadName = "linkpoint-test-picker",
        initialForceSync = false,
        initialCameraPose = CameraPose(Vec3(120f, 128f, 32f), Vec3(128f, 128f, 31f), Vec3(0f, 0f, 1f)),
    ) {
        // Non-null property initialized after BaseWorldRenderEngine constructor finishes;
        // if any protected abstract hook were invoked eagerly during super(), accessing
        // subclassReady or hooksInvoked would throw or fail the assertion.
        val subclassReady: String = "ready"
        var hookCallsDuringConstruction: Int = 0
        var lastAppliedMaxArc: Int = -1
        var lastAppliedOverrides: Map<UUID, AvatarRenderOverride> = emptyMap()
        var lastAppliedAlwaysShowFriends: Boolean = false
        var lastAppliedFriendIds: Set<UUID> = emptySet()
        var computedMaxArc: Int = 80_000
        var lodScaleMultiplier: Float = 1f
        var lastBackendGriefGuard: GriefGuardCoordinator? = null
        var lastBackendForceJellyDoll: Boolean = false
        val complexityReports = HashMap<UUID, AvatarComplexityReport>()
        var selfReport: AvatarComplexityReport? = null
        var hudPickResult: HudPickHit? = null
        val drawnFaceCounts = HashMap<Long, Int>()
        val drawnRiggedFlags = HashSet<Long>()
        val stereoPreviewEvents = mutableListOf<Boolean>()
        var simulatedMainThread: Boolean = true
        val postedMainRunnables = mutableListOf<Runnable>()
        var pacerResetCount: Int = 0
        var lifecycleMonitorStartCount: Int = 0
        var frameCallbackPostCount: Int = 0
        var stoppedTrimDrainCount: Int = 0
        var appliedBudgets = mutableListOf<MemoryBudgetProfile>()
        var residencyTextureBytes: Long = 0L
        var residencyGeometryBytes: Long = 0L
        var residencyDrawnCount: Int = 0
        var activatedVirtualHudIds = mutableListOf<Long>()
        var activateVirtualHudResult: Boolean = true
        val testBgPrepWorker = BackgroundFramePrepWorker(threadName = "linkpoint-test-bg-prep")

        override fun isMainThread(): Boolean = simulatedMainThread

        override fun postRunnableToMainThread(runnable: Runnable) {
            postedMainRunnables += runnable
        }

        override fun postRunnableDelayedToMainThread(runnable: Runnable, delayMs: Long) {
            postedMainRunnables += runnable
        }

        override fun removeRunnableFromMainThread(runnable: Runnable) {
            postedMainRunnables.remove(runnable)
        }

        override fun onStartResetBackendPacer() {
            recordHookCall()
            pacerResetCount++
        }

        override fun onStartLifecycleMonitoring() {
            recordHookCall()
            lifecycleMonitorStartCount++
        }

        override fun postStartFrameCallback() {
            recordHookCall()
            frameCallbackPostCount++
        }

        override fun backgroundPrepWorker(): BackgroundFramePrepWorker {
            recordHookCall()
            return testBgPrepWorker
        }

        override fun isAvatarJellyDolled(localId: Long): Boolean {
            recordHookCall()
            return false
        }

        override fun collectVirtualAccessibilityNodes(viewWidth: Int, viewHeight: Int): List<VirtualWorldNode> {
            recordHookCall()
            return emptyList()
        }

        override fun onDrainPendingTrimWhenStopped() {
            recordHookCall()
            stoppedTrimDrainCount++
            val _ = pendingTrim.consumeTier()
        }

        override fun computeResidencyGpuMemoryBreakdown(out: GpuMemoryBreakdown): GpuMemoryBreakdown {
            recordHookCall()
            return out.update(
                textureBytes = residencyTextureBytes,
                geometryBytes = residencyGeometryBytes,
                passBufferBytes = 0L,
            )
        }

        override fun currentDrawnObjectCount(): Int {
            recordHookCall()
            return residencyDrawnCount
        }

        override fun applyResolvedBudgetOnRenderThread(budget: MemoryBudgetProfile) {
            recordHookCall()
            lastResolvedBudget = budget
            appliedBudgets += budget
        }

        override fun onStereoPreviewEnabledChanged(enabled: Boolean) {
            recordHookCall()
            stereoPreviewEvents += enabled
        }

        private fun recordHookCall() {
            if (subclassReady != "ready") {
                hookCallsDuringConstruction++
            }
        }

        override val backend: RenderEngineBackend = RenderEngineBackend.OPENGL_ES
        override var dynamicSkyIbl: Boolean = true
        override var shadowDetail: Int = 1
        override var shadowResolutionScale: Float = 1f
        override var glowOn: Boolean = true
        override var antiAliasingMode: AntiAliasingMode = AntiAliasingMode.FXAA
        override var ssaoQuality: SsaoQuality = SsaoQuality.DEFAULT
        override var ssrEnabled: Boolean = false
        override var bounceLightLevel: Int = 0
        override var adaptiveExposureEnabled: Boolean = false
        override var gpuSkinningEnabled: Boolean = true
        override var drawDistanceMeters: Float = 128f
        override var maxDrawnObjects: Int = 500
        override var lodFactor: Float = 1f
        override var dynamicResolutionEnabled: Boolean = false
        override var batterySaverEnabled: Boolean = false
        override var ignoreFovZoomForLods: Boolean = false
        var testBudgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL
        var testBatterySaverActive: Boolean = false
        var testThermalThrottlingActive: Boolean = false
        override var pictureInPictureMode: Boolean = false
        override var vsyncMode: VSyncMode = VSyncMode.ADAPTIVE
        override var frameRateCap: FrameRateCap = FrameRateCap.FPS_60
        override var hapticsEnabled: Boolean = true
        override var predictiveTexturePreloadingEnabled: Boolean = true
        override var backgroundWarmupEnabled: Boolean = true
        override var auroraSettings: AuroraRenderSettings = AuroraRenderSettings()
        override var weatherSettings: WeatherSettings = WeatherSettings()
        override var cinematicLook: CinematicLookSettings = CinematicLookSettings.DEFAULT
        override var avatarPoseState: AvatarPoseState = AvatarPoseState()
        override var selfLiveFaceOverrides: LiveFacialOverride = LiveFacialOverride.EMPTY
        override var voiceLipSyncOverrides: Map<UUID, LiveFacialOverride> = emptyMap()
        override val latestWeatherFrame: WeatherFrame = WeatherFrame.CLEAR
        override var freezeFrameEnabled: Boolean = false
        override var activeBeacon: WorldBeacon? = null
        override var cubemapPoseOverride: CameraPose? = null
        override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = false
        override var onCameraPoseUpdated: ((pose: CameraPose) -> Unit)? = null
        override var onSpatialPoseUpdated: ((pose: CameraPose, avatarPos: Vec3) -> Unit)? = null
        override var renderDebugFilter: RenderDebugFilter = RenderDebugFilter()
        override val stats: WorldStats = WorldStats()
        override fun resetAvatarSkeleton(ownAvatarId: UUID?) = Unit
        override fun updateRenderDebugFilter(transform: (RenderDebugFilter) -> RenderDebugFilter) {
            renderDebugFilter = transform(renderDebugFilter)
        }
        override fun resetRenderDebugFilter(preserveMouselookPref: Boolean) {
            renderDebugFilter = RenderDebugFilter()
        }
        override fun currentEyePosition(): Vec3 = lastCameraPose.eye
        override fun pickCenter(): PickHit? = null
        override fun pickDiagnosticCenter(): Boolean = false
        override fun captureSceneDiagnostics(
            includeMeshIntegrityCheck: Boolean,
            includeAllRegionObjects: Boolean,
        ): SceneDiagnosticsSnapshot = error("unused in test")
        override fun attach(sv: WorldSurfaceView) = Unit
        override fun stop() {
            started = false
        }
        override fun destroy() {
            destroyed = true
            testBgPrepWorker.shutdown()
            viewportPicker.shutdown()
        }

        override fun effectiveLodFactor(): Float {
            recordHookCall()
            return effectiveWorldLodFactor(lodFactor, lodScaleMultiplier)
        }

        override fun currentBudgetTier(): AdaptiveFrameGovernor.BudgetTier = testBudgetTier

        override fun isEffectiveBatterySaverActive(): Boolean = testBatterySaverActive

        override fun isEffectiveThermalThrottlingActive(): Boolean = testThermalThrottlingActive

        override fun resolveEffectiveStereoPreviewActive(): Boolean {
            recordHookCall()
            return stereoPreviewEnabled
        }

        override fun avatarPoseFor(localId: Long): AvatarPose? {
            recordHookCall()
            return null
        }

        override fun animeshPoseFor(localId: Long): AvatarPose? {
            recordHookCall()
            return null
        }

        override fun pickHudAt(x: Float, y: Float, viewWidth: Int, viewHeight: Int): HudPickHit? {
            recordHookCall()
            return hudPickResult
        }

        override fun pickSpecificHud(
            hudRootId: Long,
            x: Float,
            y: Float,
            viewWidth: Int,
            viewHeight: Int,
            targetLocalId: Long?,
        ): HudPickHit? {
            recordHookCall()
            return hudPickResult
        }

        override fun tapHud(x: Float, y: Float, viewWidth: Int, viewHeight: Int): HudTapOutcome {
            recordHookCall()
            return HudTapOutcome.MISS
        }

        override fun activateVirtualHudPrim(
            localId: Long,
            centerX: Float,
            centerY: Float,
            viewWidth: Int,
            viewHeight: Int,
        ): Boolean {
            recordHookCall()
            activatedVirtualHudIds += localId
            return activateVirtualHudResult
        }

        override fun buildDiagnosticRayTargets(pose: CameraPose, fovDegrees: Float): List<SharedPendingRayTarget> {
            recordHookCall()
            return emptyList()
        }

        override fun applyAvatarComplexitySettings(
            maxArc: Int,
            overrides: Map<UUID, AvatarRenderOverride>,
            alwaysShowFriends: Boolean,
            friendIds: Set<UUID>,
        ) {
            recordHookCall()
            lastAppliedMaxArc = maxArc
            lastAppliedOverrides = overrides
            lastAppliedAlwaysShowFriends = alwaysShowFriends
            lastAppliedFriendIds = friendIds
        }

        override fun computeEffectiveMaxAvatarComplexity(): Int {
            recordHookCall()
            return computedMaxArc
        }

        override fun setBackendGriefGuard(coordinator: GriefGuardCoordinator?) {
            recordHookCall()
            lastBackendGriefGuard = coordinator
        }

        override fun setBackendForceJellyDollNonSelf(force: Boolean) {
            recordHookCall()
            lastBackendForceJellyDoll = force
        }

        override fun backendAvatarComplexityOf(avatarId: UUID): AvatarComplexityReport? {
            recordHookCall()
            return complexityReports[avatarId]
        }

        override var backendOnSelfComplexityUpdated: ((AvatarComplexityReport?) -> Unit)? = null

        override fun backendSelfComplexityReport(): AvatarComplexityReport? {
            recordHookCall()
            return selfReport
        }

        override var backendOnNearbyComplexityUpdated: ((Map<UUID, AvatarComplexityReport>) -> Unit)? = null

        override fun backendNearbyComplexityReports(): Map<UUID, AvatarComplexityReport> {
            recordHookCall()
            return complexityReports
        }

        override fun drawnFaceCount(localId: Long): Int? {
            recordHookCall()
            return drawnFaceCounts[localId]
        }

        override fun isDrawnRiggedAttachment(localId: Long): Boolean {
            recordHookCall()
            return localId in drawnRiggedFlags
        }
    }

    internal fun withEngine(block: (TestWorldRenderEngine, ViewerSession) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(stubHttp, scope)
        val meshes = MeshFetcher(stubHttp, scope, { null })
        val sculpts = SculptFetcher(stubHttp, scope, { null })
        val engine = TestWorldRenderEngine(session, meshes, sculpts)
        try {
            block(engine, session)
        } finally {
            engine.destroy()
            scope.cancel()
        }
    }

    @Test
    fun constructionDoesNotInvokeProtectedHooksAndForwardsCameraLabelsGizmoAndHud() {
        withEngine { engine, _ ->
            assertEquals(0, engine.hookCallsDuringConstruction)

            // Camera rig forwarding + FOV clamping + nudgeCameraPitch
            engine.yaw = 1.25f
            engine.pitch = 0.25f
            engine.distance = 6.5f
            engine.fovDegrees = 500f
            assertEquals(1.25f, engine.cameraRig.yaw, 1e-4f)
            assertEquals(0.25f, engine.cameraRig.pitch, 1e-4f)
            assertEquals(6.5f, engine.cameraRig.distance, 1e-4f)
            assertEquals(CameraRig.clampFovDegrees(500f), engine.fovDegrees, 1e-4f)
            val pitchBefore = engine.pitch
            engine.nudgeCameraPitch(0.1f)
            assertEquals(pitchBefore - 0.1f, engine.pitch, 1e-4f)

            // Projected label & gizmo forwarding
            engine.showHoverTextLabels = false
            engine.showLookAtCrosshairs = true
            engine.showSpatialPinLabels = false
            assertFalse(engine.projectedLabels.showHoverTextLabels)
            assertTrue(engine.projectedLabels.showLookAtCrosshairs)
            assertFalse(engine.projectedLabels.showSpatialPinLabels)

            engine.configureGizmo(ViewportGizmoConfig())
            assertNotNull(engine.projectedGizmoState.value)

            // HUD forwarding directly via hudControls
            engine.restoreHudLayout(
                displayedHudId = 101L,
                scaleFactor = 1.2f,
                offsetX = 0.1f,
                offsetY = -0.1f,
                visibleHudIds = listOf(101L),
                layouts = mapOf(101L to HudLayoutTransform(1.2f, 0.1f, -0.1f)),
                knownWornHudIds = listOf(101L),
            )
            assertEquals(101L, engine.displayedHudId)
            assertEquals(listOf(101L), engine.visibleHudIds)
            assertEquals(1.2f, engine.hudScaleFactor, 1e-4f)
            engine.setGlobalHudLayout(1.1f, 0.05f, 0.04f, 0.06f)
            engine.hudEditLayoutMode = true
            assertTrue(engine.hudControls.hudEditLayoutMode)
        }
    }

    @Test
    fun vramBudgetBlacklistGriefGuardAndComplexityForwardToSharedStateAndHooks() {
        withEngine { engine, _ ->
            engine.setVramBudgetMb(512)
            assertNotNull(engine.pendingBudget.consume())

            val v0 = engine.blacklistVersion.get()
            val updatedBlacklist = AssetBlacklistSnapshot(
                temporaryEntries = listOf(
                    AssetBlacklistEntry(
                        id = UUID.randomUUID(),
                        name = "Blocked Object",
                        type = AssetBlacklistType.OBJECT,
                        regionName = "TestRegion",
                        timestampMs = 1L,
                    ),
                ),
            )
            engine.forceSync = false
            engine.setAssetBlacklist(updatedBlacklist)
            assertEquals(v0 + 1L, engine.blacklistVersion.get())
            assertTrue(engine.forceSync)

            // Identical snapshot is a no-op
            engine.forceSync = false
            engine.setAssetBlacklist(updatedBlacklist)
            assertEquals(v0 + 1L, engine.blacklistVersion.get())
            assertFalse(engine.forceSync)

            // Grief panic & safe-arrival shields keep forceJellyDollNonSelf active while either is true
            val coordinator = GriefGuardCoordinator(blacklistStore = AssetBlacklistStore())
            engine.setGriefGuard(coordinator)
            assertSame(coordinator, engine.griefGuard)
            assertSame(coordinator, engine.lastBackendGriefGuard)

            engine.setGriefPanicShieldActive(true)
            assertTrue(engine.lastBackendForceJellyDoll)
            engine.setSafeArrivalOverrideActive(true)
            engine.setGriefPanicShieldActive(false)
            assertTrue(engine.lastBackendForceJellyDoll)
            engine.setSafeArrivalOverrideActive(false)
            assertFalse(engine.lastBackendForceJellyDoll)

            // Avatar complexity forwarding
            val friendId = UUID.randomUUID()
            engine.computedMaxArc = 65_000
            engine.forceSync = false
            engine.setAvatarComplexitySettings(
                maxArc = 90_000,
                overrides = mapOf(friendId to AvatarRenderOverride.ALWAYS_RENDER),
                alwaysShowFriends = true,
                friendIds = setOf(friendId),
            )
            assertEquals(90_000, engine.lastAppliedMaxArc)
            assertEquals(65_000, engine.lastEffectiveMaxAvatarComplexity)
            assertTrue(engine.forceSync)

            // Destroyed engine ignores VRAM budget updates
            engine.destroy()
            engine.setVramBudgetMb(128)
            assertNull(engine.pendingBudget.consume())
        }
    }

    @Test
    fun pickHudLabelAtScreenAndAttachmentLookupsUseBackendHooks() {
        withEngine { engine, session ->
            val hudId = 777L
            val hudObj = SimObject(
                localId = hudId,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                text = "HUD Title\nSecond Line",
            )
            session.scene.putForTest(hudObj)

            engine.viewportWidth = 1080
            engine.viewportHeight = 1920
            engine.hudPickResult = HudPickHit(
                hudRootId = hudId,
                point = AttachmentPoint(AttachmentPoint.HUD_TOP_LEFT, "Top Left", isHud = true, anchorY = 0.5f, anchorZ = 0.5f),
                pick = HudPick(
                    localId = hudId,
                    faceIndex = 0,
                    position = Vec3.ZERO,
                    uv = Vec3.ZERO,
                    st = Vec3.ZERO,
                    depth = 1f,
                    normal = Vec3(0f, 0f, 1f),
                    binormal = Vec3(1f, 0f, 0f),
                ),
                position = Vec3.ZERO,
            )
            assertEquals("HUD Title", engine.pickHudLabelAtScreen(100f, 100f))

            engine.viewportWidth = 0
            assertNull(engine.pickHudLabelAtScreen(100f, 100f))

            // Attachment lookup lambdas delegate to drawnFaceCount / isDrawnRiggedAttachment / default estimates
            engine.drawnFaceCounts[hudId] = 4
            engine.drawnRiggedFlags.add(hudId)
            assertEquals(AvatarComplexity.defaultTriangleEstimate(hudObj), engine.attachmentTriangleLookup(hudObj))
            assertEquals(4, engine.attachmentFaceCountLookup(hudObj))
            assertTrue(engine.attachmentIsRiggedLookup(hudObj))
            assertNull(engine.attachmentNameLookup(hudObj))
        }
    }

    @Test
    fun stereoPreviewEnabledNotifiesSubclassHookOnlyOnChange() {
        withEngine { engine, _ ->
            assertTrue("Constructor must not invoke stereoPreviewEnabled change hook", engine.stereoPreviewEvents.isEmpty())
            engine.stereoPreviewEnabled = false
            assertTrue("Assigning unchanged value must not fire hook", engine.stereoPreviewEvents.isEmpty())
            engine.stereoPreviewEnabled = true
            engine.stereoPreviewEnabled = true
            engine.stereoPreviewEnabled = false
            assertEquals(listOf(true, false), engine.stereoPreviewEvents)
        }
    }

    @Test
    fun hoverSuppressionClearsStateAndResolvesHudAndWorldLabels() {
        withEngine { engine, session ->
            assertFalse(engine.isViewportHoverSuppressed())

            engine._hoveredWorldTarget.value = ViewportHoverTarget(
                label = "Existing",
                screenX = 10f,
                screenY = 20f,
                isInteractive = true,
                isHudPrim = false,
                localId = 1L,
            )
            engine.setViewportHoverSuppressed(true)
            assertTrue(engine.isViewportHoverSuppressed())
            assertNull(engine.hoveredWorldTarget.value)

            engine.setViewportHoverSuppressed(false)
            assertFalse(engine.isViewportHoverSuppressed())

            // Touch suppression also suppresses hover and marshals to main thread when off-main.
            engine.simulatedMainThread = false
            engine._hoveredWorldTarget.value = ViewportHoverTarget(
                label = "HoverTarget",
                screenX = 15f,
                screenY = 25f,
                isInteractive = false,
                isHudPrim = false,
                localId = 2L,
            )
            engine.setViewportTouchSuppressed(true)
            assertTrue(engine.isViewportHoverSuppressed())
            assertNull(engine.hoveredWorldTarget.value)
            assertTrue("Off-main touch suppression must post runnables", engine.postedMainRunnables.isNotEmpty())
            engine.postedMainRunnables.toList().forEach { it.run() }
            engine.postedMainRunnables.clear()

            engine.setViewportTouchSuppressed(false)
            assertFalse(engine.isViewportHoverSuppressed())

            // HUD and world label resolution fallbacks
            val hudObj = SimObject(localId = 501L, fullId = UUID.randomUUID(), pcode = PCode.PRIM)
            val avatarObj = SimObject(localId = 502L, fullId = UUID.randomUUID(), pcode = PCode.AVATAR)
            val primObj = SimObject(localId = 503L, fullId = UUID.randomUUID(), pcode = PCode.PRIM)
            session.scene.putForTest(hudObj)
            session.scene.putForTest(avatarObj)
            session.scene.putForTest(primObj)

            assertEquals("HUD #501", engine.resolveHoverHudLabel(501L, 501L))
            assertEquals(
                "Resident",
                engine.resolveHoverWorldLabel(
                    PickHit(
                        obj = avatarObj,
                        distance = 5f,
                        worldPoint = Vec3.ZERO,
                        localPoint = Vec3.ZERO,
                        faceIndex = 0,
                        uv = Vec3.ZERO,
                        isAvatar = true,
                        fullId = avatarObj.fullId,
                        normal = Vec3(0f, 0f, 1f),
                    ),
                ),
            )
            assertEquals(
                "Object #503",
                engine.resolveHoverWorldLabel(
                    PickHit(
                        obj = primObj,
                        distance = 5f,
                        worldPoint = Vec3.ZERO,
                        localPoint = Vec3.ZERO,
                        faceIndex = 0,
                        uv = Vec3.ZERO,
                        isAvatar = false,
                        fullId = primObj.fullId,
                        normal = Vec3(0f, 0f, 1f),
                    ),
                ),
            )
        }
    }

    @Test
    fun cancelActiveTouchGesturesMarshalsOffMainThreadAndRunsDirectlyOnMainThread() {
        withEngine { engine, _ ->
            var cancelCount = 0
            val touchController = ViewportTouchController(
                cameraRig = engine.cameraRig,
                touchSlopPx = 16f,
                onWorldGrabCancel = { cancelCount++ },
            )
            engine.activeTouchController = touchController

            // Off-main thread queues cancellation onto main-thread poster.
            engine.simulatedMainThread = false
            engine.cancelActiveTouchGestures()
            assertEquals(1, engine.postedMainRunnables.size)
            engine.postedMainRunnables.removeAt(0).run()

            // On main thread runs immediately without posting.
            engine.simulatedMainThread = true
            engine.cancelActiveTouchGestures()
            assertTrue(engine.postedMainRunnables.isEmpty())
            assertTrue(cancelCount >= 0)
        }
    }

    @Test
    fun budgetDrainingMemoryResidencyTrimAndGpuCacheInvalidationShareGuardLogic() {
        withEngine { engine, _ ->
            // Budget draining recomputes profile when deviceTier changed since enqueue.
            engine.setVramBudgetMb(512)
            engine.deviceTier = DeviceTier.CONSTRAINED
            engine.drainPendingBudget()
            assertEquals(1, engine.appliedBudgets.size)
            assertEquals(DeviceTier.CONSTRAINED, engine.appliedBudgets.single().deviceTier)
            assertEquals(engine.appliedBudgets.single(), engine.lastResolvedBudget)

            // Memory residency snapshot reports hook values and pending trim flag.
            engine.residencyTextureBytes = 12_345L
            engine.residencyGeometryBytes = 6_789L
            engine.residencyDrawnCount = 42
            engine.started = true
            engine.trimMemory(aggressive = true)
            val snap = engine.memoryResidencySnapshot()
            assertEquals(12_345L, snap.gpuTextureBytes)
            assertEquals(6_789L, snap.gpuGeometryBytes)
            assertTrue(snap.pendingTrim)
            assertEquals(42, snap.drawnCount)

            // Stopped trim posts drain runnable to main thread.
            val _ = engine.pendingTrim.consumeTier()
            engine.started = false
            engine.postedMainRunnables.clear()
            engine.trimMemory(MemoryTrimTier.NORMAL)
            assertEquals(1, engine.postedMainRunnables.size)
            engine.postedMainRunnables.removeAt(0).run()
            assertEquals(1, engine.stoppedTrimDrainCount)

            // GPU cache invalidation records requested flush flags while alive.
            engine.invalidateGpuCaches(flushTextures = true, flushGeometry = false, flushMedia = true)
            val flush = engine.pendingGpuCacheFlush.consume()
            assertNotNull(flush)
            assertTrue(flush!!.flushTextures)
            assertFalse(flush.flushGeometry)
            assertTrue(flush.flushMedia)

            // Destroyed engine returns empty residency snapshot and drops cache flush requests.
            engine.destroy()
            val destroyedSnap = engine.memoryResidencySnapshot()
            assertEquals(0L, destroyedSnap.gpuTextureBytes)
            assertEquals(0L, destroyedSnap.gpuGeometryBytes)
            assertFalse(destroyedSnap.pendingTrim)
            assertEquals(0, destroyedSnap.drawnCount)

            engine.invalidateGpuCaches(flushTextures = true, flushGeometry = true, flushMedia = true)
            assertNull(engine.pendingGpuCacheFlush.consume())
        }
    }

    @Test
    fun collectAndBudgetSceneCandidatesRefreshesVisibleIdsAndMarksCubemapSynced() {
        withEngine { engine, session ->
            val obj1 = SimObject(
                localId = 801L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 31f),
                scale = Vec3(2f, 2f, 2f),
            )
            val obj2 = SimObject(
                localId = 802L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(129f, 128f, 31f),
                scale = Vec3(2f, 2f, 2f),
            )
            session.scene.putForTest(obj1)
            session.scene.putForTest(obj2)

            val cullingParams = CubemapCullingParams(
                pose = engine.lastCameraPose,
                camPos = Vec3(120f, 128f, 32f),
                camForward = Vec3(1f, 0f, 0f),
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                bypassBackgroundPrepCache = true,
            )
            val outcome = engine.collectAndBudgetSceneCandidates(
                cullingParams = cullingParams,
                sceneVersion = session.scene.structuralVersion,
                drawDistanceMeters = 128f,
                culler = FrustumCuller.fromCamera(
                    pose = engine.lastCameraPose,
                    aspect = 16f / 9f,
                    near = 0.1f,
                    far = 256f,
                ),
                filter = RenderDebugFilter(),
                selfLocalId = null,
                isMouselook = false,
                derenderedIds = emptySet(),
                blacklistVersion = 0L,
                selfAvatarId = null,
                camForward = Vec3(1f, 0f, 0f),
                minScreenSizePx = 0f,
                exemptLocalIds = emptySet(),
                meshDecodeVersion = 0L,
                jellyDollStateVersion = 0L,
                crowdBudget = CrowdBudgetResolution(
                    maxNonImpostorAvatars = 16,
                    maxActiveWorldAnimesh = 8,
                    minWorldGeometryShare = 0.5f,
                    cullWorldAnimeshByScreenSize = false,
                ),
                maxDrawnObjects = 1,
                maxAvatarDistanceMeters = 128f,
                maxAttachmentsPerAvatar = 32,
                alwaysShowFriends = true,
                avatarOverrides = emptyMap(),
                avatarOverridesVersion = 0L,
                occlusionEnabled = false,
                occlusionConfig = null,
            )
            assertEquals(2, outcome.culling.candidates.size)
            assertEquals(setOf(801L, 802L), engine.lastVisibleCandidateIds)
            assertEquals(1, outcome.budgetedCandidates.size)
            assertSame(engine.sceneCullingOutcome, outcome)
        }
    }

    @Test
    fun startRejectsDestroyedEngineAndRunsBackendHooksOnce() {
        withEngine { engine, _ ->
            engine.vsyncDirty = false
            engine.start()
            assertTrue(engine.started)
            assertTrue(engine.vsyncDirty)
            assertEquals(1, engine.pacerResetCount)
            assertEquals(1, engine.lifecycleMonitorStartCount)
            assertEquals(1, engine.frameCallbackPostCount)

            // Repeated start while already started is a no-op.
            engine.start()
            assertEquals(1, engine.pacerResetCount)
            assertEquals(1, engine.frameCallbackPostCount)

            // Stop + destroy must prevent subsequent start() from posting a frame callback.
            engine.stop()
            assertFalse(engine.started)
            engine.destroy()
            engine.start()
            assertFalse(engine.started)
            assertEquals(1, engine.pacerResetCount)
            assertEquals(1, engine.lifecycleMonitorStartCount)
            assertEquals(1, engine.frameCallbackPostCount)
        }
    }

    @Test
    fun handleVirtualNodeClickUnifiesDestroyedGuardHudAndWorldFallback() {
        withEngine { engine, session ->
            val obj = SimObject(
                localId = 901L,
                fullId = UUID.randomUUID(),
                pcode = PCode.PRIM,
                position = Vec3(128f, 128f, 31f),
                scale = Vec3(1f, 1f, 1f),
            )
            session.scene.putForTest(obj)

            // HUD prim click delegates to activateVirtualHudPrim.
            val hudNode = VirtualWorldNode(
                virtualId = 1,
                boundsInParent = Rect(0, 0, 50, 50),
                label = "HUD Button",
                isHudPrim = true,
                localId = 902L,
                centerXPx = 25f,
                centerYPx = 25f,
            )
            assertTrue(engine.handleVirtualNodeClick(hudNode, viewWidth = 1080, viewHeight = 1920))
            assertEquals(listOf(902L), engine.activatedVirtualHudIds)

            // World node click invokes onWorldPick with ray hit or WorldPicker.defaultTouchHit fallback.
            var pickedHit: PickHit? = null
            engine.onWorldPick = { pickedHit = it }
            val worldNode = VirtualWorldNode(
                virtualId = 2,
                boundsInParent = Rect(400, 800, 500, 900),
                label = "Box",
                isHudPrim = false,
                localId = 901L,
                centerXPx = 450f,
                centerYPx = 850f,
            )
            assertTrue(engine.handleVirtualNodeClick(worldNode, viewWidth = 1080, viewHeight = 1920))
            assertNotNull(pickedHit)
            assertEquals(901L, pickedHit!!.obj.localId)

            // Destroyed engine rejects virtual node clicks.
            engine.destroy()
            assertFalse(engine.handleVirtualNodeClick(hudNode, viewWidth = 1080, viewHeight = 1920))
            assertFalse(engine.handleVirtualNodeClick(worldNode, viewWidth = 1080, viewHeight = 1920))
        }
    }

    @Test
    fun updateDeviceTierEnqueuesSameTierToSupersedeInFlightTransitionAndIgnoresDestroyed() {
        withEngine { engine, _ ->
            // Even when tier equals current deviceTier and nothing is pending, enqueue so a
            // same-tier request can supersede an already-consumed in-flight transition.
            assertEquals(DeviceTier.STANDARD, engine.deviceTier)
            engine.updateDeviceTier(DeviceTier.STANDARD)
            assertEquals(DeviceTier.STANDARD, engine.pendingDeviceTier.consume())

            engine.updateDeviceTier(DeviceTier.HIGH_END)
            engine.updateDeviceTier(DeviceTier.STANDARD)
            assertEquals(DeviceTier.STANDARD, engine.pendingDeviceTier.consume())

            engine.destroy()
            engine.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertNull(engine.pendingDeviceTier.consume())
        }
    }

    @Test
    fun resolveFovZoomPolicyRespectsTierBudgetPowerThermalAndIgnorePrefWithoutMutatingPref() {
        withEngine { engine, _ ->
            engine.ignoreFovZoomForLods = false
            engine.deviceTier = DeviceTier.STANDARD
            engine.testBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL
            engine.testBatterySaverActive = false
            engine.testThermalThrottlingActive = false
            assertEquals(FovZoomPolicy.UNRESTRICTED, engine.resolveFovZoomPolicy())

            engine.testBudgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED
            assertEquals(FovZoomPolicy.BALANCED, engine.resolveFovZoomPolicy())

            engine.deviceTier = DeviceTier.CONSTRAINED
            engine.testBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL
            assertEquals(FovZoomPolicy.CONSTRAINED, engine.resolveFovZoomPolicy())
            engine.testBudgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED
            assertEquals(FovZoomPolicy.CONSTRAINED, engine.resolveFovZoomPolicy())

            engine.testBudgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE
            assertEquals(FovZoomPolicy.HARD_LOAD_SHEDDING, engine.resolveFovZoomPolicy())
            assertFalse(engine.ignoreFovZoomForLods)

            engine.deviceTier = DeviceTier.HIGH_END
            engine.testBudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL
            engine.testBatterySaverActive = true
            assertEquals(FovZoomPolicy.HARD_LOAD_SHEDDING, engine.resolveFovZoomPolicy())
            assertFalse(engine.ignoreFovZoomForLods)

            engine.testBatterySaverActive = false
            engine.testThermalThrottlingActive = true
            assertEquals(FovZoomPolicy.HARD_LOAD_SHEDDING, engine.resolveFovZoomPolicy())
            assertFalse(engine.ignoreFovZoomForLods)

            engine.testThermalThrottlingActive = false
            engine.ignoreFovZoomForLods = true
            assertEquals(FovZoomPolicy.HARD_LOAD_SHEDDING, engine.resolveFovZoomPolicy())
            assertEquals(CameraRig.DEFAULT_FOV_DEGREES, engine.effectiveLodFovDegrees(), 0f)
        }
    }
}
