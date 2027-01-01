package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.PredictiveBackDrawerContainer
import app.linkpoint.viewer.ui.components.PredictiveBackSheetContainer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PredictiveBackComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class TestBackOwner : OnBackPressedDispatcherOwner {
        private val registry = LifecycleRegistry(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle
            get() = registry
        override val onBackPressedDispatcher: OnBackPressedDispatcher = OnBackPressedDispatcher()
    }

    @Test
    fun drawerContainerReportsProgressRecoversOnCancelAndDismissesOnCommit() {
        val owner = TestBackOwner()
        var open by mutableStateOf(true)
        var latestProgress = -1f

        composeRule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                if (open) {
                    PredictiveBackDrawerContainer(
                        onDismiss = { open = false },
                        scrimColor = Color.Black.copy(alpha = 0.55f),
                        onProgressChanged = { latestProgress = it },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(Modifier.testTag("test_drawer_panel")) {
                            Text("Places")
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_drawer_panel").assertIsDisplayed()

        // Start & progress predictive back gesture, then cancel
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(40f, 100f, 0.45f, BackEventCompat.EDGE_LEFT),
            )
        }
        composeRule.waitForIdle()
        assertTrue("Drawer should remain open during preview", open)
        assertEquals(0.45f, latestProgress, 0.05f)

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertTrue("Cancelled swipe must not dismiss drawer", open)
        assertEquals(0f, latestProgress, 0.01f)

        // Start, progress, and commit dismissal
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(80f, 100f, 0.8f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse("Committed swipe must dismiss drawer", open)
    }

    @Test
    fun sheetContainerRecoversOnCancelAndDismissesOnDiscreteFallbackBack() {
        val owner = TestBackOwner()
        var open by mutableStateOf(true)
        var latestProgress = -1f

        composeRule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                if (open) {
                    PredictiveBackSheetContainer(
                        onDismiss = { open = false },
                        onProgressChanged = { latestProgress = it },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Box(Modifier.testTag("test_sheet_panel")) {
                            Text("Sheet")
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_sheet_panel").assertIsDisplayed()

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_RIGHT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(30f, 100f, 0.6f, BackEventCompat.EDGE_RIGHT),
            )
        }
        composeRule.waitForIdle()
        assertEquals(0.6f, latestProgress, 0.05f)
        assertTrue(open)

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertTrue("Cancelled swipe must keep sheet open", open)
        assertEquals(0f, latestProgress, 0.01f)

        // Discrete back press (API 26-33 fallback without predictive start/progress events)
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse("Discrete fallback back press must dismiss sheet", open)
    }

    @Test
    fun contentHostHandlesCancellationAndCommitCleanly() {
        val owner = TestBackOwner()
        var detailOpen by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalOnBackPressedDispatcherOwner provides owner) {
                PredictiveBackContentHost(
                    enabled = detailOpen,
                    onBack = { detailOpen = false },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.testTag("test_subscreen")) {
                        Text(if (detailOpen) "Detail" else "List")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_subscreen").assertIsDisplayed()

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(50f, 200f, 0.5f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertTrue("Cancelled swipe must keep sub-screen open", detailOpen)

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertFalse("Committed back must close sub-screen", detailOpen)
    }

    @Test
    fun contentHostRegistersSoftKeysWhenEnabledAndRestoresParentWhenDisabled() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var threadOpen by mutableStateOf(true)
        var parentOptionsInvoked = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                RegisterSoftKeys(
                    left = SoftKeyAction("Options") { parentOptionsInvoked++ },
                    center = SoftKeyAction("Select", legendOnly = true),
                    right = null,
                )
                PredictiveBackContentHost(
                    enabled = threadOpen,
                    onBack = { threadOpen = false },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.testTag("test_thread_subscreen")) {
                        Text(if (threadOpen) "Thread" else "Chat List")
                    }
                }
            }
        }

        val activeWhileOpen = softKeyHost.activeEntry.value
        assertNull(activeWhileOpen?.left)
        assertEquals("Select", activeWhileOpen?.center?.label)
        assertTrue(activeWhileOpen?.center?.legendOnly == true)
        assertEquals("Back", activeWhileOpen?.right?.label)

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()

        assertFalse("Right soft key must invoke PredictiveBackContentHost onBack", threadOpen)
        val restoredParent = softKeyHost.activeEntry.value
        assertEquals("Options", restoredParent?.left?.label)
        assertNull(restoredParent?.right)
        assertEquals(0, parentOptionsInvoked)
    }

    @Test
    fun contentHostRespectsSoftKeyOptOutAndCustomOverrides() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var registerSoftKeys by mutableStateOf(false)
        var customLeftInvoked = 0
        var backInvoked = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                RegisterSoftKeys(
                    left = SoftKeyAction("ParentLeft") {},
                    right = SoftKeyAction("ParentRight") {},
                )
                PredictiveBackContentHost(
                    enabled = true,
                    onBack = { backInvoked++ },
                    registerSoftKeys = registerSoftKeys,
                    softKeyLeft = SoftKeyAction("Menu") { customLeftInvoked++ },
                    softKeyCenter = SoftKeyAction("Inspect", legendOnly = true),
                    softKeyRightLabel = "Close",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Text("Custom Host")
                }
            }
        }

        assertEquals("ParentLeft", softKeyHost.activeEntry.value?.left?.label)
        assertEquals("ParentRight", softKeyHost.activeEntry.value?.right?.label)

        composeRule.runOnUiThread {
            registerSoftKeys = true
        }
        composeRule.waitForIdle()

        assertEquals("Menu", softKeyHost.activeEntry.value?.left?.label)
        assertEquals("Inspect", softKeyHost.activeEntry.value?.center?.label)
        assertTrue(softKeyHost.activeEntry.value?.center?.legendOnly == true)
        assertEquals("Close", softKeyHost.activeEntry.value?.right?.label)

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_LEFT, KeyEvent.ACTION_DOWN))
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()

        assertEquals(1, customLeftInvoked)
        assertEquals(1, backInvoked)
    }

    @Test
    fun audioPredictiveBackHandlerStaysQuietWhenSoundIsNull() {
        val owner = TestBackOwner()
        val emitted = mutableListOf<UiInteractionSound>()
        var sound: UiInteractionSound? by mutableStateOf(UiInteractionSound.DRAWER_CLOSE)
        var commitCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                AudioPredictiveBackHandler(
                    sound = sound,
                    onCommit = { commitCount++ },
                )
            }
        }

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, commitCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)

        sound = null
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, commitCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)
    }

    @Test
    fun backHandlerWithSoftKeyIgnoresCancelledPredictiveBackAndHandlesCommitAndSoftKey() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var backCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                BackHandlerWithSoftKey(onBack = { backCount++ })
            }
        }

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(40f, 100f, 0.5f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertEquals(0, backCount)

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(80f, 100f, 0.9f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, backCount)

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(2, backCount)
    }

    @Test
    fun audioPredictiveBackHandlerStaysQuietOnProgressAndCancelAndEmitsOnceOnCommit() {
        val owner = TestBackOwner()
        val emitted = mutableListOf<UiInteractionSound>()
        var latestProgress = 0f
        var cancelCount = 0
        var commitCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                AudioPredictiveBackHandler(
                    onProgress = { event -> latestProgress = event.progress },
                    onCancel = { cancelCount++ },
                    onCommit = { commitCount++ },
                )
            }
        }

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(40f, 100f, 0.5f, BackEventCompat.EDGE_LEFT),
            )
        }
        composeRule.waitForIdle()
        assertEquals(0.5f, latestProgress, 0.01f)
        assertTrue("No audio should fire during swipe progress", emitted.isEmpty())

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertEquals(1, cancelCount)
        assertEquals(0, commitCount)
        assertTrue("No audio should fire when predictive back is cancelled", emitted.isEmpty())

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(80f, 100f, 0.85f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, cancelCount)
        assertEquals(1, commitCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)
    }

    @Test
    fun worldBackDismissTargetEmitsCloseAudioOnlyForInlineOverlaysWithoutObservers() {
        val inlineTargets = listOf(
            resolveWorldBackDismissTarget(timelapseDimScreenActive = true),
            resolveWorldBackDismissTarget(diagnosticPickMode = true),
            resolveWorldBackDismissTarget(hud2dEditLayoutMode = true),
            resolveWorldBackDismissTarget(hudEditLayoutMode = true),
            resolveWorldBackDismissTarget(showSnapshotPreview = true),
            resolveWorldBackDismissTarget(hudMenuOpen = true),
            resolveWorldBackDismissTarget(hasArSpatialInspectorSubject = true),
            resolveWorldBackDismissTarget(hasEditorSpatialPinDraft = true),
            resolveWorldBackDismissTarget(hasInspectedSpatialPin = true),
            resolveWorldBackDismissTarget(hasVisualLensTarget = true),
            resolveWorldBackDismissTarget(hasInspectAvatarAttachmentsTarget = true),
            resolveWorldBackDismissTarget(hasSharedMediaTarget = true),
            resolveWorldBackDismissTarget(hasQuickBuyTarget = true),
            resolveWorldBackDismissTarget(hasSelectedPick = true),
            resolveWorldBackDismissTarget(cameraPassthroughActive = true),
            resolveWorldBackDismissTarget(chatMiniFeedExpanded = true),
        )
        assertEquals(16, inlineTargets.distinct().size)
        assertTrue(
            "All 16 inline World overlays must emit DRAWER_CLOSE on back commit",
            inlineTargets.all { it.emitsDrawerCloseAudio },
        )
        assertEquals(
            WorldBackDismissTarget.TIMELAPSE_DIM_SCREEN,
            resolveWorldBackDismissTarget(
                timelapseDimScreenActive = true,
                diagnosticPickMode = true,
                hudMenuOpen = true,
            ),
        )
        assertFalse(
            "World viewport soft keys must be disabled while timelapse dim overlay sets anyOverlayOpen = true",
            shouldEnableWorldSoftKeys(
                isActive = true,
                isInPip = false,
                theaterCockpitActive = false,
                anyOverlayOpen = true,
                textInputFocused = false,
                imeVisible = false,
            ),
        )

        val quietOrObserverTargets = listOf(
            resolveWorldBackDismissTarget(camControlsExpanded = true),
            resolveWorldBackDismissTarget(hasActiveTool = true),
            resolveWorldBackDismissTarget(isCameraDecoupled = true),
            resolveWorldBackDismissTarget(),
        )
        assertEquals(
            listOf(
                WorldBackDismissTarget.CAM_CONTROLS,
                WorldBackDismissTarget.ACTIVE_TOOL,
                WorldBackDismissTarget.CAMERA_RECENTER,
                WorldBackDismissTarget.RELEASE_VIEWPORT_FOCUS,
            ),
            quietOrObserverTargets,
        )
        assertTrue(
            "Observer-handled overlays and non-overlay back actions must not emit duplicate close audio",
            quietOrObserverTargets.none { it.emitsDrawerCloseAudio },
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun visualLensCropOverlayEmitsDrawerCloseOnBackAndEscapeOnlyWhenPlayCancelSoundEnabled() {
        val owner = TestBackOwner()
        val emitted = mutableListOf<UiInteractionSound>()
        var playCancelSound by mutableStateOf(true)
        var cancelCount = 0

        val snapshotBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImageBitmap()
        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                VisualLensCropOverlay(
                    snapshotImage = snapshotBitmap,
                    cropRect = NormalizedCropRect.DEFAULT,
                    onCropChange = {},
                    onConfirmScan = {},
                    onRecapture = {},
                    onCancel = { cancelCount++ },
                    playCancelInteractionSound = playCancelSound,
                )
            }
        }

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, cancelCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)

        val _ = composeRule.onNodeWithTag("visual_lens_crop_cancel")
            .requestFocus()
            .performKeyInput {
                pressKey(Key.Escape)
            }
        composeRule.waitForIdle()
        assertEquals(2, cancelCount)
        assertEquals(
            listOf(UiInteractionSound.DRAWER_CLOSE, UiInteractionSound.DRAWER_CLOSE),
            emitted,
        )

        // When VisualLensScanState.Loading is active, playCancelInteractionSound is false so
        // transitionAudio.emitCloseOnce() owns the single close cue without double-firing.
        playCancelSound = false
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(3, cancelCount)
        assertEquals(2, emitted.size)

        val _ = composeRule.onNodeWithTag("visual_lens_crop_cancel")
            .requestFocus()
            .performKeyInput {
                pressKey(Key.Escape)
            }
        composeRule.waitForIdle()
        assertEquals(4, cancelCount)
        assertEquals(2, emitted.size)
    }

    @Test
    fun wardrobeHygieneDrawerBackPressEmitsDrawerClose() {
        val owner = TestBackOwner()
        val emitted = mutableListOf<UiInteractionSound>()
        var closeCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                WardrobeHygieneDrawer(
                    report = WardrobeHygieneReport(),
                    isConnected = true,
                    isCleaning = false,
                    onClose = { closeCount++ },
                    onConfirmCleanBrokenLinks = {},
                    onConfirmDeleteEmptyFolders = {},
                    onConfirmCleanAll = { _, _ -> },
                )
            }
        }

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(40f, 100f, 0.45f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertEquals(0, closeCount)
        assertTrue("Cancelled predictive back must not emit DRAWER_CLOSE", emitted.isEmpty())

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, closeCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)
    }

    @Test
    fun visualLensCropOverlayStaysQuietAndOpenOnCancelledPredictiveBack() {
        val owner = TestBackOwner()
        val emitted = mutableListOf<UiInteractionSound>()
        var cancelCount = 0
        val snapshotBitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).asImageBitmap()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                VisualLensCropOverlay(
                    snapshotImage = snapshotBitmap,
                    cropRect = NormalizedCropRect.DEFAULT,
                    onCropChange = {},
                    onConfirmScan = {},
                    onRecapture = {},
                    onCancel = { cancelCount++ },
                    playCancelInteractionSound = true,
                )
            }
        }

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(40f, 100f, 0.5f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertEquals(0, cancelCount)
        assertTrue("Cancelled predictive back must not emit DRAWER_CLOSE", emitted.isEmpty())

        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(80f, 100f, 0.85f, BackEventCompat.EDGE_LEFT),
            )
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(1, cancelCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)
    }
}
