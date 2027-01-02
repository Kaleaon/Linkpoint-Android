package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.sim.LocalGridServer
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlShape
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.concurrent.Executors

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricPart6Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val expectedOrbitalControlShape = RoundedCornerShape(999.dp)
        assertEquals(
            expectedOrbitalControlShape,
            resolveDesktopTaskbarControlShape(orbitalLook, RectangleShape),
        )
        assertTrue(
            "Expected ORBITAL desktop_taskbar_chat_form to preserve $expectedOrbitalControlShape",
            expectedOrbitalControlShape in extractModifierShapes(
                composeRule.onNodeWithTag("desktop_taskbar_chat_form").fetchSemanticsNode(),
            ),
        )
        assertTrue(
            "Expected ORBITAL desktop_floater_pill_inventory_active to preserve $expectedOrbitalControlShape",
            expectedOrbitalControlShape in extractModifierShapes(
                composeRule.onNodeWithTag("desktop_floater_pill_inventory_active").fetchSemanticsNode(),
            ),
        )
        assertTrue(
            "Expected ORBITAL desktop_taskbar_cam_hud_toggle to preserve $expectedOrbitalControlShape",
            expectedOrbitalControlShape in extractModifierShapes(
                composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle").fetchSemanticsNode(),
            ),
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
}
