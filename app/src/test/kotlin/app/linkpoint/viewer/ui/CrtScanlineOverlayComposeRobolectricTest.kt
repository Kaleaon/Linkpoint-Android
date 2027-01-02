package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CrtScanlineOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun crtScanlineOverlayHandlesEnabledDisabledAndZeroOrSubpixelBounds() {
        var enabled by mutableStateOf(true)
        var boxSizeDp by mutableStateOf(120.dp)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey("pipboy"),
                crtEffectsEnabled = enabled,
            ) {
                Box(modifier = Modifier.size(boxSizeDp)) {
                    CrtScanlineOverlay(enabled = enabled)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        // Zero-sized bounds must not allocate invalid ImageBitmap or radialGradient
        boxSizeDp = 0.dp
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        // Sub-pixel bounds must also remain safe
        boxSizeDp = 0.25.dp
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        // Disabled overlay returns early and omits the node
        enabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
    }

    @Test
    fun pipBoyConsoleShellSkipsCrtOverlayOnWorldDestinationAndShowsItOnNonWorldTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var crtEnabled by mutableStateOf(true)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "World",
                subtitle = "Connected",
                balance = "L$ 0",
                isWide = false,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDestination,
                onSelectDestination = { selectedDestination = it },
            )
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.byKey("pipboy"),
                crtEffectsEnabled = crtEnabled,
            ) {
                CompositionLocalProvider(LocalCrtEffectsEnabled provides crtEnabled) {
                    PipBoyConsoleShell(state) { Text("PipBoy body") }
                }
            }
        }

        // World viewport suppresses full-screen CRT overlay even when CRT is enabled
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

        // Non-World tabs keep CRT overlay active when enabled
        selectedDestination = NavDestination.CHAT
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertExists()

        // Disabling CRT (e.g. reduced motion or user toggle) hides overlay on non-World tabs too
        crtEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
    }

    @Test
    fun loginScreenMountsCrtScanlineOverlayAcrossFullRootBounds() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setLayout(LayoutPacks.PIP_BOY.key)
        host.setPalette("pipboy_green")
        var crtEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("pipboy_green"),
                layout = LayoutPacks.PIP_BOY,
                crtEffectsEnabled = crtEnabled,
            ) {
                CompositionLocalProvider(LocalCrtEffectsEnabled provides crtEnabled) {
                    Box(
                        modifier = Modifier
                            .size(width = 360.dp, height = 800.dp)
                            .testTag("pipboy_login_root_bounds"),
                    ) {
                        LoginScreen(host = host)
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val rootBounds = composeRule.onNodeWithTag("pipboy_login_root_bounds").getBoundsInRoot()
        val overlayBounds = composeRule
            .onNodeWithTag("pipboy_crt_scanline_overlay")
            .assertExists()
            .getBoundsInRoot()
        assertTrue(
            "Expected CrtScanlineOverlay ($overlayBounds) to span full root bounds ($rootBounds)",
            overlayBounds.left <= rootBounds.left + 0.5.dp &&
                overlayBounds.top <= rootBounds.top + 0.5.dp &&
                overlayBounds.right >= rootBounds.right - 0.5.dp &&
                overlayBounds.bottom >= rootBounds.bottom - 0.5.dp,
        )

        crtEnabled = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
    }
}
