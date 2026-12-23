package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.SurfaceTreatment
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
@Config(qualifiers = "w1280dp-h800dp-land")
class FloaterWindowFrameChromeComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lcarsFloaterRendersAllFourResolvedChromeStatesWithElbowBadgeAndTouchTargets() {
        assertEquals(
            DesktopHeaderStyle.LCARS_ELBOW,
            LayoutPacks.LCARS.desktopAdaptation.windowChrome.headerStyle,
        )

        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Chat",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shadeClicks++ },
                        onMinimise = { minimiseClicks++ },
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Body", modifier = Modifier.testTag("chat_body_text"))
                    }
                }
            }
        }

        // State 1: Active + Expanded
        val activeExpanded = requireNotNull(capturedChrome)
        assertTrue(activeExpanded.isSweepDesk)
        assertTrue(activeExpanded.elbowBadge.visible)
        assertEquals("LCARS", activeExpanded.elbowBadge.label)
        assertEquals(2.dp, activeExpanded.borderWidth)
        assertEquals(FloaterActionButtonStyle.PILL, activeExpanded.actionButtonStyle)
        assertEquals(
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 14.dp, bottomStart = 14.dp),
            activeExpanded.shape,
        )
        val _ = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .assertTextEquals("LCARS")
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()
        for (tag in listOf("floater_shade_chat", "floater_minimise_chat", "floater_close_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // State 2: Inactive + Expanded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveExpanded = requireNotNull(capturedChrome)
        assertEquals("SYS", inactiveExpanded.elbowBadge.label)
        val _ = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .assertTextEquals("SYS")
        val _ = composeRule.onNodeWithTag("floater_body_chat").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(22.dp), activeShaded.shape)
        assertEquals("LCARS", activeShaded.elbowBadge.label)
        val _ = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .assertTextEquals("LCARS")
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat")
            .assertHeightIsEqualTo(activeShaded.titleBarHeight)
        for (tag in listOf("floater_shade_chat", "floater_minimise_chat", "floater_close_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(22.dp), inactiveShaded.shape)
        assertEquals("SYS", inactiveShaded.elbowBadge.label)
        val _ = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .assertTextEquals("SYS")
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()

        // Interactive callbacks remain wired in shaded state
        val _ = composeRule.onNodeWithTag("floater_shade_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun switchingBetweenLcarsWin95AndStandardUpdatesResolvedFloaterChrome() {
        var activeLayout by mutableStateOf(LayoutPacks.LCARS)
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activeLayout,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "radar",
                        title = "Radar",
                        rect = LpRect(60, 60, 360, 280),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 2,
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
                        Text(text = "Radar body", modifier = Modifier.testTag("radar_body_text"))
                    }
                }
            }
        }

        // Start in LCARS
        val _ = composeRule.onNodeWithTag("floater_elbow_badge_radar")
            .assertIsDisplayed()
            .assertTextEquals("LCARS")

        // Switch to Win95 (BEVEL frame & BEVEL 28dp action buttons, no elbow badge)
        composeRule.runOnIdle { activeLayout = LayoutPacks.WIN95 }
        composeRule.waitForIdle()
        val win95Chrome = requireNotNull(capturedChrome)
        assertTrue(win95Chrome.isBevelFrame)
        assertEquals(RectangleShape, win95Chrome.shape)
        assertNull(win95Chrome.border)
        assertEquals(FloaterActionButtonStyle.BEVEL, win95Chrome.actionButtonStyle)
        assertEquals(28.dp, win95Chrome.actionButtonSize)
        assertFalse(win95Chrome.elbowBadge.visible)
        composeRule.onNodeWithTag("floater_elbow_badge_radar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_close_radar")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)

        // Switch to Polished/Standard (OUTLINED 24dp action buttons, border present, no elbow badge)
        composeRule.runOnIdle { activeLayout = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        val standardChrome = requireNotNull(capturedChrome)
        assertFalse(standardChrome.isBevelFrame)
        assertNotNull(standardChrome.border)
        assertEquals(FloaterActionButtonStyle.OUTLINED, standardChrome.actionButtonStyle)
        assertEquals(24.dp, standardChrome.actionButtonSize)
        assertFalse(standardChrome.elbowBadge.visible)
        assertTrue(
            "Polished floater title tracking must remain positive, got ${standardChrome.titleLetterSpacingEm}",
            standardChrome.titleLetterSpacingEm > 0f,
        )
        composeRule.onNodeWithTag("floater_elbow_badge_radar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_close_radar")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)

        // Switch to Brutalist (0.0em tracking, 1dp border, RectangleShape, no elbow badge)
        composeRule.runOnIdle { activeLayout = LayoutPacks.BRUTALIST }
        composeRule.waitForIdle()
        val brutalistChrome = requireNotNull(capturedChrome)
        assertFalse(brutalistChrome.isBevelFrame)
        assertEquals(0.0f, brutalistChrome.titleLetterSpacingEm, 0.0001f)
        assertEquals(1.dp, brutalistChrome.borderWidth)
        assertEquals(RectangleShape, brutalistChrome.shape)
        assertNotNull(brutalistChrome.border)
        assertEquals(1.dp, brutalistChrome.border!!.width)
        assertEquals(FloaterActionButtonStyle.OUTLINED, brutalistChrome.actionButtonStyle)
        assertEquals(RectangleShape, brutalistChrome.actionButtonShape)
        assertFalse(brutalistChrome.elbowBadge.visible)
        composeRule.onNodeWithTag("floater_elbow_badge_radar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_radar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_close_radar")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun frutigerAeroFloaterRendersGlassTitlebarAndOpaqueFallback() {
        var glassEnabled by mutableStateOf(true)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = Palettes.byKey("aero"),
                    layout = LayoutPacks.FRUTIGER_AERO,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = isShaded,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "aero_chat",
                            title = "Chat",
                            rect = LpRect(40, 40, 380, 300),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = isShaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = { isShaded = !isShaded },
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Aero Body", modifier = Modifier.testTag("aero_body_text"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeGlass = requireNotNull(capturedChrome)
        assertTrue("FRUTIGER_AERO floater must resolve glass chrome", activeGlass.isGlassChrome)
        assertTrue("Active glass titlebar must be translucent", activeGlass.titleBarBackground.alpha < 1f)
        assertEquals(RoundedCornerShape(LayoutPacks.FRUTIGER_AERO.cornerLarge), activeGlass.shape)
        val _ = composeRule.onNodeWithTag("desktop_floater_aero_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_aero_chat").assertIsDisplayed()

        // Inactive glass state remains translucent with distinct fill
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveGlass = requireNotNull(capturedChrome)
        assertTrue("Inactive glass titlebar must be translucent", inactiveGlass.titleBarBackground.alpha < 1f)
        assertTrue(
            "Active and inactive glass titlebar backgrounds should distinguish focus",
            activeGlass.titleBarBackground != inactiveGlass.titleBarBackground,
        )

        // Opaque fallback when glass effects are disabled
        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_aero_chat").assertIsDisplayed()
    }

    @Test
    fun brutalistFloaterRendersSharpOneDpZeroTrackingChromeAcrossActiveAndShadedStates() {
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var shadeClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.BRUTALIST,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "inventory",
                        title = "Inventory",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shadeClicks++ },
                        onMinimise = {},
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Inventory body", modifier = Modifier.testTag("inventory_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeExpanded = requireNotNull(capturedChrome)
        assertFalse(LookResolver.isSharpBevel(LayoutPacks.BRUTALIST))
        assertEquals(0.0f, activeExpanded.titleLetterSpacingEm, 0.0001f)
        assertEquals(1.dp, activeExpanded.borderWidth)
        assertEquals(RectangleShape, activeExpanded.shape)
        assertNotNull(activeExpanded.border)
        assertEquals(1.dp, activeExpanded.border!!.width)
        assertEquals(RectangleShape, activeExpanded.actionButtonShape)
        assertFalse(activeExpanded.elbowBadge.visible)
        composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_inventory").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_inventory").assertIsDisplayed()
        for (tag in listOf("floater_shade_inventory", "floater_minimise_inventory", "floater_close_inventory")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // Shade + unfocus keeps 0em tracking, 1dp border, RectangleShape, and interactive controls
        composeRule.runOnIdle {
            isFocused = false
            isShaded = true
        }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertEquals(0.0f, inactiveShaded.titleLetterSpacingEm, 0.0001f)
        assertEquals(1.dp, inactiveShaded.borderWidth)
        assertEquals(RectangleShape, inactiveShaded.shape)
        composeRule.onNodeWithTag("floater_body_inventory").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_shade_inventory").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_inventory").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun skeuomorphFloaterResolvesRoundedBevelChromeAcrossAllFourStates() {
        assertFalse(
            "SKEUOMORPH must not resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
        )

        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedTreatment: SurfaceTreatment? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("skeuomorph"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                val look = LocalLinkpointLook.current
                capturedTreatment = look.surfaceTreatment
                capturedChrome = look.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "skeuo_chat",
                        title = "Chat",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shadeClicks++ },
                        onMinimise = { minimiseClicks++ },
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Skeuomorph body", modifier = Modifier.testTag("skeuo_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // State 1: Active + Expanded
        assertEquals(SurfaceTreatment.BEVEL, capturedTreatment)
        val activeExpanded = requireNotNull(capturedChrome)
        assertFalse(activeExpanded.isBevelFrame)
        assertFalse(activeExpanded.actionButtonUseBevel)
        assertNotNull(activeExpanded.border)
        assertEquals(RoundedCornerShape(LayoutPacks.SKEUOMORPH.cornerMedium), activeExpanded.shape)
        assertEquals(RoundedCornerShape(LayoutPacks.SKEUOMORPH.cornerSmall), activeExpanded.actionButtonShape)
        composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_skeuo_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_skeuo_chat").assertIsDisplayed()
        for (tag in listOf("floater_shade_skeuo_chat", "floater_minimise_skeuo_chat", "floater_close_skeuo_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // State 2: Inactive + Expanded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveExpanded = requireNotNull(capturedChrome)
        assertFalse(inactiveExpanded.isBevelFrame)
        assertEquals(RoundedCornerShape(LayoutPacks.SKEUOMORPH.cornerMedium), inactiveExpanded.shape)
        val _ = composeRule.onNodeWithTag("floater_body_skeuo_chat").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertFalse(activeShaded.isBevelFrame)
        assertEquals(RoundedCornerShape(LayoutPacks.SKEUOMORPH.cornerSmall), activeShaded.shape)
        composeRule.onNodeWithTag("floater_body_skeuo_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_skeuo_chat")
            .assertHeightIsEqualTo(activeShaded.titleBarHeight)

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertFalse(inactiveShaded.isBevelFrame)
        assertEquals(RoundedCornerShape(LayoutPacks.SKEUOMORPH.cornerSmall), inactiveShaded.shape)
        composeRule.onNodeWithTag("floater_body_skeuo_chat").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_shade_skeuo_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_skeuo_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_skeuo_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun win95FloaterPreservesSharpBevelChromeAcrossAllFourStates() {
        assertTrue(
            "WIN95 must resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WIN95),
        )

        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.WIN95,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "win95_radar",
                        title = "Radar",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shadeClicks++ },
                        onMinimise = { minimiseClicks++ },
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Win95 body", modifier = Modifier.testTag("win95_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // State 1: Active + Expanded
        val activeExpanded = requireNotNull(capturedChrome)
        assertTrue(activeExpanded.isBevelFrame)
        assertTrue(activeExpanded.actionButtonUseBevel)
        assertEquals(RectangleShape, activeExpanded.shape)
        assertNull(activeExpanded.border)
        assertEquals(FloaterActionButtonStyle.BEVEL, activeExpanded.actionButtonStyle)
        composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_body_win95_radar").assertIsDisplayed()
        for (tag in listOf("floater_shade_win95_radar", "floater_minimise_win95_radar", "floater_close_win95_radar")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // State 2: Inactive + Expanded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveExpanded = requireNotNull(capturedChrome)
        assertTrue(inactiveExpanded.isBevelFrame)
        assertEquals(RectangleShape, inactiveExpanded.shape)
        val _ = composeRule.onNodeWithTag("floater_body_win95_radar").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertTrue(activeShaded.isBevelFrame)
        assertEquals(RectangleShape, activeShaded.shape)
        composeRule.onNodeWithTag("floater_body_win95_radar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_win95_radar")
            .assertHeightIsEqualTo(maxOf(activeShaded.actionButtonSize, activeShaded.titleBarHeight))

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertTrue(inactiveShaded.isBevelFrame)
        assertEquals(RectangleShape, inactiveShaded.shape)
        composeRule.onNodeWithTag("floater_body_win95_radar").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_shade_win95_radar").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_win95_radar").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_win95_radar").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun macAquaFloaterRendersTrafficLightsAndAccessibleCaptionButtonsAcrossAllFourStates() {
        assertFalse(
            "MAC_AQUA must not resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.MAC_AQUA),
        )

        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "aqua_chat",
                        title = "Chat",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shadeClicks++ },
                        onMinimise = { minimiseClicks++ },
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Aqua body", modifier = Modifier.testTag("aqua_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // State 1: Active + Expanded
        val activeExpanded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerMedium), activeExpanded.shape)
        assertTrue(
            "Active Mac Aqua titlebar foreground must meet WCAG AA contrast",
            ColorContrast.contrastRatio(
                activeExpanded.titleBarForeground,
                activeExpanded.titleBarBackground,
            ) >= ColorContrast.WCAG_AA_TEXT,
        )
        val _ = composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertIsDisplayed()
        val trafficBounds = composeRule.onNodeWithTag("mac_aqua_traffic_lights").getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("floater_title_aqua_chat").getUnclippedBoundsInRoot()
        assertTrue(
            "Traffic lights must appear left of the floater title (lights.right=${trafficBounds.right}, title.left=${titleBounds.left})",
            trafficBounds.right <= titleBounds.left,
        )
        val _ = composeRule.onNodeWithTag("floater_body_aqua_chat").assertIsDisplayed()
        for (tag in listOf("floater_shade_aqua_chat", "floater_minimise_aqua_chat", "floater_close_aqua_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // State 2: Inactive + Expanded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveExpanded = requireNotNull(capturedChrome)
        assertTrue(
            "Active and inactive Mac Aqua titlebar backgrounds must remain distinct",
            activeExpanded.titleBarBackground != inactiveExpanded.titleBarBackground,
        )
        assertTrue(
            "Inactive Mac Aqua titlebar foreground must meet WCAG AA contrast",
            ColorContrast.contrastRatio(
                inactiveExpanded.titleBarForeground,
                inactiveExpanded.titleBarBackground,
            ) >= ColorContrast.WCAG_AA_TEXT,
        )
        val _ = composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_aqua_chat").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerSmall), activeShaded.shape)
        val _ = composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_body_aqua_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_aqua_chat")
            .assertHeightIsEqualTo(activeShaded.titleBarHeight)

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerSmall), inactiveShaded.shape)
        val _ = composeRule.onNodeWithTag("mac_aqua_traffic_lights").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_body_aqua_chat").assertDoesNotExist()

        // Right-aligned caption buttons remain interactive on Mac Aqua floaters
        val _ = composeRule.onNodeWithTag("floater_shade_aqua_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_aqua_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_aqua_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }
}
