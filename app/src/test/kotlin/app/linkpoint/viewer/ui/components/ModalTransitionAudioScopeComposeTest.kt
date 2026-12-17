package app.linkpoint.viewer.ui.components

import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ExperiencePermissionPrompt
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ScriptDialog
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.LoginScreen
import app.linkpoint.viewer.ui.SystemDialogSheetHost
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class ModalTransitionAudioScopeComposeTest {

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

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: Any,
        fieldName: String,
        value: T,
    ) {
        val field = session.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun modalTransitionAudioControllerEnforcesOneShotOpenAndCloseAndRespectsGuards() {
        val captured = mutableListOf<UiInteractionSound>()
        val controller = ModalTransitionAudioController(
            performAudio = { captured += it },
            initialEnabled = true,
            initialCanDismiss = true,
        )

        controller.emitOpenOnce()
        controller.emitOpenOnce()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        assertTrue(controller.openCueEmitted)

        controller.canDismiss = false
        controller.emitCloseOnce()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        assertFalse(controller.closeCueEmitted)

        controller.canDismiss = true
        controller.emitCloseOnce()
        controller.emitCloseOnce()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertTrue(controller.closeCueEmitted)

        // Reset allows a fresh lifecycle.
        captured.clear()
        controller.reset()
        controller.emitOpenOnce()
        controller.canDismiss = false
        controller.emitCloseOnceUnconditionally()
        controller.emitCloseOnceUnconditionally()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)

        // Restoring initialOpenEmitted = true (e.g. after configuration change) suppresses duplicate open cue.
        captured.clear()
        val restored = ModalTransitionAudioController(
            performAudio = { captured += it },
            initialEnabled = true,
            initialOpenEmitted = true,
        )
        restored.emitOpenOnce()
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Disabled controller stays silent for all cues.
        val disabled = ModalTransitionAudioController(
            performAudio = { captured += it },
            initialEnabled = false,
        )
        disabled.emitOpenOnce()
        disabled.emitCloseOnce()
        disabled.emitCloseOnceUnconditionally()
        assertEquals(emptyList<UiInteractionSound>(), captured)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun untitledThemedBottomSheetCloseButtonEmitsDrawerCloseOnceForEmbeddedAndNonEmbeddedPanels() {
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(false)
        var embeddedInSheet by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        ThemedBottomSheet(
                            onDismissRequest = { sheetOpen = false },
                            paneTitleText = "Untitled Sheet Panel",
                            modifier = Modifier.testTag("test_untitled_sheet"),
                            delegateHeaderFocus = true,
                        ) {
                            ThemedToolPanel(
                                title = "Untitled Sheet Panel",
                                onClose = { sheetOpen = false },
                                embeddedInSheet = embeddedInSheet,
                            ) {
                                Text("Sheet body")
                            }
                        }
                    }
                }
            }
        }

        // Case 1: embeddedInSheet = true (SharedMediaSheet, ChatScreen voice controls)
        embeddedInSheet = true
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("tool_panel_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })

        // Case 2: embeddedInSheet = false (Root voice controls, ChatScreen group roster)
        captured.clear()
        embeddedInSheet = false
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("tool_panel_close").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })

        // Case 3: Programmatic removal does NOT emit DRAWER_CLOSE.
        captured.clear()
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        sheetOpen = false
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun accessibleModalOverlayHostWithNestedToolPanelEmitsSingleDrawerCloseWithoutButtonTap() {
        val captured = mutableListOf<UiInteractionSound>()
        var overlayOpen by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (overlayOpen) {
                        AccessibleModalOverlayHost(
                            paneTitle = "Grid Splash Web",
                            onDismiss = { overlayOpen = false },
                            overlayTestTag = "test_grid_splash_overlay",
                            scrimTestTag = "test_grid_splash_scrim",
                        ) { headerFocusRequester, dismissOverlay ->
                            ThemedToolPanel(
                                title = "Grid Splash",
                                onClose = dismissOverlay,
                                headerFocusRequester = headerFocusRequester,
                            ) {
                                Text("Splash content")
                            }
                        }
                    }
                }
            }
        }

        // X button close emits only DRAWER_CLOSE (no BUTTON_TAP, no duplicate DRAWER_CLOSE).
        overlayOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("tool_panel_close").performClick()
        composeRule.waitForIdle()
        assertFalse(overlayOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })

        // Scrim tap emits only DRAWER_CLOSE once.
        captured.clear()
        overlayOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("test_grid_splash_scrim").performTouchInput {
            click(Offset(4f, 4f))
        }
        composeRule.waitForIdle()
        assertFalse(overlayOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)

        // Escape key emits only DRAWER_CLOSE once.
        captured.clear()
        overlayOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("test_grid_splash_overlay").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(overlayOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
    }

    @Test
    fun themedModalDialogAndThemedDialogPropagateScopeAndRespectCanDismiss() {
        val captured = mutableListOf<UiInteractionSound>()
        var showModalDialog by mutableStateOf(false)
        var showThemedDialog by mutableStateOf(false)
        var canDismiss by mutableStateOf(false)
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (showModalDialog) {
                        ThemedModalDialog(
                            onDismissRequest = { showModalDialog = false },
                            canDismiss = canDismiss,
                            onDismissBlocked = { blockedCount++ },
                        ) { dismiss ->
                            ThemedToolPanel(
                                title = "Modal Tool",
                                onClose = dismiss,
                            ) {
                                Text("Modal body")
                            }
                        }
                    }
                    if (showThemedDialog) {
                        ThemedDialog(
                            title = "Standard Dialog",
                            onDismissRequest = { showThemedDialog = false },
                            closeTestTag = "test_themed_dialog_close",
                        ) {
                            Text("Dialog body")
                        }
                    }
                }
            }
        }

        // ThemedModalDialog with canDismiss = false blocks DRAWER_CLOSE and suppresses BUTTON_TAP.
        showModalDialog = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithTag("tool_panel_close").performClick()
        composeRule.waitForIdle()
        assertTrue(showModalDialog)
        assertEquals(1, blockedCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // Enabling canDismiss emits DRAWER_CLOSE once with zero BUTTON_TAP.
        canDismiss = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("tool_panel_close").performClick()
        composeRule.waitForIdle()
        assertFalse(showModalDialog)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)

        // ThemedDialog emits DRAWER_OPEN once and DRAWER_CLOSE once on close button tap.
        captured.clear()
        showThemedDialog = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)
        val _ = composeRule.onNodeWithContentDescription("Close Standard Dialog").performClick()
        composeRule.waitForIdle()
        assertFalse(showThemedDialog)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun systemDialogSheetHostEmitsSingleOpenAndCloseCuesAcrossAllSevenDockedPromptTypes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val session = host.session
        val captured = mutableListOf<UiInteractionSound>()

        fun clearAllQueues() {
            setSessionFlow(session, "_notifications", emptyList<NotificationRecord>())
            setSessionFlow(session, "_offers", emptyList<PendingOffer>())
            setSessionFlow(session, "_scriptPermissions", emptyList<ScriptPermissionPrompt>())
            setSessionFlow(session, "_experiencePermissions", emptyList<ExperiencePermissionPrompt>())
            setSessionFlow(session, "_dialogs", emptyList<ScriptDialog>())
        }

        clearAllQueues()

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                        SystemDialogSheetHost(host = host)
                    }
                }
            }

            composeRule.waitForIdle()
            assertEquals(emptyList<UiInteractionSound>(), captured)

            val cases: List<Pair<String, () -> Unit>> = listOf(
                "RegionRestartAlert" to {
                    setSessionFlow(
                        session,
                        "_notifications",
                        listOf(
                            NotificationRecord(
                                id = UUID.randomUUID().toString(),
                                kind = NotificationKind.SIMULATOR_ALERT,
                                category = NotificationCategory.ALERTS,
                                title = "Region restart in 5 minutes",
                                body = "This region will restart for maintenance.",
                                timestampMs = 1_000L,
                                status = NotificationStatus.UNREAD,
                            ),
                        ),
                    )
                },
                "TeleportOffer" to {
                    setSessionFlow(
                        session,
                        "_offers",
                        listOf(
                            PendingOffer.Lure(
                                id = UUID.randomUUID(),
                                fromName = "Alex Resident",
                                text = "Join me at the sandbox!",
                            ),
                        ),
                    )
                },
                "InventoryOrSocialOffer" to {
                    setSessionFlow(
                        session,
                        "_offers",
                        listOf<PendingOffer>(
                            PendingOffer.InventoryOffer(
                                id = UUID.randomUUID(),
                                fromName = "Alex Resident",
                                text = "Gift Box",
                                fromId = UUID.randomUUID(),
                            ),
                        ),
                    )
                },
                "ScriptPermission" to {
                    setSessionFlow(
                        session,
                        "_scriptPermissions",
                        listOf(
                            ScriptPermissionPrompt(
                                taskId = UUID.randomUUID(),
                                itemId = UUID.randomUUID(),
                                objectName = "Dance HUD",
                                objectOwner = "Alex Resident",
                                questions = 0x0010,
                            ),
                        ),
                    )
                },
                "ExperiencePermission" to {
                    setSessionFlow(
                        session,
                        "_experiencePermissions",
                        listOf(
                            ExperiencePermissionPrompt(
                                experienceId = UUID.randomUUID(),
                                objectId = UUID.randomUUID(),
                                objectName = "Portal Gate",
                                experienceName = "Adventure World",
                            ),
                        ),
                    )
                },
                "SimulatorAlert" to {
                    setSessionFlow(
                        session,
                        "_notifications",
                        listOf(
                            NotificationRecord(
                                id = UUID.randomUUID().toString(),
                                kind = NotificationKind.SIMULATOR_ALERT,
                                category = NotificationCategory.ALERTS,
                                title = "Parcel Notice",
                                body = "Welcome to the parcel.",
                                timestampMs = 2_000L,
                                status = NotificationStatus.UNREAD,
                            ),
                        ),
                    )
                },
                "ScriptDialogPrompt" to {
                    setSessionFlow(
                        session,
                        "_dialogs",
                        listOf(
                            ScriptDialog(
                                objectId = UUID.randomUUID(),
                                objectName = "Jukebox",
                                ownerName = "Alex Resident",
                                message = "Pick a song",
                                channel = -42,
                                imageId = UUID(0, 0),
                                buttons = listOf("Play", "Stop"),
                            ),
                        ),
                    )
                },
            )

            for ((label, seedPrompt) in cases) {
                captured.clear()
                seedPrompt()
                composeRule.waitForIdle()
                assertEquals(
                    "Expected single DRAWER_OPEN on entry for $label",
                    listOf(UiInteractionSound.DRAWER_OPEN),
                    captured,
                )

                val _ = composeRule.onNodeWithTag("system_dialog_close")
                    .performSemanticsAction(SemanticsActions.OnClick)
                composeRule.waitForIdle()
                assertEquals(
                    "Expected single DRAWER_OPEN + DRAWER_CLOSE without BUTTON_TAP for $label",
                    listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE),
                    captured,
                )
                assertEquals(
                    "Close button must not emit BUTTON_TAP for $label",
                    0,
                    captured.count { it == UiInteractionSound.BUTTON_TAP },
                )

                clearAllQueues()
                composeRule.waitForIdle()
            }
        } finally {
            clearAllQueues()
        }
    }

    @Test
    fun loginScreenStartupOverlaysEmitDrawerOpenAndDrawerCloseWithoutButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val owner = TestBackOwner()
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalOnBackPressedDispatcherOwner provides owner,
                    LocalUiAudioFeedback provides { captured += it },
                ) {
                    LoginScreen(host = host)
                }
            }
        }

        composeRule.waitForIdle()
        captured.clear()

        // Opening Settings overlay emits DRAWER_OPEN.
        val _ = composeRule.onNodeWithTag("login_settings_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("startup_settings_back").assertIsDisplayed()
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })
        assertEquals(0, captured.count { it == UiInteractionSound.DRAWER_CLOSE })

        // Dismissing via header Back button emits DRAWER_CLOSE once and zero BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("startup_settings_back").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })

        // Re-opening Settings and dismissing via PredictiveBackContentHost emits DRAWER_CLOSE once and zero BUTTON_TAP.
        captured.clear()
        val _ = composeRule.onNodeWithTag("login_settings_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("startup_settings_back").assertIsDisplayed()
        assertEquals(1, captured.count { it == UiInteractionSound.DRAWER_OPEN })

        captured.clear()
        composeRule.runOnUiThread {
            owner.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), captured)
        assertEquals(0, captured.count { it == UiInteractionSound.BUTTON_TAP })
    }

    @Test
    fun worldScreenDockedSheetSurfaceDoesNotAutoEmitTransitionAudio() {
        val captured = mutableListOf<UiInteractionSound>()
        var showDocked by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (showDocked) {
                        ThemedDockedSheetSurface(paneTitleText = "World Docked Tool") {
                            Text("Docked tool content")
                        }
                    }
                }
            }
        }

        showDocked = true
        composeRule.waitForIdle()
        showDocked = false
        composeRule.waitForIdle()
        assertEquals(
            "ThemedDockedSheetSurface must stay opt-in so WorldScreen does not double-fire drawer cues",
            emptyList<UiInteractionSound>(),
            captured,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetRoutesBlockedDismissalsWithoutLatchingCloseAudio() {
        val captured = mutableListOf<UiInteractionSound>()
        var sheetOpen by mutableStateOf(false)
        var canDismiss by mutableStateOf(false)
        var withBlockedHandler by mutableStateOf(true)
        var blockedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    if (sheetOpen) {
                        ThemedBottomSheet(
                            onDismissRequest = { sheetOpen = false },
                            paneTitleText = "Guarded Sheet",
                            canDismiss = canDismiss,
                            onDismissBlocked = if (withBlockedHandler) {
                                { blockedCount++ }
                            } else {
                                null
                            },
                            modifier = Modifier.testTag("test_guarded_sheet"),
                        ) {
                            Text(
                                text = "Guarded Sheet Body",
                                modifier = Modifier.testTag("test_guarded_sheet_body"),
                            )
                        }
                    }
                }
            }
        }

        // 1. Blocked dismissal with onDismissBlocked on Escape & Back emits zero DRAWER_CLOSE and stays unlatched.
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("test_guarded_sheet_body").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        assertEquals(1, blockedCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        composeRule.runOnUiThread {
            (ShadowDialog.getLatestDialog() as? ComponentDialog)?.onBackPressedDispatcher?.onBackPressed()
        }
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        assertEquals(2, blockedCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        // 2. Subsequent clean dismissal still emits DRAWER_CLOSE exactly once.
        canDismiss = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_guarded_sheet_body").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)

        // 3. Blocked dismissal without onDismissBlocked (e.g. busy/saving) stays silent and does not latch.
        captured.clear()
        blockedCount = 0
        canDismiss = false
        withBlockedHandler = false
        sheetOpen = true
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        val _ = composeRule.onNodeWithTag("test_guarded_sheet_body").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertTrue(sheetOpen)
        assertEquals(0, blockedCount)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), captured)

        canDismiss = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("test_guarded_sheet_body").performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertFalse(sheetOpen)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), captured)
    }
}
