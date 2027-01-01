package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.LinkpointNavChromeShell
import app.linkpoint.viewer.ui.NavDestination
import app.linkpoint.viewer.ui.ShellChromeState
import app.linkpoint.viewer.ui.VirtualTouchJoystick
import app.linkpoint.viewer.ui.WorldChatBar
import app.linkpoint.viewer.ui.WorldRadialPieMenuContent
import app.linkpoint.viewer.ui.WorldZenToggleButton
import app.linkpoint.viewer.ui.resolveJoystickContrastColors
import app.linkpoint.viewer.ui.resolveRadialPieSlices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Behavioral Robolectric Compose tests verifying that when [LocalGlassEffectsEnabled] is `false`,
 * [themedLiquidGlass], [liquidGlassSurface], chrome panels, [ThemedSurface], [ThemedCard],
 * [ParcelAudioBar], [ThemedHudChip], [WorldChatBar], and [LinkpointNavChromeShell]
 * (`NavChrome.LIQUID_GLASS`) render clean opaque `alpha = 1f` fills without specular sheen
 * gradients or translucent bleed-through, and redraw cleanly across runtime toggles (e.g. Battery
 * Saver or thermal throttling).
 */
@RunWith(RobolectricTestRunner::class)
class LiquidGlassDisabledFallbackRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        var chipClicks by mutableIntStateOf(0)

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
                                ThemedHudChip(
                                    label = "Sit",
                                    active = false,
                                    enabled = false,
                                    onClick = { chipClicks++ },
                                    modifier = Modifier.testTag("disabled_glass_disabled_hud_chip"),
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
        val _ = composeRule.onNodeWithTag("disabled_glass_disabled_hud_chip").assertIsDisplayed().assertIsNotEnabled()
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
        var selectedTab by mutableIntStateOf(0)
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

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun virtualTouchJoystick_drawsOpaqueBaseFillWhenFrostedGlassDisabled() {
        var glassEnabled by mutableStateOf(false)
        var expectedOpaqueBaseFill by mutableStateOf(Color.Unspecified)
        var idleOpaqueAlpha = 0f
        var pressedOpaqueAlpha = 0f
        var capturedView: View? = null
        val contrastingBackdrop = Color(0xFFFF00FF)

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                expectedOpaqueBaseFill = cs.surface.copy(alpha = 1f)
                idleOpaqueAlpha = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = lp,
                    isPressed = false,
                    isRunDetent = false,
                    opaqueBaseFill = true,
                ).baseFill.alpha
                pressedOpaqueAlpha = resolveJoystickContrastColors(
                    colorScheme = cs,
                    extra = lp,
                    isPressed = true,
                    isRunDetent = false,
                    opaqueBaseFill = true,
                ).baseFill.alpha
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(
                        modifier = Modifier
                            .size(180.dp)
                            .background(contrastingBackdrop),
                        contentAlignment = Alignment.Center,
                    ) {
                        VirtualTouchJoystick(
                            horizontalMode = JoystickHorizontalMode.TURN,
                            onStateChanged = {},
                            modifier = Modifier.testTag("disabled_glass_virtual_joystick"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals("Idle opaqueBaseFill must resolve to alpha = 1f", 1f, idleOpaqueAlpha, 0.001f)
        assertEquals("Pressed opaqueBaseFill must resolve to alpha = 1f", 1f, pressedOpaqueAlpha, 0.001f)
        composeRule.onNodeWithTag("virtual_touch_joystick_frosted_backdrop").assertDoesNotExist()

        val rootView = requireNotNull(capturedView)
        val expectedArgb = expectedOpaqueBaseFill.toArgb()
        val disabledBitmap = renderNodeToBitmap(rootView, "disabled_glass_virtual_joystick")
        try {
            // Sample along the 45-degree diagonal between runRingRadius (~0.255*dim) and outerRadius (0.46*dim),
            // away from cardinal direction ticks and the center knob.
            val sampleOffset = (disabledBitmap.width * 0.255f).roundToInt()
            val sampleX = disabledBitmap.width / 2 + sampleOffset
            val sampleY = disabledBitmap.height / 2 + sampleOffset
            val sampledPixel = disabledBitmap.getPixel(sampleX, sampleY)
            assertEquals(
                "VirtualTouchJoystick base fill must be opaque with zero backdrop bleed when glass is disabled",
                expectedArgb,
                sampledPixel,
            )
        } finally {
            disabledBitmap.recycle()
        }

        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("virtual_touch_joystick_frosted_backdrop").assertExists()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun worldRadialPieMenu_drawsOpaqueDisabledSlicesWhenFrostedGlassDisabled() {
        var expectedDisabledFill by mutableStateOf(Color.Unspecified)
        var capturedView: View? = null
        val contrastingBackdrop = Color(0xFFFF00FF)
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = true,
            sitBlockedByRlva = true,
        )

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                expectedDisabledFill = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 1f)
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(
                        modifier = Modifier
                            .size(412.dp, 892.dp)
                            .background(contrastingBackdrop),
                    ) {
                        WorldRadialPieMenuContent(
                            targetName = "Bench",
                            anchorXPx = 206f,
                            anchorYPx = 446f,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
        composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop").assertDoesNotExist()

        val bitmap = renderNodeToBitmap(requireNotNull(capturedView), "world_radial_ring")
        try {
            // Slice 0 (TOUCH, disabled via touchBlockedByRlva=true) spans -112.5 deg to -67.5 deg.
            // Sample at -104 deg and 80% of the radial band, well clear of the centered slice label.
            val cx = bitmap.width * 0.5f
            val cy = bitmap.height * 0.5f
            val outerR = bitmap.width * 0.5f
            val innerR = bitmap.width * (46f / 216f)
            val sampleR = innerR + (outerR - innerR) * 0.80f
            val sampleRad = -104.0 * PI / 180.0
            val sampleX = (cx + sampleR * cos(sampleRad)).roundToInt().coerceIn(0, bitmap.width - 1)
            val sampleY = (cy + sampleR * sin(sampleRad)).roundToInt().coerceIn(0, bitmap.height - 1)
            val sampledPixel = bitmap.getPixel(sampleX, sampleY)
            assertEquals(
                "Disabled radial slice must render opaque surfaceContainerLowest with zero backdrop bleed",
                expectedDisabledFill.toArgb(),
                sampledPixel,
            )
        } finally {
            bitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun themedSurfaceTile_withTranslucentContainerOverrideRendersOpaqueWhenGlassDisabled() {
        var backdropColor by mutableStateOf(Color(0xFF00FF00))
        var expectedOpaqueFill by mutableStateOf(Color.Unspecified)
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                val cs = MaterialTheme.colorScheme
                expectedOpaqueFill = cs.surfaceContainerLow.copy(alpha = 1f)
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(
                        modifier = Modifier
                            .size(180.dp)
                            .background(backdropColor),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                containerColor = cs.surfaceContainerLow.copy(alpha = 0.85f),
                                contentColor = cs.onSurfaceVariant,
                                modifier = Modifier
                                    .size(64.dp)
                                    .testTag("disabled_glass_translucent_override_tile"),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                            ThemedSurface(
                                role = ThemedSurfaceRole.TILE,
                                containerColor = cs.surfaceContainerLow.copy(alpha = 0.85f),
                                contentColor = cs.onSurfaceVariant,
                                tonalElevation = 0.dp,
                                modifier = Modifier
                                    .size(64.dp)
                                    .testTag("disabled_glass_translucent_override_flat_tile"),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val tileOverGreen = renderNodeToBitmap(rootView, "disabled_glass_translucent_override_tile")
        val flatTileOverGreen = renderNodeToBitmap(rootView, "disabled_glass_translucent_override_flat_tile")
        val greenCenterPixel = try {
            tileOverGreen.getPixel(tileOverGreen.width / 2, tileOverGreen.height / 2)
        } finally {
            tileOverGreen.recycle()
        }
        val flatCenterPixel = try {
            flatTileOverGreen.getPixel(flatTileOverGreen.width / 2, flatTileOverGreen.height / 2)
        } finally {
            flatTileOverGreen.recycle()
        }

        composeRule.runOnUiThread { backdropColor = Color(0xFFFF00FF) }
        composeRule.waitForIdle()
        val tileOverMagenta = renderNodeToBitmap(rootView, "disabled_glass_translucent_override_tile")
        val magentaCenterPixel = try {
            tileOverMagenta.getPixel(tileOverMagenta.width / 2, tileOverMagenta.height / 2)
        } finally {
            tileOverMagenta.recycle()
        }

        assertEquals(
            "ThemedSurface tile with translucent override must have zero backdrop bleed when glass is disabled",
            greenCenterPixel,
            magentaCenterPixel,
        )
        assertEquals(
            "Flat ThemedSurface tile with translucent override must match opaque alpha = 1f surfaceContainerLow",
            expectedOpaqueFill.toArgb(),
            flatCenterPixel,
        )
    }

    @Test
    fun frostedHudSurfaceAndToolPanelPropagateFrostedBackdropHostAndGateNestedChips() {
        var glassEnabled by mutableStateOf(true)
        var layoutPack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var rootHostFlag = true
        var hudSurfaceHostFlag = false
        var toolPanelHostFlag = false
        var hudChipClicks = 0
        var panelChipClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layoutPack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    rootHostFlag = LocalFrostedBackdropHost.current
                    Column(modifier = Modifier.padding(8.dp)) {
                        ThemedHudSurface(
                            modifier = Modifier.testTag("frosted_host_hud_surface"),
                        ) {
                            hudSurfaceHostFlag = LocalFrostedBackdropHost.current
                            ThemedHudChip(
                                label = "HUD Chip",
                                active = false,
                                onClick = { hudChipClicks++ },
                                modifier = Modifier.testTag("nested_hud_surface_chip"),
                            )
                        }
                        ThemedToolPanel(
                            title = "Actions",
                            modifier = Modifier.testTag("frosted_host_tool_panel"),
                        ) {
                            toolPanelHostFlag = LocalFrostedBackdropHost.current
                            ThemedHudChip(
                                label = "Panel Chip",
                                active = false,
                                onClick = { panelChipClicks++ },
                                modifier = Modifier.testTag("nested_tool_panel_chip"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Root composition must not default to frosted backdrop host", rootHostFlag)
        assertTrue("Frosted ThemedHudSurface must provide LocalFrostedBackdropHost = true", hudSurfaceHostFlag)
        assertTrue("Frosted ThemedToolPanel must provide LocalFrostedBackdropHost = true", toolPanelHostFlag)
        val _ = composeRule.onNodeWithTag("nested_hud_surface_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("nested_tool_panel_chip").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1, hudChipClicks)
        assertEquals(1, panelChipClicks)

        // When glass is disabled, frosted containers must not advertise LocalFrostedBackdropHost = true.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        assertFalse("ThemedHudSurface must not provide frosted host when glass is disabled", hudSurfaceHostFlag)
        assertFalse("ThemedToolPanel must not provide frosted host when glass is disabled", toolPanelHostFlag)

        // Non-frosted packs must never advertise LocalFrostedBackdropHost = true even with glass enabled.
        composeRule.runOnUiThread {
            glassEnabled = true
            layoutPack = LayoutPacks.M3_EXPRESSIVE
        }
        composeRule.waitForIdle()
        assertFalse("Non-frosted ThemedHudSurface must not provide frosted host", hudSurfaceHostFlag)
        assertFalse("Non-frosted ThemedToolPanel must not provide frosted host", toolPanelHostFlag)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun frostedThemedSurfaceAndCard_renderOpaqueWithoutTopSheenWhenGlassDisabledAndToggleCleanly() {
        var glassEnabled by mutableStateOf(false)
        var expectedSurfaceColor by mutableStateOf(Color.Unspecified)
        var expectedCardColor by mutableStateOf(Color.Unspecified)
        var capturedView: View? = null
        val contrastingBackdrop = Color(0xFFFF00FF)

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                val cs = MaterialTheme.colorScheme
                expectedSurfaceColor = cs.surfaceContainerLow.copy(alpha = 1f)
                expectedCardColor = cs.surfaceContainer.copy(alpha = 1f)
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(
                        modifier = Modifier
                            .size(180.dp)
                            .background(contrastingBackdrop),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            ThemedSurface(
                                shape = RectangleShape,
                                containerColor = expectedSurfaceColor,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                useDefaultBorder = false,
                                modifier = Modifier
                                    .size(width = 120.dp, height = 56.dp)
                                    .testTag("frosted_disabled_themed_surface"),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                            ThemedCard(
                                shape = RectangleShape,
                                containerColor = expectedCardColor,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                useDefaultBorder = false,
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier
                                    .size(width = 120.dp, height = 56.dp)
                                    .testTag("frosted_disabled_themed_card"),
                            ) {
                                Box(Modifier.fillMaxSize())
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val expectedSurfaceArgb = expectedSurfaceColor.toArgb()
        val expectedCardArgb = expectedCardColor.toArgb()

        fun assertOpaqueWithoutTopSheen(tag: String, expectedArgb: Int, phase: String) {
            val bitmap = renderNodeToBitmap(rootView, tag)
            try {
                val topRowPixel = bitmap.getPixel(bitmap.width / 2, 0)
                val centerPixel = bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
                assertEquals("$phase: $tag top row must match opaque container color without sheen", expectedArgb, topRowPixel)
                assertEquals("$phase: $tag center pixel must match opaque container color without bleed", expectedArgb, centerPixel)
            } finally {
                bitmap.recycle()
            }
        }

        // Disabled glass: uniform opaque container fill on top row and center (no 1dp top sheen strip).
        assertOpaqueWithoutTopSheen("frosted_disabled_themed_surface", expectedSurfaceArgb, "Initial disabled")
        assertOpaqueWithoutTopSheen("frosted_disabled_themed_card", expectedCardArgb, "Initial disabled")

        // Runtime toggle to enabled glass: frosted shader backdrop blends with contrasting magenta backdrop.
        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        val enabledSurface = renderNodeToBitmap(rootView, "frosted_disabled_themed_surface")
        try {
            val centerEnabled = enabledSurface.getPixel(enabledSurface.width / 2, enabledSurface.height / 2)
            assertNotEquals("Enabled frosted ThemedSurface must blend with backdrop", expectedSurfaceArgb, centerEnabled)
        } finally {
            enabledSurface.recycle()
        }
        val enabledCard = renderNodeToBitmap(rootView, "frosted_disabled_themed_card")
        try {
            val centerEnabled = enabledCard.getPixel(enabledCard.width / 2, enabledCard.height / 2)
            assertNotEquals("Enabled frosted ThemedCard must blend with backdrop", expectedCardArgb, centerEnabled)
        } finally {
            enabledCard.recycle()
        }

        // Runtime toggle back to disabled glass: clean snap-back with no stale sheen strip.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        assertOpaqueWithoutTopSheen("frosted_disabled_themed_surface", expectedSurfaceArgb, "Re-disabled")
        assertOpaqueWithoutTopSheen("frosted_disabled_themed_card", expectedCardArgb, "Re-disabled")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun frostedParcelAudioBar_rendersOpaqueWithoutTopSheenWhenGlassDisabledAndTogglesCleanly() {
        var glassEnabled by mutableStateOf(false)
        var expectedContainerColor by mutableStateOf(Color.Unspecified)
        var capturedView: View? = null
        val contrastingBackdrop = Color(0xFFFF00FF)

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.LIQUID_GLASS.copy(borderWidth = 0.dp),
            ) {
                expectedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 1f)
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(
                        modifier = Modifier
                            .size(width = 360.dp, height = 120.dp)
                            .background(contrastingBackdrop),
                        contentAlignment = Alignment.Center,
                    ) {
                        ParcelAudioBarContent(
                            audioState = ParcelAudioState(
                                activeMusicUrl = "https://radio.example.com/live",
                                music = StreamStatus.IDLE,
                            ),
                            audioSettings = AudioSettings(musicOn = true, musicVolume = 0.5f),
                            compact = true,
                            initialExpanded = false,
                            onPrimaryAction = {},
                            onToggleMusicMute = {},
                            onVolumeChange = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val expectedArgb = expectedContainerColor.toArgb()

        fun assertParcelAudioBarOpaque(phase: String) {
            val bitmap = renderNodeToBitmap(rootView, "parcel_audio_bar")
            try {
                // Sample near the left padding strip (x = 2px) where no text or icon is painted,
                // verifying both the top pixel row (y = 0) and vertical center (y = height / 2).
                val topRowPixel = bitmap.getPixel(2, 0)
                val centerPixel = bitmap.getPixel(2, bitmap.height / 2)
                assertEquals("$phase: ParcelAudioBar top row must match opaque container color without sheen", expectedArgb, topRowPixel)
                assertEquals("$phase: ParcelAudioBar center pixel must match opaque container color without bleed", expectedArgb, centerPixel)
            } finally {
                bitmap.recycle()
            }
        }

        // Disabled glass: uniform opaque container fill on top row and center (no duplicated 1dp sheen).
        assertParcelAudioBarOpaque("Initial disabled")

        // Runtime toggle to enabled glass: frosted shader backdrop renders over the contrasting backdrop.
        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        val enabledBitmap = renderNodeToBitmap(rootView, "parcel_audio_bar")
        try {
            val centerEnabled = enabledBitmap.getPixel(2, enabledBitmap.height / 2)
            assertNotEquals("Enabled frosted ParcelAudioBar must blend with backdrop", expectedArgb, centerEnabled)
        } finally {
            enabledBitmap.recycle()
        }

        // Runtime toggle back to disabled glass: clean snap-back with no stale top sheen strip.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        assertParcelAudioBarOpaque("Re-disabled")
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun themedSurfaceTreatment_nonShaderFrostedRetainsTopSheenOnlyWhenGlassEnabled() {
        var glassEnabled by mutableStateOf(false)
        val baseColor = Color(0xFF223344)
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                val cs = MaterialTheme.colorScheme
                val lp = LocalLinkpoint.current
                Box(
                    modifier = Modifier
                        .size(width = 120.dp, height = 48.dp)
                        .background(baseColor)
                        .themedSurfaceTreatment(
                            surfaceTreatment = SurfaceTreatment.FROSTED,
                            resolvedContainer = baseColor,
                            isLight = lp.isLight,
                            colorScheme = cs,
                            cornerRadius = 0.dp,
                            bevelThickness = 0.dp,
                            glassEnabled = glassEnabled,
                            useShaderBackdrop = false,
                        )
                        .testTag("non_shader_frosted_surface"),
                )
            }
        }

        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)
        val baseArgb = baseColor.toArgb()

        // Disabled glass: no 1dp top sheen fallback.
        val disabledBitmap = renderNodeToBitmap(rootView, "non_shader_frosted_surface")
        try {
            assertEquals("Disabled non-shader frosted top row must omit sheen", baseArgb, disabledBitmap.getPixel(disabledBitmap.width / 2, 0))
            assertEquals("Disabled non-shader frosted center must match base color", baseArgb, disabledBitmap.getPixel(disabledBitmap.width / 2, disabledBitmap.height / 2))
        } finally {
            disabledBitmap.recycle()
        }

        // Enabled glass (non-shader fallback): retains 1dp top highlight sheen while keeping center untouched.
        composeRule.runOnUiThread { glassEnabled = true }
        composeRule.waitForIdle()
        val enabledBitmap = renderNodeToBitmap(rootView, "non_shader_frosted_surface")
        try {
            assertNotEquals("Enabled non-shader frosted top row must draw 1dp fallback sheen", baseArgb, enabledBitmap.getPixel(enabledBitmap.width / 2, 0))
            assertEquals("Enabled non-shader frosted center must remain base color", baseArgb, enabledBitmap.getPixel(enabledBitmap.width / 2, enabledBitmap.height / 2))
        } finally {
            enabledBitmap.recycle()
        }

        // Re-disabled glass: top sheen disappears cleanly.
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val reDisabledBitmap = renderNodeToBitmap(rootView, "non_shader_frosted_surface")
        try {
            assertEquals("Re-disabled non-shader frosted top row must omit sheen", baseArgb, reDisabledBitmap.getPixel(reDisabledBitmap.width / 2, 0))
        } finally {
            reDisabledBitmap.recycle()
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun liquidGlassSurface_disabledFallbackKeepsEffectiveOverlayTintAndMatchesBaseTintWithoutOverlay() {
        val baseTint = Color(0xC2223344)
        val overlayColor = Color(0xFF00D4FF)
        val overlayOpacity = 0.35f
        val overlayBlendMode = "screen"
        val expectedOverlayOpaque = applyLiquidGlassOverlayTint(
            tint = baseTint,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        ).copy(alpha = 1f)
        val expectedBaseOpaque = baseTint.copy(alpha = 1f)
        assertNotEquals(
            "Test setup must produce a distinct overlay-tinted fill",
            expectedBaseOpaque.toArgb(),
            expectedOverlayOpaque.toArgb(),
        )

        val contrastingBackdrop = Color(0xFFFF00FF)
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            Box(
                modifier = Modifier
                    .size(width = 240.dp, height = 160.dp)
                    .background(contrastingBackdrop),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(width = 120.dp, height = 56.dp)
                            .liquidGlassSurface(
                                tint = baseTint,
                                accent = Color(0xFF3399FF),
                                highlight = Color.White,
                                cornerRadius = 12.dp,
                                glassEnabled = false,
                                borderColor = Color(0xFF8899AA),
                                overlayColor = overlayColor,
                                overlayOpacity = overlayOpacity,
                                overlayBlendMode = overlayBlendMode,
                            )
                            .testTag("disabled_glass_with_overlay"),
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 120.dp, height = 56.dp)
                            .liquidGlassSurface(
                                tint = baseTint,
                                accent = Color(0xFF3399FF),
                                highlight = Color.White,
                                cornerRadius = 12.dp,
                                glassEnabled = false,
                                borderColor = Color(0xFF8899AA),
                                overlayColor = Color.Unspecified,
                                overlayOpacity = 0f,
                                overlayBlendMode = null,
                            )
                            .testTag("disabled_glass_without_overlay"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val rootView = requireNotNull(capturedView)

        val overlayBitmap = renderNodeToBitmap(rootView, "disabled_glass_with_overlay")
        try {
            val topInterior = overlayBitmap.getPixel(overlayBitmap.width / 2, overlayBitmap.height / 4)
            val centerInterior = overlayBitmap.getPixel(overlayBitmap.width / 2, overlayBitmap.height / 2)
            assertEquals("Disabled overlay surface top interior must match effectiveTint.copy(alpha = 1f)", expectedOverlayOpaque.toArgb(), topInterior)
            assertEquals("Disabled overlay surface center must match effectiveTint.copy(alpha = 1f)", expectedOverlayOpaque.toArgb(), centerInterior)
        } finally {
            overlayBitmap.recycle()
        }

        val plainBitmap = renderNodeToBitmap(rootView, "disabled_glass_without_overlay")
        try {
            val topInterior = plainBitmap.getPixel(plainBitmap.width / 2, plainBitmap.height / 4)
            val centerInterior = plainBitmap.getPixel(plainBitmap.width / 2, plainBitmap.height / 2)
            assertEquals("Disabled non-overlay surface top interior must match tint.copy(alpha = 1f)", expectedBaseOpaque.toArgb(), topInterior)
            assertEquals("Disabled non-overlay surface center must match tint.copy(alpha = 1f)", expectedBaseOpaque.toArgb(), centerInterior)
        } finally {
            plainBitmap.recycle()
        }
    }
}
