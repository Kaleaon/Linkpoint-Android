package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.viewer.DesktopBuildCommand
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.buildDesktopKeyboardShortcutGroups
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.DesktopShadowSpec
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.desktopShadow
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveDesktopDropdownMenuItemShape
import app.linkpoint.viewer.ui.components.resolveDesktopInlineChatInputBorder
import app.linkpoint.viewer.ui.components.resolveDesktopMenuBarTriggerBorder
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlShape
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarFocusIndicatorShape
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executors
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeDesktopState(
        isWide: Boolean = true,
        isCompactHeight: Boolean = false,
        selectedDestination: NavDestination = NavDestination.WORLD,
        onSelectDestination: (NavDestination) -> Unit = {},
        desktopChrome: DesktopChromeState = DesktopChromeState(enabled = true, clockText = "14:25"),
        splitMode: SplitCockpitMode = if (isWide && desktopChrome.enabled) {
            SplitCockpitMode.DESKTOP_FLOATERS
        } else {
            SplitCockpitMode.NONE
        },
        onOpenBalance: () -> Unit = {},
        onOpenAppearance: () -> Unit = {},
    ): ShellChromeState = ShellChromeState(
        title = "Ahern",
        subtitle = "Resident",
        balance = "L$ 2,500",
        isWide = isWide,
        isCompactHeight = isCompactHeight,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = onOpenBalance,
        onOpenMyProfile = {},
        onOpenAppearance = onOpenAppearance,
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = onSelectDestination,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        telemetry = ShellTelemetrySummary(
            fps = 60,
            simStatus = "SIM OK",
            regionName = "Ahern",
            regionMaturity = "G",
            connectionState = ConnectionState.CONNECTED,
        ),
        desktopChrome = desktopChrome,
        splitMode = splitMode,
    )

    @Test
    fun desktopWorkspaceShell_renders32dpMenuBarAnd40dpTaskbarWithLiveTelemetry() {
        var balanceClicks = 0
        var themeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val expectedAdaptation = requireNotNull(Palettes.ALL.first().desktopAdaptation)
        assertTrue(
            "Menu bar height (${menuBounds.height}) must be >= adaptation height (${expectedAdaptation.menuBar.height})",
            menuBounds.height >= expectedAdaptation.menuBar.height - 1.dp,
        )
        assertTrue(
            "Taskbar height (${taskbarBounds.height}) must be >= adaptation height (${expectedAdaptation.taskbar.height})",
            taskbarBounds.height >= expectedAdaptation.taskbar.height - 1.dp,
        )

        // All 7 menus exist
        assertEquals(7, DesktopMenuId.entries.size)
        DesktopMenuId.entries.forEach { menu ->
            val _ = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").assertIsDisplayed()
        }

        // Trailing status strip displays L$, region + maturity, FPS, clock, and theme trigger
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertTextContains("L$ 2,500")
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertTextContains("Ahern [G]")
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertTextContains("60 FPS")
        val _ = composeRule.onNodeWithTag("desktop_status_clock").assertTextContains("14:25")

        // Non-Win95 layout packs must NOT render win95_start_button
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)
    }

    @Test
    fun desktopMenuBar_viewMenuShowsDynamic20FloaterCheckmarksAndTogglesFloater() {
        val toggled = mutableListOf<String>()
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                onToggleFloater = { toggled += it },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()

        val dropdownBounds = composeRule.onNodeWithTag("desktop_menu_dropdown_view").getUnclippedBoundsInRoot()
        assertTrue(
            "Dropdown width must be at least 216.dp, got ${dropdownBounds.width}",
            dropdownBounds.width >= 216.dp,
        )

        val itemBounds = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").getUnclippedBoundsInRoot()
        assertTrue(
            "Dropdown item height must be at least 32.dp, got ${itemBounds.height}",
            itemBounds.height >= 32.dp,
        )

        val _ = composeRule
            .onNodeWithTag("desktop_menu_check_view_floater_inventory", useUnmergedTree = true)
            .assertExists()
        composeRule
            .onNodeWithTag("desktop_menu_check_view_floater_radar", useUnmergedTree = true)
            .assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        assertEquals(listOf("inventory"), toggled)
    }

    @Test
    fun desktopTaskbar_supportsNearbyChatFloaterPillsCamHudAndEightDefaultDockButtons() {
        val sentMessages = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(false)

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                camHudActive = camHudActive,
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Inline Nearby Chat form dimensions (260dp..340dp wide, >= 48dp high)
        val chatFormBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        assertTrue(
            "Chat form width must be in 260..340dp, got ${chatFormBounds.width}",
            chatFormBounds.width in 260.dp..340.dp,
        )
        assertEquals(48f, chatFormBounds.height.value, 1f)

        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Hello Ahern")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        assertEquals(listOf("Hello Ahern"), sentMessages)

        // Floater pills (active, unfocused, minimized)
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performScrollTo().performClick()
        assertEquals(listOf("inventory", "friends", "radar"), clickedPills)

        // CAM HUD toggle
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        assertTrue(camHudActive)

        // All 8 default dock buttons exist, expose localized contentDescription, and fire callbacks
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        DesktopDockButtonId.DEFAULT_DOCK_IDS.forEach { id ->
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_${id.id}")
                .performScrollTo()
                .assertContentDescriptionEquals(appContext.getString(id.contentDescriptionRes))
                .performClick()
        }
        assertEquals(DesktopDockButtonId.DEFAULT_DOCK_IDS, clickedDockButtons)
    }

    @Test
    fun win95ClassicShell_rendersInteractiveMenusAndDesktopTaskbarInDesktopMode() {
        val actions = mutableListOf<DesktopMenuAction>()
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var inputModeManager: InputModeManager? = null
        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                onMenuAction = { actions += it },
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed()

        // Start button satisfies 48dp touch target, 2dp double bevel, focus ring traversal, and selects MORE
        val startNode = composeRule.onNodeWithTag("win95_start_button")
        val startBounds = startNode.getUnclippedBoundsInRoot()
        assertTrue("win95_start_button width ${startBounds.width} >= 48.dp", startBounds.width >= 47.5.dp)
        assertTrue("win95_start_button height ${startBounds.height} >= 48.dp", startBounds.height >= 47.5.dp)
        val _ = startNode.assertIsNotSelected()
        val startIdleBevels = startNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("win95_start_button must apply exactly one Bevel3DFrameElement", 1, startIdleBevels.size)
        assertEquals("win95_start_button bevel thickness must be 2dp", 2.dp, startIdleBevels.single().strokeWidth)
        assertTrue("win95_start_button must use doubleBevel", startIdleBevels.single().doubleBevel)
        assertFalse("Unselected win95_start_button bevel must be raised", startIdleBevels.single().sunken)

        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        val _ = startNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = startNode.assertIsFocused()

        val _ = startNode.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_popup").assertIsDisplayed()
        val _ = startNode.assertIsSelected()
        val startSelectedBevels = startNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Selected win95_start_button must apply exactly one Bevel3DFrameElement", 1, startSelectedBevels.size)
        assertEquals("Selected win95_start_button bevel thickness must be 2dp", 2.dp, startSelectedBevels.single().strokeWidth)
        assertTrue("Selected win95_start_button must use doubleBevel", startSelectedBevels.single().doubleBevel)
        assertTrue("Selected win95_start_button bevel must invert to sunken", startSelectedBevels.single().sunken)

        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)
        val _ = startNode.assertIsSelected()

        val sayBevels = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .mapNotNull { it.modifier as? Bevel3DFrameElement }
        assertEquals("Win95 SAY button must apply exactly one Bevel3DFrameElement", 1, sayBevels.size)
        assertEquals("Win95 SAY button bevel thickness must be 2dp", 2.dp, sayBevels.single().strokeWidth)
        assertTrue("Win95 SAY button must use doubleBevel", sayBevels.single().doubleBevel)
        assertFalse("Win95 SAY button bevel must be raised", sayBevels.single().sunken)

        // Menu headers and taskbar controls support keyboard focus traversal
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_world").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_world_teleport_home").performClick()
        assertEquals(listOf(DesktopMenuAction.TeleportHome), actions)
    }

    @Test
    @Config(qualifiers = "+de")
    fun desktopChrome_rendersLocalizedMenuAndDockLabelsFromStringResources() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(enabled = true),
                        ),
                    ) {
                        Text("Win95 Localized Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // German menu headers loaded from values-de/strings_shell.xml (case-insensitive to respect DesktopAdaptation.menuBar.textTransform)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertTextContains("Datei", ignoreCase = true)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").assertTextContains("Bearbeiten", ignoreCase = true)
        val _ = composeRule.onNodeWithTag("desktop_menu_header_build").assertTextContains("Bauen", ignoreCase = true)

        // German dock button labels loaded from values-de/strings_shell.xml
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertTextContains("FLUG")
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_sun").assertTextContains("SONNE")

        // Open World menu and verify German menu item label
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_world_teleport_home")
            .assertTextContains("Nach Hause teleportieren")
    }

    @Test
    fun desktopTaskbar_supportsCustomLeadingContentSlot() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(),
                        leadingContent = {
                            Text("Custom", modifier = Modifier.testTag("custom_taskbar_leading"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("custom_taskbar_leading").assertIsDisplayed()
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun win95ClassicShell_preservesLegacyChromeWhenDesktopModeDisabled() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 412.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = false,
                            desktopChrome = DesktopChromeState(enabled = false),
                        ),
                    ) {
                        Text("Win95 Narrow Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_menu_buttons_row").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar").assertDoesNotExist()
    }

    @Test
    fun buildDesktopKeyboardShortcutGroups_registersDesktopMenuBuildAndFloaterGroups() {
        val groups = buildDesktopKeyboardShortcutGroups(ApplicationProvider.getApplicationContext())
        assertEquals(
            listOf("Desktop Menu", "Build Mode", "Floaters & Windows"),
            groups.map { it.label.toString() },
        )
        assertTrue(groups.all { it.items.isNotEmpty() })

        val allItems = groups.flatMap { it.items }.associateBy { it.label.toString() }
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Take Snapshot"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Take Snapshot"]?.modifiers,
        )
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Sit / Stand"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_ALT_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Sit / Stand"]?.modifiers,
        )
        assertEquals(android.view.KeyEvent.KEYCODE_F, allItems["Search"]?.keycode)
        assertEquals(android.view.KeyEvent.META_CTRL_ON, allItems["Search"]?.modifiers)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Command Palette"]?.keycode)
        assertEquals(android.view.KeyEvent.META_CTRL_ON, allItems["Command Palette"]?.modifiers)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Cycle Side Pane"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Cycle Side Pane"]?.modifiers,
        )
        assertEquals(android.view.KeyEvent.KEYCODE_TAB, allItems["Cycle Windows & Panes"]?.keycode)
        assertEquals(android.view.KeyEvent.META_CTRL_ON, allItems["Cycle Windows & Panes"]?.modifiers)
        assertEquals(android.view.KeyEvent.KEYCODE_TAB, allItems["Cycle Windows & Panes (Reverse)"]?.keycode)
        assertEquals(
            android.view.KeyEvent.META_CTRL_ON or android.view.KeyEvent.META_SHIFT_ON,
            allItems["Cycle Windows & Panes (Reverse)"]?.modifiers,
        )
    }

    @Test
    fun buildDesktopKeyboardShortcutGroups_localizesHeadersAndLabelsForNonEnglishLocale() {
        val baseContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val germanConfig = Configuration(baseContext.resources.configuration).apply {
            setLocale(java.util.Locale.GERMAN)
        }
        val germanContext = baseContext.createConfigurationContext(germanConfig)
        val groups = buildDesktopKeyboardShortcutGroups(germanContext)
        assertEquals(
            listOf("Desktop-Menü", "Baumodus", "Floater & Fenster"),
            groups.map { it.label.toString() },
        )
        val allItems = groups.flatMap { it.items }.associateBy { it.label.toString() }
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Schnappschuss aufnehmen"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_B, allItems["Build-Tools umschalten"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_S, allItems["Sitzen / Stehen"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Befehlspalette"]?.keycode)
        assertEquals(android.view.KeyEvent.KEYCODE_K, allItems["Seitenleiste wechseln"]?.keycode)
    }

    @Test
    fun controlsSettingsScreen_showsDesktopShortcutConflictWarningWhenBoundToReservedChord() {
        val host = testHost()
        val previousConfig = host.worldInput.config.value
        val collidingConfig = app.linkpoint.viewer.input.InputConfig.DEFAULT.withKeyBinding(
            action = app.linkpoint.viewer.input.WorldAction.OPEN_QUICK_MENU,
            chord = app.linkpoint.viewer.input.KeyChord(android.view.KeyEvent.KEYCODE_F, ctrl = true),
            slot = 0,
        )
        host.updateInputConfig(collidingConfig)
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    ControlsSettingsScreen(host = host)
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("controls_tab_bindings").performClick()
            composeRule.waitForIdle()

            // Trigger a live keyboard capture conflict against Ctrl+Shift+S (Take Snapshot).
            val sitOnGroundPrimary = hasContentDescription("Sit on Ground Primary Key", substring = true)
            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(sitOnGroundPrimary)
            composeRule.waitForIdle()
            val _ = composeRule.onNode(sitOnGroundPrimary).performClick()
            composeRule.waitForIdle()
            val listener = host.worldInput.captureListener
            assertTrue("Expected keyboard capture listener to be active", listener != null)
            composeRule.runOnIdle {
                listener?.invoke(
                    app.linkpoint.viewer.input.CapturedInput.Keyboard(
                        app.linkpoint.viewer.input.KeyChord(
                            android.view.KeyEvent.KEYCODE_S,
                            shift = true,
                            ctrl = true,
                        ),
                    ),
                )
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("controls_desktop_conflict_warning")
                .assertIsDisplayed()
                .assertTextContains("Ctrl+Shift+S", substring = true)
                .assertTextContains("Take Snapshot", substring = true)

            // Overwrite / dismiss dialog, then verify inline desktop shortcut conflict warning on OPEN_QUICK_MENU (Ctrl+F -> Search).
            val _ = composeRule.onNodeWithTag("controls_conflict_overwrite").performClick()
            composeRule.waitForIdle()

            val _ = composeRule.onNode(hasScrollToNodeAction())
                .performScrollToNode(hasTestTag("bind_desktop_conflict_open_quick_menu"))
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("bind_desktop_conflict_open_quick_menu")
                .assertIsDisplayed()
                .assertTextContains("Ctrl+F", substring = true)
                .assertTextContains("Search", substring = true)
        } finally {
            host.updateInputConfig(previousConfig)
        }
    }

    @Test
    fun desktopMenuBar_headersExposeExpandableSemanticsAndTelemetryTargetsMeet24dpMinimum() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = makeDesktopState())
                }
            }
        }
        composeRule.waitForIdle()

        DesktopMenuId.entries.forEach { menu ->
            val node = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}")
            val semantics = node.fetchSemanticsNode().config
            assertEquals(Role.Button, semantics.getOrNull(SemanticsProperties.Role))
            assertEquals("Collapsed", semantics.getOrNull(SemanticsProperties.StateDescription))
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("${menu.testTagKey} header width must be >= 48.dp, got ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("${menu.testTagKey} header height must be >= 48.dp, got ${bounds.height}", bounds.height >= 48.dp)
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Expanded",
            composeRule.onNodeWithTag("desktop_menu_header_view")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            "Collapsed",
            composeRule.onNodeWithTag("desktop_menu_header_file")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.StateDescription),
        )

        listOf("desktop_status_balance", "desktop_status_theme_trigger").forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            val bounds = node.getUnclippedBoundsInRoot()
            assertEquals(Role.Button, node.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
            assertTrue("$tag width must be >= 48.dp, got ${bounds.width}", bounds.width >= 48.dp)
            assertTrue("$tag height must be >= 48.dp, got ${bounds.height}", bounds.height >= 48.dp)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_dropdownItemsExposeCheckboxAndButtonRolesAndSyncFocusWithArrowKeys() {
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. All 20 View items expose Role.Checkbox and ToggleableState matching visibility.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()

        assertEquals(20, floaters.size)
        floaters.forEach { floater ->
            val itemNode = composeRule.onNodeWithTag("desktop_menu_item_view_floater_${floater.id}")
            val config = itemNode.fetchSemanticsNode().config
            assertEquals(
                "View floater ${floater.id} must expose Role.Checkbox",
                Role.Checkbox,
                config.getOrNull(SemanticsProperties.Role),
            )
            val expectedState = if (floater.isVisibleInViewMenu) ToggleableState.On else ToggleableState.Off
            assertEquals(
                "View floater ${floater.id} toggleableState mismatch",
                expectedState,
                config.getOrNull(SemanticsProperties.ToggleableState),
            )
        }

        // 2. Open File menu and verify action items expose Role.Button and arrow keys move Compose focus.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()

        val uploadNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
        val snapshotNode = composeRule.onNodeWithTag("desktop_menu_item_file_snapshot")
        val logoutNode = composeRule.onNodeWithTag("desktop_menu_item_file_logout")

        listOf(uploadNode, snapshotNode, logoutNode).forEach { node ->
            val semanticsNode = node.fetchSemanticsNode()
            assertEquals(Role.Button, semanticsNode.config.getOrNull(SemanticsProperties.Role))
            assertNull(semanticsNode.config.getOrNull(SemanticsProperties.ToggleableState))
            val hasFocusRing = semanticsNode.layoutInfo
                .getModifierInfo()
                .any { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }
            assertTrue("Dropdown menu item must attach LinkpointFocusRingElement", hasFocusRing)
        }

        val _ = uploadNode.assertIsFocused()

        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file")
        val _ = dropdown.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = snapshotNode.assertIsFocused()

        val _ = dropdown.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        val _ = logoutNode.assertIsFocused()

        val _ = dropdown.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        val _ = uploadNode.assertIsFocused()

        val _ = dropdown.performKeyInput { pressKey(Key.DirectionUp) }
        composeRule.waitForIdle()
        val _ = logoutNode.assertIsFocused()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_hoverSwitchesOpenMenusSyncsItemFocusAndTabDismissesDropdown() {
        val invokedActions = mutableListOf<DesktopMenuAction>()
        var releaseMenuFocusCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = defaultDesktopFloaters(),
                                canUndoBuild = false,
                                canRedoBuild = true,
                                onMenuAction = { invokedActions += it },
                                onReleaseMenuFocus = { releaseMenuFocusCount++ },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Hovering a header while closed does not open its dropdown.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").performMouseInput {
            enter(center)
            exit()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertDoesNotExist()

        // 2. Open File menu, hover Snapshot item, verify Compose focus syncs and Enter activates it.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_upload").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_snapshot").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_file_snapshot").assertIsFocused()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            pressKey(Key.Enter)
        }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.TakeSnapshot), invokedActions)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()

        // 3. Re-open File menu and hover Edit header to switch open dropdowns.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertIsDisplayed()

        // 4. Disabled Edit -> Undo item does not steal focus from Redo when hovered.
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsFocused()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").performMouseInput {
            enter(center)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsFocused()

        // 5. Pressing Tab closes the open dropdown and releases menu focus.
        val releaseCountBeforeTab = releaseMenuFocusCount
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").performKeyInput {
            pressKey(Key.Tab)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertDoesNotExist()
        assertEquals(releaseCountBeforeTab + 1, releaseMenuFocusCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopTaskbar_chatInputRetainsLabelAndFocusRingAndControlsExposeStatesAndDescriptions() {
        val sentMessages = mutableListOf<String>()
        var camHudActive by mutableStateOf(false)
        val activeDockIds = setOf(DesktopDockButtonId.FLY, DesktopDockButtonId.INV)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val host = testHost()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                dockButtons = defaultDesktopDockButtons(activeIds = activeDockIds),
                                camHudActive = camHudActive,
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onToggleCamHud = { camHudActive = !camHudActive },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Chat input retains persistent accessible label before & after typing, and form attaches focus ring.
        val chatFormNode = composeRule.onNodeWithTag("desktop_taskbar_chat_form")
        val formHasFocusRing = chatFormNode.fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .any { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }
        assertTrue("desktop_taskbar_chat_form must attach LinkpointFocusRingElement", formHasFocusRing)

        val chatInputNode = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        assertEquals(
            listOf("Nearby chat message"),
            chatInputNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val _ = chatInputNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        assertTrue("worldInput.textInputFocused must be true when chat input is focused", host.worldInput.textInputFocused)

        chatInputNode.performTextInput("Hello Ahern")
        composeRule.waitForIdle()
        assertEquals(
            listOf("Nearby chat message"),
            chatInputNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        val _ = chatInputNode.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf("Hello Ahern"), sentMessages)

        // 2. Floater pills expose Role.Button, selection state, localized stateDescription, and >= 48.dp targets.
        val activePill = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active")
        assertEquals(Role.Button, activePill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(true, activePill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("Active window", activePill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        assertTrue(activePill.getUnclippedBoundsInRoot().height >= 48.dp)

        val openPill = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused")
        assertEquals(Role.Button, openPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, openPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("Open", openPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        val minimizedPill = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized")
        assertEquals(Role.Button, minimizedPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(false, minimizedPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected))
        assertEquals("Minimized", minimizedPill.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))

        // 3. CAM HUD exposes full descriptive name, ToggleableState, non-color checkmark when active, and >= 24.dp bounds.
        val camHudNode = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
        assertEquals(
            listOf("Camera HUD controls"),
            camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals(Role.Button, camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals(ToggleableState.Off, camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        assertTrue(camHudNode.getUnclippedBoundsInRoot().width >= 48.dp)
        assertTrue(camHudNode.getUnclippedBoundsInRoot().height >= 48.dp)

        val _ = camHudNode.performClick()
        composeRule.waitForIdle()
        assertEquals(ToggleableState.On, camHudNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertExists()

        // 4. All 8 default dock buttons expose their localized contentDescriptionRes, ToggleableState, and non-color cues.
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        DesktopDockButtonId.DEFAULT_DOCK_IDS.forEach { dockId ->
            val btnNode = composeRule.onNodeWithTag("desktop_dock_btn_${dockId.id}")
            val config = btnNode.fetchSemanticsNode().config
            assertEquals(
                "Dock button ${dockId.id} must expose full contentDescription",
                listOf(appContext.getString(dockId.contentDescriptionRes)),
                config.getOrNull(SemanticsProperties.ContentDescription),
            )
            assertEquals(Role.Button, config.getOrNull(SemanticsProperties.Role))
            val isActive = dockId in activeDockIds
            assertEquals(
                if (isActive) ToggleableState.On else ToggleableState.Off,
                config.getOrNull(SemanticsProperties.ToggleableState),
            )
            if (isActive) {
                val _ = composeRule.onNodeWithTag("desktop_dock_active_${dockId.id}", useUnmergedTree = true).assertExists()
            } else {
                composeRule.onNodeWithTag("desktop_dock_active_${dockId.id}", useUnmergedTree = true).assertDoesNotExist()
            }
            val bounds = btnNode.getUnclippedBoundsInRoot()
            assertTrue("Dock button ${dockId.id} width must be >= 48.dp", bounds.width >= 48.dp)
            assertTrue("Dock button ${dockId.id} height must be >= 48.dp", bounds.height >= 48.dp)
        }
    }

    @Test
    fun win95ClassicShell_exposesExpandableMenuSemanticsAndMinTargetsInDesktopAndClassicModes() {
        var desktopMode by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = desktopMode,
                            desktopChrome = DesktopChromeState(enabled = desktopMode),
                        ),
                    ) {
                        Text("Win95 Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Desktop mode: DesktopMenuButtonsRow headers are >= 48.dp tall and expose expanded/collapsed semantics.
        val desktopWorldHeader = composeRule.onNodeWithTag("desktop_menu_header_world")
        assertEquals(Role.Button, desktopWorldHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals("Collapsed", desktopWorldHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        val desktopHeaderBounds = desktopWorldHeader.getUnclippedBoundsInRoot()
        assertTrue("Win95 desktop menu header height must be >= 48.dp, got ${desktopHeaderBounds.height}", desktopHeaderBounds.height >= 48.dp)
        val _ = desktopWorldHeader.performClick()
        composeRule.waitForIdle()
        assertEquals("Expanded", desktopWorldHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        assertEquals(
            listOf(appContext.getString(DesktopDockButtonId.FLY.contentDescriptionRes)),
            composeRule.onNodeWithTag("desktop_dock_btn_fly")
                .fetchSemanticsNode()
                .config
                .getOrNull(SemanticsProperties.ContentDescription),
        )

        // Classic non-desktop mode: Win95MenuBarStrip headers expose Role.Button and expanded/collapsed stateDescription.
        desktopMode = false
        composeRule.waitForIdle()
        assertFalse(desktopMode)
        val classicFileHeader = composeRule.onNodeWithTag("win95_menu_file")
        assertEquals(Role.Button, classicFileHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
        assertEquals("Collapsed", classicFileHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
        val classicBounds = classicFileHeader.getUnclippedBoundsInRoot()
        assertTrue("Win95 classic menu header must be >= 48.dp tall, got ${classicBounds.height}", classicBounds.height >= 48.dp)
        val _ = classicFileHeader.performClick()
        composeRule.waitForIdle()
        assertEquals("Expanded", classicFileHeader.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription))
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun winampClassicShell_routesDesktopModeThroughWinampChassisWithBeveledMenuAndTaskbar() {
        testHost().networkMonitor.setOnlineStatus(true)
        val toggledFloaters = mutableListOf<String>()
        val sentMessages = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(false)
        var balanceClicks = 0
        var themeClicks = 0

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WINAMP_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = camHudActive,
                                onToggleFloater = { toggledFloaters += it },
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("Winamp Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Winamp desktop mode routes through DesktopWorkspaceShell with sharp-bevel menu bar and taskbar.
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertTrue(
            "Winamp desktop taskbar height must be >= 48.dp, got ${taskbarBounds.height}",
            taskbarBounds.height >= DESKTOP_CHROME_TASKBAR_HEIGHT - 1.dp,
        )
        composeRule.onNodeWithTag("shell_winamp_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_led_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_dock").assertDoesNotExist()

        // Duplicate mobile header action icons are absent in DesktopWorkspaceShell.
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_notifications_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_account_hub_button").assertDoesNotExist()

        // Single L$ balance and Theme Studio controls live in the desktop menu telemetry strip.
        composeRule.onAllNodesWithTag("desktop_status_balance").assertCountEquals(1)
        composeRule.onAllNodesWithTag("desktop_status_theme_trigger").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)

        // Desktop top chrome stays within a single DesktopMenuBar row (48..54dp at 1x font scale).
        val topBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Winamp desktop menu bar must stay within 48..54dp at 1x font scale, got ${topBarBounds.height}",
            topBarBounds.height in 47.dp..54.dp,
        )

        // ThemedDropdownMenu opens from View header with dynamic floater checkmarks.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_view").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("desktop_menu_check_view_floater_inventory", useUnmergedTree = true)
            .assertExists()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        assertEquals(listOf("inventory"), toggledFloaters)

        // Beveled DesktopTaskbar controls remain fully interactive.
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Winamp desktop test")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        assertEquals(listOf("Winamp desktop test"), sentMessages)

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        assertEquals(listOf("inventory", "radar"), clickedPills)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        assertTrue(camHudActive)

        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
        assertEquals(listOf(DesktopDockButtonId.FLY), clickedDockButtons)
    }

    @Test
    fun winampClassicShell_compactHeightDesktopModeHidesTitlebarAndKeepsTaskbar() {
        testHost().networkMonitor.setOnlineStatus(true)
        var balanceClicks = 0
        var themeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 420.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WINAMP_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            isCompactHeight = true,
                            desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("Compact Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_winamp_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_led_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()

        composeRule.onAllNodesWithTag("desktop_status_balance").assertCountEquals(1)
        composeRule.onAllNodesWithTag("desktop_status_theme_trigger").assertCountEquals(1)
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)

        val topBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height Winamp desktop menu bar must stay within 48..54dp at 1x font scale, got ${topBarBounds.height}",
            topBarBounds.height in 47.dp..54.dp,
        )
    }

    @Test
    fun win95ClassicShell_compactHeightDesktopModeRoutesThroughDesktopWorkspaceShell() {
        var balanceClicks = 0
        var themeClicks = 0
        var selectedDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 420.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            isCompactHeight = true,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { themeClicks++ },
                        ),
                    ) {
                        Text("Compact Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_win95_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_titlebar_icon").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_compact_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        assertEquals(1, balanceClicks)
        assertEquals(1, themeClicks)

        val topBarBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Compact-height Win95 desktop menu bar must stay within 48..56dp at 1x font scale, got ${topBarBounds.height}",
            topBarBounds.height in 47.dp..56.dp,
        )
    }

    @Test
    fun winampClassicShell_nonDesktopModeKeepsLedStripBalanceAndThemeAndOverflowOptOutsWork() {
        var useOverflowOptOut by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("winamp_classic"),
                layout = LayoutPacks.WINAMP,
            ) {
                if (!useOverflowOptOut) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WINAMP_CLASSIC,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(enabled = false, clockText = "14:25"),
                                splitMode = SplitCockpitMode.NONE,
                            ),
                        ) {
                            Text("Winamp Non-Desktop Body")
                        }
                    }
                } else {
                    HeaderActionIcons(
                        state = makeDesktopState(
                            isWide = false,
                            desktopChrome = DesktopChromeState(enabled = false),
                            splitMode = SplitCockpitMode.NONE,
                        ).copy(isUltraCompactWidth = true),
                        forceCollapseSecondary = true,
                        showBalance = false,
                        showAppearance = false,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("shell_winamp_led_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_balance_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("topbar_appearance_button").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_desktop_menu_bar").assertDoesNotExist()

        composeRule.runOnIdle { useOverflowOptOut = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_more_actions_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("topbar_balance_menu_item").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
    }

    @Test
    fun winampClassicFloaterWindowFrame_usesResolvedBevelChromeAndInteractiveControls() {
        val winampPalette = Palettes.byKey("winamp_classic")
        val colorScheme = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val activeChrome = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.WINAMP,
            colorScheme = colorScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = requireNotNull(winampPalette.desktopAdaptation),
        )
        assertEquals(SurfaceTreatment.BEVEL, LookResolver.surfaceTreatmentFor(LayoutPacks.WINAMP))
        assertTrue(activeChrome.isBevelFrame)
        assertEquals(RectangleShape, activeChrome.shape)
        assertNull(activeChrome.border)
        assertEquals(0.dp, activeChrome.elevation)
        assertEquals(0.dp, activeChrome.shadow.blurRadius)

        var shaded by mutableStateOf(false)
        var minimisedCount = 0
        var closedCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = winampPalette,
                layout = LayoutPacks.WINAMP,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = { minimisedCount++ },
                        onClose = { closedCount++ },
                    ) {
                        Text("Winamp Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("floater_shade_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(shaded)
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        assertEquals(1, minimisedCount)
        assertEquals(1, closedCount)
    }

    @Test
    fun winampClassicGeneratedTokens_emitSharpZeroRadiusBevelDesktopAdaptation() {
        val winampPalette = Palettes.byKey("winamp_classic")
        val paletteAdaptation = requireNotNull(winampPalette.desktopAdaptation)
        val scheme = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val extra = buildLinkpointExtraColors(winampPalette, LayoutPacks.WINAMP, scheme)
        val resolvedAdaptation = LookResolver.resolve(
            layout = LayoutPacks.WINAMP,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = winampPalette.effects,
            paletteDesktopAdaptation = winampPalette.desktopAdaptation,
        ).desktopAdaptation

        for (adaptation in listOf(paletteAdaptation, resolvedAdaptation)) {
            assertEquals(DesktopCornerStyle.SHARP, adaptation.windowChrome.cornerStyle)
            assertEquals(0.dp, adaptation.windowChrome.panelRadius)
            assertEquals(0.dp, adaptation.windowChrome.controlRadius)
            assertEquals(2.dp, adaptation.windowChrome.borderWidth)
            assertEquals(0.dp, adaptation.windowChrome.shadow.blurRadius)
            assertEquals(0.dp, adaptation.menuBar.dropdownRadius)
            assertEquals(0.dp, adaptation.menuBar.dropdownShadow.blurRadius)
            assertEquals(0.dp, adaptation.taskbar.buttonRadius)
            assertEquals(0.dp, adaptation.taskbar.quickChatBorderRadius)
            assertEquals(0.dp, adaptation.cameraHud.panelRadius)
            assertEquals(0.dp, adaptation.cameraHud.buttonRadius)
            assertEquals(0.dp, adaptation.cameraHud.shadow.blurRadius)
            assertEquals(0.dp, adaptation.sweep.titleCapRadius)
        }
    }

    @Test
    fun artDecoFloaterWindowFrame_usesGeometricSteppedChromeAndInteractiveControls() {
        val decoPalette = Palettes.byKey("deco")
        val colorScheme = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoAdaptation = requireNotNull(decoPalette.desktopAdaptation)

        val expectedActiveShadow = decoAdaptation.windowChrome.shadow
        val expectedInactiveShadow = expectedActiveShadow.copy(
            offsetX = expectedActiveShadow.offsetX * 0.5f,
            offsetY = expectedActiveShadow.offsetY * 0.5f,
            blurRadius = expectedActiveShadow.blurRadius * 0.5f,
            color = expectedActiveShadow.color.copy(alpha = (expectedActiveShadow.color.alpha * 0.65f).coerceIn(0f, 1f)),
        )
        for (isShaded in listOf(true, false)) {
            val activeChrome = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.RULE_RAIL,
                colorScheme = colorScheme,
                isActive = true,
                isShaded = isShaded,
                desktopAdaptation = decoAdaptation,
            )
            val inactiveChrome = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.RULE_RAIL,
                colorScheme = colorScheme,
                isActive = false,
                isShaded = isShaded,
                desktopAdaptation = decoAdaptation,
            )
            for ((isActive, chrome) in listOf(true to activeChrome, false to inactiveChrome)) {
                assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
                assertTrue("deco + RULE_RAIL must enable isGeometricStepped", chrome.isGeometricStepped)
                assertEquals(RectangleShape, chrome.shape)
                assertEquals(26.dp, chrome.titleBarHeight)
                assertEquals(1.dp, chrome.borderWidth)
                assertNotNull(chrome.border)
                assertEquals(RectangleShape, chrome.actionButtonShape)
                assertEquals(
                    if (isActive) expectedActiveShadow else expectedInactiveShadow,
                    chrome.shadow,
                )
                assertTrue(
                    "deco + RULE_RAIL floater (active=$isActive, shaded=$isShaded) must preserve non-zero elevation",
                    chrome.elevation > 0.dp,
                )
            }
            assertTrue(
                "deco + RULE_RAIL active floater elevation (${activeChrome.elevation}) must exceed inactive (${inactiveChrome.elevation})",
                activeChrome.elevation > inactiveChrome.elevation,
            )
        }

        var focused by mutableStateOf(true)
        var shaded by mutableStateOf(false)
        var minimisedCount = 0
        var closedCount = 0
        var capturedView: View? = null
        var capturedDensity: Density? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
            ) {
                capturedView = LocalView.current
                capturedDensity = LocalDensity.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = focused,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = { focused = true },
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = { minimisedCount++ },
                        onClose = { closedCount++ },
                    ) {
                        Text("Art Deco Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val density = requireNotNull(capturedDensity)

        val _ = composeRule.onNodeWithTag("desktop_floater_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        val focusedExpandedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = false,
        )
        assertArtDecoSteppedFrameVisible(
            samples = focusedExpandedSamples,
            stateLabel = "focused expanded",
        )

        // Switching to unfocused preserves the Art Deco frame and divider while muting metallic trim.
        focused = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        val unfocusedExpandedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = false,
        )
        assertArtDecoSteppedFrameVisible(
            samples = unfocusedExpandedSamples,
            stateLabel = "unfocused expanded",
        )
        assertTrue(
            "Focused Art Deco corner brackets must differ visually from unfocused state",
            focusedExpandedSamples.cornerPixels != unfocusedExpandedSamples.cornerPixels,
        )

        // Shaded unfocused Art Deco floater hides the divider while keeping the stepped outer frame.
        shaded = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()

        val unfocusedShadedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = true,
        )
        assertArtDecoSteppedFrameVisible(
            samples = unfocusedShadedSamples,
            stateLabel = "unfocused shaded",
        )

        // Restore focused + unshaded state to exercise caption controls.
        focused = true
        shaded = false
        composeRule.waitForIdle()

        // Caption buttons retain >= 48.dp width and full 26.dp titlebar height under stepped framing.
        for (buttonTag in listOf("floater_shade_chat", "floater_minimise_chat", "floater_close_chat")) {
            val _ = composeRule.onNodeWithTag(buttonTag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(26.dp)
        }

        val _ = composeRule.onNodeWithTag("floater_shade_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(shaded)
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_art_deco_divider_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_chat").assertIsDisplayed()

        val focusedShadedSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_chat",
            density = density,
            shaded = true,
        )
        assertArtDecoSteppedFrameVisible(
            samples = focusedShadedSamples,
            stateLabel = "focused shaded",
        )
        assertTrue(
            "Focused shaded Art Deco corner brackets must differ visually from unfocused shaded state",
            focusedShadedSamples.cornerPixels != unfocusedShadedSamples.cornerPixels,
        )

        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        assertEquals(1, minimisedCount)
        assertEquals(1, closedCount)
    }

    @Test
    fun cyberpunkFloaterWindowFrame_rendersCornerTicksAndCoercedChamferChrome() {
        val palette = Palettes.byKey("ink")
        var shaded by mutableStateOf(false)
        var focused by mutableStateOf(true)
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.CYBERPUNK,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = focused,
                    isShaded = shaded,
                )
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    FloaterWindowFrame(
                        panelId = "cyber_chat",
                        title = "Nearby Chat",
                        rect = LpRect(24, 24, 360, 260),
                        viewport = LpViewport(1024, 768),
                        stackIndex = 1,
                        isFocused = focused,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Cyberpunk Floater Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expandedActive = requireNotNull(capturedChrome)
        assertEquals(CutCornerShape(6.dp), expandedActive.shape)
        assertEquals(CutCornerShape(4.dp), expandedActive.actionButtonShape)
        assertEquals(1.25.dp, expandedActive.borderWidth)
        assertTrue(expandedActive.isCyberpunkCornerTicksFrame)
        assertFalse(expandedActive.isStargateTacticalFrame)
        val _ = composeRule.onNodeWithTag("desktop_floater_cyber_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_art_deco_frame_cyber_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_body_cyber_chat").assertIsDisplayed()

        // Shaded state coerces to 4.dp chamfer while keeping corner ticks frame
        val _ = composeRule.onNodeWithTag("floater_shade_cyber_chat").performClick()
        composeRule.waitForIdle()
        val shadedActive = requireNotNull(capturedChrome)
        assertTrue(shaded)
        assertEquals(CutCornerShape(4.dp), shadedActive.shape)
        assertEquals(CutCornerShape(4.dp), shadedActive.actionButtonShape)
        assertEquals(1.25.dp, shadedActive.borderWidth)
        assertTrue(shadedActive.isCyberpunkCornerTicksFrame)
        composeRule.onNodeWithTag("floater_body_cyber_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_chat").assertIsDisplayed()

        // Unfocused state keeps corner ticks frame rendered
        composeRule.runOnIdle { focused = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_chat").assertIsDisplayed()
    }

    @Test
    fun artDecoFloaterChrome_preservesBevelTitlebarSweepPrecedenceAndAccessibilityDegradation() {
        val decoPalette = Palettes.byKey("deco")
        val decoAdaptation = requireNotNull(decoPalette.desktopAdaptation)

        for (pack in listOf(LayoutPacks.WINAMP, LayoutPacks.WIN95, LayoutPacks.LCARS)) {
            val scheme = buildLinkpointColorScheme(decoPalette, pack)
            val chrome = LookResolver.resolveFloaterChrome(
                layout = pack,
                colorScheme = scheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = decoAdaptation,
            )
            assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
            assertFalse(
                "${pack.key} must retain its own bevel/titlebar/sweep chrome over geometric stepped",
                chrome.isGeometricStepped,
            )
        }

        val metallic = requireNotNull(decoPalette.effects?.metallic)
        val reducedStyle = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = Color(0xFFD4AF37),
            reducedMotion = true,
            highContrast = false,
        )
        assertFalse("Reduced motion must degrade metallic gradient to solid gold", reducedStyle.useGradient)
        assertEquals(listOf(Color(0xFFD4AF37)), reducedStyle.gradientStops)

        val highContrastStyle = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = Color(0xFFD4AF37),
            reducedMotion = false,
            highContrast = true,
        )
        assertFalse("High contrast must degrade metallic gradient to solid gold", highContrastStyle.useGradient)
        assertEquals(listOf(Color(0xFFD4AF37)), highContrastStyle.gradientStops)

        var decorativeMotionAllowed by mutableStateOf(true)
        var capturedView: View? = null
        var capturedDensity: Density? = null
        var capturedWindowSurface: Color? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides !decorativeMotionAllowed,
            ) {
                LinkpointTheme(
                    palette = decoPalette,
                    layout = LayoutPacks.RULE_RAIL,
                    decorativeMotionAllowed = decorativeMotionAllowed,
                ) {
                    capturedView = LocalView.current
                    capturedDensity = LocalDensity.current
                    capturedWindowSurface = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = true,
                        isShaded = false,
                    ).windowSurface
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        FloaterWindowFrame(
                            panelId = "reduced_chat",
                            title = "Nearby Chat",
                            rect = LpRect(24, 24, 360, 260),
                            viewport = LpViewport(1024, 768),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text("Reduced Motion Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val density = requireNotNull(capturedDensity)
        val windowSurface = requireNotNull(capturedWindowSurface)

        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_reduced_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_reduced_chat").assertIsDisplayed()

        val normalMotionSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_reduced_chat",
            density = density,
            shaded = false,
        )
        assertArtDecoSteppedFrameVisible(
            samples = normalMotionSamples,
            stateLabel = "normal motion",
        )
        assertNotEquals(
            "Normal motion diagonal linear gradient must render distinct colors across top-left and bottom-right corners",
            normalMotionSamples.topLeftCorner,
            normalMotionSamples.bottomRightCorner,
        )
        assertNotEquals(
            "Normal motion diagonal linear gradient must render distinct colors across top-right and bottom-left corners",
            normalMotionSamples.topRightCorner,
            normalMotionSamples.bottomLeftCorner,
        )

        composeRule.runOnIdle {
            decorativeMotionAllowed = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_reduced_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_art_deco_divider_reduced_chat").assertIsDisplayed()

        val reducedMotionSamples = captureArtDecoFramePixelSamples(
            rootView = rootView,
            tag = "floater_art_deco_frame_reduced_chat",
            density = density,
            shaded = false,
        )
        assertArtDecoSteppedFrameVisible(
            samples = reducedMotionSamples,
            stateLabel = "reduced motion",
        )
        val expectedReducedGoldArgb = resolveArtDecoMetallicStyle(
            metallic = metallic,
            fallbackAccent = Color(0xFFD4AF37),
            reducedMotion = true,
            highContrast = false,
            isFocused = true,
            surfaceBackground = windowSurface,
        ).solidColor.toArgb()
        assertEquals(
            "Reduced motion must render uniform solid gold across all four corner brackets",
            setOf(expectedReducedGoldArgb),
            reducedMotionSamples.cornerPixels.toSet(),
        )
        assertNotEquals(
            "Reduced motion solid gold brackets must remain distinct from the surface background",
            reducedMotionSamples.interiorFill,
            expectedReducedGoldArgb,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopShellBreakpoint_gatesDesktopWorkspaceShellTo1440dpFlatAndPreservesWideRailBelow1440dp() {
        var viewportWidth by mutableStateOf(720.dp)
        var viewportHeight by mutableStateOf(900.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                BoxWithConstraints(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    val windowClass = classifyLinkpointWindowClass(
                        widthDp = maxWidth.value,
                        heightDp = maxHeight.value,
                        posture = WindowPostureState.FLAT,
                        desktopFloatersEnabled = true,
                    )
                    val splitMode = resolveSplitCockpitMode(
                        windowClass = windowClass,
                        desktopFloatersEnabled = true,
                    )
                    val desktopEnabled = splitMode == SplitCockpitMode.DESKTOP_FLOATERS
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            isWide = windowClass.useWideRail,
                            isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT,
                            desktopChrome = DesktopChromeState(enabled = desktopEnabled, clockText = "14:25"),
                            splitMode = splitMode,
                        ),
                    ) {
                        Text("World Viewport")
                    }
                }
            }
        }

        // Below 1440dp (720dp, 900dp, 1024dp), DesktopWorkspaceShell must NOT mount even when desktopFloatersEnabled is true.
        for (width in listOf(720.dp, 900.dp, 1024.dp)) {
            composeRule.runOnIdle {
                viewportWidth = width
                viewportHeight = 768.dp
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar").assertDoesNotExist()
        }

        // Compact height (< 480dp) at 1440dp must NOT enter DESKTOP_FLOATERS either.
        composeRule.runOnIdle {
            viewportWidth = 1440.dp
            viewportHeight = 420.dp
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar").assertDoesNotExist()

        // In the 480-559dp compact-height desktop band (1440x520dp), DesktopWorkspaceShell mounts
        // and keeps both DesktopMenuBar and DesktopTaskbar visible.
        composeRule.runOnIdle {
            viewportWidth = 1440.dp
            viewportHeight = 520.dp
        }
        composeRule.waitForIdle()
        val compactMenuBarBounds = composeRule.onNodeWithTag("desktop_menu_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val compactTaskbarBounds = composeRule.onNodeWithTag("desktop_taskbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(1440f, compactMenuBarBounds.width.value, 1f)
        assertEquals(1440f, compactTaskbarBounds.width.value, 1f)

        // At 1440dp flat with height >= 480dp, DesktopWorkspaceShell mounts.
        composeRule.runOnIdle {
            viewportWidth = 1440.dp
            viewportHeight = 900.dp
        }
        composeRule.waitForIdle()
        val fullMenuBarBounds = composeRule.onNodeWithTag("desktop_menu_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val fullTaskbarBounds = composeRule.onNodeWithTag("desktop_taskbar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(1440f, fullMenuBarBounds.width.value, 1f)
        assertEquals(1440f, fullTaskbarBounds.width.value, 1f)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun compactHeightDesktopWindowBand_keepsDesktopBarsAndSuppressesRailsAcrossAllDesktopShells() {
        var activeShell by mutableStateOf(NavChrome.BOTTOM_DOCK)

        composeRule.setContent {
            val (palette, layout) = when (activeShell) {
                NavChrome.WINAMP_CLASSIC -> Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP
                NavChrome.WIN95_CLASSIC -> Palettes.byKey("win95_classic") to LayoutPacks.WIN95
                else -> Palettes.ALL.first() to LayoutPacks.DEFAULT
            }
            LinkpointTheme(palette = palette, layout = layout) {
                BoxWithConstraints(Modifier.size(width = 1440.dp, height = 520.dp)) {
                    val windowClass = classifyLinkpointWindowClass(
                        widthDp = maxWidth.value,
                        heightDp = maxHeight.value,
                        posture = WindowPostureState.FLAT,
                        desktopFloatersEnabled = true,
                    )
                    val splitMode = resolveSplitCockpitMode(
                        windowClass = windowClass,
                        desktopFloatersEnabled = true,
                    )
                    assertEquals(SplitCockpitMode.DESKTOP_FLOATERS, splitMode)
                    LinkpointNavChromeShell(
                        navChrome = activeShell,
                        state = makeDesktopState(
                            isWide = windowClass.useWideRail,
                            isCompactHeight = maxHeight < SHELL_COMPACT_HEIGHT_BREAKPOINT,
                            desktopChrome = DesktopChromeState(
                                enabled = splitMode == SplitCockpitMode.DESKTOP_FLOATERS,
                                clockText = "14:25",
                            ),
                            splitMode = splitMode,
                        ),
                    ) {
                        Text("Compact Desktop 1440x520")
                    }
                }
            }
        }

        // 1. DesktopWorkspaceShell (BOTTOM_DOCK)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()

        // 2. WINAMP_CLASSIC routed through DesktopWorkspaceShell
        composeRule.runOnIdle { activeShell = NavChrome.WINAMP_CLASSIC }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_winamp_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_titlebar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_winamp_led_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()

        // 3. WIN95_CLASSIC routed through DesktopWorkspaceShell
        composeRule.runOnIdle { activeShell = NavChrome.WIN95_CLASSIC }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shell_win95_compact_rail").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_titlebar_icon").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopTaskbar_reservesVisibleFloaterPillsWidthAcross720dpTo1440dpAt1x15x2xFontScales() {
        val openIds = setOf("chat", "inventory", "friends", "radar", "map", "search")
        val floaters = defaultDesktopFloaters().map { floater ->
            when {
                floater.id == "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                floater.id == "radar" || floater.id == "map" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                floater.id in openIds -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        var viewportWidth by mutableStateOf(720.dp)
        var fontScale by mutableFloatStateOf(1.0f)
        var activeLayout by mutableStateOf(LayoutPacks.DEFAULT)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activeLayout,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = 768.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                ),
                            ),
                        )
                    }
                }
            }
        }

        for (pack in listOf(LayoutPacks.DEFAULT, LayoutPacks.WIN95, LayoutPacks.FRUTIGER_AERO)) {
            for (width in listOf(720.dp, 900.dp, 1024.dp, 1440.dp)) {
                for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                    composeRule.runOnIdle {
                        activeLayout = pack
                        viewportWidth = width
                        fontScale = scale
                    }
                    composeRule.waitForIdle()

                    val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
                    val pillsBounds = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").getUnclippedBoundsInRoot()
                    val chatBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
                    val camBounds = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
                    val dockBtnBounds = composeRule.onNodeWithTag("desktop_dock_btn_fly").getUnclippedBoundsInRoot()

                    assertEquals(
                        "Taskbar width must match viewport width $width for ${pack.key} at ${scale}x",
                        width.value,
                        taskbarBounds.width.value,
                        1f,
                    )
                    assertTrue(
                        "Floater pills strip must never starve for ${pack.key} at $width / ${scale}x (was ${pillsBounds.width})",
                        pillsBounds.width >= 100.dp,
                    )
                    assertTrue(
                        "Taskbar height must be >= 48dp for ${pack.key} at $width / ${scale}x (was ${taskbarBounds.height})",
                        taskbarBounds.height >= DESKTOP_CHROME_TASKBAR_HEIGHT - 1.dp,
                    )
                    assertTrue(
                        "Chat form height must be >= 48dp for ${pack.key} at $width / ${scale}x (was ${chatBounds.height})",
                        chatBounds.height >= DESKTOP_CHAT_INPUT_HEIGHT - 1.dp,
                    )
                    assertTrue(
                        "CAM HUD button must fit within taskbar height for ${pack.key} at $width / ${scale}x",
                        camBounds.height <= taskbarBounds.height + 1.dp,
                    )
                    assertTrue(
                        "Dock button must fit within taskbar height for ${pack.key} at $width / ${scale}x",
                        dockBtnBounds.height <= taskbarBounds.height + 1.dp,
                    )
                    if (scale == 1.0f) {
                        val maxCompactHeight = if (pack == LayoutPacks.WIN95) 56.dp else 54.dp
                        assertTrue(
                            "Taskbar height at 1.0x must stay compact (48..$maxCompactHeight) for ${pack.key}, got ${taskbarBounds.height}",
                            taskbarBounds.height in 47.dp..maxCompactHeight,
                        )
                        assertEquals(48f, chatBounds.height.value, 1f)
                    } else if (scale >= 2.0f) {
                        assertTrue(
                            "Chat form must remain >= 48dp without clipping at 2.0x font scale for ${pack.key} (was ${chatBounds.height})",
                            chatBounds.height >= DESKTOP_CHAT_INPUT_HEIGHT - 1.dp,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun desktopTaskbarFloaterPills_showOverflowChevronsAndRespectRtlAndFlatWireframeChrome() {
        val openIds = setOf("chat", "inventory", "friends", "radar", "map", "search")
        val floaters = defaultDesktopFloaters().map { floater ->
            when {
                floater.id == "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                floater.id == "radar" || floater.id == "map" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                floater.id in openIds -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        var activePack by mutableStateOf(LayoutPacks.FRUTIGER_AERO)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    Box(Modifier.size(width = 720.dp, height = 160.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Frutiger Aero LTR: end overflow cue is displayed before scrolling, start cue is absent,
        // and the pills strip uses the offscreen edge fade mask without Brutalist flat edge dividers.
        val _ = composeRule.onNodeWithTag("desktop_taskbar_floater_pills_overflow_end").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_floater_pills_overflow_start").assertDoesNotExist()
        val aeroPillsRow = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").fetchSemanticsNode()
        val aeroPillsModifiers = aeroPillsRow.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Frutiger Aero floater pills strip must apply offscreen fade mask (BlockGraphicsLayer + DrawWithContent)",
            aeroPillsModifiers.any { it.javaClass.name.contains("BlockGraphicsLayer") } &&
                aeroPillsModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val aeroContainerModifiers = aeroPillsRow.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Frutiger Aero floater pills container must not attach Brutalist flat edge divider DrawWithContent modifier",
            aeroContainerModifiers.none { it.javaClass.name.contains("DrawWithContent") },
        )

        // Scroll forward to the last open floater pill -> start overflow cue appears.
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_search_unfocused").performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_floater_pills_overflow_start").assertIsDisplayed()

        // Brutalist RTL: skips offscreen fade mask, attaches 1dp vertical edge divider on parent Box,
        // and positions the end overflow chevron on the left half of the pills strip.
        composeRule.runOnIdle {
            activePack = LayoutPacks.BRUTALIST
            layoutDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performScrollTo()
        composeRule.waitForIdle()

        val endBoundsRtl = composeRule.onNodeWithTag("desktop_taskbar_floater_pills_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val brutalistPillsRow = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").fetchSemanticsNode()
        val brutalistPillsBounds = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").getUnclippedBoundsInRoot()
        val brutalistPillsModifiers = brutalistPillsRow.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist floater pills strip must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent)",
            brutalistPillsModifiers.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val brutalistContainerModifiers = brutalistPillsRow.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Brutalist floater pills container must attach 1dp vertical edge divider DrawWithContent modifier",
            brutalistContainerModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val endMidXRtl = (endBoundsRtl.left + endBoundsRtl.right) / 2
        val pillsMidXRtl = (brutalistPillsBounds.left + brutalistPillsBounds.right) / 2
        assertTrue(
            "In RTL, floater pills end overflow chevron ($endMidXRtl) must sit on the left half of the strip (mid=$pillsMidXRtl)",
            endMidXRtl < pillsMidXRtl,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopMenuBars_expandFluidlyAt15xAnd20xFontScalesAcrossDefaultWinampAndWin95() {
        var fontScale by mutableFloatStateOf(1.0f)
        var activeChrome by mutableStateOf(NavChrome.BOTTOM_DOCK)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                val (palette, layout) = when (activeChrome) {
                    NavChrome.WINAMP_CLASSIC -> Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP
                    NavChrome.WIN95_CLASSIC -> Palettes.byKey("retro_os") to LayoutPacks.WIN95
                    else -> Palettes.ALL.first() to LayoutPacks.DEFAULT
                }
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeChrome,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                            ),
                        ) {
                            Text("Menu Bar Scale Body")
                        }
                    }
                }
            }
        }

        for (chrome in listOf(NavChrome.BOTTOM_DOCK, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC)) {
            for (scale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    activeChrome = chrome
                    fontScale = scale
                }
                composeRule.waitForIdle()

                val barTag = "desktop_menu_bar"
                val minFloor = DESKTOP_MENU_BAR_HEIGHT
                val barBounds = composeRule.onNodeWithTag(barTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "$chrome menu bar height must be >= $minFloor at ${scale}x (was ${barBounds.height})",
                    barBounds.height >= minFloor - 1.dp,
                )
                if (scale == 1.0f) {
                    val maxCompactHeight = if (chrome == NavChrome.WIN95_CLASSIC) 56.dp else 54.dp
                    assertTrue(
                        "$chrome menu bar height at 1.0x must stay compact (48..$maxCompactHeight), got ${barBounds.height}",
                        barBounds.height in 47.dp..maxCompactHeight,
                    )
                } else if (scale >= 2.0f) {
                    assertTrue(
                        "$chrome menu bar must remain >= $minFloor at 2.0x font scale (was ${barBounds.height})",
                        barBounds.height >= minFloor - 1.dp,
                    )
                }
                DesktopMenuId.entries.forEach { menu ->
                    val _ = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").assertIsDisplayed()
                }
            }
        }
    }

    @Test
    fun desktopMinimisedTray_scrollsHorizontallyWhenSixFloatersAreMinimised() {
        val host = testHost()
        val minimisedIds = listOf("chat", "inventory", "friends", "radar", "map", "search")
        minimisedIds.forEachIndexed { index, panelId ->
            host.floatLayoutPanel(panelId, LpRect(40 + index * 20, 40, 320, 240))
            host.minimiseLayoutPanel(panelId)
        }
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2.0f)) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Box(Modifier.size(width = 720.dp, height = 768.dp)) {
                            DesktopFloatersHost(
                                host = host,
                                mountWorldViewport = false,
                                toggleZen = {},
                                worldViewport = { _, _, _, _ -> },
                                panelContentOverride = { panelId ->
                                    Text(text = panelId, modifier = Modifier.testTag("fake_panel_$panelId"))
                                },
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val tray = composeRule.onNodeWithTag("desktop_minimised_tray")
            val _ = tray.assertIsDisplayed()
            assertTrue(
                "desktop_minimised_tray must expose horizontal scroll semantics",
                hasScrollAction().matches(tray.fetchSemanticsNode()),
            )
            for (panelId in minimisedIds) {
                val chipTag = "desktop_restore_$panelId"
                val _ = tray.performScrollToNode(hasTestTag(chipTag))
                composeRule.waitForIdle()
                val chipBounds = composeRule.onNodeWithTag(chipTag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Minimised restore chip $panelId must keep >= 48dp touch height (was ${chipBounds.height})",
                    chipBounds.height >= 47.5.dp,
                )
            }
        } finally {
            minimisedIds.forEach { host.closeLayoutPanel(it) }
        }
    }

    @Test
    fun desktopMinimisedTray_consumesVerticalScrollAndInterChipClicksWhileRestoringChips() {
        val host = testHost()
        val minimisedIds = listOf("chat", "inventory")
        minimisedIds.forEachIndexed { index, panelId ->
            host.floatLayoutPanel(panelId, LpRect(40 + index * 20, 40, 320, 240))
            host.minimiseLayoutPanel(panelId)
        }
        var leakedScrolls = 0
        var leakedPresses = 0
        try {
            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        Modifier
                            .size(width = 720.dp, height = 768.dp)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.changes.any { !it.isConsumed }) {
                                            if (event.type == PointerEventType.Scroll) {
                                                leakedScrolls++
                                            } else if (event.type == PointerEventType.Press) {
                                                leakedPresses++
                                            }
                                        }
                                    }
                                }
                            },
                    ) {
                        DesktopFloatersHost(
                            host = host,
                            mountWorldViewport = false,
                            toggleZen = {},
                            worldViewport = { _, _, _, _ -> },
                            panelContentOverride = { panelId ->
                                Text(text = panelId, modifier = Modifier.testTag("fake_panel_$panelId"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val tray = composeRule.onNodeWithTag("desktop_minimised_tray")
            val _ = tray.assertIsDisplayed()

            // Vertical mouse-wheel scroll over the minimized tray must not leak to the 3D viewport.
            val _ = tray.performMouseInput {
                moveTo(center)
                scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
            }
            composeRule.waitForIdle()
            assertEquals(
                "Vertical scroll over desktop_minimised_tray must be consumed without leaking",
                0,
                leakedScrolls,
            )

            // Clicking in the inter-chip gap between chat and inventory must not leak to the 3D viewport.
            val chatBounds = composeRule.onNodeWithTag("desktop_restore_chat").fetchSemanticsNode().boundsInRoot
            val inventoryBounds = composeRule.onNodeWithTag("desktop_restore_inventory").fetchSemanticsNode().boundsInRoot
            val trayBounds = tray.fetchSemanticsNode().boundsInRoot
            val gapX = ((chatBounds.right + inventoryBounds.left) * 0.5f) - trayBounds.left
            val gapY = ((chatBounds.top + chatBounds.bottom) * 0.5f) - trayBounds.top
            val _ = tray.performMouseInput {
                click(Offset(gapX, gapY))
            }
            composeRule.waitForIdle()
            assertEquals(
                "Clicking in the gap between minimized tray chips must be consumed without leaking",
                0,
                leakedPresses,
            )

            // Clicking a minimized chip still restores that floater.
            val _ = composeRule.onNodeWithTag("desktop_restore_chat").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("fake_panel_chat").assertIsDisplayed()
        } finally {
            minimisedIds.forEach { host.closeLayoutPanel(it) }
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun floaterWindowFrame_expandsActiveAndShadedTitlebarsAtHighFontScalesWith48dpCaptionButtons() {
        var fontScale by mutableFloatStateOf(1.0f)
        var shaded by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.byKey("retro_os"),
                    layout = LayoutPacks.WIN95,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Nearby Chat",
                            rect = LpRect(24, 24, 380, 280),
                            viewport = LpViewport(1440, 900),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = shaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = { shaded = !shaded },
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text("Floater Body")
                        }
                    }
                }
            }
        }

        // At 1.0x, 1.5x, and 2.0x font scales, both active and shaded titlebars expand to >= 48dp for 48dp caption targets.
        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            for (isShaded in listOf(false, true)) {
                composeRule.runOnIdle {
                    fontScale = scale
                    shaded = isShaded
                }
                composeRule.waitForIdle()

                val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_chat").getUnclippedBoundsInRoot()
                assertTrue(
                    "Titlebar must expand to >= 48dp at ${scale}x (shaded=$isShaded, was ${titlebarBounds.height})",
                    titlebarBounds.height >= 47.5.dp,
                )
                if (isShaded) {
                    val floaterBounds = composeRule.onNodeWithTag("desktop_floater_chat").getUnclippedBoundsInRoot()
                    assertTrue(
                        "Shaded floater must expand to >= 48dp at ${scale}x (was ${floaterBounds.height})",
                        floaterBounds.height >= 47.5.dp,
                    )
                }
                for (action in listOf("shade", "minimise", "close")) {
                    val btnBounds = composeRule.onNodeWithTag("floater_${action}_chat").getUnclippedBoundsInRoot()
                    assertTrue(
                        "Caption button $action width must be >= 48dp at ${scale}x (was ${btnBounds.width})",
                        btnBounds.width >= 47.5.dp,
                    )
                    assertTrue(
                        "Caption button $action height must be >= 48dp at ${scale}x (was ${btnBounds.height})",
                        btnBounds.height >= 47.5.dp,
                    )
                }
            }
        }
    }

    @Test
    fun desktopCameraHud_expandsWidthAtHighFontScalesSoOrbAndLookNeverClip() {
        var fontScale by mutableFloatStateOf(1.0f)
        var camMode by mutableStateOf(CameraMode.ORBIT)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.fillMaxSize()) {
                        DesktopCameraHud(
                            camMode = camMode,
                            onAction = {},
                            onClose = {},
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            for (mode in listOf(CameraMode.ORBIT, CameraMode.MOUSELOOK)) {
                composeRule.runOnIdle {
                    fontScale = scale
                    camMode = mode
                }
                composeRule.waitForIdle()

                val expectedLabel = if (mode == CameraMode.MOUSELOOK) "LOOK" else "ORB"
                val hudBounds = composeRule.onNodeWithTag("desktop_camera_hud").getUnclippedBoundsInRoot()
                val toggleNode = composeRule.onNodeWithTag("desktop_camera_hud_mode_toggle")
                val _ = toggleNode.assertIsDisplayed().assertTextEquals(expectedLabel)
                val toggleBounds = toggleNode.getUnclippedBoundsInRoot()

                val expectedBaseWidth = resolveDesktopCameraHudMinWidth(
                    LookResolver.listSpacingFor(LayoutPacks.DEFAULT),
                )
                assertTrue(
                    "Camera HUD width must be >= $expectedBaseWidth at ${scale}x/$expectedLabel (was ${hudBounds.width})",
                    hudBounds.width >= expectedBaseWidth - 1.dp,
                )
                assertTrue(
                    "Mode toggle must preserve >= 48dp touch height at ${scale}x/$expectedLabel (was ${toggleBounds.height})",
                    toggleBounds.height >= 47.5.dp,
                )
                if (scale == 1.0f) {
                    assertEquals(expectedBaseWidth.value, hudBounds.width.value, 1f)
                } else if (scale >= 2.0f && mode == CameraMode.MOUSELOOK) {
                    assertTrue(
                        "Camera HUD must expand wider than $expectedBaseWidth for 2.0x LOOK toggle (was ${hudBounds.width})",
                        hudBounds.width > expectedBaseWidth,
                    )
                }
            }
        }
    }

    @Test
    fun terminalPackDesktopChrome_usesJetBrainsMonoAnd12SpMetadataFloor() {
        val inventoryShortcut = requireNotNull(DesktopShortcutCatalog.floaterShortcutLabel("inventory"))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.TERMINAL,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopWorkspaceShell(
                        state = makeDesktopState(),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Telemetry strip labels use Terminal's JETBRAINS_MONO and stay >= 12.sp
        for (tag in listOf("desktop_status_balance", "desktop_status_fps", "desktop_status_clock")) {
            val style = readTextStyle(composeRule.onNodeWithTag(tag), tag)
            assertEquals("$tag fontFamily", PackFontRegistry.JETBRAINS_MONO, style.fontFamily)
            assertTrue("$tag fontSize must be >= 12.sp, got ${style.fontSize}", style.fontSize.value >= 12f)
        }

        // Dock buttons use Terminal's JETBRAINS_MONO and clamp 10.sp up to 12.sp
        val dockBtnTag = "desktop_dock_btn_${DesktopDockButtonId.entries.first().id}"
        val dockStyle = readTextStyle(composeRule.onNodeWithTag(dockBtnTag), dockBtnTag)
        assertEquals("dock button fontFamily", PackFontRegistry.JETBRAINS_MONO, dockStyle.fontFamily)
        assertTrue("dock button fontSize must be >= 12.sp, got ${dockStyle.fontSize}", dockStyle.fontSize.value >= 12f)

        // Menu bar trigger labels clamp 11.sp up to Terminal's 12.sp metadata floor
        for (menu in DesktopMenuId.entries) {
            val headerTag = "desktop_menu_header_${menu.testTagKey}"
            val headerStyle = readTextStyle(composeRule.onNodeWithTag(headerTag), headerTag)
            assertTrue(
                "$headerTag fontSize must be >= 12.sp, got ${headerStyle.fontSize}",
                headerStyle.fontSize.value >= 12f,
            )
        }

        // Open View menu and verify shortcut label uses JETBRAINS_MONO and clamps 10.sp up to 12.sp
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val shortcutStyle = readTextStyle(
            composeRule.onNodeWithText(inventoryShortcut, useUnmergedTree = true),
            "shortcut $inventoryShortcut",
        )
        assertEquals("shortcut fontFamily", PackFontRegistry.JETBRAINS_MONO, shortcutStyle.fontFamily)
        assertTrue(
            "shortcut fontSize must be >= 12.sp, got ${shortcutStyle.fontSize}",
            shortcutStyle.fontSize.value >= 12f,
        )
    }

    @Test
    fun defaultPackDesktopChrome_keeps10SpShortcutAndDockLabelsWithDefaultMonoFont() {
        val inventoryShortcut = requireNotNull(DesktopShortcutCatalog.floaterShortcutLabel("inventory"))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopWorkspaceShell(
                        state = makeDesktopState(),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val dockBtnTag = "desktop_dock_btn_${DesktopDockButtonId.entries.first().id}"
        val dockStyle = readTextStyle(composeRule.onNodeWithTag(dockBtnTag), dockBtnTag)
        assertEquals("default dock fontFamily", LayoutPacks.DEFAULT.monoFontFamily, dockStyle.fontFamily)
        assertEquals("default dock fontSize", 10f, dockStyle.fontSize.value, 1e-3f)

        // Menu bar trigger labels keep their configured 11.sp token size on Default pack
        for (menu in DesktopMenuId.entries) {
            val headerTag = "desktop_menu_header_${menu.testTagKey}"
            val headerStyle = readTextStyle(composeRule.onNodeWithTag(headerTag), headerTag)
            assertEquals("$headerTag fontSize", 11f, headerStyle.fontSize.value, 1e-3f)
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val shortcutStyle = readTextStyle(
            composeRule.onNodeWithText(inventoryShortcut, useUnmergedTree = true),
            "default shortcut $inventoryShortcut",
        )
        assertEquals("default shortcut fontFamily", LayoutPacks.DEFAULT.monoFontFamily, shortcutStyle.fontFamily)
        assertEquals("default shortcut fontSize", 10f, shortcutStyle.fontSize.value, 1e-3f)
    }

    @Test
    fun desktopMenuBarTrigger_defaultLabelStyleClampsToTerminal12SpMetadataFloor() {
        var useTerminal by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = if (useTerminal) LayoutPacks.TERMINAL else LayoutPacks.DEFAULT,
            ) {
                DesktopMenuBarTrigger(
                    label = "File",
                    expanded = false,
                    onClick = {},
                    modifier = Modifier.testTag("desktop_menu_trigger_default_style"),
                )
            }
        }
        composeRule.waitForIdle()

        val terminalStyle = readTextStyle(
            composeRule.onNodeWithTag("desktop_menu_trigger_default_style"),
            "Terminal default DesktopMenuBarTrigger",
        )
        assertTrue(
            "Terminal default DesktopMenuBarTrigger fontSize must be >= 12.sp, got ${terminalStyle.fontSize}",
            terminalStyle.fontSize.value >= 12f,
        )

        composeRule.runOnIdle { useTerminal = false }
        composeRule.waitForIdle()

        val defaultStyle = readTextStyle(
            composeRule.onNodeWithTag("desktop_menu_trigger_default_style"),
            "Default pack default DesktopMenuBarTrigger",
        )
        assertEquals(
            "Default pack default DesktopMenuBarTrigger fontSize",
            11f,
            defaultStyle.fontSize.value,
            1e-3f,
        )
    }

    @Test
    fun desktopChrome_expandsCleanlyAt150And200PercentFontScaleWhileKeepingCompact1xHeights() {
        var fontScale by mutableFloatStateOf(1.0f)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = floaters,
                                ),
                            ),
                        ) {
                            Text("3D World Viewport")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1.0x font scale enforces >= 48dp touch targets across menu bar, taskbar, and taskbar controls.
        val menu1x = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbar1x = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val chatForm1x = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        val pill1x = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").getUnclippedBoundsInRoot()
        val camHud1x = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
        val dock1x = composeRule.onNodeWithTag("desktop_dock_btn_fly").getUnclippedBoundsInRoot()

        assertEquals(48f, menu1x.height.value, 1f)
        assertTrue("Taskbar height at 1.0x must be 48..54dp, got ${taskbar1x.height}", taskbar1x.height in 47.dp..54.dp)
        assertEquals(48f, chatForm1x.height.value, 1f)
        assertEquals(48f, pill1x.height.value, 1f)
        assertEquals(48f, camHud1x.height.value, 1f)
        assertEquals(48f, dock1x.height.value, 1f)
        val menuRow1x = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        for (trailingTag in listOf("desktop_menu_header_world", "desktop_menu_header_build", "desktop_menu_header_help")) {
            val headerBounds = composeRule.onNodeWithTag(trailingTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "Trailing menu $trailingTag right (${headerBounds.right}) must fit inside menu row (${menuRow1x.right}) at 1.0x",
                headerBounds.right <= menuRow1x.right + 1.dp,
            )
        }
        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_overflow_end").assertDoesNotExist()

        // 1.5x font scale keeps bars and controls >= 48dp without clipping or filling the viewport.
        composeRule.runOnIdle { fontScale = 1.5f }
        composeRule.waitForIdle()

        val menu15x = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbar15x = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val chatForm15x = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        val pill15x = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").getUnclippedBoundsInRoot()
        val camHud15x = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
        val dock15x = composeRule.onNodeWithTag("desktop_dock_btn_fly").getUnclippedBoundsInRoot()
        val headerFile15x = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
        val menuRow15x = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()

        assertTrue("Menu bar must remain >= 48dp at 1.5x font scale, got ${menu15x.height}", menu15x.height >= 48.dp - 1.dp)
        assertTrue("Menu bar must not expand to viewport height, got ${menu15x.height}", menu15x.height < 160.dp)
        assertTrue("Taskbar must remain >= 48dp at 1.5x font scale, got ${taskbar15x.height}", taskbar15x.height >= 48.dp - 1.dp)
        assertTrue("Taskbar must not expand to viewport height, got ${taskbar15x.height}", taskbar15x.height < 160.dp)
        assertTrue("Chat form must remain >= 48dp at 1.5x, got ${chatForm15x.height}", chatForm15x.height >= 48.dp - 1.dp)
        assertTrue("Floater pill must remain >= 48dp at 1.5x, got ${pill15x.height}", pill15x.height >= 48.dp - 1.dp)
        assertTrue("CAM HUD toggle must remain >= 48dp at 1.5x, got ${camHud15x.height}", camHud15x.height >= 48.dp - 1.dp)
        assertTrue("Dock button must remain >= 48dp at 1.5x, got ${dock15x.height}", dock15x.height >= 48.dp - 1.dp)
        assertTrue("Menu header must fit inside menu bar at 1.5x", headerFile15x.bottom <= menu15x.bottom + 1.dp)
        assertTrue("Dock button must fit inside taskbar at 1.5x", dock15x.bottom <= taskbar15x.bottom + 1.dp)
        for (trailingTag in listOf("desktop_menu_header_world", "desktop_menu_header_build", "desktop_menu_header_help")) {
            val headerBounds = composeRule.onNodeWithTag(trailingTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "Trailing menu $trailingTag right (${headerBounds.right}) must fit inside menu row (${menuRow15x.right}) at 1.5x",
                headerBounds.right <= menuRow15x.right + 1.dp,
            )
        }

        // 2.0x font scale stays non-decreasing and fits cleanly without clipping.
        composeRule.runOnIdle { fontScale = 2.0f }
        composeRule.waitForIdle()

        val menu20x = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbar20x = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val chatForm20x = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        val pill20x = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").getUnclippedBoundsInRoot()
        val camHud20x = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").getUnclippedBoundsInRoot()
        val dock20x = composeRule.onNodeWithTag("desktop_dock_btn_fly").getUnclippedBoundsInRoot()
        val headerFile20x = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()

        assertTrue("Menu bar must remain >= 1.5x height at 2.0x (${menu20x.height} vs ${menu15x.height})", menu20x.height >= menu15x.height - 1.dp)
        assertTrue("Menu bar must not expand to viewport height at 2.0x, got ${menu20x.height}", menu20x.height < 160.dp)
        assertTrue("Taskbar must remain >= 1.5x height at 2.0x (${taskbar20x.height} vs ${taskbar15x.height})", taskbar20x.height >= taskbar15x.height - 1.dp)
        assertTrue("Taskbar must not expand to viewport height at 2.0x, got ${taskbar20x.height}", taskbar20x.height < 160.dp)
        assertTrue("Chat form must remain >= 1.5x height at 2.0x", chatForm20x.height >= chatForm15x.height - 1.dp)
        assertTrue("Floater pill must remain >= 1.5x height at 2.0x", pill20x.height >= pill15x.height - 1.dp)
        assertTrue("CAM HUD toggle must remain >= 1.5x height at 2.0x", camHud20x.height >= camHud15x.height - 1.dp)
        assertTrue("Dock button must remain >= 1.5x height at 2.0x", dock20x.height >= dock15x.height - 1.dp)
        assertTrue("Menu header must fit inside menu bar at 2.0x", headerFile20x.bottom <= menu20x.bottom + 1.dp)
        assertTrue("Dock button must fit inside taskbar at 2.0x", dock20x.bottom <= taskbar20x.bottom + 1.dp)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun winampClassicShell_desktopMenuBarExpandsAtLargeFontScale() {
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("winamp_classic"),
                    layout = LayoutPacks.WINAMP,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WINAMP_CLASSIC,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            ),
                        ) {
                            Text("Winamp Desktop 3D World")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBar1x = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Winamp desktop menu bar height at 1.0x must be 48..54dp, got ${menuBar1x.height}",
            menuBar1x.height in 47.dp..54.dp,
        )

        composeRule.runOnIdle { fontScale = 2.0f }
        composeRule.waitForIdle()

        val menuBar20x = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Winamp desktop menu bar must remain >= 48.dp at 2.0x font scale, got ${menuBar20x.height}",
            menuBar20x.height >= 48.dp - 1.dp,
        )
        assertTrue(
            "Winamp desktop menu bar must not expand to viewport height, got ${menuBar20x.height}",
            menuBar20x.height < 160.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun frutigerAeroDesktopShell_rendersStartOrbAndGlossWithCleanOpaqueFallback() {
        var glassEnabled by mutableStateOf(true)
        var selectedDestinations = mutableListOf<NavDestination>()

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = Palettes.byKey("aero"),
                    layout = LayoutPacks.FRUTIGER_AERO,
                ) {
                    Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.FRUTIGER_AERO,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(enabled = true, clockText = "14:25"),
                            ).copy(
                                onSelectDestination = { selectedDestinations += it },
                            ),
                        ) {
                            Text("Aero Desktop 3D World")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Desktop menu bar, taskbar, and shared Start orb are displayed under FRUTIGER_AERO
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsDisplayed()

        // All 6 WAI-ARIA menus and inline nearby chat remain intact
        DesktopMenuId.entries.forEach { menu ->
            val _ = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()

        // Clicking Start orb routes to NavDestination.MORE
        val _ = composeRule.onNodeWithTag("aero_start_orb_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(NavDestination.MORE), selectedDestinations)

        // Disabling glass effects cleanly falls back to opaque surfaces without losing chrome or Start orb
        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aero_start_orb_button").assertIsDisplayed()
    }

    @Test
    fun frutigerAeroDesktopShell_matches28dpMenuBar40dpTaskbarAnd12dpGlossControlsAt1280And1440() {
        RuntimeEnvironment.setQualifiers("w1440dp-h900dp-land")
        try {
            runBlocking { testHost().errorRecoveryManager.setOnlineStatus(true) }
            var viewportWidth by mutableStateOf(1280.dp)
            var viewportHeight by mutableStateOf(800.dp)
            var glassEnabled by mutableStateOf(true)
            var camHudActive by mutableStateOf(false)
            val clickedPills = mutableListOf<String>()
            val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
            val floaters = defaultDesktopFloaters().map { floater ->
                when (floater.id) {
                    "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                    "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                    "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                    else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
                }
            }

            val aeroPalette = Palettes.byKey("aero")
            val aeroCs = buildLinkpointColorScheme(aeroPalette, LayoutPacks.FRUTIGER_AERO)
            val aeroExtra = buildLinkpointExtraColors(aeroPalette, LayoutPacks.FRUTIGER_AERO, aeroCs)
            val aeroLook = LookResolver.resolve(
                LayoutPacks.FRUTIGER_AERO,
                aeroCs,
                aeroExtra,
                aeroPalette.effects,
                aeroPalette.desktopAdaptation,
            )
            assertEquals(
                "FRUTIGER_AERO taskbar controls must resolve 12dp rounded corners",
                RoundedCornerShape(12.dp),
                resolveDesktopTaskbarControlShape(aeroLook, RoundedCornerShape(4.dp)),
            )
            val defaultPalette = Palettes.ALL.first()
            val defaultCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT)
            val defaultExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, defaultCs)
            val defaultLook = LookResolver.resolve(
                LayoutPacks.DEFAULT,
                defaultCs,
                defaultExtra,
                defaultPalette.effects,
                defaultPalette.desktopAdaptation,
            )
            assertEquals(
                "Standard desktop theme must preserve default control shape",
                RoundedCornerShape(4.dp),
                resolveDesktopTaskbarControlShape(defaultLook, RoundedCornerShape(4.dp)),
            )
            val win95Palette = Palettes.byKey("win95_classic")
            val win95Cs = buildLinkpointColorScheme(win95Palette, LayoutPacks.WIN95)
            val win95Extra = buildLinkpointExtraColors(win95Palette, LayoutPacks.WIN95, win95Cs)
            val win95Look = LookResolver.resolve(
                LayoutPacks.WIN95,
                win95Cs,
                win95Extra,
                win95Palette.effects,
                win95Palette.desktopAdaptation,
            )
            assertEquals(
                "Win95 BEVEL must preserve default control shape",
                RectangleShape,
                resolveDesktopTaskbarControlShape(win95Look, RectangleShape),
            )

            composeRule.setContent {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    LinkpointTheme(
                        palette = aeroPalette,
                        layout = LayoutPacks.FRUTIGER_AERO,
                    ) {
                        Box(Modifier.size(width = viewportWidth, height = viewportHeight)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.FRUTIGER_AERO,
                                state = makeDesktopState(
                                    isWide = true,
                                    desktopChrome = DesktopChromeState(
                                        enabled = true,
                                        clockText = "14:25",
                                        floaters = floaters,
                                        camHudActive = camHudActive,
                                        onFloaterPillClick = { clickedPills += it },
                                        onToggleCamHud = { camHudActive = !camHudActive },
                                        onDockButtonClick = { clickedDockButtons += it },
                                    ),
                                ),
                            ) {
                                Box(Modifier.fillMaxSize().testTag("aero_desktop_viewport"))
                            }
                        }
                    }
                }
            }

            val viewports = listOf(1280.dp to 800.dp, 1440.dp to 900.dp)
            for ((width, height) in viewports) {
                for (glass in listOf(true, false)) {
                    composeRule.runOnIdle {
                        viewportWidth = width
                        viewportHeight = height
                        glassEnabled = glass
                    }
                    composeRule.waitForIdle()

                    val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
                    val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
                    val viewportBounds = composeRule.onNodeWithTag("aero_desktop_viewport").getUnclippedBoundsInRoot()
                    val startOrbBounds = composeRule.onNodeWithTag("aero_start_orb_button").getUnclippedBoundsInRoot()

                    assertEquals(
                        "FRUTIGER_AERO menu bar must measure 48dp at ${width}x$height (glass=$glass)",
                        48f,
                        menuBounds.height.value,
                        1f,
                    )
                    assertTrue(
                        "FRUTIGER_AERO taskbar must measure 48..54dp at ${width}x$height (glass=$glass), got ${taskbarBounds.height}",
                        taskbarBounds.height in 47.dp..54.dp,
                    )
                    assertEquals(
                        "FRUTIGER_AERO desktop viewport height must equal total - (menu + taskbar) at ${width}x$height (glass=$glass)",
                        height.value - (menuBounds.height.value + taskbarBounds.height.value),
                        viewportBounds.height.value,
                        1f,
                    )
                    assertEquals(
                        "FRUTIGER_AERO desktop Start orb width must measure 48dp at ${width}x$height (glass=$glass)",
                        48f,
                        startOrbBounds.width.value,
                        0.5f,
                    )
                    assertEquals(
                        "FRUTIGER_AERO desktop Start orb height must measure 48dp at ${width}x$height (glass=$glass)",
                        48f,
                        startOrbBounds.height.value,
                        0.5f,
                    )

                    // Interactive desktop controls must stay >= 24dp (WCAG 2.2 SC 2.5.8)
                    DesktopMenuId.entries.forEach { menu ->
                        val bounds = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").getUnclippedBoundsInRoot()
                        assertTrue("${menu.testTagKey} header height ${bounds.height} >= 24.dp", bounds.height >= 24.dp)
                    }
                    listOf(
                        "desktop_status_balance",
                        "desktop_status_theme_trigger",
                        "desktop_floater_pill_inventory_active",
                        "desktop_floater_pill_friends_unfocused",
                        "desktop_floater_pill_radar_minimized",
                        "desktop_taskbar_cam_hud_toggle",
                        "desktop_dock_btn_fly",
                    ).forEach { tag ->
                        val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                        assertTrue("$tag width ${bounds.width} >= 24.dp", bounds.width >= 24.dp)
                        assertTrue("$tag height ${bounds.height} >= 24.dp", bounds.height >= 24.dp)
                    }
                }
            }

            // Glossed window pills and toggle buttons remain interactive when glassEnabled = false
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
            composeRule.waitForIdle()
            assertEquals(listOf("inventory"), clickedPills)
            assertTrue(camHudActive)
            assertEquals(listOf(DesktopDockButtonId.FLY), clickedDockButtons)
        } finally {
            RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun brutalistDesktopChrome_resolvesPanelBorderOneDpActiveControlsAndSquareFocusIndicator() {
        val palette = Palettes.byKey("ink")

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs)
        val brutalistLook = LookResolver.resolve(
            LayoutPacks.BRUTALIST,
            brutalistCs,
            brutalistExtra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertNotNull("Brutalist must resolve a contrast-verified panelBorder", brutalistLook.panelBorder)
        assertEquals(
            "Brutalist desktop bar border must use state.look.panelBorder",
            brutalistLook.panelBorder,
            resolveDesktopBarBorder(brutalistLook, brutalistCs.outlineVariant),
        )
        assertEquals(1.dp, brutalistLook.panelBorder!!.width)
        assertEquals(
            "Brutalist active taskbar border must stay 1dp",
            1.dp,
            resolveDesktopTaskbarControlBorderWidth(brutalistLook, isActive = true),
        )
        assertEquals(
            "Brutalist inactive taskbar border must stay 1dp",
            1.dp,
            resolveDesktopTaskbarControlBorderWidth(brutalistLook, isActive = false),
        )
        assertEquals(
            "Brutalist focused pill indicator must use RectangleShape",
            RectangleShape,
            resolveDesktopTaskbarFocusIndicatorShape(brutalistLook),
        )

        // Metro (CardStyle.FLAT + CornerProfile.SHARP) keeps controlBorderWidth and RectangleShape focus indicator
        val metroCs = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
        val metroExtra = buildLinkpointExtraColors(palette, LayoutPacks.METRO, metroCs)
        val metroLook = LookResolver.resolve(
            LayoutPacks.METRO,
            metroCs,
            metroExtra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(
            "Metro active taskbar border must stay look.controlBorderWidth",
            metroLook.controlBorderWidth,
            resolveDesktopTaskbarControlBorderWidth(metroLook, isActive = true),
        )
        assertEquals(
            "Metro inactive taskbar border must stay look.controlBorderWidth",
            metroLook.controlBorderWidth,
            resolveDesktopTaskbarControlBorderWidth(metroLook, isActive = false),
        )
        assertEquals(
            "Metro focused pill indicator must use RectangleShape",
            RectangleShape,
            resolveDesktopTaskbarFocusIndicatorShape(metroLook),
        )

        // Non-Brutalist packs retain their own resolved tokens without leaking Brutalist overrides
        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedCs)
        val polishedLook = LookResolver.resolve(
            LayoutPacks.POLISHED,
            polishedCs,
            polishedExtra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(2.dp, resolveDesktopTaskbarControlBorderWidth(polishedLook, isActive = true))
        assertEquals(1.dp, resolveDesktopTaskbarControlBorderWidth(polishedLook, isActive = false))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(polishedLook))

        val cyberpunkCs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, cyberpunkCs)
        val cyberpunkLook = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            cyberpunkCs,
            cyberpunkExtra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(
            "Cyberpunk focused pill indicator must use cyberpunkChamferShape(2.dp)",
            cyberpunkChamferShape(2.dp),
            resolveDesktopTaskbarFocusIndicatorShape(cyberpunkLook),
        )

        val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val stargateExtra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, stargateCs)
        val stargateLook = LookResolver.resolve(
            LayoutPacks.STARGATE,
            stargateCs,
            stargateExtra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(
            "Stargate focused pill indicator must use CutCornerShape(2.dp)",
            CutCornerShape(2.dp),
            resolveDesktopTaskbarFocusIndicatorShape(stargateLook),
        )

        val win95Cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
        val win95Extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95, win95Cs)
        val win95Look = LookResolver.resolve(
            LayoutPacks.WIN95,
            win95Cs,
            win95Extra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertEquals(SurfaceTreatment.BEVEL, win95Look.surfaceTreatment)
        assertEquals(
            "WIN95 focused pill indicator must use RectangleShape",
            RectangleShape,
            resolveDesktopTaskbarFocusIndicatorShape(win95Look),
        )
        assertNull(
            "BEVEL layouts must omit flat bar border so 3D bevel frame remains unobstructed",
            resolveDesktopBarBorder(win95Look, win95Cs.outlineVariant),
        )

        val lcarsCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
        val lcarsExtra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, lcarsCs)
        val lcarsLook = LookResolver.resolve(
            LayoutPacks.LCARS,
            lcarsCs,
            lcarsExtra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertNull("LCARS CardStyle.CAP has null panelBorder", lcarsLook.panelBorder)
        assertEquals(
            "Layouts with null panelBorder must fall back to look.borderStroke(outlineVariant)",
            lcarsLook.borderStroke(lcarsCs.outlineVariant),
            resolveDesktopBarBorder(lcarsLook, lcarsCs.outlineVariant),
        )
        assertEquals(
            "Non-tonal expanded menu trigger must keep look.borderStroke(primary, controlBorderWidth)",
            lcarsLook.borderStroke(lcarsCs.primary, width = lcarsLook.controlBorderWidth),
            resolveDesktopMenuBarTriggerBorder(
                look = lcarsLook,
                expanded = true,
                expandedColor = lcarsCs.primary,
                idleColor = lcarsCs.outlineVariant,
            ),
        )
        assertEquals(
            "Non-tonal inline chat input must keep look.borderStroke(outlineVariant)",
            lcarsLook.borderStroke(lcarsCs.outlineVariant),
            resolveDesktopInlineChatInputBorder(
                look = lcarsLook,
                outlineColor = lcarsCs.outlineVariant,
            ),
        )

        val m3Cs = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
        val m3Extra = buildLinkpointExtraColors(palette, LayoutPacks.M3_EXPRESSIVE, m3Cs)
        val m3Look = LookResolver.resolve(
            LayoutPacks.M3_EXPRESSIVE,
            m3Cs,
            m3Extra,
            palette.effects,
            palette.desktopAdaptation,
        )
        assertNull("M3_EXPRESSIVE CardStyle.TONAL has null panelBorder", m3Look.panelBorder)
        assertNull(
            "M3_EXPRESSIVE desktop bar border must be null instead of falling back to borderStroke",
            resolveDesktopBarBorder(m3Look, m3Cs.outlineVariant),
        )
        assertNull(
            "M3_EXPRESSIVE expanded desktop menu trigger border must be null",
            resolveDesktopMenuBarTriggerBorder(
                look = m3Look,
                expanded = true,
                expandedColor = m3Cs.primary,
                idleColor = m3Cs.outlineVariant,
            ),
        )
        assertNull(
            "M3_EXPRESSIVE collapsed desktop menu trigger border must be null",
            resolveDesktopMenuBarTriggerBorder(
                look = m3Look,
                expanded = false,
                expandedColor = m3Cs.primary,
                idleColor = m3Cs.outlineVariant,
            ),
        )
        assertNull(
            "M3_EXPRESSIVE inline chat input border must be null",
            resolveDesktopInlineChatInputBorder(
                look = m3Look,
                outlineColor = m3Cs.outlineVariant,
            ),
        )
        assertEquals(
            "M3_EXPRESSIVE active taskbar control border width must be 0dp",
            0.dp,
            resolveDesktopTaskbarControlBorderWidth(m3Look, isActive = true),
        )
        assertEquals(
            "M3_EXPRESSIVE inactive taskbar control border width must be 0dp",
            0.dp,
            resolveDesktopTaskbarControlBorderWidth(m3Look, isActive = false),
        )

        val floaters = listOf(
            DesktopFloaterEntry(id = "inventory", titleRes = R.string.tab_inventory, isOpen = true, isFocused = true),
            DesktopFloaterEntry(id = "chat", titleRes = R.string.tab_chat, isOpen = true, isMinimized = true),
        )
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            if (btn.id == DesktopDockButtonId.FLY) btn.copy(active = true) else btn
        }
        var camHudClicks = 0
        var pillClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.BRUTALIST,
            ) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BRUTALIST,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                camHudActive = true,
                                floaters = floaters,
                                dockButtons = dockButtons,
                                onToggleCamHud = { camHudClicks++ },
                                onFloaterPillClick = { pillClicks++ },
                            ),
                        ),
                    ) {
                        Text("Brutalist Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val activePill = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
        val activePillSemantics = activePill.fetchSemanticsNode().config
        assertEquals(true, activePillSemantics.getOrNull(SemanticsProperties.Selected))
        assertEquals(
            FontWeight.SemiBold,
            readTextStyle(activePill, "Brutalist active window pill").fontWeight,
        )
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_minimized").assertIsDisplayed()

        // Active CAM HUD and dock buttons retain non-color checkmark indicators and toggleable semantics
        val camHudToggle = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
        assertEquals(ToggleableState.On, camHudToggle.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState))
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_dock_active_fly", useUnmergedTree = true)
            .assertIsDisplayed()

        val _ = activePill.performClick()
        val _ = camHudToggle.performClick()
        composeRule.waitForIdle()
        assertEquals(1, pillClicks)
        assertEquals(1, camHudClicks)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun brutalistDesktopChrome_enforcesSharpZeroRadiusZeroTrackingZeroShadowAcrossAllPaletteCornerStyles() {
        val palettesByStyle = listOf(
            DesktopCornerStyle.SHARP,
            DesktopCornerStyle.ROUNDED,
            DesktopCornerStyle.PILL,
            DesktopCornerStyle.QUIET,
        ).map { style ->
            style to Palettes.ALL.first { it.desktopAdaptation?.windowChrome?.cornerStyle == style }
        }

        val floaters = listOf(
            DesktopFloaterEntry(id = "inventory", titleRes = R.string.tab_inventory, isOpen = true, isFocused = true),
            DesktopFloaterEntry(id = "chat", titleRes = R.string.tab_chat, isOpen = true, isMinimized = true),
        )
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            if (btn.id == DesktopDockButtonId.FLY) btn.copy(active = true) else btn
        }
        var activePalette by mutableStateOf(palettesByStyle.first().second)
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.BRUTALIST,
            ) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BRUTALIST,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                camHudActive = true,
                                floaters = floaters,
                                dockButtons = dockButtons,
                                onToggleCamHud = {},
                                onFloaterPillClick = {},
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize()) {
                            DesktopCameraHud(
                                camMode = CameraMode.ORBIT,
                                onAction = {},
                                onClose = {},
                                modifier = Modifier.align(Alignment.BottomEnd),
                            )
                        }
                    }
                }
            }
        }

        for ((style, palette) in palettesByStyle) {
            composeRule.runOnIdle { activePalette = palette }
            composeRule.waitForIdle()

            val tag = "Brutalist/${palette.key} ($style)"
            val look = requireNotNull(capturedLook)
            val da = look.desktopAdaptation

            assertEquals("$tag cornerStyle", DesktopCornerStyle.SHARP, da.windowChrome.cornerStyle)
            assertEquals("$tag headerStyle", DesktopHeaderStyle.FLAT, da.windowChrome.headerStyle)
            assertEquals("$tag panelRadius", 0.dp, da.windowChrome.panelRadius)
            assertEquals("$tag controlRadius", 0.dp, da.windowChrome.controlRadius)
            assertEquals("$tag borderWidth", 1.dp, da.windowChrome.borderWidth)
            assertFalse("$tag window shadow disabled", da.windowChrome.shadow.enabled)
            assertEquals("$tag menuBar letterSpacingEm", 0.0f, da.menuBar.letterSpacingEm, 0.0001f)
            assertEquals("$tag menuBar textTransform", DesktopTextTransform.UPPERCASE, da.menuBar.textTransform)
            assertEquals("$tag menuBar dropdownRadius", 0.dp, da.menuBar.dropdownRadius)
            assertFalse("$tag menuBar dropdownShadow disabled", da.menuBar.dropdownShadow.enabled)
            assertEquals("$tag taskbar buttonRadius", 0.dp, da.taskbar.buttonRadius)
            assertEquals("$tag taskbar quickChatBorderRadius", 0.dp, da.taskbar.quickChatBorderRadius)
            assertEquals("$tag cameraHud panelRadius", 0.dp, da.cameraHud.panelRadius)
            assertEquals("$tag cameraHud buttonRadius", 0.dp, da.cameraHud.buttonRadius)
            assertFalse("$tag cameraHud shadow disabled", da.cameraHud.shadow.enabled)
            assertEquals("$tag sweep titleCapRadius", 0.dp, da.sweep.titleCapRadius)
            assertFalse("$tag sweep showElbowBar", da.sweep.showElbowBar)

            val menuBarChrome = LookResolver.resolveDesktopMenuBarChrome(da)
            assertEquals("$tag menuBar controlShape", RectangleShape, menuBarChrome.controlShape)
            assertEquals("$tag menuBar dropdownShape", RectangleShape, menuBarChrome.dropdownShape)
            assertEquals("$tag menuBar dropdownShadowElevation", 0.dp, menuBarChrome.dropdownShadowElevation)
            assertEquals("$tag dropdown item shape", RectangleShape, resolveDesktopDropdownMenuItemShape(look))

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(da)
            assertEquals("$tag taskbar buttonShape", RectangleShape, taskbarChrome.buttonShape)
            assertEquals("$tag taskbar quickChatShape", RectangleShape, taskbarChrome.quickChatShape)

            val cameraHudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = da,
                flatOverlayChrome = look.flatOverlayChrome,
            )
            assertEquals("$tag cameraHud panelShape", RectangleShape, cameraHudChrome.panelShape)
            assertEquals("$tag cameraHud buttonShape", RectangleShape, cameraHudChrome.buttonShape)
            assertEquals("$tag cameraHud shadowElevation", 0.dp, cameraHudChrome.shadowElevation)
            assertEquals(
                "$tag cameraHud button CornerBasedShape",
                RoundedCornerShape(0.dp),
                resolveDesktopCameraHudButtonShape(LayoutPacks.BRUTALIST, da.cameraHud),
            )

            // All four rendered desktop chrome surfaces remain visible with >= 24dp touch targets
            val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            listOf(
                "desktop_floater_pill_inventory_active",
                "desktop_floater_pill_chat_minimized",
                "desktop_taskbar_cam_hud_toggle",
                "desktop_dock_btn_fly",
            ).forEach { controlTag ->
                val bounds = composeRule.onNodeWithTag(controlTag).assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue("$tag $controlTag width ${bounds.width} >= 24.dp", bounds.width >= 24.dp)
                assertTrue("$tag $controlTag height ${bounds.height} >= 24.dp", bounds.height >= 24.dp)
            }
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopWorkspaceShell_bindsTaskbarCamHudToViewerHostWithSingleToggle() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalVisible = host.desktopCameraHudVisible.value
        val originalPendingNav = host.pendingTabNavigation.value

        try {
            host.setDesktopCameraHudVisible(false)
            originalPendingNav?.let { host.consumeTabNavigation(it.first) }

            composeRule.setContent {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    val camHudVisible by host.desktopCameraHudVisible.collectAsStateWithLifecycle()
                    val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        DesktopWorkspaceShell(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    camHudActive = camHudVisible,
                                    onToggleCamHud = {
                                        host.toggleDesktopCameraHudVisible()
                                        if (host.desktopCameraHudVisible.value) {
                                            val _ = host.requestAppNavigation(tab = "WORLD")
                                        }
                                    },
                                ),
                            ),
                        ) {
                            WorldScreenHudTestHost(
                                host = host,
                                selection = selection,
                                hasDesktopTaskbar = true,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Exactly one desktop_taskbar_cam_hud_toggle exists (inside DesktopTaskbar; floating toggle suppressed)
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            val toggleNode = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
            assertEquals(
                ToggleableState.Off,
                toggleNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
            )
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()

            // Clicking taskbar CAM HUD enables ViewerHost.desktopCameraHudVisible, shows DesktopCameraHud, and requests WORLD
            val _ = toggleNode.performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            assertEquals("WORLD", host.pendingTabNavigation.value?.second)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            assertEquals(
                ToggleableState.On,
                composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.ToggleableState),
            )
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true)
                .assertIsDisplayed()

            // Closing DesktopCameraHud via its own close button updates ViewerHost and clears taskbar active state
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
            assertEquals(
                ToggleableState.Off,
                composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
                    .fetchSemanticsNode()
                    .config
                    .getOrNull(SemanticsProperties.ToggleableState),
            )
        } finally {
            host.pendingTabNavigation.value?.let { host.consumeTabNavigation(it.first) }
            host.setDesktopCameraHudVisible(originalVisible)
        }
    }

    @Test
    fun skeuomorphDesktopShell_renders32dpMenuBar40dpTaskbarNoWin95StartAndInteractiveControls() {
        val palette = Palettes.byKey("skeuomorph")
        val skeuoCs = buildLinkpointColorScheme(palette, LayoutPacks.SKEUOMORPH)
        val skeuoExtra = buildLinkpointExtraColors(palette, LayoutPacks.SKEUOMORPH, skeuoCs)
        val skeuoLook = LookResolver.resolve(
            LayoutPacks.SKEUOMORPH,
            skeuoCs,
            skeuoExtra,
            palette.effects,
            palette.desktopAdaptation,
        )

        assertEquals(SurfaceTreatment.BEVEL, skeuoLook.surfaceTreatment)
        assertFalse(
            "SKEUOMORPH must not resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
        )
        assertTrue(
            "WIN95 must resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WIN95),
        )
        assertTrue(
            "WINAMP must resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WINAMP),
        )
        assertEquals(
            "SKEUOMORPH desktop bar border must retain its panel/control border",
            skeuoLook.panelBorder ?: skeuoLook.borderStroke(skeuoCs.outlineVariant),
            resolveDesktopBarBorder(skeuoLook, skeuoCs.outlineVariant),
        )
        assertNotNull(
            "SKEUOMORPH desktop bar border must not be omitted like sharp retro bevel packs",
            resolveDesktopBarBorder(skeuoLook, skeuoCs.outlineVariant),
        )

        val toggledFloaters = mutableListOf<String>()
        val sentMessages = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(false)

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.SKEUOMORPH,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = camHudActive,
                                onToggleFloater = { toggledFloaters += it },
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    ) {
                        Text("Skeuomorph Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertEquals(48f, menuBounds.height.value, 1f)
        assertTrue(
            "Skeuomorph taskbar height must be 48..54dp, got ${taskbarBounds.height}",
            taskbarBounds.height in 47.dp..54.dp,
        )

        // Skeuomorph must NOT render the sharp Win95 Start button
        composeRule.onNodeWithTag("win95_start_button").assertDoesNotExist()

        // All 6 menu headers render and open rounded dropdown menus cleanly
        DesktopMenuId.entries.forEach { menu ->
            val _ = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}").assertIsDisplayed()
        }
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val dropdownBounds = composeRule.onNodeWithTag("desktop_menu_dropdown_view").getUnclippedBoundsInRoot()
        assertTrue(
            "Skeuomorph dropdown width must be at least 216.dp, got ${dropdownBounds.width}",
            dropdownBounds.width >= 216.dp,
        )
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory"), toggledFloaters)

        // Interactive taskbar controls (inline chat, floater pills, CAM HUD, dock buttons)
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Hello Skeuomorph")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        assertEquals(listOf("Hello Skeuomorph"), sentMessages)

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performScrollTo().performClick()
        assertEquals(listOf("inventory", "radar"), clickedPills)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(camHudActive)

        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
        assertEquals(listOf(DesktopDockButtonId.FLY), clickedDockButtons)
    }

    @Test
    fun skeuomorphTaskbarSayButton_appliesAsymmetric8dpBevelWithoutRimAndDepressesOnPress() {
        val palette = Palettes.byKey("skeuomorph")

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(enabled = true),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val sayNode = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
        val restingModifiers = sayNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Skeuomorph SAY button must not install sharp Bevel3DFrameElement",
            restingModifiers.none { it is Bevel3DFrameElement },
        )
        val restingBevel = restingModifiers.filterIsInstance<RoundedTactileBevelElement>().single()
        assertEquals(
            SurfaceCornerRadii(
                topStart = 0.dp,
                bottomStart = 0.dp,
                topEnd = 8.dp,
                bottomEnd = 8.dp,
            ),
            restingBevel.cornerRadii,
        )
        assertFalse("Skeuomorph SAY button bevel must omit outer rim", restingBevel.drawRim)
        assertTrue("Skeuomorph SAY button bevel must be raised at rest", restingBevel.raised)

        val _ = sayNode.performTouchInput { down(center) }
        composeRule.waitForIdle()

        val pressedBevel = sayNode.fetchSemanticsNode().layoutInfo.getModifierInfo()
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertFalse("Skeuomorph SAY button bevel must depress while pressed", pressedBevel.raised)
        assertFalse("Skeuomorph SAY button bevel must keep drawRim = false while pressed", pressedBevel.drawRim)
        assertEquals(
            SurfaceCornerRadii(
                topStart = 0.dp,
                bottomStart = 0.dp,
                topEnd = 8.dp,
                bottomEnd = 8.dp,
            ),
            pressedBevel.cornerRadii,
        )

        val _ = sayNode.performTouchInput { up() }
        composeRule.waitForIdle()

        val releasedBevel = sayNode.fetchSemanticsNode().layoutInfo.getModifierInfo()
            .map { it.modifier }
            .filterIsInstance<RoundedTactileBevelElement>()
            .single()
        assertTrue("Skeuomorph SAY button bevel must return to raised after release", releasedBevel.raised)
    }

    @Test
    fun desktopTaskbarSayButton_preservesSharpBevelForWin95WinampAndOmitsRoundedBevelForOtherPacks() {
        var activePack by mutableStateOf(LayoutPacks.WIN95)
        var activePalette by mutableStateOf(Palettes.byKey("win95"))

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = activePack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(enabled = true),
                        ),
                    )
                }
            }
        }

        for ((pack, paletteKey) in listOf(LayoutPacks.WIN95 to "win95", LayoutPacks.WINAMP to "winamp")) {
            composeRule.runOnIdle {
                activePack = pack
                activePalette = Palettes.byKey(paletteKey)
            }
            composeRule.waitForIdle()

            val modifiers = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            val bevels = modifiers.filterIsInstance<Bevel3DFrameElement>()
            assertEquals(
                "${pack.key} SAY button must install exactly one Bevel3DFrameElement",
                1,
                bevels.size,
            )
            assertEquals(
                "${pack.key} SAY button bevel thickness",
                if (pack == LayoutPacks.WIN95) 2.dp else 1.25.dp,
                bevels.single().strokeWidth,
            )
            assertEquals(
                "${pack.key} SAY button doubleBevel",
                pack == LayoutPacks.WIN95,
                bevels.single().doubleBevel,
            )
            assertFalse(
                "${pack.key} SAY button bevel must be raised",
                bevels.single().sunken,
            )
            assertTrue(
                "${pack.key} SAY button must install zero RoundedTactileBevelElement",
                modifiers.none { it is RoundedTactileBevelElement },
            )
        }

        for ((pack, paletteKey) in listOf(LayoutPacks.DEFAULT to Palettes.ALL.first().key, LayoutPacks.MAC_AQUA to "mac_aqua")) {
            composeRule.runOnIdle {
                activePack = pack
                activePalette = Palettes.byKey(paletteKey)
            }
            composeRule.waitForIdle()

            val modifiers = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            assertTrue(
                "${pack.key} SAY button must install zero RoundedTactileBevelElement",
                modifiers.none { it is RoundedTactileBevelElement },
            )
        }
    }

    private fun collectModifierNames(root: SemanticsNode): List<String> {
        val result = mutableListOf<String>()
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            node.layoutInfo.getModifierInfo().forEach { info ->
                result += info.modifier.javaClass.simpleName
            }
            stack.addAll(node.children)
        }
        return result
    }

    @Test
    fun macAquaDesktopShell_rendersPinstripeMenuBarFloatingPorcelainDockAndAquaGelControls() {
        val aquaPalette = Palettes.byKey("aqua_pinstripe")
        val aquaCs = buildLinkpointColorScheme(aquaPalette, LayoutPacks.MAC_AQUA)
        val aquaExtra = buildLinkpointExtraColors(aquaPalette, LayoutPacks.MAC_AQUA, aquaCs)
        val aquaLook = LookResolver.resolve(
            LayoutPacks.MAC_AQUA,
            aquaCs,
            aquaExtra,
            aquaPalette.effects,
            aquaPalette.desktopAdaptation,
        )
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, aquaLook.surfaceTreatment)
        assertEquals(
            "MAC_AQUA taskbar controls must resolve 10dp rounded corners from taskbar.buttonRadius",
            RoundedCornerShape(10.dp),
            resolveDesktopTaskbarControlShape(aquaLook, RoundedCornerShape(4.dp)),
        )

        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(true)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            if (btn.id == DesktopDockButtonId.INV) btn.copy(active = true) else btn
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.MAC_AQUA,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                dockButtons = dockButtons,
                                camHudActive = camHudActive,
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    ) {
                        Text("Mac Aqua Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Menu bar applies macAquaPinstripe
        val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar")
        val _ = menuBarNode.assertIsDisplayed()
        val menuBarModifiers = collectModifierNames(menuBarNode.fetchSemanticsNode())
        assertTrue(
            "Expected MAC_AQUA desktop_menu_bar to apply macAquaPinstripe, got $menuBarModifiers",
            "ThemedMacAquaPinstripeElement" in menuBarModifiers,
        )

        // Taskbar renders as a floating inset porcelain dock
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar")
        val _ = taskbarNode.assertIsDisplayed()
        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected floating MAC_AQUA dock left (${taskbarBounds.left}) to be inset from 0.dp",
            taskbarBounds.left >= 8.dp,
        )
        assertTrue(
            "Expected floating MAC_AQUA dock right (${taskbarBounds.right}) to be inset from 1024.dp",
            taskbarBounds.right <= 1024.dp - 8.dp,
        )
        assertTrue(
            "Expected floating MAC_AQUA dock bottom (${taskbarBounds.bottom}) to be inset from 768.dp",
            taskbarBounds.bottom <= 768.dp - 4.dp,
        )
        val taskbarModifiers = collectModifierNames(taskbarNode.fetchSemanticsNode())
        assertTrue(
            "Expected MAC_AQUA desktop_taskbar to apply macAquaPorcelainSurface, got $taskbarModifiers",
            "ThemedMacAquaPorcelainSurfaceElement" in taskbarModifiers,
        )

        // Active window pill, active CAM HUD toggle, active dock button, and SAY button apply macAquaGel
        val activePillNode = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val _ = activePillNode.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected focused MAC_AQUA window pill to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(activePillNode.fetchSemanticsNode()),
        )
        val inactivePillNode = composeRule.onNodeWithTag("desktop_floater_pill_radar_unfocused")
        val _ = inactivePillNode.performScrollTo().assertIsDisplayed()
        assertFalse(
            "Expected unfocused MAC_AQUA window pill not to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(inactivePillNode.fetchSemanticsNode()),
        )

        val camHudNode = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
        val _ = camHudNode.assertIsDisplayed()
        assertTrue(
            "Expected active MAC_AQUA CAM HUD toggle to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(camHudNode.fetchSemanticsNode()),
        )

        val activeDockNode = composeRule.onNodeWithTag("desktop_dock_btn_inv")
        val _ = activeDockNode.performScrollTo().assertIsDisplayed()
        assertTrue(
            "Expected active MAC_AQUA dock button to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(activeDockNode.fetchSemanticsNode()),
        )

        val sayNode = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
        val _ = sayNode.assertIsDisplayed()
        assertTrue(
            "Expected MAC_AQUA SAY submit button to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(sayNode.fetchSemanticsNode()),
        )

        // Interactions remain wired
        val _ = activePillNode.performClick()
        val _ = camHudNode.performClick()
        val _ = activeDockNode.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("chat"), clickedPills)
        assertFalse(camHudActive)
        assertEquals(listOf(DesktopDockButtonId.INV), clickedDockButtons)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun macAquaDesktopTaskbar_preservesFloatingDockGeometryAndButtonRadiusInHighContrastWithoutPorcelainSheen() {
        val aquaPalette = Palettes.byKey("aqua_pinstripe")
        val aquaCs = buildLinkpointColorScheme(aquaPalette, LayoutPacks.MAC_AQUA)
        val aquaExtra = buildLinkpointExtraColors(aquaPalette, LayoutPacks.MAC_AQUA, aquaCs)
        val aquaHcLook = LookResolver.resolve(
            LayoutPacks.MAC_AQUA,
            aquaCs,
            aquaExtra,
            aquaPalette.effects,
            aquaPalette.desktopAdaptation,
            highContrast = true,
        )
        assertEquals(SurfaceTreatment.STANDARD, aquaHcLook.surfaceTreatment)
        assertTrue(aquaHcLook.usesMacAquaControls)
        assertTrue(aquaHcLook.usesMacAquaFloatingDock)
        assertEquals(
            "High-contrast MAC_AQUA taskbar controls must preserve taskbar.buttonRadius",
            RoundedCornerShape(aquaHcLook.desktopAdaptation.taskbar.buttonRadius),
            resolveDesktopTaskbarControlShape(aquaHcLook, RoundedCornerShape(4.dp)),
        )

        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(true)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            if (btn.id == DesktopDockButtonId.INV) btn.copy(active = true) else btn
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = aquaPalette,
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = true,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.MAC_AQUA,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                dockButtons = dockButtons,
                                camHudActive = camHudActive,
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    ) {
                        Text("Mac Aqua High-Contrast Desktop 3D World")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Taskbar keeps floating inset dock geometry in high-contrast mode
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar")
        val _ = taskbarNode.assertIsDisplayed()
        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected high-contrast floating MAC_AQUA dock left (${taskbarBounds.left}) to be inset from 0.dp",
            taskbarBounds.left >= 8.dp,
        )
        assertTrue(
            "Expected high-contrast floating MAC_AQUA dock right (${taskbarBounds.right}) to be inset from 1024.dp",
            taskbarBounds.right <= 1024.dp - 8.dp,
        )
        assertTrue(
            "Expected high-contrast floating MAC_AQUA dock bottom (${taskbarBounds.bottom}) to be inset from 768.dp",
            taskbarBounds.bottom <= 768.dp - 4.dp,
        )

        // Decorative porcelain sheen is suppressed in high-contrast mode
        val taskbarModifiers = collectModifierNames(taskbarNode.fetchSemanticsNode())
        assertFalse(
            "Expected high-contrast MAC_AQUA desktop_taskbar not to apply macAquaPorcelainSurface, got $taskbarModifiers",
            "ThemedMacAquaPorcelainSurfaceElement" in taskbarModifiers,
        )

        // Decorative gel overlays are suppressed in high-contrast mode while interactions remain wired
        val activePillNode = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val _ = activePillNode.performScrollTo().assertIsDisplayed()
        assertFalse(
            "Expected high-contrast MAC_AQUA window pill not to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(activePillNode.fetchSemanticsNode()),
        )
        val camHudNode = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
        val _ = camHudNode.assertIsDisplayed()
        val activeDockNode = composeRule.onNodeWithTag("desktop_dock_btn_inv")
        val _ = activeDockNode.performScrollTo().assertIsDisplayed()

        val _ = activePillNode.performClick()
        val _ = camHudNode.performClick()
        val _ = activeDockNode.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("chat"), clickedPills)
        assertFalse(camHudActive)
        assertEquals(listOf(DesktopDockButtonId.INV), clickedDockButtons)
    }

    @Test
    fun chamferDesktopChrome_resolvesChamferedFocusIndicatorForStargateAndCyberpunk() {
        val palette = Palettes.byKey("stargate_sg1")

        val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val stargateExtra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, stargateCs)
        val stargateLook = LookResolver.resolve(
            LayoutPacks.STARGATE,
            stargateCs,
            stargateExtra,
            palette.effects,
        )
        assertEquals(DesktopCornerStyle.SHARP, stargateLook.desktopAdaptation.windowChrome.cornerStyle)
        assertTrue(
            "Stargate taskbar focus indicator must be CutCornerShape",
            resolveDesktopTaskbarFocusIndicatorShape(stargateLook) is CutCornerShape,
        )
        assertEquals(CutCornerShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(stargateLook))
        assertEquals(stargateLook.badgeShape, stargateLook.hudStatusIndicatorShape)

        val cyberpunkCs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK, cyberpunkCs)
        val cyberpunkLook = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            cyberpunkCs,
            cyberpunkExtra,
            palette.effects,
        )
        assertTrue(
            "Cyberpunk taskbar focus indicator must be CutCornerShape",
            resolveDesktopTaskbarFocusIndicatorShape(cyberpunkLook) is CutCornerShape,
        )
        assertEquals(cyberpunkChamferShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(cyberpunkLook))
        assertEquals(cyberpunkLook.badgeShape, cyberpunkLook.hudStatusIndicatorShape)

        val brutalistCs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
        val brutalistExtra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, brutalistCs)
        val brutalistLook = LookResolver.resolve(LayoutPacks.BRUTALIST, brutalistCs, brutalistExtra, palette.effects)
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(brutalistLook))

        val polishedCs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
        val polishedExtra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, polishedCs)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedCs, polishedExtra, palette.effects)
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(polishedLook))
    }

    @Test
    fun stargateDesktopChrome_rendersMenuBarDropdownsTaskbarAndStatusStrip() {
        val stargatePalette = Palettes.byKey("stargate_sg1")
        var capturedLook: app.linkpoint.viewer.theme.ResolvedLook? = null
        val toggledFloaters = mutableListOf<String>()
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        var camHudActive by mutableStateOf(true)
        var appearanceClicks = 0
        var balanceClicks = 0

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons(activeIds = setOf(DesktopDockButtonId.FLY))

        composeRule.setContent {
            LinkpointTheme(
                palette = stargatePalette,
                layout = LayoutPacks.STARGATE,
            ) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeDesktopState(
                            isWide = true,
                            onOpenBalance = { balanceClicks++ },
                            onOpenAppearance = { appearanceClicks++ },
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = camHudActive,
                                dockButtons = dockButtons,
                                onToggleFloater = { toggledFloaters += it },
                                onFloaterPillClick = { clickedPills += it },
                                onToggleCamHud = { camHudActive = !camHudActive },
                                onDockButtonClick = { clickedDockButtons += it },
                            ),
                        ),
                    ) {
                        Text("Stargate Desktop Workspace Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val resolvedLook = requireNotNull(capturedLook)
        assertEquals(CutCornerShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(resolvedLook))

        // Menu bar, buttons, and status strip render
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_clock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()

        // Status strip clicks remain wired
        val _ = composeRule.onNodeWithTag("desktop_status_balance").performClick()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").performClick()
        composeRule.waitForIdle()
        assertEquals(1, balanceClicks)
        assertEquals(1, appearanceClicks)

        // Dropdown menu opens and toggles floater items
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_view").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory"), toggledFloaters)

        // Taskbar focus indicator, pills, CAM HUD toggle, and dock buttons render and respond to clicks
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val menuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_stargate_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected desktop_menu_bar_stargate_divider height ~4.dp, got ${menuDividerBounds.height}",
            menuDividerBounds.height in 3.5.dp..4.5.dp,
        )
        val taskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_stargate_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected desktop_taskbar_stargate_divider height ~4.dp, got ${taskbarDividerBounds.height}",
            taskbarDividerBounds.height in 3.5.dp..4.5.dp,
        )
        val stripBounds = composeRule.onNodeWithTag("stargate_chevron_strip")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected stargate_chevron_strip rendered height >= 8.dp, got ${stripBounds.height}",
            stripBounds.height >= 8.dp,
        )
        val _ = composeRule.onNodeWithTag("stargate_chevron_readout").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_stargate_lock_inventory", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("desktop_floater_pill_stargate_lock_radar", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory"), clickedPills)
        assertFalse(camHudActive)
        assertEquals(listOf(DesktopDockButtonId.FLY), clickedDockButtons)
    }

    @Test
    fun stargateDesktopChrome_updatesChevronStripAndReadoutAcrossDestinationsAndDifferentiatesFloaterLockBars() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val stargatePalette = Palettes.byKey("stargate_sg1")
        var selectedDestination by mutableStateOf(NavDestination.WORLD)

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = stargatePalette,
                layout = LayoutPacks.STARGATE,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = makeDesktopState(
                            isWide = true,
                            selectedDestination = selectedDestination,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Stargate Desktop Destination Body")
                    }
                }
            }
        }

        val destinationsToVerify = listOf(
            NavDestination.WORLD,
            NavDestination.CHAT,
            NavDestination.INVENTORY,
            NavDestination.MAP,
        )
        for (destination in destinationsToVerify) {
            composeRule.runOnUiThread { selectedDestination = destination }
            composeRule.waitForIdle()

            val sector = StargateChevronSector.forDestination(destination)
            val sectorLabel = app.getString(sector.labelRes)
            val destLabel = app.getString(destination.railLabelRes)
            val expectedStateDescription = app.getString(
                R.string.shell_stargate_chevron_strip_state,
                sector.chevronNumber,
                StargateChevronSector.CHEVRON_COUNT,
                sectorLabel,
                destLabel,
            )
            val expectedReadout = app.getString(
                R.string.shell_design_pack_chv_0_locked,
                sector.chevronNumber,
                sectorLabel.uppercase(java.util.Locale.getDefault()),
            )

            val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
            val stripBounds = stripNode.assertIsDisplayed().getBoundsInRoot()
            assertTrue(
                "Expected stargate_chevron_strip rendered height >= 8.dp for $destination, got ${stripBounds.height}",
                stripBounds.height >= 8.dp,
            )
            assertEquals(
                expectedStateDescription,
                stripNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
            )
            val _ = composeRule.onNodeWithTag("stargate_chevron_readout")
                .assertIsDisplayed()
                .assertTextEquals(expectedReadout)
        }

        // Active floater lock bar is wider (18dp) than unfocused floater lock bar (8dp); minimized omits lock bar
        val activeLockWidth = composeRule
            .onNodeWithTag("desktop_floater_pill_stargate_lock_inventory", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .width
        val unfocusedLockWidth = composeRule
            .onNodeWithTag("desktop_floater_pill_stargate_lock_chat", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()
            .width
        assertTrue(
            "Focused Stargate floater lock bar ($activeLockWidth) must be wider than unfocused lock bar ($unfocusedLockWidth)",
            activeLockWidth > unfocusedLockWidth,
        )
        composeRule
            .onNodeWithTag("desktop_floater_pill_stargate_lock_radar", useUnmergedTree = true)
            .assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed()

        // All 8 default dock buttons remain usable within the 1024dp taskbar budget
        for (button in defaultDesktopDockButtons()) {
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_${button.id.id}").assertExists()
        }
    }

    @Test
    fun stargateDesktopMenuBar_collapsesReadoutOnConstrainedWidthOrHighFontScaleWhileKeepingStripAndTelemetry() {
        val wideLayout = resolveDesktopMenuStargateTelemetryLayout(menuBarWidth = 1024.dp, fontScale = 1.0f)
        assertTrue(wideLayout.showChevronStrip)
        assertTrue(wideLayout.showReadout)

        val constrainedWidthLayout = resolveDesktopMenuStargateTelemetryLayout(menuBarWidth = 840.dp, fontScale = 1.0f)
        assertTrue(constrainedWidthLayout.showChevronStrip)
        assertFalse(constrainedWidthLayout.showReadout)

        val highFontScaleLayout = resolveDesktopMenuStargateTelemetryLayout(menuBarWidth = 1024.dp, fontScale = 1.4f)
        assertTrue(highFontScaleLayout.showChevronStrip)
        assertFalse(highFontScaleLayout.showReadout)

        val stargatePalette = Palettes.byKey("stargate_sg1")
        var viewportWidth by mutableStateOf(1024.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = stargatePalette,
                    layout = LayoutPacks.STARGATE,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = 768.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                selectedDestination = NavDestination.WORLD,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        val stripAtNormalScale = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()
        assertEquals(10f, stripAtNormalScale.getUnclippedBoundsInRoot().height.value, 1f)
        val wideStripBounds = composeRule.onNodeWithTag("stargate_chevron_strip")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected stargate_chevron_strip rendered height >= 8.dp at 1024dp 1.0x, got ${wideStripBounds.height}",
            wideStripBounds.height >= 8.dp,
        )
        val _ = composeRule.onNodeWithTag("stargate_chevron_readout").assertIsDisplayed()

        // Narrower wide viewport hides readout first while keeping strip and telemetry controls
        composeRule.runOnUiThread { viewportWidth = 840.dp }
        composeRule.waitForIdle()
        val narrowStripBounds = composeRule.onNodeWithTag("stargate_chevron_strip")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected stargate_chevron_strip rendered height >= 8.dp at 840dp 1.0x, got ${narrowStripBounds.height}",
            narrowStripBounds.height >= 8.dp,
        )
        composeRule.onNodeWithTag("stargate_chevron_readout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_clock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()

        // Restoring 1024dp with elevated font scale also collapses readout while preserving telemetry
        composeRule.runOnUiThread {
            viewportWidth = 1024.dp
            fontScale = 1.5f
        }
        composeRule.waitForIdle()
        val stripAtHighScale = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()
        assertEquals(15f, stripAtHighScale.getUnclippedBoundsInRoot().height.value, 1f)
        val scaledStripBounds = composeRule.onNodeWithTag("stargate_chevron_strip")
            .assertIsDisplayed()
            .getBoundsInRoot()
        assertTrue(
            "Expected stargate_chevron_strip rendered height >= 8.dp at 1024dp 1.5x, got ${scaledStripBounds.height}",
            scaledStripBounds.height >= 8.dp,
        )
        composeRule.onNodeWithTag("stargate_chevron_readout").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_clock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
    }

    @Test
    fun nonStargateDesktopPacks_doNotRenderStargateChevronTelemetryOrLockBars() {
        val packs = listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
        )
        var currentPack by mutableStateOf(packs.first())
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = currentPack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Non-Stargate Desktop Body")
                    }
                }
            }
        }

        for (pack in packs) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("stargate_chevron_strip").assertDoesNotExist()
            composeRule.onNodeWithTag("stargate_chevron_readout").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_menu_bar_stargate_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_stargate_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_floater_pill_stargate_lock_inventory", useUnmergedTree = true).assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_floater_pill_stargate_lock_chat", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun stargateDesktopBarTacticalDividers_renderAtFourDpWithClearedSemanticsAcrossLtrRtlLightDarkAndHighContrast() {
        val darkPalette = Palettes.byKey("stargate_atlantis")
        val lightPalette = Palettes.ALL.first { it.light }
        var activePalette by mutableStateOf(darkPalette)
        var activeDirection by mutableStateOf(LayoutDirection.Ltr)
        var activeHighContrast by mutableStateOf(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides activeDirection) {
                LinkpointTheme(
                    palette = activePalette,
                    layout = LayoutPacks.STARGATE,
                    highContrastOverride = activeHighContrast,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.STARGATE_COMMAND,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = defaultDesktopFloaters(),
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        ) {
                            Text("Stargate Desktop Body")
                        }
                    }
                }
            }
        }

        val matrix = listOf(
            Triple(darkPalette, LayoutDirection.Ltr, false),
            Triple(darkPalette, LayoutDirection.Rtl, false),
            Triple(lightPalette, LayoutDirection.Ltr, false),
            Triple(lightPalette, LayoutDirection.Rtl, true),
            Triple(darkPalette, LayoutDirection.Ltr, true),
        )
        for ((palette, direction, highContrast) in matrix) {
            composeRule.runOnUiThread {
                activePalette = palette
                activeDirection = direction
                activeHighContrast = highContrast
            }
            composeRule.waitForIdle()
            for (tag in listOf("desktop_menu_bar_stargate_divider", "desktop_taskbar_stargate_divider")) {
                val node = composeRule.onNodeWithTag(tag)
                val bounds = node.assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "Expected $tag height ~4.dp for ${palette.key}/$direction/hc=$highContrast, got ${bounds.height}",
                    bounds.height in 3.5.dp..4.5.dp,
                )
                val config = node.fetchSemanticsNode().config
                assertNull("Expected cleared ContentDescription on $tag", config.getOrNull(SemanticsProperties.ContentDescription))
                assertNull("Expected cleared Text on $tag", config.getOrNull(SemanticsProperties.Text))
                assertNull("Expected cleared Role on $tag", config.getOrNull(SemanticsProperties.Role))
            }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun hoistedDesktopShortcuts_fireFromMenuBarDropdownAndTaskbarAndSuppressDuringInlineChat() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            composeRule.waitForIdle()

            // 1. Focus in DesktopMenuBar header: WAI-ARIA navigation still works and Ctrl+I toggles Inventory.
            val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
            val _ = fileHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = fileHeader.assertIsFocused()

            val _ = fileHeader.performKeyInput { pressKey(Key.DirectionRight) }
            composeRule.waitForIdle()
            val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
            val _ = editHeader.assertIsFocused()

            assertFalse(host.layoutState.value.panels["inventory"]?.open == true)
            val _ = editHeader.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I from menu header must open inventory floater",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // 2. Open DesktopMenuBar dropdown: Ctrl+I closes dropdown and toggles Inventory closed.
            val _ = fileHeader.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
            assertFalse(
                "Ctrl+I from open menu dropdown must toggle inventory floater closed",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // 3. Focus in DesktopTaskbar dock button: Ctrl+I toggles Inventory open again.
            val flyDockBtn = composeRule.onNodeWithTag("desktop_dock_btn_fly")
            val _ = flyDockBtn.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = flyDockBtn.assertIsFocused()
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I from taskbar dock button must open inventory floater",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // 4. Focus in DesktopInlineChatInput: Ctrl+I is suppressed and text entry remains unaffected.
            val chatInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
            val _ = chatInput.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            assertTrue(host.worldInput.textInputFocused)

            val _ = chatInput.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I must be suppressed while DesktopInlineChatInput is focused",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            chatInput.performTextInput("Hello")
            composeRule.waitForIdle()
            val _ = chatInput.assertTextContains("Hello", substring = true)
        } finally {
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun ctrlTabAndCtrlShiftTab_cycleDesktopFloatersInZOrderAndCycleNonWorldSplitPane() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    when (id) {
                        "world_3d" -> panel
                        "radar" -> panel.copy(open = true, minimised = false, stackIndex = 1)
                        "chat" -> panel.copy(open = true, minimised = false, stackIndex = 2)
                        "friends" -> panel.copy(open = true, minimised = true, stackIndex = 4)
                        "inventory" -> panel.copy(open = true, minimised = false, stackIndex = 3)
                        else -> panel.copy(open = false, minimised = false, stackIndex = 0)
                    }
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            composeRule.waitForIdle()

            // Initial highest non-minimized stackIndex is "inventory" (3).
            // Registry order of open non-minimized floaters: radar, chat, inventory (friends is minimized).
            val flyDockBtn = composeRule.onNodeWithTag("desktop_dock_btn_fly")
            val _ = flyDockBtn.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()

            // Ctrl+Tab -> focuses and raises "radar"
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertExists()
            val afterFirst = host.layoutState.value.panels
            assertTrue(
                "radar must be raised above chat and inventory",
                afterFirst.getValue("radar").stackIndex > afterFirst.getValue("chat").stackIndex &&
                    afterFirst.getValue("radar").stackIndex > afterFirst.getValue("inventory").stackIndex,
            )

            // Ctrl+Tab -> focuses and raises "chat"
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_active").assertExists()
            val afterSecond = host.layoutState.value.panels
            assertTrue(
                "chat must be raised above radar and inventory",
                afterSecond.getValue("chat").stackIndex > afterSecond.getValue("radar").stackIndex &&
                    afterSecond.getValue("chat").stackIndex > afterSecond.getValue("inventory").stackIndex,
            )

            // Ctrl+Shift+Tab -> cycles back to "radar"
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
                }
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_active").assertExists()

            // Navigate to non-world destination with switchable PersistentRadarMapPane (FRIENDS).
            host.setDesktopFloatersEnabled(false)
            composeRule.waitForIdle()
            val _ = host.requestAppNavigation(tab = "PEOPLE")
            composeRule.waitForIdle()
            // Pause autoAdvance before expanding the embedded radar/map side pane, which runs continuous animations.
            composeRule.mainClock.autoAdvance = false
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle").performClick()
            repeat(5) {
                composeRule.mainClock.advanceTimeBy(16L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            val headerTitle = composeRule.onNodeWithTag("persistent_pane_header_title")
            val bothChip = composeRule.onNodeWithTag("persistent_pane_mode_chip")
            val radarChip = composeRule.onNodeWithTag("persistent_pane_mode_radar")
            val mapChip = composeRule.onNodeWithTag("persistent_pane_mode_map")
            val _ = bothChip.performClick()
            repeat(3) {
                composeRule.mainClock.advanceTimeBy(16L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            val _ = headerTitle.assertTextEquals("RADAR · MAP")
            val _ = bothChip.assertTextEquals("Radar · Map")
            val _ = bothChip.assertIsSelected()
            val _ = radarChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()

            val _ = bothChip.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.mainClock.advanceTimeBy(50L)

            // Ctrl+Tab cycles BOTH -> RADAR
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.Tab) }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR")
            val _ = radarChip.assertIsSelected()
            val _ = bothChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()
            val _ = bothChip.assertTextEquals("Radar · Map")

            // Ctrl+Shift+Tab cycles RADAR -> BOTH
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.Tab) }
                }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR · MAP")
            val _ = bothChip.assertIsSelected()
            val _ = radarChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()

            // Ctrl+Shift+K cycles BOTH -> RADAR
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.ShiftLeft) { pressKey(Key.K) }
                }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR")
            val _ = radarChip.assertIsSelected()
            val _ = bothChip.assertIsNotSelected()
            val _ = mapChip.assertIsNotSelected()

            // Ctrl+Alt+K does not cycle the side pane or open Command Palette
            host.pendingWorldToolNavigation.value = null
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) {
                    withKeyDown(Key.AltLeft) { pressKey(Key.K) }
                }
            }
            composeRule.mainClock.advanceTimeBy(50L)
            val _ = headerTitle.assertTextEquals("RADAR")
            val _ = radarChip.assertIsSelected()
            assertNull(host.pendingWorldToolNavigation.value)

            // Ctrl+K opens Command Palette instead of cycling the persistent side pane
            val _ = bothChip.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.K) }
            }
            repeat(5) {
                composeRule.mainClock.advanceTimeBy(16L)
                org.robolectric.shadows.ShadowLooper.idleMainLooper()
            }
            assertEquals("COMMAND_PALETTE", host.pendingWorldToolNavigation.value?.second)
            val _ = composeRule.onNodeWithTag("stub_world_viewport").assertExists()
        } finally {
            composeRule.mainClock.autoAdvance = true
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    fun executeDesktopMenuAction_wiresMiniMapVoiceAboutAndDistinctBuildCommands() {
        val host = testHost()
        val session = host.session

        // Mini-map toggle updates host.miniMapState and only switches to WORLD when enabling.
        host.setMiniMapVisible(false)
        host.pendingTabNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleMiniMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertTrue(host.miniMapState.value.visible)
        assertEquals("WORLD", host.pendingTabNavigation.value?.second)

        host.pendingTabNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleMiniMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertFalse(host.miniMapState.value.visible)
        assertNull(host.pendingTabNavigation.value)

        // OpenVoice routes to VOICE_MIXER outside desktop floaters mode, and toggles the "voice" floater in desktop floaters mode.
        host.pendingWorldToolNavigation.value = null
        val toggledFloaters = mutableListOf<String>()
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenVoice,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = false,
        )
        assertEquals("VOICE_MIXER", host.pendingWorldToolNavigation.value?.second)
        assertTrue(toggledFloaters.isEmpty())

        host.pendingWorldToolNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenVoice,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = true,
        )
        assertEquals(listOf("voice"), toggledFloaters)
        assertNull(host.pendingWorldToolNavigation.value)

        // Non-floaters fallback for "voice" in navigateForDesktopFloater opens voice call UI.
        host.pendingWorldToolNavigation.value = null
        navigateForDesktopFloater(
            floaterId = "voice",
            host = host,
            onSelectDestination = {},
        )
        assertEquals("VOICE_MIXER", host.pendingWorldToolNavigation.value?.second)

        // Non-floaters fallback for "groups" selects NavDestination.GROUPS directly.
        val selectedDestinations = mutableListOf<NavDestination>()
        host.pendingTabNavigation.value = null
        host.pendingMoreNavigation.value = null
        navigateForDesktopFloater(
            floaterId = "groups",
            host = host,
            onSelectDestination = { selectedDestinations += it },
        )
        assertEquals(listOf(NavDestination.GROUPS), selectedDestinations)
        assertNull(host.pendingTabNavigation.value)
        assertNull(host.pendingMoreNavigation.value)

        // Non-floaters fallback for "notices" routes to MORE / NOTICES.
        selectedDestinations.clear()
        host.pendingTabNavigation.value = null
        host.pendingMoreNavigation.value = null
        navigateForDesktopFloater(
            floaterId = "notices",
            host = host,
            onSelectDestination = { selectedDestinations += it },
        )
        assertTrue(selectedDestinations.isEmpty())
        assertEquals("MORE", host.pendingTabNavigation.value?.second)
        assertEquals("NOTICES", host.pendingMoreNavigation.value?.second)

        host.pendingMoreNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenAbout,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals("HELP_GRID_STATUS", host.pendingMoreNavigation.value?.second)

        host.pendingMoreNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.OpenPreferences,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals("SETTINGS", host.pendingMoreNavigation.value?.second)

        // Distinct build commands are queued on host.pendingDesktopBuildCommand.
        val buildActionToCommand = listOf(
            DesktopMenuAction.ToggleBuildTools to DesktopBuildCommand.TOGGLE_BUILD_TOOLS,
            DesktopMenuAction.BuildModeFocus to DesktopBuildCommand.MODE_FOCUS,
            DesktopMenuAction.BuildModeMove to DesktopBuildCommand.MODE_MOVE,
            DesktopMenuAction.BuildModeRotate to DesktopBuildCommand.MODE_ROTATE,
            DesktopMenuAction.BuildModeStretch to DesktopBuildCommand.MODE_STRETCH,
        )
        for ((action, expectedCommand) in buildActionToCommand) {
            host.pendingDesktopBuildCommand.value = null
            executeDesktopMenuAction(
                action = action,
                host = host,
                session = session,
                onOpenAppearance = {},
                onSelectDestination = {},
                onToggleFloater = {},
            )
            assertEquals(expectedCommand, host.pendingDesktopBuildCommand.value?.command)
        }

        // Undo / Redo no-op without opening Build Studio when closed or empty.
        host.reportWorldTool("NONE")
        host.reportBuildUndoRedoAvailability(canUndo = false, canRedo = false)
        host.pendingDesktopBuildCommand.value = null
        host.pendingTabNavigation.value = null
        executeDesktopMenuAction(
            action = DesktopMenuAction.Undo,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertNull(host.pendingDesktopBuildCommand.value)
        assertNull(host.pendingTabNavigation.value)

        // Undo / Redo enqueue when Build Studio is open and history is available.
        host.reportWorldTool("BUILD_STUDIO")
        host.reportBuildUndoRedoAvailability(canUndo = true, canRedo = true)
        executeDesktopMenuAction(
            action = DesktopMenuAction.Undo,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals(DesktopBuildCommand.UNDO, host.pendingDesktopBuildCommand.value?.command)

        executeDesktopMenuAction(
            action = DesktopMenuAction.Redo,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = {},
            onToggleFloater = {},
        )
        assertEquals(DesktopBuildCommand.REDO, host.pendingDesktopBuildCommand.value?.command)

        // Cleanup shared host state.
        host.reportWorldTool("NONE")
        host.reportBuildUndoRedoAvailability(canUndo = false, canRedo = false)
        host.pendingDesktopBuildCommand.value = null
    }

    @Test
    fun executeDesktopMenuAction_toggleWorldMapTogglesFloaterInDesktopModeAndNavigatesOtherwise() {
        val host = testHost()
        val session = host.session
        val toggledFloaters = mutableListOf<String>()
        val selectedDestinations = mutableListOf<NavDestination>()

        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = true,
        )
        assertEquals(listOf("map"), toggledFloaters)
        assertTrue(selectedDestinations.isEmpty())

        toggledFloaters.clear()
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = false,
        )
        assertTrue(toggledFloaters.isEmpty())
        assertEquals(listOf(NavDestination.MAP), selectedDestinations)
    }

    @Test
    fun executeDesktopMenuAction_nonFloatersMoreActionsPreserveReturnDestination() {
        val host = testHost()
        val session = host.session

        val nonFloatersMoreActions = listOf(
            DesktopMenuAction.UploadAsset to "ASSET_UPLOAD",
            DesktopMenuAction.OpenAbout to "HELP_GRID_STATUS",
            DesktopMenuAction.OpenGestures to "GESTURES",
            DesktopMenuAction.OpenAreaSearch to "AREA_SEARCH",
            DesktopMenuAction.ShowKeyboardShortcuts to "CONTROLS",
            DesktopMenuAction.OpenPreferences to "SETTINGS",
            DesktopMenuAction.OpenDiagnostics to "DIAGNOSTICS",
            DesktopMenuAction.OpenCache to "CACHE",
        )
        for ((action, expectedMoreScreen) in nonFloatersMoreActions) {
            host.pendingTabNavigation.value = null
            host.pendingTabReturnPreserve.value = null
            host.pendingMoreNavigation.value = null
            executeDesktopMenuAction(
                action = action,
                host = host,
                session = session,
                onOpenAppearance = {},
                onSelectDestination = {},
                onToggleFloater = {},
                isDesktopFloatersMode = false,
            )
            val tabReq = host.pendingTabNavigation.value
            assertNotNull("Expected tab navigation for $action", tabReq)
            assertEquals("MORE", tabReq?.second)
            assertEquals(expectedMoreScreen, host.pendingMoreNavigation.value?.second)
            assertEquals(
                "Non-floaters $action must preserve returnDestination",
                tabReq?.first,
                host.pendingTabReturnPreserve.value,
            )
        }

        host.pendingTabNavigation.value = null
        host.pendingTabReturnPreserve.value = null
        host.pendingMoreNavigation.value = null
    }

    @Test
    fun executeDesktopMenuAction_toggleWorldMapTogglesFloaterInDesktopFloatersModeAndNavigatesOtherwise() {
        val host = testHost()
        val session = host.session
        val toggledFloaters = mutableListOf<String>()
        val selectedDestinations = mutableListOf<NavDestination>()

        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = true,
        )
        assertEquals(listOf("map"), toggledFloaters)
        assertTrue(selectedDestinations.isEmpty())

        toggledFloaters.clear()
        executeDesktopMenuAction(
            action = DesktopMenuAction.ToggleWorldMap,
            host = host,
            session = session,
            onOpenAppearance = {},
            onSelectDestination = { selectedDestinations += it },
            onToggleFloater = { toggledFloaters += it },
            isDesktopFloatersMode = false,
        )
        assertTrue(toggledFloaters.isEmpty())
        assertEquals(listOf(NavDestination.MAP), selectedDestinations)
    }

    @Test
    fun desktopMenuBarAndTaskbar_gateEditUndoRedoAndHighlightActiveMiniAndInvDockButtons() {
        val invokedActions = mutableListOf<DesktopMenuAction>()
        var canUndo by mutableStateOf(false)
        var canRedo by mutableStateOf(false)
        val openInvFloaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val activeIds = resolveDesktopDockActiveIds(
            isFlying = false,
            isSeated = false,
            isGroundSitting = false,
            aoEnabled = false,
            miniMapVisible = true,
            desktopModeEnabled = true,
            desktopFloaters = openInvFloaters,
            destination = NavDestination.WORLD,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = openInvFloaters,
                                dockButtons = defaultDesktopDockButtons(activeIds = activeIds),
                                canUndoBuild = canUndo,
                                canRedoBuild = canRedo,
                                clockText = "14:25",
                                onMenuAction = { invokedActions += it },
                            ),
                        ),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Active MINI and INV dock buttons render with bold label weight; inactive SNAP stays Medium.
        val miniStyle = readTextStyle(composeRule.onNodeWithTag("desktop_dock_btn_mini"), "mini")
        val invStyle = readTextStyle(composeRule.onNodeWithTag("desktop_dock_btn_inv"), "inv")
        val snapStyle = readTextStyle(composeRule.onNodeWithTag("desktop_dock_btn_snap"), "snap")
        assertEquals(FontWeight.Bold, miniStyle.fontWeight)
        assertEquals(FontWeight.Bold, invStyle.fontWeight)
        assertEquals(FontWeight.Medium, snapStyle.fontWeight)

        // Edit menu gates Undo and Redo as disabled when no build history is available.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_edit").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsNotEnabled()

        // Enabling build history enables Undo and Redo and dispatches their actions.
        canUndo = true
        canRedo = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_redo").assertIsEnabled()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_edit_undo").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.Undo), invokedActions)
    }

    @Test
    fun win95DesktopShell_rendersTelemetryStripAndStartButtonWithoutOverflow() {
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var viewportWidthDp by mutableStateOf(1024.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = viewportWidthDp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Parity Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Desktop win95_start_button opens Start menu popup, where More hub selects NavDestination.MORE
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.MORE, selectedDestination)

        // Win95 desktop mode routes through DesktopWorkspaceShell with a single DesktopMenuBar,
        // DesktopTaskbar + win95_start_button + sunken taskbar clock tray, and no outer Win95 titlebar.
        composeRule.onNodeWithTag("shell_win95_root").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("shell_win95_titlebar_icon").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertTextContains("L$ 2,500")
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertTextContains("Ahern [G]")
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertTextContains("60 FPS")
        composeRule.onNodeWithTag("desktop_status_clock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_tray").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_text", useUnmergedTree = true).assertTextContains("14:25")
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_balance_button").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_appearance_button").assertDoesNotExist()

        val menuButtonsBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        val telemetryBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip (${telemetryBounds.left}) must sit to the right of menu buttons (${menuButtonsBounds.right})",
            telemetryBounds.left >= menuButtonsBounds.right - 1.dp,
        )
        assertTrue(
            "Telemetry strip must not overflow 1024.dp viewport (right=${telemetryBounds.right})",
            telemetryBounds.right <= 1024.dp,
        )

        // Narrow desktop viewport (840dp): menu buttons remain visible while telemetry strip stays within bounds
        composeRule.runOnIdle { viewportWidthDp = 840.dp }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("topbar_sound_button").assertDoesNotExist()
        val narrowTelemetryBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()
        assertTrue(
            "Telemetry strip must not overflow 840.dp viewport (right=${narrowTelemetryBounds.right})",
            narrowTelemetryBounds.right <= 840.dp,
        )
    }

    @Test
    fun win95StartButtonDoesNotDoubleFireAudioWhenSelectDestinationEmitsTabSwitch() {
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.WIN95_CLASSIC,
                            state = makeDesktopState(
                                isWide = true,
                                selectedDestination = selectedDestination,
                                onSelectDestination = { destination ->
                                    selectedDestination = destination
                                    capturedSounds += UiInteractionSound.TAB_SWITCH
                                },
                                desktopChrome = DesktopChromeState(enabled = true),
                            ),
                        ) {
                            Text("Win95 Desktop Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
        composeRule.waitForIdle()
        capturedSounds.clear()

        val _ = composeRule.onNodeWithTag("win95_start_menu_item_more").performClick()
        composeRule.waitForIdle()

        assertEquals(NavDestination.MORE, selectedDestination)
        assertEquals(listOf(UiInteractionSound.TAB_SWITCH), capturedSounds)
    }

    @Test
    fun win95DesktopModeWithRetroOsPaintsMenuBarAndTaskbarWithPrimarySurface() {
        var resolvedSurface = Color.Unspecified
        var resolvedSurfaceContainer = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("retro_os"),
                layout = LayoutPacks.WIN95,
            ) {
                resolvedSurface = MaterialTheme.colorScheme.surface
                resolvedSurfaceContainer = MaterialTheme.colorScheme.surfaceContainer
                rootView = LocalView.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Retro OS Win95 Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertNotEquals(
            "retro_os must distinguish primary surface (#C3C7CB) from surfaceContainer (#D6D3CE)",
            resolvedSurface,
            resolvedSurfaceContainer,
        )

        val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val menuButtonsBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        val telemetryBounds = composeRule.onNodeWithTag("desktop_menu_status_strip").getUnclippedBoundsInRoot()
        val menuBarBounds = menuBarNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected unoccupied gap between menu buttons (${menuButtonsBounds.right}) and telemetry strip (${telemetryBounds.left})",
            telemetryBounds.left - menuButtonsBounds.right >= 16.dp,
        )

        val menuBarBitmap = captureNodeBitmap(rootView, "desktop_menu_bar")
        val gapFraction = ((menuButtonsBounds.right + telemetryBounds.left) / 2f - menuBarBounds.left) / menuBarBounds.width
        val sampleX = (menuBarBitmap.width * gapFraction).roundToInt().coerceIn(4, menuBarBitmap.width - 5)
        val sampleY = (menuBarBitmap.height / 2).coerceIn(4, menuBarBitmap.height - 5)
        val menuBarBackdropColor = Color(menuBarBitmap.getPixel(sampleX, sampleY))
        assertEquals(
            "Retro OS Win95 DesktopMenuBar backdrop must paint cs.surface (#C3C7CB) instead of cs.surfaceContainer (#D6D3CE)",
            resolvedSurface.toArgb(),
            menuBarBackdropColor.toArgb(),
        )
        assertNotEquals(
            "Retro OS Win95 DesktopMenuBar backdrop must not fall back to cs.surfaceContainer",
            resolvedSurfaceContainer.toArgb(),
            menuBarBackdropColor.toArgb(),
        )

        val taskbarBitmap = captureNodeBitmap(rootView, "desktop_taskbar")
        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        assertTrue("Expected taskbar bitmap width > 0 (bounds=$taskbarBounds)", taskbarBitmap.width > 16)
        val taskbarSampleX = (taskbarBitmap.width / 2).coerceIn(4, taskbarBitmap.width - 5)
        val taskbarSampleY = (taskbarBitmap.height - 6).coerceIn(4, taskbarBitmap.height - 5)
        val taskbarBackdropColor = Color(taskbarBitmap.getPixel(taskbarSampleX, taskbarSampleY))
        assertEquals(
            "Retro OS Win95 DesktopTaskbar backdrop must paint cs.surface (#C3C7CB)",
            resolvedSurface.toArgb(),
            taskbarBackdropColor.toArgb(),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_keyboardNavigationAndActivationEmitExpectedAudioCuesWithoutPointerDuplicates() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        val dispatchedActions = mutableListOf<DesktopMenuAction>()
        val toggledFloaters = mutableListOf<String>()
        var inputModeManager: InputModeManager? = null
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false)
                else -> floater.copy(isOpen = false, isMinimized = false)
            }
        }

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                    onMenuAction = { dispatchedActions += it },
                                    onToggleFloater = { toggledFloaters += it },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // 1. Pointer click on File header opens File dropdown -> single BUTTON_TAP
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // 2. Dropdown keyboard traversal, no-op silence, menu switching, and Escape close
        capturedSounds.clear()
        val fileDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file")
        // MoveHome on first item is a no-op -> silent
        val _ = fileDropdown.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertTrue("MoveHome on first dropdown item must stay silent", capturedSounds.isEmpty())

        // DirectionDown -> SELECTION_TICK, MoveEnd -> SELECTION_TICK, MoveEnd again -> silent
        val _ = fileDropdown.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val _ = fileDropdown.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        val _ = fileDropdown.performKeyInput { pressKey(Key.MoveEnd) }
        composeRule.waitForIdle()
        assertEquals(
            listOf(UiInteractionSound.SELECTION_TICK, UiInteractionSound.SELECTION_TICK),
            capturedSounds,
        )

        // DirectionRight switches open dropdown from File to Edit -> BUTTON_TAP
        capturedSounds.clear()
        val _ = fileDropdown.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), capturedSounds)

        // Escape closes Edit dropdown -> DRAWER_CLOSE and restores focus to Edit header
        capturedSounds.clear()
        val editDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_edit")
        val _ = editDropdown.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)

        // 3. Header keyboard traversal (focus restored to Edit header)
        val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
        val _ = editHeader.assertIsFocused()

        // Escape when no menu is open -> silent
        capturedSounds.clear()
        val _ = editHeader.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertTrue("Escape with no open menu must stay silent", capturedSounds.isEmpty())

        // DirectionLeft moves header focus from Edit to File -> SELECTION_TICK
        val _ = editHeader.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // MoveHome at index 0 is a no-op -> silent
        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
        val _ = fileHeader.assertIsFocused()
        capturedSounds.clear()
        val _ = fileHeader.performKeyInput { pressKey(Key.MoveHome) }
        composeRule.waitForIdle()
        assertTrue("MoveHome at index 0 must stay silent", capturedSounds.isEmpty())

        // Enter opens File dropdown (BUTTON_TAP), then Enter activates UploadAsset (suppressed because downstream More modal owns audio)
        capturedSounds.clear()
        val _ = fileHeader.performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.UploadAsset), dispatchedActions)
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP),
            capturedSounds,
        )

        // 4. Pointer click on View header + open inventory item -> single BUTTON_TAP + single TOGGLE_OFF
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory"), toggledFloaters)
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.TOGGLE_OFF),
            capturedSounds,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_rtlKeyboardNavigationMatchesVisualMenuOrder() {
        val floaters = defaultDesktopFloaters()
        var inputModeManager: InputModeManager? = null

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Confirm File is visually to the right of Edit in RTL.
        val fileBounds = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
        val editBounds = composeRule.onNodeWithTag("desktop_menu_header_edit").getUnclippedBoundsInRoot()
        assertTrue(
            "In RTL, File header ($fileBounds) must be visually to the right of Edit header ($editBounds)",
            fileBounds.left > editBounds.left,
        )

        // Open File dropdown and verify DirectionLeft moves to Edit and DirectionRight moves back to File.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            pressKey(Key.DirectionLeft)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").performKeyInput {
            pressKey(Key.DirectionRight)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // Escape restores focus to File header; DirectionLeft focuses Edit and DirectionRight returns to File.
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
        val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
        val _ = fileHeader.assertIsFocused()

        val _ = fileHeader.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        val _ = editHeader.assertIsFocused()

        val _ = editHeader.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = fileHeader.assertIsFocused()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun desktopTaskbarPillsAndDockButtonsEmitModeAwareSemanticAudioCues() {
        val capturedSounds = mutableListOf<UiInteractionSound>()
        var splitMode by mutableStateOf(SplitCockpitMode.DESKTOP_FLOATERS)
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    Box(Modifier.size(width = 1280.dp, height = 768.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                splitMode = splitMode,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    floaters = floaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        capturedSounds.clear()

        // In DESKTOP_FLOATERS mode: focused pill -> DRAWER_CLOSE, open unfocused -> SELECTION_TICK, minimized -> DRAWER_OPEN
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                UiInteractionSound.DRAWER_CLOSE,
                UiInteractionSound.SELECTION_TICK,
                UiInteractionSound.DRAWER_OPEN,
            ),
            capturedSounds,
        )

        // Dock buttons: HOME -> BUTTON_TAP, SNAP/AO/SUN -> silent, FLY -> TOGGLE_ON
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_home").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_snap").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_ao").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_sun").performClick()
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.TOGGLE_ON),
            capturedSounds,
        )

        // Outside DESKTOP_FLOATERS mode: unfocused/minimized destination pills stay silent, focused pill still emits DRAWER_CLOSE
        composeRule.runOnIdle { splitMode = SplitCockpitMode.WIDE_HORIZONTAL }
        composeRule.waitForIdle()
        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_chat_unfocused").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), capturedSounds)
    }

    @Test
    fun allTwentyOneLayoutPacksRenderDesktopBarsAndBarControlsWithAndWithoutGlassEffects() {
        assertEquals(21, LayoutPacks.ALL.size)

        var activePack by mutableStateOf(LayoutPacks.ALL.first())
        var glassEnabled by mutableStateOf(true)
        var camHudActive by mutableStateOf(true)
        val clickedPills = mutableListOf<String>()
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        val sentMessages = mutableListOf<String>()

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons(activeIds = setOf(DesktopDockButtonId.FLY))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopWorkspaceShell(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = floaters,
                                    camHudActive = camHudActive,
                                    dockButtons = dockButtons,
                                    onSendNearbyChat = {
                                        sentMessages += it
                                        SlashCommandDispatchResult.ChatSent
                                    },
                                    onFloaterPillClick = { clickedPills += it },
                                    onToggleCamHud = { camHudActive = !camHudActive },
                                    onDockButtonClick = { clickedDockButtons += it },
                                ),
                            ),
                        ) {
                            Text("21-Pack Desktop Surface Treatment Parity")
                        }
                    }
                }
            }
        }

        val interactiveSpotCheckPacks = setOf(
            "liquid_glass",
            "polished",
            "orbital",
            "psp_xmb",
            "mac_aqua",
            "frutiger_aero",
            "win95",
            "skeuomorph",
        )

        for (pack in LayoutPacks.ALL) {
            val isSharpBevel = LookResolver.isSharpBevel(pack)
            val adaptation = requireNotNull(Palettes.ALL.first().desktopAdaptation)
            val expectedMenuHeight = LookResolver.resolveDesktopMenuBarChrome(adaptation, isSharpBevel).height
            val expectedTaskbarHeight = LookResolver.resolveDesktopTaskbarChrome(adaptation, isSharpBevel).height

            for (glass in listOf(true, false)) {
                composeRule.runOnIdle {
                    activePack = pack
                    glassEnabled = glass
                }
                composeRule.waitForIdle()

                val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
                val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed().getUnclippedBoundsInRoot()
                assertTrue(
                    "Pack ${pack.key} (glass=$glass) menu bar height (${menuBounds.height}) must be >= $expectedMenuHeight",
                    menuBounds.height >= expectedMenuHeight - 1.dp,
                )
                assertTrue(
                    "Pack ${pack.key} (glass=$glass) taskbar height (${taskbarBounds.height}) must be >= $expectedTaskbarHeight",
                    taskbarBounds.height >= expectedTaskbarHeight - 1.dp,
                )

                val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsDisplayed()

                if (glass && pack.key in interactiveSpotCheckPacks) {
                    val prevPills = clickedPills.size
                    val prevDock = clickedDockButtons.size
                    val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").performClick()
                    val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly").performClick()
                    composeRule.waitForIdle()
                    assertEquals("Pack ${pack.key} pill click must fire", prevPills + 1, clickedPills.size)
                    assertEquals("Pack ${pack.key} dock click must fire", prevDock + 1, clickedDockButtons.size)
                }
            }
        }
    }

    @Test
    fun win95SharpBevelDesktopChrome_resolvesSquareIndicatorsDropdownItemsAndTelemetryStrip() {
        val win95Palette = Palettes.byKey("win95_classic")

        fun resolveLook(pack: app.linkpoint.viewer.theme.LayoutPack): app.linkpoint.viewer.theme.ResolvedLook {
            val cs = buildLinkpointColorScheme(win95Palette, pack)
            val extra = buildLinkpointExtraColors(win95Palette, pack, cs)
            return LookResolver.resolve(pack, cs, extra, win95Palette.effects, win95Palette.desktopAdaptation)
        }

        val win95Look = resolveLook(LayoutPacks.WIN95)
        val winampLook = resolveLook(LayoutPacks.WINAMP)
        val brutalistLook = resolveLook(LayoutPacks.BRUTALIST)
        val polishedLook = resolveLook(LayoutPacks.POLISHED)
        val skeuoLook = resolveLook(LayoutPacks.SKEUOMORPH)
        val aeroLook = resolveLook(LayoutPacks.FRUTIGER_AERO)
        val stargatePalette = Palettes.byKey("stargate_sg1")
        val stargateCs = buildLinkpointColorScheme(stargatePalette, LayoutPacks.STARGATE)
        val stargateExtra = buildLinkpointExtraColors(stargatePalette, LayoutPacks.STARGATE, stargateCs)
        val stargateLook = LookResolver.resolve(
            LayoutPacks.STARGATE,
            stargateCs,
            stargateExtra,
            stargatePalette.effects,
            stargatePalette.desktopAdaptation,
        )
        val cyberpunkPalette = Palettes.byKey("vaporwave")
        val cyberpunkCs = buildLinkpointColorScheme(cyberpunkPalette, LayoutPacks.CYBERPUNK)
        val cyberpunkExtra = buildLinkpointExtraColors(cyberpunkPalette, LayoutPacks.CYBERPUNK, cyberpunkCs)
        val cyberpunkLook = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            cyberpunkCs,
            cyberpunkExtra,
            cyberpunkPalette.effects,
            cyberpunkPalette.desktopAdaptation,
        )

        // Taskbar focus indicator shape: RectangleShape for sharp bevel (WIN95, WINAMP) & sharp box (BRUTALIST), CircleShape for rounded packs, CutCornerShape for chamfer packs
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(win95Look))
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(winampLook))
        assertEquals(RectangleShape, resolveDesktopTaskbarFocusIndicatorShape(brutalistLook))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(polishedLook))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(skeuoLook))
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(aeroLook))
        assertEquals(CutCornerShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(stargateLook))
        assertEquals(cyberpunkChamferShape(2.dp), resolveDesktopTaskbarFocusIndicatorShape(cyberpunkLook))

        // Dropdown menu item shape: RectangleShape for sharp bevel packs, CutCornerShape for chamfer packs, RoundedCornerShape for rounded packs
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(win95Look))
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(winampLook))
        assertTrue(resolveDesktopDropdownMenuItemShape(polishedLook) is androidx.compose.foundation.shape.RoundedCornerShape)
        assertTrue(resolveDesktopDropdownMenuItemShape(skeuoLook) is androidx.compose.foundation.shape.RoundedCornerShape)
        assertEquals(
            CutCornerShape(stargateLook.desktopAdaptation.menuBar.dropdownRadius),
            resolveDesktopDropdownMenuItemShape(stargateLook),
        )
        assertEquals(
            cyberpunkChamferShape(cyberpunkLook.desktopAdaptation.menuBar.dropdownRadius),
            resolveDesktopDropdownMenuItemShape(cyberpunkLook),
        )

        // Win95 desktop mode routes through DesktopWorkspaceShell and renders desktop_menu_bar + desktop_menu_status_strip
        var desktopModeEnabled by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(
                palette = win95Palette,
                layout = LayoutPacks.WIN95,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.WIN95_CLASSIC,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = desktopModeEnabled,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Text("Win95 Desktop Telemetry Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_win95_top_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_region").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_fps").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_status_clock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("win95_taskbar_clock_tray").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("win95_start_button").assertIsDisplayed()

        // Compact / non-desktop mode omits desktop_menu_bar and desktop_menu_status_strip so Win95MenuBarStrip behavior stays unchanged
        composeRule.runOnIdle { desktopModeEnabled = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_bar").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_status_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("shell_win95_top_bar").assertIsDisplayed()
    }

    @Test
    fun artDecoDesktopChrome_appliesMenuBarTokensAndSharpRuleFocusIndicator() {
        val decoPalette = Palettes.byKey("deco")
        val decoCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.RULE_RAIL)
        val decoExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.RULE_RAIL, decoCs)
        val decoLook = LookResolver.resolve(
            LayoutPacks.RULE_RAIL,
            decoCs,
            decoExtra,
            decoPalette.effects,
            decoPalette.desktopAdaptation,
        )

        assertEquals(
            "Art Deco (RULE_RAIL) sharp CardStyle.RULE must use RectangleShape focus indicator",
            RectangleShape,
            resolveDesktopTaskbarFocusIndicatorShape(decoLook),
        )

        // Verify pure label transform and resolved menu bar chrome helpers
        assertEquals("FILE", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.UPPERCASE))
        assertEquals("file", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.LOWERCASE))
        assertEquals("File", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.NONE))
        val resolvedMenuBar = LookResolver.resolveDesktopMenuBarChrome(decoLook.desktopAdaptation)
        assertEquals(11.sp, resolvedMenuBar.fontSize)
        assertEquals(0.18f, resolvedMenuBar.letterSpacingEm, 0.0001f)

        val pressCs = buildLinkpointColorScheme(decoPalette, LayoutPacks.PRESS)
        val pressExtra = buildLinkpointExtraColors(decoPalette, LayoutPacks.PRESS, pressCs)
        val pressLook = LookResolver.resolve(
            LayoutPacks.PRESS,
            pressCs,
            pressExtra,
            decoPalette.effects,
            decoPalette.desktopAdaptation,
        )
        assertEquals(
            "Press (CardStyle.QUIET + CornerProfile.SHARP) must use RoundedCornerShape(2.dp) focus indicator",
            RoundedCornerShape(2.dp),
            resolveDesktopTaskbarFocusIndicatorShape(pressLook),
        )

        // Non-sharp or non-BOX/BEVEL/RULE/QUIET/CHAMFER layouts retain CircleShape
        val nonSharpOrNonRulePacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.PIP_BOY,
            LayoutPacks.LCARS,
        )
        nonSharpOrNonRulePacks.forEach { pack ->
            val cs = buildLinkpointColorScheme(decoPalette, pack)
            val extra = buildLinkpointExtraColors(decoPalette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra, decoPalette.effects, decoPalette.desktopAdaptation)
            assertEquals(
                "Pack ${pack.key} must retain CircleShape focus indicator",
                CircleShape,
                resolveDesktopTaskbarFocusIndicatorShape(look),
            )
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = makeDesktopState())
                }
            }
        }
        composeRule.waitForIdle()

        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = fileHeader.assertTextEquals("FILE")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertTextEquals("VIEW")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").assertTextEquals("WORLD")

        val fileStyle = readTextStyle(fileHeader, "Art Deco File menu header")
        assertEquals(11.sp, fileStyle.fontSize)
        assertEquals(0.18.em, fileStyle.letterSpacing)
    }

    @Test
    fun artDecoTaskbarDockButtons_applyUppercaseTransformTrackingAndCleanOverflowAt1000And1024Dp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val decoPalette = Palettes.byKey("deco")
        val defaultPalette = Palettes.byKey("ink")
        var useArtDeco by mutableStateOf(true)
        var viewportWidthDp by mutableStateOf(1000.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = if (useArtDeco) decoPalette else defaultPalette,
                layout = if (useArtDeco) LayoutPacks.RULE_RAIL else LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = viewportWidthDp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = defaultDesktopFloaters().map { floater ->
                                    if (floater.id == "chat") floater.copy(isOpen = true, isFocused = true) else floater
                                },
                                dockButtons = defaultDesktopDockButtons(
                                    activeIds = setOf(DesktopDockButtonId.FLY, DesktopDockButtonId.INV),
                                ),
                                camHudActive = true,
                            ),
                        ),
                    )
                }
            }
        }

        for (width in listOf(1000.dp, 1024.dp)) {
            composeRule.runOnIdle { viewportWidthDp = width }
            composeRule.waitForIdle()

            val stripNode = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").assertIsDisplayed()
            val stripBounds = stripNode.getBoundsInRoot()

            for (dockId in DesktopDockButtonId.DEFAULT_DOCK_IDS) {
                val tag = "desktop_dock_btn_${dockId.id}"
                val node = composeRule.onNodeWithTag(tag)
                val _ = node.assertExists()
                val _ = node.performScrollTo()
                composeRule.waitForIdle()
                val _ = node.assertIsDisplayed()

                val rawLabel = context.getString(dockId.labelRes)
                val expectedLabel = LookResolver.applyDesktopTextTransform(rawLabel, DesktopTextTransform.UPPERCASE)
                val _ = node.assertTextEquals(expectedLabel)
                val _ = node.assertContentDescriptionEquals(context.getString(dockId.contentDescriptionRes))

                val layoutResults = mutableListOf<TextLayoutResult>()
                val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
                assertTrue("Expected GetTextLayoutResult action on $tag at $width", action?.invoke(layoutResults) == true)
                assertTrue("Expected TextLayoutResult on $tag at $width", layoutResults.isNotEmpty())
                val layoutResult = layoutResults.first()
                assertEquals(
                    "Art Deco dock button $tag must apply 0.18.em letterSpacing at $width",
                    0.18.em,
                    layoutResult.layoutInput.style.letterSpacing,
                )
                assertEquals(
                    "Art Deco dock button $tag must remain single-line at $width",
                    1,
                    layoutResult.lineCount,
                )
                assertFalse(
                    "Art Deco dock button $tag must not ellipsize label at $width",
                    layoutResult.isLineEllipsized(0),
                )

                val bounds = node.getBoundsInRoot()
                assertTrue("Art Deco dock button $tag width must be positive at $width", bounds.width > 0.dp)
                assertTrue(
                    "Art Deco dock button $tag height (${bounds.height}) must be >= 48.dp at $width",
                    bounds.height >= 48.dp,
                )
                assertTrue(
                    "Art Deco dock button $tag must not clip vertically inside dock strip at $width",
                    bounds.top >= stripBounds.top - 1.dp && bounds.bottom <= stripBounds.bottom + 1.dp,
                )
            }
        }

        // Non-Art-Deco pack keeps default dock button label styling without Art Deco tracking override.
        composeRule.runOnIdle { useArtDeco = false }
        composeRule.waitForIdle()

        val defaultFly = composeRule.onNodeWithTag("desktop_dock_btn_fly").assertIsDisplayed()
        val _ = defaultFly.assertTextEquals(context.getString(DesktopDockButtonId.FLY.labelRes))
        val defaultFlyStyle = readTextStyle(defaultFly, "Default pack Fly dock button")
        assertNotEquals(
            "Default pack dock button must not inherit Art Deco 0.18.em letterSpacing",
            0.18.em,
            defaultFlyStyle.letterSpacing,
        )
    }

    @Test
    fun desktopMenuBar_appliesNoneAndLowercaseMenuBarTokensByPalette() {
        val paperPalette = Palettes.byKey("paper")
        val metroPalette = Palettes.byKey("metro")
        var useMetro by mutableStateOf(false)

        composeRule.setContent {
            val activePalette = if (useMetro) metroPalette else paperPalette
            val activeLayout = if (useMetro) LayoutPacks.METRO else CanonicalLayoutPacks.COMPACT
            LinkpointTheme(
                palette = activePalette,
                layout = activeLayout,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = makeDesktopState())
                }
            }
        }
        composeRule.waitForIdle()

        // paper palette uses DesktopTextTransform.NONE with 11.sp and 0.08.em tracking
        val paperFileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = paperFileHeader.assertTextEquals("File")
        val paperStyle = readTextStyle(paperFileHeader, "Paper File menu header")
        assertEquals(11.sp, paperStyle.fontSize)
        assertEquals(0.08.em, paperStyle.letterSpacing)

        // metro palette uses DesktopTextTransform.LOWERCASE with 11.sp and 0.02.em tracking
        useMetro = true
        composeRule.waitForIdle()

        val metroFileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = metroFileHeader.assertTextEquals("file")
        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").assertTextEquals("world")
        val metroStyle = readTextStyle(metroFileHeader, "Metro File menu header")
        assertEquals(11.sp, metroStyle.fontSize)
        assertEquals(0.02.em, metroStyle.letterSpacing)
    }

    @Test
    fun chamferedDesktopChrome_resolvesCutCornerShapesAndRendersAcrossStargateCyberpunkSharpAndRoundedPacks() {
        val basePalette = Palettes.byKey("ink")

        fun resolveLookFor(pack: app.linkpoint.viewer.theme.LayoutPack): app.linkpoint.viewer.theme.ResolvedLook {
            val cs = buildLinkpointColorScheme(basePalette, pack)
            val extra = buildLinkpointExtraColors(basePalette, pack, cs)
            return LookResolver.resolve(pack, cs, extra, basePalette.effects, pack.desktopAdaptation)
        }

        val stargateLook = resolveLookFor(LayoutPacks.STARGATE)
        val cyberpunkLook = resolveLookFor(CanonicalLayoutPacks.CYBERPUNK)
        val win95Look = resolveLookFor(LayoutPacks.WIN95)
        val polishedLook = resolveLookFor(LayoutPacks.POLISHED)

        // Dropdown menu item shape resolves two-corner cyberpunkChamferShape for Cyberpunk, four-corner CutCornerShape for Stargate, RectangleShape for sharp bevel, RoundedCornerShape for rounded
        assertEquals(CutCornerShape(6.dp), resolveDesktopDropdownMenuItemShape(stargateLook))
        assertEquals(cyberpunkChamferShape(10.dp), resolveDesktopDropdownMenuItemShape(cyberpunkLook))
        assertEquals(RectangleShape, resolveDesktopDropdownMenuItemShape(win95Look))
        assertTrue(resolveDesktopDropdownMenuItemShape(polishedLook) is RoundedCornerShape)

        // Menu bar & taskbar chrome resolvers match ChamferMode
        val stargateMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = stargateLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargateLook),
            isChamfer = stargateLook.look.card == CardStyle.CHAMFER,
            chamferMode = stargateLook.chamferMode,
        )
        assertEquals(CutCornerShape(4.dp), stargateMenu.controlShape)
        assertEquals(CutCornerShape(6.dp), stargateMenu.dropdownShape)

        val stargateTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = stargateLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargateLook),
            isChamfer = stargateLook.look.card == CardStyle.CHAMFER,
            chamferMode = stargateLook.chamferMode,
        )
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.buttonShape)
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.quickChatShape)

        val cyberpunkMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkMenu.controlShape)
        assertEquals(cyberpunkChamferShape(10.dp), cyberpunkMenu.dropdownShape)

        val cyberpunkTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkTaskbar.buttonShape)
        assertEquals(cyberpunkChamferShape(8.dp), cyberpunkTaskbar.quickChatShape)

        // Render full DesktopMenuBar (with open dropdown) and DesktopTaskbar across Stargate, Cyberpunk, Win95, and Polished
        var activePack by mutableStateOf(LayoutPacks.STARGATE)
        composeRule.setContent {
            LinkpointTheme(
                palette = basePalette,
                layout = activePack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(),
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                    DesktopTaskbar(
                        state = makeDesktopState(),
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
            }
        }

        val packs = listOf(
            LayoutPacks.STARGATE,
            CanonicalLayoutPacks.CYBERPUNK,
            LayoutPacks.WIN95,
            LayoutPacks.POLISHED,
        )
        for (pack in packs) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuDropdownFallbackRespectsLiveShortcutGatingState() {
        val dispatched = mutableListOf<DesktopMenuAction>()
        var gating by mutableStateOf(
            DesktopShortcutGatingState(
                textInputFocused = false,
                hasOpenShellModal = false,
                hasOpenWorldOverlay = true,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                onMenuAction = { dispatched += it },
                                shortcutGating = gating,
                                onPreviewShortcutKeyEvent = null,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file")
        val _ = dropdown.assertIsDisplayed()

        // 1. World overlay open -> fallback must suppress Ctrl+Q, Ctrl+Shift+H, and Ctrl+M.
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.H) }
            }
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
        }
        composeRule.waitForIdle()
        assertTrue("World overlay must suppress fallback shortcuts", dispatched.isEmpty())
        val _ = dropdown.assertIsDisplayed()

        // 2. Shell modal open -> fallback must suppress shortcuts.
        gating = DesktopShortcutGatingState(
            textInputFocused = false,
            hasOpenShellModal = true,
            hasOpenWorldOverlay = false,
        )
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
        }
        composeRule.waitForIdle()
        assertTrue("Shell modal must suppress fallback shortcuts", dispatched.isEmpty())
        val _ = dropdown.assertIsDisplayed()

        // 3. Text input focused -> fallback must suppress shortcuts.
        gating = DesktopShortcutGatingState(
            textInputFocused = true,
            hasOpenShellModal = false,
            hasOpenWorldOverlay = false,
        )
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.H) }
            }
        }
        composeRule.waitForIdle()
        assertTrue("Focused text input must suppress fallback shortcuts", dispatched.isEmpty())
        val _ = dropdown.assertIsDisplayed()

        // 4. Clearing all gates restores fallback shortcut dispatch and closes the dropdown.
        gating = DesktopShortcutGatingState()
        composeRule.waitForIdle()
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) }
        }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.Logout), dispatched)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            withKeyDown(Key.CtrlLeft) {
                withKeyDown(Key.ShiftLeft) { pressKey(Key.H) }
            }
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(DesktopMenuAction.Logout, DesktopMenuAction.TeleportHome),
            dispatched,
        )

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.M) }
        }
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                DesktopMenuAction.Logout,
                DesktopMenuAction.TeleportHome,
                DesktopMenuAction.ToggleWorldMap,
            ),
            dispatched,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBarFallbackDropdown_suppressesShortcutsWhenLiveGatesActiveAndRestoresWhenCleared() {
        var textFocused = false
        var shellModalOpen = false
        var worldOverlayOpen = true
        val dispatchedActions = mutableListOf<DesktopMenuAction>()

        composeRule.setContent {
            val state = makeDesktopState().copy(
                desktopChrome = DesktopChromeState(
                    enabled = true,
                    onMenuAction = { dispatchedActions += it },
                    onPreviewShortcutKeyEvent = null,
                    isTextInputFocused = { textFocused },
                    hasOpenModal = { shellModalOpen },
                    hasOpenWorldOverlay = { worldOverlayOpen },
                ),
            )
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(state = state)
                }
            }
        }
        composeRule.waitForIdle()

        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()
        val _ = fileHeader.performClick()
        composeRule.waitForIdle()
        val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // World overlay active: Ctrl+Q, Ctrl+Shift+H, and Ctrl+M are all suppressed and dropdown stays open
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) } }
        val _ = dropdown.performKeyInput {
            withKeyDown(Key.CtrlLeft) { withKeyDown(Key.ShiftLeft) { pressKey(Key.H) } }
        }
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertTrue("Expected no actions while worldOverlayOpen=true, got $dispatchedActions", dispatchedActions.isEmpty())
        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

        // Shell modal active: suppressed
        worldOverlayOpen = false
        shellModalOpen = true
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.Q) } }
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertTrue("Expected no actions while shellModalOpen=true, got $dispatchedActions", dispatchedActions.isEmpty())

        // Text input focused: suppressed
        shellModalOpen = false
        textFocused = true
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertTrue("Expected no actions while textFocused=true, got $dispatchedActions", dispatchedActions.isEmpty())

        // All gates cleared: Ctrl+M dispatches ToggleWorldMap and closes the dropdown
        textFocused = false
        val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.ToggleWorldMap), dispatchedActions)
        composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun rootPreviewKeyEvent_suppressesDesktopShortcutsWhileWorldOverlayOpenAndRestoresWhenClosed() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousOverlayOpen = host.worldInput.overlayOpen
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            composeRule.waitForIdle()

            val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
            val _ = fileHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()

            // Simulate an active WorldScreen overlay (synced via host.worldInput.overlayOpen)
            host.worldInput.overlayOpen = true
            assertFalse(host.layoutState.value.panels["inventory"]?.open == true)
            assertFalse(host.layoutState.value.panels["map"]?.open == true)

            val _ = fileHeader.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
            val _ = fileHeader.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.M) } }
            composeRule.waitForIdle()
            assertFalse(
                "Ctrl+I must be suppressed while host.worldInput.overlayOpen is true",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
            assertFalse(
                "Ctrl+M must be suppressed while host.worldInput.overlayOpen is true",
                host.layoutState.value.panels["map"]?.open == true,
            )

            // Also verify from an open DesktopMenuBar dropdown while world overlay is active
            val _ = fileHeader.performClick()
            composeRule.waitForIdle()
            val dropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()
            val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
            composeRule.waitForIdle()
            assertFalse(
                "Ctrl+I from open dropdown must be suppressed while host.worldInput.overlayOpen is true",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
            val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertIsDisplayed()

            // Closing the world overlay restores shortcuts immediately
            host.worldInput.overlayOpen = false
            val _ = dropdown.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.I) } }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_dropdown_file").assertDoesNotExist()
            assertTrue(
                "Ctrl+I must open inventory floater once host.worldInput.overlayOpen is false",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
        } finally {
            host.worldInput.overlayOpen = previousOverlayOpen
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    fun desktopTaskbarCamHudToggle_bindsToViewerHostAndSuppressesDuplicateFloatingToggle() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        val previousCamHudVisible = host.desktopCameraHudVisible.value
        host.setDesktopFloatersEnabled(true)
        host.setDesktopCameraHudVisible(false)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        try {
            composeRule.setContent {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { isWorldVisible, isZen, toggleZen, focusChat ->
                                WorldScreenHudTestHost(
                                    host = host,
                                    selection = selection,
                                    isActive = isWorldVisible,
                                    zenMode = isZen,
                                    onToggleZen = toggleZen,
                                    onFocusChat = focusChat,
                                    hasDesktopTaskbar = !isZen,
                                )
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // Exactly one CAM HUD toggle exists in desktop mode (inside DesktopTaskbar).
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()

            // Clicking the taskbar CAM HUD toggle enables ViewerHost.desktopCameraHudVisible and shows DesktopCameraHud.
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            val _ = composeRule.onAllNodesWithTag("desktop_taskbar_cam_hud_toggle").assertCountEquals(1)
            val _ = composeRule.onNodeWithTag("desktop_camera_hud").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertExists()

            // Closing DesktopCameraHud via its own close button clears ViewerHost state and taskbar active indicator.
            val _ = composeRule.onNodeWithTag("desktop_camera_hud_close").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            composeRule.onNodeWithTag("desktop_camera_hud").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            host.setDesktopCameraHudVisible(previousCamHudVisible)
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    fun desktopTaskbarCamHudToggle_fromNonWorldDestinationNavigatesToWorldWhenEnabling() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        val previousCamHudVisible = host.desktopCameraHudVisible.value
        host.setDesktopFloatersEnabled(true)
        host.setDesktopCameraHudVisible(false)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "CHAT")
        try {
            composeRule.setContent {
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            assertEquals("CHAT", host.activeAppTab.value)
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()

            // Enabling CAM HUD from CHAT toggles ViewerHost state and navigates to WORLD.
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertTrue(host.desktopCameraHudVisible.value)
            assertEquals("WORLD", host.activeAppTab.value)
            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertExists()

            // Disabling CAM HUD from CHAT does not force navigation back to WORLD.
            val _ = host.requestAppNavigation(tab = "CHAT")
            composeRule.waitForIdle()
            assertEquals("CHAT", host.activeAppTab.value)

            val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
            composeRule.waitForIdle()
            assertFalse(host.desktopCameraHudVisible.value)
            assertEquals("CHAT", host.activeAppTab.value)
            composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            host.setDesktopCameraHudVisible(previousCamHudVisible)
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktopWorkspaceShell_liquidGlassRendersFloatingCapsulesAndControlsInGlassAndOpaqueFallbackModes() {
        var glassEnabled by mutableStateOf(true)
        var capturedOverlayInsetsTop = 0.dp
        var capturedOverlayInsetsBottom = 0.dp
        val sentMessages = mutableListOf<String>()
        var camHudClicks = 0
        val floaterClicks = mutableListOf<String>()

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                "map" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("liquid_glass"),
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = glassEnabled,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LIQUID_GLASS,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = true,
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                                onFloaterPillClick = { floaterClicks += it },
                                onToggleCamHud = { camHudClicks++ },
                            ),
                        ),
                    ) {
                        val insets = LocalShellOverlayInsets.current
                        capturedOverlayInsetsTop = insets.calculateTopPadding()
                        capturedOverlayInsetsBottom = insets.calculateBottomPadding()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("desktop_liquid_glass_full_bleed_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Glass-enabled mode: floating frosted overlay shell with full-bleed content & reported insets
        val _ = composeRule.onNodeWithTag("desktop_workspace_frosted_shell").assertIsDisplayed()
        val contentBounds = composeRule.onNodeWithTag("desktop_liquid_glass_full_bleed_content").getUnclippedBoundsInRoot()
        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()

        assertTrue(
            "Full-bleed content must start behind floating menu bar (top=${contentBounds.top})",
            contentBounds.top <= 1.dp,
        )
        assertTrue(
            "Floating menu bar capsule must be inset horizontally (left=${menuBounds.left})",
            menuBounds.left > 0.dp,
        )
        assertTrue(
            "Floating taskbar capsule must be inset horizontally (left=${taskbarBounds.left})",
            taskbarBounds.left > 0.dp,
        )
        assertTrue(
            "Overlay top inset must be reported ($capturedOverlayInsetsTop)",
            capturedOverlayInsetsTop >= LayoutPacks.LIQUID_GLASS.desktopAdaptation.menuBar.height,
        )
        assertTrue(
            "Overlay bottom inset must be reported ($capturedOverlayInsetsBottom)",
            capturedOverlayInsetsBottom >= LayoutPacks.LIQUID_GLASS.desktopAdaptation.taskbar.height,
        )

        // All taskbar controls (chat, focused/minimized/unfocused pills, CAM HUD) are displayed and interactive
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active")
            .performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_map_unfocused").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertIsDisplayed()

        // Verify pill shape resolution for FROSTED controls
        val liquidGlassCs = buildLinkpointColorScheme(Palettes.byKey("liquid_glass"), LayoutPacks.LIQUID_GLASS)
        val liquidGlassExtra = buildLinkpointExtraColors(Palettes.byKey("liquid_glass"), LayoutPacks.LIQUID_GLASS, liquidGlassCs)
        val liquidGlassLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, liquidGlassCs, liquidGlassExtra)
        assertEquals(
            RoundedCornerShape(999.dp),
            resolveDesktopTaskbarControlShape(liquidGlassLook, RectangleShape),
        )

        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Hello Glass")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").performClick()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Hello Glass"), sentMessages)
        assertEquals(listOf("radar"), floaterClicks)
        assertEquals(1, camHudClicks)

        // Active shader glass suppresses drop shadows on floating capsules
        assertEquals(
            "Active Liquid Glass menu bar must suppress drop shadow",
            0f,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Active Liquid Glass taskbar must suppress drop shadow",
            0f,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        // Switch to glassEnabled = false (opaque fallback) and confirm geometry, elevation & interactivity
        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()

        val expectedFallbackShadowPx = with(composeRule.density) { 6.dp.toPx() }
        assertEquals(
            "Liquid Glass fallback menu bar must restore 6.dp drop shadow",
            expectedFallbackShadowPx,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Liquid Glass fallback taskbar must restore 6.dp drop shadow",
            expectedFallbackShadowPx,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        val fallbackMenuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val fallbackTaskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        assertEquals(menuBounds.left, fallbackMenuBounds.left)
        assertEquals(taskbarBounds.left, fallbackTaskbarBounds.left)
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_active_indicator", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(2, camHudClicks)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun cyberpunkDesktopChromeRendersChamferedMenuBarTaskbarAndControlsAndSwitchesCleanly() {
        val sentMessages = mutableListOf<String>()
        val floaterClicks = mutableListOf<String>()
        var camHudClicks = 0
        var activePack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var capturedLook: app.linkpoint.viewer.theme.ResolvedLook? = null

        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            val palette = when (activePack.key) {
                LayoutPacks.CYBERPUNK.key -> Palettes.byKey("vaporwave")
                LayoutPacks.WIN95.key -> Palettes.byKey("win95_classic")
                LayoutPacks.LCARS.key -> Palettes.byKey("lcars")
                LayoutPacks.LIQUID_GLASS.key -> Palettes.byKey("liquid_glass")
                else -> Palettes.byKey("ink")
            }
            LinkpointTheme(
                palette = palette,
                layout = activePack,
            ) {
                capturedLook = LocalLinkpointLook.current
                val state = makeDesktopState(
                    isWide = true,
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "22:45",
                        floaters = floaters,
                        camHudActive = true,
                        onToggleCamHud = { camHudClicks++ },
                        onFloaterPillClick = { floaterClicks += it },
                        onSendNearbyChat = {
                            sentMessages += it
                            SlashCommandDispatchResult.ChatSent
                        },
                    ),
                )
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = state,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
                    )
                    DesktopTaskbar(
                        state = state,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val cyberpunkLook = requireNotNull(capturedLook)
        assertEquals(LayoutPacks.CYBERPUNK.desktopAdaptation, cyberpunkLook.desktopAdaptation)
        assertEquals(app.linkpoint.viewer.theme.CardStyle.CHAMFER, cyberpunkLook.look.card)

        val cyberpunkMenuBar = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        val cyberpunkTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = cyberpunkLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunkLook),
            isChamfer = cyberpunkLook.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER,
            chamferMode = cyberpunkLook.chamferMode,
        )
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkMenuBar.controlShape)
        assertEquals(cyberpunkChamferShape(6.dp), cyberpunkMenuBar.dropdownShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkTaskbar.buttonShape)
        assertEquals(cyberpunkChamferShape(4.dp), cyberpunkTaskbar.quickChatShape)
        assertEquals(cyberpunkChamferShape(6.dp), resolveDesktopDropdownMenuItemShape(cyberpunkLook))

        // Open View menu dropdown and verify menu bar, dropdown item, inline chat, pills, and CAM HUD toggle are interactive
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Jack in")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("Jack in"), sentMessages)
        assertEquals(listOf("radar"), floaterClicks)
        assertEquals(1, camHudClicks)

        // Switching between Cyberpunk, Win95, Polished, LCARS, and Liquid Glass resolves each pack's geometry cleanly
        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.POLISHED, LayoutPacks.LCARS, LayoutPacks.LIQUID_GLASS, LayoutPacks.CYBERPUNK)) {
            composeRule.runOnIdle { activePack = pack }
            composeRule.waitForIdle()
            val resolved = requireNotNull(capturedLook)
            val isSharp = LookResolver.isSharpBevel(resolved)
            val isChamfer = resolved.look.card == app.linkpoint.viewer.theme.CardStyle.CHAMFER
            val menu = LookResolver.resolveDesktopMenuBarChrome(
                resolved.desktopAdaptation,
                isSharp,
                isChamfer,
                chamferMode = resolved.chamferMode,
            )
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                resolved.desktopAdaptation,
                isSharp,
                isChamfer,
                chamferMode = resolved.chamferMode,
            )
            when (pack.key) {
                LayoutPacks.WIN95.key -> {
                    assertEquals(RectangleShape, menu.dropdownShape)
                    assertEquals(RectangleShape, taskbar.buttonShape)
                }

                LayoutPacks.CYBERPUNK.key -> {
                    assertEquals(cyberpunkChamferShape(6.dp), menu.dropdownShape)
                    assertEquals(cyberpunkChamferShape(4.dp), taskbar.buttonShape)
                }

                else -> {
                    assertTrue("${pack.key} dropdownShape must be RoundedCornerShape", menu.dropdownShape is RoundedCornerShape)
                    assertTrue("${pack.key} buttonShape must be RoundedCornerShape", taskbar.buttonShape is RoundedCornerShape)
                }
            }
        }
    }

    @Test
    fun desktopWorkspaceShell_liquidGlassDecouplesImeInsetsFromOverlayHeightAndPreventsDoubleShift() {
        var hostView: View? = null
        var densityValue = 1f
        var capturedOverlayInsetsBottom = 0.dp
        val sentMessages = mutableListOf<String>()

        composeRule.setContent {
            hostView = LocalView.current
            densityValue = LocalDensity.current.density
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("liquid_glass"),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.LIQUID_GLASS,
                        state = makeDesktopState(
                            selectedDestination = NavDestination.CHAT,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = defaultDesktopFloaters(),
                                onSendNearbyChat = {
                                    sentMessages += it
                                    SlashCommandDispatchResult.ChatSent
                                },
                            ),
                        ),
                    ) {
                        val overlayInsets = LocalShellOverlayInsets.current
                        capturedOverlayInsetsBottom = overlayInsets.calculateBottomPadding()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(overlayInsets)
                                .testTag("desktop_liquid_glass_ime_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val rootView = requireNotNull(hostView)
        val baselineOverlayBottom = capturedOverlayInsetsBottom
        val baselineContentBounds = composeRule
            .onNodeWithTag("desktop_liquid_glass_ime_content")
            .getUnclippedBoundsInRoot()
        val baselineTaskbarBounds = composeRule
            .onNodeWithTag("desktop_taskbar")
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Baseline bottom overlay inset must cover taskbar height ($baselineOverlayBottom)",
            baselineOverlayBottom >= LayoutPacks.LIQUID_GLASS.desktopAdaptation.taskbar.height,
        )

        // Dispatch a 240dp soft keyboard IME inset and verify single-IME shift (no double counting).
        val imeHeightDp = 240.dp
        val imeHeightPx = (imeHeightDp.value * densityValue).toInt()
        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, imeHeightPx))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(rootView, insets)
        }
        composeRule.waitForIdle()

        val imeOverlayBottom = capturedOverlayInsetsBottom
        val imeContentBounds = composeRule
            .onNodeWithTag("desktop_liquid_glass_ime_content")
            .getUnclippedBoundsInRoot()
        val imeTaskbarBounds = composeRule
            .onNodeWithTag("desktop_taskbar")
            .getUnclippedBoundsInRoot()

        assertTrue(
            "LocalShellOverlayInsets bottom padding must stay equal to non-IME taskbar height " +
                "(baseline=$baselineOverlayBottom, ime=$imeOverlayBottom)",
            kotlin.math.abs((imeOverlayBottom - baselineOverlayBottom).value) <= 1f,
        )

        val taskbarLiftDp = baselineTaskbarBounds.bottom - imeTaskbarBounds.bottom
        assertTrue(
            "DesktopTaskbar must remain visible and lift by one IME height ($imeHeightDp), actual lift=$taskbarLiftDp",
            kotlin.math.abs((taskbarLiftDp - imeHeightDp).value) <= 2f,
        )

        val contentShiftDp = baselineContentBounds.bottom - imeContentBounds.bottom
        assertTrue(
            "Destination content must shift up by exactly one IME height ($imeHeightDp), actual shift=$contentShiftDp",
            kotlin.math.abs((contentShiftDp - imeHeightDp).value) <= 2f,
        )

        // Inline chat input in DesktopTaskbar remains visible and interactive while IME is open.
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_chat_input").performTextInput("Above keyboard")
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Above keyboard"), sentMessages)
    }

    @Test
    fun desktopShadow_rendersOffsetSoftAndHardShadowsAndNoOpsForNone() {
        assertSame(Modifier, Modifier.desktopShadow(DesktopShadowSpec.NONE, RectangleShape))
        assertSame(
            Modifier,
            Modifier.desktopShadow(
                spec = DesktopShadowSpec(
                    enabled = true,
                    offsetX = 4.dp,
                    offsetY = 8.dp,
                    blurRadius = 6.dp,
                    color = Color.Transparent,
                ),
                shape = RoundedCornerShape(4.dp),
            ),
        )

        val softSpec = DesktopShadowSpec(
            enabled = true,
            offsetX = 16.dp,
            offsetY = 20.dp,
            blurRadius = 8.dp,
            color = Color(0xCC000000),
        )
        val hardSpec = DesktopShadowSpec(
            enabled = true,
            offsetX = 12.dp,
            offsetY = 14.dp,
            blurRadius = 0.dp,
            color = Color(0xFF000000),
        )
        var activeSpec by mutableStateOf(softSpec)
        var activeShape by mutableStateOf<androidx.compose.ui.graphics.Shape>(RoundedCornerShape(4.dp))
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(
                    modifier = Modifier
                        .size(200.dp)
                        .background(Color.White)
                        .testTag("desktop_shadow_canvas"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(60.dp)
                            .desktopShadow(spec = activeSpec, shape = activeShape)
                            .background(Color.White, activeShape),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val rootView = requireNotNull(hostView)

        // 1. Soft shadow: box spans [70, 130], shifted shadow spans [86, 146] x [90, 150] with 8px blur
        val softBitmap = captureNodeBitmap(rootView, "desktop_shadow_canvas")
        val softBelowColor = Color(softBitmap.getPixel(100, 144))
        val softBlurTailColor = Color(softBitmap.getPixel(100, 152))
        val softAboveColor = Color(softBitmap.getPixel(100, 56))
        assertTrue(
            "Soft shadow must darken pixels on the positive offset side (y=144), got $softBelowColor",
            softBelowColor.red < 0.7f && softBelowColor.green < 0.7f && softBelowColor.blue < 0.7f,
        )
        assertTrue(
            "Soft shadow blur must extend past the unblurred offset edge (y=152), got $softBlurTailColor",
            softBlurTailColor.red < 0.95f,
        )
        assertEquals(
            "Opposite side of positive offset (y=56) must remain unshadowed white",
            Color.White,
            softAboveColor,
        )

        // 2. Hard shadow (blurRadius = 0.dp): shifted rect spans [82, 142] x [84, 144] with crisp edge
        composeRule.runOnIdle {
            activeSpec = hardSpec
            activeShape = RectangleShape
        }
        composeRule.waitForIdle()
        val hardBitmap = captureNodeBitmap(rootView, "desktop_shadow_canvas")
        assertEquals("Hard shadow must fill inside offset bounds (y=140)", Color.Black, Color(hardBitmap.getPixel(100, 140)))
        assertEquals("Hard shadow must not bleed past offset edge (y=146)", Color.White, Color(hardBitmap.getPixel(100, 146)))
        assertEquals("Opposite side of hard shadow offset (y=56) must remain white", Color.White, Color(hardBitmap.getPixel(100, 56)))

        // 3. DesktopShadowSpec.NONE: draws no shadow pixels
        composeRule.runOnIdle { activeSpec = DesktopShadowSpec.NONE }
        composeRule.waitForIdle()
        val noneBitmap = captureNodeBitmap(rootView, "desktop_shadow_canvas")
        assertEquals("NONE shadow must leave offset side white (y=140)", Color.White, Color(noneBitmap.getPixel(100, 140)))
        assertEquals("NONE shadow must leave opposite side white (y=56)", Color.White, Color(noneBitmap.getPixel(100, 56)))
    }

    @Test
    fun desktopMenuBar_dropdownMenuZeroesSurfaceShadowElevationToAvoidDoubleShadow() {
        val expectedMenuBarChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.POLISHED.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.POLISHED),
            isChamfer = LayoutPacks.POLISHED.look.card == CardStyle.CHAMFER,
        )
        assertTrue(
            "POLISHED dropdownShadow must be enabled with positive blurRadius for this regression test",
            expectedMenuBarChrome.dropdownShadow.enabled && expectedMenuBarChrome.dropdownShadow.blurRadius > 0.dp,
        )
        assertTrue(
            "LookResolver dropdownShadowElevation token must stay positive for contract compatibility",
            expectedMenuBarChrome.dropdownShadowElevation > 0.dp,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.POLISHED,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val menuItemNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
            .assertIsDisplayed()
            .fetchSemanticsNode()

        // Walk up to the DropdownMenu popup root and verify no ancestor surface stacks non-zero shadowElevation
        val ancestorShadowElevations = generateSequence(menuItemNode.layoutInfo) { it.parentInfo }
            .flatMap { layoutInfo -> extractModifierShadowElevations(layoutInfo.getModifierInfo().map { it.modifier }).asSequence() }
            .toList()
        assertTrue(
            "Desktop dropdown menu must zero surface shadowElevation when desktopShadow is attached, got $ancestorShadowElevations",
            ancestorShadowElevations.none { it > 0f },
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_sharpBevelDropdownsAttachHardOffsetDesktopShadowAndSuppressWhenFlat() {
        var activePack by mutableStateOf(LayoutPacks.WIN95)
        var flatOverlayChrome by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                val baseLook = LocalLinkpointLook.current
                val effectiveLook = if (flatOverlayChrome) {
                    baseLook.copy(flatOverlayChrome = true)
                } else {
                    baseLook
                }
                CompositionLocalProvider(LocalLinkpointLook provides effectiveLook) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.BOTTOM_DOCK,
                            state = makeDesktopState(),
                        ) {
                            Text("3D World Viewport")
                        }
                    }
                }
            }
        }

        for (pack in listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP)) {
            val expectedChrome = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(pack),
                flatOverlayChrome = false,
                isChamfer = pack.look.card == CardStyle.CHAMFER,
            )
            assertTrue(
                "${pack.key} dropdownShadow must be enabled with 2.dp hard-offset and 0.dp blur",
                expectedChrome.dropdownShadow.enabled &&
                    expectedChrome.dropdownShadow.offsetX == 2.dp &&
                    expectedChrome.dropdownShadow.offsetY == 2.dp &&
                    expectedChrome.dropdownShadow.blurRadius == 0.dp &&
                    expectedChrome.dropdownShadow.color.alpha > 0f,
            )
            assertEquals(
                "${pack.key} LookResolver dropdownShadowElevation must remain 0.dp for sharp-bevel",
                0.dp,
                expectedChrome.dropdownShadowElevation,
            )
            val flatChrome = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = pack.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(pack),
                flatOverlayChrome = true,
                isChamfer = pack.look.card == CardStyle.CHAMFER,
            )
            assertEquals(
                "${pack.key} dropdownShadow must resolve to NONE when flatOverlayChrome is true",
                DesktopShadowSpec.NONE,
                flatChrome.dropdownShadow,
            )

            composeRule.runOnIdle {
                activePack = pack
                flatOverlayChrome = false
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
            composeRule.waitForIdle()
            val normalItemNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val normalAncestors = generateSequence(normalItemNode.layoutInfo) { it.parentInfo }.toList()
            val normalShadowElevations = normalAncestors
                .flatMap { layoutInfo -> extractModifierShadowElevations(layoutInfo.getModifierInfo().map { it.modifier }) }
            assertTrue(
                "${pack.key} dropdown menu must keep Material shadowElevation at 0.dp, got $normalShadowElevations",
                normalShadowElevations.none { it > 0f },
            )
            val normalDrawWithCacheCount = normalAncestors
                .flatMap { layoutInfo -> layoutInfo.getModifierInfo().map { it.modifier } }
                .count { it.javaClass.name.contains("DrawWithCache") }

            composeRule.runOnIdle { flatOverlayChrome = true }
            composeRule.waitForIdle()
            val flatItemNode = composeRule.onNodeWithTag("desktop_menu_item_file_upload")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val flatAncestors = generateSequence(flatItemNode.layoutInfo) { it.parentInfo }.toList()
            val flatShadowElevations = flatAncestors
                .flatMap { layoutInfo -> extractModifierShadowElevations(layoutInfo.getModifierInfo().map { it.modifier }) }
            assertTrue(
                "${pack.key} flat dropdown menu must keep Material shadowElevation at 0.dp, got $flatShadowElevations",
                flatShadowElevations.none { it > 0f },
            )
            val flatDrawWithCacheCount = flatAncestors
                .flatMap { layoutInfo -> layoutInfo.getModifierInfo().map { it.modifier } }
                .count { it.javaClass.name.contains("DrawWithCache") }

            assertEquals(
                "${pack.key} dropdown menu must attach Modifier.desktopShadow (DrawWithCache) unless flatOverlayChrome is true",
                flatDrawWithCacheCount + 1,
                normalDrawWithCacheCount,
            )

            // Close dropdown before switching to the next layout pack
            val _ = composeRule.onNodeWithTag("desktop_menu_item_file_upload").performKeyInput {
                pressKey(Key.Escape)
            }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun macAquaTaskbar_fitsAllEightDockButtonsWithoutClippingAt1024DpAndShowsOverflowCuesWhenConstrained() {
        var containerWidth by mutableStateOf(1024.dp)
        val openFloaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "radar" -> floater.copy(isOpen = true, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isFocused = false)
                "friends" -> floater.copy(isOpen = true, isMinimized = true)
                else -> floater.copy(isOpen = false)
            }
        }
        val aquaPalette = Palettes.byKey("aqua_pinstripe")

        composeRule.setContent {
            LinkpointTheme(
                palette = aquaPalette,
                layout = LayoutPacks.MAC_AQUA,
            ) {
                Box(modifier = Modifier.size(width = containerWidth, height = 160.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = openFloaters,
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // At 1024.dp under Mac Aqua (1000.dp inner width), all 8 default dock buttons fit inside
        // desktop_taskbar_dock_buttons with zero clipping and no scroll overflow cues.
        val dockBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val floaterPillsBounds = composeRule.onNodeWithTag("desktop_taskbar_floater_pills")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected floater pills strip >= 120.dp at 1024.dp under Mac Aqua, got ${floaterPillsBounds.width}",
            floaterPillsBounds.width >= DESKTOP_FLOATER_PILLS_MIN_WIDTH,
        )
        for (buttonId in DesktopDockButtonId.DEFAULT_DOCK_IDS) {
            val buttonBounds = composeRule.onNodeWithTag("desktop_dock_btn_${buttonId.id}")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Dock button ${buttonId.id} left (${buttonBounds.left}) clipped outside dock left (${dockBounds.left})",
                buttonBounds.left >= dockBounds.left - 1.dp,
            )
            assertTrue(
                "Dock button ${buttonId.id} right (${buttonBounds.right}) clipped outside dock right (${dockBounds.right})",
                buttonBounds.right <= dockBounds.right + 1.dp,
            )
        }
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertDoesNotExist()

        // Shrink viewport to 720.dp where 8 dock buttons must scroll horizontally -> end overflow cue appears.
        composeRule.runOnIdle {
            containerWidth = 720.dp
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertDoesNotExist()

        // Scroll to the last dock button (SUN) -> start overflow cue appears.
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_sun").performScrollTo()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertIsDisplayed()
    }

    @Test
    fun brutalistDesktopTaskbar_skipsOffscreenDockFadeMaskAndRendersHardEdgeDividersInLtrAndRtl() {
        val openFloaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "radar" -> floater.copy(isOpen = true, isFocused = true)
                "chat" -> floater.copy(isOpen = true, isFocused = false)
                else -> floater.copy(isOpen = false)
            }
        }
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    Box(modifier = Modifier.size(width = 720.dp, height = 160.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = openFloaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Brutalist LTR: end overflow cue appears, offscreen graphicsLayer fade mask is skipped,
        // and parent dock Box carries the 1dp vertical edge divider DrawWithContent modifier.
        val endBoundsLtr = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_start").assertDoesNotExist()
        val dockRowLtr = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").fetchSemanticsNode()
        val dockBoundsLtr = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()
        val dockRowModifiersLtr = dockRowLtr.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist desktop dock strip must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent), got ${dockRowModifiersLtr.map { it.javaClass.simpleName }}",
            dockRowModifiersLtr.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val dockContainerModifiersLtr = dockRowLtr.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Brutalist desktop dock container must attach 1dp vertical edge divider DrawWithContent modifier",
            dockContainerModifiersLtr.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val endMidX = (endBoundsLtr.left + endBoundsLtr.right) / 2
        val dockMidX = (dockBoundsLtr.left + dockBoundsLtr.right) / 2
        assertTrue(
            "In LTR, end overflow chevron ($endMidX) must sit on the right half of the dock strip (mid=$dockMidX)",
            endMidX > dockMidX,
        )

        // Brutalist RTL: end overflow chevron flips to the left edge and still skips offscreen fade mask.
        layoutDirection = LayoutDirection.Rtl
        composeRule.waitForIdle()
        val endBoundsRtl = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val dockRowRtl = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").fetchSemanticsNode()
        val dockBoundsRtl = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()
        val dockRowModifiersRtl = dockRowRtl.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist RTL desktop dock strip must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent)",
            dockRowModifiersRtl.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val dockContainerModifiersRtl = dockRowRtl.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Brutalist RTL desktop dock container must attach 1dp vertical edge divider DrawWithContent modifier",
            dockContainerModifiersRtl.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val endMidXRtl = (endBoundsRtl.left + endBoundsRtl.right) / 2
        val dockMidXRtl = (dockBoundsRtl.left + dockBoundsRtl.right) / 2
        assertTrue(
            "In RTL, end overflow chevron ($endMidXRtl) must sit on the left half of the dock strip (mid=$dockMidXRtl)",
            endMidXRtl < dockMidXRtl,
        )

        // Frosted Liquid Glass pack preserves CompositingStrategy.Offscreen fade mask on dock buttons.
        layoutDirection = LayoutDirection.Ltr
        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertIsDisplayed()
        val lgDockRow = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").fetchSemanticsNode()
        val lgDockRowModifiers = lgDockRow.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Liquid Glass desktop dock strip must preserve offscreen fade mask (BlockGraphicsLayer + DrawWithContent), got ${lgDockRowModifiers.map { it.javaClass.simpleName }}",
            lgDockRowModifiers.any { it.javaClass.name.contains("BlockGraphicsLayer") } &&
                lgDockRowModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val lgDockContainerModifiers = lgDockRow.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Liquid Glass desktop dock container must not attach Brutalist flat edge divider DrawWithContent modifier",
            lgDockContainerModifiers.none { it.javaClass.name.contains("DrawWithContent") },
        )
    }

    @Test
    fun desktopTaskbar_rendersLocalizedSecondaryInventoryPillsAndKeepsViewMenuAtTwentyItems() {
        val base = app.linkpoint.viewer.layout.LpLayoutModel.defaultState(
            packKey = "polished",
            viewport = LpViewport(widthDp = 1024, heightDp = 768),
        )
        val closedPanels = base.panels.mapValues { (id, panel) ->
            if (id == "world_3d") panel else panel.copy(open = false, minimised = false, stackIndex = 0)
        }
        val invBase = closedPanels.getValue("inventory")
        val stateWithSecondary = base.copy(
            panels = closedPanels +
                ("inventory" to invBase.copy(open = true, minimised = false, stackIndex = 1)) +
                ("inventory#2" to invBase.copy(open = true, minimised = false, stackIndex = 3)) +
                ("inventory#3" to invBase.copy(open = true, minimised = true, stackIndex = 2)) +
                ("inventory#4" to invBase.copy(open = true, minimised = false, stackIndex = 2)),
        )
        val floaters = buildDesktopFloatersFromLayout(stateWithSecondary)
        val clickedPills = mutableListOf<String>()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                clockText = "14:25",
                                onFloaterPillClick = { clickedPills += it },
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#2_active")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Inventory #2")
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#3_minimized")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Inventory #3")
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#4_unfocused")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextEquals("Inventory #4")

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory#3_minimized")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("inventory#3"), clickedPills)

        // View menu remains strictly 20 canonical floaters (no secondary inventory#2..#4 rows).
        val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory#2").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory#3").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory#4").assertDoesNotExist()
    }

    @Test
    fun desktopTaskbarQuickChatPreservesDraftOnIgnoredOrErrorAndAnnouncesStatusAndErrors() {
        var nextResult: SlashCommandDispatchResult = SlashCommandDispatchResult.Ignored
        val dispatched = mutableListOf<String>()
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    onSendNearbyChat = { message ->
                                        dispatched += message
                                        nextResult
                                    },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        // 1. Disconnected / Ignored result preserves chatDraft and does not emit error/status.
        input.performTextInput("/123 hello")
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("/123 hello"), dispatched)
        val _ = input.assertTextContains("/123 hello", substring = true)
        composeRule.onNodeWithTag("desktop_taskbar_chat_status").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_chat_error").assertDoesNotExist()

        // 2. Validation / dispatch Error with clearInput = false preserves draft and surfaces assertive error.
        val errorMessage = "Usage: /tp x y [z] or /tp Region/x/y/z"
        nextResult = SlashCommandDispatchResult.Error(errorMessage, clearInput = false)
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        val _ = input.assertTextContains("/123 hello", substring = true)
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_error")
            .assertContentDescriptionEquals(errorMessage)
        assertEquals(errorMessage, snackbarHostState.currentSnackbarData?.visuals?.message)

        // 3. Status result clears draft, clears prior error announcement, and announces polite status.
        val statusMessage = "Draw distance set to 128 m"
        nextResult = SlashCommandDispatchResult.Status(statusMessage)
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals("", input.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
        composeRule.onNodeWithTag("desktop_taskbar_chat_error").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_status")
            .assertContentDescriptionEquals(statusMessage)
        assertEquals(statusMessage, snackbarHostState.currentSnackbarData?.visuals?.message)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun polishedAndPspXmbDesktopShellsAvoidFloatingFrostedCapsuleChromeAndPreserveAdaptationShapes() {
        val cases = listOf(
            Triple(LayoutPacks.POLISHED, Palettes.byKey("material_design_dark"), 12.dp),
            Triple(LayoutPacks.PSP_XMB, Palettes.byKey("xmb_wave"), 8.dp),
        )
        var caseIndex by mutableIntStateOf(0)
        var glassEnabled by mutableStateOf(true)
        var capturedOverlayInsetsTop = (-1).dp
        var capturedOverlayInsetsBottom = (-1).dp
        var camHudClicks = 0

        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            val (layout, palette, _) = cases[caseIndex]
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                ) {
                    Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = layout.navChrome,
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = floaters,
                                    camHudActive = false,
                                    onToggleCamHud = { camHudClicks++ },
                                ),
                            ),
                        ) {
                            val insets = LocalShellOverlayInsets.current
                            capturedOverlayInsetsTop = insets.calculateTopPadding()
                            capturedOverlayInsetsBottom = insets.calculateBottomPadding()
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("desktop_non_capsule_frosted_content"),
                            )
                        }
                    }
                }
            }
        }

        for (index in cases.indices) {
            val (layout, palette, expectedRadius) = cases[index]
            assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(layout))
            assertFalse(LookResolver.usesFrostedCapsuleFloaterCorners(layout))

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = layout.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(layout),
                isChamfer = layout.look.card == CardStyle.CHAMFER,
            )
            assertEquals(
                "${layout.key} buttonShape must match DesktopAdaptation",
                RoundedCornerShape(expectedRadius),
                taskbarChrome.buttonShape,
            )
            assertEquals(
                "${layout.key} quickChatShape must match DesktopAdaptation",
                RoundedCornerShape(expectedRadius),
                taskbarChrome.quickChatShape,
            )

            for (glass in listOf(true, false)) {
                composeRule.runOnIdle {
                    caseIndex = index
                    glassEnabled = glass
                }
                composeRule.waitForIdle()

                val label = "${layout.key}/${palette.key} glass=$glass"
                composeRule.onNodeWithTag("desktop_workspace_frosted_shell").assertDoesNotExist()
                if (layout == LayoutPacks.PSP_XMB) {
                    val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
                } else {
                    composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertDoesNotExist()
                }
                val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
                val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
                val contentBounds = composeRule.onNodeWithTag("desktop_non_capsule_frosted_content").getUnclippedBoundsInRoot()

                assertTrue(
                    "$label menu bar must be edge-to-edge, not a horizontally inset capsule (left=${menuBounds.left})",
                    menuBounds.left <= 1.dp,
                )
                assertTrue(
                    "$label taskbar must be edge-to-edge, not a horizontally inset capsule (left=${taskbarBounds.left})",
                    taskbarBounds.left <= 1.dp,
                )
                assertTrue(
                    "$label content must sit below scaffold menu bar (contentTop=${contentBounds.top}, menuBottom=${menuBounds.bottom})",
                    contentBounds.top >= menuBounds.bottom - 1.dp,
                )
                assertEquals("$label top overlay inset must be 0dp", 0.dp, capturedOverlayInsetsTop)
                assertEquals("$label bottom overlay inset must be 0dp", 0.dp, capturedOverlayInsetsBottom)
                val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").assertIsDisplayed()
            }
        }

        val _ = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(1, camHudClicks)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun pspXmbDesktopShellExposesSilkWaveBackdropAndFallsBackToSolidFillInHighContrast() {
        var highContrast by mutableStateOf(false)
        var capturedView: View? = null
        var capturedBackgroundArgb = 0

        composeRule.setContent {
            capturedView = LocalView.current
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("xmb_wave"),
                    layout = LayoutPacks.PSP_XMB,
                ) {
                    CompositionLocalProvider(LocalHighContrastEnabled provides highContrast) {
                        capturedBackgroundArgb = MaterialTheme.colorScheme.background.toArgb()
                        Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.PSP_XMB,
                                state = makeDesktopState(
                                    selectedDestination = NavDestination.WORLD,
                                    desktopChrome = DesktopChromeState(
                                        enabled = true,
                                        clockText = "14:25",
                                        floaters = defaultDesktopFloaters(),
                                    ),
                                ),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .testTag("desktop_psp_xmb_wave_content"),
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
        val rootView = requireNotNull(capturedView)
        val normalBitmap = captureNodeBitmap(rootView, "desktop_psp_xmb_wave_content")
        try {
            val normalColors = mutableSetOf<Int>()
            for (y in 0 until normalBitmap.height step 16) {
                for (x in 0 until normalBitmap.width step 16) {
                    normalColors += normalBitmap.getPixel(x, y)
                }
            }
            assertTrue(
                "PSP XMB desktop shell must expose XmbSilkWaveBackdrop ribbons through transparent ShellScaffoldFrame",
                normalColors.size > 1 && normalColors.any { it != capturedBackgroundArgb },
            )
        } finally {
            normalBitmap.recycle()
        }

        composeRule.runOnIdle {
            highContrast = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("psp_xmb_wave_backdrop").assertIsDisplayed()
        val highContrastBitmap = captureNodeBitmap(rootView, "desktop_psp_xmb_wave_content")
        try {
            val highContrastColors = mutableSetOf<Int>()
            for (y in 0 until highContrastBitmap.height step 16) {
                for (x in 0 until highContrastBitmap.width step 16) {
                    highContrastColors += highContrastBitmap.getPixel(x, y)
                }
            }
            assertEquals(
                "PSP XMB desktop wave backdrop must render a solid background fill under LocalHighContrastEnabled",
                setOf(capturedBackgroundArgb),
                highContrastColors,
            )
        } finally {
            highContrastBitmap.recycle()
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun orbitalHudDesktopShellRetainsFloatingFrostedCapsuleOverlayAndInsets() {
        var glassEnabled by mutableStateOf(true)
        var capturedOverlayInsetsTop = 0.dp
        var capturedOverlayInsetsBottom = 0.dp

        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("orbital_dark"),
                layout = LayoutPacks.ORBITAL,
                glassEffectsEnabled = glassEnabled,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = floaters,
                                camHudActive = true,
                            ),
                        ),
                    ) {
                        val insets = LocalShellOverlayInsets.current
                        capturedOverlayInsetsTop = insets.calculateTopPadding()
                        capturedOverlayInsetsBottom = insets.calculateBottomPadding()
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("desktop_orbital_full_bleed_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_workspace_frosted_shell").assertIsDisplayed()
        val contentBounds = composeRule.onNodeWithTag("desktop_orbital_full_bleed_content").getUnclippedBoundsInRoot()
        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()

        assertTrue(
            "ORBITAL_HUD full-bleed content must start behind floating menu bar (top=${contentBounds.top})",
            contentBounds.top <= 1.dp,
        )
        assertTrue(
            "ORBITAL_HUD floating menu bar capsule must be inset horizontally (left=${menuBounds.left})",
            menuBounds.left > 0.dp,
        )
        assertTrue(
            "ORBITAL_HUD floating taskbar capsule must be inset horizontally (left=${taskbarBounds.left})",
            taskbarBounds.left > 0.dp,
        )
        assertTrue(
            "ORBITAL_HUD overlay top inset must be reported ($capturedOverlayInsetsTop)",
            capturedOverlayInsetsTop >= LayoutPacks.ORBITAL.desktopAdaptation.menuBar.height,
        )
        assertTrue(
            "ORBITAL_HUD overlay bottom inset must be reported ($capturedOverlayInsetsBottom)",
            capturedOverlayInsetsBottom >= LayoutPacks.ORBITAL.desktopAdaptation.taskbar.height,
        )

        val orbitalCs = buildLinkpointColorScheme(Palettes.byKey("orbital_dark"), LayoutPacks.ORBITAL)
        val orbitalExtra = buildLinkpointExtraColors(Palettes.byKey("orbital_dark"), LayoutPacks.ORBITAL, orbitalCs)
        val orbitalLook = LookResolver.resolve(LayoutPacks.ORBITAL, orbitalCs, orbitalExtra)
        assertEquals(
            RoundedCornerShape(999.dp),
            resolveDesktopTaskbarControlShape(orbitalLook, RectangleShape),
        )

        assertEquals(
            "Active ORBITAL_HUD menu bar must suppress drop shadow",
            0f,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Active ORBITAL_HUD taskbar must suppress drop shadow",
            0f,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()

        val expectedOrbitalShadowPx = with(composeRule.density) { 6.dp.toPx() }
        assertEquals(
            "ORBITAL_HUD fallback menu bar must restore 6.dp drop shadow",
            expectedOrbitalShadowPx,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "ORBITAL_HUD fallback taskbar must restore 6.dp drop shadow",
            expectedOrbitalShadowPx,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun frostedCapsuleDesktopBars_restoreFallbackShadowElevationInHighContrast() {
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var activePaletteKey by mutableStateOf("liquid_glass")
        var activeNavChrome by mutableStateOf(NavChrome.LIQUID_GLASS)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = activePack,
                glassEffectsEnabled = true,
                highContrastOverride = highContrast,
            ) {
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = activeNavChrome,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = defaultDesktopFloaters(),
                            ),
                        ),
                    ) {
                        Box(modifier = Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(
            "Active Liquid Glass menu bar must suppress drop shadow before High Contrast",
            0f,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Active Liquid Glass taskbar must suppress drop shadow before High Contrast",
            0f,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val expectedLiquidGlassPx = with(composeRule.density) { 6.dp.toPx() }
        assertEquals(
            "High Contrast Liquid Glass menu bar must restore 6.dp drop shadow",
            expectedLiquidGlassPx,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "High Contrast Liquid Glass taskbar must restore 6.dp drop shadow",
            expectedLiquidGlassPx,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        composeRule.runOnIdle {
            activePack = LayoutPacks.ORBITAL
            activePaletteKey = "orbital_dark"
            activeNavChrome = NavChrome.ORBITAL_HUD
            highContrast = false
        }
        composeRule.waitForIdle()

        assertEquals(
            "Active ORBITAL_HUD menu bar must suppress drop shadow before High Contrast",
            0f,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "Active ORBITAL_HUD taskbar must suppress drop shadow before High Contrast",
            0f,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val expectedOrbitalPx = with(composeRule.density) { 6.dp.toPx() }
        assertEquals(
            "High Contrast ORBITAL_HUD menu bar must restore 6.dp drop shadow",
            expectedOrbitalPx,
            nodeShadowElevations("desktop_menu_bar").maxOrNull() ?: 0f,
            0.01f,
        )
        assertEquals(
            "High Contrast ORBITAL_HUD taskbar must restore 6.dp drop shadow",
            expectedOrbitalPx,
            nodeShadowElevations("desktop_taskbar").maxOrNull() ?: 0f,
            0.01f,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun frostedCapsuleDesktopBars_clearSemicircularEndcapsAcrossDensitiesAndBalanceTaskbarAt1024Dp() {
        val floaters = defaultDesktopFloaters().map { floater ->
            if (floater.id == "inventory") {
                floater.copy(isOpen = true, isMinimized = false, isFocused = true)
            } else {
                floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        val capsuleCases = listOf(
            Triple(LayoutPacks.ORBITAL, "orbital_dark", NavChrome.ORBITAL_HUD),
            Triple(LayoutPacks.LIQUID_GLASS, "liquid_glass", NavChrome.LIQUID_GLASS),
        )
        var activePack by mutableStateOf(capsuleCases.first())
        var activeDensity by mutableStateOf(DensityProfile.COMPACT)

        composeRule.setContent {
            val (baseLayout, paletteKey, navChrome) = activePack
            val layout = baseLayout.copy(densityProfile = activeDensity)
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey(paletteKey),
                    layout = layout,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = navChrome,
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = floaters,
                                    camHudActive = true,
                                ),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }

        val placeholderText = ApplicationProvider
            .getApplicationContext<TestLinkpointApp>()
            .getString(R.string.shell_desktop_nearby_chat_placeholder)

        for (packCase in capsuleCases) {
            for (densityProfile in DensityProfile.entries) {
                composeRule.runOnIdle {
                    activePack = packCase
                    activeDensity = densityProfile
                }
                composeRule.waitForIdle()

                val label = "${packCase.first.key}/$densityProfile"
                val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
                val leadingMenuBounds = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
                val trailingMenuBounds = composeRule.onNodeWithTag("desktop_status_theme_trigger").getUnclippedBoundsInRoot()
                val expectedMenuClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                    barHeight = menuBounds.height,
                    verticalPadding = 0.dp,
                )

                assertTrue(
                    "$label: leading menu trigger (${leadingMenuBounds.left}) must clear menu capsule left endcap (${menuBounds.left} + $expectedMenuClearance)",
                    leadingMenuBounds.left - menuBounds.left >= expectedMenuClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: trailing status button (${trailingMenuBounds.right}) must clear menu capsule right endcap (${menuBounds.right} - $expectedMenuClearance)",
                    menuBounds.right - trailingMenuBounds.right >= expectedMenuClearance - 0.5.dp,
                )

                val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
                val chatFormBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
                val dockRowBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getUnclippedBoundsInRoot()
                val floaterPillsBounds = composeRule.onNodeWithTag("desktop_taskbar_floater_pills").getUnclippedBoundsInRoot()
                val expectedTaskbarClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                    barHeight = taskbarBounds.height,
                    verticalPadding = 2.dp,
                )

                assertTrue(
                    "$label: leading chat form (${chatFormBounds.left}) must clear taskbar left endcap (${taskbarBounds.left} + $expectedTaskbarClearance)",
                    chatFormBounds.left - taskbarBounds.left >= expectedTaskbarClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: trailing dock strip (${dockRowBounds.right}) must clear taskbar right endcap (${taskbarBounds.right} - $expectedTaskbarClearance)",
                    taskbarBounds.right - dockRowBounds.right >= expectedTaskbarClearance - 0.5.dp,
                )
                assertTrue(
                    "$label: floater pills strip must retain visible width at 1024.dp (width=${floaterPillsBounds.width})",
                    floaterPillsBounds.width >= 100.dp,
                )
                val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").assertIsDisplayed()
                for (dockButton in defaultDesktopDockButtons()) {
                    val _ = composeRule.onNodeWithTag("desktop_dock_btn_${dockButton.id.id}").assertIsDisplayed()
                }

                // Inline chat placeholder text must clear the 999.dp pill border of DesktopInlineChatInput.
                val placeholderBounds = composeRule
                    .onNodeWithText(placeholderText, useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                val densityTokens = LookResolver.densityTokensFor(densityProfile)
                val expectedChatTextClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
                    barHeight = chatFormBounds.height,
                    verticalPadding = densityTokens.microSpacing,
                )
                assertTrue(
                    "$label: chat placeholder (${placeholderBounds.left}) must clear chat pill left endcap (${chatFormBounds.left} + $expectedChatTextClearance)",
                    placeholderBounds.left - chatFormBounds.left >= expectedChatTextClearance - 0.5.dp,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun frostedCapsuleDesktopBars_keepScrolledMenuAndDockViewportsInsideEndcapClearance() {
        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("orbital_dark"),
                    layout = LayoutPacks.ORBITAL.copy(densityProfile = DensityProfile.COMPACT),
                ) {
                    Box(Modifier.size(width = 720.dp, height = 900.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.ORBITAL_HUD,
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    camHudActive = true,
                                ),
                            ),
                        ) {
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_help").performScrollTo()
        val lastDockId = defaultDesktopDockButtons().last().id.id
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_$lastDockId").performScrollTo()
        composeRule.waitForIdle()

        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row").getBoundsInRoot()
        val expectedMenuClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = menuBounds.height,
            verticalPadding = 0.dp,
        )
        assertTrue(
            "Scrolled menu row viewport (${menuRowBounds.left}) must clear left capsule endcap (${menuBounds.left} + $expectedMenuClearance)",
            menuRowBounds.left - menuBounds.left >= expectedMenuClearance - 0.5.dp,
        )

        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val dockRowBounds = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").getBoundsInRoot()
        val expectedTaskbarClearance = LookResolver.resolveCapsuleEndcapHorizontalInset(
            barHeight = taskbarBounds.height,
            verticalPadding = 2.dp,
        )
        assertTrue(
            "Scrolled dock row viewport (${dockRowBounds.right}) must clear right capsule endcap (${taskbarBounds.right} - $expectedTaskbarClearance)",
            taskbarBounds.right - dockRowBounds.right >= expectedTaskbarClearance - 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun nonCapsuleDesktopBars_preserveBaseHorizontalPadding() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.POLISHED,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val densityTokens = LookResolver.densityTokensFor(LayoutPacks.POLISHED)
        val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
        val leadingMenuBounds = composeRule.onNodeWithTag("desktop_menu_header_file").getUnclippedBoundsInRoot()
        assertEquals(
            "Non-capsule POLISHED menu bar must retain compactSpacing horizontal padding",
            densityTokens.compactSpacing.value,
            (leadingMenuBounds.left - menuBounds.left).value,
            1.0f,
        )

        val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
        val chatFormBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        assertEquals(
            "Non-capsule POLISHED taskbar must retain textButtonHorizontalPadding",
            densityTokens.textButtonHorizontalPadding.value,
            (chatFormBounds.left - taskbarBounds.left).value,
            1.0f,
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuButtonsRow_activationNonceFocusesHeaderAndTogglesRelease_andEscapeReleasesClosedHeaderFocus() {
        var activationNonce by mutableIntStateOf(0)
        var releaseCount by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.POLISHED,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                menuBarActivationNonce = activationNonce,
                                onReleaseMenuFocus = { releaseCount++ },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val fileHeader = composeRule.onNodeWithTag("desktop_menu_header_file")
        val editHeader = composeRule.onNodeWithTag("desktop_menu_header_edit")
        val _ = fileHeader.assertIsNotFocused()

        // First activation nonce focuses the active header (File)
        activationNonce++
        composeRule.waitForIdle()
        val _ = fileHeader.assertIsFocused()
        assertEquals(0, releaseCount)

        // Arrow right moves focus to Edit
        val _ = fileHeader.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        val _ = editHeader.assertIsFocused()

        // Pressing Escape on a closed header releases focus without re-focusing the header
        val _ = editHeader.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, releaseCount)

        // Activation nonce while header is already focused toggles and calls onReleaseMenuFocus
        val _ = editHeader.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = editHeader.assertIsFocused()
        activationNonce++
        composeRule.waitForIdle()
        assertEquals(2, releaseCount)

        // Open dropdown on Edit, press Escape -> closes dropdown, keeps focus on Edit, does NOT release
        val _ = editHeader.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val editDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertIsDisplayed()
        val _ = editDropdown.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertDoesNotExist()
        val _ = editHeader.assertIsFocused()
        assertEquals(2, releaseCount)

        // Open dropdown on Edit, press F10 -> closes dropdown AND releases focus
        val _ = editHeader.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val reopenedDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertIsDisplayed()
        val _ = reopenedDropdown.performKeyInput { pressKey(Key.F10) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_menu_dropdown_edit").assertDoesNotExist()
        assertEquals(3, releaseCount)
    }

    @Test
    fun desktopTaskbar_preservesDraftOnIgnoredOrErrorAndSurfacesFeedback() {
        val snackbarHostState = SnackbarHostState()
        var nextResult: SlashCommandDispatchResult = SlashCommandDispatchResult.Ignored
        val submitted = mutableListOf<String>()

        composeRule.setContent {
            CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    onSendNearbyChat = { message ->
                                        submitted += message
                                        nextResult
                                    },
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chatInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        // 1. Disconnected (Ignored) on valid chat preserves draft without surfacing a slash validation error.
        chatInput.performTextInput("Offline hello")
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("Offline hello"), submitted)
        val _ = chatInput.assertTextContains("Offline hello", substring = true)
        composeRule.onNodeWithTag("desktop_taskbar_chat_error").assertDoesNotExist()

        // 2. Invalid slash command (Ignored) preserves draft and surfaces validation error.
        chatInput.performTextReplacement("/tp")
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        val _ = chatInput.assertTextContains("/tp", substring = true)
        val errorNode = composeRule.onNodeWithTag("desktop_taskbar_chat_error").fetchSemanticsNode()
        val validationMsg = errorNode.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
        assertTrue("Expected /tp usage error, got '$validationMsg'", validationMsg.contains("/tp"))
        assertEquals(validationMsg, snackbarHostState.currentSnackbarData?.visuals?.message)

        // 3. Status result clears draft and surfaces status politely.
        nextResult = SlashCommandDispatchResult.Status("Draw distance set to 128 m")
        chatInput.performTextReplacement("/dd 128")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_taskbar_chat_error").assertDoesNotExist()
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals("", chatInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text)
        val statusNode = composeRule.onNodeWithTag("desktop_taskbar_chat_status").fetchSemanticsNode()
        val statusMsg = statusNode.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull().orEmpty()
        assertEquals("Draw distance set to 128 m", statusMsg)
        assertEquals("Draw distance set to 128 m", snackbarHostState.currentSnackbarData?.visuals?.message)

        // 4. Error with clearInput = false preserves draft and surfaces error assertively.
        nextResult = SlashCommandDispatchResult.Error("No nearby resident matching \"Nobody\"", clearInput = false)
        chatInput.performTextInput("/tp2 Nobody")
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        val _ = chatInput.assertTextContains("/tp2 Nobody", substring = true)
        val errNoClearNode = composeRule.onNodeWithTag("desktop_taskbar_chat_error").fetchSemanticsNode()
        assertEquals(
            "No nearby resident matching \"Nobody\"",
            errNoClearNode.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull(),
        )

        // 5. Error with clearInput = true clears draft and surfaces error.
        nextResult = SlashCommandDispatchResult.Error("Teleport restricted", clearInput = true)
        chatInput.performTextReplacement("/gth 500")
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals("", chatInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text)
        val errClearNode = composeRule.onNodeWithTag("desktop_taskbar_chat_error").fetchSemanticsNode()
        assertEquals(
            "Teleport restricted",
            errClearNode.config.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull(),
        )
    }

    @Test
    fun desktopTaskbar_routesSlashAndChannelCommandsThroughSharedDispatch() {
        val dispatched = mutableListOf<Triple<String, Int, Int>>()
        val dir = kotlin.io.path.createTempDirectory("desktop-quick-chat-dispatch").toFile()
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        // Executor-backed dispatcher, not a real dispatcher (guardrail).
        val ioExecutor = Executors.newFixedThreadPool(4) { runnable ->
            Thread(runnable, "test-desktop-session-io").apply { isDaemon = true }
        }
        val scope = CoroutineScope(SupervisorJob() + ioExecutor.asCoroutineDispatcher())
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                onSendNearbyChat = { raw ->
                                    dispatchChatOrSlashCommandResult(
                                        session = session,
                                        raw = raw,
                                        range = LocalChatRange.SAY,
                                        onSendChat = { text, chatType, channel ->
                                            dispatched += Triple(text, chatType, channel)
                                        },
                                    )
                                },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chatInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        try {
            // 1. Disconnected session returns Ignored, does not send, and preserves draft.
            assertTrue(session.state.value != ConnectionState.CONNECTED)
            chatInput.performTextInput("/123 hello")
            val _ = sayButton.performClick()
            composeRule.waitForIdle()
            assertTrue("Disconnected quick chat must not dispatch", dispatched.isEmpty())
            val _ = chatInput.assertTextContains("/123 hello", substring = true)

            // 2. Connect to LocalGridServer -> /123 hello and /me nods route through shared slash dispatch.
            LocalGridServer(dir.resolve("residents.properties"), "127.0.0.1", httpPort = 0, udpPort = 0).use { server ->
                server.start()
                val grid = Grid("local", "Linkpoint Local", server.endpoint.loginUrl)
                runBlocking {
                    val login = LoginClient.login(http, LoginRequest(grid, "QuickChat Tester", "local", deviceId = "dev-quick-chat"))
                    session.connect(login)
                }

                val _ = sayButton.performClick()
                composeRule.waitForIdle()
                assertEquals(listOf(Triple("hello", 1, 123)), dispatched)
                assertEquals("", chatInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text)

                chatInput.performTextInput("/me nods")
                val _ = sayButton.performClick()
                composeRule.waitForIdle()
                assertEquals(
                    listOf(
                        Triple("hello", 1, 123),
                        Triple("/me nods", 1, 0),
                    ),
                    dispatched,
                )
                assertEquals("", chatInput.fetchSemanticsNode().config.getOrNull(SemanticsProperties.EditableText)?.text)

                runBlocking { session.logout() }
            }
        } finally {
            scope.cancel()
            ioExecutor.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopInlineChatInput_escapeClearsFocusAndRestoresShortcutsAndMovement() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.worldInput.worldActive = true
        host.worldInput.overlayOpen = false
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }

        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        var observedViewportFocusReturnNonce by mutableIntStateOf(0)
        var surfaceHasViewFocus by mutableStateOf(false)
        var surfaceViewRef: View? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            onViewportFocusReturnNonceChanged = { nonce ->
                                observedViewportFocusReturnNonce = nonce
                            },
                            worldViewportOverride = { isWorldVisible, _, _, _ ->
                                val viewportHoldsFocus = resolveViewportHoldsFocus(
                                    theaterCockpitActive = false,
                                    theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                                    composeHudFocused = false,
                                    surfaceHasViewFocus = surfaceHasViewFocus,
                                    anyOverlayOpen = host.worldInput.overlayOpen,
                                    textInputFocused = host.worldInput.textInputFocused,
                                    imeVisible = false,
                                )
                                LaunchedEffect(isWorldVisible, viewportHoldsFocus) {
                                    host.worldInput.viewportFocused = isWorldVisible && viewportHoldsFocus
                                }
                                LaunchedEffect(observedViewportFocusReturnNonce) {
                                    if (observedViewportFocusReturnNonce > 0 &&
                                        isWorldVisible &&
                                        !host.worldInput.overlayOpen &&
                                        !host.worldInput.textInputFocused
                                    ) {
                                        val _ = surfaceViewRef?.requestFocus()
                                    }
                                }
                                AndroidView(
                                    factory = { ctx ->
                                        View(ctx).apply {
                                            isFocusable = true
                                            isFocusableInTouchMode = true
                                            setOnFocusChangeListener { _, hasFocus ->
                                                surfaceHasViewFocus = hasFocus
                                            }
                                            surfaceViewRef = this
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize().testTag("stub_world_viewport"),
                                )
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                val _ = surfaceViewRef?.requestFocus()
            }
            composeRule.waitForIdle()
            assertTrue("Viewport surface must start with real view focus", surfaceHasViewFocus)
            assertTrue("WorldInput.viewportFocused must derive from WorldViewportFocus", host.worldInput.viewportFocused)

            // Focus DesktopInlineChatInput -> surface loses view focus, textInputFocused is true, movement & Ctrl+I suppressed.
            val chatInput = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
            val _ = chatInput.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = chatInput.assertIsFocused()
            assertTrue(host.worldInput.textInputFocused)
            assertFalse("Viewport must lose view focus while chat input is focused", host.worldInput.viewportFocused)
            assertFalse(host.worldInput.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true))

            val _ = chatInput.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertFalse(
                "Ctrl+I must be suppressed while DesktopInlineChatInput is focused",
                host.layoutState.value.panels["inventory"]?.open == true,
            )

            // Press Escape -> clears focus, increments viewportFocusReturnNonce, restores real viewport focus, WASD, and Ctrl+I.
            val nonceBeforeEscape = observedViewportFocusReturnNonce
            val _ = chatInput.performKeyInput { pressKey(Key.Escape) }
            composeRule.waitForIdle()
            val _ = chatInput.assertIsNotFocused()
            assertFalse(host.worldInput.textInputFocused)
            assertEquals(
                "Escape in DesktopInlineChatInput must increment viewportFocusReturnNonce",
                nonceBeforeEscape + 1,
                observedViewportFocusReturnNonce,
            )
            assertTrue("Viewport surface must regain Android View focus after Escape", surfaceHasViewFocus)
            assertTrue("WorldInput.viewportFocused must become true via WorldViewportFocus", host.worldInput.viewportFocused)
            assertTrue(host.worldInput.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true))
            host.worldInput.clearHeld()

            assertEquals(
                DesktopMenuAction.ToggleFloater("inventory"),
                resolveDesktopShortcutAction(
                    key = Key.I,
                    type = KeyEventType.KeyDown,
                    isCtrlPressed = true,
                    isShiftPressed = false,
                    isAltPressed = false,
                    textInputFocused = host.worldInput.textInputFocused,
                    hasOpenModal = false,
                    isDesktopModeEnabled = true,
                ),
            )
            val flyDockBtn = composeRule.onNodeWithTag("desktop_dock_btn_fly")
            val _ = flyDockBtn.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = flyDockBtn.performKeyInput {
                withKeyDown(Key.CtrlLeft) { pressKey(Key.I) }
            }
            composeRule.waitForIdle()
            assertTrue(
                "Ctrl+I must resume after Escape releases DesktopInlineChatInput focus",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
        } finally {
            host.worldInput.clearHeld()
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_openingFloaterGivesFocusToFloaterInStandardTheme() {
        verifyMenuBarOpeningFloaterGivesFocusToFloater(LayoutPacks.DEFAULT)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_openingFloaterGivesFocusToFloaterInFrostedCapsuleTheme() {
        verifyMenuBarOpeningFloaterGivesFocusToFloater(LayoutPacks.LIQUID_GLASS)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun verifyMenuBarOpeningFloaterGivesFocusToFloater(layoutPack: app.linkpoint.viewer.theme.LayoutPack) {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.worldInput.worldActive = true
        host.worldInput.overlayOpen = false
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        var observedNonce = 0
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = layoutPack,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            onViewportFocusReturnNonceChanged = { observedNonce = it },
                            worldViewportOverride = { _, _, _, _ ->
                                Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
            }
            composeRule.waitForIdle()

            // 1. Open View menu and click Inventory item
            val viewHeader = composeRule.onNodeWithTag("desktop_menu_header_view")
            val _ = viewHeader.performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("desktop_menu_item_view_floater_inventory").performClick()
            composeRule.waitForIdle()

            assertTrue(
                "${layoutPack.key}: Inventory floater must open",
                host.layoutState.value.panels["inventory"]?.open == true,
            )
            val _ = viewHeader.assertIsNotFocused()
            val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsFocused()
            assertEquals(
                "${layoutPack.key}: Opening a floater must not force viewportFocusReturnNonce",
                0,
                observedNonce,
            )

            // 2. Open View menu via keyboard and press Enter on the first interactive item (radar)
            val _ = viewHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = viewHeader.performKeyInput { pressKey(Key.DirectionDown) }
            composeRule.waitForIdle()
            val viewDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_view").assertIsDisplayed()
            val _ = viewDropdown.performKeyInput { pressKey(Key.Enter) }
            composeRule.waitForIdle()
            assertTrue(
                "${layoutPack.key}: Radar floater must open on Enter",
                host.layoutState.value.panels["radar"]?.open == true,
            )
            val _ = viewHeader.assertIsNotFocused()
            val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsFocused()
            assertEquals(
                "${layoutPack.key}: Opening a floater via Enter must not force viewportFocusReturnNonce",
                0,
                observedNonce,
            )
        } finally {
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopMenuBar_worldCommandAndOutsideDismissalReturnRealViewportFocus() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.worldInput.worldActive = true
        host.worldInput.overlayOpen = false
        host.setDesktopFloatersEnabled(true)
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    if (id == "world_3d") panel else panel.copy(open = false, minimised = false)
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        var observedViewportFocusReturnNonce by mutableIntStateOf(0)
        var surfaceHasViewFocus by mutableStateOf(false)
        var surfaceViewRef: View? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            onViewportFocusReturnNonceChanged = { observedViewportFocusReturnNonce = it },
                            worldViewportOverride = { isWorldVisible, _, _, _ ->
                                val viewportHoldsFocus = resolveViewportHoldsFocus(
                                    theaterCockpitActive = false,
                                    theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                                    composeHudFocused = false,
                                    surfaceHasViewFocus = surfaceHasViewFocus,
                                    anyOverlayOpen = host.worldInput.overlayOpen,
                                    textInputFocused = host.worldInput.textInputFocused,
                                    imeVisible = false,
                                )
                                LaunchedEffect(isWorldVisible, viewportHoldsFocus) {
                                    host.worldInput.viewportFocused = isWorldVisible && viewportHoldsFocus
                                }
                                LaunchedEffect(observedViewportFocusReturnNonce) {
                                    if (observedViewportFocusReturnNonce > 0 &&
                                        isWorldVisible &&
                                        !host.worldInput.overlayOpen &&
                                        !host.worldInput.textInputFocused
                                    ) {
                                        val _ = surfaceViewRef?.requestFocus()
                                    }
                                }
                                AndroidView(
                                    factory = { ctx ->
                                        View(ctx).apply {
                                            isFocusable = true
                                            isFocusableInTouchMode = true
                                            setOnFocusChangeListener { _, hasFocus ->
                                                surfaceHasViewFocus = hasFocus
                                            }
                                            surfaceViewRef = this
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize().testTag("stub_world_viewport"),
                                )
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                val _ = surfaceViewRef?.requestFocus()
            }
            composeRule.waitForIdle()
            assertTrue(host.worldInput.viewportFocused)

            // 1. World command via menu item click (World -> Fly) releases menu focus and restores viewport focus
            val worldHeader = composeRule.onNodeWithTag("desktop_menu_header_world")
            val _ = worldHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            assertFalse(host.worldInput.viewportFocused)

            val _ = worldHeader.performClick()
            composeRule.waitForIdle()
            val nonceBeforeWorldAction = observedViewportFocusReturnNonce
            val _ = composeRule.onNodeWithTag("desktop_menu_item_world_fly").performClick()
            composeRule.waitForIdle()

            val _ = worldHeader.assertIsNotFocused()
            assertEquals(nonceBeforeWorldAction + 1, observedViewportFocusReturnNonce)
            assertTrue(surfaceHasViewFocus)
            assertTrue(host.worldInput.viewportFocused)
            assertTrue(host.worldInput.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true))
            host.worldInput.clearHeld()

            // 2. Escape inside open dropdown focuses header; second Escape releases focus to viewport
            val _ = worldHeader.performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = worldHeader.performKeyInput { pressKey(Key.DirectionDown) }
            composeRule.waitForIdle()
            val worldDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_world").assertIsDisplayed()
            val nonceBeforeDropdownEscape = observedViewportFocusReturnNonce
            val _ = worldDropdown.performKeyInput { pressKey(Key.Escape) }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_dropdown_world").assertDoesNotExist()
            val _ = worldHeader.assertIsFocused()
            assertEquals(nonceBeforeDropdownEscape, observedViewportFocusReturnNonce)

            val _ = worldHeader.performKeyInput { pressKey(Key.Escape) }
            composeRule.waitForIdle()
            val _ = worldHeader.assertIsNotFocused()
            assertEquals(nonceBeforeDropdownEscape + 1, observedViewportFocusReturnNonce)
            assertTrue(surfaceHasViewFocus)
            assertTrue(host.worldInput.viewportFocused)

            // 3. Outside / back dismissal of open dropdown (onDismissRequest) closes without restoring header focus and returns viewport focus
            val _ = worldHeader.performClick()
            composeRule.waitForIdle()
            val dismissedDropdown = composeRule.onNodeWithTag("desktop_menu_dropdown_world").assertIsDisplayed()
            val nonceBeforeDismiss = observedViewportFocusReturnNonce
            val _ = dismissedDropdown.performKeyInput { pressKey(Key.Back) }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_dropdown_world").assertDoesNotExist()
            val _ = worldHeader.assertIsNotFocused()
            assertEquals(nonceBeforeDismiss + 1, observedViewportFocusReturnNonce)
            assertTrue(surfaceHasViewFocus)
            assertTrue(host.worldInput.viewportFocused)
            assertTrue(host.worldInput.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true))
            host.worldInput.clearHeld()
        } finally {
            host.worldInput.clearHeld()
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun desktopTaskbar_escapeFromControlsClearsFocusAndReturnsRealViewportFocus() {
        val host = testHost()
        val previousLayout = host.layoutState.value
        val previousFloatersEnabled = host.desktopFloatersEnabled.value
        host.worldInput.worldActive = true
        host.worldInput.overlayOpen = false
        host.setDesktopFloatersEnabled(true)
        // Keep one minimized floater so a taskbar floater pill is rendered without an open visible floater
        host.layoutPackController.updateState { current ->
            current.copy(
                panels = current.panels.mapValues { (id, panel) ->
                    when (id) {
                        "world_3d" -> panel
                        "inventory" -> panel.copy(open = true, minimised = true)
                        else -> panel.copy(open = false, minimised = false)
                    }
                },
            )
        }
        val _ = host.requestAppNavigation(tab = "WORLD")
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null
        var observedViewportFocusReturnNonce by mutableIntStateOf(0)
        var surfaceHasViewFocus by mutableStateOf(false)
        var surfaceViewRef: View? = null
        try {
            composeRule.setContent {
                inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
                CompositionLocalProvider(
                    LocalDensity provides Density(density = 0.5f, fontScale = 1f),
                    LocalWindowPosture provides WindowPostureState.FLAT,
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.WIN95,
                    ) {
                        Main(
                            host = host,
                            state = ConnectionState.CONNECTED,
                            onViewportFocusReturnNonceChanged = { observedViewportFocusReturnNonce = it },
                            worldViewportOverride = { isWorldVisible, _, _, _ ->
                                val viewportHoldsFocus = resolveViewportHoldsFocus(
                                    theaterCockpitActive = false,
                                    theaterCockpitTab = TouchCockpitTab.TRACKPAD,
                                    composeHudFocused = false,
                                    surfaceHasViewFocus = surfaceHasViewFocus,
                                    anyOverlayOpen = host.worldInput.overlayOpen,
                                    textInputFocused = host.worldInput.textInputFocused,
                                    imeVisible = false,
                                )
                                LaunchedEffect(isWorldVisible, viewportHoldsFocus) {
                                    host.worldInput.viewportFocused = isWorldVisible && viewportHoldsFocus
                                }
                                LaunchedEffect(observedViewportFocusReturnNonce) {
                                    if (observedViewportFocusReturnNonce > 0 &&
                                        isWorldVisible &&
                                        !host.worldInput.overlayOpen &&
                                        !host.worldInput.textInputFocused
                                    ) {
                                        val _ = surfaceViewRef?.requestFocus()
                                    }
                                }
                                AndroidView(
                                    factory = { ctx ->
                                        View(ctx).apply {
                                            isFocusable = true
                                            isFocusableInTouchMode = true
                                            setOnFocusChangeListener { _, hasFocus ->
                                                surfaceHasViewFocus = hasFocus
                                            }
                                            surfaceViewRef = this
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize().testTag("stub_world_viewport"),
                                )
                            },
                        )
                    }
                }
            }
            composeRule.waitForIdle()
            composeRule.runOnUiThread {
                val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
                val _ = surfaceViewRef?.requestFocus()
            }
            composeRule.waitForIdle()
            assertTrue(host.worldInput.viewportFocused)

            val taskbarControlTags = listOf(
                "win95_start_button",
                "desktop_floater_pill_inventory_minimized",
                "desktop_taskbar_cam_hud_toggle",
                "desktop_dock_btn_fly",
            )
            for (tag in taskbarControlTags) {
                val control = composeRule.onNodeWithTag(tag)
                val _ = control.performSemanticsAction(SemanticsActions.RequestFocus)
                composeRule.waitForIdle()
                val _ = control.assertIsFocused()
                assertFalse("Viewport must lose focus while $tag is focused", host.worldInput.viewportFocused)

                val nonceBefore = observedViewportFocusReturnNonce
                val _ = control.performKeyInput { pressKey(Key.Escape) }
                composeRule.waitForIdle()
                val _ = control.assertIsNotFocused()
                assertEquals(
                    "Escape on $tag must increment viewportFocusReturnNonce",
                    nonceBefore + 1,
                    observedViewportFocusReturnNonce,
                )
                assertTrue("Viewport surface must regain focus after Escape on $tag", surfaceHasViewFocus)
                assertTrue("WorldInput.viewportFocused must restore after Escape on $tag", host.worldInput.viewportFocused)
                assertTrue(
                    "WASD movement must work after Escape on $tag",
                    host.worldInput.dispatchKeyDirect(android.view.KeyEvent.KEYCODE_W, down = true),
                )
                host.worldInput.clearHeld()
            }
        } finally {
            host.worldInput.clearHeld()
            host.setDesktopFloatersEnabled(previousFloatersEnabled)
            host.layoutPackController.updateState { previousLayout }
        }
    }

    private fun nodeShadowElevations(tag: String): List<Float> {
        val node = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
        return extractModifierShadowElevations(node.layoutInfo.getModifierInfo().map { it.modifier })
    }

    private fun extractModifierShadowElevations(modifiers: List<Modifier>): List<Float> = modifiers.mapNotNull { modifier ->
        generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .firstOrNull { field ->
                field.name == "shadowElevation" &&
                    (field.type == Float::class.javaPrimitiveType || field.type == Float::class.javaObjectType)
            }
            ?.let { field ->
                field.isAccessible = true
                field.get(modifier) as? Float
            }
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = kotlin.math.round(bounds.left).toInt().coerceIn(0, fullBitmap.width - 1)
        val top = kotlin.math.round(bounds.top).toInt().coerceIn(0, fullBitmap.height - 1)
        val width = kotlin.math.round(bounds.width).toInt().coerceIn(1, fullBitmap.width - left)
        val height = kotlin.math.round(bounds.height).toInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private data class ArtDecoFramePixelSamples(
        val topLeftCorner: Int,
        val topRightCorner: Int,
        val bottomLeftCorner: Int,
        val bottomRightCorner: Int,
        val topPerimeter: Int,
        val bottomPerimeter: Int,
        val leftPerimeter: Int,
        val rightPerimeter: Int,
        val interiorFill: Int,
    ) {
        val cornerPixels: List<Int>
            get() = listOf(topLeftCorner, topRightCorner, bottomLeftCorner, bottomRightCorner)

        val perimeterPixels: List<Int>
            get() = listOf(topPerimeter, bottomPerimeter, leftPerimeter, rightPerimeter)
    }

    private fun captureArtDecoFramePixelSamples(
        rootView: View,
        tag: String,
        density: Density,
        shaded: Boolean,
    ): ArtDecoFramePixelSamples {
        val bitmap = captureNodeBitmap(rootView, tag)
        return try {
            with(density) {
                val w = bitmap.width.toFloat()
                val h = bitmap.height.toFloat()
                val bracketPx = 1.5.dp.toPx().coerceIn(1f, 2.dp.toPx())
                val halfBracket = bracketPx / 2f
                val maxCornerSpan = (minOf(w, h) * 0.22f).coerceAtLeast(2f)
                val outerLen = 10.dp.toPx().coerceAtMost(maxCornerSpan)
                val insetPx = 3.dp.toPx().coerceAtMost(maxCornerSpan * 0.45f)
                val armOffset = (halfBracket + minOf(outerLen * 0.5f, insetPx.coerceAtLeast(1f)))
                    .roundToInt()
                    .coerceIn(1, (bitmap.width / 2 - 1).coerceAtLeast(1))
                val topEdgeY = (halfBracket * 0.5f).toInt().coerceIn(0, bitmap.height - 1)
                val bottomEdgeY = (bitmap.height - 1 - topEdgeY).coerceIn(0, bitmap.height - 1)
                val leftEdgeX = (halfBracket * 0.5f).toInt().coerceIn(0, bitmap.width - 1)
                val rightEdgeX = (bitmap.width - 1 - leftEdgeX).coerceIn(0, bitmap.width - 1)
                val interiorY = if (shaded) bitmap.height / 2 else (bitmap.height * 3) / 4

                ArtDecoFramePixelSamples(
                    topLeftCorner = bitmap.getPixel(armOffset, topEdgeY),
                    topRightCorner = bitmap.getPixel(bitmap.width - 1 - armOffset, topEdgeY),
                    bottomLeftCorner = bitmap.getPixel(armOffset, bottomEdgeY),
                    bottomRightCorner = bitmap.getPixel(bitmap.width - 1 - armOffset, bottomEdgeY),
                    topPerimeter = bitmap.getPixel(bitmap.width / 2, topEdgeY),
                    bottomPerimeter = bitmap.getPixel(bitmap.width / 2, bottomEdgeY),
                    leftPerimeter = bitmap.getPixel(leftEdgeX, bitmap.height / 2),
                    rightPerimeter = bitmap.getPixel(rightEdgeX, bitmap.height / 2),
                    interiorFill = bitmap.getPixel(bitmap.width / 2, interiorY),
                )
            }
        } finally {
            bitmap.recycle()
        }
    }

    private fun assertArtDecoSteppedFrameVisible(
        samples: ArtDecoFramePixelSamples,
        stateLabel: String,
    ) {
        samples.cornerPixels.forEachIndexed { index, pixel ->
            assertNotEquals(
                "Art Deco corner bracket #$index ($stateLabel) must differ from interior surface fill",
                samples.interiorFill,
                pixel,
            )
        }
        samples.perimeterPixels.forEachIndexed { index, pixel ->
            assertNotEquals(
                "Art Deco outer perimeter edge #$index ($stateLabel) must differ from interior surface fill",
                samples.interiorFill,
                pixel,
            )
        }
    }

    @Test
    fun desktopMenuTelemetryLayout_progressivelyCompactsByWidthAndFontScale() {
        val wide = resolveDesktopMenuTelemetryLayout(menuBarWidth = 1024.dp, fontScale = 1.0f)
        assertEquals(180.dp, wide.regionMaxWidth)
        assertTrue(wide.showRegion)
        assertTrue(wide.showFps)
        assertTrue(wide.showClock)
        assertTrue(wide.stargate.showChevronStrip)
        assertTrue(wide.stargate.showReadout)

        val medium = resolveDesktopMenuTelemetryLayout(menuBarWidth = 840.dp, fontScale = 1.0f)
        assertTrue("Region max width should narrow below 180dp at 840dp", medium.regionMaxWidth < 180.dp)
        assertTrue(medium.showRegion)
        assertTrue(medium.showFps)
        assertTrue(medium.showClock)
        assertTrue(medium.stargate.showChevronStrip)
        assertFalse(medium.stargate.showReadout)

        val scaled15x = resolveDesktopMenuTelemetryLayout(menuBarWidth = 1024.dp, fontScale = 1.5f)
        assertTrue("Region max width should narrow further at 1024dp 1.5x", scaled15x.regionMaxWidth < medium.regionMaxWidth)
        assertTrue(scaled15x.showRegion)
        assertTrue(scaled15x.showFps)
        assertTrue(scaled15x.showClock)
        assertTrue(scaled15x.stargate.showChevronStrip)
        assertFalse(scaled15x.stargate.showReadout)

        val compact = resolveDesktopMenuTelemetryLayout(menuBarWidth = 600.dp, fontScale = 1.0f)
        assertTrue(compact.showRegion)
        assertFalse("FPS should hide on compact effective width (600dp)", compact.showFps)
        assertFalse("Clock should hide on compact effective width (600dp)", compact.showClock)
        assertTrue(compact.stargate.showChevronStrip)
        assertFalse(compact.stargate.showReadout)

        val tight20x = resolveDesktopMenuTelemetryLayout(menuBarWidth = 1024.dp, fontScale = 2.0f)
        assertFalse("Region should collapse on tight effective width (512dp)", tight20x.showRegion)
        assertFalse("FPS should collapse on tight effective width (512dp)", tight20x.showFps)
        assertFalse("Clock should collapse on tight effective width (512dp)", tight20x.showClock)
        assertFalse("Stargate chevron strip should collapse on tight effective width (512dp)", tight20x.stargate.showChevronStrip)
        assertFalse("Stargate readout should collapse on tight effective width (512dp)", tight20x.stargate.showReadout)
    }

    @Test
    fun desktopMenuBar_keepsAllSixMenusUnclippedAt1024dpAt1xAnd15xAcrossStandardWinampAndWin95() {
        var activeShell by mutableStateOf(NavChrome.BOTTOM_DOCK)
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val (palette, layout) = when (activeShell) {
                NavChrome.WINAMP_CLASSIC -> Palettes.byKey("winamp_classic") to LayoutPacks.WINAMP
                NavChrome.WIN95_CLASSIC -> Palettes.byKey("win95_classic") to LayoutPacks.WIN95
                else -> Palettes.ALL.first() to LayoutPacks.DEFAULT
            }
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = activeShell,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        ) {
                            Text("Desktop Menu Visibility Viewport")
                        }
                    }
                }
            }
        }

        for (shell in listOf(NavChrome.BOTTOM_DOCK, NavChrome.WINAMP_CLASSIC, NavChrome.WIN95_CLASSIC)) {
            for (scale in listOf(1.0f, 1.5f)) {
                composeRule.runOnIdle {
                    activeShell = shell
                    fontScale = scale
                }
                composeRule.waitForIdle()
                val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                for (menu in DesktopMenuId.entries) {
                    val headerBounds = composeRule.onNodeWithTag("desktop_menu_header_${menu.testTagKey}")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "$shell @ ${scale}x: ${menu.testTagKey} left (${headerBounds.left}) clipped outside menu row (${menuRowBounds.left})",
                        headerBounds.left >= menuRowBounds.left - 1.dp,
                    )
                    assertTrue(
                        "$shell @ ${scale}x: ${menu.testTagKey} right (${headerBounds.right}) clipped outside menu row (${menuRowBounds.right})",
                        headerBounds.right <= menuRowBounds.right + 1.dp,
                    )
                }
                composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()
                composeRule.onNodeWithTag("desktop_menu_overflow_end").assertDoesNotExist()
                val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
            }
        }
    }

    @Test
    fun desktopMenuButtonsRow_showsThemeAwareOverflowCuesOnHorizontalScrollInLtrAndRtl() {
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var containerWidth by mutableStateOf(520.dp)
        var fontScale by mutableFloatStateOf(2.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = activePack,
                ) {
                    Box(Modifier.size(width = containerWidth, height = 160.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // At 520dp @ 2.0x font scale, telemetry collapses to essential interactive triggers
        // and DesktopMenuButtonsRow overflows horizontally with an end chevron + offscreen fade mask.
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_status_fps").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_status_clock").assertDoesNotExist()
        val endBoundsLtr = composeRule.onNodeWithTag("desktop_menu_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()

        val lgRowNode = composeRule.onNodeWithTag("desktop_menu_buttons_row").fetchSemanticsNode()
        val lgRowModifiers = lgRowNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Liquid Glass desktop menu strip must apply offscreen fade mask (BlockGraphicsLayer + DrawWithContent)",
            lgRowModifiers.any { it.javaClass.name.contains("BlockGraphicsLayer") } &&
                lgRowModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val menuRowBoundsLtr = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        val endMidXLtr = (endBoundsLtr.left + endBoundsLtr.right) / 2
        val rowMidXLtr = (menuRowBoundsLtr.left + menuRowBoundsLtr.right) / 2
        assertTrue(
            "In LTR, end overflow chevron ($endMidXLtr) must sit on the right half of the menu row (mid=$rowMidXLtr)",
            endMidXLtr > rowMidXLtr,
        )

        // Scroll forward to trailing Help menu -> start overflow chevron appears.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_help").performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").assertIsDisplayed()

        // Scroll back to File and switch to Brutalist pack in RTL:
        // flat wireframe dividers attach to parent Box, offscreen fade mask is skipped, and chevron flips to left edge.
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performScrollTo()
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            activePack = LayoutPacks.BRUTALIST
            layoutDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val endBoundsRtl = composeRule.onNodeWithTag("desktop_menu_overflow_end")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val brutalistRowNode = composeRule.onNodeWithTag("desktop_menu_buttons_row").fetchSemanticsNode()
        val brutalistRowModifiers = brutalistRowNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "Brutalist desktop menu strip must skip offscreen fade mask",
            brutalistRowModifiers.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val brutalistContainerModifiers = brutalistRowNode.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "Brutalist desktop menu container must attach 1dp vertical edge divider DrawWithContent modifier",
            brutalistContainerModifiers.any { it.javaClass.name.contains("DrawWithContent") },
        )
        val menuRowBoundsRtl = composeRule.onNodeWithTag("desktop_menu_buttons_row").getUnclippedBoundsInRoot()
        val endMidXRtl = (endBoundsRtl.left + endBoundsRtl.right) / 2
        val rowMidXRtl = (menuRowBoundsRtl.left + menuRowBoundsRtl.right) / 2
        assertTrue(
            "In RTL, end overflow chevron ($endMidXRtl) must sit on the left half of the menu row (mid=$rowMidXRtl)",
            endMidXRtl < rowMidXRtl,
        )
    }

    @Test
    fun stargateDesktopMenuBar_collapsesReadoutAndChevronStripOnTightWidthBeforeTrailingMenusClip() {
        val stargatePalette = Palettes.byKey("stargate_sg1")
        var viewportWidth by mutableStateOf(1024.dp)
        var fontScale by mutableFloatStateOf(2.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(
                    palette = stargatePalette,
                    layout = LayoutPacks.STARGATE,
                ) {
                    Box(Modifier.size(width = viewportWidth, height = 160.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                selectedDestination = NavDestination.WORLD,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // At 1024dp @ 2.0x (effectiveWidth = 512dp), both Stargate readout and chevron strip collapse
        // while preserving Balance, Theme Studio, and unclipped trailing menus.
        composeRule.onNodeWithTag("stargate_chevron_readout").assertDoesNotExist()
        composeRule.onNodeWithTag("stargate_chevron_strip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_balance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_theme_trigger").assertIsDisplayed()
        val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        for (trailingTag in listOf("desktop_menu_header_world", "desktop_menu_header_build", "desktop_menu_header_help")) {
            val headerBounds = composeRule.onNodeWithTag(trailingTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "Stargate tight width: $trailingTag right (${headerBounds.right}) must fit inside menu row (${menuRowBounds.right})",
                headerBounds.right <= menuRowBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun desktopMenuButtonsRow_chevronClicksAndVerticalWheelScroll_workInLtrAndRtlWithoutLeaking() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var leakedScrolls = 0
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scrollStartCd = context.getString(R.string.shell_desktop_strip_scroll_start)
        val scrollEndCd = context.getString(R.string.shell_desktop_strip_scroll_end)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    Box(
                        Modifier
                            .size(width = 520.dp, height = 160.dp)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll && event.changes.any { !it.isConsumed }) {
                                            leakedScrolls++
                                        }
                                    }
                                }
                            },
                    ) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Overflowing chevron button must not inflate the menu row to the 160.dp container height.
        val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Menu row height (${menuRowBounds.height}) must remain compact and bounded below container height",
            menuRowBounds.height < 120.dp,
        )

        // End chevron exposes Role.Button semantics + localized contentDescription and scrolls forward on click.
        val endChevron = composeRule.onNodeWithTag("desktop_menu_overflow_end").assertIsDisplayed()
        assertEquals(
            Role.Button,
            endChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
        )
        val _ = endChevron.assertContentDescriptionEquals(scrollEndCd)
        val initialScroll = horizontalScrollValue("desktop_menu_buttons_row")
        assertEquals("Menu strip should start at scroll offset 0", 0f, initialScroll, 0.5f)

        val _ = endChevron.performClick()
        composeRule.waitForIdle()
        val afterEndClick = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue(
            "Clicking end chevron must scroll menu strip forward (got $afterEndClick)",
            afterEndClick > 0f,
        )

        val startChevron = composeRule.onNodeWithTag("desktop_menu_overflow_start").assertIsDisplayed()
        assertEquals(
            Role.Button,
            startChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
        )
        val _ = startChevron.assertContentDescriptionEquals(scrollStartCd)

        val _ = startChevron.performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Clicking start chevron must scroll menu strip back to 0",
            0f,
            horizontalScrollValue("desktop_menu_buttons_row"),
            0.5f,
        )
        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()

        // Vertical mouse wheel scrolls horizontally and consumes the event with zero leakage.
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        val afterWheelForward = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue(
            "Positive vertical wheel delta must scroll menu strip forward (got $afterWheelForward)",
            afterWheelForward > 0f,
        )
        assertEquals("Handled vertical wheel scroll must not leak to viewport", 0, leakedScrolls)

        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = -4f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        assertEquals(
            "Negative vertical wheel delta must scroll menu strip back to 0",
            0f,
            horizontalScrollValue("desktop_menu_buttons_row"),
            0.5f,
        )
        assertEquals("Handled reverse vertical wheel scroll must not leak to viewport", 0, leakedScrolls)

        // RTL: vertical wheel forward still increases logical scroll offset without inverting, and start chevron scrolls back.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        val afterRtlWheel = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue(
            "In RTL, positive vertical wheel delta must advance scroll offset forward (got $afterRtlWheel)",
            afterRtlWheel > 0f,
        )
        assertEquals("RTL vertical wheel scroll must not leak to viewport", 0, leakedScrolls)

        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(
            "In RTL, clicking start chevron must decrease scroll offset (before=$afterRtlWheel, after=${horizontalScrollValue("desktop_menu_buttons_row")})",
            horizontalScrollValue("desktop_menu_buttons_row") < afterRtlWheel,
        )
    }

    @Test
    fun desktopTaskbarOverflowStrips_chevronClicksAndVerticalWheelScroll_workForFloaterPillsAndDockButtons() {
        val openFloaters = defaultDesktopFloaters().mapIndexed { index, floater ->
            floater.copy(isOpen = true, isFocused = index == 0)
        }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var leakedScrolls = 0
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scrollStartCd = context.getString(R.string.shell_desktop_strip_scroll_start)
        val scrollEndCd = context.getString(R.string.shell_desktop_strip_scroll_end)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        Modifier
                            .size(width = 720.dp, height = 160.dp)
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        if (event.type == PointerEventType.Scroll && event.changes.any { !it.isConsumed }) {
                                            leakedScrolls++
                                        }
                                    }
                                }
                            },
                    ) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = openFloaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val strips = listOf(
            Triple(
                "desktop_taskbar_floater_pills",
                "desktop_taskbar_floater_pills_overflow_start",
                "desktop_taskbar_floater_pills_overflow_end",
            ),
            Triple(
                "desktop_taskbar_dock_buttons",
                "desktop_taskbar_dock_overflow_start",
                "desktop_taskbar_dock_overflow_end",
            ),
        )

        for ((stripTag, startTag, endTag) in strips) {
            val stripBounds = composeRule.onNodeWithTag(stripTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "$stripTag height (${stripBounds.height}) must stay bounded to taskbar height",
                stripBounds.height < 100.dp,
            )

            // Chevron click forward + backward + Role.Button semantics + localized labels.
            val endChevron = composeRule.onNodeWithTag(endTag).assertIsDisplayed()
            assertEquals(
                Role.Button,
                endChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )
            val _ = endChevron.assertContentDescriptionEquals(scrollEndCd)
            val _ = endChevron.performClick()
            composeRule.waitForIdle()
            val afterEndClick = horizontalScrollValue(stripTag)
            assertTrue("$stripTag end chevron click must scroll forward (got $afterEndClick)", afterEndClick > 0f)

            val startChevron = composeRule.onNodeWithTag(startTag).assertIsDisplayed()
            assertEquals(
                Role.Button,
                startChevron.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )
            val _ = startChevron.assertContentDescriptionEquals(scrollStartCd)
            val _ = startChevron.performClick()
            composeRule.waitForIdle()
            assertEquals("$stripTag start chevron click must return to 0", 0f, horizontalScrollValue(stripTag), 0.5f)

            // Vertical mouse wheel forward + backward with zero leakage.
            val _ = composeRule.onNodeWithTag(stripTag).performMouseInput {
                moveTo(center)
                scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
            }
            composeRule.waitForIdle()
            val afterWheel = horizontalScrollValue(stripTag)
            assertTrue("$stripTag vertical wheel must scroll forward (got $afterWheel)", afterWheel > 0f)
            assertEquals("$stripTag wheel scroll must not leak to viewport", 0, leakedScrolls)

            val _ = composeRule.onNodeWithTag(stripTag).performMouseInput {
                moveTo(center)
                scroll(delta = -4f, scrollWheel = ScrollWheel.Vertical)
            }
            composeRule.waitForIdle()
            assertEquals("$stripTag reverse vertical wheel must return to 0", 0f, horizontalScrollValue(stripTag), 0.5f)
            assertEquals("$stripTag reverse wheel scroll must not leak to viewport", 0, leakedScrolls)
        }

        // RTL: dock strip wheel scroll and end chevron click still advance forward without inverting or leaking.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_overflow_end").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val afterRtlClick = horizontalScrollValue("desktop_taskbar_dock_buttons")
        assertTrue("RTL dock end chevron click must advance forward (got $afterRtlClick)", afterRtlClick > 0f)

        val _ = composeRule.onNodeWithTag("desktop_taskbar_dock_buttons").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        assertTrue(
            "RTL dock vertical wheel must not invert scroll direction",
            horizontalScrollValue("desktop_taskbar_dock_buttons") >= afterRtlClick,
        )
        assertEquals("RTL taskbar wheel scroll must not leak to viewport", 0, leakedScrolls)
    }

    @Test
    fun desktopOverflowStrips_nonOverflowingStrip_doesNotSwallowVerticalWheelScroll() {
        var leakedScrolls = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(
                    Modifier
                        .size(width = 1024.dp, height = 160.dp)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    if (event.type == PointerEventType.Scroll && event.changes.any { !it.isConsumed }) {
                                        leakedScrolls++
                                    }
                                }
                            }
                        },
                ) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_menu_overflow_end").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("desktop_menu_buttons_row").performMouseInput {
            moveTo(center)
            scroll(delta = 2f, scrollWheel = ScrollWheel.Vertical)
        }
        composeRule.waitForIdle()
        assertTrue(
            "Non-overflowing menu strip must not swallow unrelated vertical wheel events (leakedScrolls=$leakedScrolls)",
            leakedScrolls > 0,
        )
    }

    private fun horizontalScrollValue(testTag: String): Float {
        val node = composeRule.onNodeWithTag(testTag).fetchSemanticsNode()
        val scrollRange = node.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
        assertNotNull("Expected HorizontalScrollAxisRange on $testTag", scrollRange)
        return scrollRange!!.value()
    }

    private fun assertRetroOsOverflowChevronChrome(
        testTag: String,
        expectedSunken: Boolean = false,
    ) {
        val node = composeRule.onNodeWithTag(testTag).assertIsDisplayed()
        val bounds = node.getUnclippedBoundsInRoot()
        assertTrue(
            "$testTag width (${bounds.width}) must be at least $DESKTOP_MIN_TARGET_SIZE",
            bounds.width >= DESKTOP_MIN_TARGET_SIZE,
        )
        val semanticsNode = node.fetchSemanticsNode()
        assertEquals(
            Role.Button,
            semanticsNode.config.getOrNull(SemanticsProperties.Role),
        )
        val modifiers = semanticsNode.layoutInfo.getModifierInfo().map { it.modifier }
        val backgroundElement = modifiers.firstOrNull { it.javaClass.simpleName == "BackgroundElement" }
        assertNotNull(
            "$testTag must paint an opaque BackgroundElement under LayoutPacks.RETRO_OS, got ${modifiers.map { it.javaClass.simpleName }}",
            backgroundElement,
        )
        val colorField = backgroundElement!!.javaClass.declaredFields.firstOrNull { it.name == "color" }
        assertNotNull(
            "$testTag BackgroundElement must expose color",
            colorField,
        )
        colorField!!.isAccessible = true
        val rawColor = colorField.get(backgroundElement)
        val resolvedColor = when (rawColor) {
            is Color -> rawColor
            is Long -> Color(rawColor.toULong())
            else -> null
        }
        assertNotNull("$testTag BackgroundElement must expose a Color value", resolvedColor)
        assertEquals(
            "$testTag BackgroundElement must be opaque under LayoutPacks.RETRO_OS",
            1f,
            resolvedColor!!.alpha,
            0.001f,
        )
        val bevels = modifiers.filterIsInstance<Bevel3DFrameElement>()
        assertEquals(
            "$testTag must install exactly one Bevel3DFrameElement under LayoutPacks.RETRO_OS",
            1,
            bevels.size,
        )
        assertEquals("$testTag Win95 bevel thickness must be 2dp", 2.dp, bevels.single().strokeWidth)
        assertTrue("$testTag Win95 bevel must use doubleBevel", bevels.single().doubleBevel)
        assertEquals(
            "$testTag Win95 bevel sunken state mismatch",
            expectedSunken,
            bevels.single().sunken,
        )
        val focusIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "LinkpointFocusRingElement" }
        val bevelIndex = modifiers.indexOfFirst { it is Bevel3DFrameElement }
        assertTrue(
            "$testTag must install LinkpointFocusRingElement in modifier chain, got ${modifiers.map { it.javaClass.simpleName }}",
            focusIndex >= 0,
        )
        assertTrue(
            "$testTag LinkpointFocusRingElement ($focusIndex) must precede Bevel3DFrameElement ($bevelIndex) so focus ring paints after bevel",
            focusIndex < bevelIndex,
        )
        val hoverableIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "HoverableElement" }
        assertTrue(
            "$testTag must install HoverableElement via themedInteractiveState, got ${modifiers.map { it.javaClass.simpleName }}",
            hoverableIndex >= 0,
        )
        val clickableIndex = modifiers.indexOfFirst { it.javaClass.simpleName == "ClickableElement" }
        assertTrue(
            "$testTag must install a ClickableElement modifier",
            clickableIndex >= 0,
        )
        assertTrue(
            "$testTag HoverableElement ($hoverableIndex) must sit between Bevel3DFrameElement ($bevelIndex) and ClickableElement ($clickableIndex)",
            hoverableIndex in (bevelIndex + 1) until clickableIndex,
        )
        val clickableModifier = modifiers[clickableIndex]
        val indicationField = clickableModifier.javaClass.declaredFields.firstOrNull {
            it.name == "indicationNodeFactory"
        }
        assertNotNull(
            "$testTag ClickableElement must expose indicationNodeFactory",
            indicationField,
        )
        indicationField!!.isAccessible = true
        assertNull(
            "$testTag must pass indication = null (no Material ripple) under LayoutPacks.RETRO_OS",
            indicationField.get(clickableModifier),
        )
        assertTrue(
            "$testTag must expose SemanticsActions.RequestFocus for keyboard traversal",
            semanticsNode.config.contains(SemanticsActions.RequestFocus),
        )
    }

    private fun assertRetroOsStripSkipsFadeMaskAndFlatDividers(stripTag: String) {
        val stripNode = composeRule.onNodeWithTag(stripTag).fetchSemanticsNode()
        val stripModifiers = stripNode.layoutInfo.getModifierInfo().map { it.modifier }
        assertTrue(
            "RETRO_OS $stripTag must skip offscreen fade mask (BlockGraphicsLayer + DrawWithContent), got ${stripModifiers.map { it.javaClass.simpleName }}",
            stripModifiers.none {
                it.javaClass.name.contains("BlockGraphicsLayer") || it.javaClass.name.contains("DrawWithContent")
            },
        )
        val containerModifiers = stripNode.layoutInfo.parentInfo?.getModifierInfo()?.map { it.modifier }.orEmpty()
        assertTrue(
            "RETRO_OS $stripTag container must not attach flat wireframe edge divider DrawWithContent",
            containerModifiers.none { it.javaClass.name.contains("DrawWithContent") },
        )
    }

    @Test
    fun desktopMenuButtonsRow_retroOsOverflowChevrons_render48dpBevelSkipFadeAndScrollInLtrAndRtl() {
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null

        composeRule.setContent {
            inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95"),
                    layout = LayoutPacks.RETRO_OS,
                ) {
                    Box(Modifier.size(width = 520.dp, height = 160.dp)) {
                        DesktopMenuBar(
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val menuRowBounds = composeRule.onNodeWithTag("desktop_menu_buttons_row")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Win95 menu row height (${menuRowBounds.height}) must remain bounded below container height",
            menuRowBounds.height < 120.dp,
        )

        assertRetroOsStripSkipsFadeMaskAndFlatDividers("desktop_menu_buttons_row")
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = false)

        // Press polarity: raised at rest -> sunken while pressed -> raised on cancel.
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performTouchInput { down(center) }
        composeRule.waitForIdle()
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = true)

        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performTouchInput { cancel() }
        composeRule.waitForIdle()
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = false)

        // LTR click scrolling forward and back.
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performClick()
        composeRule.waitForIdle()
        val afterEndClick = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue("Win95 menu end chevron click must scroll forward (got $afterEndClick)", afterEndClick > 0f)

        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_start", expectedSunken = false)
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").performClick()
        composeRule.waitForIdle()
        assertEquals(
            "Win95 menu start chevron click must scroll back to 0",
            0f,
            horizontalScrollValue("desktop_menu_buttons_row"),
            0.5f,
        )
        composeRule.onNodeWithTag("desktop_menu_overflow_start").assertDoesNotExist()

        // RTL click scrolling and skipped fade mask.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        assertRetroOsStripSkipsFadeMaskAndFlatDividers("desktop_menu_buttons_row")
        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_end", expectedSunken = false)

        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").performClick()
        composeRule.waitForIdle()
        val afterRtlEndClick = horizontalScrollValue("desktop_menu_buttons_row")
        assertTrue("Win95 RTL menu end chevron click must scroll forward (got $afterRtlEndClick)", afterRtlEndClick > 0f)

        assertRetroOsOverflowChevronChrome("desktop_menu_overflow_start", expectedSunken = false)
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_start").performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Win95 RTL menu start chevron click must decrease scroll offset",
            horizontalScrollValue("desktop_menu_buttons_row") < afterRtlEndClick,
        )

        // Keyboard focusability: menu overflow chevron accepts focus under InputMode.Keyboard.
        composeRule.runOnUiThread {
            val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end")
            .performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_overflow_end").assertIsFocused()
    }

    @Test
    fun desktopTaskbarOverflowStrips_retroOsOverflowChevrons_render48dpBevelSkipFadeAndScrollInLtrAndRtl() {
        val openFloaters = defaultDesktopFloaters().mapIndexed { index, floater ->
            floater.copy(isOpen = true, isFocused = index == 0)
        }
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var inputModeMgr: androidx.compose.ui.input.InputModeManager? = null

        composeRule.setContent {
            inputModeMgr = androidx.compose.ui.platform.LocalInputModeManager.current
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95"),
                    layout = LayoutPacks.RETRO_OS,
                ) {
                    Box(Modifier.size(width = 720.dp, height = 160.dp)) {
                        DesktopTaskbar(
                            state = makeDesktopState(
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    floaters = openFloaters,
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val strips = listOf(
            Triple(
                "desktop_taskbar_floater_pills",
                "desktop_taskbar_floater_pills_overflow_start",
                "desktop_taskbar_floater_pills_overflow_end",
            ),
            Triple(
                "desktop_taskbar_dock_buttons",
                "desktop_taskbar_dock_overflow_start",
                "desktop_taskbar_dock_overflow_end",
            ),
        )

        for ((stripTag, startTag, endTag) in strips) {
            val stripBounds = composeRule.onNodeWithTag(stripTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "Win95 $stripTag height (${stripBounds.height}) must stay bounded to taskbar height",
                stripBounds.height < 100.dp,
            )

            assertRetroOsStripSkipsFadeMaskAndFlatDividers(stripTag)
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = false)

            val _ = composeRule.onNodeWithTag(endTag).performTouchInput { down(center) }
            composeRule.waitForIdle()
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = true)

            val _ = composeRule.onNodeWithTag(endTag).performTouchInput { cancel() }
            composeRule.waitForIdle()
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = false)

            val _ = composeRule.onNodeWithTag(endTag).performClick()
            composeRule.waitForIdle()
            val afterEndClick = horizontalScrollValue(stripTag)
            assertTrue("Win95 $stripTag end chevron click must scroll forward (got $afterEndClick)", afterEndClick > 0f)

            assertRetroOsOverflowChevronChrome(startTag, expectedSunken = false)
            val _ = composeRule.onNodeWithTag(startTag).performClick()
            composeRule.waitForIdle()
            assertEquals("Win95 $stripTag start chevron click must return to 0", 0f, horizontalScrollValue(stripTag), 0.5f)
        }

        // RTL: dock and floater strips keep 48dp beveled chevrons, skip fade masks, and scroll on click.
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        composeRule.waitForIdle()
        for ((stripTag, startTag, endTag) in strips) {
            assertRetroOsStripSkipsFadeMaskAndFlatDividers(stripTag)
            assertRetroOsOverflowChevronChrome(endTag, expectedSunken = false)

            val _ = composeRule.onNodeWithTag(endTag).performClick()
            composeRule.waitForIdle()
            val afterRtlEndClick = horizontalScrollValue(stripTag)
            assertTrue("Win95 RTL $stripTag end chevron click must scroll forward (got $afterRtlEndClick)", afterRtlEndClick > 0f)

            assertRetroOsOverflowChevronChrome(startTag, expectedSunken = false)
            val _ = composeRule.onNodeWithTag(startTag).performClick()
            composeRule.waitForIdle()
            assertTrue(
                "Win95 RTL $stripTag start chevron click must decrease scroll offset",
                horizontalScrollValue(stripTag) < afterRtlEndClick,
            )
        }

        // Keyboard focusability: taskbar floater pill and dock overflow chevrons accept focus.
        composeRule.runOnUiThread {
            val _ = inputModeMgr?.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
        }
        composeRule.waitForIdle()
        for ((_, _, endTag) in strips) {
            val _ = composeRule.onNodeWithTag(endTag)
                .performSemanticsAction(SemanticsActions.RequestFocus)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(endTag).assertIsFocused()
        }
    }

    @Test
    fun desktopTaskbar_rendersUnreadBadgesOnOpenAndMinimizedCommunicationPills() {
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true, unreadCount = 5)
                "friends" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false, unreadCount = 120)
                "groups" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false, unreadCount = 0)
                "notices" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false, unreadCount = -3)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false, unreadCount = 0)
            }
        }
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titleById = floaters.associate { it.id to appContext.getString(it.titleRes) }

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chatPill = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val chatConfig = chatPill.fetchSemanticsNode().config
        assertEquals(Role.Button, chatConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(true, chatConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Active window, 5 unread", chatConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("chat")), chatConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        val friendsPill = composeRule.onNodeWithTag("desktop_floater_pill_friends_minimized")
        val friendsConfig = friendsPill.fetchSemanticsNode().config
        assertEquals(Role.Button, friendsConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(false, friendsConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Minimized, 120 unread", friendsConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("friends")), friendsConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        val groupsPill = composeRule.onNodeWithTag("desktop_floater_pill_groups_unfocused")
        val groupsConfig = groupsPill.fetchSemanticsNode().config
        assertEquals(Role.Button, groupsConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(false, groupsConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Open", groupsConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("groups")), groupsConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        val noticesPill = composeRule.onNodeWithTag("desktop_floater_pill_notices_unfocused")
        val noticesConfig = noticesPill.fetchSemanticsNode().config
        assertEquals(Role.Button, noticesConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(false, noticesConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Open", noticesConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(titleById.getValue("notices")), noticesConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        // Badges must not form stray non-clickable TalkBack focus stops in the merged tree.
        composeRule.onNodeWithTag("desktop_floater_pill_badge_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_floater_pill_badge_friends").assertDoesNotExist()

        // Visual badges and formatted count text remain rendered in the unmerged tree.
        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_badge_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(
                hasText("5") and hasAnyAncestor(hasTestTag("desktop_floater_pill_badge_chat")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
        val _ = friendsPill.performScrollTo()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_badge_friends", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(
                hasText("99+") and hasAnyAncestor(hasTestTag("desktop_floater_pill_badge_friends")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
        composeRule
            .onNodeWithTag("desktop_floater_pill_badge_groups", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule
            .onNodeWithTag("desktop_floater_pill_badge_notices", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun desktopTaskbar_rendersUnreadBadgeOnStargateLockBarPill() {
        val stargatePalette = Palettes.byKey("stargate_sg1")
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "chat" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true, unreadCount = 4)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false, unreadCount = 0)
            }
        }
        val appContext = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val chatTitle = appContext.getString(floaters.first { it.id == "chat" }.titleRes)

        composeRule.setContent {
            LinkpointTheme(
                palette = stargatePalette,
                layout = LayoutPacks.STARGATE,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val chatPill = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val chatConfig = chatPill.fetchSemanticsNode().config
        assertEquals(Role.Button, chatConfig.getOrNull(SemanticsProperties.Role))
        assertEquals(true, chatConfig.getOrNull(SemanticsProperties.Selected))
        assertEquals("Active window, 4 unread", chatConfig.getOrNull(SemanticsProperties.StateDescription))
        assertEquals(listOf(chatTitle), chatConfig.getOrNull(SemanticsProperties.Text)?.map { it.text })

        composeRule.onNodeWithTag("desktop_floater_pill_badge_chat").assertDoesNotExist()

        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_stargate_lock_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithTag("desktop_floater_pill_badge_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        val _ = composeRule
            .onNode(
                hasText("4") and hasAnyAncestor(hasTestTag("desktop_floater_pill_badge_chat")),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    fun desktopChrome_disablesOfflineDockButtonsAndWorldMenuActions() {
        val clickedDockButtons = mutableListOf<DesktopDockButtonId>()
        val dispatchedActions = mutableListOf<DesktopMenuAction>()
        val offlineDockButtons = defaultDesktopDockButtons(isConnected = false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.BOTTOM_DOCK,
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                dockButtons = offlineDockButtons,
                                isConnected = false,
                                clockText = "14:25",
                                onDockButtonClick = { clickedDockButtons += it },
                                onMenuAction = { dispatchedActions += it },
                            ),
                        ),
                    ) {
                        Text("3D World Viewport")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (disabledId in listOf("home", "fly", "sit")) {
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_$disabledId").assertIsNotEnabled()
        }
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_input").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertIsNotEnabled()
        for (enabledId in listOf("snap", "mini", "inv", "ao", "sun")) {
            val _ = composeRule.onNodeWithTag("desktop_dock_btn_$enabledId").assertIsEnabled()
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_header_world").performClick()
        composeRule.waitForIdle()

        for (disabledItemId in listOf("world_teleport_home", "world_fly", "world_sit")) {
            val _ = composeRule.onNodeWithTag("desktop_menu_item_$disabledItemId").assertIsNotEnabled()
        }
        for (enabledItemId in listOf("world_map", "world_minimap", "world_places", "world_environment", "world_parcel")) {
            val _ = composeRule.onNodeWithTag("desktop_menu_item_$enabledItemId").assertIsEnabled()
        }

        assertTrue(clickedDockButtons.isEmpty())
        assertTrue(dispatchedActions.isEmpty())
    }

    @Test
    fun desktopInlineChatInput_guardsEnterRepeatsModifiersAndKeyUpWhilePreservingEscape() {
        val sounds = mutableListOf<UiInteractionSound>()
        val parentBubbledEvents = mutableListOf<Pair<Int, Int>>()
        var submissions = 0
        var viewportFocusReturns = 0

        fun rawKeyEvent(
            action: Int,
            keyCode: Int,
            repeatCount: Int = 0,
            metaState: Int = 0,
        ): KeyEvent = KeyEvent(
            android.view.KeyEvent(0L, 0L, action, keyCode, repeatCount, metaState),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    Box(
                        modifier = Modifier.onKeyEvent { event ->
                            parentBubbledEvents += event.nativeKeyEvent.action to event.nativeKeyEvent.keyCode
                            false
                        },
                    ) {
                        DesktopInlineChatInput(
                            value = "Hello nearby",
                            onValueChange = {},
                            onSubmit = { submissions++ },
                            minWidth = 180.dp,
                            maxWidth = 320.dp,
                            height = 48.dp,
                            onReturnFocusToViewport = { viewportFocusReturns++ },
                            submitSound = UiInteractionSound.BUTTON_TAP,
                        )
                    }
                }
            }
        }

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        val _ = input.assertIsFocused()
        sounds.clear()

        // Initial unmodified Enter submits once with submitSound.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        // Held Enter repeats are consumed without re-submitting or replaying sound.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 1),
            ),
        )
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 2),
            ),
        )
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)

        // Matching KeyUp is consumed without submitting or bubbling to parent.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_ENTER, repeatCount = 0),
            ),
        )
        assertEquals(1, submissions)
        assertTrue(parentBubbledEvents.isEmpty())

        // Initial unmodified NumPadEnter submits once; repeat and KeyUp are consumed cleanly.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    repeatCount = 0,
                ),
            ),
        )
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(
                    android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    repeatCount = 1,
                ),
            ),
        )
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(
                    android.view.KeyEvent.ACTION_UP,
                    android.view.KeyEvent.KEYCODE_NUMPAD_ENTER,
                    repeatCount = 0,
                ),
            ),
        )
        assertEquals(2, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP), sounds)
        assertTrue(parentBubbledEvents.isEmpty())

        // Modified Enter combinations (Shift, Ctrl, Alt) must pass through onPreviewKeyEvent
        // without replaying submitSound (unlike unmodified initial Enter KeyDown).
        for (metaState in listOf(
            android.view.KeyEvent.META_SHIFT_ON,
            android.view.KeyEvent.META_CTRL_ON,
            android.view.KeyEvent.META_ALT_ON,
        )) {
            val _ = input.performKeyPress(
                rawKeyEvent(
                    action = android.view.KeyEvent.ACTION_DOWN,
                    keyCode = android.view.KeyEvent.KEYCODE_ENTER,
                    repeatCount = 0,
                    metaState = metaState,
                ),
            )
        }
        composeRule.waitForIdle()
        assertEquals(
            "Modified Enter must not trigger DesktopInlineChatInput's preview submitSound",
            listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.BUTTON_TAP),
            sounds,
        )
        assertTrue(
            "At least one modified Enter must bubble to parent key handler when not handled by BasicTextField",
            parentBubbledEvents.isNotEmpty(),
        )

        // Escape still clears focus and returns focus to the viewport.
        assertTrue(
            input.performKeyPress(
                rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ESCAPE, repeatCount = 0),
            ),
        )
        composeRule.waitForIdle()
        val _ = input.assertIsNotFocused()
        assertEquals(1, viewportFocusReturns)
    }

    @Test
    fun desktopInlineChatInput_disabledOfflineBlocksTypingSubmitAndAudioWhileShowingOfflinePlaceholder() {
        val sounds = mutableListOf<UiInteractionSound>()
        var submissions = 0
        var valueChanges = 0
        var viewportFocusReturns = 0
        var inputFocused = false
        var enabled by mutableStateOf(false)
        var draft by mutableStateOf("")
        val expectedOfflinePlaceholder = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getString(R.string.quick_reply_error_offline)

        fun rawKeyEvent(
            action: Int,
            keyCode: Int,
        ): KeyEvent = KeyEvent(android.view.KeyEvent(0L, 0L, action, keyCode, 0, 0))

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    DesktopInlineChatInput(
                        value = draft,
                        onValueChange = {
                            valueChanges++
                            draft = it
                        },
                        onSubmit = { submissions++ },
                        minWidth = 180.dp,
                        maxWidth = 320.dp,
                        height = 48.dp,
                        enabled = enabled,
                        onFocusChanged = { inputFocused = it },
                        onReturnFocusToViewport = { viewportFocusReturns++ },
                        submitSound = UiInteractionSound.BUTTON_TAP,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val input = composeRule.onNodeWithTag("desktop_taskbar_chat_input")
        val sayButton = composeRule.onNodeWithTag("desktop_taskbar_chat_say")

        val _ = input.assertIsNotEnabled()
        val _ = sayButton.assertIsNotEnabled()
        val _ = composeRule.onNodeWithText(expectedOfflinePlaceholder, useUnmergedTree = true).assertIsDisplayed()

        // Clicking disabled SAY button must not submit or play submitSound.
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Disabled SAY button must not play submitSound", sounds.isEmpty())

        // Pressing Enter on disabled input must not submit or play submitSound.
        val _ = input.performKeyPress(
            rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER),
        )
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Enter on disabled input must not play submitSound", sounds.isEmpty())
        assertEquals(0, valueChanges)

        // Enable, type a draft while focused, then disconnect: draft is preserved and Escape still returns focus.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        val _ = input.assertIsEnabled()
        val _ = sayButton.assertIsEnabled()
        val _ = input.performSemanticsAction(SemanticsActions.RequestFocus)
        input.performTextInput("Unsent draft")
        composeRule.waitForIdle()
        assertEquals("Unsent draft", draft)

        composeRule.runOnUiThread { enabled = false }
        composeRule.waitForIdle()
        val _ = input.assertIsNotEnabled()
        assertFalse("Disabling Quick Chat input must release focus", inputFocused)
        val _ = sayButton.assertIsNotEnabled()
        assertEquals("Unsent draft", draft)
        assertEquals(
            "Disabling a focused Quick Chat input must return focus to the viewport",
            1,
            viewportFocusReturns,
        )
        val _ = sayButton.performClick()
        val _ = input.performKeyPress(
            rawKeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ENTER),
        )
        composeRule.waitForIdle()
        assertEquals(0, submissions)
        assertTrue("Offline submit attempts must not play submitSound", sounds.isEmpty())

        // Reconnect: preserved draft can now be submitted normally with submitSound.
        composeRule.runOnUiThread { enabled = true }
        composeRule.waitForIdle()
        assertEquals("Unsent draft", draft)
        val _ = sayButton.performClick()
        composeRule.waitForIdle()
        assertEquals(1, submissions)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), sounds)
    }

    @Test
    fun artDecoDesktopBars_renderGildedRuleDividersOnlyForRuleRailPack() {
        var currentPack by mutableStateOf(LayoutPacks.RULE_RAIL)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = currentPack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Art Deco Desktop Body")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("desktop_menu_bar_art_deco_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_art_deco_divider").assertIsDisplayed()

        val nonArtDecoPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
        )
        for (pack in nonArtDecoPacks) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_art_deco_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_art_deco_divider").assertDoesNotExist()
        }
    }

    @Test
    fun cyberpunkDesktopBars_renderTelemetryRuleDividersOnlyForCyberpunkPack() {
        var currentPack by mutableStateOf(LayoutPacks.CYBERPUNK)
        var currentTelemetry by mutableStateOf<ShellTelemetrySummary?>(
            ShellTelemetrySummary(
                fps = 48,
                simStatus = "SIM OK",
                regionName = "Ahern",
                connectionState = ConnectionState.CONNECTED,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("cyber_ice"),
                layout = currentPack,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ).copy(telemetry = currentTelemetry),
                    ) {
                        Text("Cyberpunk Desktop Body")
                    }
                }
            }
        }

        // Connected FPS telemetry mode
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_cyberpunk_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cyberpunk_divider").assertIsDisplayed()
        composeRule.onNodeWithTag("desktop_menu_bar_art_deco_divider").assertDoesNotExist()
        composeRule.onNodeWithTag("desktop_taskbar_art_deco_divider").assertDoesNotExist()

        // Offline destination-index fallback mode
        composeRule.runOnUiThread { currentTelemetry = null }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_cyberpunk_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_cyberpunk_divider").assertIsDisplayed()

        // Sibling packs must not render Cyberpunk desktop bar dividers
        val nonCyberpunkPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.PRESS,
            LayoutPacks.TERMINAL,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
        )
        for (pack in nonCyberpunkPacks) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_cyberpunk_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_cyberpunk_divider").assertDoesNotExist()
        }
    }

    @Test
    fun stargateDesktopBars_suppressBarBorderWhileRenderingStargateDividers() {
        val stargatePalettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
        )
        var currentPalette by mutableStateOf(stargatePalettes.first())

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette,
                layout = LayoutPacks.STARGATE,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = LayoutPacks.STARGATE.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Stargate Desktop Body")
                    }
                }
            }
        }

        for (palette in stargatePalettes) {
            composeRule.runOnUiThread { currentPalette = palette }
            composeRule.waitForIdle()

            val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar")
                .assertIsDisplayed()
                .fetchSemanticsNode()

            val _ = composeRule.onNodeWithTag("desktop_menu_bar_stargate_divider").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_stargate_divider").assertIsDisplayed()

            val menuBarModifiers = menuBarNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }
            val taskbarModifiers = taskbarNode.layoutInfo.getModifierInfo().map { it.modifier.toString() }
            assertFalse(
                "DesktopMenuBar must suppress 4-sided BorderModifierNodeElement under Stargate (${palette.key}): $menuBarModifiers",
                menuBarModifiers.any { it.contains("BorderModifierNodeElement") },
            )
            assertFalse(
                "DesktopTaskbar must suppress 4-sided BorderModifierNodeElement under Stargate (${palette.key}): $taskbarModifiers",
                taskbarModifiers.any { it.contains("BorderModifierNodeElement") },
            )
        }
    }

    @Test
    fun fullBleedFrostedDesktopBars_suppressFourSidedRimAndRenderViewportHairlines() {
        var currentPack by mutableStateOf(LayoutPacks.POLISHED)
        var currentPaletteKey by mutableStateOf("material_design_dark")
        var glassEnabled by mutableStateOf(true)
        var forceHighContrastLocal by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = glassEnabled,
            ) {
                CompositionLocalProvider(
                    LocalHighContrastEnabled provides (LocalHighContrastEnabled.current || forceHighContrastLocal),
                ) {
                    Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = currentPack.navChrome,
                            state = makeDesktopState(
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        ) {
                            Text("Full-Bleed Frosted Desktop Body")
                        }
                    }
                }
            }
        }

        val fullBleedFrostedPacks = listOf(
            LayoutPacks.POLISHED to "material_design_dark",
            LayoutPacks.PSP_XMB to "xmb_wave",
        )
        for ((pack, paletteKey) in fullBleedFrostedPacks) {
            composeRule.runOnUiThread {
                currentPack = pack
                currentPaletteKey = paletteKey
                glassEnabled = true
                forceHighContrastLocal = false
            }
            composeRule.waitForIdle()

            val menuGlass = composeRule.onNodeWithTag("desktop_menu_bar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            assertFalse(
                "${pack.key} full-bleed menu bar must suppress 4-sided frosted rim",
                menuGlass.drawRim,
            )
            assertEquals(0.dp, menuGlass.cornerRadius)

            val taskbarGlass = composeRule.onNodeWithTag("desktop_taskbar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            assertFalse(
                "${pack.key} full-bleed taskbar must suppress 4-sided frosted rim",
                taskbarGlass.drawRim,
            )
            assertEquals(0.dp, taskbarGlass.cornerRadius)

            val menuBounds = composeRule.onNodeWithTag("desktop_menu_bar").getUnclippedBoundsInRoot()
            val menuDividerNode = composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider")
            val _ = menuDividerNode.assertIsDisplayed()
            val menuDividerBounds = menuDividerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.key} menu bar hairline divider must sit at the bottom viewport-facing edge " +
                    "(dividerBottom=${menuDividerBounds.bottom}, menuBottom=${menuBounds.bottom})",
                kotlin.math.abs((menuBounds.bottom - menuDividerBounds.bottom).value) <= 1f,
            )

            val taskbarBounds = composeRule.onNodeWithTag("desktop_taskbar").getUnclippedBoundsInRoot()
            val taskbarDividerNode = composeRule.onNodeWithTag("desktop_taskbar_frosted_divider")
            val _ = taskbarDividerNode.assertIsDisplayed()
            val taskbarDividerBounds = taskbarDividerNode.getUnclippedBoundsInRoot()
            assertTrue(
                "${pack.key} taskbar hairline divider must sit at the top viewport-facing edge " +
                    "(dividerTop=${taskbarDividerBounds.top}, taskbarTop=${taskbarBounds.top})",
                kotlin.math.abs((taskbarDividerBounds.top - taskbarBounds.top).value) <= 1f,
            )

            // High-contrast mode with glass enabled must keep drawRim = false while retaining viewport hairlines.
            composeRule.runOnUiThread { forceHighContrastLocal = true }
            composeRule.waitForIdle()
            val hcMenuGlass = composeRule.onNodeWithTag("desktop_menu_bar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            val hcTaskbarGlass = composeRule.onNodeWithTag("desktop_taskbar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            assertFalse("${pack.key} high-contrast menu bar must keep drawRim = false", hcMenuGlass.drawRim)
            assertFalse("${pack.key} high-contrast taskbar must keep drawRim = false", hcTaskbarGlass.drawRim)
            val _ = composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_frosted_divider").assertIsDisplayed()

            // When glass effects are disabled, both bars skip themedLiquidGlass and the frosted hairline dividers.
            composeRule.runOnUiThread {
                forceHighContrastLocal = false
                glassEnabled = false
            }
            composeRule.waitForIdle()
            val fallbackMenuGlass = composeRule.onNodeWithTag("desktop_menu_bar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
            val fallbackTaskbarGlass = composeRule.onNodeWithTag("desktop_taskbar")
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
            assertTrue(
                "${pack.key} menu bar must skip themedLiquidGlass when glassEnabled = false",
                fallbackMenuGlass.isEmpty(),
            )
            assertTrue(
                "${pack.key} taskbar must skip themedLiquidGlass when glassEnabled = false",
                fallbackTaskbarGlass.isEmpty(),
            )
            composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_frosted_divider").assertDoesNotExist()
        }
    }

    @Test
    fun frostedCapsuleDesktopBars_retainFourSidedRimAndOmitFullBleedHairlines() {
        var currentPack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var currentPaletteKey by mutableStateOf("liquid_glass")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = true,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Capsule Frosted Desktop Body")
                    }
                }
            }
        }

        val capsuleFrostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS to "liquid_glass",
            LayoutPacks.ORBITAL to "orbital_dark",
        )
        for ((pack, paletteKey) in capsuleFrostedPacks) {
            composeRule.runOnUiThread {
                currentPack = pack
                currentPaletteKey = paletteKey
            }
            composeRule.waitForIdle()

            val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").fetchSemanticsNode()
            val menuGlass = menuBarNode
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").fetchSemanticsNode()
            val taskbarGlass = taskbarNode
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
            if (pack.navChrome == NavChrome.ORBITAL_HUD) {
                assertFalse(
                    "${pack.key} floating capsule menu bar must suppress generic frosted rim when Orbital accent border is drawn",
                    menuGlass.drawRim,
                )
                assertFalse(
                    "${pack.key} floating capsule taskbar must suppress generic frosted rim when Orbital accent border is drawn",
                    taskbarGlass.drawRim,
                )
                assertTrue(
                    "${pack.key} floating capsule menu bar must render its explicit Orbital BorderModifierNodeElement",
                    menuBarNode.observedBorders().isNotEmpty(),
                )
                assertTrue(
                    "${pack.key} floating capsule taskbar must render its explicit Orbital BorderModifierNodeElement",
                    taskbarNode.observedBorders().isNotEmpty(),
                )
            } else {
                assertTrue(
                    "${pack.key} floating capsule menu bar must retain 4-sided frosted rim",
                    menuGlass.drawRim,
                )
                assertTrue(
                    "${pack.key} floating capsule taskbar must retain 4-sided frosted rim",
                    taskbarGlass.drawRim,
                )
            }

            composeRule.onNodeWithTag("desktop_menu_bar_frosted_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_frosted_divider").assertDoesNotExist()
        }
    }

    @Test
    fun swissGridDesktopBars_suppressFourSidedBorderAndRenderSingleEdgeHairlines() {
        var currentPack by mutableStateOf(LayoutPacks.SWISS)
        var highContrast by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = currentPack,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Text("Swiss Grid Desktop Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val swissLook = requireNotNull(capturedLook)
        assertTrue("Swiss Grid look must enable flatOverlayChrome", swissLook.flatOverlayChrome)
        val telemetryChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = swissLook.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(swissLook),
            isChamfer = swissLook.look.card == CardStyle.CHAMFER,
            flatOverlayChrome = swissLook.flatOverlayChrome,
            chamferMode = swissLook.chamferMode,
        )
        assertEquals(DesktopShadowSpec.NONE, telemetryChrome.dropdownShadow)
        assertEquals(0.dp, telemetryChrome.dropdownShadowElevation)

        val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed()
        val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed()
        val _ = menuBarNode.assertHeightIsAtLeast(DESKTOP_MIN_TARGET_SIZE)
        val _ = taskbarNode.assertHeightIsAtLeast(DESKTOP_MIN_TARGET_SIZE)
        val _ = composeRule.onNodeWithTag("desktop_menu_status_strip").assertIsDisplayed()

        val menuBarModifiers = menuBarNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        val taskbarModifiers = taskbarNode.fetchSemanticsNode().layoutInfo.getModifierInfo().map { it.modifier.toString() }
        assertFalse(
            "DesktopMenuBar must suppress 4-sided BorderModifierNodeElement under Swiss Grid: $menuBarModifiers",
            menuBarModifiers.any { it.contains("BorderModifierNodeElement") },
        )
        assertFalse(
            "DesktopTaskbar must suppress 4-sided BorderModifierNodeElement under Swiss Grid: $taskbarModifiers",
            taskbarModifiers.any { it.contains("BorderModifierNodeElement") },
        )

        val menuBounds = menuBarNode.getUnclippedBoundsInRoot()
        val menuDividerBounds = composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss Grid menu bar hairline must sit at the bottom viewport-facing edge " +
                "(dividerBottom=${menuDividerBounds.bottom}, menuBottom=${menuBounds.bottom})",
            kotlin.math.abs((menuBounds.bottom - menuDividerBounds.bottom).value) <= 1f,
        )
        assertEquals(1f, menuDividerBounds.height.value, 0.25f)

        val taskbarBounds = taskbarNode.getUnclippedBoundsInRoot()
        val taskbarDividerBounds = composeRule.onNodeWithTag("desktop_taskbar_swiss_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Swiss Grid taskbar hairline must sit at the top viewport-facing edge " +
                "(dividerTop=${taskbarDividerBounds.top}, taskbarTop=${taskbarBounds.top})",
            kotlin.math.abs((taskbarDividerBounds.top - taskbarBounds.top).value) <= 1f,
        )
        assertEquals(1f, taskbarDividerBounds.height.value, 0.25f)

        // Dropdown separator uses default contrast-checked 1.dp divider in standard mode
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").performClick()
        composeRule.waitForIdle()
        val stdSepBounds = composeRule.onNodeWithTag("desktop_menu_separator_file_sep_1")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(1f, stdSepBounds.height.value, 0.25f)

        // High Contrast scales both viewport hairlines and dropdown separators to 2.dp
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        assertEquals(
            2f,
            composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .height
                .value,
            0.25f,
        )
        assertEquals(
            2f,
            composeRule.onNodeWithTag("desktop_taskbar_swiss_divider")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .height
                .value,
            0.25f,
        )
        assertEquals(
            2f,
            composeRule.onNodeWithTag("desktop_menu_separator_file_sep_1")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
                .height
                .value,
            0.25f,
        )

        // Sibling layout packs must not render Swiss Grid viewport hairlines
        val siblingPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LCARS,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.BRUTALIST,
            LayoutPacks.POLISHED,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.TERMINAL,
            LayoutPacks.MAC_AQUA,
        )
        for (pack in siblingPacks) {
            composeRule.runOnUiThread {
                highContrast = false
                currentPack = pack
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("desktop_menu_bar_swiss_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_swiss_divider").assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun orbitalHudDesktopBars_renderAccentBorderAndBeaconAcrossGlassAndHighContrastModes() {
        var currentPack by mutableStateOf(LayoutPacks.ORBITAL)
        var currentPaletteKey by mutableStateOf("orbital_dark")
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var capturedColorScheme by mutableStateOf<androidx.compose.material3.ColorScheme?>(null)
        var capturedLook by mutableStateOf<app.linkpoint.viewer.theme.ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentPack,
                glassEffectsEnabled = glassEnabled,
                highContrastOverride = highContrast,
            ) {
                capturedColorScheme = MaterialTheme.colorScheme
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.size(width = 1440.dp, height = 900.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = currentPack.navChrome,
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                clockText = "14:25",
                                floaters = defaultDesktopFloaters(),
                                dockButtons = defaultDesktopDockButtons(),
                            ),
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val orbitalModes = listOf(
            Triple("frosted", true, false),
            Triple("glass-off", false, false),
            Triple("high-contrast", true, true),
        )
        for ((modeLabel, modeGlass, modeHighContrast) in orbitalModes) {
            composeRule.runOnIdle {
                currentPack = LayoutPacks.ORBITAL
                currentPaletteKey = "orbital_dark"
                glassEnabled = modeGlass
                highContrast = modeHighContrast
            }
            composeRule.waitForIdle()

            val cs = requireNotNull(capturedColorScheme)
            val look = requireNotNull(capturedLook)
            val expectedColor = resolveOrbitalCapsuleBorderColor(cs, highContrast = look.highContrast)
            val expectedStroke = look.borderStroke(
                color = expectedColor,
                width = resolveShellRuleWidth(LayoutPacks.ORBITAL.borderWidth),
            )

            val _ = composeRule.onNodeWithTag("desktop_menu_bar_orbital_beacon").assertIsDisplayed()

            val menuBarNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed().fetchSemanticsNode()
            val taskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed().fetchSemanticsNode()
            val menuBorder = menuBarNode.observedBorders().singleOrNull()
            val taskbarBorder = taskbarNode.observedBorders().singleOrNull()

            assertNotNull("ORBITAL_HUD ($modeLabel) menu bar must render BorderModifierNodeElement", menuBorder)
            assertNotNull("ORBITAL_HUD ($modeLabel) taskbar must render BorderModifierNodeElement", taskbarBorder)
            assertEquals("ORBITAL_HUD ($modeLabel) menu bar border color", expectedColor, menuBorder?.color)
            assertEquals("ORBITAL_HUD ($modeLabel) taskbar border color", expectedColor, taskbarBorder?.color)
            assertEquals("ORBITAL_HUD ($modeLabel) menu bar border width", expectedStroke.width, menuBorder?.width)
            assertEquals("ORBITAL_HUD ($modeLabel) taskbar border width", expectedStroke.width, taskbarBorder?.width)

            if (modeGlass && !modeHighContrast) {
                val menuGlass = menuBarNode.layoutInfo.getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<ThemedLiquidGlassElement>()
                    .single()
                val taskbarGlass = taskbarNode.layoutInfo.getModifierInfo()
                    .map { it.modifier }
                    .filterIsInstance<ThemedLiquidGlassElement>()
                    .single()
                assertFalse("ORBITAL_HUD ($modeLabel) menu bar must suppress generic glass rim", menuGlass.drawRim)
                assertFalse("ORBITAL_HUD ($modeLabel) taskbar must suppress generic glass rim", taskbarGlass.drawRim)
            }
        }

        composeRule.runOnIdle {
            currentPack = LayoutPacks.LIQUID_GLASS
            currentPaletteKey = "liquid_glass"
            glassEnabled = true
            highContrast = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("desktop_menu_bar_orbital_beacon").assertDoesNotExist()
        val liquidMenuNode = composeRule.onNodeWithTag("desktop_menu_bar").assertIsDisplayed().fetchSemanticsNode()
        val liquidTaskbarNode = composeRule.onNodeWithTag("desktop_taskbar").assertIsDisplayed().fetchSemanticsNode()
        assertTrue(
            "LIQUID_GLASS menu bar must not render Orbital BorderModifierNodeElement under frosted glass",
            liquidMenuNode.observedBorders().isEmpty(),
        )
        assertTrue(
            "LIQUID_GLASS taskbar must not render Orbital BorderModifierNodeElement under frosted glass",
            liquidTaskbarNode.observedBorders().isEmpty(),
        )
        assertTrue(
            "LIQUID_GLASS menu bar must retain generic frosted rim",
            liquidMenuNode.layoutInfo.getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
                .drawRim,
        )
        assertTrue(
            "LIQUID_GLASS taskbar must retain generic frosted rim",
            liquidTaskbarNode.layoutInfo.getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<ThemedLiquidGlassElement>()
                .single()
                .drawRim,
        )
    }

    @Test
    fun win95InlineChatInput_separatesSunkenWellAndRaisedSayButtonWithoutOverlap() {
        var chatText by mutableStateOf("hello")
        var currentLayout by mutableStateOf(LayoutPacks.WIN95)
        var maxWidth by mutableStateOf(260.dp)
        var expectedGap by mutableStateOf(0.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = currentLayout,
            ) {
                expectedGap = LocalLinkpointDensity.current.microSpacing
                Box(Modifier.size(width = 360.dp, height = 80.dp)) {
                    DesktopInlineChatInput(
                        value = chatText,
                        onValueChange = { chatText = it },
                        onSubmit = {},
                        minWidth = 140.dp,
                        maxWidth = maxWidth,
                        height = 48.dp,
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val formBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_form").getUnclippedBoundsInRoot()
        val wellBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_input_well").getUnclippedBoundsInRoot()
        val sayBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_say").getUnclippedBoundsInRoot()

        assertTrue(
            "Win95 sunken chat well right (${wellBounds.right}) must sit strictly before SAY button left (${sayBounds.left})",
            wellBounds.right < sayBounds.left,
        )
        val observedGap = sayBounds.left - wellBounds.right
        assertEquals(
            "Win95 gap between sunken chat well and SAY button must match microSpacing ($expectedGap)",
            expectedGap.value,
            observedGap.value,
            0.5f,
        )
        assertTrue(
            "Win95 chat well must remain inside chat form bounds ($wellBounds vs $formBounds)",
            wellBounds.left >= formBounds.left - 0.5.dp && wellBounds.right <= formBounds.right + 0.5.dp,
        )
        assertTrue(
            "Win95 SAY button must remain inside chat form bounds ($sayBounds vs $formBounds)",
            sayBounds.left >= formBounds.left - 0.5.dp && sayBounds.right <= formBounds.right + 0.5.dp,
        )
        assertTrue("Win95 SAY button must preserve >= 48dp width, got ${sayBounds.width}", sayBounds.width >= 48.dp)
        assertTrue("Win95 SAY button must preserve >= 48dp height, got ${sayBounds.height}", sayBounds.height >= 48.dp)

        // Narrow desktop widths must shrink only the text well while preserving SAY >= 48dp target size.
        composeRule.runOnIdle { maxWidth = 140.dp }
        composeRule.waitForIdle()
        val narrowWellBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_input_well").getUnclippedBoundsInRoot()
        val narrowSayBounds = composeRule.onNodeWithTag("desktop_taskbar_chat_say").getUnclippedBoundsInRoot()
        assertTrue(
            "Narrow Win95 chat well right (${narrowWellBounds.right}) must not overlap SAY left (${narrowSayBounds.left})",
            narrowWellBounds.right < narrowSayBounds.left,
        )
        assertTrue(
            "Narrow Win95 chat well must shrink relative to wide width (${narrowWellBounds.width} < ${wellBounds.width})",
            narrowWellBounds.width < wellBounds.width,
        )
        assertTrue(
            "Narrow Win95 SAY button must preserve >= 48dp width, got ${narrowSayBounds.width}",
            narrowSayBounds.width >= 48.dp,
        )
        assertTrue(
            "Narrow Win95 SAY button must preserve >= 48dp height, got ${narrowSayBounds.height}",
            narrowSayBounds.height >= 48.dp,
        )

        // Non-retro packs keep the unified ThemedSurface container without desktop_taskbar_chat_input_well.
        composeRule.runOnIdle {
            currentLayout = LayoutPacks.DEFAULT
            maxWidth = 260.dp
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_taskbar_chat_input_well").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_form").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_chat_say").assertIsDisplayed()
    }

    @Test
    fun artDecoTaskbar_rendersUppercaseTrackedWindowPillsAndCamHudWhileNonArtDecoKeepsMixedCase() {
        var currentLayout by mutableStateOf(LayoutPacks.RULE_RAIL)
        var currentPalette by mutableStateOf(Palettes.byKey("deco"))
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true, unreadCount = 3)
                "friends" -> floater.copy(isOpen = true, isMinimized = false, isFocused = false)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette,
                layout = currentLayout,
            ) {
                Box(Modifier.size(width = 1024.dp, height = 120.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Art Deco taskbar pills and CAM HUD must render uppercase with 0.18em letter spacing.
        val artDecoInventoryPill = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active", useUnmergedTree = true)
        val artDecoFriendsPill = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused", useUnmergedTree = true)
        val artDecoRadarPill = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized", useUnmergedTree = true)
        val artDecoCamHud = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle", useUnmergedTree = true)

        val _ = artDecoInventoryPill.performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_badge_inventory", useUnmergedTree = true).assertIsDisplayed()
        val artDecoInventoryLabel = composeRule.onNode(
            hasText("INVENTORY") and hasAnyAncestor(hasTestTag("desktop_floater_pill_inventory_active")),
            useUnmergedTree = true,
        )
        val _ = artDecoInventoryLabel.assertIsDisplayed()
        val artDecoPillStyle = readTextStyle(artDecoInventoryLabel, "Art Deco inventory taskbar pill")
        assertEquals(0.18.em, artDecoPillStyle.letterSpacing)

        val _ = artDecoFriendsPill.performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText("FRIENDS") and hasAnyAncestor(hasTestTag("desktop_floater_pill_friends_unfocused")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val _ = artDecoRadarPill.performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText("RADAR") and hasAnyAncestor(hasTestTag("desktop_floater_pill_radar_minimized")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val _ = artDecoCamHud.assertIsDisplayed()
        val artDecoCamHudLabel = composeRule.onNode(
            hasText("CAM HUD") and hasAnyAncestor(hasTestTag("desktop_taskbar_cam_hud_toggle")),
            useUnmergedTree = true,
        )
        val _ = artDecoCamHudLabel.assertIsDisplayed()
        val artDecoCamHudStyle = readTextStyle(artDecoCamHudLabel, "Art Deco CAM HUD toggle")
        assertEquals(0.18.em, artDecoCamHudStyle.letterSpacing)

        // Switching to a non-Art Deco layout must restore mixed-case pill labels and default letter spacing.
        composeRule.runOnIdle {
            currentLayout = LayoutPacks.DEFAULT
            currentPalette = Palettes.ALL.first()
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val defaultInventoryLabel = composeRule.onNode(
            hasText("Inventory") and hasAnyAncestor(hasTestTag("desktop_floater_pill_inventory_active")),
            useUnmergedTree = true,
        )
        val _ = defaultInventoryLabel.assertIsDisplayed()
        val defaultPillStyle = readTextStyle(defaultInventoryLabel, "Default inventory taskbar pill")
        assertNotEquals(0.18.em, defaultPillStyle.letterSpacing)

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText("Friends") and hasAnyAncestor(hasTestTag("desktop_floater_pill_friends_unfocused")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNode(
            hasText("Radar") and hasAnyAncestor(hasTestTag("desktop_floater_pill_radar_minimized")),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        val defaultCamHudLabel = composeRule.onNode(
            hasText("CAM HUD") and hasAnyAncestor(hasTestTag("desktop_taskbar_cam_hud_toggle")),
            useUnmergedTree = true,
        )
        val _ = defaultCamHudLabel.assertIsDisplayed()
        val defaultCamHudStyle = readTextStyle(defaultCamHudLabel, "Default CAM HUD toggle")
        assertNotEquals(0.18.em, defaultCamHudStyle.letterSpacing)
    }

    @Test
    fun metroTaskbarRendersLowercaseSansSerifLabelsAndBoldLightWeightsAcrossPillsCamHudAndDock() {
        var currentLayout by mutableStateOf(LayoutPacks.METRO)
        var currentPalette by mutableStateOf(Palettes.byKey("metro_cyan"))
        var camHudActive by mutableStateOf(true)
        var capturedLook: ResolvedLook? = null
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isFocused = true, isMinimized = false, unreadCount = 2)
                "friends" -> floater.copy(isOpen = true, isFocused = false, isMinimized = false)
                "radar" -> floater.copy(isOpen = true, isFocused = false, isMinimized = true)
                else -> floater.copy(isOpen = false, isFocused = false, isMinimized = false)
            }
        }
        val dockButtons = defaultDesktopDockButtons().map { btn ->
            when (btn.id) {
                DesktopDockButtonId.FLY -> btn.copy(active = true, enabled = true)
                DesktopDockButtonId.SIT -> btn.copy(active = false, enabled = true)
                else -> btn
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = currentPalette, layout = currentLayout) {
                capturedLook = LocalLinkpointLook.current
                Box(Modifier.size(width = 1024.dp, height = 120.dp)) {
                    DesktopTaskbar(
                        state = makeDesktopState(
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                floaters = floaters,
                                camHudActive = camHudActive,
                                dockButtons = dockButtons,
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val metroLook = requireNotNull(capturedLook)

        // Window pills: lowercase, Bold active vs Light inactive, 48.dp min height
        val activePill = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val activePillLabel = composeRule.onNode(
            hasText("inventory") and hasAnyAncestor(hasTestTag("desktop_floater_pill_inventory_active")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(FontWeight.Bold, readTextStyle(activePillLabel, "Metro active window pill").fontWeight)
        assertTrue(activePill.fetchSemanticsNode().boundsInRoot.width > 0f)

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_friends_unfocused", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val inactivePillLabel = composeRule.onNode(
            hasText("friends") and hasAnyAncestor(hasTestTag("desktop_floater_pill_friends_unfocused")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(FontWeight.Light, readTextStyle(inactivePillLabel, "Metro inactive window pill").fontWeight)

        val _ = composeRule.onNodeWithTag("desktop_floater_pill_radar_minimized", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val minimizedPillLabel = composeRule.onNode(
            hasText("radar") and hasAnyAncestor(hasTestTag("desktop_floater_pill_radar_minimized")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(FontWeight.Light, readTextStyle(minimizedPillLabel, "Metro minimized window pill").fontWeight)

        // CAM HUD toggle: lowercase, Bold when active -> Light when inactive
        val camHudActiveLabel = composeRule.onNode(
            hasText("cam hud") and hasAnyAncestor(hasTestTag("desktop_taskbar_cam_hud_toggle")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(FontWeight.Bold, readTextStyle(camHudActiveLabel, "Metro active CAM HUD toggle").fontWeight)

        // Dock buttons: lowercase sans-serif (bodyFontFamily), Bold active vs Light inactive
        val activeDockLabel = composeRule.onNode(
            hasText("fly") and hasAnyAncestor(hasTestTag("desktop_dock_btn_fly")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val activeDockStyle = readTextStyle(activeDockLabel, "Metro active dock button")
        assertEquals(metroLook.bodyFontFamily, activeDockStyle.fontFamily)
        assertEquals(FontWeight.Bold, activeDockStyle.fontWeight)

        val inactiveDockLabel = composeRule.onNode(
            hasText("sit") and hasAnyAncestor(hasTestTag("desktop_dock_btn_sit")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val inactiveDockStyle = readTextStyle(inactiveDockLabel, "Metro inactive dock button")
        assertEquals(metroLook.bodyFontFamily, inactiveDockStyle.fontFamily)
        assertEquals(FontWeight.Light, inactiveDockStyle.fontWeight)

        // Toggle CAM HUD inactive -> Light weight
        composeRule.runOnIdle { camHudActive = false }
        composeRule.waitForIdle()
        val camHudInactiveLabel = composeRule.onNode(
            hasText("cam hud") and hasAnyAncestor(hasTestTag("desktop_taskbar_cam_hud_toggle")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(FontWeight.Light, readTextStyle(camHudInactiveLabel, "Metro inactive CAM HUD toggle").fontWeight)

        // Switch to Brutalist -> restores Title Case pills, SemiBold/Normal pill weights, and monospace dock labels
        composeRule.runOnIdle {
            currentLayout = LayoutPacks.BRUTALIST
            currentPalette = Palettes.ALL.first()
        }
        composeRule.waitForIdle()
        val brutalistLook = requireNotNull(capturedLook)
        val _ = composeRule.onNodeWithTag("desktop_floater_pill_inventory_active", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val brutalistPillLabel = composeRule.onNode(
            hasText("Inventory") and hasAnyAncestor(hasTestTag("desktop_floater_pill_inventory_active")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertEquals(FontWeight.SemiBold, readTextStyle(brutalistPillLabel, "Brutalist active window pill").fontWeight)
        val _ = composeRule.onNodeWithTag("desktop_dock_btn_fly", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        val brutalistDockLabel = composeRule.onNode(
            hasText("FLY") and hasAnyAncestor(hasTestTag("desktop_dock_btn_fly")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        val brutalistDockStyle = readTextStyle(brutalistDockLabel, "Brutalist dock button")
        assertEquals(brutalistLook.monoFontFamily, brutalistDockStyle.fontFamily)
        assertEquals(FontWeight.Bold, brutalistDockStyle.fontWeight)
    }

    @Test
    fun desktopMenuBar_avatarMenuDisplaysRecoveryCommandsDispatchesActionsAndReleasesFocus() {
        val actions = mutableListOf<DesktopMenuAction>()
        var focusReleases = 0
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.ALL.first(),
            ) {
                Box(Modifier.size(width = 1280.dp, height = 800.dp)) {
                    DesktopMenuBar(
                        state = makeDesktopState(
                            isWide = true,
                            desktopChrome = DesktopChromeState(
                                enabled = true,
                                isConnected = true,
                                onMenuAction = { actions += it },
                                onReleaseMenuFocus = { focusReleases++ },
                            ),
                        ),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_header_avatar").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("desktop_menu_dropdown_avatar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_avatar_appearance").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_avatar_force_rebake")
            .assertIsDisplayed()
            .assertTextContains("Ctrl+Alt+R")
        val _ = composeRule.onNodeWithTag("desktop_menu_item_avatar_reset_skeleton").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("desktop_menu_item_avatar_force_rebake").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(DesktopMenuAction.ForceAppearanceRebake), actions)
        assertEquals(1, focusReleases)

        val _ = composeRule.onNodeWithTag("desktop_menu_header_avatar").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_avatar_reset_skeleton").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(DesktopMenuAction.ForceAppearanceRebake, DesktopMenuAction.ResetSkeleton),
            actions,
        )
        assertEquals(2, focusReleases)

        val _ = composeRule.onNodeWithTag("desktop_menu_header_avatar").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_menu_item_avatar_appearance").performClick()
        composeRule.waitForIdle()
        assertEquals(
            listOf(
                DesktopMenuAction.ForceAppearanceRebake,
                DesktopMenuAction.ResetSkeleton,
                DesktopMenuAction.OpenOutfits,
            ),
            actions,
        )
    }

    @Test
    fun pipBoyDesktopShell_gatesScanlinesRendersDividersAndUpdatesCrtStatusAcrossPalettes() {
        var currentPack by mutableStateOf(LayoutPacks.PIP_BOY)
        var currentPalette by mutableStateOf(Palettes.byKey("pipboy_phosphor_green"))
        var currentDestination by mutableStateOf(NavDestination.CHAT)
        var currentCrtStatus by mutableStateOf(CrtStatus.ON)
        var currentCrtEnabled by mutableStateOf(true)
        var currentHighContrast by mutableStateOf(false)
        var currentWidth by mutableStateOf(1024.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette,
                layout = currentPack,
            ) {
                CompositionLocalProvider(
                    LocalHighContrastEnabled provides currentHighContrast,
                    LocalCrtStatus provides currentCrtStatus,
                    LocalCrtEffectsEnabled provides currentCrtEnabled,
                ) {
                    Box(Modifier.size(width = currentWidth, height = 768.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = currentPack.navChrome,
                            state = makeDesktopState(
                                selectedDestination = currentDestination,
                                isWide = true,
                                desktopChrome = DesktopChromeState(
                                    enabled = true,
                                    clockText = "14:25",
                                    dockButtons = defaultDesktopDockButtons(),
                                ),
                            ),
                        ) {
                            Text("Pip-Boy Desktop Body")
                        }
                    }
                }
            }
        }

        // 1. Non-world destination with CRT enabled mounts scanlines, Pip-Boy dividers, and CRT: ON chip.
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_menu_bar_pipboy_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_taskbar_pipboy_divider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("desktop_status_crt")
            .assertIsDisplayed()
            .assertTextEquals("CRT: ON")
            .assertContentDescriptionEquals("CRT scanlines on")

        // Menu bar and taskbar suppress duplicate 4-sided borders when Pip-Boy dividers are active.
        val menuBarModifiers = composeRule.onNodeWithTag("desktop_menu_bar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.toString() }
        val taskbarModifiers = composeRule.onNodeWithTag("desktop_taskbar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .layoutInfo
            .getModifierInfo()
            .map { it.modifier.toString() }
        assertFalse(
            "DesktopMenuBar must suppress 4-sided BorderModifierNodeElement under Pip-Boy: $menuBarModifiers",
            menuBarModifiers.any { it.contains("BorderModifierNodeElement") },
        )
        assertFalse(
            "DesktopTaskbar must suppress 4-sided BorderModifierNodeElement under Pip-Boy: $taskbarModifiers",
            taskbarModifiers.any { it.contains("BorderModifierNodeElement") },
        )

        // Preserves 48dp minimum touch targets and CircleShape focus indicator.
        val _ = composeRule.onNodeWithTag("desktop_taskbar").assertHeightIsAtLeast(DESKTOP_MIN_TARGET_SIZE)
        val pipBoyCs = buildLinkpointColorScheme(currentPalette, LayoutPacks.PIP_BOY)
        val pipBoyExtra = buildLinkpointExtraColors(currentPalette, LayoutPacks.PIP_BOY, pipBoyCs)
        val pipBoyLook = LookResolver.resolve(
            layout = LayoutPacks.PIP_BOY,
            colorScheme = pipBoyCs,
            extra = pipBoyExtra,
            paletteEffects = currentPalette.effects,
            paletteDesktopAdaptation = currentPalette.desktopAdaptation,
        )
        assertEquals(CircleShape, resolveDesktopTaskbarFocusIndicatorShape(pipBoyLook))

        // 2. Selecting NavDestination.WORLD suppresses scanlines and updates chip to CRT: 3D OFF.
        composeRule.runOnUiThread { currentDestination = NavDestination.WORLD }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_crt")
            .assertIsDisplayed()
            .assertTextEquals("CRT: 3D OFF")
            .assertContentDescriptionEquals("CRT scanlines off over 3D viewport")

        // 3. Disabling CRT effects hides scanlines on non-world screens and updates chip to CRT: OFF.
        composeRule.runOnUiThread {
            currentDestination = NavDestination.INVENTORY
            currentCrtEnabled = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_crt")
            .assertIsDisplayed()
            .assertTextEquals("CRT: OFF")
            .assertContentDescriptionEquals("CRT scanlines off")

        // 4. Paused CRT states (power and accessibility) hide scanlines and display CRT: PAUSED.
        composeRule.runOnUiThread {
            currentCrtEnabled = true
            currentCrtStatus = CrtStatus.PAUSED_POWER
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_crt")
            .assertIsDisplayed()
            .assertTextEquals("CRT: PAUSED")
            .assertContentDescriptionEquals("CRT scanlines paused by battery or thermal policy")

        composeRule.runOnUiThread { currentCrtStatus = CrtStatus.PAUSED_A11Y }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_status_crt")
            .assertIsDisplayed()
            .assertTextEquals("CRT: PAUSED")
            .assertContentDescriptionEquals("CRT scanlines paused by High Contrast or reduced motion")

        // 5. Light and high-contrast palettes retain Pip-Boy dividers and CRT status chip.
        for ((paletteKey, highContrast) in listOf(
            "paper_light" to false,
            "high_contrast_dark" to true,
        )) {
            composeRule.runOnUiThread {
                currentPalette = Palettes.byKey(paletteKey)
                currentHighContrast = highContrast
                currentCrtStatus = CrtStatus.ON
                currentDestination = NavDestination.CHAT
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_menu_bar_pipboy_divider").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_taskbar_pipboy_divider").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("desktop_status_crt").assertIsDisplayed()
        }

        // 6. Narrow tablet width collapses CRT chip without hiding primary menu triggers.
        composeRule.runOnUiThread {
            currentPalette = Palettes.byKey("pipboy_phosphor_green")
            currentHighContrast = false
            currentWidth = 600.dp
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("desktop_status_crt").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_menu_header_file").assertIsDisplayed()

        // 7. Peer desktop packs do not render Pip-Boy scanlines, dividers, or CRT chips.
        composeRule.runOnUiThread { currentWidth = 1024.dp }
        val nonPipBoyPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.TERMINAL,
            LayoutPacks.LCARS,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.STARGATE,
        )
        for (pack in nonPipBoyPacks) {
            composeRule.runOnUiThread { currentPack = pack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_menu_bar_pipboy_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_taskbar_pipboy_divider").assertDoesNotExist()
            composeRule.onNodeWithTag("desktop_status_crt").assertDoesNotExist()
        }
    }

    private fun readTextStyle(
        node: SemanticsNodeInteraction,
        label: String,
    ): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        val action = node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action
        val invoked = action?.invoke(results) == true
        assertTrue("Expected GetTextLayoutResult action on $label", invoked)
        assertTrue("Expected TextLayoutResult on $label", results.isNotEmpty())
        return results.first().layoutInput.style
    }
}
