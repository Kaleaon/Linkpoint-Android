package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RetroShellAndCreativeSliderAudioCuesComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun win95MenuDestinationsEmitSingleTabSwitchActiveRetapsStaySilentAndActionsEmitButtonTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val captured = mutableListOf<UiInteractionSound>()
        var selectedDestination by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    val performUiAudio = rememberUiAudioPerformer()
                    val state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Welcome Island",
                        balance = "L$1,000",
                        isWide = false,
                        isCompactHeight = false,
                        snack = SnackbarHostState(),
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = selectedDestination,
                        onSelectDestination = { tapped ->
                            val resolved = selectShellDestinationWithAudio(
                                tapped = tapped,
                                currentDestination = selectedDestination,
                                currentSplitPane = SplitCockpitPane.CHAT,
                                isSplitCockpitOpen = false,
                                performUiAudio = performUiAudio,
                            )
                            selectedDestination = resolved.destination
                        },
                        layout = LocalLinkpointLayout.current,
                        look = LocalLinkpointLook.current,
                    )
                    Win95ClassicShell(state = state) {
                        Text("Win95 body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Re-selecting already-active Chat destination stays silent.
        val _ = composeRule.onNodeWithTag("win95_menu_view").performClick()
        composeRule.waitForIdle()
        captured.clear()
        val _ = composeRule.onNodeWithTag("win95_menu_item_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selectedDestination)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Switching across all seven destination items emits exactly one TAB_SWITCH each (no BUTTON_TAP).
        val destinationClicks = listOf(
            "win95_menu_view" to ("win95_menu_item_inventory" to NavDestination.INVENTORY),
            "win95_menu_world" to ("win95_menu_item_world" to NavDestination.WORLD),
            "win95_menu_world" to ("win95_menu_item_map" to NavDestination.MAP),
            "win95_menu_world" to ("win95_menu_item_radar" to NavDestination.RADAR),
            "win95_menu_world" to ("win95_menu_item_friends" to NavDestination.FRIENDS),
            "win95_menu_help" to ("win95_menu_item_more" to NavDestination.MORE),
            "win95_menu_view" to ("win95_menu_item_chat" to NavDestination.CHAT),
        )
        for ((menuTag, target) in destinationClicks) {
            val (itemTag, expectedDest) = target
            val _ = composeRule.onNodeWithTag(menuTag).performClick()
            composeRule.waitForIdle()
            captured.clear()
            val _ = composeRule.onNodeWithTag(itemTag).performClick()
            composeRule.waitForIdle()
            assertEquals(expectedDest, selectedDestination)
            assertEquals(
                "Expected $itemTag to emit only TAB_SWITCH",
                listOf(UiInteractionSound.TAB_SWITCH),
                captured,
            )
        }

        // Non-destination menu actions keep BUTTON_TAP.
        val actionClicks = listOf(
            "win95_menu_file" to "win95_menu_item_balance",
            "win95_menu_file" to "win95_menu_item_profile",
            "win95_menu_file" to "win95_menu_item_logout",
            "win95_menu_view" to "win95_menu_item_appearance",
        )
        for ((menuTag, itemTag) in actionClicks) {
            val _ = composeRule.onNodeWithTag(menuTag).performClick()
            composeRule.waitForIdle()
            captured.clear()
            val _ = composeRule.onNodeWithTag(itemTag).performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Expected non-destination $itemTag to emit BUTTON_TAP",
                listOf(UiInteractionSound.BUTTON_TAP),
                captured,
            )
        }
    }

    @Test
    fun pipBoyInventorySubTabsEmitTabSwitchAndSilenceActiveRetaps() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val entries = app.host.subViews.entriesFor(ScreenSubViewRegistry.SCREEN_INVENTORY)
        val captured = mutableListOf<UiInteractionSound>()
        var activeSubId by mutableStateOf("all")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_amber"),
                layout = LayoutPacks.PIP_BOY,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    PipBoyInventoryThumbTabs(
                        entries = entries,
                        activeSubId = activeSubId,
                        inboxCount = 2,
                        onSelect = { activeSubId = it },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        captured.clear()

        // Re-tapping already-selected "all" sub-tab stays silent.
        val _ = composeRule.onNodeWithTag("inventory_tab_all")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals("all", activeSubId)
        assertEquals(emptyList<UiInteractionSound>(), captured)

        // Switching to another sub-tab emits TAB_SWITCH (not SELECTION_TICK).
        for (targetId in listOf("recent", "worn", "inbox", "marketplace", "library")) {
            captured.clear()
            val _ = composeRule.onNodeWithTag("inventory_tab_$targetId")
                .performScrollTo()
                .performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals(targetId, activeSubId)
            assertEquals(
                "Expected Pip-Boy sub-tab $targetId to emit TAB_SWITCH",
                listOf(UiInteractionSound.TAB_SWITCH),
                captured,
            )
        }
    }

    @Test
    fun sketchpadBrushSizeAndOpacitySlidersEmitSliderDetent() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val _ = host.session.localTextures.clear()
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    LocalTextureSketchpadDialog(
                        host = host,
                        displayName = "Audio Test Sketch",
                        onBoundLocalTexture = {},
                        onPromoteToUpload = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        captured.clear()
        val _ = composeRule.onNodeWithTag("sketchpad_size_slider")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                val _ = setProgress(32f)
            }
        composeRule.waitForIdle()
        assertTrue(
            "Expected sketchpad_size_slider to emit SLIDER_DETENT, got $captured",
            captured.contains(UiInteractionSound.SLIDER_DETENT),
        )

        captured.clear()
        val _ = composeRule.onNodeWithTag("sketchpad_opacity_slider")
            .performScrollTo()
            .assertIsDisplayed()
            .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                val _ = setProgress(0.35f)
            }
        composeRule.waitForIdle()
        assertTrue(
            "Expected sketchpad_opacity_slider to emit SLIDER_DETENT, got $captured",
            captured.contains(UiInteractionSound.SLIDER_DETENT),
        )

        val _ = host.session.localTextures.clear()
    }

    @Test
    fun cameraPbrSlidersEmitSliderDetent() {
        val sampleBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.rgb(120, 140, 160))
        }
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    CameraTextureCaptureDialog(
                        mode = CameraCaptureMode.PBR_MATERIAL,
                        maxDimension = 32,
                        initialCapturedBitmap = sampleBmp,
                        onCaptured = { _, _ -> },
                        onPbrCaptured = { _, _ -> },
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                val _ = composeRule.onNodeWithTag("camera_capture_use_btn").assertIsEnabled()
                true
            }.getOrDefault(false)
        }

        val pbrSliderTargets = listOf(
            "camera_pbr_seam_blend" to 0.35f,
            "camera_pbr_normal_strength" to 4.5f,
            "camera_pbr_roughness" to 0.85f,
            "camera_pbr_metallic" to 0.75f,
        )
        for ((tag, targetValue) in pbrSliderTargets) {
            captured.clear()
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertIsDisplayed()
                .performSemanticsAction(SemanticsActions.SetProgress) { setProgress ->
                    val _ = setProgress(targetValue)
                }
            composeRule.waitForIdle()
            assertTrue(
                "Expected $tag to emit SLIDER_DETENT, got $captured",
                captured.contains(UiInteractionSound.SLIDER_DETENT),
            )
        }
    }
}
