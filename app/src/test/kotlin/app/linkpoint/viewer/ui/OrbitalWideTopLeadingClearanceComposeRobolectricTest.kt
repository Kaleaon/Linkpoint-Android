package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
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
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class OrbitalWideTopLeadingClearanceComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun orbitalLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }

    private fun dispatchInsets(
        view: View,
        statusTopDp: Float = 24f,
        navBottomDp: Float = 20f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(
                WindowInsetsCompat.Type.statusBars(),
                Insets.of(0, (statusTopDp * density).toInt(), 0, 0),
            )
            .setInsets(
                WindowInsetsCompat.Type.navigationBars(),
                Insets.of(0, 0, 0, (navBottomDp * density).toInt()),
            )
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun intersects(a: DpRect, b: DpRect): Boolean = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top

    private fun assertWideNonSplitOrbitalClearance(
        shellHeightDp: Dp,
        withParcelAudio: Boolean,
        expectCenteredOverlayIntersects: Boolean,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.onActivityStarted()
        try {
            if (withParcelAudio) {
                app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-wide-clearance.mp3")
            } else {
                app.host.parcelAudio.setCustomMusicUrl("")
            }
            assertWideNonSplitOrbitalClearanceWithStartedHost(
                app = app,
                shellHeightDp = shellHeightDp,
                withParcelAudio = withParcelAudio,
                expectCenteredOverlayIntersects = expectCenteredOverlayIntersects,
            )
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    private fun assertWideNonSplitOrbitalClearanceWithStartedHost(
        app: TestLinkpointApp,
        shellHeightDp: Dp,
        withParcelAudio: Boolean,
        expectCenteredOverlayIntersects: Boolean,
    ) {
        lateinit var hostView: View
        var reportedTopInsetDp by mutableStateOf(0.dp)
        var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
        var measuredTopOverlayInsetDp by mutableStateOf(0.dp)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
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
                                snack = remember { SnackbarHostState() },
                                host = app.host,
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
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = shellHeightDp,
                            ) {
                                val overlayInsets = LocalShellOverlayInsets.current
                                measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                val clearance = LocalShellTopLeadingClearance.current
                                val density = LocalDensity.current
                                val topSafeAreaDp = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
                                val unconsumedTopStartDp = clearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp)
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .worldHudOverlayInsetPadding(overlayInsets)
                                        .testTag("orbital_test_world_hud_host"),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(top = unconsumedTopStartDp)
                                            .size(48.dp)
                                            .testTag("orbital_test_top_start_cluster"),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(48.dp)
                                            .testTag("orbital_test_top_end_control"),
                                    )
                                }
                            }
                        }
                    }
                    TopOverlayStack(
                        host = app.host,
                        privacyShield = PrivacyShieldState(screenshotNoticeVisible = true),
                        topChromeInsetDp = reportedTopInsetDp,
                        topLeadingClearance = reportedTopLeadingClearance,
                        modifier = Modifier.align(Alignment.TopCenter),
                    )
                }
            }
        }

        val statusTopDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(view = hostView, statusTopDp = statusTopDp)
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        val hudHostBounds = composeRule.onNodeWithTag("orbital_test_world_hud_host").getUnclippedBoundsInRoot()
        val topStartBounds = composeRule.onNodeWithTag("orbital_test_top_start_cluster").getUnclippedBoundsInRoot()
        val topEndBounds = composeRule.onNodeWithTag("orbital_test_top_end_control").getUnclippedBoundsInRoot()
        val topOverlayBounds = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

        val expectedLeadingBottom = if (withParcelAudio) {
            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").getUnclippedBoundsInRoot()
            assertFalse(
                "ParcelAudioBar ($audioBounds) must not intersect canopy ($canopyBounds)",
                intersects(audioBounds, canopyBounds),
            )
            audioBounds.bottom.value
        } else {
            canopyBounds.bottom.value
        }

        assertEquals(0.dp, measuredTopOverlayInsetDp)
        assertEquals(0.dp, reportedTopInsetDp)
        assertTrue(reportedTopLeadingClearance.isActive)
        assertEquals(
            "World HUD host top must align directly to status bar ($statusTopDp dp)",
            statusTopDp,
            hudHostBounds.top.value,
            2f,
        )
        assertEquals(
            "Top-end HUD controls must align directly to status bar ($statusTopDp dp) with 0.dp extra canopy drop",
            statusTopDp,
            topEndBounds.top.value,
            2f,
        )
        assertTrue(
            "Top-start HUD cluster top (${topStartBounds.top}) must clear leading chrome bottom ($expectedLeadingBottom dp) without double-counting status bar",
            topStartBounds.top.value >= expectedLeadingBottom - 1f &&
                topStartBounds.top.value <= expectedLeadingBottom + 10f,
        )
        if (expectCenteredOverlayIntersects) {
            assertFalse(
                "TopOverlayStack ($topOverlayBounds) must not intersect shell_orbital_canopy ($canopyBounds)",
                intersects(topOverlayBounds, canopyBounds),
            )
            assertTrue(
                "Intersecting TopOverlayStack top (${topOverlayBounds.top}) must clear leading bottom ($expectedLeadingBottom dp)",
                topOverlayBounds.top.value >= expectedLeadingBottom - 1f,
            )
        }
    }

    @Test
    fun wide960x600_withoutParcelAudio_alignsTopEndToStatusBarAndClearsTopStart() {
        RuntimeEnvironment.setQualifiers("w960dp-h600dp-land")
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 600.dp,
            withParcelAudio = false,
            expectCenteredOverlayIntersects = true,
        )
    }

    @Test
    fun wide1024x600_withParcelAudio_alignsTopEndToStatusBarAndClearsTopStartAndCenteredOverlay() {
        RuntimeEnvironment.setQualifiers("w1024dp-h600dp-land")
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            expectCenteredOverlayIntersects = true,
        )
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun wide1280x800_withParcelAudio_alignsTopEndToStatusBarAndClearsTopStart() {
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 800.dp,
            withParcelAudio = true,
            expectCenteredOverlayIntersects = true,
        )
    }

    @Test
    fun wide720x600_withParcelAudio_centeredTopOverlayClearsLeadingCanopyAndAudio() {
        RuntimeEnvironment.setQualifiers("w720dp-h600dp-land")
        assertWideNonSplitOrbitalClearance(
            shellHeightDp = 600.dp,
            withParcelAudio = true,
            expectCenteredOverlayIntersects = true,
        )
    }
}
