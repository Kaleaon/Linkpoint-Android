package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.DevicePowerDisplayMonitor
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.shared.ViewportGizmoConfig
import app.linkpoint.viewer.world.shared.ViewportGizmoKind
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class WorldScreenSyncFlowPartitionComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingWorldRenderEngine : FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT) {
        val gizmoConfigs = mutableListOf<ViewportGizmoConfig>()
        var drawDistanceWriteCount = 0
        var dynamicSkyIblWriteCount = 0
        var selectedLocalIdsWriteCount = 0

        override var drawDistanceMeters: Float
            get() = super.drawDistanceMeters
            set(value) {
                drawDistanceWriteCount++
                super.drawDistanceMeters = value
            }

        override var dynamicSkyIbl: Boolean
            get() = super.dynamicSkyIbl
            set(value) {
                dynamicSkyIblWriteCount++
                super.dynamicSkyIbl = value
            }

        override var selectedLocalIds: Set<Long>
            get() = super.selectedLocalIds
            set(value) {
                selectedLocalIdsWriteCount++
                super.selectedLocalIds = value
            }

        override fun configureGizmo(config: ViewportGizmoConfig) {
            gizmoConfigs += config
            super.configureGizmo(config)
        }
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val host = app.host
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }

    @Suppress("UNCHECKED_CAST")
    private fun objectPropertiesFlow(session: ViewerSession): MutableStateFlow<Map<UUID, ObjectInspectInfo>> {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<Map<UUID, ObjectInspectInfo>>
    }

    private fun testPickHit(localId: Long, fullId: UUID): PickHit = PickHit(
        obj = SimObject(localId = localId, fullId = fullId),
        distance = 3f,
        worldPoint = Vec3(10f, 10f, 25f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3.ZERO,
        isAvatar = false,
        fullId = fullId,
    )

    @Test
    fun syncViewportGizmoEffectsScopesObjectPropertiesToSelectedBuildTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val propsFlow = objectPropertiesFlow(app.host.session)
        propsFlow.value = emptyMap()
        val renderer = RecordingWorldRenderEngine()
        lateinit var state: WorldScreenState
        var rootRecompositions = 0

        try {
            composeRule.setContent {
                rootRecompositions++
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                with(state) {
                    SyncViewportGizmoEffects()
                    WorldToolAndSessionEffects()
                }
            }
            composeRule.waitForIdle()

            assertEquals("Initial composition must run root once", 1, rootRecompositions)
            assertEquals(
                "Inactive gizmo must not subscribe to host.session.objectProperties",
                0,
                propsFlow.subscriptionCount.value,
            )
            val initialGizmoCalls = renderer.gizmoConfigs.size
            val initialSelectedWrites = renderer.selectedLocalIdsWriteCount
            assertEquals(1, initialGizmoCalls)
            assertEquals(ViewportGizmoKind.NONE, renderer.gizmoConfigs.last().kind)
            assertFalse(renderer.gizmoConfigs.last().isObjectLocked)

            // Region-wide objectProperties emissions while activeTool != BUILD_STUDIO must not configureGizmo or recompose root.
            repeat(5) { idx ->
                val randomId = UUID.randomUUID()
                propsFlow.value = propsFlow.value + (
                    randomId to ObjectInspectInfo(
                        objectId = randomId,
                        name = "RegionPrim$idx",
                        ownerMask = ObjectPermissionsLogic.PERM_COPY,
                    )
                    )
                composeRule.waitForIdle()
            }
            assertEquals(0, propsFlow.subscriptionCount.value)
            assertEquals(initialGizmoCalls, renderer.gizmoConfigs.size)
            assertEquals(initialSelectedWrites, renderer.selectedLocalIdsWriteCount)
            assertEquals(1, rootRecompositions)

            // Entering BUILD_STUDIO with no target still must not subscribe to objectProperties.
            state.activeTool = ActiveWorldTool.BUILD_STUDIO
            composeRule.waitForIdle()
            assertEquals(0, propsFlow.subscriptionCount.value)
            val buildNoTargetCalls = renderer.gizmoConfigs.size
            assertEquals(ViewportGizmoKind.BUILD_STUDIO, renderer.gizmoConfigs.last().kind)
            val unrelatedId = UUID.randomUUID()
            propsFlow.value = propsFlow.value + (
                unrelatedId to ObjectInspectInfo(
                    objectId = unrelatedId,
                    name = "UnrelatedPrim",
                    ownerMask = ObjectPermissionsLogic.PERM_COPY,
                )
                )
            composeRule.waitForIdle()
            assertEquals(buildNoTargetCalls, renderer.gizmoConfigs.size)

            // Selecting a primary build target subscribes to objectProperties via distinctUntilChanged lock boolean.
            val targetId = UUID.randomUUID()
            val unlockedMask = ObjectPermissionsLogic.PERM_MOVE or ObjectPermissionsLogic.PERM_COPY
            val lockedMask = ObjectPermissionsLogic.PERM_COPY
            propsFlow.value = propsFlow.value + (
                targetId to ObjectInspectInfo(
                    objectId = targetId,
                    name = "TargetPrim",
                    ownerMask = unlockedMask,
                )
                )
            state.buildStudioTarget = testPickHit(localId = 101L, fullId = targetId) to BuildStudioTab.OBJECT
            composeRule.waitForIdle()

            assertEquals(1, propsFlow.subscriptionCount.value)
            val afterTargetSelectCalls = renderer.gizmoConfigs.size
            assertFalse(renderer.gizmoConfigs.last().isObjectLocked)

            // Unrelated object updates must not trigger configureGizmo.
            val otherId = UUID.randomUUID()
            propsFlow.value = propsFlow.value + (
                otherId to ObjectInspectInfo(
                    objectId = otherId,
                    name = "OtherPrim",
                    ownerMask = lockedMask,
                )
                )
            composeRule.waitForIdle()
            assertEquals(
                "Unrelated objectProperties emission must not call configureGizmo",
                afterTargetSelectCalls,
                renderer.gizmoConfigs.size,
            )

            // Updating a non-lock field on the target must not trigger configureGizmo.
            propsFlow.value = propsFlow.value + (
                targetId to ObjectInspectInfo(
                    objectId = targetId,
                    name = "TargetPrimRenamed",
                    ownerMask = unlockedMask,
                )
                )
            composeRule.waitForIdle()
            assertEquals(
                "Unchanged lock bit on target must not call configureGizmo",
                afterTargetSelectCalls,
                renderer.gizmoConfigs.size,
            )

            // Toggling the target ownerMask lock bit must immediately reconfigure the gizmo.
            propsFlow.value = propsFlow.value + (
                targetId to ObjectInspectInfo(
                    objectId = targetId,
                    name = "TargetPrimRenamed",
                    ownerMask = lockedMask,
                )
                )
            composeRule.waitForIdle()
            assertEquals(afterTargetSelectCalls + 1, renderer.gizmoConfigs.size)
            assertTrue(renderer.gizmoConfigs.last().isObjectLocked)

            // Unlocking the target must immediately clear isObjectLocked.
            propsFlow.value = propsFlow.value + (
                targetId to ObjectInspectInfo(
                    objectId = targetId,
                    name = "TargetPrimRenamed",
                    ownerMask = unlockedMask,
                )
                )
            composeRule.waitForIdle()
            assertEquals(afterTargetSelectCalls + 2, renderer.gizmoConfigs.size)
            assertFalse(renderer.gizmoConfigs.last().isObjectLocked)

            // Leaving BUILD_STUDIO drops the objectProperties subscription immediately.
            state.activeTool = ActiveWorldTool.NONE
            composeRule.waitForIdle()
            assertEquals(0, propsFlow.subscriptionCount.value)
            assertEquals(1, rootRecompositions)
        } finally {
            propsFlow.value = emptyMap()
        }
    }

    @Test
    fun highFrequencyFlowsRecomposeOnlyTheirOwningSyncScopeAndMemoizePassthroughCallback() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val renderer = RecordingWorldRenderEngine()
        lateinit var state: WorldScreenState
        var rootRecompositions = 0

        try {
            host.updateNearbyAvatarComplexity(emptyMap())
            host.displayPowerMonitor.setThermalOverrideForTesting(null)

            composeRule.setContent {
                rootRecompositions++
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                with(state) {
                    SyncRendererGraphicsAndDeviceSettings()
                    SyncEffectivePredictivePreloading(host = host, renderer = renderer)
                    SyncCameraPassthroughAndHudLoupeEffects()
                    SyncPrivacyAndRlvaPolicies()
                    SyncAvatarLocomotionSessionFlags()
                    SyncInspectorPromptAndIntegrationFlows()
                    SyncNearbyAvatarComplexity()
                    SyncDisplayPowerTelemetry()
                    SyncAvatarPoseState()
                    SyncMiniMapState()
                    SyncAutoPilotState()
                    SyncGriefGuardState()
                    SyncAvatarComplexitySettings()
                    SyncSessionAndHudSettings()
                    SyncCameraRigRuntimeFlows()
                    SyncMovementAndCameraButtonPressStates()
                    SyncGyroViewfinderState()
                    SyncLiveFacePuppeteerBinding()
                }
            }
            composeRule.waitForIdle()

            assertEquals("Initial composition must run root once", 1, rootRecompositions)
            val initialPassthroughCallback = state.requestCameraPassthroughPermission
            val initialDrawDistanceWrites = renderer.drawDistanceWriteCount
            val initialSkyIblWrites = renderer.dynamicSkyIblWriteCount

            // 1. High-frequency nearbyAvatarComplexity emissions update state without recomposing parent or graphics effects.
            val avatarId = UUID.randomUUID()
            repeat(5) { step ->
                host.updateNearbyAvatarComplexity(
                    mapOf(
                        avatarId to AvatarComplexityReport(
                            avatarId = avatarId,
                            localId = 500L + step,
                            score = 40_000 + step * 10_000,
                            attachmentCount = 4 + step,
                            triangleEstimate = 25_000 + step * 5_000,
                            isJellyDoll = false,
                        ),
                    ),
                )
                composeRule.waitForIdle()
            }
            assertEquals(80_000, state.nearbyAvatarComplexity[avatarId]?.score)
            assertEquals(1, rootRecompositions)
            assertEquals(initialDrawDistanceWrites, renderer.drawDistanceWriteCount)
            assertEquals(initialSkyIblWrites, renderer.dynamicSkyIblWriteCount)
            assertSame(initialPassthroughCallback, state.requestCameraPassthroughPermission)

            // 2. Display power / thermal telemetry updates only SyncDisplayPowerTelemetry.
            host.displayPowerMonitor.setThermalOverrideForTesting(
                DevicePowerDisplayMonitor.ThermalSensorOverride(thermalThrottling = true),
            )
            composeRule.waitForIdle()
            assertTrue(state.thermalProtectionActive)
            assertEquals(1, rootRecompositions)
            assertEquals(initialDrawDistanceWrites, renderer.drawDistanceWriteCount)
            assertEquals(initialSkyIblWrites, renderer.dynamicSkyIblWriteCount)
            assertSame(initialPassthroughCallback, state.requestCameraPassthroughPermission)

            host.displayPowerMonitor.setThermalOverrideForTesting(null)
            composeRule.waitForIdle()
            assertFalse(state.thermalProtectionActive)
            assertEquals(1, rootRecompositions)

            // 3. D-pad press/release updates only SyncMovementAndCameraButtonPressStates.
            val press = PressInteraction.Press(Offset.Zero)
            runBlocking { state.fwdInteraction.emit(press) }
            composeRule.waitForIdle()
            assertTrue(state.fwdPressed)
            assertEquals(1, rootRecompositions)
            assertEquals(initialDrawDistanceWrites, renderer.drawDistanceWriteCount)
            assertSame(initialPassthroughCallback, state.requestCameraPassthroughPermission)

            runBlocking { state.fwdInteraction.emit(PressInteraction.Release(press)) }
            composeRule.waitForIdle()
            assertFalse(state.fwdPressed)
            assertEquals(1, rootRecompositions)

            // 4. Handheld gyro viewfinder updates only SyncGyroViewfinderState.
            state.gyroViewfinder.setSensitivity(1.75f)
            composeRule.waitForIdle()
            assertEquals(1.75f, state.gyroViewfinderState.sensitivity, 0.001f)
            assertEquals(1, rootRecompositions)
            assertEquals(initialDrawDistanceWrites, renderer.drawDistanceWriteCount)
            assertEquals(initialSkyIblWrites, renderer.dynamicSkyIblWriteCount)
            assertSame(initialPassthroughCallback, state.requestCameraPassthroughPermission)
        } finally {
            host.updateNearbyAvatarComplexity(emptyMap())
            host.displayPowerMonitor.setThermalOverrideForTesting(null)
        }
    }
}
