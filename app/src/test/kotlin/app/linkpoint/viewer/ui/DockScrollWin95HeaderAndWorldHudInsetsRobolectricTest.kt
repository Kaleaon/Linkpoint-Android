package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalWorldSnackbarBottomClearanceState
import app.linkpoint.viewer.ui.components.WorldSnackbarBottomClearanceState
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarWorldBottomClearanceDp
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * End-to-end behavioral tests verifying:
 * 1. Win95ClassicShell leading width reservation and large-font compaction on 360-412dp phones.
 * 2. Shared World snackbar bottom-clearance inset above WorldChatBar without IME double-counting.
 * 3. Side toolbar rail clearances in WorldInlineSubViewOverlayHost on 360dp and 412dp phones.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DockScrollWin95HeaderAndWorldHudInsetsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeShellState(
        packKey: String,
        viewportWidthDp: Dp,
        isCompactHeight: Boolean = false,
        snack: SnackbarHostState = SnackbarHostState(),
        selectedDestination: NavDestination = NavDestination.CHAT,
    ): ShellChromeState = ShellChromeState(
        title = "Ahern Welcome Hub",
        subtitle = "128, 128, 25",
        balance = "L$1,250",
        isWide = false,
        isCompactHeight = isCompactHeight,
        viewportWidthDp = viewportWidthDp,
        isUltraCompactWidth = false,
        snack = snack,
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selectedDestination,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
        packGeometry = LpLayoutModel.geometryFor(packKey),
    )

    @Test
    fun shouldCompactWin95TwoRowHeader_compactsOnlyPortraitAtLargeFontScale() {
        assertFalse(shouldCompactWin95TwoRowHeader(effectiveFontScale = 1.0f, isWide = false))
        assertFalse(shouldCompactWin95TwoRowHeader(effectiveFontScale = 1.3f, isWide = false))
        assertTrue(shouldCompactWin95TwoRowHeader(effectiveFontScale = 1.5f, isWide = false))
        assertTrue(shouldCompactWin95TwoRowHeader(effectiveFontScale = 2.0f, isWide = false))
        assertFalse(shouldCompactWin95TwoRowHeader(effectiveFontScale = 2.0f, isWide = true))
        assertFalse(shouldCompactWin95TwoRowHeader(effectiveFontScale = Float.NaN, isWide = false))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun win95ClassicShell_360dpPortraitFoldsBalanceAndPreservesFour48dpMenuTriggers() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        RuntimeEnvironment.setFontScale(1.0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("win95_classic"), layout = LayoutPacks.byKey("win95")) {
                Box(Modifier.size(width = 360.dp, height = 780.dp)) {
                    Win95ClassicShell(
                        state = makeShellState(packKey = "win95", viewportWidthDp = 360.dp),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Balance pill must fold into overflow so the menu bar gets >= 204dp
        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()

        val menuBarBounds = composeRule.onNodeWithTag("win95_menu_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Win95MenuBarStrip width (${menuBarBounds.width}) >= 204.dp on 360dp phone",
            menuBarBounds.width >= 204.dp,
        )

        listOf("win95_menu_file", "win95_menu_view", "win95_menu_world", "win95_menu_help").forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            node.assertIsDisplayed()
            node.assertWidthIsAtLeast(48.dp)
            node.assertHeightIsAtLeast(48.dp)
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue(
                "Expected $tag right (${bounds.right}) <= menu bar right (${menuBarBounds.right})",
                bounds.right <= menuBarBounds.right + 0.5.dp,
            )
        }
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun win95ClassicShell_412dpPortraitAt200FontScaleCompactsTopChromeAndPreservesMenuTriggers() {
        val host = testHost()
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        RuntimeEnvironment.setFontScale(2.0f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("win95_classic"), layout = LayoutPacks.byKey("win95")) {
                Box(Modifier.size(width = 412.dp, height = 892.dp)) {
                    Win95ClassicShell(
                        state = makeShellState(packKey = "win95", viewportWidthDp = 412.dp),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
        val topBarBounds = composeRule.onNodeWithTag("shell_win95_top_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compacted Win95 top bar height (${topBarBounds.height}) < 120.dp at 2.0x font scale",
            topBarBounds.height < 120.dp,
        )

        listOf("win95_menu_file", "win95_menu_view", "win95_menu_world", "win95_menu_help").forEach { tag ->
            val node = composeRule.onNodeWithTag(tag)
            node.assertIsDisplayed()
            node.assertWidthIsAtLeast(48.dp)
            node.assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun resolveLinkpointSnackbarWorldBottomClearanceDp_preservesChatBarClearanceOnImeAndZeroesOnTabletop() {
        assertEquals(
            62.dp,
            resolveLinkpointSnackbarWorldBottomClearanceDp(
                reportedWorldBottomClearanceDp = 62.dp,
                imeBottomInsetPx = 0,
                isTabletopConstrained = false,
            ),
        )
        assertEquals(
            62.dp,
            resolveLinkpointSnackbarWorldBottomClearanceDp(
                reportedWorldBottomClearanceDp = 62.dp,
                imeBottomInsetPx = 600,
                isTabletopConstrained = false,
            ),
        )
        assertEquals(
            46.dp,
            resolveLinkpointSnackbarWorldBottomClearanceDp(
                reportedWorldBottomClearanceDp = 62.dp,
                imeBottomInsetPx = 600,
                isTabletopConstrained = false,
                appliedNavigationBarBottomPaddingDp = 16.dp,
            ),
        )
        assertEquals(
            0.dp,
            resolveLinkpointSnackbarWorldBottomClearanceDp(
                reportedWorldBottomClearanceDp = 62.dp,
                imeBottomInsetPx = 0,
                isTabletopConstrained = true,
            ),
        )
        assertEquals(
            0.dp,
            resolveLinkpointSnackbarWorldBottomClearanceDp(
                reportedWorldBottomClearanceDp = 62.dp,
                imeBottomInsetPx = 600,
                isTabletopConstrained = true,
            ),
        )
        assertEquals(
            0.dp,
            resolveLinkpointSnackbarWorldBottomClearanceDp(
                reportedWorldBottomClearanceDp = (-12).dp,
                imeBottomInsetPx = 0,
                isTabletopConstrained = false,
            ),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun linkpointSnackbarHost_clearsWorldChatBarWhenImeInsetsAreOpen() {
        val snack = SnackbarHostState()
        val clearanceState = WorldSnackbarBottomClearanceState().apply {
            clearanceDp = 62.dp
        }
        val simulatedImeHeight = 220.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalWorldSnackbarBottomClearanceState provides clearanceState,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 780.dp)) {
                        // Simulated WorldChatBar seated above the open IME (220dp IME + 6dp spacing + 56dp height)
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = simulatedImeHeight + 6.dp)
                                .height(56.dp)
                                .width(240.dp)
                                .testTag("simulated_ime_world_chat_bar"),
                        )
                        app.linkpoint.viewer.ui.components.LinkpointSnackbarHost(
                            hostState = snack,
                            windowInsets = androidx.compose.foundation.layout.WindowInsets(bottom = simulatedImeHeight),
                            applyWorldBottomClearance = true,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                        LaunchedEffect(Unit) {
                            val _ = snack.showSnackbar(
                                message = "Saved chat log",
                                duration = SnackbarDuration.Indefinite,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chatBarBounds = composeRule.onNodeWithTag("simulated_ime_world_chat_bar").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected snackbar bottom (${snackbarBounds.bottom}) <= WorldChatBar top (${chatBarBounds.top}) while IME is open",
            snackbarBounds.bottom <= chatBarBounds.top + 0.5.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun shellScaffoldFrame_snackbarClearsWorldChatBarWithZeroOverlap() {
        val snack = SnackbarHostState()
        val clearanceState = WorldSnackbarBottomClearanceState().apply {
            clearanceDp = 62.dp
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalWorldSnackbarBottomClearanceState provides clearanceState,
                ) {
                    Box(Modifier.size(width = 360.dp, height = 780.dp)) {
                        ShellScaffoldFrame(
                            state = makeShellState(
                                packKey = LayoutPacks.DEFAULT.key,
                                viewportWidthDp = 360.dp,
                                snack = snack,
                                selectedDestination = NavDestination.WORLD,
                            ),
                        ) {
                            Box(Modifier.fillMaxSize()) {
                                // Simulated WorldChatBar occupying bottom 62dp (6dp margin + 56dp height)
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(bottom = 6.dp)
                                        .height(56.dp)
                                        .width(240.dp)
                                        .testTag("simulated_world_chat_bar"),
                                )
                            }
                        }
                        LaunchedEffect(Unit) {
                            val _ = snack.showSnackbar(
                                message = "Teleport complete",
                                duration = SnackbarDuration.Indefinite,
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chatBarBounds = composeRule.onNodeWithTag("simulated_world_chat_bar").getUnclippedBoundsInRoot()
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected snackbar bottom (${snackbarBounds.bottom}) <= WorldChatBar top (${chatBarBounds.top})",
            snackbarBounds.bottom <= chatBarBounds.top + 0.5.dp,
        )
    }

    @Test
    fun computeWorldInlineSubViewHorizontalPadding_respectsSideRailsDrawerAndBookPosture() {
        // Flat posture with active 68dp left and right side toolbar rails
        val (flatStart, flatEnd) = computeWorldInlineSubViewHorizontalPadding(
            baseHorizontalPad = 12.dp,
            sideToolbarStartClearance = 68.dp,
            sideToolbarEndClearance = 68.dp,
            trailingDrawerClearance = 0.dp,
            isBookConstrained = false,
        )
        assertEquals(68.dp, flatStart)
        assertEquals(68.dp, flatEnd)

        // Flat posture with trailing drawer larger than right side toolbar rail
        val (drawerStart, drawerEnd) = computeWorldInlineSubViewHorizontalPadding(
            baseHorizontalPad = 12.dp,
            sideToolbarStartClearance = 68.dp,
            sideToolbarEndClearance = 68.dp,
            trailingDrawerClearance = 220.dp,
            isBookConstrained = false,
        )
        assertEquals(68.dp, drawerStart)
        assertEquals(220.dp, drawerEnd)

        // Book posture omits start side-toolbar rail & trailing drawer while keeping end rail clearance
        val (bookStart, bookEnd) = computeWorldInlineSubViewHorizontalPadding(
            baseHorizontalPad = 12.dp,
            sideToolbarStartClearance = 68.dp,
            sideToolbarEndClearance = 68.dp,
            trailingDrawerClearance = 220.dp,
            isBookConstrained = true,
        )
        assertEquals(12.dp, bookStart)
        assertEquals(68.dp, bookEnd)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun worldInlineSubViewOverlay_clearsActive68dpSideToolbarRailsOn360dpPhone() {
        val (startPad, endPad) = computeWorldInlineSubViewHorizontalPadding(
            baseHorizontalPad = 12.dp,
            sideToolbarStartClearance = 68.dp,
            sideToolbarEndClearance = 68.dp,
            trailingDrawerClearance = 0.dp,
            isBookConstrained = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(Modifier.size(width = 360.dp, height = 780.dp)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .width(68.dp)
                            .height(240.dp)
                            .testTag("simulated_left_rail"),
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .width(68.dp)
                            .height(240.dp)
                            .testTag("simulated_right_rail"),
                    )
                    WorldInlineSubViewOverlay(
                        worldSubView = "cam",
                        camMode = CameraMode.ORBIT,
                        drawDistanceMeters = 128f,
                        qualityPreset = GraphicsPreset.MID,
                        frameRateCap = FrameRateCap.AUTO,
                        shadowDetail = 1,
                        batterySaverEnabled = false,
                        onSelectSubView = {},
                        onSnapFront = {},
                        onSelectOrbit = {},
                        onSelectMouselook = {},
                        onCycleDrawDistance = {},
                        onCycleQuality = {},
                        onCycleFrameRateCap = {},
                        onCycleShadowDetail = {},
                        onToggleBatterySaver = {},
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = startPad, end = endPad, bottom = 72.dp),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val leftRail = composeRule.onNodeWithTag("simulated_left_rail").getUnclippedBoundsInRoot()
        val rightRail = composeRule.onNodeWithTag("simulated_right_rail").getUnclippedBoundsInRoot()
        val inlineOverlay = composeRule.onNodeWithTag("world_inline_subview_overlay").getUnclippedBoundsInRoot()

        assertTrue(
            "Expected inline overlay left (${inlineOverlay.left}) >= left rail right (${leftRail.right})",
            inlineOverlay.left >= leftRail.right - 0.5.dp,
        )
        assertTrue(
            "Expected inline overlay right (${inlineOverlay.right}) <= right rail left (${rightRail.left})",
            inlineOverlay.right <= rightRail.left + 0.5.dp,
        )
        assertTrue(
            "Expected inline overlay width (${inlineOverlay.width}) <= 224.dp between 68dp rails on 360dp phone",
            inlineOverlay.width <= 224.5.dp,
        )
    }
}
