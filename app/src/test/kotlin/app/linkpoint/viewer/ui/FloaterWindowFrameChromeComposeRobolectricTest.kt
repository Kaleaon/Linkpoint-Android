package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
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
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.DesktopCornerStyle
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.DesktopTextTransform
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.DESKTOP_FLOATER_ACCESSIBLE_STEP_DP
import app.linkpoint.viewer.ui.components.DesktopWindowGeometryPopover
import app.linkpoint.viewer.ui.components.LCARS_ELBOW_LABEL_MAX_FONT_SCALE
import app.linkpoint.viewer.ui.components.LcarsDecorativeLabelKey
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.Win95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import app.linkpoint.viewer.ui.components.resolveWin95TitlebarGradientColors
import app.linkpoint.viewer.ui.components.roundedTactileBevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land")
class FloaterWindowFrameChromeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        assertEquals(1.dp, activeExpanded.borderWidth)
        assertEquals(FloaterActionButtonStyle.PILL, activeExpanded.actionButtonStyle)
        assertEquals(
            RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomEnd = 14.dp, bottomStart = 14.dp),
            activeExpanded.shape,
        )
        val activeExpandedBadge = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals("LCARS", activeExpandedBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(activeExpandedBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        composeRule.onNodeWithTag("floater_header_divider_chat").assertDoesNotExist()
        val activeExpandedBadgeBounds = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .getUnclippedBoundsInRoot()
        val activeExpandedBarBounds = composeRule.onNodeWithTag("floater_elbow_bar_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val activeExpandedBodyBounds = composeRule.onNodeWithTag("floater_body_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(activeExpandedBadgeBounds.bottom.value, activeExpandedBarBounds.top.value, 0.5f)
        assertEquals(activeExpandedBadgeBounds.left.value, activeExpandedBarBounds.left.value, 0.5f)
        assertTrue(activeExpandedBarBounds.width <= activeExpandedBadgeBounds.width)
        assertTrue(activeExpandedBarBounds.right <= activeExpandedBodyBounds.left + 0.5.dp)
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
        val inactiveExpandedBadge = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals("SYS", inactiveExpandedBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(inactiveExpandedBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        composeRule.onNodeWithTag("floater_header_divider_chat").assertDoesNotExist()
        val inactiveExpandedBadgeBounds = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .getUnclippedBoundsInRoot()
        val inactiveExpandedBarBounds = composeRule.onNodeWithTag("floater_elbow_bar_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inactiveExpandedBodyBounds = composeRule.onNodeWithTag("floater_body_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(inactiveExpandedBadgeBounds.bottom.value, inactiveExpandedBarBounds.top.value, 0.5f)
        assertEquals(inactiveExpandedBadgeBounds.left.value, inactiveExpandedBarBounds.left.value, 0.5f)
        assertTrue(inactiveExpandedBarBounds.width <= inactiveExpandedBadgeBounds.width)
        assertTrue(inactiveExpandedBarBounds.right <= inactiveExpandedBodyBounds.left + 0.5.dp)

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(22.dp), activeShaded.shape)
        assertEquals("LCARS", activeShaded.elbowBadge.label)
        val activeShadedBadge = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals("LCARS", activeShadedBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(activeShadedBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        composeRule.onNodeWithTag("floater_header_divider_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_chat")
            .assertHeightIsEqualTo(maxOf(activeShaded.titleBarHeight, 48.dp))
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
        val inactiveShadedBadge = composeRule.onNodeWithTag("floater_elbow_badge_chat")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals("SYS", inactiveShadedBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(inactiveShadedBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
        composeRule.onNodeWithTag("floater_header_divider_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_chat").assertDoesNotExist()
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
    fun lcarsFloaterElbowRailOmitsDividerAndAlignsFlushInRtlAndShortHeights() {
        var isFocused by mutableStateOf(true)
        var floaterRect by mutableStateOf(LpRect(40, 40, 380, 300))

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.LCARS,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = AbsoluteAlignment.TopLeft,
                    ) {
                        FloaterWindowFrame(
                            panelId = "lcars_rtl",
                            title = "Chat",
                            rect = floaterRect,
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Body", modifier = Modifier.testTag("lcars_rtl_body_text"))
                        }
                    }
                }
            }
        }

        // RTL Active + Expanded
        composeRule.onNodeWithTag("floater_header_divider_lcars_rtl").assertDoesNotExist()
        val activeBadgeBounds = composeRule.onNodeWithTag("floater_elbow_badge_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val activeBarBounds = composeRule.onNodeWithTag("floater_elbow_bar_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val activeBodyBounds = composeRule.onNodeWithTag("floater_body_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val activeGripBounds = composeRule.onNodeWithTag("floater_resize_grip_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(activeBadgeBounds.bottom.value, activeBarBounds.top.value, 0.5f)
        assertEquals(activeBadgeBounds.right.value, activeBarBounds.right.value, 0.5f)
        assertTrue(activeBarBounds.width <= activeBadgeBounds.width)
        assertTrue(activeBodyBounds.right <= activeBarBounds.left + 0.5.dp)
        assertTrue(activeGripBounds.left >= activeBodyBounds.left - 0.5.dp)
        assertTrue(activeGripBounds.right <= activeBodyBounds.right + 0.5.dp)
        assertTrue(activeGripBounds.top >= activeBodyBounds.top - 0.5.dp)
        assertTrue(activeGripBounds.bottom <= activeBodyBounds.bottom + 0.5.dp)
        assertTrue(activeGripBounds.right <= activeBarBounds.left + 0.5.dp)

        // RTL Inactive + Expanded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_header_divider_lcars_rtl").assertDoesNotExist()
        val inactiveBadgeBounds = composeRule.onNodeWithTag("floater_elbow_badge_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inactiveBarBounds = composeRule.onNodeWithTag("floater_elbow_bar_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inactiveBodyBounds = composeRule.onNodeWithTag("floater_body_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val inactiveGripBounds = composeRule.onNodeWithTag("floater_resize_grip_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(inactiveBadgeBounds.bottom.value, inactiveBarBounds.top.value, 0.5f)
        assertEquals(inactiveBadgeBounds.right.value, inactiveBarBounds.right.value, 0.5f)
        assertTrue(inactiveBarBounds.width <= inactiveBadgeBounds.width)
        assertTrue(inactiveBodyBounds.right <= inactiveBarBounds.left + 0.5.dp)
        assertTrue(inactiveGripBounds.left >= inactiveBodyBounds.left - 0.5.dp)
        assertTrue(inactiveGripBounds.right <= inactiveBodyBounds.right + 0.5.dp)
        assertTrue(inactiveGripBounds.top >= inactiveBodyBounds.top - 0.5.dp)
        assertTrue(inactiveGripBounds.bottom <= inactiveBodyBounds.bottom + 0.5.dp)
        assertTrue(inactiveGripBounds.right <= inactiveBarBounds.left + 0.5.dp)

        // RTL Short floater: concave inner radius clamps safely without clipping body
        composeRule.runOnIdle {
            isFocused = true
            floaterRect = LpRect(40, 40, 260, 56)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_header_divider_lcars_rtl").assertDoesNotExist()
        val shortBadgeBounds = composeRule.onNodeWithTag("floater_elbow_badge_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val shortBarBounds = composeRule.onNodeWithTag("floater_elbow_bar_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val shortBodyBounds = composeRule.onNodeWithTag("floater_body_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val shortGripBounds = composeRule.onNodeWithTag("floater_resize_grip_lcars_rtl")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(shortBadgeBounds.bottom.value, shortBarBounds.top.value, 0.5f)
        assertEquals(shortBadgeBounds.right.value, shortBarBounds.right.value, 0.5f)
        assertTrue(shortBodyBounds.right <= shortBarBounds.left + 0.5.dp)
        assertTrue(shortGripBounds.left >= shortBodyBounds.left - 0.5.dp)
        assertTrue(shortGripBounds.right <= shortBodyBounds.right + 0.5.dp)
        assertTrue(shortGripBounds.top >= shortBodyBounds.top - 0.5.dp)
        assertTrue(shortGripBounds.bottom <= shortBodyBounds.bottom + 0.5.dp)
        assertTrue(shortGripBounds.right <= shortBarBounds.left + 0.5.dp)
    }

    @Test
    fun lcarsRtlFloaterResizeGripStaysInsideBodyAndDisjointFromElbowRail() {
        var isFocused by mutableStateOf(true)
        var floaterRect by mutableStateOf(LpRect(40, 40, 380, 300))

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.LCARS,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = AbsoluteAlignment.TopLeft,
                    ) {
                        FloaterWindowFrame(
                            panelId = "lcars_rtl_grip",
                            title = "Chat",
                            rect = floaterRect,
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Body", modifier = Modifier.testTag("lcars_rtl_grip_body_text"))
                        }
                    }
                }
            }
        }

        fun assertGripSeparatedFromElbowRail(stateLabel: String) {
            val barBounds = composeRule.onNodeWithTag("floater_elbow_bar_lcars_rtl_grip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val bodyBounds = composeRule.onNodeWithTag("floater_body_lcars_rtl_grip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val gripBounds = composeRule.onNodeWithTag("floater_resize_grip_lcars_rtl_grip")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue("$stateLabel: grip ($gripBounds) must sit inside body left ($bodyBounds)", gripBounds.left >= bodyBounds.left - 0.5.dp)
            assertTrue("$stateLabel: grip ($gripBounds) must sit inside body right ($bodyBounds)", gripBounds.right <= bodyBounds.right + 0.5.dp)
            assertTrue("$stateLabel: grip ($gripBounds) must sit inside body top ($bodyBounds)", gripBounds.top >= bodyBounds.top - 0.5.dp)
            assertTrue("$stateLabel: grip ($gripBounds) must sit inside body bottom ($bodyBounds)", gripBounds.bottom <= bodyBounds.bottom + 0.5.dp)
            assertTrue("$stateLabel: grip ($gripBounds) must be disjoint from elbow bar ($barBounds)", gripBounds.right <= barBounds.left + 0.5.dp)
        }

        assertGripSeparatedFromElbowRail("active")

        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        assertGripSeparatedFromElbowRail("inactive")

        composeRule.runOnIdle {
            isFocused = true
            floaterRect = LpRect(40, 40, 260, 56)
        }
        composeRule.waitForIdle()
        assertGripSeparatedFromElbowRail("short")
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
        val radarBadge = composeRule.onNodeWithTag("floater_elbow_badge_radar")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertEquals("LCARS", radarBadge.config.getOrNull(LcarsDecorativeLabelKey))
        assertTrue(radarBadge.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())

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
        assertFalse("FRUTIGER_AERO floater must not show elbow bar", activeGlass.showElbowBar)
        assertFalse("FRUTIGER_AERO floater must not show elbow badge", activeGlass.elbowBadge.visible)
        assertTrue("Active glass titlebar must be translucent", activeGlass.titleBarBackground.alpha < 1f)
        assertEquals(RoundedCornerShape(LayoutPacks.FRUTIGER_AERO.cornerLarge), activeGlass.shape)
        val _ = composeRule.onNodeWithTag("desktop_floater_aero_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_aero_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_elbow_badge_aero_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_aero_chat").assertDoesNotExist()

        // Inactive glass state remains translucent with distinct fill
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveGlass = requireNotNull(capturedChrome)
        assertFalse("Inactive FRUTIGER_AERO floater must not show elbow bar", inactiveGlass.showElbowBar)
        assertFalse("Inactive FRUTIGER_AERO floater must not show elbow badge", inactiveGlass.elbowBadge.visible)
        assertTrue("Inactive glass titlebar must be translucent", inactiveGlass.titleBarBackground.alpha < 1f)
        assertTrue(
            "Active and inactive glass titlebar backgrounds should distinguish focus",
            activeGlass.titleBarBackground != inactiveGlass.titleBarBackground,
        )
        composeRule.onNodeWithTag("floater_elbow_badge_aero_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_aero_chat").assertDoesNotExist()

        // Opaque fallback when glass effects are disabled
        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_aero_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_elbow_badge_aero_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_aero_chat").assertDoesNotExist()
    }

    @Test
    fun orbitalHudFloaterRendersFrostedCapsuleCornersAcrossExpandedShadedAndGlassStates() {
        var glassEnabled by mutableStateOf(true)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.ORBITAL,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = isShaded,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "orbital_chat",
                            title = "Orbital Chat",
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
                            Text(text = "Orbital Body", modifier = Modifier.testTag("orbital_body_text"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Expanded + glass enabled: 26dp capsule corners
        val activeExpanded = requireNotNull(capturedChrome)
        assertTrue("ORBITAL_HUD floater must resolve glass chrome", activeExpanded.isGlassChrome)
        assertEquals(RoundedCornerShape(26.dp), activeExpanded.shape)
        val _ = composeRule.onNodeWithTag("desktop_floater_orbital_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_orbital_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_orbital_chat").assertIsDisplayed()

        // Shaded + glass enabled: 14dp capsule corners and collapsed height
        composeRule.runOnIdle { isShaded = true }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertTrue(activeShaded.isGlassChrome)
        assertEquals(RoundedCornerShape(14.dp), activeShaded.shape)
        composeRule.onNodeWithTag("floater_body_orbital_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_orbital_chat")
            .assertHeightIsEqualTo(maxOf(activeShaded.titleBarHeight, 48.dp))

        // Shaded + glass disabled: opaque titlebar fallback clips cleanly inside 14dp capsule
        composeRule.runOnIdle {
            glassEnabled = false
            isFocused = false
        }
        composeRule.waitForIdle()
        val inactiveShadedOpaque = requireNotNull(capturedChrome)
        assertTrue(inactiveShadedOpaque.isGlassChrome)
        assertEquals(RoundedCornerShape(14.dp), inactiveShadedOpaque.shape)
        val _ = composeRule.onNodeWithTag("desktop_floater_orbital_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_orbital_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_body_orbital_chat").assertDoesNotExist()

        // Expanded + glass disabled: opaque fallback with 26dp capsule corners
        composeRule.runOnIdle {
            isShaded = false
            isFocused = true
        }
        composeRule.waitForIdle()
        val activeExpandedOpaque = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(26.dp), activeExpandedOpaque.shape)
        val _ = composeRule.onNodeWithTag("desktop_floater_orbital_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_orbital_chat").assertIsDisplayed()

        // Interactive caption buttons remain wired
        val _ = composeRule.onNodeWithTag("floater_shade_orbital_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_orbital_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_orbital_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun orbitalHudPreservesFrostedCapsuleChromeAndDesktopControlsOnLcarsTngAndDecoPalettes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var paletteKey by mutableStateOf("lcars_tng")
        var glassEnabled by mutableStateOf(true)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = Palettes.byKey(paletteKey),
                    layout = LayoutPacks.ORBITAL,
                ) {
                    val look = LocalLinkpointLook.current
                    val layout = LocalLinkpointLayout.current
                    capturedLook = look
                    capturedChrome = look.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = isShaded,
                    )
                    val chromeState = ShellChromeState(
                        title = "Orbital Test",
                        subtitle = "128, 128, 25",
                        balance = "L$ 2,500",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = layout,
                        look = look,
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            clockText = "14:25",
                            floaters = defaultDesktopFloaters(),
                        ),
                        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                    )
                    Column(modifier = Modifier.fillMaxSize()) {
                        DesktopMenuBar(state = chromeState)
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            FloaterWindowFrame(
                                panelId = "orbital_hijack_guard",
                                title = "Orbital Chat",
                                rect = LpRect(40, 40, 380, 300),
                                viewport = LpViewport(1280, 800),
                                stackIndex = 1,
                                isFocused = isFocused,
                                shaded = isShaded,
                                canMinimise = true,
                                canClose = true,
                                onFocus = {},
                                onRectChange = {},
                                onToggleShade = {},
                                onMinimise = {},
                                onClose = {},
                            ) {
                                Text(
                                    text = "Orbital Body",
                                    modifier = Modifier.testTag("orbital_hijack_body_text"),
                                )
                            }
                            DesktopCameraHud(
                                camMode = CameraMode.ORBIT,
                                onAction = {},
                                onClose = {},
                            )
                        }
                        DesktopTaskbar(state = chromeState)
                    }
                }
            }
        }

        for (targetPalette in listOf("lcars_tng", "deco")) {
            composeRule.runOnIdle {
                paletteKey = targetPalette
                glassEnabled = true
                isFocused = true
                isShaded = false
            }
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertEquals(
                "ORBITAL + $targetPalette must keep ORBITAL desktopAdaptation",
                LayoutPacks.ORBITAL.desktopAdaptation,
                look.desktopAdaptation,
            )
            assertEquals(DesktopHeaderStyle.GLASS, look.desktopAdaptation.windowChrome.headerStyle)

            // Desktop menu bar, taskbar, and camera HUD resolve Orbital's capsule/pill shapes
            val menuChrome = LookResolver.resolveDesktopMenuBarChrome(look.desktopAdaptation)
            assertEquals(RoundedCornerShape(999.dp), menuChrome.controlShape)
            assertEquals(RoundedCornerShape(20.dp), menuChrome.dropdownShape)
            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(look.desktopAdaptation)
            assertEquals(RoundedCornerShape(999.dp), taskbarChrome.buttonShape)
            assertEquals(RoundedCornerShape(999.dp), taskbarChrome.quickChatShape)
            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.ORBITAL),
                flatOverlayChrome = look.flatOverlayChrome,
                isChamfer = look.look.card == CardStyle.CHAMFER,
            )
            assertEquals(RoundedCornerShape(20.dp), hudChrome.panelShape)
            assertEquals(RoundedCornerShape(999.dp), hudChrome.buttonShape)

            // Expanded + glass enabled: 26dp capsule corners, no LCARS elbow bar/badge, no Art Deco override
            val expandedGlass = requireNotNull(capturedChrome)
            assertTrue("ORBITAL + $targetPalette must preserve glass chrome", expandedGlass.isGlassChrome)
            assertFalse("ORBITAL + $targetPalette must not enable sweep desk", expandedGlass.isSweepDesk)
            assertFalse("ORBITAL + $targetPalette must not enable geometric stepped", expandedGlass.isGeometricStepped)
            assertFalse("ORBITAL + $targetPalette must not show elbow bar", expandedGlass.showElbowBar)
            assertEquals(RoundedCornerShape(26.dp), expandedGlass.shape)
            val _ = composeRule.onNodeWithTag("desktop_floater_orbital_hijack_guard").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_titlebar_orbital_hijack_guard").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_body_orbital_hijack_guard").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_elbow_bar_orbital_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_badge_orbital_hijack_guard").assertDoesNotExist()

            // Shaded + glass enabled: 14dp capsule corners
            composeRule.runOnIdle { isShaded = true }
            composeRule.waitForIdle()
            val shadedGlass = requireNotNull(capturedChrome)
            assertTrue(shadedGlass.isGlassChrome)
            assertFalse(shadedGlass.isSweepDesk)
            assertFalse(shadedGlass.isGeometricStepped)
            assertFalse(shadedGlass.showElbowBar)
            assertEquals(RoundedCornerShape(14.dp), shadedGlass.shape)
            composeRule.onNodeWithTag("floater_body_orbital_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_bar_orbital_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_badge_orbital_hijack_guard").assertDoesNotExist()

            // Shaded + glass disabled: opaque fallback retains 14dp capsule corners
            composeRule.runOnIdle {
                glassEnabled = false
                isFocused = false
            }
            composeRule.waitForIdle()
            val shadedOpaque = requireNotNull(capturedChrome)
            assertTrue(shadedOpaque.isGlassChrome)
            assertEquals(RoundedCornerShape(14.dp), shadedOpaque.shape)
            val _ = composeRule.onNodeWithTag("desktop_floater_orbital_hijack_guard").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_elbow_bar_orbital_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_badge_orbital_hijack_guard").assertDoesNotExist()

            // Expanded + glass disabled: opaque fallback retains 26dp capsule corners
            composeRule.runOnIdle {
                isShaded = false
                isFocused = true
            }
            composeRule.waitForIdle()
            val expandedOpaque = requireNotNull(capturedChrome)
            assertTrue(expandedOpaque.isGlassChrome)
            assertEquals(RoundedCornerShape(26.dp), expandedOpaque.shape)
            val _ = composeRule.onNodeWithTag("desktop_floater_orbital_hijack_guard").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_body_orbital_hijack_guard").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_elbow_bar_orbital_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_badge_orbital_hijack_guard").assertDoesNotExist()
        }
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun polishedFloaterAndDesktopChromePreserveSoftGlassAgainstContrastingPalettes() {
        var paletteKey by mutableStateOf("lcars_tng")
        var glassEnabled by mutableStateOf(true)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            val palette = Palettes.byKey(paletteKey)
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = palette,
                    layout = LayoutPacks.POLISHED,
                ) {
                    val look = LocalLinkpointLook.current
                    val layout = LocalLinkpointLayout.current
                    capturedLook = look
                    capturedChrome = look.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = isShaded,
                    )
                    val chromeState = ShellChromeState(
                        title = "Polished Test",
                        subtitle = "128, 128, 25",
                        balance = "L$ 2,500",
                        isWide = true,
                        isCompactHeight = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = layout,
                        look = look,
                        desktopChrome = DesktopChromeState(
                            enabled = true,
                            clockText = "14:25",
                            floaters = defaultDesktopFloaters(),
                        ),
                        splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
                    )
                    Column(modifier = Modifier.fillMaxSize()) {
                        DesktopMenuBar(state = chromeState)
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                            FloaterWindowFrame(
                                panelId = "polished_hijack_guard",
                                title = "Polished Chat",
                                rect = LpRect(40, 40, 380, 300),
                                viewport = LpViewport(1280, 800),
                                stackIndex = 1,
                                isFocused = isFocused,
                                shaded = isShaded,
                                canMinimise = true,
                                canClose = true,
                                onFocus = {},
                                onRectChange = {},
                                onToggleShade = {},
                                onMinimise = {},
                                onClose = {},
                            ) {
                                Text(
                                    text = "Polished Body",
                                    modifier = Modifier.testTag("polished_hijack_body_text"),
                                )
                            }
                            DesktopCameraHud(
                                camMode = CameraMode.ORBIT,
                                onAction = {},
                                onClose = {},
                            )
                        }
                        DesktopTaskbar(state = chromeState)
                    }
                }
            }
        }

        for (targetPalette in listOf("lcars_tng", "deco", "ink", "metro")) {
            composeRule.runOnIdle {
                paletteKey = targetPalette
                glassEnabled = true
                isFocused = true
                isShaded = false
            }
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertEquals(
                "POLISHED + $targetPalette must keep POLISHED desktopAdaptation",
                LayoutPacks.POLISHED.desktopAdaptation,
                look.desktopAdaptation,
            )
            assertEquals(DesktopHeaderStyle.GLASS, look.desktopAdaptation.windowChrome.headerStyle)

            val menuChrome = LookResolver.resolveDesktopMenuBarChrome(look.desktopAdaptation)
            assertEquals(DesktopTextTransform.NONE, menuChrome.textTransform)
            assertEquals(RoundedCornerShape(10.dp), menuChrome.controlShape)
            assertEquals(RoundedCornerShape(16.dp), menuChrome.dropdownShape)
            assertTrue(menuChrome.dropdownShadow.enabled && menuChrome.dropdownShadow.blurRadius > 0.dp)

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(look.desktopAdaptation)
            assertEquals(RoundedCornerShape(12.dp), taskbarChrome.buttonShape)
            assertEquals(RoundedCornerShape(12.dp), taskbarChrome.quickChatShape)

            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.POLISHED),
                flatOverlayChrome = look.flatOverlayChrome,
                isChamfer = look.look.card == CardStyle.CHAMFER,
            )
            assertEquals(RoundedCornerShape(16.dp), hudChrome.panelShape)
            assertEquals(RoundedCornerShape(10.dp), hudChrome.buttonShape)

            // Expanded + glass enabled: 16dp soft-glass corners, no LCARS elbow bar/badge, no Art Deco override
            val expandedGlass = requireNotNull(capturedChrome)
            assertTrue("POLISHED + $targetPalette must preserve glass chrome", expandedGlass.isGlassChrome)
            assertFalse("POLISHED + $targetPalette must not enable sweep desk", expandedGlass.isSweepDesk)
            assertFalse("POLISHED + $targetPalette must not enable geometric stepped", expandedGlass.isGeometricStepped)
            assertFalse("POLISHED + $targetPalette must not show elbow bar", expandedGlass.showElbowBar)
            assertEquals(RoundedCornerShape(16.dp), expandedGlass.shape)
            val _ = composeRule.onNodeWithTag("desktop_floater_polished_hijack_guard").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_titlebar_polished_hijack_guard").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_body_polished_hijack_guard").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_elbow_bar_polished_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_badge_polished_hijack_guard").assertDoesNotExist()

            // Shaded + glass enabled: 12.8dp corners (16.dp * 0.8f)
            composeRule.runOnIdle { isShaded = true }
            composeRule.waitForIdle()
            val shadedGlass = requireNotNull(capturedChrome)
            assertTrue(shadedGlass.isGlassChrome)
            assertFalse(shadedGlass.isSweepDesk)
            assertFalse(shadedGlass.isGeometricStepped)
            assertFalse(shadedGlass.showElbowBar)
            assertEquals(RoundedCornerShape(12.8.dp), shadedGlass.shape)
            composeRule.onNodeWithTag("floater_body_polished_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_bar_polished_hijack_guard").assertDoesNotExist()
            composeRule.onNodeWithTag("floater_elbow_badge_polished_hijack_guard").assertDoesNotExist()
        }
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
    fun brutalistFloaterEnforcesSharpZeroRadiusZeroShadowAcrossAllPaletteCornerStyles() {
        val palettesByStyle = listOf(
            DesktopCornerStyle.SHARP,
            DesktopCornerStyle.ROUNDED,
            DesktopCornerStyle.PILL,
            DesktopCornerStyle.QUIET,
        ).map { style ->
            style to Palettes.ALL.first { it.desktopAdaptation?.windowChrome?.cornerStyle == style }
        }

        var activePalette by mutableStateOf(palettesByStyle.first().second)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.BRUTALIST,
            ) {
                val look = LocalLinkpointLook.current
                capturedLook = look
                capturedChrome = look.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "brutalist_cross_palette",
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
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Inventory body", modifier = Modifier.testTag("brutalist_cp_body"))
                    }
                }
            }
        }

        for ((style, palette) in palettesByStyle) {
            for (focused in listOf(true, false)) {
                for (shaded in listOf(false, true)) {
                    composeRule.runOnIdle {
                        activePalette = palette
                        isFocused = focused
                        isShaded = shaded
                    }
                    composeRule.waitForIdle()

                    val tag = "Brutalist/${palette.key} ($style) focused=$focused shaded=$shaded"
                    val look = requireNotNull(capturedLook)
                    val chrome = requireNotNull(capturedChrome)

                    assertEquals("$tag desktopAdaptation cornerStyle", DesktopCornerStyle.SHARP, look.desktopAdaptation.windowChrome.cornerStyle)
                    assertEquals("$tag desktopAdaptation headerStyle", DesktopHeaderStyle.FLAT, look.desktopAdaptation.windowChrome.headerStyle)
                    assertEquals("$tag desktopAdaptation panelRadius", 0.dp, look.desktopAdaptation.windowChrome.panelRadius)
                    assertEquals("$tag desktopAdaptation controlRadius", 0.dp, look.desktopAdaptation.windowChrome.controlRadius)
                    assertFalse("$tag desktopAdaptation window shadow disabled", look.desktopAdaptation.windowChrome.shadow.enabled)

                    assertEquals("$tag floater cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                    assertEquals("$tag floater headerStyle", DesktopHeaderStyle.FLAT, chrome.headerStyle)
                    assertEquals("$tag floater shape", RectangleShape, chrome.shape)
                    assertEquals("$tag floater actionButtonShape", RectangleShape, chrome.actionButtonShape)
                    assertEquals("$tag floater panelRadius", 0.dp, chrome.panelRadius)
                    assertEquals("$tag floater controlRadius", 0.dp, chrome.controlRadius)
                    assertEquals("$tag floater borderWidth", 1.dp, chrome.borderWidth)
                    assertEquals("$tag floater titleLetterSpacingEm", 0.0f, chrome.titleLetterSpacingEm, 0.0001f)
                    assertEquals("$tag floater zero elevation", 0.dp, chrome.elevation)
                    assertFalse("$tag floater shadow disabled", chrome.shadow.enabled)
                    assertFalse("$tag floater elbowBadge hidden", chrome.elbowBadge.visible)

                    val _ = composeRule.onNodeWithTag("desktop_floater_brutalist_cross_palette").assertIsDisplayed()
                    if (shaded) {
                        composeRule.onNodeWithTag("floater_body_brutalist_cross_palette").assertDoesNotExist()
                    } else {
                        val _ = composeRule.onNodeWithTag("floater_body_brutalist_cross_palette").assertIsDisplayed()
                    }
                    for (btnTag in listOf(
                        "floater_shade_brutalist_cross_palette",
                        "floater_minimise_brutalist_cross_palette",
                        "floater_close_brutalist_cross_palette",
                    )) {
                        val _ = composeRule.onNodeWithTag(btnTag)
                            .assertIsDisplayed()
                            .assertWidthIsAtLeast(48.dp)
                    }
                }
            }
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

    private fun collectModifierStrings(root: SemanticsNode): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            node.layoutInfo.getModifierInfo().forEach { info ->
                result += info.modifier.javaClass.simpleName to info.modifier.toString()
            }
            stack.addAll(node.children)
        }
        return result
    }

    @Test
    fun macAquaFloaterRendersPorcelainPinstripeAndLeftAlignedTrafficLights() {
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
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(40, 40, 420, 300),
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
                        Text(text = "Chat body", modifier = Modifier.testTag("chat_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeExpanded = requireNotNull(capturedChrome)
        assertTrue(activeExpanded.isMacAquaChrome)
        assertEquals(FloaterActionButtonStyle.TRAFFIC_LIGHT, activeExpanded.actionButtonStyle)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerMedium), activeExpanded.shape)

        val expandedPorcelainMods = collectModifierStrings(
            composeRule.onNodeWithTag("desktop_floater_chat").fetchSemanticsNode(),
        ).filter { it.first == "ThemedMacAquaPorcelainSurfaceElement" }
        assertTrue(
            "Expected MAC_AQUA floater panel to apply macAquaPorcelainSurface, got $expandedPorcelainMods",
            expandedPorcelainMods.isNotEmpty(),
        )
        assertTrue(
            "Expanded MAC_AQUA porcelain surface must match cornerMedium (12.0.dp), got ${expandedPorcelainMods.first().second}",
            expandedPorcelainMods.first().second.contains("cornerRadius=12.0.dp"),
        )
        val titlebarModifiers = collectModifierNames(
            composeRule.onNodeWithTag("floater_titlebar_chat").fetchSemanticsNode(),
        )
        assertTrue(
            "Expected MAC_AQUA floater titlebar to apply macAquaPinstripe, got $titlebarModifiers",
            "ThemedMacAquaPinstripeElement" in titlebarModifiers,
        )
        for (chromeTag in listOf("floater_close_chrome_chat", "floater_minimise_chrome_chat", "floater_shade_chrome_chat")) {
            val dotModifiers = collectModifierNames(
                composeRule.onNodeWithTag(chromeTag, useUnmergedTree = true).fetchSemanticsNode(),
            )
            assertTrue(
                "Expected MAC_AQUA traffic-light button $chromeTag to apply macAquaGel, got $dotModifiers",
                "ThemedMacAquaGelElement" in dotModifiers,
            )
        }

        val trafficLightsBounds = composeRule.onNodeWithTag("floater_aqua_traffic_lights_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("floater_title_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val geometryBounds = composeRule.onNodeWithTag("floater_geometry_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Traffic lights (${trafficLightsBounds.right}) must sit to the left of title (${titleBounds.left})",
            trafficLightsBounds.right <= titleBounds.left + 1.dp,
        )
        assertTrue(
            "Title (${titleBounds.right}) must sit to the left of trailing geometry trigger (${geometryBounds.left})",
            titleBounds.right <= geometryBounds.left + 1.dp,
        )

        for (tag in listOf("floater_close_chat", "floater_minimise_chat", "floater_shade_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // Open geometry popover from trailing trigger
        val _ = composeRule.onNodeWithTag("floater_geometry_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_geometry_chat").performClick()
        composeRule.waitForIdle()

        // Inactive + Shaded state preserves porcelain shape, traffic lights, and callbacks
        composeRule.runOnIdle {
            isFocused = false
            isShaded = true
        }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertTrue(inactiveShaded.isMacAquaChrome)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerSmall), inactiveShaded.shape)
        val shadedPorcelainMods = collectModifierStrings(
            composeRule.onNodeWithTag("desktop_floater_chat").fetchSemanticsNode(),
        ).filter { it.first == "ThemedMacAquaPorcelainSurfaceElement" }
        assertTrue(
            "Shaded MAC_AQUA floater panel must apply macAquaPorcelainSurface",
            shadedPorcelainMods.isNotEmpty(),
        )
        assertTrue(
            "Shaded MAC_AQUA porcelain surface must match cornerSmall (8.0.dp) outer chrome.shape, got ${shadedPorcelainMods.first().second}",
            shadedPorcelainMods.first().second.contains("cornerRadius=8.0.dp"),
        )
        composeRule.onNodeWithTag("floater_body_chat").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_shade_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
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

        val palette = Palettes.byKey("navy")
        val skeuoWc = LayoutPacks.SKEUOMORPH.desktopAdaptation.windowChrome
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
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
        assertEquals(RoundedCornerShape(skeuoWc.panelRadius), activeExpanded.shape)
        assertEquals(RoundedCornerShape(skeuoWc.controlRadius), activeExpanded.actionButtonShape)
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
        assertEquals(RoundedCornerShape(skeuoWc.panelRadius), inactiveExpanded.shape)
        val _ = composeRule.onNodeWithTag("floater_body_skeuo_chat").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertFalse(activeShaded.isBevelFrame)
        assertEquals(RoundedCornerShape(skeuoWc.panelRadius * 0.8f), activeShaded.shape)
        composeRule.onNodeWithTag("floater_body_skeuo_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_skeuo_chat")
            .assertHeightIsEqualTo(maxOf(activeShaded.titleBarHeight, 48.dp))

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertFalse(inactiveShaded.isBevelFrame)
        assertEquals(RoundedCornerShape(skeuoWc.panelRadius * 0.8f), inactiveShaded.shape)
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
        val expectedWin95TitlebarHeight = maxOf(activeShaded.actionButtonSize, activeShaded.titleBarHeight, 48.dp)
        val _ = composeRule.onNodeWithTag("floater_titlebar_win95_radar")
            .assertHeightIsEqualTo(expectedWin95TitlebarHeight)
        val _ = composeRule.onNodeWithTag("desktop_floater_win95_radar")
            .assertHeightIsEqualTo(expectedWin95TitlebarHeight + 8.dp)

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

        val aquaPalette = Palettes.byKey("aqua_pinstripe")
        composeRule.setContent {
            LinkpointTheme(
                palette = aquaPalette,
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
        val _ = composeRule.onNodeWithTag("floater_aqua_traffic_lights_aqua_chat").assertIsDisplayed()
        val trafficBounds = composeRule.onNodeWithTag("floater_aqua_traffic_lights_aqua_chat").getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("floater_title_aqua_chat").getUnclippedBoundsInRoot()
        assertTrue(
            "Traffic lights must appear left of the floater title (lights.right=${trafficBounds.right}, title.left=${titleBounds.left})",
            trafficBounds.right <= titleBounds.left + 1.dp,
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
        val _ = composeRule.onNodeWithTag("floater_aqua_traffic_lights_aqua_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_aqua_chat").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerSmall), activeShaded.shape)
        val _ = composeRule.onNodeWithTag("floater_aqua_traffic_lights_aqua_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_body_aqua_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_aqua_chat")
            .assertHeightIsEqualTo(maxOf(activeShaded.titleBarHeight, 48.dp))

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertEquals(RoundedCornerShape(LayoutPacks.MAC_AQUA.cornerSmall), inactiveShaded.shape)
        val _ = composeRule.onNodeWithTag("floater_aqua_traffic_lights_aqua_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_body_aqua_chat").assertDoesNotExist()

        // Interactive traffic-light buttons remain accessible and responsive on Mac Aqua floaters
        val _ = composeRule.onNodeWithTag("floater_shade_aqua_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_aqua_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_aqua_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun floaterEscapeCloseAndTitlebarDoubleTapEmitExpectedAudioCues() {
        var canClose by mutableStateOf(true)
        var canMinimise by mutableStateOf(true)
        var shadeCalls = 0
        var minimiseCalls = 0
        var closeCalls = 0
        val sounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "audio_test",
                            title = "Audio Test",
                            rect = LpRect(40, 40, 420, 300),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = false,
                            canMinimise = canMinimise,
                            canClose = canClose,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = { shadeCalls++ },
                            onMinimise = { minimiseCalls++ },
                            onClose = { closeCalls++ },
                        ) {
                            Text(text = "Body", modifier = Modifier.testTag("audio_body_text"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Escape close emits DRAWER_CLOSE when canClose is true.
        val floaterNode = composeRule.onNodeWithTag("desktop_floater_audio_test")
        val _ = floaterNode.requestFocus()
        composeRule.waitForIdle()
        val _ = floaterNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, closeCalls)
        assertEquals(0, minimiseCalls)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)

        // Escape falls back to minimise and emits DRAWER_CLOSE when !canClose && canMinimise.
        sounds.clear()
        composeRule.runOnIdle { canClose = false }
        composeRule.waitForIdle()
        val _ = floaterNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, closeCalls)
        assertEquals(1, minimiseCalls)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)

        // Escape stays silent and performs no action when both canClose and canMinimise are false.
        sounds.clear()
        composeRule.runOnIdle { canMinimise = false }
        composeRule.waitForIdle()
        val _ = floaterNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, closeCalls)
        assertEquals(1, minimiseCalls)
        assertTrue(sounds.isEmpty())

        // Titlebar double-tap emits SELECTION_TICK and toggles shade.
        val _ = composeRule.onNodeWithTag("floater_titlebar_audio_test").performTouchInput {
            doubleClick(position = Offset(24f, centerY))
        }
        composeRule.waitForIdle()
        assertEquals(1, shadeCalls)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun geometryPopoverDismissalEmitsDrawerCloseOnceAcrossDoneAndEscapePaths() {
        val sounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "geo_audio",
                            title = "Geometry Audio",
                            rect = LpRect(40, 40, 420, 300),
                            viewport = LpViewport(1280, 800),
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
                            Text(text = "Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Open geometry popover: plays DRAWER_OPEN without duplicate trigger cue, then Done emits only DRAWER_CLOSE.
        val _ = composeRule.onNodeWithTag("floater_geometry_geo_audio").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_geo_audio").assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), sounds)

        sounds.clear()
        val _ = composeRule.onNodeWithTag("floater_geometry_done_geo_audio").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_geo_audio").assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)

        // Reopen geometry popover (single DRAWER_OPEN) and dismiss via Escape (single DRAWER_CLOSE).
        sounds.clear()
        val _ = composeRule.onNodeWithTag("floater_geometry_geo_audio").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_geo_audio").assertIsDisplayed()
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN), sounds)

        sounds.clear()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_geo_audio").performKeyInput {
            pressKey(Key.Escape)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_geo_audio").assertDoesNotExist()
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun geometryPopoverOneShotDismissGuardPreventsDuplicateDrawerClose() {
        val sounds = mutableListOf<UiInteractionSound>()
        var dismissCalls = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        DesktopWindowGeometryPopover(
                            panelId = "oneshot",
                            windowTitle = "One Shot",
                            rect = LpRect(40, 40, 360, 280),
                            viewport = LpViewport(1280, 800),
                            onFocus = {},
                            onRectChange = {},
                            onReset = {},
                            onDismiss = { dismissCalls++ },
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Trigger Escape followed by Done while popover remains composed: DRAWER_OPEN fired once on open and DRAWER_CLOSE fires once.
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_oneshot").performKeyInput {
            pressKey(Key.Escape)
        }
        val _ = composeRule.onNodeWithTag("floater_geometry_done_oneshot").performClick()
        composeRule.waitForIdle()

        assertEquals(1, dismissCalls)
        assertEquals(listOf(UiInteractionSound.DRAWER_OPEN, UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @Test
    fun geometryPopoverUsesThemedSectionTitleAndHeaderTrackingAcrossTerminalAndStandardPacks() {
        var activeLayout by mutableStateOf(LayoutPacks.TERMINAL)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = activeLayout,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    DesktopWindowGeometryPopover(
                        panelId = "terminal_geo",
                        windowTitle = "Chat",
                        rect = LpRect(40, 40, 360, 280),
                        viewport = LpViewport(1280, 800),
                        onFocus = {},
                        onRectChange = {},
                        onReset = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        fun requireTextLayout(node: SemanticsNode, label: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            val action = node.config[SemanticsActions.GetTextLayoutResult].action
            assertTrue("Expected GetTextLayoutResult action on $label", action?.invoke(layouts) == true)
            assertTrue("Expected TextLayoutResult on $label", layouts.isNotEmpty())
            return layouts.first()
        }

        // Terminal pack: uppercase title with 1.2.sp tracking + Move/Resize ThemedSectionTitle headings.
        val terminalPopoverBounds = composeRule.onNodeWithTag("floater_geometry_popover_terminal_geo")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Terminal geometry popover width must stay within 240..320dp, was ${terminalPopoverBounds.width}",
            terminalPopoverBounds.width in 240.dp..320.dp,
        )
        val terminalTitleInteraction = composeRule.onNodeWithTag("floater_geometry_popover_title_terminal_geo")
            .assertIsDisplayed()
            .assertIsFocused()
            .assertTextEquals("CHAT WINDOW CONTROLS")
        val terminalTitleLayout = requireTextLayout(
            terminalTitleInteraction.fetchSemanticsNode(),
            "floater_geometry_popover_title_terminal_geo",
        )
        assertEquals(
            LayoutPacks.TERMINAL.headerLetterSpacing.sp,
            terminalTitleLayout.layoutInput.style.letterSpacing,
        )
        assertEquals(1, terminalTitleLayout.lineCount)
        assertFalse(
            "Terminal geometry popover title must not be ellipsized",
            terminalTitleLayout.isLineEllipsized(0),
        )
        assertFalse(
            "Terminal geometry popover title must not overflow height",
            terminalTitleLayout.didOverflowHeight,
        )
        val terminalTitleBounds = terminalTitleInteraction.getUnclippedBoundsInRoot()
        assertTrue(
            "Terminal geometry popover title must fit within popover bounds",
            terminalTitleBounds.right <= terminalPopoverBounds.right + 1.dp,
        )

        for (expectedHeading in listOf("MOVE", "RESIZE")) {
            val headingInteraction = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasText(expectedHeading) and
                    hasAnyAncestor(hasTestTag("floater_geometry_popover_terminal_geo")),
            ).assertIsDisplayed()
            val semanticsNode = headingInteraction.fetchSemanticsNode()
            val spokenTexts = semanticsNode.config.getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .map { it.text }
            assertEquals(listOf(expectedHeading), spokenTexts)
            assertFalse(
                "Decorative Terminal prompt must not be spoken in $expectedHeading heading",
                spokenTexts.any { it.contains(">") },
            )
            val headingLayout = requireTextLayout(semanticsNode, expectedHeading)
            assertEquals(
                LayoutPacks.TERMINAL.headerLetterSpacing.sp,
                headingLayout.layoutInput.style.letterSpacing,
            )
            assertEquals(1, headingLayout.lineCount)
            assertFalse(
                "Terminal $expectedHeading heading must not be ellipsized",
                headingLayout.isLineEllipsized(0),
            )
            assertFalse(
                "Terminal $expectedHeading heading must not overflow height",
                headingLayout.didOverflowHeight,
            )
            val headingBounds = headingInteraction.getUnclippedBoundsInRoot()
            assertTrue(
                "Terminal $expectedHeading heading must fit within popover bounds",
                headingBounds.right <= terminalPopoverBounds.right + 1.dp,
            )
        }

        // Non-Terminal pack: preserves pack-specific casing, tracking, heading semantics, and popover bounds.
        composeRule.runOnIdle { activeLayout = LayoutPacks.POLISHED }
        composeRule.waitForIdle()

        val polishedPopoverBounds = composeRule.onNodeWithTag("floater_geometry_popover_terminal_geo")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Polished geometry popover width must stay within 240..320dp, was ${polishedPopoverBounds.width}",
            polishedPopoverBounds.width in 240.dp..320.dp,
        )
        val polishedTitleInteraction = composeRule.onNodeWithTag("floater_geometry_popover_title_terminal_geo")
            .assertIsDisplayed()
            .assertTextEquals("Chat window controls")
        val polishedTitleLayout = requireTextLayout(
            polishedTitleInteraction.fetchSemanticsNode(),
            "floater_geometry_popover_title_terminal_geo",
        )
        assertEquals(
            LayoutPacks.POLISHED.headerLetterSpacing.sp,
            polishedTitleLayout.layoutInput.style.letterSpacing,
        )
        assertEquals(1, polishedTitleLayout.lineCount)
        assertFalse(
            "Polished geometry popover title must not be ellipsized",
            polishedTitleLayout.isLineEllipsized(0),
        )
        assertFalse(
            "Polished geometry popover title must not overflow height",
            polishedTitleLayout.didOverflowHeight,
        )
        val polishedTitleBounds = polishedTitleInteraction.getUnclippedBoundsInRoot()
        assertTrue(
            "Polished geometry popover title must fit within popover bounds",
            polishedTitleBounds.right <= polishedPopoverBounds.right + 1.dp,
        )

        for (expectedHeading in listOf("Move", "Resize")) {
            val headingInteraction = composeRule.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasText(expectedHeading) and
                    hasAnyAncestor(hasTestTag("floater_geometry_popover_terminal_geo")),
            ).assertIsDisplayed()
            val headingLayout = requireTextLayout(headingInteraction.fetchSemanticsNode(), expectedHeading)
            assertEquals(
                LayoutPacks.POLISHED.headerLetterSpacing.sp,
                headingLayout.layoutInput.style.letterSpacing,
            )
            assertEquals(1, headingLayout.lineCount)
            assertFalse(
                "Polished $expectedHeading heading must not be ellipsized",
                headingLayout.isLineEllipsized(0),
            )
            assertFalse(
                "Polished $expectedHeading heading must not overflow height",
                headingLayout.didOverflowHeight,
            )
            val headingBounds = headingInteraction.getUnclippedBoundsInRoot()
            assertTrue(
                "Polished $expectedHeading heading must fit within popover bounds",
                headingBounds.right <= polishedPopoverBounds.right + 1.dp,
            )
        }
    }

    @Test
    fun artDecoFloaterRendersSteppedFrameAndRuleDividerAcrossDecoStandardAndGlassPalettes() {
        val palettesToVerify = listOf(
            Palettes.byKey("deco"),
            Palettes.byKey("ink"),
            Palettes.byKey("aero"),
        )
        var currentPalette by mutableStateOf(palettesToVerify.first())
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = currentPalette,
                layout = LayoutPacks.RULE_RAIL,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "art_deco_chat",
                        title = "Chat",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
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
                        Text(text = "Art Deco Body", modifier = Modifier.testTag("art_deco_body_text"))
                    }
                }
            }
        }

        for (palette in palettesToVerify) {
            composeRule.runOnIdle { currentPalette = palette }
            composeRule.waitForIdle()

            val chrome = requireNotNull(capturedChrome)
            assertTrue("${palette.key} + RULE_RAIL must resolve isGeometricStepped", chrome.isGeometricStepped)
            assertFalse("${palette.key} + RULE_RAIL must not resolve isGlassChrome", chrome.isGlassChrome)
            assertEquals(RectangleShape, chrome.shape)
            assertEquals(RectangleShape, chrome.actionButtonShape)

            val _ = composeRule.onNodeWithTag("floater_art_deco_frame_art_deco_chat").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_art_deco_divider_art_deco_chat").assertIsDisplayed()
            for (tag in listOf("floater_shade_art_deco_chat", "floater_minimise_art_deco_chat", "floater_close_art_deco_chat")) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
            }
        }
    }

    @Test
    fun artDecoFloaterOmitsDuplicateTitlebarStrokesAcrossExpandedShadedAndFocusStates() {
        val decoPalette = Palettes.byKey("deco")
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedRootView: View? = null
        var capturedDensity: Density? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = decoPalette,
                layout = LayoutPacks.RULE_RAIL,
            ) {
                capturedRootView = LocalView.current
                capturedDensity = LocalDensity.current
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "art_deco_states",
                        title = "Chat",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = { isFocused = true },
                        onRectChange = {},
                        onToggleShade = { isShaded = !isShaded },
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Art Deco Body", modifier = Modifier.testTag("art_deco_states_body"))
                    }
                }
            }
        }

        val rootView = requireNotNull(capturedRootView)
        val density = requireNotNull(capturedDensity)
        var focusedExpandedCorners: List<Int>? = null
        var unfocusedExpandedCorners: List<Int>? = null
        for ((focusedState, shadedState) in listOf(
            true to false,
            false to false,
            true to true,
            false to true,
        )) {
            composeRule.runOnIdle {
                isFocused = focusedState
                isShaded = shadedState
            }
            composeRule.waitForIdle()

            val chrome = requireNotNull(capturedChrome)
            assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
            assertTrue(chrome.isGeometricStepped)
            val _ = composeRule.onNodeWithTag("floater_art_deco_frame_art_deco_states").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_titlebar_art_deco_states").assertIsDisplayed()

            val frameSamples = captureArtDecoFramePixelSamples(
                rootView = rootView,
                tag = "floater_art_deco_frame_art_deco_states",
                density = density,
                shaded = shadedState,
            )
            val stateLabel = "focused=$focusedState, shaded=$shadedState"
            frameSamples.cornerPixels.forEachIndexed { index, pixel ->
                assertNotEquals(
                    "Art Deco stepped corner bracket #$index ($stateLabel) must differ from interior surface fill",
                    frameSamples.interiorFill,
                    pixel,
                )
            }
            frameSamples.perimeterPixels.forEachIndexed { index, pixel ->
                assertNotEquals(
                    "Art Deco outer perimeter edge #$index ($stateLabel) must differ from interior surface fill",
                    frameSamples.interiorFill,
                    pixel,
                )
            }
            if (!shadedState) {
                if (focusedState) {
                    focusedExpandedCorners = frameSamples.cornerPixels
                } else {
                    unfocusedExpandedCorners = frameSamples.cornerPixels
                }
            }

            if (shadedState) {
                composeRule.onNodeWithTag("floater_art_deco_divider_art_deco_states").assertDoesNotExist()
                composeRule.onNodeWithTag("floater_body_art_deco_states").assertDoesNotExist()
            } else {
                val _ = composeRule.onNodeWithTag("floater_art_deco_divider_art_deco_states").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("floater_body_art_deco_states").assertIsDisplayed()

                // Expanded titlebar must not paint a duplicate 2dp bottom rule above ArtDecoRuleHeaderDivider.
                val titlebarBitmap = captureNodeBitmap(rootView, "floater_titlebar_art_deco_states")
                try {
                    val midX = titlebarBitmap.width / 2
                    val bottomPx = titlebarBitmap.getPixel(midX, titlebarBitmap.height - 1)
                    assertEquals(
                        "Expanded Art Deco titlebar (focused=$focusedState) must not draw a duplicate bottom stroke",
                        chrome.titleBarBackground.toArgb(),
                        bottomPx,
                    )
                } finally {
                    titlebarBitmap.recycle()
                }
            }
        }
        assertTrue(
            "Focused expanded Art Deco corner brackets must differ from unfocused expanded state",
            requireNotNull(focusedExpandedCorners) != requireNotNull(unfocusedExpandedCorners),
        )
    }

    @Test
    fun pressFloaterRendersEditorialQuietChromeWithoutElbowBadgeAcrossAllFourStates() {
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedLook: ResolvedLook? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_dark"),
                layout = LayoutPacks.PRESS,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = isFocused,
                    isShaded = isShaded,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "press_notes",
                        title = "Notecard",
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
                        Text(text = "Editorial body", modifier = Modifier.testTag("press_notes_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val actionTags = listOf("floater_shade_press_notes", "floater_minimise_press_notes", "floater_close_press_notes")

        fun assertPressEditorialInvariants(chrome: ResolvedFloaterChrome, look: ResolvedLook, shaded: Boolean) {
            assertEquals(DesktopHeaderStyle.EDITORIAL, chrome.headerStyle)
            assertEquals(DesktopCornerStyle.QUIET, chrome.cornerStyle)
            assertFalse(chrome.isSweepDesk)
            assertFalse(chrome.isGlassChrome)
            assertFalse(chrome.showElbowBar)
            assertFalse(chrome.elbowBadge.visible)
            assertEquals(3.dp, chrome.panelRadius)
            assertEquals(2.dp, chrome.controlRadius)
            assertEquals(1.dp, chrome.borderWidth)
            assertEquals(26.dp, chrome.titleBarHeight)
            assertEquals(0f, chrome.titleLetterSpacingEm, 0.0001f)
            assertEquals(RoundedCornerShape(if (shaded) 2.25.dp else 3.dp), chrome.shape)
            assertEquals(RoundedCornerShape(2.dp), chrome.actionButtonShape)
            assertNotNull(chrome.border)
            val opaqueTitleBarBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
            assertEquals(1f, chrome.headerAccentRuleColor.alpha, 0.0001f)
            assertTrue(
                "Primary editorial rule must meet WCAG AA Chrome (>= 3.0:1)",
                ColorContrast.contrastRatio(chrome.headerAccentRuleColor, opaqueTitleBarBg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertEquals(1f, chrome.headerSecondaryRuleColor.alpha, 0.0001f)
            assertTrue(
                "Secondary editorial rule must meet WCAG AA Chrome (>= 3.0:1)",
                ColorContrast.contrastRatio(chrome.headerSecondaryRuleColor, opaqueTitleBarBg) >= ColorContrast.WCAG_AA_CHROME,
            )
            composeRule.onNodeWithTag("floater_elbow_badge_press_notes").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("desktop_floater_press_notes").assertIsDisplayed()
            val titlebarNode = composeRule.onNodeWithTag("floater_titlebar_press_notes").assertIsDisplayed()
            val titleNode = composeRule.onNodeWithTag("floater_title_press_notes").assertIsDisplayed()
            val layoutResults = mutableListOf<TextLayoutResult>()
            val getLayoutAction = titleNode.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            assertTrue("Expected GetTextLayoutResult on floater title", getLayoutAction.action?.invoke(layoutResults) == true)
            val titleLayout = layoutResults.single()
            assertEquals(look.bodyFontFamily, titleLayout.layoutInput.style.fontFamily)
            assertEquals(FontWeight.SemiBold, titleLayout.layoutInput.style.fontWeight)
            assertEquals((-0.25f).sp, titleLayout.layoutInput.style.letterSpacing)
            assertFalse("Press editorial floater title must not clip or overflow", titleLayout.hasVisualOverflow)
            val titleBounds = titleNode.getUnclippedBoundsInRoot()
            val titlebarBounds = titlebarNode.getUnclippedBoundsInRoot()
            assertTrue(
                "Press editorial floater title (${titleBounds.height}) must fit inside titlebar (${titlebarBounds.height})",
                titleBounds.height <= titlebarBounds.height,
            )
            for (tag in actionTags) {
                val _ = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
            }
        }

        val resolvedLook = requireNotNull(capturedLook)
        // State 1: Active + Expanded
        assertPressEditorialInvariants(requireNotNull(capturedChrome), resolvedLook, shaded = false)
        val _ = composeRule.onNodeWithTag("floater_body_press_notes").assertIsDisplayed()

        // State 2: Inactive + Expanded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        assertPressEditorialInvariants(requireNotNull(capturedChrome), resolvedLook, shaded = false)
        val _ = composeRule.onNodeWithTag("floater_body_press_notes").assertIsDisplayed()

        // State 3: Active + Shaded
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertPressEditorialInvariants(activeShaded, resolvedLook, shaded = true)
        composeRule.onNodeWithTag("floater_body_press_notes").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("desktop_floater_press_notes")
            .assertHeightIsEqualTo(maxOf(activeShaded.titleBarHeight, 48.dp))

        // State 4: Inactive + Shaded
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertPressEditorialInvariants(inactiveShaded, resolvedLook, shaded = true)
        composeRule.onNodeWithTag("floater_body_press_notes").assertDoesNotExist()

        // Interactive caption controls remain wired in shaded state
        val _ = composeRule.onNodeWithTag("floater_shade_press_notes").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_press_notes").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_press_notes").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun win95FloaterDrawsHardOffsetBevelShadowBehindSurfaceWithoutAffectingElevatedOrNonePacks() {
        var activeLayout by mutableStateOf(LayoutPacks.WIN95)
        var isFocused by mutableStateOf(true)
        var capturedChrome: ResolvedFloaterChrome? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("win95_classic"),
                    layout = activeLayout,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = false,
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 480.dp, height = 340.dp)
                            .background(Color.White)
                            .testTag("floater_shadow_canvas"),
                    ) {
                        FloaterWindowFrame(
                            panelId = "win95_shadow",
                            title = "Inventory",
                            rect = LpRect(40, 40, 320, 200),
                            viewport = LpViewport(480, 340),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Win95 Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val canvasBounds = composeRule.onNodeWithTag("floater_shadow_canvas").fetchSemanticsNode().boundsInRoot
        val floaterBounds = composeRule.onNodeWithTag("desktop_floater_win95_shadow").fetchSemanticsNode().boundsInRoot
        val floaterRight = (floaterBounds.right - canvasBounds.left).roundToInt()
        val floaterBottom = (floaterBounds.bottom - canvasBounds.top).roundToInt()
        val midY = ((floaterBounds.top + floaterBounds.bottom) / 2f - canvasBounds.top).roundToInt()
        val midX = ((floaterBounds.left + floaterBounds.right) / 2f - canvasBounds.left).roundToInt()

        // Active Win95 floater: 0dp elevation + hard-offset bevel shadow drawn outside floater bounds
        val activeWin95 = requireNotNull(capturedChrome)
        assertEquals(0.dp, activeWin95.elevation)
        assertTrue(activeWin95.shadow.enabled)
        assertEquals(3.dp, activeWin95.shadow.offsetX)
        assertTrue(
            "Active Win95 shadow offsetY must be at least 3.dp (got ${activeWin95.shadow.offsetY})",
            activeWin95.shadow.offsetY >= 3.dp,
        )
        assertEquals(0.dp, activeWin95.shadow.blurRadius)

        val activeOffsetXPx = activeWin95.shadow.offsetX.value.roundToInt()
        val activeOffsetYPx = activeWin95.shadow.offsetY.value.roundToInt()
        val activeBitmap = captureNodeBitmap(rootView, "floater_shadow_canvas")
        val activeRightShadowPx = activeBitmap.getPixel(floaterRight + activeOffsetXPx - 1, midY)
        val activeBottomShadowPx = activeBitmap.getPixel(midX, floaterBottom + activeOffsetYPx - 1)
        val activeOutsidePx = activeBitmap.getPixel(floaterRight + activeOffsetXPx + 2, midY)
        assertTrue(
            "Active Win95 floater must render right hard-offset shadow (got 0x${activeRightShadowPx.toUInt().toString(16)})",
            android.graphics.Color.red(activeRightShadowPx) < 220,
        )
        assertTrue(
            "Active Win95 floater must render bottom hard-offset shadow (got 0x${activeBottomShadowPx.toUInt().toString(16)})",
            android.graphics.Color.red(activeBottomShadowPx) < 220,
        )
        assertEquals(
            "Pixels beyond the active Win95 shadow offset must remain white",
            android.graphics.Color.WHITE,
            activeOutsidePx,
        )

        // Inactive Win95 floater: reduced hard-offset shadow (1dp X, 2dp Y)
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveWin95 = requireNotNull(capturedChrome)
        assertEquals(0.dp, inactiveWin95.elevation)
        assertTrue(inactiveWin95.shadow.enabled)
        assertEquals(1.dp, inactiveWin95.shadow.offsetX)
        assertEquals(2.dp, inactiveWin95.shadow.offsetY)
        assertEquals(0.dp, inactiveWin95.shadow.blurRadius)

        val inactiveBitmap = captureNodeBitmap(rootView, "floater_shadow_canvas")
        val inactiveRightShadowPx = inactiveBitmap.getPixel(floaterRight, midY)
        val inactiveBottomShadowPx = inactiveBitmap.getPixel(midX, floaterBottom + 1)
        val inactiveBeyondOneDpPx = inactiveBitmap.getPixel(floaterRight + 2, midY)
        assertTrue(
            "Inactive Win95 floater must render 1dp right hard-offset shadow (got 0x${inactiveRightShadowPx.toUInt().toString(16)})",
            android.graphics.Color.red(inactiveRightShadowPx) < 220,
        )
        assertTrue(
            "Inactive Win95 floater must render 2dp bottom hard-offset shadow (got 0x${inactiveBottomShadowPx.toUInt().toString(16)})",
            android.graphics.Color.red(inactiveBottomShadowPx) < 220,
        )
        assertEquals(
            "Pixels beyond the 1dp inactive Win95 right shadow offset must remain white",
            android.graphics.Color.WHITE,
            inactiveBeyondOneDpPx,
        )

        // ShadowPolicy.NONE (Brutalist): renders no hard-offset shadow
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.BRUTALIST
            isFocused = true
        }
        composeRule.waitForIdle()
        val brutalistChrome = requireNotNull(capturedChrome)
        assertEquals(0.dp, brutalistChrome.elevation)
        assertFalse(brutalistChrome.shadow.enabled)
        val noneBitmap = captureNodeBitmap(rootView, "floater_shadow_canvas")
        assertEquals(android.graphics.Color.WHITE, noneBitmap.getPixel(floaterRight + 1, midY))
        assertEquals(android.graphics.Color.WHITE, noneBitmap.getPixel(midX, floaterBottom + 1))

        // ShadowPolicy.ELEVATED (Default): retains elevation-driven shadow without 0dp hard-offset path
        composeRule.runOnIdle { activeLayout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        val elevatedChrome = requireNotNull(capturedChrome)
        assertTrue(
            "Elevated Default floater must retain positive elevation (got ${elevatedChrome.elevation})",
            elevatedChrome.elevation > 0.dp,
        )
        assertTrue(elevatedChrome.shadow.blurRadius > 0.dp)
    }

    @Test
    fun skeuomorphFloaterUsesRoundedBevelChromeAndInteractiveCaptionButtons() {
        assertEquals(
            SurfaceTreatment.BEVEL,
            LookResolver.surfaceTreatmentFor(LayoutPacks.SKEUOMORPH),
        )
        assertFalse(
            "SKEUOMORPH must not resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
        )
        assertTrue(
            "WIN95 must remain a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WIN95),
        )
        assertTrue(
            "WINAMP must remain a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WINAMP),
        )

        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedWindowChromePanelRadius = 0.dp
        var capturedWindowChromeControlRadius = 0.dp
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("midcentury"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                val look = LocalLinkpointLook.current
                capturedWindowChromePanelRadius = look.desktopAdaptation.windowChrome.panelRadius
                capturedWindowChromeControlRadius = look.desktopAdaptation.windowChrome.controlRadius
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
                        Text(text = "Skeuomorph Body", modifier = Modifier.testTag("skeuo_body_text"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeExpanded = requireNotNull(capturedChrome)
        assertFalse("SKEUOMORPH floater must not use a 0dp Win95 bevel frame", activeExpanded.isBevelFrame)
        assertFalse("SKEUOMORPH caption buttons must not use sharp 0dp bevels", activeExpanded.actionButtonUseBevel)
        assertEquals(RoundedCornerShape(capturedWindowChromePanelRadius), activeExpanded.shape)
        assertEquals(RoundedCornerShape(capturedWindowChromeControlRadius), activeExpanded.actionButtonShape)
        assertEquals(24.dp, activeExpanded.actionButtonSize)
        assertEquals(FloaterActionButtonStyle.OUTLINED, activeExpanded.actionButtonStyle)
        assertNotNull(activeExpanded.border)
        assertFalse(activeExpanded.elbowBadge.visible)

        val _ = composeRule.onNodeWithTag("desktop_floater_skeuo_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_skeuo_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_skeuo_chat").assertIsDisplayed()
        for (tag in listOf("floater_shade_skeuo_chat", "floater_minimise_skeuo_chat", "floater_close_skeuo_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // Shade + unfocus keeps rounded corners and interactive caption controls
        composeRule.runOnIdle {
            isFocused = false
            isShaded = true
        }
        composeRule.waitForIdle()
        val inactiveShaded = requireNotNull(capturedChrome)
        assertFalse(inactiveShaded.isBevelFrame)
        assertFalse(inactiveShaded.actionButtonUseBevel)
        assertEquals(RoundedCornerShape(capturedWindowChromePanelRadius * 0.8f), inactiveShaded.shape)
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
    fun liquidGlassFloaterRendersFrostedGlassAndOpaqueFallbackWithExpectedRadiiAndTouchTargets() {
        var glassEnabled by mutableStateOf(true)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var shadeClicks = 0
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                LinkpointTheme(
                    palette = Palettes.byKey("liquid_glass"),
                    layout = LayoutPacks.LIQUID_GLASS,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = isShaded,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "lg_chat",
                            title = "Nearby Chat",
                            rect = LpRect(48, 48, 400, 320),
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
                            Text(text = "Liquid Glass body", modifier = Modifier.testTag("lg_chat_body_text"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Active + Expanded with glassEnabled = true
        val activeExpanded = requireNotNull(capturedChrome)
        assertTrue("LIQUID_GLASS floater must resolve isGlassChrome", activeExpanded.isGlassChrome)
        assertFalse("LIQUID_GLASS floater must not show elbow bar", activeExpanded.showElbowBar)
        assertFalse("LIQUID_GLASS floater must not show elbow badge", activeExpanded.elbowBadge.visible)
        assertEquals(DesktopHeaderStyle.GLASS, activeExpanded.headerStyle)
        assertEquals(RoundedCornerShape(22.dp), activeExpanded.shape)
        assertNotNull(activeExpanded.border)
        val _ = composeRule.onNodeWithTag("desktop_floater_lg_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_lg_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_lg_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_elbow_badge_lg_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_lg_chat").assertDoesNotExist()
        for (tag in listOf("floater_shade_lg_chat", "floater_minimise_lg_chat", "floater_close_lg_chat")) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }

        // Active + Shaded with glassEnabled = true -> 14.dp radius
        composeRule.runOnIdle { isShaded = true }
        composeRule.waitForIdle()
        val activeShaded = requireNotNull(capturedChrome)
        assertTrue(activeShaded.isGlassChrome)
        assertFalse(activeShaded.showElbowBar)
        assertFalse(activeShaded.elbowBadge.visible)
        assertEquals(RoundedCornerShape(14.dp), activeShaded.shape)
        composeRule.onNodeWithTag("floater_body_lg_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_badge_lg_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_lg_chat").assertDoesNotExist()

        // Switch to glassEnabled = false (opaque fallback) and unshade + unfocus
        composeRule.runOnIdle {
            glassEnabled = false
            isShaded = false
            isFocused = false
        }
        composeRule.waitForIdle()
        val opaqueInactive = requireNotNull(capturedChrome)
        assertTrue(opaqueInactive.isGlassChrome)
        assertFalse(opaqueInactive.showElbowBar)
        assertFalse(opaqueInactive.elbowBadge.visible)
        assertEquals(RoundedCornerShape(22.dp), opaqueInactive.shape)
        val _ = composeRule.onNodeWithTag("desktop_floater_lg_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_titlebar_lg_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_body_lg_chat").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_elbow_badge_lg_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_elbow_bar_lg_chat").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("floater_shade_lg_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_minimise_lg_chat").performClick()
        val _ = composeRule.onNodeWithTag("floater_close_lg_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, shadeClicks)
        assertEquals(1, minimiseClicks)
        assertEquals(1, closeClicks)
    }

    @Test
    fun resolveFloaterSurfaceBorder_routesFrostedFocusRimsThroughBackdropPolicyAcrossAllFrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.LIQUID_GLASS to "liquid_glass",
            LayoutPacks.POLISHED to "ink",
            LayoutPacks.ORBITAL to "liquid_glass_dark",
            LayoutPacks.PSP_XMB to "ink",
        )

        for ((pack, paletteKey) in frostedPacks) {
            val palette = Palettes.byKey(paletteKey)
            val colorScheme = buildLinkpointColorScheme(palette, pack)
            val look = LookResolver.resolve(
                layout = pack,
                colorScheme = colorScheme,
                extra = buildLinkpointExtraColors(palette, pack),
            )
            assertEquals(
                "${pack.key} must resolve to SurfaceTreatment.FROSTED",
                SurfaceTreatment.FROSTED,
                look.surfaceTreatment,
            )

            for (isShaded in listOf(false, true)) {
                val activeChrome = look.resolveFloaterChrome(isActive = true, isShaded = isShaded)
                val inactiveChrome = look.resolveFloaterChrome(isActive = false, isShaded = isShaded)
                val stateLabel = "${pack.key}(shaded=$isShaded)"

                val activeBorder = requireNotNull(activeChrome.border) {
                    "$stateLabel active floater chrome should define a solid border"
                }
                val inactiveBorder = requireNotNull(inactiveChrome.border) {
                    "$stateLabel inactive floater chrome should define a solid border"
                }
                val activeSolidColor = (activeBorder.brush as? SolidColor)?.value
                val inactiveSolidColor = (inactiveBorder.brush as? SolidColor)?.value
                assertNotNull("$stateLabel active border must use SolidColor", activeSolidColor)
                assertNotNull("$stateLabel inactive border must use SolidColor", inactiveSolidColor)
                assertNotEquals(
                    "$stateLabel active and inactive chrome.border colors must be distinct",
                    activeSolidColor,
                    inactiveSolidColor,
                )

                // resolveFloaterSurfaceBorder preserves chrome.border for both frosted and opaque fallback modes
                // while still returning null for gloss, Stargate tactical, and Art Deco stepped frames.
                for (chrome in listOf(activeChrome, inactiveChrome)) {
                    assertEquals(
                        "$stateLabel frosted chrome must preserve chrome.border for AGSL rim routing",
                        chrome.border,
                        resolveFloaterSurfaceBorder(
                            chrome = chrome,
                            isGlossChrome = false,
                            isFrostedChrome = true,
                        ),
                    )
                    assertEquals(
                        "$stateLabel opaque fallback (isFrostedChrome = false) must retain chrome.border",
                        chrome.border,
                        resolveFloaterSurfaceBorder(
                            chrome = chrome,
                            isGlossChrome = false,
                            isFrostedChrome = false,
                        ),
                    )
                    assertNull(
                        "$stateLabel glossy chrome must still suppress outer BorderStroke",
                        resolveFloaterSurfaceBorder(
                            chrome = chrome,
                            isGlossChrome = true,
                            isFrostedChrome = false,
                        ),
                    )
                    assertNull(
                        "$stateLabel geometric stepped chrome must still suppress outer BorderStroke",
                        resolveFloaterSurfaceBorder(
                            chrome = chrome,
                            isGlossChrome = false,
                            isFrostedChrome = false,
                            isGeometricSteppedChrome = true,
                        ),
                    )
                    assertNull(
                        "$stateLabel Stargate tactical frame must still suppress outer BorderStroke",
                        resolveFloaterSurfaceBorder(
                            chrome = chrome.copy(isStargateTacticalFrame = true),
                            isGlossChrome = false,
                            isFrostedChrome = false,
                        ),
                    )
                }

                // Glass enabled: ThemedSurfaceBackdropPolicy routes active/inactive borders into the single AGSL rim.
                val activeFrostedBorder = resolveFloaterSurfaceBorder(
                    chrome = activeChrome,
                    isGlossChrome = false,
                    isFrostedChrome = true,
                )
                val inactiveFrostedBorder = resolveFloaterSurfaceBorder(
                    chrome = inactiveChrome,
                    isGlossChrome = false,
                    isFrostedChrome = true,
                )
                val activePolicy = resolveThemedSurfaceBackdropPolicy(
                    surfaceTreatment = look.surfaceTreatment,
                    colorScheme = colorScheme,
                    glassEnabled = true,
                    resolvedContainerColor = activeChrome.windowSurface,
                    defaultBorder = look.panelBorder,
                    callerBorder = activeFrostedBorder,
                    useDefaultBorder = false,
                )
                val inactivePolicy = resolveThemedSurfaceBackdropPolicy(
                    surfaceTreatment = look.surfaceTreatment,
                    colorScheme = colorScheme,
                    glassEnabled = true,
                    resolvedContainerColor = inactiveChrome.windowSurface,
                    defaultBorder = look.panelBorder,
                    callerBorder = inactiveFrostedBorder,
                    useDefaultBorder = false,
                )
                assertTrue("$stateLabel active frosted policy must use shader backdrop", activePolicy.useShaderBackdrop)
                assertTrue("$stateLabel inactive frosted policy must use shader backdrop", inactivePolicy.useShaderBackdrop)
                assertNull(
                    "$stateLabel active frosted policy must keep surfaceBorder == null so AGSL rim draws alone",
                    activePolicy.surfaceBorder,
                )
                assertNull(
                    "$stateLabel inactive frosted policy must keep surfaceBorder == null so AGSL rim draws alone",
                    inactivePolicy.surfaceBorder,
                )
                assertEquals(
                    "$stateLabel active frostedRimBorderColor must match active chrome.border color",
                    activeSolidColor,
                    activePolicy.frostedRimBorderColor,
                )
                assertEquals(
                    "$stateLabel inactive frostedRimBorderColor must match inactive chrome.border color",
                    inactiveSolidColor,
                    inactivePolicy.frostedRimBorderColor,
                )
                assertNotEquals(
                    "$stateLabel active and inactive frostedRimBorderColor must be distinct",
                    activePolicy.frostedRimBorderColor,
                    inactivePolicy.frostedRimBorderColor,
                )
                assertEquals(
                    "$stateLabel active frostedRimBorderWidth must match chrome.border width",
                    activeBorder.width,
                    activePolicy.frostedRimBorderWidth,
                )
                assertEquals(
                    "$stateLabel inactive frostedRimBorderWidth must match chrome.border width",
                    inactiveBorder.width,
                    inactivePolicy.frostedRimBorderWidth,
                )

                // LocalGlassEffectsEnabled = false fallback: opaque surface with solid outer chrome.border.
                val glassOffBorder = resolveFloaterSurfaceBorder(
                    chrome = activeChrome,
                    isGlossChrome = false,
                    isFrostedChrome = false,
                )
                val glassOffPolicy = resolveThemedSurfaceBackdropPolicy(
                    surfaceTreatment = look.surfaceTreatment,
                    colorScheme = colorScheme,
                    glassEnabled = false,
                    resolvedContainerColor = activeChrome.windowSurface,
                    defaultBorder = look.panelBorder,
                    callerBorder = glassOffBorder,
                    useDefaultBorder = false,
                )
                assertFalse("$stateLabel glass-off policy must disable shader backdrop", glassOffPolicy.useShaderBackdrop)
                assertEquals(
                    "$stateLabel glass-off policy must render an opaque fallback surface",
                    1f,
                    glassOffPolicy.surfaceColor.alpha,
                    0f,
                )
                assertEquals(
                    "$stateLabel glass-off policy must preserve chrome.border on Surface",
                    activeChrome.border,
                    glassOffPolicy.surfaceBorder,
                )
            }

            // High Contrast mode: downgrades FROSTED -> STANDARD and keeps opaque >= 2.dp border on Surface.
            val hcColorScheme = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcLook = LookResolver.resolve(
                layout = pack,
                colorScheme = hcColorScheme,
                extra = buildLinkpointExtraColors(palette, pack, highContrast = true),
                highContrast = true,
            )
            assertEquals(
                "${pack.key} High Contrast must downgrade FROSTED to STANDARD",
                SurfaceTreatment.STANDARD,
                hcLook.surfaceTreatment,
            )
            val hcActiveChrome = hcLook.resolveFloaterChrome(isActive = true, isShaded = false)
            val hcActiveBorder = requireNotNull(hcActiveChrome.border) {
                "${pack.key} High Contrast active chrome must define a border"
            }
            assertTrue(
                "${pack.key} High Contrast border width must be >= 2.dp (got ${hcActiveBorder.width})",
                hcActiveBorder.width >= 2.dp,
            )
            val hcResolvedBorder = resolveFloaterSurfaceBorder(
                chrome = hcActiveChrome,
                isGlossChrome = false,
                isFrostedChrome = false,
            )
            val hcPolicy = resolveThemedSurfaceBackdropPolicy(
                surfaceTreatment = hcLook.surfaceTreatment,
                colorScheme = hcColorScheme,
                glassEnabled = true,
                resolvedContainerColor = hcActiveChrome.windowSurface,
                defaultBorder = hcLook.panelBorder,
                callerBorder = hcResolvedBorder,
                useDefaultBorder = false,
                highContrast = true,
            )
            assertFalse("${pack.key} High Contrast policy must not use shader backdrop", hcPolicy.useShaderBackdrop)
            assertEquals(
                "${pack.key} High Contrast policy must preserve chrome.border on Surface",
                hcActiveChrome.border,
                hcPolicy.surfaceBorder,
            )
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun lcarsFloaterAt216dpCollapsesSecondaryActionsIntoOverflowMenuAndKeepsTitleReadable() {
        var shaded by mutableStateOf(false)
        var minimiseClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(40, 40, 216, 260),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = shaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { shaded = !shaded },
                        onMinimise = { minimiseClicks++ },
                        onClose = { closeClicks++ },
                    ) {
                        Text(text = "Body", modifier = Modifier.testTag("chat_body_text"))
                    }
                }
            }
        }

        // Elbow badge stays visible and title retains >= 52dp readable width at 216dp
        val _ = composeRule.onNodeWithTag("floater_elbow_badge_chat").assertIsDisplayed()
        val titleBounds = composeRule.onNodeWithTag("floater_title_chat")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected LCARS title width >= 52dp at 216dp floater width, got ${titleBounds.width}",
            titleBounds.width >= 52.dp,
        )

        // Compact overflow button and close button stay inline with >= 48dp touch width
        val _ = composeRule.onNodeWithTag("floater_overflow_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("floater_close_chat")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
        composeRule.onNodeWithTag("floater_geometry_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_shade_chat").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_minimise_chat").assertDoesNotExist()

        // Activating overflow menu exposes geometry, shade, and minimise with >= 48dp touch targets
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_overflow_menu_chat").assertIsDisplayed()
        for (itemTag in listOf(
            "floater_overflow_geometry_chat",
            "floater_overflow_shade_chat",
            "floater_overflow_minimise_chat",
        )) {
            val itemBounds = composeRule.onNodeWithTag(itemTag)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue("$itemTag height must be >= 48dp, got ${itemBounds.height}", itemBounds.height >= 48.dp)
            assertTrue("$itemTag width must be >= 48dp, got ${itemBounds.width}", itemBounds.width >= 48.dp)
        }

        // Geometry action opens DesktopWindowGeometryPopover and closing restores focus to overflow trigger
        val _ = composeRule.onNodeWithTag("floater_overflow_geometry_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_popover_chat").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_geometry_done_chat").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_geometry_popover_chat").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").assertIsFocused()

        // Shade action toggles shaded state and restores focus to overflow trigger
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_overflow_shade_chat").performClick()
        composeRule.waitForIdle()
        assertTrue("Shade action must toggle shaded state", shaded)
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").assertIsFocused()

        // Minimise action triggers callback without restoring focus onto the departing overflow trigger
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_overflow_minimise_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, minimiseClicks)
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").assertIsNotFocused()

        // Inline close button still triggers onClose directly
        val _ = composeRule.onNodeWithTag("floater_close_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, closeClicks)
    }

    @Test
    fun compactFloaterOverflowShadeAndMinimiseEmitMatchingSemanticAudioCues() {
        val sounds = mutableListOf<UiInteractionSound>()
        var shaded by mutableStateOf(false)
        var minimiseClicks = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalUiAudioFeedback provides { sounds += it }) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars"),
                    layout = LayoutPacks.LCARS,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Nearby Chat",
                            rect = LpRect(40, 40, 216, 260),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = shaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = { shaded = !shaded },
                            onMinimise = { minimiseClicks++ },
                            onClose = {},
                        ) {
                            Text(text = "Body", modifier = Modifier.testTag("chat_body_text"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Open overflow menu and click Shade -> SELECTION_TICK
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        sounds.clear()
        val _ = composeRule.onNodeWithTag("floater_overflow_shade_chat").performClick()
        composeRule.waitForIdle()
        assertTrue(shaded)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), sounds)

        // Open overflow menu and click Minimise -> DRAWER_CLOSE
        val _ = composeRule.onNodeWithTag("floater_overflow_chat").performClick()
        composeRule.waitForIdle()
        sounds.clear()
        val _ = composeRule.onNodeWithTag("floater_overflow_minimise_chat").performClick()
        composeRule.waitForIdle()
        assertEquals(1, minimiseClicks)
        assertEquals(listOf(UiInteractionSound.DRAWER_CLOSE), sounds)
    }

    @Test
    fun lcarsFloaterAt360dpRendersAllFourCaptionButtonsInline() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars"),
                layout = LayoutPacks.LCARS,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "radar",
                        title = "Radar",
                        rect = LpRect(40, 40, 360, 260),
                        viewport = LpViewport(1280, 800),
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
                        Text(text = "Body", modifier = Modifier.testTag("radar_body_text"))
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("floater_elbow_badge_radar").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_overflow_radar").assertDoesNotExist()
        for (tag in listOf(
            "floater_geometry_radar",
            "floater_shade_radar",
            "floater_minimise_radar",
            "floater_close_radar",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
        }
    }

    @Test
    fun floaterWindowFrame_zeroesSurfaceShadowElevationAndRendersSingleOffsetSoftShadow() {
        var capturedChrome: ResolvedFloaterChrome? = null
        var hostView: View? = null

        composeRule.setContent {
            hostView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.POLISHED,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = true,
                        isShaded = false,
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 500.dp, height = 400.dp)
                            .background(Color.White)
                            .testTag("floater_shadow_backdrop"),
                    ) {
                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Chat",
                            rect = LpRect(80, 60, 260, 200),
                            viewport = LpViewport(500, 400),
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
                            Text(text = "Body", modifier = Modifier.testTag("chat_body_text"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chrome = requireNotNull(capturedChrome)
        assertTrue(
            "POLISHED active floater must preserve positive chrome.elevation token",
            chrome.elevation > 0.dp,
        )
        assertTrue(
            "POLISHED active floater must have an enabled soft shadow with positive offsetY",
            chrome.shadow.enabled && chrome.shadow.blurRadius > 0.dp && chrome.shadow.offsetY > 0.dp,
        )

        // Verify the floater outer box and its ThemedSurface do not stack non-zero surface shadowElevation
        val floaterNode = composeRule.onNodeWithTag("desktop_floater_chat", useUnmergedTree = true).fetchSemanticsNode()
        val floaterAndSurfaceElevations = buildList {
            addAll(extractModifierShadowElevations(floaterNode.layoutInfo.getModifierInfo().map { it.modifier }))
            floaterNode.children.forEach { child ->
                addAll(extractModifierShadowElevations(child.layoutInfo.getModifierInfo().map { it.modifier }))
            }
        }
        assertTrue(
            "FloaterWindowFrame must pass shadowElevation = 0.dp to ThemedSurface so desktopShadow is not doubled, got $floaterAndSurfaceElevations",
            floaterAndSurfaceElevations.none { it > 0f },
        )

        // Verify rendered soft shadow is shifted downward below the floater (y=260..272) rather than symmetric above (y=48)
        val bitmap = captureNodeBitmap(requireNotNull(hostView), "floater_shadow_backdrop")
        val belowColor = Color(bitmap.getPixel(210, 266))
        val aboveColor = Color(bitmap.getPixel(210, 54))
        assertTrue(
            "Floater offset soft shadow must darken pixels below bottom edge (y=266, $belowColor) more than above top edge (y=54, $aboveColor)",
            belowColor.red < aboveColor.red - 0.05f,
        )
    }

    @Test
    fun macAquaFloaterRendersDistinctActiveInactivePinstripesAnd48dpTouchTargetsAtDefaultScale() {
        var rootView: View? = null
        var isFocused by mutableStateOf(true)
        var activeChrome: ResolvedFloaterChrome? = null
        var inactiveChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("aqua_pinstripe"),
                    layout = LayoutPacks.MAC_AQUA,
                ) {
                    val chrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = false,
                    )
                    if (isFocused) {
                        activeChrome = chrome
                    } else {
                        inactiveChrome = chrome
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "aqua_focus",
                            title = "Inventory",
                            rect = LpRect(40, 40, 346, 300),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                            titleBarExtraAction = {
                                FloaterCaptionButton(
                                    chrome = chrome,
                                    icon = LinkpointIcons.Action.Add,
                                    contentDescription = "New Inventory Window",
                                    onClick = {},
                                    modifier = Modifier.testTag("floater_inventory_new_window"),
                                )
                            },
                        ) {
                            Text(text = "Inventory body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 48dp vertical and horizontal touch targets at 1.0x font scale
        for (tag in listOf(
            "floater_close_aqua_focus",
            "floater_minimise_aqua_focus",
            "floater_shade_aqua_focus",
            "floater_inventory_new_window",
            "floater_geometry_aqua_focus",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Visible Inventory title at 346dp retains >= FLOATER_TITLE_MIN_RESERVATION_DP
        val titleBounds = composeRule.onNodeWithTag("floater_title_aqua_focus")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Inventory title width >= ${FLOATER_TITLE_MIN_RESERVATION_DP}dp at 346dp, got ${titleBounds.width}",
            titleBounds.width >= FLOATER_TITLE_MIN_RESERVATION_DP.dp,
        )

        // Extra action fits cleanly within titlebar vertical bounds without clipping
        val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_aqua_focus")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val extraBounds = composeRule.onNodeWithTag("floater_inventory_new_window")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Extra action top (${extraBounds.top}) must not clip above titlebar (${titlebarBounds.top})",
            extraBounds.top >= titlebarBounds.top - 1.dp,
        )
        assertTrue(
            "Extra action bottom (${extraBounds.bottom}) must not clip below titlebar (${titlebarBounds.bottom})",
            extraBounds.bottom <= titlebarBounds.bottom + 1.dp,
        )

        val activeBitmap = captureNodeBitmap(requireNotNull(rootView), "floater_titlebar_aqua_focus")
        val titlebarModifiers = collectModifierNames(
            composeRule.onNodeWithTag("floater_titlebar_aqua_focus").fetchSemanticsNode(),
        )
        assertTrue(
            "Expected ThemedMacAquaPinstripeElement in titlebar modifiers, got $titlebarModifiers",
            "ThemedMacAquaPinstripeElement" in titlebarModifiers,
        )

        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveBitmap = captureNodeBitmap(requireNotNull(rootView), "floater_titlebar_aqua_focus")

        assertTrue(
            "Resolved active and inactive titleBarBackground tokens must differ",
            requireNotNull(activeChrome).titleBarBackground != requireNotNull(inactiveChrome).titleBarBackground,
        )

        // Sample titlebar background pixels (top-right margin away from glyphs/orbs) to confirm distinct pinstripe shading
        var differingPixels = 0
        val sampleYEnd = minOf(activeBitmap.height, inactiveBitmap.height)
        val sampleXStart = (minOf(activeBitmap.width, inactiveBitmap.width) * 0.45f).toInt()
        val sampleXEnd = (minOf(activeBitmap.width, inactiveBitmap.width) * 0.65f).toInt()
        for (y in 0 until sampleYEnd) {
            for (x in sampleXStart until sampleXEnd) {
                if (activeBitmap.getPixel(x, y) != inactiveBitmap.getPixel(x, y)) {
                    differingPixels++
                }
            }
        }
        assertTrue(
            "Expected active and inactive Mac Aqua pinstripe titlebars to render distinct pixels, found $differingPixels differing pixels",
            differingPixels > 0,
        )
    }

    @Test
    fun macAquaNarrowFloaterCollapsesCaptionActionsAndPreservesTitleWidth() {
        var capturedChrome: ResolvedFloaterChrome? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                val chrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                capturedChrome = chrome
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "narrow_aqua",
                        title = "Inventory",
                        rect = LpRect(40, 40, 236, 280),
                        viewport = LpViewport(1280, 800),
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
                        titleBarExtraAction = {
                            FloaterCaptionButton(
                                chrome = chrome,
                                icon = LinkpointIcons.Action.Add,
                                contentDescription = "New Inventory Window",
                                onClick = {},
                                modifier = Modifier.testTag("floater_inventory_new_window"),
                            )
                        },
                    ) {
                        Text(text = "Body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chrome = requireNotNull(capturedChrome)
        assertTrue(
            "Expected narrow Mac Aqua floater with extra action to collapse caption actions",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 236.dp,
                chrome = chrome,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = true,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 48.dp,
            ),
        )
        assertFalse(
            "Expected 260dp Mac Aqua floater with compact 48dp extra action to keep inline controls with compact orb cluster",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 260.dp,
                chrome = chrome,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = true,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 48.dp,
            ),
        )
        assertFalse(
            "Expected 346dp Mac Aqua Inventory floater with compact 48dp extra action to keep inline controls",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 346.dp,
                chrome = chrome,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = true,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 48.dp,
            ),
        )
        assertFalse(
            "Expected 240dp Mac Aqua floater with canClose=false and canMinimise=false to stay inline",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 240.dp,
                chrome = chrome,
                minTouchTarget = 48.dp,
                elbowBadgeHorizontalPadding = 0.dp,
                useTrafficLightControls = true,
                canMinimise = false,
                canClose = false,
                extraActionWidth = 0.dp,
            ),
        )

        // Collapsed Mac Aqua floater keeps Close traffic light on the left, overflow on the right, and readable title
        val _ = composeRule.onNodeWithTag("floater_close_narrow_aqua")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("floater_overflow_narrow_aqua")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("floater_minimise_narrow_aqua").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_shade_narrow_aqua").assertDoesNotExist()
        composeRule.onNodeWithTag("floater_geometry_narrow_aqua").assertDoesNotExist()

        val titleBounds = composeRule.onNodeWithTag("floater_title_narrow_aqua")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected collapsed Mac Aqua title width >= ${FLOATER_TITLE_MIN_RESERVATION_DP}dp, got ${titleBounds.width}",
            titleBounds.width >= FLOATER_TITLE_MIN_RESERVATION_DP.dp,
        )
    }

    @Test
    fun shouldCollapseFloaterCaptionActions_countsExtraActionWidthOnCanonical346dpInventoryFloater() {
        val palette = Palettes.ALL.first()
        val polishedLayout = LayoutPacks.byKey("polished")
        val polishedLook = LookResolver.resolve(
            layout = polishedLayout,
            colorScheme = buildLinkpointColorScheme(palette, polishedLayout),
            extra = buildLinkpointExtraColors(palette, polishedLayout),
        )
        val polishedChrome = polishedLook.resolveFloaterChrome(isActive = true, isShaded = false)

        // Without extra action, 346dp fits 4 caption buttons (192dp) + 64dp title + padding/gaps.
        assertFalse(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 346.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = polishedLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 0.dp,
            ),
        )

        // With New Window extra action chip (~112dp), 346dp must collapse caption actions to preserve >= 64dp title.
        assertTrue(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 346.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = polishedLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 112.dp,
            ),
        )

        // Wide enough inventory floater (460dp) keeps all caption actions inline even with extra action.
        assertFalse(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 460.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = polishedLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 112.dp,
            ),
        )

        // Mac Aqua compact traffic-light cluster fits inline at 346dp even with 112dp extraAction,
        // and collapses at 300dp with 112dp extraAction to preserve >= 64dp title.
        val aquaLayout = LayoutPacks.MAC_AQUA
        val aquaLook = LookResolver.resolve(
            layout = aquaLayout,
            colorScheme = buildLinkpointColorScheme(palette, aquaLayout),
            extra = buildLinkpointExtraColors(palette, aquaLayout),
        )
        val aquaChrome = aquaLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertFalse(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 346.dp,
                chrome = aquaChrome,
                minTouchTarget = aquaLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = aquaLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = true,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 0.dp,
            ),
        )
        assertFalse(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 346.dp,
                chrome = aquaChrome,
                minTouchTarget = aquaLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = aquaLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = true,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 112.dp,
            ),
        )
        assertTrue(
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 300.dp,
                chrome = aquaChrome,
                minTouchTarget = aquaLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = aquaLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = true,
                canMinimise = true,
                canClose = true,
                extraActionWidth = 112.dp,
            ),
        )
    }

    @Test
    fun canonical346dpInventoryFloaterPreserves64dpTitleAndNewWindowChipInStandardAndMacAquaPacks() {
        var activeLayout by mutableStateOf(LayoutPacks.byKey("polished"))
        var newWindowClicks = 0
        var shaded by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activeLayout,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "inventory",
                        title = "Inventory",
                        rect = LpRect(40, 40, 346, 400),
                        viewport = LpViewport(1280, 800),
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
                        titleBarExtraAction = {
                            ThemedHudChip(
                                label = "New Window",
                                icon = LinkpointIcons.Action.Add,
                                onClick = { newWindowClicks++ },
                                modifier = Modifier.testTag("floater_inventory_new_window"),
                            )
                        },
                    ) {
                        Text(text = "Inventory Body", modifier = Modifier.testTag("inventory_body_text"))
                    }
                }
            }
        }

        for (layoutPack in listOf(LayoutPacks.byKey("polished"), LayoutPacks.MAC_AQUA)) {
            composeRule.runOnIdle { activeLayout = layoutPack }
            composeRule.waitForIdle()

            val titleBounds = composeRule.onNodeWithTag("floater_title_inventory")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "${layoutPack.key}: floater_title_inventory must be >= 64dp wide at 346dp (was ${titleBounds.width})",
                titleBounds.width >= FLOATER_TITLE_MIN_RESERVATION_DP.dp,
            )

            val chipBounds = composeRule.onNodeWithTag("floater_inventory_new_window")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "${layoutPack.key}: floater_inventory_new_window must have >= 48dp touch height (was ${chipBounds.height})",
                chipBounds.height >= 47.5.dp,
            )
            val _ = composeRule.onNodeWithTag("floater_inventory_new_window").performClick()

            val expectedTags = if (layoutPack == LayoutPacks.MAC_AQUA) {
                listOf("floater_close_inventory", "floater_minimise_inventory", "floater_shade_inventory", "floater_geometry_inventory")
            } else {
                listOf("floater_overflow_inventory", "floater_close_inventory")
            }
            for (tag in expectedTags) {
                val btnBounds = composeRule.onNodeWithTag(tag)
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "${layoutPack.key}: $tag width must be >= 48dp (was ${btnBounds.width})",
                    btnBounds.width >= 47.5.dp,
                )
                assertTrue(
                    "${layoutPack.key}: $tag height must be >= 48dp (was ${btnBounds.height})",
                    btnBounds.height >= 47.5.dp,
                )
            }
        }
        composeRule.waitForIdle()
        assertEquals(2, newWindowClicks)
    }

    @Test
    fun macAquaCaptionAndTrafficLightButtonsEnforce48dpTouchBoundsAcrossAllFontScales() {
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = fontScale)) {
                LinkpointTheme(
                    palette = Palettes.byKey("aqua_pinstripe"),
                    layout = LayoutPacks.MAC_AQUA,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "aqua_targets",
                            title = "Friends",
                            rect = LpRect(40, 40, 340, 320),
                            viewport = LpViewport(1280, 800),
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
                            Text(text = "Friends Body")
                        }
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnIdle { fontScale = scale }
            composeRule.waitForIdle()
            for (action in listOf("close", "minimise", "shade", "geometry")) {
                val btnBounds = composeRule.onNodeWithTag("floater_${action}_aqua_targets")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Mac Aqua $action width must be >= 48dp at ${scale}x (was ${btnBounds.width})",
                    btnBounds.width >= 47.5.dp,
                )
                assertTrue(
                    "Mac Aqua $action height must be >= 48dp at ${scale}x (was ${btnBounds.height})",
                    btnBounds.height >= 47.5.dp,
                )
            }
            for (orbAction in listOf("close", "minimise", "shade")) {
                val orbBounds = composeRule.onNodeWithTag("floater_${orbAction}_chrome_aqua_targets", useUnmergedTree = true)
                    .getUnclippedBoundsInRoot()
                assertEquals("Mac Aqua $orbAction orb width must remain 12dp at ${scale}x", 12f, orbBounds.width.value, 1f)
                assertEquals("Mac Aqua $orbAction orb height must remain 12dp at ${scale}x", 12f, orbBounds.height.value, 1f)
            }
        }
    }

    @Test
    fun all20NonLcarsLayoutsOmitElbowChromeWhenPairedWithLcarsAndNullAdaptationPalettes() {
        val nonLcarsLayouts = LayoutPacks.ALL.filter { it.key != LayoutPacks.LCARS.key }
        assertEquals(20, nonLcarsLayouts.size)

        val inkBase = Palettes.byKey("ink")
        val testPalettes = listOf(
            Palettes.byKey("lcars"),
            Palettes.byKey("lcars_blue"),
            Palettes.byKey("lcars_tng"),
            Palettes.byKey("lcars_picard"),
            PaletteDef(
                key = "custom_null_adaptation",
                name = inkBase.name,
                light = inkBase.light,
                note = inkBase.note,
                c = inkBase.c,
                desktopAdaptation = null,
            ),
        )

        var activeLayout by mutableStateOf(nonLcarsLayouts.first())
        var activePalette by mutableStateOf(testPalettes.first())
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = activeLayout,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "matrix_chat",
                        title = "Nearby Chat",
                        rect = LpRect(40, 40, 400, 300),
                        viewport = LpViewport(1280, 800),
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
                        Text(text = "Matrix Body", modifier = Modifier.testTag("matrix_chat_body"))
                    }
                }
            }
        }

        for (layout in nonLcarsLayouts) {
            for (palette in testPalettes) {
                composeRule.runOnIdle {
                    activeLayout = layout
                    activePalette = palette
                }
                composeRule.waitForIdle()

                val chrome = requireNotNull(capturedChrome)
                val tag = "${layout.key} x ${palette.key}"
                assertFalse("$tag must not resolve isSweepDesk", chrome.isSweepDesk)
                assertFalse("$tag must not enable showElbowBar", chrome.showElbowBar)
                assertFalse("$tag must not enable elbowBadge.visible", chrome.elbowBadge.visible)
                val _ = composeRule.onNodeWithTag("desktop_floater_matrix_chat").assertIsDisplayed()
                composeRule.onNodeWithTag("floater_elbow_badge_matrix_chat").assertDoesNotExist()
                composeRule.onNodeWithTag("floater_elbow_bar_matrix_chat").assertDoesNotExist()
            }
        }
    }

    @Test
    fun cyberpunkFloaterIsolatesForeignPaletteChromeAcrossDecoAeroVaporwaveMetroPaperAndBauhaus() {
        val layouts = listOf(
            "LayoutPacks.CYBERPUNK" to LayoutPacks.CYBERPUNK,
            "CanonicalLayoutPacks.CYBERPUNK" to CanonicalLayoutPacks.CYBERPUNK,
        )
        val paletteKeys = listOf("deco", "aero", "vaporwave", "metro", "paper", "bauhaus")

        var activeLayout by mutableStateOf(layouts.first().second)
        var activePalette by mutableStateOf(Palettes.byKey(paletteKeys.first()))
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedBaseTitleStyle: TextStyle? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = activeLayout,
            ) {
                val look = LocalLinkpointLook.current
                capturedLook = look
                capturedChrome = look.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                capturedBaseTitleStyle = MaterialTheme.typography.titleSmall
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "cyber_iso",
                        title = "Inventory",
                        rect = LpRect(40, 40, 400, 300),
                        viewport = LpViewport(1280, 800),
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
                        Text(text = "Inventory Body", modifier = Modifier.testTag("cyber_iso_body"))
                    }
                }
            }
        }

        for ((layoutName, layout) in layouts) {
            for (paletteKey in paletteKeys) {
                val palette = Palettes.byKey(paletteKey)
                composeRule.runOnIdle {
                    activeLayout = layout
                    activePalette = palette
                }
                composeRule.waitForIdle()

                val tag = "$layoutName x $paletteKey"
                val look = requireNotNull(capturedLook)
                val chrome = requireNotNull(capturedChrome)
                val baseTitleStyle = requireNotNull(capturedBaseTitleStyle)

                assertEquals("$tag must keep STANDARD headerStyle", DesktopHeaderStyle.STANDARD, chrome.headerStyle)
                assertEquals("$tag must keep SHARP cornerStyle", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                assertTrue("$tag must enable Cyberpunk corner ticks frame", chrome.isCyberpunkCornerTicksFrame)
                assertFalse("$tag must not enable geometric stepped chrome", chrome.isGeometricStepped)
                assertFalse("$tag must not enable glass chrome", chrome.isGlassChrome)
                assertFalse("$tag must not enable monospace title", chrome.useMonospaceTitle)
                assertEquals("$tag titlebar background must be solid", 1f, chrome.titleBarBackground.alpha, 0f)
                assertNotNull("$tag chrome.border must not be null", chrome.border)
                assertNotNull(
                    "$tag resolveFloaterSurfaceBorder must return non-null border",
                    resolveFloaterSurfaceBorder(
                        chrome = chrome,
                        isGlossChrome = look.surfaceTreatment == SurfaceTreatment.GLOSS,
                        isFrostedChrome = look.surfaceTreatment == SurfaceTreatment.FROSTED,
                        isGeometricSteppedChrome = chrome.isGeometricStepped && !chrome.isCyberpunkCornerTicksFrame,
                    ),
                )

                val _ = composeRule.onNodeWithTag("desktop_floater_cyber_iso").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("floater_cyberpunk_frame_cyber_iso").assertIsDisplayed()
                composeRule.onNodeWithTag("floater_art_deco_frame_cyber_iso").assertDoesNotExist()
                composeRule.onNodeWithTag("floater_art_deco_divider_cyber_iso").assertDoesNotExist()
                composeRule.onNodeWithTag("floater_elbow_badge_cyber_iso").assertDoesNotExist()
                composeRule.onNodeWithTag("floater_elbow_bar_cyber_iso").assertDoesNotExist()

                val expectedTitle = if (look.uppercaseLabels) "Inventory".uppercase() else "Inventory"
                val titleNode = composeRule.onNodeWithTag("floater_title_cyber_iso")
                    .assertIsDisplayed()
                    .assertTextEquals(expectedTitle)

                val resolvedTitleStyle = resolveFloaterTitleTextStyle(
                    chrome = chrome,
                    look = look,
                    baseStyle = baseTitleStyle,
                )
                assertEquals(
                    "$tag title style must keep Cyberpunk fontFamily instead of editorial serif or terminal mono",
                    baseTitleStyle.fontFamily,
                    resolvedTitleStyle.fontFamily,
                )
                assertEquals(
                    "$tag title style must keep Cyberpunk em tracking",
                    chrome.titleLetterSpacingEm.em,
                    resolvedTitleStyle.letterSpacing,
                )
                if (paletteKey == "paper") {
                    assertTrue(
                        "$tag must not use editorial -0.25sp tracking",
                        resolvedTitleStyle.letterSpacing != (-0.25f).sp,
                    )
                    val layoutResults = mutableListOf<TextLayoutResult>()
                    val _ = titleNode.fetchSemanticsNode()
                        .config[SemanticsActions.GetTextLayoutResult]
                        .action
                        ?.invoke(layoutResults)
                    val renderedStyle = requireNotNull(layoutResults.firstOrNull()?.layoutInput?.style)
                    assertEquals(
                        "$tag rendered title fontFamily must match Cyberpunk title typography, not editorial serif",
                        baseTitleStyle.fontFamily,
                        renderedStyle.fontFamily,
                    )
                }
            }
        }
    }

    @Test
    fun terminalBarPalettesOmitRedundantHorizontalDividerWhileStandardHeadersKeepIt() {
        val terminalPaletteKeys = listOf("ink", "pipboy_green", "pipboy_amber", "vaporwave", "vaulttec")
        var currentLayout by mutableStateOf(LayoutPacks.TERMINAL)
        var currentPaletteKey by mutableStateOf(terminalPaletteKeys.first())
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(currentPaletteKey),
                layout = currentLayout,
            ) {
                capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                    isActive = true,
                    isShaded = false,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "terminal_divider_check",
                        title = "Console",
                        rect = LpRect(40, 40, 380, 300),
                        viewport = LpViewport(1280, 800),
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
                        Text(text = "Terminal body", modifier = Modifier.testTag("terminal_divider_body"))
                    }
                }
            }
        }

        for (paletteKey in terminalPaletteKeys) {
            composeRule.runOnIdle {
                currentLayout = LayoutPacks.TERMINAL
                currentPaletteKey = paletteKey
            }
            composeRule.waitForIdle()

            val chrome = requireNotNull(capturedChrome)
            assertEquals(
                "$paletteKey must resolve TERMINAL_BAR headerStyle",
                DesktopHeaderStyle.TERMINAL_BAR,
                chrome.headerStyle,
            )
            val _ = composeRule.onNodeWithTag("floater_titlebar_terminal_divider_check").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("floater_body_terminal_divider_check").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_header_divider_terminal_divider_check").assertDoesNotExist()
        }

        composeRule.runOnIdle {
            currentLayout = LayoutPacks.COMPACT
            currentPaletteKey = "material_design_dark"
        }
        composeRule.waitForIdle()

        val standardChrome = requireNotNull(capturedChrome)
        assertEquals(DesktopHeaderStyle.STANDARD, standardChrome.headerStyle)
        val _ = composeRule.onNodeWithTag("floater_header_divider_terminal_divider_check").assertIsDisplayed()
    }

    @Test
    fun packOwnedDesktopAdaptationsBlockTerminalPromptAndArtDecoBleedAcrossStylizedPalettes() {
        val layoutsToVerify = listOf(
            LayoutPacks.WIN95,
            LayoutPacks.PIP_BOY,
            LayoutPacks.COMPACT,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.PSP_XMB,
            LayoutPacks.SKEUOMORPH,
        )
        val stylizedPalettes = listOf("vaporwave", "deco", "bauhaus", "paper", "aero", "lcars")
        var activeLayout by mutableStateOf(layoutsToVerify.first())
        var activePalette by mutableStateOf(Palettes.byKey(stylizedPalettes.first()))
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = activeLayout,
            ) {
                val look = LocalLinkpointLook.current
                capturedLook = look
                capturedChrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "pack_iso",
                        title = "Radar",
                        rect = LpRect(40, 40, 380, 280),
                        viewport = LpViewport(1280, 800),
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
                        Text(text = "Body", modifier = Modifier.testTag("pack_iso_body"))
                    }
                }
            }
        }

        for (layout in layoutsToVerify) {
            for (paletteKey in stylizedPalettes) {
                composeRule.runOnIdle {
                    activeLayout = layout
                    activePalette = Palettes.byKey(paletteKey)
                }
                composeRule.waitForIdle()
                val look = requireNotNull(capturedLook)
                val chrome = requireNotNull(capturedChrome)
                val tag = "${layout.key} × $paletteKey"
                if (layout == LayoutPacks.WIN95 || layout == LayoutPacks.PIP_BOY) {
                    assertEquals("$tag must keep exact pack-owned DesktopAdaptation", layout.desktopAdaptation, look.desktopAdaptation)
                } else {
                    assertEquals(
                        "$tag must keep pack-owned windowChrome geometry, header, and border",
                        layout.desktopAdaptation.windowChrome.copy(shadow = look.desktopAdaptation.windowChrome.shadow),
                        look.desktopAdaptation.windowChrome,
                    )
                    assertEquals(
                        "$tag must keep pack-owned menuBar geometry and typography",
                        layout.desktopAdaptation.menuBar.copy(dropdownShadow = look.desktopAdaptation.menuBar.dropdownShadow),
                        look.desktopAdaptation.menuBar,
                    )
                    assertEquals("$tag must keep pack-owned taskbar", layout.desktopAdaptation.taskbar, look.desktopAdaptation.taskbar)
                    assertEquals(
                        "$tag must keep pack-owned cameraHud radii",
                        layout.desktopAdaptation.cameraHud.copy(shadow = look.desktopAdaptation.cameraHud.shadow),
                        look.desktopAdaptation.cameraHud,
                    )
                    assertEquals("$tag must keep pack-owned sweep", layout.desktopAdaptation.sweep, look.desktopAdaptation.sweep)
                    assertTrue("$tag elevated window shadow must stay enabled", look.desktopAdaptation.windowChrome.shadow.enabled)
                    assertTrue("$tag elevated window shadow must stay blurred", look.desktopAdaptation.windowChrome.shadow.blurRadius > 0.dp)
                }
                assertFalse("$tag must not enable Art Deco stepped chrome", chrome.isGeometricStepped)
                assertEquals(
                    "$tag isPipBoyBracketsFrame must match LayoutPacks.PIP_BOY",
                    layout == LayoutPacks.PIP_BOY,
                    chrome.isPipBoyBracketsFrame,
                )
                composeRule.onNodeWithTag("floater_art_deco_frame_pack_iso").assertDoesNotExist()
                if (layout == LayoutPacks.PIP_BOY) {
                    val _ = composeRule.onNodeWithTag("floater_pip_boy_frame_pack_iso").assertIsDisplayed()
                } else {
                    composeRule.onNodeWithTag("floater_pip_boy_frame_pack_iso").assertDoesNotExist()
                }
                val baseTitle = if (look.uppercaseLabels) "RADAR" else "Radar"
                val expectedTitle = if (layout.key == LayoutPacks.PIP_BOY.key) "> $baseTitle" else baseTitle
                val _ = composeRule.onNodeWithTag("floater_title_pack_iso")
                    .assertIsDisplayed()
                    .assertTextEquals(expectedTitle)
            }
        }

        // Verify legitimate TERMINAL and RULE_RAIL floaters retain their own chrome
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.TERMINAL
            activePalette = Palettes.byKey("ink")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_title_pack_iso")
            .assertIsDisplayed()
            .assertTextEquals("> RADAR")
        composeRule.onNodeWithTag("floater_pip_boy_frame_pack_iso").assertDoesNotExist()

        composeRule.runOnIdle {
            activeLayout = LayoutPacks.RULE_RAIL
            activePalette = Palettes.byKey("deco")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_pack_iso").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_pip_boy_frame_pack_iso").assertDoesNotExist()

        // Verify M3_EXPRESSIVE merges daylight shadows on light material_design and keeps dark shadows on material_design_dark
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.M3_EXPRESSIVE
            activePalette = Palettes.byKey("material_design")
        }
        composeRule.waitForIdle()
        val lightM3Look = requireNotNull(capturedLook)
        val lightM3Chrome = requireNotNull(capturedChrome)
        assertEquals(24.dp, lightM3Look.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(0.dp, lightM3Look.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(Color(0x33000000), lightM3Look.desktopAdaptation.windowChrome.shadow.color)
        assertEquals(Color(0x2E000000), lightM3Look.desktopAdaptation.menuBar.dropdownShadow.color)
        assertEquals(Color(0x33000000), lightM3Chrome.shadow.color)

        composeRule.runOnIdle {
            activeLayout = LayoutPacks.M3_EXPRESSIVE
            activePalette = Palettes.byKey("material_design_dark")
        }
        composeRule.waitForIdle()
        val darkM3Look = requireNotNull(capturedLook)
        val darkM3Chrome = requireNotNull(capturedChrome)
        assertEquals(24.dp, darkM3Look.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(0.dp, darkM3Look.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(Color(0x80000000), darkM3Look.desktopAdaptation.windowChrome.shadow.color)
        assertEquals(Color(0x66000000), darkM3Look.desktopAdaptation.menuBar.dropdownShadow.color)
        assertEquals(Color(0x80000000), darkM3Chrome.shadow.color)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun orbitalHudExpandedClears26dpCornerArcAt2xFontScaleAndAlignsTopRoundedFocusRing() {
        var capturedExpandedChrome: ResolvedFloaterChrome? = null
        var capturedShadedChrome: ResolvedFloaterChrome? = null
        var shaded by mutableStateOf(false)
        var rootView: View? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.ORBITAL,
                ) {
                    rootView = LocalView.current
                    val look = LocalLinkpointLook.current
                    capturedExpandedChrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                    capturedShadedChrome = look.resolveFloaterChrome(isActive = true, isShaded = true)
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "orbital_corner_clearance",
                            title = "Orbital Navigation",
                            rect = LpRect(40, 40, 380, 300),
                            viewport = LpViewport(1280, 800),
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
                            Text(text = "Orbital Body", modifier = Modifier.testTag("orbital_corner_body"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expandedChrome = requireNotNull(capturedExpandedChrome)
        val shadedChrome = requireNotNull(capturedShadedChrome)
        assertEquals(RoundedCornerShape(26.dp), expandedChrome.shape)
        assertEquals(RoundedCornerShape(14.dp), shadedChrome.shape)
        assertEquals(
            RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
            expandedChrome.titleBarFocusShape,
        )
        assertEquals(RoundedCornerShape(14.dp), shadedChrome.titleBarFocusShape)

        val floaterBounds = composeRule.onNodeWithTag("desktop_floater_orbital_corner_clearance")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_orbital_corner_clearance")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titleBounds = composeRule.onNodeWithTag("floater_title_orbital_corner_clearance")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val closeBounds = composeRule.onNodeWithTag("floater_close_orbital_corner_clearance")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()

        // Titlebar outer contour (where linkpointDpadCapture draws) matches the full floater width before inner padding.
        assertEquals(
            "Titlebar focus contour left edge must align with floater outer edge",
            floaterBounds.left.value,
            titlebarBounds.left.value,
            1.0f,
        )
        assertEquals(
            "Titlebar focus contour right edge must align with floater outer edge",
            floaterBounds.right.value,
            titlebarBounds.right.value,
            1.0f,
        )

        // At 2.0x font scale, titleSmall starts near y=4dp where the 26dp top-left arc chord inset is 12.14dp.
        val titleStartInsetDp = (titleBounds.left - floaterBounds.left).value
        assertTrue(
            "Orbital HUD 2.0x title start inset (${titleStartInsetDp}dp) must clear 26dp corner chord (12.14dp) with >= 14dp padding",
            titleStartInsetDp >= 14.0f,
        )
        val trailingEndInsetDp = (floaterBounds.right - closeBounds.right).value
        assertTrue(
            "Orbital HUD trailing caption button inset (${trailingEndInsetDp}dp) must exceed legacy 5dp padding",
            trailingEndInsetDp >= 10.0f,
        )

        // Focus and capture the titlebar with Enter to verify the top-rounded focus/capture ring renders cleanly.
        val unfocusedBitmap = captureNodeBitmap(requireNotNull(rootView), "floater_titlebar_orbital_corner_clearance")
        val _ = composeRule.onNodeWithTag("floater_titlebar_orbital_corner_clearance")
            .requestFocus()
            .assertIsFocused()
            .performKeyInput { pressKey(Key.Enter) }
        composeRule.waitForIdle()
        val capturedBitmap = captureNodeBitmap(requireNotNull(rootView), "floater_titlebar_orbital_corner_clearance")
        var diffPixels = 0
        val w = minOf(unfocusedBitmap.width, capturedBitmap.width)
        val h = minOf(unfocusedBitmap.height, capturedBitmap.height)
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (unfocusedBitmap.getPixel(x, y) != capturedBitmap.getPixel(x, y)) {
                    diffPixels++
                }
            }
        }
        assertTrue(
            "Expected visible top-rounded D-pad capture ring pixels on Orbital HUD titlebar, got $diffPixels",
            diffPixels > 20,
        )

        // Transition to shaded state and verify 14dp capsule corners and 48dp minimum height remain intact.
        composeRule.runOnIdle { shaded = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("desktop_floater_orbital_corner_clearance")
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("floater_body_orbital_corner_clearance").assertDoesNotExist()
    }

    @Test
    fun resolveFloaterSharpBevelFrameInset_matchesRetroBevelBandForWin95WinampAndZeroOtherwise() {
        val palette = Palettes.byKey("win95_classic")
        val cases = listOf(
            Triple(LayoutPacks.WIN95, true, 4.dp),
            Triple(LayoutPacks.WINAMP, false, 0.dp),
            Triple(LayoutPacks.SKEUOMORPH, false, 0.dp),
            Triple(LayoutPacks.MAC_AQUA, false, 0.dp),
            Triple(LayoutPacks.POLISHED, false, 0.dp),
        )
        for ((layout, expectedSharp, expectedInset) in cases) {
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout),
                extra = buildLinkpointExtraColors(palette, layout),
            )
            val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
            val isSharpBevel = !chrome.isWinampClassicChrome && (LookResolver.isSharpBevel(layout) || chrome.isBevelFrame)
            assertEquals("${layout.key} isSharpBevel mismatch", expectedSharp, isSharpBevel)
            assertEquals(
                "${layout.key} sharp-bevel frame inset mismatch",
                expectedInset,
                resolveFloaterSharpBevelFrameInset(
                    look = look,
                    layout = layout,
                    isSharpBevel = isSharpBevel,
                ),
            )
        }
    }

    @Test
    fun resolveShadedFloaterOuterHeightDp_includesSharpBevelInsetsAcrossAllPackFamilies() {
        val palette = Palettes.byKey("win95_classic")
        val genericSharpBevel = LayoutPacks.POLISHED.copy(
            key = "sharp_bevel_custom",
            cornerSmall = 0.dp,
            cornerMedium = 0.dp,
            look = LayoutPacks.POLISHED.look.copy(card = CardStyle.BEVEL),
        )
        val cases = listOf(
            LayoutPacks.WIN95 to 8.dp,
            LayoutPacks.WINAMP to 0.dp,
            genericSharpBevel to 4.dp,
            LayoutPacks.POLISHED to 0.dp,
            LayoutPacks.SKEUOMORPH to 0.dp,
            LayoutPacks.MAC_AQUA to 0.dp,
        )
        for ((layout, expectedDelta) in cases) {
            val look = LookResolver.resolve(
                layout = layout,
                colorScheme = buildLinkpointColorScheme(palette, layout),
                extra = buildLinkpointExtraColors(palette, layout),
            )
            val chrome = look.resolveFloaterChrome(isActive = true, isShaded = true)
            val expectedBase = maxOf(chrome.titleBarHeight, look.densityTokens.minTouchTarget)
            val actualOuter = resolveShadedFloaterOuterHeightDp(look = look, layout = layout)
            assertEquals(
                "${layout.key} shaded outer height delta mismatch",
                (expectedBase + expectedDelta).value,
                actualOuter.value,
                0.01f,
            )
        }
    }

    @Test
    fun shadedFloaterClampingMatchesRenderedOuterHeightAcrossSharpBevelAndStandardPacks() {
        val viewportHeight = 800
        val packConfigs = listOf(
            LayoutPacks.WIN95 to "win95_classic",
            LayoutPacks.WINAMP to "ink",
            LayoutPacks.POLISHED to "ink",
        )
        var activeLayout by mutableStateOf(packConfigs.first().first)
        var activePaletteKey by mutableStateOf(packConfigs.first().second)
        var capturedOuterHeightDp by mutableStateOf(0.dp)

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = activeLayout,
                ) {
                    val look = LocalLinkpointLook.current
                    val layout = LocalLinkpointLayout.current
                    val outerHeightDp = resolveShadedFloaterOuterHeightDp(look = look, layout = layout)
                    capturedOuterHeightDp = outerHeightDp
                    val clampedRect = LayoutPackStateController.enforceFloaterRect(
                        rect = LpRect(20, viewportHeight, 380, 220),
                        viewport = LpViewport(1280, viewportHeight),
                        shaded = true,
                        headerHeightDp = outerHeightDp.value.roundToInt().coerceAtLeast(1),
                    )
                    Box(modifier = Modifier.size(width = 1280.dp, height = viewportHeight.dp)) {
                        FloaterWindowFrame(
                            panelId = "shaded_bottom_clamp",
                            title = "Inventory",
                            rect = clampedRect,
                            viewport = LpViewport(1280, viewportHeight),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = true,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Body")
                        }
                    }
                }
            }
        }

        for ((layout, paletteKey) in packConfigs) {
            composeRule.runOnIdle {
                activeLayout = layout
                activePaletteKey = paletteKey
            }
            composeRule.waitForIdle()

            val outerBounds = composeRule.onNodeWithTag("desktop_floater_shaded_bottom_clamp")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val renderedHeight = (outerBounds.bottom - outerBounds.top).value
            assertEquals(
                "${layout.key} shaded rendered outer height must match resolveShadedFloaterOuterHeightDp",
                capturedOuterHeightDp.value,
                renderedHeight,
                0.5f,
            )
            assertEquals(
                "${layout.key} bottom-clamped shaded floater must sit flush at viewport bottom",
                viewportHeight.toFloat(),
                outerBounds.bottom.value,
                0.5f,
            )
        }
    }

    @Test
    fun sharpBevelFloatersInsetTitlebarAndBodyWithoutStackedTitlebarBevelAcrossWin95AndWinamp() {
        val packConfigs = listOf(
            Triple(LayoutPacks.WIN95, "win95_classic", 4.dp),
        )
        var activeLayout by mutableStateOf(packConfigs.first().first)
        var activePaletteKey by mutableStateOf(packConfigs.first().second)
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedWin95Gradient: Win95TitlebarGradientColors? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = activeLayout,
                ) {
                    val look = LocalLinkpointLook.current
                    val resolvedChrome = look.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = isShaded,
                    )
                    capturedChrome = resolvedChrome
                    capturedWin95Gradient = if (activeLayout == LayoutPacks.WIN95) {
                        resolveWin95TitlebarGradientColors(
                            colorScheme = MaterialTheme.colorScheme,
                            highContrast = look.highContrast,
                            startColor = resolvedChrome.titleBarBackground,
                            preferredContent = resolvedChrome.titleBarForeground,
                        )
                    } else {
                        null
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "sharp_bevel_inset",
                            title = "Radar",
                            rect = LpRect(20, 20, 380, 220),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = isShaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Body", modifier = Modifier.testTag("sharp_bevel_body_text"))
                        }
                    }
                }
            }
        }

        val densityScale = 2f
        for ((layout, paletteKey, expectedInset) in packConfigs) {
            val insetPx = (expectedInset.value * densityScale).roundToInt()
            for (focusedState in listOf(true, false)) {
                for (shadedState in listOf(false, true)) {
                    composeRule.runOnIdle {
                        activeLayout = layout
                        activePaletteKey = paletteKey
                        isFocused = focusedState
                        isShaded = shadedState
                    }
                    composeRule.waitForIdle()

                    val label = "${layout.key}(focused=$focusedState, shaded=$shadedState)"
                    val chrome = requireNotNull(capturedChrome)
                    val outerBounds = composeRule.onNodeWithTag("desktop_floater_sharp_bevel_inset")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_sharp_bevel_inset")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()

                    assertEquals("$label titlebar left inset", expectedInset.value, (titlebarBounds.left - outerBounds.left).value, 0.25f)
                    assertEquals("$label titlebar top inset", expectedInset.value, (titlebarBounds.top - outerBounds.top).value, 0.25f)
                    assertEquals("$label titlebar right inset", expectedInset.value, (outerBounds.right - titlebarBounds.right).value, 0.25f)

                    for (tag in listOf(
                        "floater_shade_sharp_bevel_inset",
                        "floater_minimise_sharp_bevel_inset",
                        "floater_close_sharp_bevel_inset",
                    )) {
                        val _ = composeRule.onNodeWithTag(tag)
                            .assertIsDisplayed()
                            .assertWidthIsAtLeast(48.dp)
                            .assertHeightIsAtLeast(48.dp)
                    }

                    if (!shadedState) {
                        val bodyBounds = composeRule.onNodeWithTag("floater_body_sharp_bevel_inset")
                            .assertIsDisplayed()
                            .getUnclippedBoundsInRoot()
                        assertEquals("$label body left inset", expectedInset.value, (bodyBounds.left - outerBounds.left).value, 0.25f)
                        assertEquals("$label body right inset", expectedInset.value, (outerBounds.right - bodyBounds.right).value, 0.25f)
                        assertEquals("$label body bottom inset", expectedInset.value, (outerBounds.bottom - bodyBounds.bottom).value, 0.25f)
                    } else {
                        composeRule.onNodeWithTag("floater_body_sharp_bevel_inset").assertDoesNotExist()
                        assertEquals("$label shaded titlebar bottom inset", expectedInset.value, (outerBounds.bottom - titlebarBounds.bottom).value, 0.25f)
                        val expectedTitlebarHeight = maxOf(chrome.titleBarHeight, 48.dp)
                        assertEquals("$label shaded titlebar height", expectedTitlebarHeight.value, titlebarBounds.height.value, 0.25f)
                        assertEquals(
                            "$label shaded outer height",
                            (expectedTitlebarHeight + expectedInset * 2).value,
                            outerBounds.height.value,
                            0.25f,
                        )
                    }

                    val bitmap = captureNodeBitmap(rootView, "desktop_floater_sharp_bevel_inset")
                    val midX = bitmap.width / 2
                    val sampleX = (bitmap.width * 0.35f).roundToInt()
                    val titlebarHeightPx = (titlebarBounds.height.value * densityScale).roundToInt()
                    val titlebarMidY = insetPx + titlebarHeightPx / 2
                    val titlebarWidthPx = (bitmap.width - insetPx * 2).coerceAtLeast(2)
                    val expectedGradient = requireNotNull(capturedWin95Gradient)
                    val sampleFraction = ((sampleX - insetPx).toFloat() / (titlebarWidthPx - 1).toFloat()).coerceIn(0f, 1f)
                    val expectedSampleColor = lerp(expectedGradient.start, expectedGradient.end, sampleFraction)

                    // Outer 3D bevel must remain raised: top edge brighter than bottom edge.
                    val outerTopLum = pixelLuminance(bitmap.getPixel(midX, 1))
                    val outerBottomLum = pixelLuminance(bitmap.getPixel(midX, bitmap.height - 2))
                    assertTrue(
                        "$label outer 3D bevel top edge (lum=$outerTopLum) must be brighter than bottom edge (lum=$outerBottomLum)",
                        outerTopLum > outerBottomLum,
                    )

                    // Titlebar interior edges immediately inside the outer bevel band must paint
                    // the Win95 horizontal gradient without an embossed vertical inner bevel ridge.
                    val titlebarTopEdgePx = bitmap.getPixel(sampleX, insetPx + 1)
                    val titlebarBottomEdgePx = bitmap.getPixel(sampleX, insetPx + titlebarHeightPx - 2)
                    val titlebarLeftEdgePx = bitmap.getPixel(insetPx + 1, titlebarMidY)
                    val titlebarRightEdgePx = bitmap.getPixel(bitmap.width - insetPx - 2, insetPx + 1)
                    assertColorClose(
                        "$label titlebar top and bottom edges at sampleX must match (no embossed inner bevel ridge)",
                        Color(titlebarTopEdgePx),
                        Color(titlebarBottomEdgePx),
                        tolerance = 0.01f,
                    )
                    assertColorClose(
                        "$label titlebar top edge at sampleX must match Win95 horizontal gradient stop",
                        expectedSampleColor,
                        Color(titlebarTopEdgePx),
                    )
                    assertColorClose(
                        "$label titlebar left edge inside outer bevel must match Win95 gradient start",
                        expectedGradient.start,
                        Color(titlebarLeftEdgePx),
                    )
                    assertColorClose(
                        "$label titlebar right edge inside outer bevel must match Win95 gradient end",
                        expectedGradient.end,
                        Color(titlebarRightEdgePx),
                    )
                }
            }
        }

        // Winamp titlebar must remain horizontally flat (no Win95 horizontal gradient).
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.WINAMP
            activePaletteKey = Palettes.ALL.first().key
            isFocused = true
            isShaded = false
        }
        composeRule.waitForIdle()
        val winampBitmap = captureNodeBitmap(rootView, "floater_titlebar_sharp_bevel_inset")
        val winampLeftPx = winampBitmap.getPixel(2, 2)
        val winampRightPx = winampBitmap.getPixel(winampBitmap.width - 3, 2)
        assertEquals(
            "Winamp titlebar must keep horizontally flat fill without Win95 horizontal gradient",
            winampLeftPx,
            winampRightPx,
        )
    }

    @Test
    fun sharpBevelFloatersPreserveOuter3DBevelDuringMoveAndResizeDragsAcrossWin95AndWinamp() {
        val packConfigs = listOf(
            LayoutPacks.WIN95 to "win95_classic",
        )
        var activeLayout by mutableStateOf(packConfigs.first().first)
        var activePaletteKey by mutableStateOf(packConfigs.first().second)
        var floaterRect by mutableStateOf(LpRect(40, 40, 380, 220))
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = activeLayout,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "sharp_bevel_drag",
                            title = "Chat",
                            rect = floaterRect,
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = { updated -> floaterRect = updated },
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Drag Body")
                        }
                    }
                }
            }
        }

        for ((layout, paletteKey) in packConfigs) {
            composeRule.runOnIdle {
                activeLayout = layout
                activePaletteKey = paletteKey
                floaterRect = LpRect(40, 40, 380, 220)
            }
            composeRule.waitForIdle()

            // Move drag: hold pointer down on titlebar and move past touch slop without releasing.
            val _ = composeRule.onNodeWithTag("floater_titlebar_sharp_bevel_drag").performTouchInput {
                down(center)
                moveBy(Offset(64f, 0f))
            }
            composeRule.waitForIdle()

            val moveDragBitmap = captureNodeBitmap(rootView, "desktop_floater_sharp_bevel_drag")
            val moveMidX = moveDragBitmap.width / 2
            val moveMidY = moveDragBitmap.height / 2
            val moveTopPx = moveDragBitmap.getPixel(moveMidX, 1)
            val moveBottomPx = moveDragBitmap.getPixel(moveMidX, moveDragBitmap.height - 2)
            val moveLeftPx = moveDragBitmap.getPixel(1, moveMidY)
            val moveRightPx = moveDragBitmap.getPixel(moveDragBitmap.width - 2, moveMidY)
            assertTrue(
                "${layout.key} move drag must preserve raised 3D top/bottom bevel polarity (top=${pixelLuminance(moveTopPx)}, bottom=${pixelLuminance(moveBottomPx)})",
                pixelLuminance(moveTopPx) > pixelLuminance(moveBottomPx) + 0.05,
            )
            assertTrue(
                "${layout.key} move drag must preserve raised 3D left/right bevel polarity (left=${pixelLuminance(moveLeftPx)}, right=${pixelLuminance(moveRightPx)})",
                pixelLuminance(moveLeftPx) > pixelLuminance(moveRightPx) + 0.05,
            )
            val _ = composeRule.onNodeWithTag("floater_titlebar_sharp_bevel_drag").performTouchInput { up() }
            composeRule.waitForIdle()

            // Resize drag: hold pointer down on right perimeter resize handle and drag without releasing.
            val _ = composeRule.onNodeWithTag("floater_resize_right_sharp_bevel_drag").performTouchInput {
                down(center)
                moveBy(Offset(64f, 0f))
            }
            composeRule.waitForIdle()

            val resizeDragBitmap = captureNodeBitmap(rootView, "desktop_floater_sharp_bevel_drag")
            val resizeMidX = resizeDragBitmap.width / 2
            val resizeMidY = resizeDragBitmap.height / 2
            val resizeTopPx = resizeDragBitmap.getPixel(resizeMidX, 1)
            val resizeBottomPx = resizeDragBitmap.getPixel(resizeMidX, resizeDragBitmap.height - 2)
            val resizeLeftPx = resizeDragBitmap.getPixel(1, resizeMidY)
            val resizeRightPx = resizeDragBitmap.getPixel(resizeDragBitmap.width - 2, resizeMidY)
            assertTrue(
                "${layout.key} resize drag must preserve raised 3D top/bottom bevel polarity (top=${pixelLuminance(resizeTopPx)}, bottom=${pixelLuminance(resizeBottomPx)})",
                pixelLuminance(resizeTopPx) > pixelLuminance(resizeBottomPx) + 0.05,
            )
            assertTrue(
                "${layout.key} resize drag must preserve raised 3D left/right bevel polarity (left=${pixelLuminance(resizeLeftPx)}, right=${pixelLuminance(resizeRightPx)})",
                pixelLuminance(resizeLeftPx) > pixelLuminance(resizeRightPx) + 0.05,
            )
            val _ = composeRule.onNodeWithTag("floater_resize_right_sharp_bevel_drag").performTouchInput { up() }
            composeRule.waitForIdle()
        }
    }

    @Test
    fun beveledFloaterResizeHandlesSuppressFlatInteractiveBordersWhileFlatThemesKeepThem() {
        data class ThemeExpectation(
            val layout: app.linkpoint.viewer.theme.LayoutPack,
            val paletteKey: String,
            val expectFlatBorder: Boolean,
        )

        val cases = listOf(
            ThemeExpectation(LayoutPacks.WIN95, "win95_classic", expectFlatBorder = false),
            ThemeExpectation(LayoutPacks.WINAMP, "ink", expectFlatBorder = false),
            ThemeExpectation(LayoutPacks.SKEUOMORPH, "midcentury", expectFlatBorder = false),
            ThemeExpectation(LayoutPacks.POLISHED, "ink", expectFlatBorder = true),
        )
        var activeLayout by mutableStateOf(cases.first().layout)
        var activePaletteKey by mutableStateOf(cases.first().paletteKey)
        var floaterRect by mutableStateOf(LpRect(40, 40, 380, 220))
        var capturedStateTokens: ThemedControlStateTokens? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = activeLayout,
                ) {
                    capturedStateTokens = rememberThemedControlStateTokens()
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0xFF202428)),
                    ) {
                        FloaterWindowFrame(
                            panelId = "resize_border_guard",
                            title = "Inventory",
                            rect = floaterRect,
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = { updated -> floaterRect = updated },
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Resize Border Body")
                        }
                    }
                }
            }
        }

        fun maxChannelDelta(a: Int, b: Int): Int {
            val dr = kotlin.math.abs(android.graphics.Color.red(a) - android.graphics.Color.red(b))
            val dg = kotlin.math.abs(android.graphics.Color.green(a) - android.graphics.Color.green(b))
            val db = kotlin.math.abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
            return maxOf(dr, dg, db)
        }

        val handleSpecs = listOf(
            "floater_resize_right_resize_border_guard" to Offset(64f, 0f),
            "floater_resize_resize_border_guard" to Offset(48f, 48f),
        )

        for (case in cases) {
            composeRule.runOnIdle {
                activeLayout = case.layout
                activePaletteKey = case.paletteKey
                floaterRect = LpRect(40, 40, 380, 220)
            }
            composeRule.waitForIdle()
            val stateTokens = requireNotNull(capturedStateTokens)

            for ((handleTag, dragDelta) in handleSpecs) {
                val handleNode = composeRule.onNodeWithTag(handleTag, useUnmergedTree = true)
                val idleBitmap = captureNodeBitmap(rootView, handleTag)
                val sampleX = if (handleTag.startsWith("floater_resize_right_")) {
                    idleBitmap.width - 1
                } else {
                    idleBitmap.width / 2
                }
                val sampleY = if (handleTag.startsWith("floater_resize_right_")) {
                    idleBitmap.height / 2
                } else {
                    idleBitmap.height - 1
                }
                val idleEdgePx = idleBitmap.getPixel(sampleX, sampleY)

                // Hover: verify overlay is attached with expected drawBorder flag and rendered edge pixel.
                val _ = handleNode.performMouseInput { enter(center) }
                composeRule.waitForIdle()
                val hoverDrawBorderFlags = collectInteractiveOverlayDrawBorderFlags(handleNode.fetchSemanticsNode())
                assertEquals(
                    "${case.layout.key} $handleTag hover must attach one interactive state overlay",
                    1,
                    hoverDrawBorderFlags.size,
                )
                assertEquals(
                    "${case.layout.key} $handleTag hover drawBorder mismatch",
                    case.expectFlatBorder,
                    hoverDrawBorderFlags.single(),
                )
                val hoveredBitmap = captureNodeBitmap(rootView, handleTag)
                val hoveredEdgePx = hoveredBitmap.getPixel(sampleX, sampleY)
                val expectedOverlayOnlyArgb = stateTokens.hoveredSurfaceOverlayColor
                    .compositeOver(Color(idleEdgePx))
                    .toArgb()
                val hoverDeltaFromOverlayOnly = maxChannelDelta(hoveredEdgePx, expectedOverlayOnlyArgb)
                if (case.expectFlatBorder) {
                    assertTrue(
                        "${case.layout.key} $handleTag hover must stroke flat border over handle edge (delta=$hoverDeltaFromOverlayOnly)",
                        hoverDeltaFromOverlayOnly > 10,
                    )
                } else {
                    assertTrue(
                        "${case.layout.key} $handleTag hover must not stroke flat border over handle edge (delta=$hoverDeltaFromOverlayOnly)",
                        hoverDeltaFromOverlayOnly <= 3,
                    )
                }
                val _ = handleNode.performMouseInput { exit() }
                composeRule.waitForIdle()

                // Active resize drag: verify overlay is attached with expected drawBorder flag.
                val _ = handleNode.performTouchInput {
                    down(center)
                    moveBy(dragDelta)
                }
                composeRule.waitForIdle()
                val dragDrawBorderFlags = collectInteractiveOverlayDrawBorderFlags(handleNode.fetchSemanticsNode())
                assertEquals(
                    "${case.layout.key} $handleTag resize drag must attach one interactive state overlay",
                    1,
                    dragDrawBorderFlags.size,
                )
                assertEquals(
                    "${case.layout.key} $handleTag resize drag drawBorder mismatch",
                    case.expectFlatBorder,
                    dragDrawBorderFlags.single(),
                )
                val _ = handleNode.performTouchInput { up() }
                composeRule.waitForIdle()
            }
        }
    }

    private fun collectInteractiveOverlayDrawBorderFlags(
        hostNode: SemanticsNode,
    ): List<Boolean?> = hostNode.layoutInfo.getModifierInfo().mapNotNull { info ->
        val mod = info.modifier
        if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
        val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" }
            ?: return@mapNotNull null
        onDrawField.isAccessible = true
        val lambda = onDrawField.get(mod) ?: return@mapNotNull null
        var capturedDrawBorder: Boolean? = null
        var hasVisuals = false
        lambda.javaClass.declaredFields.forEach { field ->
            field.isAccessible = true
            val value = field.get(lambda)
            when {
                value is Boolean && (field.name.contains("drawBorder") || field.type == java.lang.Boolean.TYPE) ->
                    capturedDrawBorder = value

                value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
            }
        }
        if (hasVisuals) capturedDrawBorder else null
    }

    @Test
    fun sharpBevelFloaterAccountsForFrameInsetInCaptionCollapseAndPreservesSkeuomorphRoundedBevel() {
        val palette = Palettes.byKey("win95_classic")
        val win95Look = LookResolver.resolve(
            layout = LayoutPacks.WIN95,
            colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.WIN95),
            extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95),
        )
        val win95Chrome = win95Look.resolveFloaterChrome(isActive = true, isShaded = false)
        // Find the exact narrowest integer width that fits inline without the 8dp frame inset,
        // and verify Win95 collapses to overflow because 4dp * 2 = 8dp is subtracted.
        val boundaryWidth = (200..400).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = win95Chrome,
                minTouchTarget = win95Look.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = win95Look.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        assertTrue(
            "Subtracting 8dp sharp-bevel inset from boundary width ${boundaryWidth}dp must collapse caption actions",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = (boundaryWidth - 8).dp,
                chrome = win95Chrome,
                minTouchTarget = win95Look.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = win95Look.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            ),
        )

        var activeLayout by mutableStateOf(LayoutPacks.WIN95)
        var activePaletteKey by mutableStateOf("win95_classic")
        var floaterWidth by mutableStateOf(boundaryWidth)
        var isShaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = activeLayout,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = true,
                        isShaded = isShaded,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "collapse_and_skeuo",
                            title = "Inventory",
                            rect = LpRect(20, 20, floaterWidth, 220),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = isShaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // At boundaryWidth, Win95 collapses to overflow because of the 8dp frame inset.
        val _ = composeRule.onNodeWithTag("floater_overflow_collapse_and_skeuo")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("floater_shade_collapse_and_skeuo").assertDoesNotExist()

        // At boundaryWidth + 8dp, Win95 keeps all inline caption controls visible.
        composeRule.runOnIdle { floaterWidth = boundaryWidth + 8 }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_overflow_collapse_and_skeuo").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("floater_shade_collapse_and_skeuo").assertIsDisplayed()

        // SKEUOMORPH keeps 0dp sharp-bevel inset, flush titlebar bounds, and roundedTactileBevel shading.
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.SKEUOMORPH
            activePaletteKey = "midcentury"
            floaterWidth = 380
            isShaded = false
        }
        composeRule.waitForIdle()
        val skeuoOuterBounds = composeRule.onNodeWithTag("desktop_floater_collapse_and_skeuo")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val skeuoTitlebarBounds = composeRule.onNodeWithTag("floater_titlebar_collapse_and_skeuo")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("SKEUOMORPH titlebar must remain flush on left", 0f, (skeuoTitlebarBounds.left - skeuoOuterBounds.left).value, 0.25f)
        assertEquals("SKEUOMORPH titlebar must remain flush on top", 0f, (skeuoTitlebarBounds.top - skeuoOuterBounds.top).value, 0.25f)
        assertEquals("SKEUOMORPH titlebar must remain flush on right", 0f, (skeuoOuterBounds.right - skeuoTitlebarBounds.right).value, 0.25f)

        val skeuoTitlebarBitmap = captureNodeBitmap(rootView, "floater_titlebar_collapse_and_skeuo")
        val skeuoMidX = skeuoTitlebarBitmap.width / 2
        val skeuoTopLum = pixelLuminance(skeuoTitlebarBitmap.getPixel(skeuoMidX, 2))
        val skeuoBottomLum = pixelLuminance(skeuoTitlebarBitmap.getPixel(skeuoMidX, skeuoTitlebarBitmap.height - 3))
        assertTrue(
            "SKEUOMORPH roundedTactileBevel titlebar must remain raised (topLum=$skeuoTopLum > bottomLum=$skeuoBottomLum)",
            skeuoTopLum > skeuoBottomLum,
        )

        composeRule.runOnIdle { isShaded = true }
        composeRule.waitForIdle()
        val skeuoShadedChrome = requireNotNull(capturedChrome)
        val _ = composeRule.onNodeWithTag("desktop_floater_collapse_and_skeuo")
            .assertHeightIsEqualTo(maxOf(skeuoShadedChrome.titleBarHeight, 48.dp))
    }

    @Test
    fun standaloneShadedResetPreservesBottomParkedYInStandardAndCompactModes() {
        val viewport = LpViewport(1280, 800)
        var standardRect by mutableStateOf(LpRect(120, 748, 420, 360))
        var compactRect by mutableStateOf(LpRect(600, 748, 220, 360))
        var capturedShadedHeaderHeightDp = 0

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    capturedShadedHeaderHeightDp = resolveShadedFloaterOuterHeightDp(
                        look = LocalLinkpointLook.current,
                        layout = LocalLinkpointLayout.current,
                    ).value.roundToInt().coerceAtLeast(1)
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "shaded_reset_standard",
                            title = "Inventory",
                            rect = standardRect,
                            viewport = viewport,
                            stackIndex = 1,
                            isFocused = true,
                            shaded = true,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = { standardRect = it },
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Standard body")
                        }
                        FloaterWindowFrame(
                            panelId = "shaded_reset_compact",
                            title = "Chat",
                            rect = compactRect,
                            viewport = viewport,
                            stackIndex = 2,
                            isFocused = true,
                            shaded = true,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = { compactRect = it },
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Compact body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val expectedY = (viewport.height - capturedShadedHeaderHeightDp).coerceAtMost(748)
        assertTrue(
            "Expected bottom-parked shaded yDp ($expectedY) to exceed full-height max yDp (${viewport.height - 360})",
            expectedY > viewport.height - 360,
        )

        // Move both shaded floaters away from their initial bottom-parked position.
        composeRule.runOnIdle {
            standardRect = standardRect.copy(xDp = 40, yDp = 80)
            compactRect = compactRect.copy(xDp = 500, yDp = 120)
        }
        composeRule.waitForIdle()

        // Standard titlebar geometry popover Reset Window preserves bottom-parked shaded yDp.
        val _ = composeRule.onNodeWithTag("floater_geometry_shaded_reset_standard").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_reset_shaded_reset_standard").performClick()
        composeRule.waitForIdle()
        assertEquals(LpRect(120, expectedY, 420, 360), standardRect)

        // Compact overflow titlebar geometry popover Reset Window preserves bottom-parked shaded yDp.
        val _ = composeRule.onNodeWithTag("floater_overflow_shaded_reset_compact").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_overflow_geometry_shaded_reset_compact").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_geometry_reset_shaded_reset_compact").performClick()
        composeRule.waitForIdle()
        assertEquals(LpRect(600, expectedY, 220, 360), compactRect)
    }

    @Test
    fun artDecoFloaterHidesResizeGripIconWhilePreservingPrimaryResizeHandleAndNonArtDecoGrip() {
        var activeLayout by mutableStateOf(LayoutPacks.RULE_RAIL)
        var activePaletteKey by mutableStateOf("deco")
        var floaterRect by mutableStateOf(LpRect(100, 80, 360, 280))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey(activePaletteKey),
                layout = activeLayout,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "art_deco_resize",
                        title = "Inventory",
                        rect = floaterRect,
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = { updated -> floaterRect = updated },
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Inventory body")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Art Deco geometric stepped floater hides the static 12dp grip icon so the bottom-right L-bracket stays clear.
        val _ = composeRule.onNodeWithTag("floater_art_deco_frame_art_deco_resize").assertIsDisplayed()
        composeRule.onNodeWithTag("floater_resize_grip_art_deco_resize", useUnmergedTree = true)
            .assertDoesNotExist()

        // The 16dp bottom-right corner hit target and TalkBack semantics remain intact.
        val resizeHandleNode = composeRule.onNodeWithTag("floater_resize_art_deco_resize")
            .assertIsDisplayed()
        val handleBounds = resizeHandleNode.getUnclippedBoundsInRoot()
        val floaterBounds = composeRule.onNodeWithTag("desktop_floater_art_deco_resize")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(16f, handleBounds.width.value, 1f)
        assertEquals(16f, handleBounds.height.value, 1f)
        assertEquals(floaterBounds.right.value + 4f, handleBounds.right.value, 1f)
        assertEquals(floaterBounds.bottom.value + 4f, handleBounds.bottom.value, 1f)

        val semanticsNode = resizeHandleNode.fetchSemanticsNode()
        val contentDescriptions = semanticsNode.config.getOrNull(SemanticsProperties.ContentDescription)
        assertTrue(
            "Art Deco resize handle must keep TalkBack contentDescription",
            !contentDescriptions.isNullOrEmpty() && contentDescriptions.first().isNotBlank(),
        )
        val customActions = semanticsNode.config.getOrNull(SemanticsActions.CustomActions)
        assertTrue(
            "Art Deco resize handle must keep TalkBack resize custom actions",
            !customActions.isNullOrEmpty() && customActions.size == 4,
        )

        // Dragging the bottom-right corner handle still resizes the Art Deco floater.
        val initialRect = floaterRect
        val density = composeRule.density.density
        val _ = resizeHandleNode.performTouchInput {
            down(center)
            moveBy(Offset(24f * density, 24f * density))
            moveBy(Offset(32f * density, 32f * density))
            up()
        }
        composeRule.waitForIdle()
        assertTrue(
            "Art Deco primary resize handle must still resize width (initial=${initialRect.widthDp}, updated=${floaterRect.widthDp})",
            floaterRect.widthDp > initialRect.widthDp,
        )
        assertTrue(
            "Art Deco primary resize handle must still resize height (initial=${initialRect.heightDp}, updated=${floaterRect.heightDp})",
            floaterRect.heightDp > initialRect.heightDp,
        )

        // Non-Art Deco floaters continue rendering the static DragHandle grip icon.
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.POLISHED
            activePaletteKey = "ink"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_resize_art_deco_resize").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("floater_resize_grip_art_deco_resize", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    private fun pixelLuminance(argb: Int): Double {
        val r = android.graphics.Color.red(argb) / 255.0
        val g = android.graphics.Color.green(argb) / 255.0
        val b = android.graphics.Color.blue(argb) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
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
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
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

    @Test
    fun resolveFloaterElbowBadgeLabelStyle_capsFontScaleAt135AndNormalizesTracking() {
        val baseStyle = TextStyle(fontSize = 11.sp, lineHeight = 16.sp)
        val style100 = resolveFloaterElbowBadgeLabelStyle(
            baseStyle = baseStyle,
            letterSpacingEm = 0.10f,
            fontScale = 1.0f,
        )
        assertEquals(FontWeight.Bold, style100.fontWeight)
        assertEquals(11f, style100.fontSize.value, 0.01f)
        assertEquals(1.1f, style100.letterSpacing.value, 0.01f)

        for (scale in listOf(1.5f, 2.0f)) {
            val scaled = resolveFloaterElbowBadgeLabelStyle(
                baseStyle = baseStyle,
                letterSpacingEm = 0.10f,
                fontScale = scale,
            )
            val effectiveFontSizeDp = scaled.fontSize.value * scale
            val effectiveTrackingDp = scaled.letterSpacing.value * scale
            assertEquals(
                "Expected effective glyph scaling capped at ${LCARS_ELBOW_LABEL_MAX_FONT_SCALE}x for fontScale=$scale",
                11f * LCARS_ELBOW_LABEL_MAX_FONT_SCALE,
                effectiveFontSizeDp,
                0.05f,
            )
            assertEquals(
                "Expected normalized tracking in dp for fontScale=$scale",
                1.1f,
                effectiveTrackingDp,
                0.05f,
            )
        }

        assertEquals(FLOATER_ELBOW_BADGE_MAX_WIDTH_DP.dp, resolveFloaterElbowBadgeMaxWidth(36.dp))
        assertEquals(84.dp, resolveFloaterElbowBadgeMaxWidth(84.dp))
    }

    @Test
    fun shouldCollapseFloaterCaptionActions_usesMeasuredElbowBadgeWidthAcrossDensities() {
        val lcarsPalette = Palettes.byKey("lcars_tng")
        for (densityProfile in listOf(DensityProfile.COMPACT, DensityProfile.STANDARD)) {
            val lcarsLook = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = buildLinkpointColorScheme(lcarsPalette, LayoutPacks.LCARS),
                extra = buildLinkpointExtraColors(lcarsPalette, LayoutPacks.LCARS),
                compactDensityEnabled = densityProfile == DensityProfile.COMPACT,
            )
            val lcarsChrome = lcarsLook.resolveFloaterChrome(isActive = true, isShaded = false)
            val padding = lcarsLook.lcars.headerHorizontalPadding
            val minTouchTarget = lcarsLook.densityTokens.minTouchTarget

            // Default null measuredElbowBadgeWidth preserves the static formula on a 340dp floater.
            assertFalse(
                "Expected 340dp LCARS floater ($densityProfile) with static badge width to remain inline",
                shouldCollapseFloaterCaptionActions(
                    floaterWidthDp = 340.dp,
                    chrome = lcarsChrome,
                    minTouchTarget = minTouchTarget,
                    elbowBadgeHorizontalPadding = padding,
                    useTrafficLightControls = false,
                    canMinimise = true,
                    canClose = true,
                ),
            )

            // Passing a larger measured badge width (e.g. 70dp at high font scale) collapses caption buttons.
            assertTrue(
                "Expected 340dp LCARS floater ($densityProfile) with 70dp measured badge to collapse",
                shouldCollapseFloaterCaptionActions(
                    floaterWidthDp = 340.dp,
                    chrome = lcarsChrome,
                    minTouchTarget = minTouchTarget,
                    elbowBadgeHorizontalPadding = padding,
                    useTrafficLightControls = false,
                    canMinimise = true,
                    canClose = true,
                    measuredElbowBadgeWidth = 70.dp,
                ),
            )

            // Wide enough floater stays inline even with max-width measured badge.
            assertFalse(
                "Expected 400dp LCARS floater ($densityProfile) with 70dp measured badge to remain inline",
                shouldCollapseFloaterCaptionActions(
                    floaterWidthDp = 400.dp,
                    chrome = lcarsChrome,
                    minTouchTarget = minTouchTarget,
                    elbowBadgeHorizontalPadding = padding,
                    useTrafficLightControls = false,
                    canMinimise = true,
                    canClose = true,
                    measuredElbowBadgeWidth = 70.dp,
                ),
            )
        }

        // Non-LCARS themes (elbowBadge.visible == false) ignore measuredElbowBadgeWidth.
        val polishedLayout = LayoutPacks.byKey("polished")
        val polishedLook = LookResolver.resolve(
            layout = polishedLayout,
            colorScheme = buildLinkpointColorScheme(lcarsPalette, polishedLayout),
            extra = buildLinkpointExtraColors(lcarsPalette, polishedLayout),
        )
        val polishedChrome = polishedLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertFalse(polishedChrome.elbowBadge.visible)
        assertFalse(
            "Non-LCARS floater must ignore measuredElbowBadgeWidth",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = 346.dp,
                chrome = polishedChrome,
                minTouchTarget = polishedLook.densityTokens.minTouchTarget,
                elbowBadgeHorizontalPadding = polishedLook.lcars.headerHorizontalPadding,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
                measuredElbowBadgeWidth = 120.dp,
            ),
        )
    }

    @Test
    fun lcarsFloaterPreserves64dpTitleAndBoundedBadgeAtHighFontScaleLargeTypeAndRtl() {
        var floaterWidthDp by mutableIntStateOf(321)
        var fontScale by mutableFloatStateOf(1.5f)
        var largeTypeEnabled by mutableStateOf(false)
        var compactDensityEnabled by mutableStateOf(true)
        var isFocused by mutableStateOf(true)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var showExtraAction by mutableStateOf(false)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalLayoutDirection provides layoutDirection,
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_tng"),
                    layout = LayoutPacks.LCARS,
                    largeTypeEnabled = largeTypeEnabled,
                    compactDensityEnabled = compactDensityEnabled,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = AbsoluteAlignment.TopLeft,
                    ) {
                        FloaterWindowFrame(
                            panelId = "lcars_scale",
                            title = "Subspace Telemetry Console",
                            rect = LpRect(16, 16, floaterWidthDp, 280),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                            titleBarExtraAction = if (showExtraAction) {
                                {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 112.dp, height = 32.dp)
                                            .testTag("lcars_extra_action"),
                                    )
                                }
                            } else {
                                null
                            },
                        ) {
                            Text(text = "Telemetry Body")
                        }
                    }
                }
            }
        }

        data class Case(
            val widthDp: Int,
            val scale: Float,
            val largeType: Boolean,
            val compact: Boolean,
            val focused: Boolean,
            val dir: LayoutDirection,
            val extraAction: Boolean,
            val expectOverflow: Boolean? = null,
        )

        val cases = listOf(
            Case(321, 1.5f, false, true, true, LayoutDirection.Ltr, false, expectOverflow = true),
            Case(321, 2.0f, false, true, true, LayoutDirection.Ltr, false, expectOverflow = true),
            Case(346, 1.5f, false, true, true, LayoutDirection.Ltr, false),
            Case(346, 2.0f, true, true, true, LayoutDirection.Ltr, false, expectOverflow = true),
            Case(346, 1.0f, true, false, true, LayoutDirection.Ltr, true, expectOverflow = true),
            Case(346, 1.5f, true, false, false, LayoutDirection.Rtl, true, expectOverflow = true),
            Case(385, 2.0f, true, false, true, LayoutDirection.Ltr, false),
            Case(385, 2.0f, true, true, false, LayoutDirection.Rtl, false),
        )

        for (c in cases) {
            composeRule.runOnIdle {
                floaterWidthDp = c.widthDp
                fontScale = c.scale
                largeTypeEnabled = c.largeType
                compactDensityEnabled = c.compact
                isFocused = c.focused
                layoutDirection = c.dir
                showExtraAction = c.extraAction
            }
            composeRule.waitForIdle()
            // Allow onSizeChanged measurement pass to settle.
            composeRule.waitForIdle()

            val expectedLabel = if (c.focused) "LCARS" else "SYS"
            val badgeInteraction = composeRule.onNodeWithTag("floater_elbow_badge_lcars_scale")
                .assertIsDisplayed()
            val badgeNode = badgeInteraction.fetchSemanticsNode()
            val badgeBounds = badgeInteraction.getUnclippedBoundsInRoot()
            assertEquals(expectedLabel, badgeNode.config.getOrNull(LcarsDecorativeLabelKey))
            assertTrue(badgeNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty())
            assertTrue(
                "Expected elbow badge width <= ${FLOATER_ELBOW_BADGE_MAX_WIDTH_DP}dp for $c, got ${badgeBounds.width}",
                badgeBounds.width <= FLOATER_ELBOW_BADGE_MAX_WIDTH_DP.dp + 0.5.dp,
            )

            val titleBounds = composeRule.onNodeWithTag("floater_title_lcars_scale")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expected floater title width >= ${FLOATER_TITLE_MIN_RESERVATION_DP}dp for $c, got ${titleBounds.width}",
                titleBounds.width >= FLOATER_TITLE_MIN_RESERVATION_DP.dp - 0.5.dp,
            )

            if (c.expectOverflow == true) {
                val _ = composeRule.onNodeWithTag("floater_overflow_lcars_scale")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
            }
        }
    }

    @Test
    fun skeuomorphTitlebarRendersSingleOuterRoundedTactileBevelAcrossPalettesAndShadedStates() {
        data class Case(
            val label: String,
            val paletteKey: String,
            val highContrast: Boolean,
            val shaded: Boolean,
        )

        val cases = listOf(
            Case("light_unshaded", "midcentury", highContrast = false, shaded = false),
            Case("light_shaded", "midcentury", highContrast = false, shaded = true),
            Case("dark_unshaded", "ink", highContrast = false, shaded = false),
            Case("dark_shaded", "ink", highContrast = false, shaded = true),
            Case("light_high_contrast_unshaded", "midcentury", highContrast = true, shaded = false),
            Case("light_high_contrast_shaded", "midcentury", highContrast = true, shaded = true),
            Case("dark_high_contrast_unshaded", "ink", highContrast = true, shaded = false),
            Case("dark_high_contrast_shaded", "ink", highContrast = true, shaded = true),
        )

        var activePaletteKey by mutableStateOf(cases.first().paletteKey)
        var activeHighContrast by mutableStateOf(cases.first().highContrast)
        var isShaded by mutableStateOf(cases.first().shaded)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey(activePaletteKey),
                    layout = LayoutPacks.SKEUOMORPH,
                    highContrastOverride = activeHighContrast,
                ) {
                    val look = LocalLinkpointLook.current
                    val layout = LocalLinkpointLayout.current
                    val cs = MaterialTheme.colorScheme
                    val chrome = look.resolveFloaterChrome(
                        isActive = true,
                        isShaded = isShaded,
                    )
                    val headerHeightDp = maxOf(chrome.titleBarHeight, 48.dp)
                    val outerHeightDp = if (isShaded) headerHeightDp else 220.dp
                    val wc = look.desktopAdaptation.windowChrome
                    val legacyTitleBarCornerRadius = (if (isShaded) wc.panelRadius * 0.8f else wc.panelRadius)
                        .takeIf { it > 0.dp }
                        ?: if (isShaded) layout.cornerSmall else layout.cornerMedium

                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "skeuo_single_bevel",
                            title = "Chat",
                            rect = LpRect(20, 20, 380, 220),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = isShaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Body")
                        }

                        // Single-pass reference: outer ThemedSurface draws one raised roundedTactileBevel.
                        Box(
                            modifier = Modifier
                                .offset(x = 420.dp, y = 20.dp)
                                .size(width = 380.dp, height = outerHeightDp),
                        ) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.PANEL,
                                shape = chrome.shape,
                                containerColor = chrome.windowSurface,
                                contentColor = cs.onSurface,
                                border = chrome.border,
                                borderColor = null,
                                useDefaultBorder = false,
                                shadowElevation = 0.dp,
                                applySurfaceTreatment = true,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(width = 380.dp, height = outerHeightDp)
                                    .testTag("skeuo_ref_single_outer"),
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(headerHeightDp)
                                            .background(chrome.titleBarBackground)
                                            .testTag("skeuo_ref_single_titlebar"),
                                    )
                                }
                            }
                        }

                        // Double-pass reference: outer ThemedSurface plus legacy duplicate titlebar roundedTactileBevel.
                        Box(
                            modifier = Modifier
                                .offset(x = 820.dp, y = 20.dp)
                                .size(width = 380.dp, height = outerHeightDp),
                        ) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.PANEL,
                                shape = chrome.shape,
                                containerColor = chrome.windowSurface,
                                contentColor = cs.onSurface,
                                border = chrome.border,
                                borderColor = null,
                                useDefaultBorder = false,
                                shadowElevation = 0.dp,
                                applySurfaceTreatment = true,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(width = 380.dp, height = outerHeightDp)
                                    .testTag("skeuo_ref_double_outer"),
                            ) {
                                Column(modifier = Modifier.fillMaxSize()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(headerHeightDp)
                                            .background(chrome.titleBarBackground)
                                            .roundedTactileBevel(
                                                cornerRadius = legacyTitleBarCornerRadius,
                                                bottomCornerRadius = if (isShaded) legacyTitleBarCornerRadius else 0.dp,
                                                raised = true,
                                                drawRim = false,
                                            )
                                            .testTag("skeuo_ref_double_titlebar"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        for (c in cases) {
            composeRule.runOnIdle {
                activePaletteKey = c.paletteKey
                activeHighContrast = c.highContrast
                isShaded = c.shaded
            }
            composeRule.waitForIdle()

            val actualBitmap = captureNodeBitmap(rootView, "floater_titlebar_skeuo_single_bevel")
            val singleRefBitmap = captureNodeBitmap(rootView, "skeuo_ref_single_titlebar")
            val doubleRefBitmap = captureNodeBitmap(rootView, "skeuo_ref_double_titlebar")

            val midX = actualBitmap.width / 2
            val topY = 2
            val bottomY = actualBitmap.height - 3
            val actualTopLum = pixelLuminance(actualBitmap.getPixel(midX, topY))
            val actualBottomLum = pixelLuminance(actualBitmap.getPixel(midX, bottomY))
            if (c.highContrast) {
                assertEquals(
                    "${c.label}: high-contrast SKEUOMORPH titlebar must suppress decorative bevel sheen (topLum=$actualTopLum, bottomLum=$actualBottomLum)",
                    actualTopLum,
                    actualBottomLum,
                    0.001,
                )
            } else {
                assertTrue(
                    "${c.label}: SKEUOMORPH titlebar must keep raised bevel polarity (topLum=$actualTopLum > bottomLum=$actualBottomLum)",
                    actualTopLum > actualBottomLum,
                )
            }

            // Compare unobstructed vertical midline pixels against single-pass vs double-pass references.
            val sampleYs = listOf(topY, 6, actualBitmap.height / 2, bottomY)
            var maxDeltaToSingle = 0
            var maxDeltaToDouble = 0
            for (y in sampleYs) {
                val actualPx = actualBitmap.getPixel(midX, y)
                val singlePx = singleRefBitmap.getPixel(midX, y)
                val doublePx = doubleRefBitmap.getPixel(midX, y)
                val deltaSingle = maxOf(
                    abs(android.graphics.Color.red(actualPx) - android.graphics.Color.red(singlePx)),
                    abs(android.graphics.Color.green(actualPx) - android.graphics.Color.green(singlePx)),
                    abs(android.graphics.Color.blue(actualPx) - android.graphics.Color.blue(singlePx)),
                )
                val deltaDouble = maxOf(
                    abs(android.graphics.Color.red(actualPx) - android.graphics.Color.red(doublePx)),
                    abs(android.graphics.Color.green(actualPx) - android.graphics.Color.green(doublePx)),
                    abs(android.graphics.Color.blue(actualPx) - android.graphics.Color.blue(doublePx)),
                )
                maxDeltaToSingle = maxOf(maxDeltaToSingle, deltaSingle)
                maxDeltaToDouble = maxOf(maxDeltaToDouble, deltaDouble)
            }

            assertTrue(
                "${c.label}: titlebar pixels must match single-pass outer roundedTactileBevel reference (maxDeltaToSingle=$maxDeltaToSingle)",
                maxDeltaToSingle <= 2,
            )
            if (!c.highContrast) {
                assertTrue(
                    "${c.label}: titlebar must avoid double-sheen wash from nested roundedTactileBevel (maxDeltaToDouble=$maxDeltaToDouble, maxDeltaToSingle=$maxDeltaToSingle)",
                    maxDeltaToDouble > maxDeltaToSingle + 3,
                )
            }
        }
    }

    @Test
    fun stargateTacticalFloaterRendersChevronBadgeAndTacticalDividerAndSuppressesDividerWhenShaded() {
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "stargate_chat",
                        title = "Chat",
                        rect = LpRect(20, 20, 360, 220),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Gate Room Comms")
                    }
                }
            }
        }

        // Expanded focused state: chevron badge + chevron telemetry accent + tactical divider present, generic divider absent.
        composeRule.onNodeWithTag("floater_stargate_chevron_badge_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_stargate_chevron_accent_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_stargate_divider_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_header_divider_stargate_chat", useUnmergedTree = true)
            .assertDoesNotExist()

        // Decorative semantics cleared on chevron badge so TalkBack reads only the clean title.
        val badgeNode = composeRule.onNodeWithTag("floater_stargate_chevron_badge_stargate_chat", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertFalse(
            "Stargate chevron badge must clear decorative contentDescription semantics",
            badgeNode.config.contains(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription),
        )
        assertFalse(
            "Stargate chevron badge must clear decorative text semantics",
            badgeNode.config.contains(androidx.compose.ui.semantics.SemanticsProperties.Text),
        )
        val badgeBounds = badgeNode.boundsInRoot
        val titleBounds = composeRule.onNodeWithTag("floater_title_stargate_chat", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In LTR, Stargate chevron badge must sit to the left of the title (${badgeBounds.right} <= ${titleBounds.left})",
            badgeBounds.right <= titleBounds.left + 1f,
        )

        // Unfocused + High Contrast expanded state keeps badge and tactical divider displayed.
        composeRule.runOnIdle {
            isFocused = false
            highContrast = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_stargate_chevron_badge_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_stargate_chevron_accent_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_stargate_divider_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()

        // Shaded state keeps leading chevron badge and suppresses bottom tactical divider and chevron strip.
        composeRule.runOnIdle {
            isFocused = true
            isShaded = true
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_stargate_chevron_badge_stargate_chat", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_stargate_chevron_accent_stargate_chat", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("floater_stargate_divider_stargate_chat", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("floater_header_divider_stargate_chat", useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun stargateTacticalFloaterMirrorsChevronBadgeInRtlAndIsolatesNonStargatePacks() {
        var activeLayout by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_sg1"),
                    layout = activeLayout,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "stargate_rtl",
                            title = "Radar",
                            rect = LpRect(20, 20, 360, 220),
                            viewport = LpViewport(1280, 800),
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
                            Text(text = "Sensors")
                        }
                    }
                }
            }
        }

        val badgeBounds = composeRule.onNodeWithTag("floater_stargate_chevron_badge_stargate_rtl", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val titleBounds = composeRule.onNodeWithTag("floater_title_stargate_rtl", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In RTL, Stargate chevron badge must mirror to the right of the title (${badgeBounds.left} >= ${titleBounds.right})",
            badgeBounds.left >= titleBounds.right - 1f,
        )
        composeRule.onNodeWithTag("floater_stargate_chevron_accent_stargate_rtl", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag("floater_stargate_divider_stargate_rtl", useUnmergedTree = true)
            .assertIsDisplayed()

        // Switching to a non-Stargate layout pack removes Stargate header chrome and restores generic divider.
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("floater_stargate_chevron_badge_stargate_rtl", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("floater_stargate_chevron_accent_stargate_rtl", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("floater_stargate_divider_stargate_rtl", useUnmergedTree = true)
            .assertDoesNotExist()
        composeRule.onNodeWithTag("floater_header_divider_stargate_rtl", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Test
    fun orbitalFloater_rendersLeadingBeaconInLtrAndRtl_omitsOnNonOrbitalPacks_andReservesCaptionWidth() {
        val orbitalPalette = Palettes.byKey("liquid_glass_dark")
        val orbitalLook = LookResolver.resolve(
            layout = LayoutPacks.ORBITAL,
            colorScheme = buildLinkpointColorScheme(orbitalPalette, LayoutPacks.ORBITAL),
            extra = buildLinkpointExtraColors(orbitalPalette, LayoutPacks.ORBITAL),
        )
        val orbitalChrome = orbitalLook.resolveFloaterChrome(isActive = true, isShaded = false)
        assertTrue("ORBITAL floater chrome must set isOrbitalHudChrome", orbitalChrome.isOrbitalHudChrome)
        assertNotEquals(Color.Unspecified, orbitalChrome.orbitalBeaconColor)

        val nonOrbitalChrome = orbitalChrome.copy(isOrbitalHudChrome = false)
        val minTouchTarget = orbitalLook.densityTokens.minTouchTarget
        val elbowPad = orbitalLook.lcars.headerHorizontalPadding
        val baselineBoundary = (180..420).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = nonOrbitalChrome,
                minTouchTarget = minTouchTarget,
                elbowBadgeHorizontalPadding = elbowPad,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        val orbitalBoundary = (180..440).first { width ->
            !shouldCollapseFloaterCaptionActions(
                floaterWidthDp = width.dp,
                chrome = orbitalChrome,
                minTouchTarget = minTouchTarget,
                elbowBadgeHorizontalPadding = elbowPad,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            )
        }
        val expectedReservationDp = (ORBITAL_BEACON_DIAMETER + orbitalChrome.titleBarGap).value.toInt()
        assertEquals(
            "Orbital floater caption collapse must reserve ORBITAL_BEACON_DIAMETER + one titleBarGap (${expectedReservationDp}dp)",
            baselineBoundary + expectedReservationDp,
            orbitalBoundary,
        )
        assertTrue(
            "Orbital floater at baseline width ${baselineBoundary}dp must collapse due to beacon reservation",
            shouldCollapseFloaterCaptionActions(
                floaterWidthDp = baselineBoundary.dp,
                chrome = orbitalChrome,
                minTouchTarget = minTouchTarget,
                elbowBadgeHorizontalPadding = elbowPad,
                useTrafficLightControls = false,
                canMinimise = true,
                canClose = true,
            ),
        )

        var activeLayout by mutableStateOf(LayoutPacks.ORBITAL)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = orbitalPalette,
                    layout = activeLayout,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "orbital_beacon_test",
                            title = "Inventory",
                            rect = LpRect(20, 20, 360, 220),
                            viewport = LpViewport(1280, 800),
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
                            Text(text = "Items")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // LTR: beacon sits on the leading (left) edge before the title.
        val ltrBeaconBounds = composeRule.onNodeWithTag("floater_orbital_beacon_orbital_beacon_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val ltrTitleBounds = composeRule.onNodeWithTag("floater_title_orbital_beacon_test", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In LTR, Orbital beacon must sit to the left of the title (${ltrBeaconBounds.right} <= ${ltrTitleBounds.left})",
            ltrBeaconBounds.right <= ltrTitleBounds.left + 1f,
        )

        // RTL: beacon mirrors automatically to the leading (right) edge of the titlebar.
        composeRule.runOnIdle {
            layoutDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val rtlBeaconBounds = composeRule.onNodeWithTag("floater_orbital_beacon_orbital_beacon_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlTitleBounds = composeRule.onNodeWithTag("floater_title_orbital_beacon_test", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In RTL, Orbital beacon must mirror to the right of the title (${rtlBeaconBounds.left} >= ${rtlTitleBounds.right})",
            rtlBeaconBounds.left >= rtlTitleBounds.right - 1f,
        )

        // Non-Orbital packs omit the Orbital beacon dot.
        for (nonOrbitalPack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.POLISHED, LayoutPacks.STARGATE)) {
            composeRule.runOnIdle {
                activeLayout = nonOrbitalPack
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("floater_orbital_beacon_orbital_beacon_test", useUnmergedTree = true)
                .assertDoesNotExist()
        }
    }

    @Test
    fun rtlGeometryPopoverPreservesPhysicalLeftToRightMoveControlsAndDeltaXDirection() {
        val initialRect = LpRect(120, 120, 360, 280)
        var currentRect by mutableStateOf(initialRect)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        DesktopWindowGeometryPopover(
                            panelId = "rtl_move",
                            windowTitle = "Chat",
                            rect = currentRect,
                            viewport = LpViewport(1280, 800),
                            onFocus = {},
                            onRectChange = { currentRect = it },
                            onReset = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val moveLeftBounds = composeRule.onNodeWithTag("floater_move_left_rtl_move")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val moveUpBounds = composeRule.onNodeWithTag("floater_move_up_rtl_move")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val moveDownBounds = composeRule.onNodeWithTag("floater_move_down_rtl_move")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val moveRightBounds = composeRule.onNodeWithTag("floater_move_right_rtl_move")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "In RTL, floater_move_left ($moveLeftBounds) must stay physically left of floater_move_right ($moveRightBounds)",
            moveLeftBounds.right <= moveRightBounds.left + 0.5.dp,
        )
        assertTrue(
            "In RTL, floater_move_left ($moveLeftBounds) must stay physically left of floater_move_up ($moveUpBounds)",
            moveLeftBounds.right <= moveUpBounds.left + 0.5.dp,
        )
        assertTrue(
            "In RTL, floater_move_down ($moveDownBounds) must stay physically left of floater_move_right ($moveRightBounds)",
            moveDownBounds.right <= moveRightBounds.left + 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("floater_move_left_rtl_move").performClick()
        composeRule.waitForIdle()
        assertEquals(initialRect.xDp - DESKTOP_FLOATER_ACCESSIBLE_STEP_DP, currentRect.xDp)

        val _ = composeRule.onNodeWithTag("floater_move_right_rtl_move").performClick()
        composeRule.waitForIdle()
        assertEquals(initialRect.xDp, currentRect.xDp)
    }

    @Test
    fun metroFloaterRendersLowercaseLightTitleWhileBrutalistAndTerminalPreserveTheirChrome() {
        var activeLayout by mutableStateOf(LayoutPacks.METRO)
        var activePalette by mutableStateOf(Palettes.byKey("metro_cyan"))
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = activeLayout,
            ) {
                val look = LocalLinkpointLook.current
                val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
                capturedLook = look
                capturedChrome = chrome
                Box(modifier = Modifier.size(width = 480.dp, height = 360.dp)) {
                    FloaterWindowFrame(
                        panelId = "metro_typo_test",
                        title = "Inventory",
                        rect = LpRect(xDp = 16, yDp = 16, widthDp = 320, heightDp = 220),
                        viewport = LpViewport(widthDp = 480, heightDp = 360),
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
                        Text(text = "Items")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Metro: lowercase title, Light weight, sans-serif (bodyFontFamily), WCAG AA contrast
        val metroLook = requireNotNull(capturedLook)
        val metroChrome = requireNotNull(capturedChrome)
        val metroTitleNode = composeRule.onNodeWithTag("floater_title_metro_typo_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("inventory")
        val metroTitleResults = mutableListOf<TextLayoutResult>()
        val _ = metroTitleNode.fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(metroTitleResults)
        val metroTitleStyle = requireNotNull(metroTitleResults.firstOrNull()?.layoutInput?.style)
        assertEquals(FontWeight.Light, metroTitleStyle.fontWeight)
        assertEquals(metroLook.bodyFontFamily, metroTitleStyle.fontFamily)
        assertTrue(
            "Metro titlebar foreground/background must satisfy WCAG AA >= 4.5:1",
            ColorContrast.contrastRatio(metroChrome.titleBarForeground, metroChrome.titleBarBackground) >= ColorContrast.WCAG_AA_TEXT,
        )

        // Brutalist: uppercase title, SemiBold weight
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.BRUTALIST
            activePalette = Palettes.ALL.first()
        }
        composeRule.waitForIdle()
        val brutalistTitleNode = composeRule.onNodeWithTag("floater_title_metro_typo_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("INVENTORY")
        val brutalistTitleResults = mutableListOf<TextLayoutResult>()
        val _ = brutalistTitleNode.fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(brutalistTitleResults)
        val brutalistTitleStyle = requireNotNull(brutalistTitleResults.firstOrNull()?.layoutInput?.style)
        assertEquals(FontWeight.SemiBold, brutalistTitleStyle.fontWeight)

        // Terminal: "> INVENTORY" prefix, monospace font, SemiBold weight
        composeRule.runOnIdle {
            activeLayout = LayoutPacks.TERMINAL
            activePalette = Palettes.byKey("ink")
        }
        composeRule.waitForIdle()
        val terminalLook = requireNotNull(capturedLook)
        val terminalTitleNode = composeRule.onNodeWithTag("floater_title_metro_typo_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("> INVENTORY")
        val terminalTitleResults = mutableListOf<TextLayoutResult>()
        val _ = terminalTitleNode.fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(terminalTitleResults)
        val terminalTitleStyle = requireNotNull(terminalTitleResults.firstOrNull()?.layoutInput?.style)
        assertEquals(FontWeight.SemiBold, terminalTitleStyle.fontWeight)
        assertEquals(terminalLook.monoFontFamily, terminalTitleStyle.fontFamily)
    }

    @Test
    fun pipBoyFloaterChromeRendersCrtBracketsAcrossFocusShadeAndHighContrast() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        var activePalette by mutableStateOf(Palettes.byKey(pipBoyPaletteKeys.first()))
        var activeFocused by mutableStateOf(true)
        var activeShaded by mutableStateOf(false)
        var activeHighContrast by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null
        var capturedChrome: ResolvedFloaterChrome? = null
        var capturedPrimary: Color? = null
        var capturedOutlineVariant: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = activePalette,
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = activeHighContrast,
            ) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                capturedLook = look
                capturedChrome = look.resolveFloaterChrome(
                    isActive = activeFocused,
                    isShaded = activeShaded,
                )
                capturedPrimary = cs.primary
                capturedOutlineVariant = cs.outlineVariant
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "pipboy_states",
                        title = "Inventory",
                        rect = LpRect(40, 40, 400, 300),
                        viewport = LpViewport(1280, 800),
                        stackIndex = 1,
                        isFocused = activeFocused,
                        shaded = activeShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(text = "Inventory Body", modifier = Modifier.testTag("pipboy_states_body"))
                    }
                }
            }
        }

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                for (focused in listOf(true, false)) {
                    for (shaded in listOf(false, true)) {
                        composeRule.runOnIdle {
                            activePalette = palette
                            activeHighContrast = highContrast
                            activeFocused = focused
                            activeShaded = shaded
                        }
                        composeRule.waitForIdle()

                        val tag = "pipboy × $paletteKey (hc=$highContrast focused=$focused shaded=$shaded)"
                        val look = requireNotNull(capturedLook)
                        val chrome = requireNotNull(capturedChrome)
                        val primary = requireNotNull(capturedPrimary)
                        val outlineVariant = requireNotNull(capturedOutlineVariant)

                        assertTrue("$tag must enable isPipBoyBracketsFrame", chrome.isPipBoyBracketsFrame)
                        assertFalse("$tag must not enable geometric stepped chrome", chrome.isGeometricStepped)
                        assertFalse("$tag must not enable glass chrome", chrome.isGlassChrome)
                        assertFalse("$tag must not enable orbital HUD chrome", chrome.isOrbitalHudChrome)
                        assertEquals("$tag must keep TERMINAL_BAR header", DesktopHeaderStyle.TERMINAL_BAR, chrome.headerStyle)
                        assertEquals("$tag must keep SHARP corners", DesktopCornerStyle.SHARP, chrome.cornerStyle)
                        assertEquals("$tag must keep 2dp panelRadius", 2.dp, chrome.panelRadius)
                        assertNotNull("$tag must preserve outer border", chrome.border)
                        assertNotNull(
                            "$tag resolveFloaterSurfaceBorder must preserve outer border",
                            resolveFloaterSurfaceBorder(
                                chrome = chrome,
                                isGlossChrome = look.surfaceTreatment == SurfaceTreatment.GLOSS,
                                isFrostedChrome = look.surfaceTreatment == SurfaceTreatment.FROSTED,
                                isGeometricSteppedChrome = chrome.isGeometricStepped && !chrome.isPipBoyBracketsFrame,
                            ),
                        )

                        val _ = composeRule.onNodeWithTag("desktop_floater_pipboy_states").assertIsDisplayed()
                        val _ = composeRule.onNodeWithTag("floater_pip_boy_frame_pipboy_states").assertIsDisplayed()
                        composeRule.onNodeWithTag("floater_cyberpunk_frame_pipboy_states").assertDoesNotExist()
                        composeRule.onNodeWithTag("floater_art_deco_frame_pipboy_states").assertDoesNotExist()
                        val _ = composeRule.onNodeWithTag("floater_title_pipboy_states")
                            .assertIsDisplayed()
                            .assertTextEquals("> INVENTORY")

                        val surfaceBg = if (shaded) chrome.titleBarBackground else chrome.windowSurface
                        val bracketColor = resolvePipBoyTacticalAccentColor(
                            accentColor = if (focused) primary else outlineVariant,
                            surfaceBackground = surfaceBg,
                            highContrast = highContrast,
                        )
                        val minRatio = if (highContrast) 4.5 else 3.0
                        val ratio = ColorContrast.contrastRatio(bracketColor, surfaceBg.copy(alpha = 1f))
                        assertTrue(
                            "$tag bracket contrast $ratio < $minRatio",
                            ratio >= minRatio,
                        )
                    }
                }
            }
        }
    }

    private fun assertColorClose(
        message: String,
        expected: Color,
        actual: Color,
        tolerance: Float = 0.03f,
    ) {
        val dr = abs(expected.red - actual.red)
        val dg = abs(expected.green - actual.green)
        val db = abs(expected.blue - actual.blue)
        assertTrue(
            "$message: expected=$expected actual=$actual (dr=$dr dg=$dg db=$db)",
            dr <= tolerance && dg <= tolerance && db <= tolerance,
        )
    }
}
