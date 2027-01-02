package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ScrollWheel
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PackFontRegistry
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.DesktopMenuBarTrigger
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.resolveArtDecoMetallicStyle
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlShape
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricPart2Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
}
