package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedFloaterChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.DesktopTaskbarToggleButton
import app.linkpoint.viewer.ui.components.DesktopTaskbarWindowPill
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarBackdropColor
import app.linkpoint.viewer.ui.components.resolveDesktopTaskbarControlBorderColors
import org.junit.Assert.assertEquals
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
 * End-to-end Compose Robolectric verification for Terminal (`ChromeProfile.TERMINAL_CRT`)
 * desktop floater chrome and taskbar controls in standard and High Contrast modes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w1280dp-h800dp-land")
class TerminalFloaterAndTaskbarWireframeComposeRobolectricTest {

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

    private fun maxChannelDelta(a: Int, b: Int): Int {
        val dr = abs(android.graphics.Color.red(a) - android.graphics.Color.red(b))
        val dg = abs(android.graphics.Color.green(a) - android.graphics.Color.green(b))
        val db = abs(android.graphics.Color.blue(a) - android.graphics.Color.blue(b))
        return maxOf(dr, dg, db)
    }

    @Test
    fun terminalFloaterRendersOpaqueActionButtonsHighContrastBorderWidthAndPhosphorInactiveBorder() {
        var highContrast by mutableStateOf(false)
        var capturedInactiveChrome: ResolvedFloaterChrome? = null
        var capturedPrimary: Color = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    val look = LocalLinkpointLook.current
                    capturedPrimary = MaterialTheme.colorScheme.primary
                    capturedInactiveChrome = look.resolveFloaterChrome(
                        isActive = false,
                        isShaded = false,
                    )
                    Box(modifier = Modifier.fillMaxSize()) {
                        FloaterWindowFrame(
                            panelId = "terminal_inactive",
                            title = "Console",
                            rect = LpRect(40, 40, 380, 240),
                            viewport = LpViewport(1280, 800),
                            stackIndex = 1,
                            isFocused = false,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Text(text = "Terminal body", modifier = Modifier.testTag("terminal_body"))
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val stdChrome = requireNotNull(capturedInactiveChrome)
        assertEquals(1f, stdChrome.actionButtonAlpha, 0.0001f)
        assertEquals(1.dp, stdChrome.actionButtonBorderWidth)
        val stdBorderColor = requireNotNull(stdChrome.border?.brush as? SolidColor).value
        val expectedStdBorder = ColorContrast.ensureMinContrast(
            fg = capturedPrimary,
            bg = stdChrome.windowSurface,
            minRatio = ColorContrast.chromeFloor(highContrast = false),
        )
        assertEquals(expectedStdBorder, stdBorderColor)

        val stdBitmap = captureNodeBitmap(rootView, "desktop_floater_terminal_inactive")
        val stdBorderPx = stdBitmap.getPixel(stdBitmap.width / 2, 0)
        assertTrue(
            "Standard inactive Terminal floater top border must render phosphor primary (delta=${maxChannelDelta(stdBorderPx, expectedStdBorder.toArgb())})",
            maxChannelDelta(stdBorderPx, expectedStdBorder.toArgb()) <= 6,
        )

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()

        val hcChrome = requireNotNull(capturedInactiveChrome)
        assertEquals(1f, hcChrome.actionButtonAlpha, 0.0001f)
        assertTrue(
            "High Contrast Terminal floater actionButtonBorderWidth must be >= 2.dp (got ${hcChrome.actionButtonBorderWidth})",
            hcChrome.actionButtonBorderWidth >= 2.dp,
        )
        val hcBorderColor = requireNotNull(hcChrome.border?.brush as? SolidColor).value
        val expectedHcBorder = ColorContrast.ensureMinContrast(
            fg = capturedPrimary,
            bg = hcChrome.windowSurface,
            minRatio = ColorContrast.chromeFloor(highContrast = true),
        )
        assertEquals(expectedHcBorder, hcBorderColor)
        val hcBitmap = captureNodeBitmap(rootView, "desktop_floater_terminal_inactive")
        val hcBorderPx = hcBitmap.getPixel(hcBitmap.width / 2, 1)
        assertTrue(
            "HC inactive Terminal floater top border must render phosphor primary (delta=${maxChannelDelta(hcBorderPx, expectedHcBorder.toArgb())})",
            maxChannelDelta(hcBorderPx, expectedHcBorder.toArgb()) <= 6,
        )
    }

    @Test
    fun terminalTaskbarWindowPillsAndToggleButtonRenderPhosphorBordersInStandardAndHighContrastModes() {
        var highContrast by mutableStateOf(false)
        var capturedLook: ResolvedLook? = null
        var capturedExpectedInactivePillBorder: Color = Color.Unspecified
        var capturedExpectedMinimizedPillBorder: Color = Color.Unspecified
        var capturedExpectedInactiveToggleBorder: Color = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.TERMINAL,
                    highContrastOverride = highContrast,
                ) {
                    val look = LocalLinkpointLook.current
                    val cs = MaterialTheme.colorScheme
                    capturedLook = look
                    val backdrop = resolveDesktopTaskbarBackdropColor(
                        colorScheme = cs,
                        surfaceTreatment = look.surfaceTreatment,
                        isSharpBevel = false,
                    )
                    val inactivePillResolved = resolveDesktopTaskbarControlBorderColors(
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerHigh,
                        taskbarBackdrop = backdrop,
                        isActive = false,
                        isMinimized = false,
                        highContrast = look.highContrast,
                        chromeProfile = look.chromeProfile,
                    )
                    val minimizedPillResolved = resolveDesktopTaskbarControlBorderColors(
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerLow,
                        taskbarBackdrop = backdrop,
                        isActive = false,
                        isMinimized = true,
                        highContrast = look.highContrast,
                        chromeProfile = look.chromeProfile,
                    )
                    capturedExpectedInactivePillBorder = look.resolveInteractiveBorderColor(
                        color = inactivePillResolved.borderColor,
                        containerColor = inactivePillResolved.containerColor,
                        extraBackgrounds = listOf(backdrop),
                    )
                    capturedExpectedMinimizedPillBorder = look.resolveInteractiveBorderColor(
                        color = minimizedPillResolved.borderColor,
                        containerColor = minimizedPillResolved.containerColor,
                        extraBackgrounds = listOf(backdrop),
                    )
                    capturedExpectedInactiveToggleBorder = capturedExpectedInactivePillBorder

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(backdrop)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            DesktopTaskbarWindowPill(
                                title = "Open",
                                isFocused = false,
                                isMinimized = false,
                                onClick = {},
                                modifier = Modifier.testTag("terminal_taskbar_pill_inactive"),
                            )
                            DesktopTaskbarWindowPill(
                                title = "Min",
                                isFocused = false,
                                isMinimized = true,
                                onClick = {},
                                modifier = Modifier.testTag("terminal_taskbar_pill_minimized"),
                            )
                            DesktopTaskbarToggleButton(
                                accessibleLabel = "Fly",
                                active = false,
                                enabled = true,
                                onClick = {},
                                modifier = Modifier.testTag("terminal_taskbar_toggle_inactive"),
                            ) { contentColor ->
                                Text(text = "FLY", color = contentColor)
                            }
                        }
                    }
                }
            }
        }

        for (hcMode in listOf(false, true)) {
            composeRule.runOnIdle { highContrast = hcMode }
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertEquals(ChromeProfile.TERMINAL_CRT, look.chromeProfile)

            for ((tag, expectedBorder) in listOf(
                "terminal_taskbar_pill_inactive" to capturedExpectedInactivePillBorder,
                "terminal_taskbar_pill_minimized" to capturedExpectedMinimizedPillBorder,
                "terminal_taskbar_toggle_inactive" to capturedExpectedInactiveToggleBorder,
            )) {
                val _ = composeRule.onNodeWithTag(tag).assertIsDisplayed()
                val bitmap = captureNodeBitmap(rootView, tag)
                val topBorderPx = bitmap.getPixel(bitmap.width / 2, 0)
                val delta = maxChannelDelta(topBorderPx, expectedBorder.toArgb())
                assertTrue(
                    "$tag (hc=$hcMode) must render phosphor border matching $expectedBorder (delta=$delta)",
                    delta <= 6,
                )
            }
        }
    }
}
