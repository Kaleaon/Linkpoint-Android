package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.graphics.createBitmap
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.ContactSheetComposer
import app.linkpoint.viewer.world.ContactSheetTile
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
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContactSheetLifecycleAndTrimComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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
                selectedReplayWindowSecondsState = mutableIntStateOf(
                    VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS,
                ),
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

    private fun buildTiles(): List<ContactSheetTile> {
        val rig = CameraRig()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        return plan.angles.map { angle ->
            val bmp = createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.DKGRAY)
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
    }

    @Test
    fun aggressiveSnapshotPreviewTrimRecyclesIdleTilesAndDefersWhenExporting() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val idleTiles = buildTiles()
        val busyTiles = buildTiles()

        try {
            composeRule.setContent {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                with(state) {
                    SyncCameraPassthroughAndHudLoupeEffects()
                }
            }
            composeRule.waitForIdle()

            // Idle contact sheet clears immediately on aggressive snapshotPreviewTrimEvent
            composeRule.runOnIdle {
                state.contactSheetTiles = idleTiles
                state.showContactSheetStudio = true
                state.contactSheetCanDismiss = true
            }
            composeRule.waitForIdle()

            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue(idleTiles.all { it.bitmap.isRecycled })
            assertEquals(app.getString(R.string.contact_sheet_status_trimmed_memory), state.captureStatus)

            // Busy contact sheet defers trim while contactSheetCanDismiss == false, then clears once dismissible
            composeRule.runOnIdle {
                state.captureStatus = null
                state.contactSheetTiles = busyTiles
                state.showContactSheetStudio = true
                state.contactSheetCanDismiss = false
            }
            composeRule.waitForIdle()

            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            composeRule.waitForIdle()

            assertTrue(state.showContactSheetStudio)
            assertTrue(state.contactSheetTrimPending)
            assertTrue(busyTiles.none { it.bitmap.isRecycled })

            composeRule.runOnIdle {
                state.contactSheetCanDismiss = true
            }
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertFalse(state.contactSheetTrimPending)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue(busyTiles.all { it.bitmap.isRecycled })
            assertEquals(app.getString(R.string.contact_sheet_status_trimmed_memory), state.captureStatus)
        } finally {
            ContactSheetComposer.recycleTiles(idleTiles)
            ContactSheetComposer.recycleTiles(busyTiles)
        }
    }

    @Test
    fun onLowMemoryRecyclesIdleContactSheetTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        val tiles = buildTiles()

        try {
            composeRule.setContent {
                state = rememberTestWorldScreenState(app = app, renderer = renderer)
                with(state) {
                    SyncCameraPassthroughAndHudLoupeEffects()
                }
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                state.contactSheetTiles = tiles
                state.showContactSheetStudio = true
                state.contactSheetCanDismiss = true
            }
            composeRule.waitForIdle()

            composeRule.runOnIdle {
                app.onLowMemory()
            }
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue(tiles.all { it.bitmap.isRecycled })
        } finally {
            ContactSheetComposer.recycleTiles(tiles)
        }
    }

    @Test
    fun zenModeDisconnectLogoutAndWorldScreenDisposalRecycleAllContactSheetTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
        lateinit var state: WorldScreenState
        var composeWorld by mutableStateOf(true)
        val zenTiles = buildTiles()
        val disconnectTiles = buildTiles()
        val disposeTiles = buildTiles()

        try {
            composeRule.setContent {
                if (composeWorld) {
                    state = rememberTestWorldScreenState(app = app, renderer = renderer)
                    with(state) {
                        WorldToolAndSessionEffects()
                    }
                }
            }
            composeRule.waitForIdle()

            // 1. Zen mode activation
            composeRule.runOnIdle {
                state.contactSheetTiles = zenTiles
                state.showContactSheetStudio = true
                state.zenMode = true
            }
            composeRule.waitForIdle()
            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue(zenTiles.all { it.bitmap.isRecycled })

            // 2. Session disconnect / logout
            composeRule.runOnIdle {
                state.zenMode = false
                state.connectionState = ConnectionState.CONNECTED
                state.contactSheetTiles = disconnectTiles
                state.showContactSheetStudio = true
            }
            composeRule.waitForIdle()
            composeRule.runOnIdle {
                state.connectionState = ConnectionState.LOGGING_OUT
            }
            composeRule.waitForIdle()
            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue(disconnectTiles.all { it.bitmap.isRecycled })

            // 3. WorldScreen disposal
            composeRule.runOnIdle {
                state.connectionState = ConnectionState.CONNECTED
                state.contactSheetTiles = disposeTiles
                state.showContactSheetStudio = true
            }
            composeRule.waitForIdle()
            composeWorld = false
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue(disposeTiles.all { it.bitmap.isRecycled })
        } finally {
            ContactSheetComposer.recycleTiles(zenTiles)
            ContactSheetComposer.recycleTiles(disconnectTiles)
            ContactSheetComposer.recycleTiles(disposeTiles)
        }
    }
}
