package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.resolveDesktopDropdownMenuItemShape
import app.linkpoint.viewer.ui.components.resolveDesktopInlineChatInputBorder
import app.linkpoint.viewer.ui.components.resolveDesktopMenuBarTriggerBorder
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderWidth
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlShape
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarFocusIndicatorShape
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1024dp-h768dp-land")
class DesktopChromeComposeRobolectricPart3Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val expectedAquaControlShape = RoundedCornerShape(LayoutPacks.MAC_AQUA.desktopAdaptation.taskbar.buttonRadius)
        val expectedAquaChatShape = RoundedCornerShape(LayoutPacks.MAC_AQUA.desktopAdaptation.taskbar.quickChatBorderRadius)
        val expectedAquaGelRadius = "cornerRadius=${LayoutPacks.MAC_AQUA.desktopAdaptation.taskbar.buttonRadius.value}.dp"

        val chatFormNode = composeRule.onNodeWithTag("desktop_taskbar_chat_form")
        val _ = chatFormNode.assertIsDisplayed()
        assertTrue(
            "Expected MAC_AQUA desktop_taskbar_chat_form to use $expectedAquaChatShape",
            expectedAquaChatShape in extractModifierShapes(chatFormNode.fetchSemanticsNode()),
        )

        val activePillNode = composeRule.onNodeWithTag("desktop_floater_pill_chat_active")
        val _ = activePillNode.performScrollTo().assertIsDisplayed()
        val activePillSemanticNode = activePillNode.fetchSemanticsNode()
        val activePillMods = collectModifierNamesAndStrings(activePillSemanticNode)
        assertTrue(
            "Expected focused MAC_AQUA window pill to use $expectedAquaControlShape",
            expectedAquaControlShape in extractModifierShapes(activePillSemanticNode),
        )
        assertTrue(
            "Expected focused MAC_AQUA window pill to apply macAquaGel with $expectedAquaGelRadius, got $activePillMods",
            activePillMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains(expectedAquaGelRadius) },
        )
        val inactivePillNode = composeRule.onNodeWithTag("desktop_floater_pill_radar_unfocused")
        val _ = inactivePillNode.performScrollTo().assertIsDisplayed()
        assertFalse(
            "Expected unfocused MAC_AQUA window pill not to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(inactivePillNode.fetchSemanticsNode()),
        )

        val camHudNode = composeRule.onNodeWithTag("desktop_taskbar_cam_hud_toggle")
        val _ = camHudNode.assertIsDisplayed()
        val camHudSemanticNode = camHudNode.fetchSemanticsNode()
        val camHudMods = collectModifierNamesAndStrings(camHudSemanticNode)
        assertTrue(
            "Expected active MAC_AQUA CAM HUD toggle to use $expectedAquaControlShape",
            expectedAquaControlShape in extractModifierShapes(camHudSemanticNode),
        )
        assertTrue(
            "Expected active MAC_AQUA CAM HUD toggle to apply macAquaGel with $expectedAquaGelRadius, got $camHudMods",
            camHudMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains(expectedAquaGelRadius) },
        )

        val activeDockNode = composeRule.onNodeWithTag("desktop_dock_btn_inv")
        val _ = activeDockNode.performScrollTo().assertIsDisplayed()
        val activeDockSemanticNode = activeDockNode.fetchSemanticsNode()
        val activeDockMods = collectModifierNamesAndStrings(activeDockSemanticNode)
        assertTrue(
            "Expected active MAC_AQUA dock button to use $expectedAquaControlShape",
            expectedAquaControlShape in extractModifierShapes(activeDockSemanticNode),
        )
        assertTrue(
            "Expected active MAC_AQUA dock button to apply macAquaGel with $expectedAquaGelRadius, got $activeDockMods",
            activeDockMods.any { (name, desc) -> name == "ThemedMacAquaGelElement" && desc.contains(expectedAquaGelRadius) },
        )

        val sayNode = composeRule.onNodeWithTag("desktop_taskbar_chat_say")
        val _ = sayNode.assertIsDisplayed()
        assertTrue(
            "Expected MAC_AQUA SAY submit button to apply macAquaGel",
            "ThemedMacAquaGelElement" in collectModifierNames(sayNode.fetchSemanticsNode()),
        )

        // Interactions remain wired
        val _ = activePillNode.performScrollTo().performClick()
        val _ = camHudNode.performClick()
        val _ = activeDockNode.performScrollTo().performClick()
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
}
