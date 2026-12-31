package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.runBlocking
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
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalTopLeadingClearanceComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun orbitalLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }

    private fun intersects(
        a: DpRect,
        b: DpRect,
        tolerance: Dp = 1.dp,
    ): Boolean = a.left < b.right - tolerance &&
        a.right > b.left + tolerance &&
        a.top < b.bottom - tolerance &&
        a.bottom > b.top + tolerance

    private fun dispatchStatusBarInsets(
        view: View,
        statusTopDp: Float,
        navBottomDp: Float = 16f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(
                WindowInsetsCompat.Type.statusBars(),
                Insets.of(0, (statusTopDp * density).roundToInt(), 0, 0),
            )
            .setInsets(
                WindowInsetsCompat.Type.navigationBars(),
                Insets.of(0, 0, 0, (navBottomDp * density).roundToInt()),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view.rootView, insets)
    }

    private fun assertWideOrbitalHudViewportGeometry(
        viewportHeightDp: Dp,
        statusTopDp: Float = 24f,
        verifyTopCenterBanner: Boolean = false,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
        val previousMinimapVisible = host.miniMapState.value.visible
        val previousShowLagMeter = host.showLagMeter.value

        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
        var menuItemVerticalPaddingDp by mutableStateOf(0.dp)
        val snackbarHostState = SnackbarHostState()

        try {
            host.showAllHudClusters()
            host.setMiniMapVisible(true)
            host.setShowLagMeter(true)
            host.setHudTopEssentialsBarVisible(true)
            host.parcelAudio.setCustomMusicUrl("")
            if (verifyTopCenterBanner) {
                host.triggerMcpKillSwitch(McpKillSwitchSource.WORLD_HUD)
            }

            composeRule.setContent {
                hostView = LocalView.current
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    menuItemVerticalPaddingDp = LocalLinkpointDensity.current.menuItemVerticalPadding
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalShellTopOverlayInsetReporter provides { reportedTopInsetDp = it },
                            LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
                        ) {
                            LinkpointNavChromeShell(
                                navChrome = NavChrome.ORBITAL_HUD,
                                state = ShellChromeState(
                                    title = "World",
                                    subtitle = "Ahern (128, 128, 24)",
                                    balance = "L$ 4,250",
                                    isWide = true,
                                    isCompactHeight = false,
                                    snack = snackbarHostState,
                                    host = host,
                                    onOpenBalance = {},
                                    onOpenMyProfile = {},
                                    onOpenAppearance = {},
                                    onLogout = {},
                                    selectedDestination = NavDestination.WORLD,
                                    onSelectDestination = {},
                                    layout = orbitalLayout(),
                                ),
                            ) {
                                ShellBodyWithOverlayInsets(
                                    host = host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = viewportHeightDp,
                                ) {
                                    WorldScreenHudTestHost(host = host, selection = selection)
                                }
                            }
                        }
                        TopOverlayStack(
                            host = host,
                            privacyShield = PrivacyShieldState(screenshotNoticeVisible = true),
                            topChromeInsetDp = reportedTopInsetDp,
                            topLeadingClearance = reportedTopLeadingClearance,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }

            composeRule.runOnUiThread {
                dispatchStatusBarInsets(hostView, statusTopDp = statusTopDp)
            }
            composeRule.waitForIdle()

            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").assertIsDisplayed().getUnclippedBoundsInRoot()
            val zenBoundsNoAudio = composeRule.onNodeWithTag("world_zen_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
            val minimapBoundsNoAudio = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topEssentialsNoAudio = composeRule.onNodeWithTag("world_top_essentials_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topOverlayNoAudio = composeRule.onNodeWithTag("top_overlay_stack").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertEquals("Wide non-split Orbital must keep full-width reported top inset at 0.dp", 0.dp, reportedTopInsetDp)
            assertTrue("Top-leading clearance must be active", reportedTopLeadingClearance.isActive)

            val expectedTopEndTop = statusTopDp + menuItemVerticalPaddingDp.value
            assertEquals(
                "WorldZenToggleButton must align directly below status bar without canopy drop (no ParcelAudioBar)",
                expectedTopEndTop,
                zenBoundsNoAudio.top.value,
                2.5f,
            )
            assertTrue(
                "WorldMinimapHud (${minimapBoundsNoAudio.top}) must sit directly below top-end controls without canopy drop",
                minimapBoundsNoAudio.top.value >= zenBoundsNoAudio.bottom.value - 1f &&
                    minimapBoundsNoAudio.top.value <= zenBoundsNoAudio.bottom.value + 24f,
            )
            assertFalse(
                "TOP_ESSENTIALS ($topEssentialsNoAudio) must not intersect shell_orbital_canopy ($canopyBounds)",
                intersects(topEssentialsNoAudio, canopyBounds),
            )
            assertTrue(
                "TOP_ESSENTIALS top (${topEssentialsNoAudio.top}) must clear canopy bottom (${canopyBounds.bottom}) without double-counting status bar",
                topEssentialsNoAudio.top.value >= canopyBounds.bottom.value - 1f &&
                    topEssentialsNoAudio.top.value <= canopyBounds.bottom.value + menuItemVerticalPaddingDp.value + 8f,
            )
            assertFalse(
                "TopOverlayStack ($topOverlayNoAudio) must not intersect shell_orbital_canopy ($canopyBounds)",
                intersects(topOverlayNoAudio, canopyBounds),
            )

            // Activate ParcelAudioBar and confirm top-right controls + minimap stay anchored while top-start clears ParcelAudioBar.
            composeRule.runOnUiThread {
                host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-clearance.mp3")
            }
            composeRule.waitForIdle()

            val parcelAudioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val zenBoundsWithAudio = composeRule.onNodeWithTag("world_zen_toggle").assertIsDisplayed().getUnclippedBoundsInRoot()
            val minimapBoundsWithAudio = composeRule.onNodeWithTag("world_minimap_overlay").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topEssentialsWithAudio = composeRule.onNodeWithTag("world_top_essentials_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topOverlayWithAudio = composeRule.onNodeWithTag("top_overlay_stack").assertIsDisplayed().getUnclippedBoundsInRoot()

            assertEquals(
                "WorldZenToggleButton top must not drop when ParcelAudioBar activates",
                zenBoundsNoAudio.top.value,
                zenBoundsWithAudio.top.value,
                2f,
            )
            assertEquals(
                "WorldMinimapHud top must not drop when ParcelAudioBar activates",
                minimapBoundsNoAudio.top.value,
                minimapBoundsWithAudio.top.value,
                2f,
            )
            assertFalse(
                "ParcelAudioBar ($parcelAudioBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
                intersects(parcelAudioBounds, canopyBounds),
            )
            assertFalse(
                "TOP_ESSENTIALS ($topEssentialsWithAudio) must not intersect ParcelAudioBar ($parcelAudioBounds)",
                intersects(topEssentialsWithAudio, parcelAudioBounds),
            )
            assertTrue(
                "TOP_ESSENTIALS top (${topEssentialsWithAudio.top}) must clear ParcelAudioBar bottom (${parcelAudioBounds.bottom}) without double-counting status bar",
                topEssentialsWithAudio.top.value >= parcelAudioBounds.bottom.value - 1f &&
                    topEssentialsWithAudio.top.value <= parcelAudioBounds.bottom.value + menuItemVerticalPaddingDp.value + 8f,
            )
            assertFalse(
                "TopOverlayStack ($topOverlayWithAudio) must not intersect ParcelAudioBar ($parcelAudioBounds)",
                intersects(topOverlayWithAudio, parcelAudioBounds),
            )
        } finally {
            host.parcelAudio.setCustomMusicUrl("")
            host.setMiniMapVisible(previousMinimapVisible)
            host.setShowLagMeter(previousShowLagMeter)
            if (verifyTopCenterBanner) {
                host.resetMcpKillSwitch()
            }
        }
    }

    @Test
    fun wideOrbital960x600AlignsTopEndAndMinimapToStatusBarWhileClearingCanopyAndParcelAudio() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        assertWideOrbitalHudViewportGeometry(viewportHeightDp = 600.dp)
    }

    @Test
    fun wideOrbital1024x600AlignsTopEndAndClearsCanopyAndParcelAudio() {
        RuntimeEnvironment.setQualifiers("w1024dp-h600dp-land")
        assertWideOrbitalHudViewportGeometry(viewportHeightDp = 600.dp, verifyTopCenterBanner = true)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wideOrbital1280x800AlignsTopEndAndMinimapToStatusBarWithAndWithoutParcelAudio() {
        assertWideOrbitalHudViewportGeometry(viewportHeightDp = 800.dp)
    }

    @Test
    fun wideOrbital720x600CenteredOverlaysClearCanopyAndParcelAudio() {
        RuntimeEnvironment.setQualifiers("w720dp-h600dp-land")
        assertWideOrbitalHudViewportGeometry(viewportHeightDp = 600.dp)
    }
}
