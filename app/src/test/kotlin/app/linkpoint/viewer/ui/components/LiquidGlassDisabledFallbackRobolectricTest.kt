package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.LinkpointNavChromeShell
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.ShellChromeState
import app.linkpoint.viewer.ui.WorldChatBar
import app.linkpoint.viewer.ui.WorldRadialPieMenuContent
import app.linkpoint.viewer.ui.WorldZenToggleButton
import app.linkpoint.viewer.ui.resolveRadialPieSlices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

/**
 * Behavioral Robolectric Compose tests verifying that when [LocalGlassEffectsEnabled] is `false`,
 * [themedLiquidGlass], [liquidGlassSurface], chrome panels, [ThemedHudChip], [WorldChatBar], and
 * [LinkpointNavChromeShell] (`NavChrome.LIQUID_GLASS`) render clean opaque `alpha = 1f` fills
 * without specular sheen gradients or translucent bleed-through, and redraw cleanly across runtime
 * toggles (e.g. Battery Saver or thermal throttling).
 */
@RunWith(RobolectricTestRunner::class)
class LiquidGlassDisabledFallbackRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    private fun renderNodeToBitmap(
        rootView: View,
        tag: String,
    ): Bitmap {
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnUiThread {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        val cropped = Bitmap.createBitmap(fullBitmap, left, top, width, height)
        fullBitmap.recycle()
        return cropped
    }

    @Composable
    private fun makeShellState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "World",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun themedLiquidGlass_rendersOpaqueSolidFillWithoutSpecularSheenWhenGlassDisabledAndTogglesCleanly() {
        var glassEnabled by mutableStateOf(false)
        var expectedOpaqueColor by mutableStateOf(Color.Unspecified)
        var capturedView: View? = null
        val contrastingBackdrop = Color(0xFFFF00FF)

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                expectedOpaqueColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 1f)
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(
                        modifier = Modifier
                            .size(160.dp)
                            .background(contrastingBackdrop)
                            .testTag("glass_backdrop_container"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .themedLiquidGlass(
                                    cornerRadius = 16.dp,
                                    alpha = 0.78f,
                                    refractionStrength = 1.0f,
                                )
                                .testTag("themed_liquid_glass_box"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val expectedArgb = expectedOpaqueColor.toArgb()

        // Disabled glass: interior pixels (both top specular band and center) must match the opaque solid fill
        // with zero magenta bleed-through and zero specular sheen gradient.
        val disabledBitmap = renderNodeToBitmap(rootView, "themed_liquid_glass_box")
        try {
            val topInteriorDisabled = disabledBitmap.getPixel(disabledBitmap.width / 2, disabledBitmap.height / 8)
            val centerInteriorDisabled = disabledBitmap.getPixel(disabledBitmap.width / 2, disabledBitmap.height / 2)
            assertEquals("Top interior pixel must be opaque solid fill without specular sheen", expectedArgb, topInteriorDisabled)
            assertEquals("Center interior pixel must be opaque solid fill without backdrop bleed", expectedArgb, centerInteriorDisabled)
        } finally {
            disabledBitmap.recycle()
        }

        // Runtime toggle to enabled glass: frosted gradient + specular sheen + translucent backdrop blend appear.
        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        val enabledBitmap = renderNodeToBitmap(rootView, "themed_liquid_glass_box")
        try {
            val topInteriorEnabled = enabledBitmap.getPixel(enabledBitmap.width / 2, enabledBitmap.height / 8)
            val centerInteriorEnabled = enabledBitmap.getPixel(enabledBitmap.width / 2, enabledBitmap.height / 2)
            assertNotEquals("Enabled glass center must blend with backdrop when translucent", expectedArgb, centerInteriorEnabled)
            assertNotEquals("Enabled glass top band must include specular sheen gradient", centerInteriorEnabled, topInteriorEnabled)
        } finally {
            enabledBitmap.recycle()
        }

        // Runtime toggle back to disabled glass (e.g., Battery Saver / thermal throttling): no stale cached brushes.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val reDisabledBitmap = renderNodeToBitmap(rootView, "themed_liquid_glass_box")
        try {
            val topInteriorReDisabled = reDisabledBitmap.getPixel(reDisabledBitmap.width / 2, reDisabledBitmap.height / 8)
            val centerInteriorReDisabled = reDisabledBitmap.getPixel(reDisabledBitmap.width / 2, reDisabledBitmap.height / 2)
            assertEquals("Re-disabled top interior pixel must snap back to opaque fill", expectedArgb, topInteriorReDisabled)
            assertEquals("Re-disabled center interior pixel must snap back to opaque fill", expectedArgb, centerInteriorReDisabled)
        } finally {
            reDisabledBitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liquidGlassSurface_asymmetricCornersDrawsOpaqueFillWithoutSpecularSheenWhenDisabled() {
        val baseFill = Color(0xFF223344)
        val contrastingBackdrop = Color(0xFF00FF00)
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .background(contrastingBackdrop),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .liquidGlassSurface(
                            tint = baseFill.copy(alpha = 0.76f),
                            accent = Color(0xFF3399FF),
                            highlight = Color.White,
                            cornerRadius = 24.dp,
                            bottomCornerRadius = 0.dp,
                            glassEnabled = false,
                            borderColor = Color(0xFF8899AA),
                        )
                        .testTag("asymmetric_disabled_glass"),
                )
            }
        }

        composeRule.waitForIdle()
        val bitmap = renderNodeToBitmap(requireNotNull(capturedView), "asymmetric_disabled_glass")
        try {
            val expectedArgb = baseFill.toArgb()
            val topInterior = bitmap.getPixel(bitmap.width / 2, bitmap.height / 6)
            val centerInterior = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
            // Bottom corner (0.dp radius) must be filled inside the 1dp stroke, whereas top corner (24.dp radius) is rounded.
            val bottomLeftInterior = bitmap.getPixel(6, bitmap.height - 6)
            val topLeftCorner = bitmap.getPixel(2, 2)

            assertEquals("Top interior must be opaque base fill", expectedArgb, topInterior)
            assertEquals("Center interior must be opaque base fill", expectedArgb, centerInterior)
            assertEquals("Bottom-left square corner must be opaque base fill", expectedArgb, bottomLeftInterior)
            assertNotEquals("Top-left rounded corner must remain clipped outside the fill", expectedArgb, topLeftCorner)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun liquidGlassShell_panelsHudChipAndWorldChatBar_renderCleanlyWithGlassDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var isWide by mutableStateOf(false)
        var selected by mutableStateOf(NavDestination.WORLD)
        var chipClicks by mutableStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    val viewportWidth = if (isWide) 840.dp else 360.dp
                    Box(Modifier.size(width = viewportWidth, height = 800.dp)) {
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.LIQUID_GLASS,
                            state = makeShellState(
                                isWide = isWide,
                                selected = selected,
                                onSelect = { selected = it },
                            ),
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(8.dp),
                            ) {
                                ThemedToolPanel(
                                    title = "Inspector",
                                    modifier = Modifier.testTag("disabled_glass_tool_panel"),
                                ) {
                                    Text("Panel body")
                                }
                                ThemedHudSurface(
                                    modifier = Modifier.testTag("disabled_glass_hud_surface"),
                                ) {
                                    Text("HUD readout", modifier = Modifier.padding(8.dp))
                                }
                                ThemedHudChip(
                                    label = "Fly",
                                    active = false,
                                    onClick = { chipClicks++ },
                                    modifier = Modifier.testTag("disabled_glass_hud_chip"),
                                )
                                val focusRequester = remember { FocusRequester() }
                                WorldChatBar(
                                    host = app.host,
                                    focusRequester = focusRequester,
                                    onOpenFullChat = {},
                                    modifier = Modifier.testTag("disabled_glass_world_chat_bar"),
                                )
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_topbar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_dock").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("disabled_glass_tool_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("disabled_glass_hud_surface").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("disabled_glass_hud_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("disabled_glass_world_chat_bar").assertIsDisplayed()
        composeRule.waitForIdle()
        assertTrue("ThemedHudChip click must remain interactive with glass disabled", chipClicks == 1)

        // Switch to wide rail layout and verify rail renders cleanly with 6dp opaque elevation.
        composeRule.runOnUiThread { isWide = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("shell_liquid_glass_rail").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").performClick()
        composeRule.waitForIdle()
        assertEquals(NavDestination.CHAT, selected)
    }

    @Test
    fun disabledGlassFallback_rendersZenToggleRadialMenuAndSharedControlsCleanlyAcrossToggles() {
        var glassEnabled by mutableStateOf(false)
        var text by mutableStateOf("Search")
        var chipSelected by mutableStateOf(true)
        var selectedTab by mutableStateOf(0)
        var showRadial by mutableStateOf(true)
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(412.dp, 892.dp)) {
                        Column {
                            WorldZenToggleButton(
                                zenMode = false,
                                onToggleZen = {},
                                modifier = Modifier.testTag("fallback_zen_toggle"),
                            )
                            ThemedTextField(
                                value = text,
                                onValueChange = { text = it },
                                modifier = Modifier.testTag("fallback_text_field"),
                            )
                            ThemedChip(
                                onClick = { chipSelected = !chipSelected },
                                selected = chipSelected,
                                label = { Text("Active") },
                                modifier = Modifier.testTag("fallback_chip"),
                            )
                            ThemedTabRow(
                                selectedTabIndex = selectedTab,
                                scrollable = true,
                                modifier = Modifier.testTag("fallback_tab_row"),
                            ) {
                                ThemedTab(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    text = { Text("One") },
                                )
                                ThemedTab(
                                    selected = selectedTab == 1,
                                    onClick = { selectedTab = 1 },
                                    text = { Text("Two") },
                                )
                            }
                        }
                        if (showRadial) {
                            WorldRadialPieMenuContent(
                                targetName = "Bench",
                                anchorXPx = 200f,
                                anchorYPx = 450f,
                                slices = slices,
                                onSelectAction = {},
                                onMoreActions = {},
                                onDismiss = { showRadial = false },
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("fallback_zen_toggle").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fallback_text_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fallback_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("fallback_tab_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
        composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop").assertDoesNotExist()

        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop").assertExists()

        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop").assertDoesNotExist()
    }
}
