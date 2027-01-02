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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.lens.NormalizedCropRect
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.PredictiveBackContentHost
import app.linkpoint.viewer.ui.components.PredictiveBackDrawerContainer
import app.linkpoint.viewer.ui.components.PredictiveBackSheetContainer
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.lens.VisualLensCropOverlay
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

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
    fun sheetContainerRegistersSoftKeysWhenEnabledAndRestoresParentWhenDisabled() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var sheetOpen by mutableStateOf(true)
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
                PredictiveBackSheetContainer(
                    enabled = sheetOpen,
                    onDismiss = { sheetOpen = false },
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(Modifier.testTag("test_soft_key_sheet")) {
                        Text(if (sheetOpen) "Upload Sheet" else "Closed")
                    }
                }
            }
        }

        val activeWhileOpen = softKeyHost.activeEntry.value
        assertNull(activeWhileOpen?.left)
        assertEquals("Select", activeWhileOpen?.center?.label)
        assertTrue(activeWhileOpen?.center?.legendOnly == true)
        assertEquals("Back", activeWhileOpen?.right?.label)
        assertTrue(activeWhileOpen?.right?.allowDuringTextInput == true)

        composeRule.runOnUiThread {
            assertTrue(
                softKeyHost.dispatchKeyEvent(
                    keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                    action = KeyEvent.ACTION_DOWN,
                    isTextEditorFocused = true,
                ),
            )
        }
        composeRule.waitForIdle()

        assertFalse("Right soft key must invoke PredictiveBackSheetContainer onDismiss", sheetOpen)
        val restoredParent = softKeyHost.activeEntry.value
        assertEquals("Options", restoredParent?.left?.label)
        assertNull(restoredParent?.right)
        assertEquals(0, parentOptionsInvoked)
    }

    @Test
    fun sheetContainerRespectsSoftKeyOptOutAndCustomOverrides() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var enabled by mutableStateOf(false)
        var registerSoftKeys by mutableStateOf(false)
        var customLeftInvoked = 0
        var dismissInvoked = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
            ) {
                RegisterSoftKeys(
                    left = SoftKeyAction("ParentLeft") {},
                    right = SoftKeyAction("ParentRight") {},
                )
                PredictiveBackSheetContainer(
                    enabled = enabled,
                    onDismiss = { dismissInvoked++ },
                    registerSoftKeys = registerSoftKeys,
                    softKeyLeft = SoftKeyAction("Menu") { customLeftInvoked++ },
                    softKeyCenter = SoftKeyAction("Inspect", legendOnly = true),
                    softKeyRightLabel = "Close",
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Text("Custom Sheet")
                }
            }
        }

        assertEquals("ParentLeft", softKeyHost.activeEntry.value?.left?.label)
        assertEquals("ParentRight", softKeyHost.activeEntry.value?.right?.label)

        // When enabled is false (e.g. MoreScreen.ASSET_UPLOAD with onClose = null), soft keys stay with parent.
        composeRule.runOnUiThread {
            registerSoftKeys = true
        }
        composeRule.waitForIdle()
        assertEquals("ParentLeft", softKeyHost.activeEntry.value?.left?.label)
        assertEquals("ParentRight", softKeyHost.activeEntry.value?.right?.label)

        // When enabled is true but registerSoftKeys is false, opt-out keeps soft keys with parent.
        composeRule.runOnUiThread {
            enabled = true
            registerSoftKeys = false
        }
        composeRule.waitForIdle()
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
        assertEquals(1, dismissInvoked)
    }

    @Test
    fun inventoryInlineAssetUploadRightSoftKeyDismissesUploadWithoutExitingInventory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousState = host.session.state.value
        val previousInventory = host.session.inventory.value
        val previousBalance = host.session.balance.value
        val rootId = UUID.fromString("00000000-0000-4000-8000-000000000001")
        val sampleInventory = InventoryState(
            rootId = rootId,
            folders = linkedMapOf(
                rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1),
            ),
            items = linkedMapOf(),
            loaded = setOf(rootId),
        )
        setSessionState(host.session, ConnectionState.CONNECTED)
        setSessionBalance(host.session, 100)
        setSessionInventory(host.session, sampleInventory)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        var shellBackInvoked = 0

        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides owner,
                    LocalSoftKeyRegistry provides softKeyHost,
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        RegisterSoftKeys(
                            left = SoftKeyAction("Options") {},
                            center = SoftKeyAction("Select", legendOnly = true),
                            right = SoftKeyAction(
                                label = "Back",
                                allowDuringTextInput = true,
                                onInvoke = { shellBackInvoked++ },
                            ),
                        )
                        InventoryScreen(host = host)
                    }
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("inventory_folder_actions_menu")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_create_menu")
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("inventory_upload_asset")
                .performScrollTo()
                .assertIsDisplayed()
                .performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("Local Asset Upload Studio").assertIsDisplayed()

            composeRule.runOnUiThread {
                assertTrue(
                    softKeyHost.dispatchKeyEvent(
                        keyCode = KeyEvent.KEYCODE_SOFT_RIGHT,
                        action = KeyEvent.ACTION_DOWN,
                        isTextEditorFocused = true,
                    ),
                )
            }
            composeRule.waitForIdle()

            assertEquals(
                "Right soft key while AssetUploadScreen is open inline must not exit Inventory via shell",
                0,
                shellBackInvoked,
            )
            composeRule.onNodeWithText("Local Asset Upload Studio").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("inventory_folder_actions_menu").assertIsDisplayed()
            assertEquals("Options", softKeyHost.activeEntry.value?.left?.label)
            assertEquals("Back", softKeyHost.activeEntry.value?.right?.label)
        } finally {
            setSessionState(host.session, previousState)
            setSessionBalance(host.session, previousBalance)
            setSessionInventory(host.session, previousInventory)
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionBalance(session: ViewerSession, balance: Int?) {
        val field = ViewerSession::class.java.getDeclaredField("_balance")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Int?>).value = balance
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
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

    @Test
    fun sheetContainerEmitsSingleBackSoundOnSoftKeyAndPredictiveBackAndStaysQuietOnCancelOrNull() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        val emitted = mutableListOf<UiInteractionSound>()
        var backSound: UiInteractionSound? by mutableStateOf(UiInteractionSound.DRAWER_CLOSE)
        var dismissCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                PredictiveBackSheetContainer(
                    onDismiss = { dismissCount++ },
                    backSound = backSound,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Text("Audio Sheet")
                }
            }
        }

        // Right soft key emits exactly one DRAWER_CLOSE and zero BUTTON_TAP.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)

        // Cancelled predictive swipe emits zero audio cues.
        emitted.clear()
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_RIGHT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(30f, 100f, 0.5f, BackEventCompat.EDGE_RIGHT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackCancelled()
        }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
        assertTrue("Cancelled predictive back must emit zero audio", emitted.isEmpty())

        // Completed predictive swipe emits exactly one DRAWER_CLOSE.
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.dispatchOnBackStarted(
                BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_RIGHT),
            )
            owner.onBackPressedDispatcher.dispatchOnBackProgressed(
                BackEventCompat(80f, 100f, 0.85f, BackEventCompat.EDGE_RIGHT),
            )
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(2, dismissCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), emitted)

        // Explicit backSound = null stays silent on both right soft key and predictive back.
        emitted.clear()
        composeRule.runOnUiThread {
            backSound = null
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(4, dismissCount)
        assertTrue("backSound = null must emit zero audio on both input paths", emitted.isEmpty())
    }

    @Test
    fun contentHostEmitsSingleBackSoundOnSoftKeyAndPredictiveBackAndStaysQuietOnCancelOrNull() {
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        val emitted = mutableListOf<UiInteractionSound>()
        var backSound: UiInteractionSound? by mutableStateOf(UiInteractionSound.BUTTON_TAP)
        var backCount = 0

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                PredictiveBackContentHost(
                    enabled = true,
                    onBack = { backCount++ },
                    backSound = backSound,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Text("Audio Sub-screen")
                }
            }
        }

        // Right soft key emits exactly one BUTTON_TAP.
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(1, backCount)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), emitted)

        // Cancelled predictive swipe emits zero audio cues.
        emitted.clear()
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
        assertEquals(1, backCount)
        assertTrue("Cancelled predictive back must emit zero audio", emitted.isEmpty())

        // Completed predictive swipe emits exactly one BUTTON_TAP.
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
        assertEquals(2, backCount)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), emitted)

        // Explicit backSound = null stays silent on both right soft key and predictive back.
        emitted.clear()
        composeRule.runOnUiThread {
            backSound = null
        }
        composeRule.waitForIdle()

        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(4, backCount)
        assertTrue("backSound = null must emit zero audio on both input paths", emitted.isEmpty())
    }

    @Test
    fun moreScreenEmitsTabSwitchOnReturnToDestinationAndButtonTapOnIntraStackBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val owner = TestBackOwner()
        val softKeyHost = SoftKeyHost()
        val emitted = mutableListOf<UiInteractionSound>()
        var returnDestination by mutableStateOf<NavDestination?>(null)
        val returnedDestinations = mutableListOf<NavDestination>()

        composeRule.setContent {
            CompositionLocalProvider(
                LocalOnBackPressedDispatcherOwner provides owner,
                LocalSoftKeyRegistry provides softKeyHost,
                LocalUiAudioFeedback provides { emitted += it },
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    MoreScreen(
                        host = host,
                        returnDestination = returnDestination,
                        onReturnToDestination = { destination ->
                            returnedDestinations += destination
                            val _ = selectShellDestinationWithAudio(
                                tapped = destination,
                                currentDestination = NavDestination.MORE,
                                currentSplitPane = SplitCockpitPane.CHAT,
                                isSplitCockpitOpen = false,
                                performUiAudio = { emitted += it },
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Intra-stack back via right soft key emits BUTTON_TAP once.
        host.openSettingsRequested.value = true
        composeRule.waitForIdle()
        emitted.clear()
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), emitted)
        assertTrue(returnedDestinations.isEmpty())

        // Intra-stack back via predictive back emits BUTTON_TAP once.
        host.openSettingsRequested.value = true
        composeRule.waitForIdle()
        emitted.clear()
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), emitted)
        assertTrue(returnedDestinations.isEmpty())

        // Return-to-destination via right soft key emits only TAB_SWITCH (zero BUTTON_TAP).
        composeRule.runOnUiThread {
            returnDestination = NavDestination.WORLD
        }
        composeRule.waitForIdle()
        host.openSettingsRequested.value = true
        composeRule.waitForIdle()
        emitted.clear()
        composeRule.runOnUiThread {
            assertTrue(softKeyHost.dispatchKeyEvent(KeyEvent.KEYCODE_SOFT_RIGHT, KeyEvent.ACTION_DOWN))
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), emitted)
        assertEquals(listOf(NavDestination.WORLD), returnedDestinations)

        // Return-to-destination via predictive back emits only TAB_SWITCH (zero BUTTON_TAP).
        host.openSettingsRequested.value = true
        composeRule.waitForIdle()
        emitted.clear()
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), emitted)
        assertEquals(listOf(NavDestination.WORLD, NavDestination.WORLD), returnedDestinations)
    }
}
