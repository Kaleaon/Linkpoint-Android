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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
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
}
