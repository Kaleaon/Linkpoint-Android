package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.shared.GizmoMode
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldRendererPickEffectsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class PickRecordingRenderEngine : FakeWorldRenderEngine() {
        override var onWorldSecondaryPick: ((PickHit) -> Unit)? = null
        override var onStylusContextMenu: ((PickHit) -> Unit)? = null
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

    private fun sampleObjectHit(
        localId: Long = 101L,
        fullId: UUID = UUID.randomUUID(),
        clickAction: Int = ClickAction.TOUCH,
    ): PickHit = PickHit(
        obj = SimObject(
            localId = localId,
            fullId = fullId,
            position = Vec3(2f, 2f, 0f),
            clickAction = clickAction,
        ),
        distance = 3.0f,
        worldPoint = Vec3(2f, 2f, 0f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3(0.5f, 0.5f, 0f),
        isAvatar = false,
        fullId = fullId,
    )

    private fun sampleAvatarHit(
        localId: Long = 202L,
        avatarId: UUID = UUID.randomUUID(),
    ): PickHit = PickHit(
        obj = SimObject(
            localId = localId,
            fullId = avatarId,
            position = Vec3(130f, 128f, 25f),
        ),
        distance = 4.0f,
        worldPoint = Vec3(130f, 128f, 25f),
        localPoint = Vec3.ZERO,
        faceIndex = 0,
        uv = Vec3.ZERO,
        isAvatar = true,
        fullId = avatarId,
    )

    @Test
    fun normalObjectPickRequestsPropertiesOnceAndOpensPick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = FakeWorldRenderEngine()
        val objectPropertyRequests = mutableListOf<Pair<Long, UUID?>>()
        val agentNameRequests = mutableListOf<UUID>()
        var stateRef: WorldScreenState? = null

        try {
            host.setQuickTouchEnabled(false)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects(
                        requestObjectProperties = { localId, fullId ->
                            objectPropertyRequests += localId to fullId
                        },
                        requestAgentName = { agentId ->
                            agentNameRequests += agentId
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)
            val hit = sampleObjectHit()
            composeRule.runOnUiThread {
                state.activeTool = ActiveWorldTool.NONE
                renderer.onWorldPick?.invoke(hit)
            }
            composeRule.waitForIdle()

            assertEquals(listOf(hit.obj.localId to hit.fullId), objectPropertyRequests)
            assertEquals(emptyList<UUID>(), agentNameRequests)
            assertEquals(hit, state.selectedPick)
            assertNull(state.quickTouchBanner)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
        }
    }

    @Test
    fun avatarPickRequestsAgentNameOnceAndOpensPickEvenWhenQuickTouchEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = FakeWorldRenderEngine()
        val objectPropertyRequests = mutableListOf<Pair<Long, UUID?>>()
        val agentNameRequests = mutableListOf<UUID>()
        var stateRef: WorldScreenState? = null

        try {
            host.setQuickTouchEnabled(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects(
                        requestObjectProperties = { localId, fullId ->
                            objectPropertyRequests += localId to fullId
                        },
                        requestAgentName = { agentId ->
                            agentNameRequests += agentId
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)
            val avatarId = UUID.randomUUID()
            val hit = sampleAvatarHit(avatarId = avatarId)
            composeRule.runOnUiThread {
                state.activeTool = ActiveWorldTool.BUILD_STUDIO
                state.buildFaceDropperActive = false
                renderer.onWorldPick?.invoke(hit)
            }
            composeRule.waitForIdle()

            assertEquals(emptyList<Pair<Long, UUID?>>(), objectPropertyRequests)
            assertEquals(listOf(avatarId), agentNameRequests)
            assertEquals(hit, state.selectedPick)
            assertNull(state.quickTouchBanner)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
        }
    }

    @Test
    fun quickTouchPickRequestsPropertiesOnceAndTakesPriorityOverBuildStudio() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = FakeWorldRenderEngine()
        val objectPropertyRequests = mutableListOf<Pair<Long, UUID?>>()
        val agentNameRequests = mutableListOf<UUID>()
        var stateRef: WorldScreenState? = null

        try {
            host.setQuickTouchEnabled(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects(
                        requestObjectProperties = { localId, fullId ->
                            objectPropertyRequests += localId to fullId
                        },
                        requestAgentName = { agentId ->
                            agentNameRequests += agentId
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)
            val hit = sampleObjectHit(clickAction = ClickAction.TOUCH)
            composeRule.runOnUiThread {
                state.activeTool = ActiveWorldTool.BUILD_STUDIO
                state.buildFaceDropperActive = false
                renderer.onWorldPick?.invoke(hit)
            }
            composeRule.waitForIdle()

            assertEquals(listOf(hit.obj.localId to hit.fullId), objectPropertyRequests)
            assertEquals(emptyList<UUID>(), agentNameRequests)
            assertNotNull("Quick-touch pick must produce a banner outcome", state.quickTouchBanner)
            assertEquals(hit, state.quickTouchBanner?.first)
            assertNull("Quick-touch pick must not open pick sheet", state.selectedPick)
            assertNull("Quick-touch pick must take priority over Build Studio selection", state.buildStudioTarget)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
        }
    }

    @Test
    fun faceDropperSamplingSkipsMetadataRequestsAndTakesPriorityOverQuickTouch() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = FakeWorldRenderEngine()
        val objectPropertyRequests = mutableListOf<Pair<Long, UUID?>>()
        val agentNameRequests = mutableListOf<UUID>()
        var stateRef: WorldScreenState? = null

        try {
            host.setQuickTouchEnabled(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects(
                        requestObjectProperties = { localId, fullId ->
                            objectPropertyRequests += localId to fullId
                        },
                        requestAgentName = { agentId ->
                            agentNameRequests += agentId
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)
            val hit = sampleObjectHit()
            composeRule.runOnUiThread {
                state.activeTool = ActiveWorldTool.BUILD_STUDIO
                state.buildFaceDropperActive = true
                renderer.onWorldPick?.invoke(hit)
            }
            composeRule.waitForIdle()

            assertEquals(emptyList<Pair<Long, UUID?>>(), objectPropertyRequests)
            assertEquals(emptyList<UUID>(), agentNameRequests)
            assertFalse("Face dropper must exit active sampling state after pick", state.buildFaceDropperActive)
            assertNotNull("Face dropper pick must record status feedback", state.buildFaceDropperStatus)
            assertNull("Face dropper pick must not open pick sheet", state.selectedPick)
            assertNull("Face dropper pick must clear quick-touch banner", state.quickTouchBanner)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
        }
    }

    @Test
    fun buildStudioObjectPickRequestsPropertiesOnceAndSelectsBuildTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = FakeWorldRenderEngine()
        val objectPropertyRequests = mutableListOf<Pair<Long, UUID?>>()
        val agentNameRequests = mutableListOf<UUID>()
        var stateRef: WorldScreenState? = null

        try {
            host.setQuickTouchEnabled(false)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects(
                        requestObjectProperties = { localId, fullId ->
                            objectPropertyRequests += localId to fullId
                        },
                        requestAgentName = { agentId ->
                            agentNameRequests += agentId
                        },
                    )
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)
            val hit = sampleObjectHit()
            composeRule.runOnUiThread {
                state.activeTool = ActiveWorldTool.BUILD_STUDIO
                state.buildFaceDropperActive = false
                state.gizmoMode = GizmoMode.TRANSLATE
                renderer.onWorldPick?.invoke(hit)
            }
            composeRule.waitForIdle()

            assertEquals(listOf(hit.obj.localId to hit.fullId), objectPropertyRequests)
            assertEquals(emptyList<UUID>(), agentNameRequests)
            assertEquals(hit.obj.localId, state.buildStudioTarget?.first?.obj?.localId)
            assertNull("Build Studio pick must not open normal pick sheet", state.selectedPick)
            assertNull(state.quickTouchBanner)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
        }
    }

    @Test
    fun secondaryPickAndStylusContextMenuRemainIntact() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = PickRecordingRenderEngine()
        var stateRef: WorldScreenState? = null

        try {
            host.setQuickTouchEnabled(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects()
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)
            val objHit = sampleObjectHit()
            val avatarHit = sampleAvatarHit()
            composeRule.runOnUiThread {
                renderer.onWorldSecondaryPick?.invoke(objHit)
            }
            composeRule.waitForIdle()
            assertEquals(objHit, state.selectedPick)

            composeRule.runOnUiThread {
                state.selectedPick = null
                renderer.onStylusContextMenu?.invoke(avatarHit)
            }
            composeRule.waitForIdle()
            assertEquals(avatarHit, state.selectedPick)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
        }
    }

    @Test
    fun openMediaClickActionEvaluatesPermsInteractAndKeepsDisplayOnlyFacesViewableInReadOnlyMode() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousQuickTouch = host.quickTouchEnabled.value
        val renderer = FakeWorldRenderEngine()
        var stateRef: WorldScreenState? = null

        val ownerOnlyFace = MediaEntry(
            homeUrl = "https://example.com/owner",
            permsInteract = ObjectMediaPlayback.PERM_OWNER,
        )
        val anyoneFace = MediaEntry(
            homeUrl = "https://example.com/public",
            permsInteract = ObjectMediaPlayback.PERM_ANYONE,
        )
        val displayOnlyFace = MediaEntry(
            homeUrl = "https://example.com/display",
            permsInteract = 0,
        )

        val worldObjId = UUID.randomUUID()
        val worldObj = SimObject(
            localId = 301L,
            fullId = worldObjId,
            position = Vec3(2f, 2f, 0f),
            clickAction = ClickAction.OPEN_MEDIA,
            mediaEntries = listOf(ownerOnlyFace, anyoneFace, null),
        )
        val hudObjId = UUID.randomUUID()
        val hudObj = SimObject(
            localId = 302L,
            fullId = hudObjId,
            position = Vec3.ZERO,
            attachmentPoint = AttachmentPoint.HUD_CENTER,
            clickAction = ClickAction.OPEN_MEDIA,
            mediaEntries = listOf(displayOnlyFace, ownerOnlyFace, null),
        )
        host.session.scene.putForTest(worldObj)
        host.session.scene.putForTest(hudObj)

        try {
            host.setQuickTouchEnabled(true)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    val state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    stateRef = state
                    state.WorldRendererPickEffects()
                }
            }
            composeRule.waitForIdle()

            val state = requireNotNull(stateRef)

            // In-world ClickAction.OPEN_MEDIA on non-media face 2 prefers interactive face 1 for non-owner.
            val worldFallbackHit = PickHit(
                obj = worldObj,
                distance = 2.0f,
                worldPoint = Vec3(2f, 2f, 0f),
                localPoint = Vec3.ZERO,
                faceIndex = 2,
                uv = Vec3(0.5f, 0.5f, 0f),
                isAvatar = false,
                fullId = worldObjId,
            )
            composeRule.runOnUiThread {
                renderer.onWorldPick?.invoke(worldFallbackHit)
            }
            composeRule.waitForIdle()
            assertEquals(1, state.sharedMediaTarget?.faceIndex)
            assertEquals(false, state.sharedMediaTarget?.isHud)

            // In-world ClickAction.OPEN_MEDIA directly on restricted face 0 still opens sheet in read-only mode.
            val worldRestrictedFaceHit = worldFallbackHit.copy(faceIndex = 0)
            composeRule.runOnUiThread {
                state.sharedMediaTarget = null
                renderer.onWorldPick?.invoke(worldRestrictedFaceHit)
            }
            composeRule.waitForIdle()
            assertEquals(0, state.sharedMediaTarget?.faceIndex)

            // HUD ClickAction.OPEN_MEDIA on non-media face 2 treats worn HUD as owner -> prefers face 1 over display-only face 0.
            val hudFallbackHit = PickHit(
                obj = hudObj,
                distance = 0f,
                worldPoint = Vec3.ZERO,
                localPoint = Vec3.ZERO,
                faceIndex = 2,
                uv = Vec3(0.5f, 0.5f, 0f),
                isAvatar = false,
                fullId = hudObjId,
            )
            composeRule.runOnUiThread {
                state.sharedMediaTarget = null
                renderer.onHudClickAction?.invoke(hudFallbackHit, ClickAction.OPEN_MEDIA)
            }
            composeRule.waitForIdle()
            assertEquals(1, state.sharedMediaTarget?.faceIndex)
            assertEquals(true, state.sharedMediaTarget?.isHud)

            // HUD ClickAction.OPEN_MEDIA directly on display-only face 0 opens sheet in read-only mode.
            val hudDisplayOnlyHit = hudFallbackHit.copy(faceIndex = 0)
            composeRule.runOnUiThread {
                state.sharedMediaTarget = null
                renderer.onHudClickAction?.invoke(hudDisplayOnlyHit, ClickAction.OPEN_MEDIA)
            }
            composeRule.waitForIdle()
            assertEquals(0, state.sharedMediaTarget?.faceIndex)
            assertEquals(true, state.sharedMediaTarget?.isHud)
        } finally {
            host.setQuickTouchEnabled(previousQuickTouch)
            val _ = host.session.scene.removeObjectLocal(worldObj.localId)
            val _ = host.session.scene.removeObjectLocal(hudObj.localId)
        }
    }
}
