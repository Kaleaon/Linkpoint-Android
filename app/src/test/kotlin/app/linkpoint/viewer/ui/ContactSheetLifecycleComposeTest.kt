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
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.DockedViewportDetent
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.world.ContactSheetTile
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.DecoupledYawAccumulator
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.HandheldGyroViewfinderController
import app.linkpoint.viewer.world.OpenXrSessionManager
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ContactSheetLifecycleComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Composable
    private fun rememberTestWorldScreenState(
        app: TestLinkpointApp,
        renderer: WorldRenderEngine,
        zenMode: Boolean = false,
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
        state.zenMode = zenMode
        return state
    }

    private fun createTestTiles(): List<ContactSheetTile> {
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, CameraRig().captureRailAnchorPose())
        return plan.angles.map { angle ->
            val bmp = createBitmap(32, 40, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.GRAY)
            ContactSheetTile(index = angle.index, label = angle.label, pose = angle, bitmap = bmp)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun connectionStateFlow(session: ViewerSession): MutableStateFlow<ConnectionState> {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<ConnectionState>
    }

    @Test
    fun memoryTrimsAndLowMemoryRecycleTilesImmediatelyOrDeferUntilDismissible() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val renderer = FakeWorldRenderEngine()
        lateinit var state: WorldScreenState

        composeRule.setContent {
            state = rememberTestWorldScreenState(app = app, renderer = renderer)
            with(state) {
                SyncCameraPassthroughAndHudLoupeEffects()
            }
        }
        composeRule.waitForIdle()

        // 1. Aggressive trim via host.snapshotPreviewTrimEvent while idle clears & recycles tiles
        val tilesFromTrimEvent = createTestTiles()
        composeRule.runOnUiThread {
            state.contactSheetTiles = tilesFromTrimEvent
            state.showContactSheetStudio = true
            state.contactSheetCanDismiss = true
        }
        composeRule.waitForIdle()

        app.host.trimMemory(MemoryTrimTier.AGGRESSIVE)
        composeRule.waitForIdle()

        assertFalse(state.showContactSheetStudio)
        assertTrue(state.contactSheetTiles.isEmpty())
        assertTrue(tilesFromTrimEvent.all { it.bitmap.isRecycled })
        assertEquals(app.getString(R.string.contact_sheet_status_cleared_low_memory), state.captureStatus)

        // 2. onLowMemory while busy (canDismiss = false) defers recycling until canDismiss = true
        val tilesDeferred = createTestTiles()
        composeRule.runOnUiThread {
            state.contactSheetTiles = tilesDeferred
            state.showContactSheetStudio = true
            state.contactSheetCanDismiss = false
            state.captureStatus = null
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            app.onLowMemory()
        }
        composeRule.waitForIdle()

        assertTrue("Studio must remain open while export/upload is active", state.showContactSheetStudio)
        assertTrue("Pending memory trim must be recorded", state.contactSheetPendingMemoryTrim)
        assertTrue("Bitmaps must NOT be recycled mid-export", tilesDeferred.none { it.bitmap.isRecycled })

        composeRule.runOnUiThread {
            state.contactSheetCanDismiss = true
        }
        composeRule.waitForIdle()

        assertFalse("Pending memory trim must clear studio once dismissible", state.showContactSheetStudio)
        assertFalse(state.contactSheetPendingMemoryTrim)
        assertTrue(state.contactSheetTiles.isEmpty())
        assertTrue("All tile bitmaps must be recycled once dismissible", tilesDeferred.all { it.bitmap.isRecycled })
        assertEquals(app.getString(R.string.contact_sheet_status_cleared_low_memory), state.captureStatus)
    }

    @Test
    fun zenModeDisconnectLogoutAndWorldScreenDisposalRecycleAllContactSheetTiles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val connFlow = connectionStateFlow(app.host.session)
        val previousConnState = connFlow.value
        connFlow.value = ConnectionState.CONNECTED
        val renderer = FakeWorldRenderEngine()
        var zenMode by mutableStateOf(false)
        var showWorld by mutableStateOf(true)
        lateinit var state: WorldScreenState

        try {
            composeRule.setContent {
                if (showWorld) {
                    state = rememberTestWorldScreenState(app = app, renderer = renderer, zenMode = zenMode)
                    with(state) {
                        WorldToolAndSessionEffects()
                    }
                }
            }
            composeRule.waitForIdle()

            // 1. Zen mode clears studio and recycles tiles
            val zenTiles = createTestTiles()
            composeRule.runOnUiThread {
                state.contactSheetTiles = zenTiles
                state.showContactSheetStudio = true
            }
            zenMode = true
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue("Zen mode must recycle all tile bitmaps", zenTiles.all { it.bitmap.isRecycled })
            zenMode = false
            composeRule.waitForIdle()

            // 2. LOGGING_OUT clears studio and recycles tiles
            val logoutTiles = createTestTiles()
            composeRule.runOnUiThread {
                state.contactSheetTiles = logoutTiles
                state.showContactSheetStudio = true
            }
            composeRule.waitForIdle()

            connFlow.value = ConnectionState.LOGGING_OUT
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue("LOGGING_OUT must recycle all tile bitmaps", logoutTiles.all { it.bitmap.isRecycled })

            // 3. DISCONNECTED clears studio and recycles tiles
            connFlow.value = ConnectionState.CONNECTED
            composeRule.waitForIdle()
            val disconnectTiles = createTestTiles()
            composeRule.runOnUiThread {
                state.contactSheetTiles = disconnectTiles
                state.showContactSheetStudio = true
            }
            composeRule.waitForIdle()

            connFlow.value = ConnectionState.DISCONNECTED
            composeRule.waitForIdle()

            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue("DISCONNECTED must recycle all tile bitmaps", disconnectTiles.all { it.bitmap.isRecycled })

            // 4. WorldScreen disposal cancels active turnaround job and recycles tiles
            val disposeTiles = createTestTiles()
            val activeJob = Job()
            composeRule.runOnUiThread {
                state.contactSheetTiles = disposeTiles
                state.showContactSheetStudio = true
                state.turnaroundCaptureJob = activeJob
            }
            composeRule.waitForIdle()

            showWorld = false
            composeRule.waitForIdle()

            assertTrue("WorldScreen disposal must cancel turnaround capture job", activeJob.isCancelled)
            assertFalse(state.showContactSheetStudio)
            assertTrue(state.contactSheetTiles.isEmpty())
            assertTrue("WorldScreen disposal must recycle all tile bitmaps", disposeTiles.all { it.bitmap.isRecycled })
        } finally {
            connFlow.value = previousConnState
        }
    }
}
