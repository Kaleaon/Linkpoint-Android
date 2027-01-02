package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.DESKTOP_MIN_TARGET_SIZE
import app.linkpoint.viewer.ui.components.DesktopInlineChatInput
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarFocusIndicatorShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
class DesktopChromeComposeRobolectricPart8Test : DesktopChromeComposeRobolectricTestBase() {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    @Config(qualifiers = "w1280dp-h800dp-land")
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
}
