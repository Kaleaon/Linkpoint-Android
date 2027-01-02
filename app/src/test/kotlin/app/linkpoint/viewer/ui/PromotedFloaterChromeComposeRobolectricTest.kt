package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DesktopHeaderStyle
import app.linkpoint.viewer.theme.FloaterActionButtonStyle
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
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
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Compose Robolectric rendering tests for the promoted desktop floater chrome profiles:
 * `COMPACT_DOCK`, `PSP_XMB`, and `WINAMP_CLASSIC`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land")
class PromotedFloaterChromeComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun captureNodeBitmap(
        rootView: View,
        testTag: String,
    ): Bitmap {
        val nodeBounds = composeRule.onNodeWithTag(testTag, useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        val fullWidth = rootView.width.coerceAtLeast(1)
        val fullHeight = rootView.height.coerceAtLeast(1)
        val fullBitmap = createBitmap(fullWidth, fullHeight, Bitmap.Config.ARGB_8888)
        rootView.draw(Canvas(fullBitmap))
        val left = nodeBounds.left.roundToInt().coerceIn(0, fullWidth - 1)
        val top = nodeBounds.top.roundToInt().coerceIn(0, fullHeight - 1)
        val width = (nodeBounds.right.roundToInt() - left).coerceIn(1, fullWidth - left)
        val height = (nodeBounds.bottom.roundToInt() - top).coerceIn(1, fullHeight - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    private fun pixelLuminance(argb: Int): Double {
        val r = android.graphics.Color.red(argb) / 255.0
        val g = android.graphics.Color.green(argb) / 255.0
        val b = android.graphics.Color.blue(argb) / 255.0
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    private fun maxChannelDelta(a: Int, b: Int): Int {
        val dr = abs(android.graphics.Color.red(a) - android.graphics.Color.red(b))
        val dg = abs(android.graphics.Color.green(a) - android.graphics.Color.green(b))
        val db = abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
        return maxOf(dr, dg, db)
    }

    @Test
    fun compactDockFloaterRendersFourDpRadiusCompactSpacingAndActiveLeadingAccentBar() {
        var isFocused by mutableStateOf(true)
        var capturedChrome: ResolvedFloaterChrome? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.COMPACT,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = false,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "compact_promoted",
                            title = "Chat",
                            rect = LpRect(40, 40, 380, 240),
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
                            Text(text = "Compact body", modifier = Modifier.testTag("compact_body"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val activeChrome = requireNotNull(capturedChrome)
        assertTrue(activeChrome.isCompactDockChrome)
        assertEquals(4.dp, activeChrome.panelRadius)
        assertEquals(RoundedCornerShape(4.dp), activeChrome.shape)
        assertEquals(4.dp, activeChrome.titleBarGap)
        assertEquals(PaddingValues(start = 6.dp, top = 0.dp, end = 4.dp, bottom = 0.dp), activeChrome.titleBarPadding)
        assertEquals(0.04f, activeChrome.titleLetterSpacingEm, 0.0001f)

        for (tag in listOf(
            "floater_shade_compact_promoted",
            "floater_minimise_compact_promoted",
            "floater_close_compact_promoted",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // At density 2f: 1dp border = 2px, 2dp leading accent bar = x in [2..5]px.
        val activeBitmap = captureNodeBitmap(rootView, "desktop_floater_compact_promoted")
        val bodyMidY = (activeBitmap.height * 0.7f).roundToInt()
        val accentBarPx = activeBitmap.getPixel(3, bodyMidY)
        val expectedAccentArgb = requireNotNull(activeChrome.border?.brush as? SolidColor).value.toArgb()
        assertTrue(
            "Active Compact Dock floater must draw 2dp leading accent bar matching active border accent",
            maxChannelDelta(accentBarPx, expectedAccentArgb) <= 3,
        )

        // When unfocused, the active leading accent bar disappears and body edge returns to window surface.
        composeRule.runOnIdle { isFocused = false }
        composeRule.waitForIdle()
        val inactiveChrome = requireNotNull(capturedChrome)
        val inactiveBitmap = captureNodeBitmap(rootView, "desktop_floater_compact_promoted")
        val inactiveEdgePx = inactiveBitmap.getPixel(3, bodyMidY)
        assertTrue(
            "Inactive Compact Dock floater must omit leading accent bar",
            maxChannelDelta(inactiveEdgePx, inactiveChrome.windowSurface.toArgb()) <= 3,
        )
    }

    @Test
    fun pspXmbFloaterRendersFrostedOneDpFramePillButtonsAndTitlebarSheenWithDegradation() {
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = 2f, fontScale = 1f),
            ) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.PSP_XMB,
                    highContrastOverride = highContrast,
                ) {
                    CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                        capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                            isActive = true,
                            isShaded = false,
                        )
                        Box(modifier = Modifier.fillMaxSize()) {
                            FloaterWindowFrame(
                                panelId = "psp_promoted",
                                title = "Friends",
                                rect = LpRect(40, 40, 380, 240),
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
                                Text(text = "PSP XMB body")
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val frostedChrome = requireNotNull(capturedChrome)
        assertTrue(frostedChrome.isPspXmbChrome)
        assertTrue(frostedChrome.isGlassChrome)
        assertEquals(1.dp, frostedChrome.borderWidth)
        assertNotNull(frostedChrome.border)
        assertEquals(FloaterActionButtonStyle.PILL, frostedChrome.actionButtonStyle)
        assertEquals(RoundedCornerShape(999.dp), frostedChrome.actionButtonShape)

        for (tag in listOf(
            "floater_shade_psp_promoted",
            "floater_minimise_psp_promoted",
            "floater_close_psp_promoted",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Standard + glass enabled: 135-degree sheen makes top-left (inside 12dp corner) brighter than center.
        val glassTitlebar = captureNodeBitmap(rootView, "floater_titlebar_psp_promoted")
        val sheenTopLeftX = 32
        val sheenTopLeftY = 8
        val sheenMidX = (glassTitlebar.width * 0.42f).roundToInt()
        val sheenMidY = glassTitlebar.height - 8
        val topLeftLum = pixelLuminance(glassTitlebar.getPixel(sheenTopLeftX, sheenTopLeftY))
        val midTitlebarLum = pixelLuminance(glassTitlebar.getPixel(sheenMidX, sheenMidY))
        assertTrue(
            "PSP XMB frosted titlebar must render 135-degree sheen (topLeftLum=$topLeftLum > midLum=$midTitlebarLum)",
            topLeftLum > midTitlebarLum + 0.01,
        )

        // Glass disabled: sheen degrades to uniform opaque titlebar fill.
        composeRule.runOnIdle { glassEnabled = false }
        composeRule.waitForIdle()
        val reducedGlassTitlebar = captureNodeBitmap(rootView, "floater_titlebar_psp_promoted")
        val reducedTopLeft = reducedGlassTitlebar.getPixel(sheenTopLeftX, sheenTopLeftY)
        val reducedMid = reducedGlassTitlebar.getPixel(sheenMidX, sheenMidY)
        assertEquals(
            "PSP XMB titlebar sheen must degrade cleanly when LocalGlassEffectsEnabled is false",
            reducedTopLeft,
            reducedMid,
        )

        // High contrast enabled (even with glass enabled): sheen and frosted glass degrade cleanly.
        composeRule.runOnIdle {
            glassEnabled = true
            highContrast = true
        }
        composeRule.waitForIdle()
        val hcChrome = requireNotNull(capturedChrome)
        assertFalse(hcChrome.isGlassChrome)
        assertEquals(2.dp, hcChrome.borderWidth)
        val hcTitlebar = captureNodeBitmap(rootView, "floater_titlebar_psp_promoted")
        assertEquals(
            "PSP XMB titlebar sheen must degrade cleanly when highContrast is enabled",
            hcTitlebar.getPixel(sheenTopLeftX, sheenTopLeftY),
            hcTitlebar.getPixel(sheenMidX, sheenMidY),
        )
    }

    @Test
    fun winampClassicFloaterRendersTwoDpBorderGradientTitlebarDividerAndTwoDpCaptionButtons() {
        var highContrast by mutableStateOf(false)
        var shaded by mutableStateOf(false)
        var capturedChrome: ResolvedFloaterChrome? = null
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.WINAMP,
                    highContrastOverride = highContrast,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = true,
                        isShaded = shaded,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "winamp_promoted",
                            title = "Audio",
                            rect = LpRect(40, 40, 380, 240),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = true,
                            shaded = shaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Winamp body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chrome = requireNotNull(capturedChrome)
        assertTrue(chrome.isWinampClassicChrome)
        assertTrue(chrome.isBevelFrame)
        assertEquals(2.dp, chrome.panelRadius)
        assertEquals(RoundedCornerShape(2.dp), chrome.shape)
        assertEquals(2.dp, chrome.borderWidth)
        assertNotNull(chrome.border)
        assertEquals(FloaterActionButtonStyle.OUTLINED, chrome.actionButtonStyle)
        assertEquals(24.dp, chrome.actionButtonSize)
        assertEquals(RoundedCornerShape(2.dp), chrome.actionButtonShape)
        assertEquals(1.dp, chrome.actionButtonBorderWidth)
        assertFalse(chrome.actionButtonUseBevel)
        assertTrue(chrome.actionButtonAlpha >= 0.92f)

        // Titlebar sits at 0dp bevel inset (no Win95 outer bevel ring inset).
        val outerBounds = composeRule.onNodeWithTag("desktop_floater_winamp_promoted")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val titlebarBounds = composeRule.onNodeWithTag("floater_titlebar_winamp_promoted")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(0f, (titlebarBounds.left - outerBounds.left).value, 0.25f)
        assertEquals(0f, (titlebarBounds.top - outerBounds.top).value, 0.25f)

        for (tag in listOf(
            "floater_shade_winamp_promoted",
            "floater_minimise_winamp_promoted",
            "floater_close_winamp_promoted",
        )) {
            val _ = composeRule.onNodeWithTag(tag)
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Standard mode: vertical gradient (top brighter than bottom) + 1dp bottom divider.
        val titlebarBitmap = captureNodeBitmap(rootView, "floater_titlebar_winamp_promoted")
        val sampleX = (titlebarBitmap.width * 0.45f).roundToInt()
        val topPx = titlebarBitmap.getPixel(sampleX, 8)
        val bottomBeforeDividerPx = titlebarBitmap.getPixel(sampleX, titlebarBitmap.height - 6)
        val dividerPx = titlebarBitmap.getPixel(sampleX, titlebarBitmap.height - 1)
        assertTrue(
            "Winamp titlebar vertical gradient must be brighter near top than bottom",
            pixelLuminance(topPx) > pixelLuminance(bottomBeforeDividerPx) + 0.02,
        )
        assertTrue(
            "Winamp titlebar must render 1dp bottom divider matching headerSecondaryRuleColor",
            maxChannelDelta(dividerPx, chrome.headerSecondaryRuleColor.toArgb()) <= 3,
        )

        // High contrast mode: vertical gradient degrades cleanly while 1dp divider remains.
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcChrome = requireNotNull(capturedChrome)
        val hcTitlebar = captureNodeBitmap(rootView, "floater_titlebar_winamp_promoted")
        assertEquals(
            "Winamp titlebar vertical gradient must degrade cleanly in high-contrast mode",
            hcTitlebar.getPixel(sampleX, 8),
            hcTitlebar.getPixel(sampleX, hcTitlebar.height - 6),
        )
        assertNotEquals(
            "Winamp titlebar must keep 1dp bottom divider in high-contrast mode",
            hcTitlebar.getPixel(sampleX, hcTitlebar.height - 6),
            hcTitlebar.getPixel(sampleX, hcTitlebar.height - 1),
        )
        assertEquals(2.dp, hcChrome.borderWidth)

        // Shaded outer height has 0dp sharp-bevel inset (matches 48dp touch target floor).
        composeRule.runOnIdle {
            highContrast = false
            shaded = true
        }
        composeRule.waitForIdle()
        val shadedOuter = composeRule.onNodeWithTag("desktop_floater_winamp_promoted")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(48f, shadedOuter.height.value, 0.5f)
    }

    @Test
    fun ruleRailFloaterRendersDecorativeDiamondEmblemAnd018EmTitleTracking() {
        var activeLayout by mutableStateOf(LayoutPacks.RULE_RAIL)
        var isFocused by mutableStateOf(true)
        var shaded by mutableStateOf(false)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var capturedChrome: ResolvedFloaterChrome? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = activeLayout,
                ) {
                    capturedChrome = LocalLinkpointLook.current.resolveFloaterChrome(
                        isActive = isFocused,
                        isShaded = shaded,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "art_deco_diamond_test",
                            title = "Inventory",
                            rect = LpRect(40, 40, 380, 260),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = isFocused,
                            shaded = shaded,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Art Deco body", modifier = Modifier.testTag("art_deco_diamond_body"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chrome = requireNotNull(capturedChrome)
        assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, chrome.headerStyle)
        assertTrue(chrome.isGeometricStepped)
        assertEquals(RectangleShape, chrome.shape)
        assertEquals(0.18f, chrome.titleLetterSpacingEm, 0.0001f)

        // LTR: diamond emblem sits to the left of the title and clears screen-reader semantics.
        val diamondNode = composeRule.onNodeWithTag("floater_art_deco_diamond_art_deco_diamond_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertFalse(
            "Decorative Art Deco diamond must clear Text semantics",
            SemanticsProperties.Text in diamondNode.config,
        )
        assertFalse(
            "Decorative Art Deco diamond must clear ContentDescription semantics",
            SemanticsProperties.ContentDescription in diamondNode.config,
        )
        val ltrTitleBounds = composeRule.onNodeWithTag("floater_title_art_deco_diamond_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In LTR, Art Deco diamond must sit to the left of the title (${diamondNode.boundsInRoot.right} <= ${ltrTitleBounds.left})",
            diamondNode.boundsInRoot.right <= ltrTitleBounds.left + 1f,
        )

        // Inactive and shaded states keep the diamond emblem visible and 0.18em tracking intact.
        for ((focusedState, shadedState) in listOf(false to false, true to true, false to true)) {
            composeRule.runOnIdle {
                isFocused = focusedState
                shaded = shadedState
            }
            composeRule.waitForIdle()
            val stateChrome = requireNotNull(capturedChrome)
            assertEquals(0.18f, stateChrome.titleLetterSpacingEm, 0.0001f)
            val _ = composeRule.onNodeWithTag("floater_art_deco_diamond_art_deco_diamond_test", useUnmergedTree = true)
                .assertIsDisplayed()
        }

        // RTL: diamond emblem mirrors to the right of the title.
        composeRule.runOnIdle {
            isFocused = true
            shaded = false
            layoutDirection = LayoutDirection.Rtl
        }
        composeRule.waitForIdle()
        val rtlDiamondBounds = composeRule.onNodeWithTag("floater_art_deco_diamond_art_deco_diamond_test", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
        val rtlTitleBounds = composeRule.onNodeWithTag("floater_title_art_deco_diamond_test", useUnmergedTree = true)
            .fetchSemanticsNode()
            .boundsInRoot
        assertTrue(
            "In RTL, Art Deco diamond must mirror to the right of the title (${rtlDiamondBounds.left} >= ${rtlTitleBounds.right})",
            rtlDiamondBounds.left >= rtlTitleBounds.right - 1f,
        )

        // Non-Art-Deco packs must not render the Art Deco diamond emblem.
        for (nonArtDecoPack in listOf(LayoutPacks.POLISHED, LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.ORBITAL)) {
            composeRule.runOnIdle {
                layoutDirection = LayoutDirection.Ltr
                activeLayout = nonArtDecoPack
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("floater_art_deco_diamond_art_deco_diamond_test", useUnmergedTree = true)
                .assertDoesNotExist()
        }
    }

    @Test
    fun shadedFloaterWithWrappedExtraActionRowClampsCombinedTwoRowHeaderInsideViewport() {
        val viewport = LpViewport(widthDp = 840, heightDp = 640)
        var rect by mutableStateOf(LpRect(xDp = 40, yDp = 620, widthDp = 220, heightDp = 320))

        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.POLISHED,
                ) {
                    Box(modifier = Modifier.size(width = viewport.widthDp.dp, height = viewport.heightDp.dp)) {
                        FloaterWindowFrame(
                            panelId = "wrapped_shaded",
                            title = "Inventory",
                            rect = rect,
                            viewport = viewport,
                            stackIndex = 1,
                            isFocused = true,
                            shaded = true,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = { rect = it },
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                            titleBarExtraAction = {
                                Box(
                                    modifier = Modifier
                                        .size(width = 120.dp, height = 48.dp)
                                        .testTag("wrapped_shaded_extra_action"),
                                )
                            },
                        ) {
                            Text(text = "Body")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val outerBounds = composeRule.onNodeWithTag("desktop_floater_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val wrappedRowBounds = composeRule.onNodeWithTag("floater_extra_action_row_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Shaded floater with wrapped extra action row must stay inside viewport bottom (${outerBounds.bottom} <= ${viewport.heightDp}.dp)",
            outerBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )
        assertTrue(
            "Wrapped extra action row must stay inside viewport bottom (${wrappedRowBounds.bottom} <= ${viewport.heightDp}.dp)",
            wrappedRowBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )

        // Open geometry popover via compact overflow menu and verify Shorter/Taller are disabled while Move Down respects two-row clamping.
        val _ = composeRule.onNodeWithTag("floater_overflow_wrapped_shaded").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("floater_overflow_geometry_wrapped_shaded").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("floater_resize_shorter_wrapped_shaded").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_taller_wrapped_shaded").assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag("floater_resize_wider_wrapped_shaded").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("floater_move_down_wrapped_shaded").performClick()
        composeRule.waitForIdle()

        val afterMoveDownBounds = composeRule.onNodeWithTag("floater_extra_action_row_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Move Down must keep wrapped extra action row inside viewport bottom (${afterMoveDownBounds.bottom} <= ${viewport.heightDp}.dp)",
            afterMoveDownBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )

        val _ = composeRule.onNodeWithTag("floater_geometry_reset_wrapped_shaded").performClick()
        composeRule.waitForIdle()

        val afterResetBounds = composeRule.onNodeWithTag("floater_extra_action_row_wrapped_shaded")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Reset must keep wrapped extra action row inside viewport bottom (${afterResetBounds.bottom} <= ${viewport.heightDp}.dp)",
            afterResetBounds.bottom <= viewport.heightDp.dp + 0.5.dp,
        )
        assertEquals("Stored unshaded heightDp must remain unchanged", 320, rect.heightDp)
    }
}
