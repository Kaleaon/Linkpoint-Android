package app.linkpoint.viewer.ui

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrbitalHudShellOverlayComposeRobolectricPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val managedScopes = ArrayList<CoroutineScope>()

    @After
    fun tearDownManagedScopes() {
        managedScopes.forEach { it.cancel() }
        managedScopes.clear()
    }

    @get:Rule
    val composeRule = createComposeRule()

    private fun orbitalLayout() = LayoutPacks.ALL.first { it.navChrome == NavChrome.ORBITAL_HUD }

    private fun dispatchInsets(
        view: View,
        statusTopDp: Float = 0f,
        navBottomDp: Float = 0f,
        cutoutLeftDp: Float = 0f,
        cutoutTopDp: Float = 0f,
        cutoutRightDp: Float = 0f,
        cutoutBottomDp: Float = 0f,
        imeBottomDp: Float = 0f,
    ) {
        val density = view.resources.displayMetrics.density
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (statusTopDp * density).toInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, (navBottomDp * density).toInt()))
            .setInsets(WindowInsetsCompat.Type.captionBar(), Insets.of(0, 0, 0, 0))
            .setInsets(
                WindowInsetsCompat.Type.displayCutout(),
                Insets.of(
                    (cutoutLeftDp * density).toInt(),
                    (cutoutTopDp * density).toInt(),
                    (cutoutRightDp * density).toInt(),
                    (cutoutBottomDp * density).toInt(),
                ),
            )
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (imeBottomDp * density).toInt()))
            .build()
        val _ = ViewCompat.dispatchApplyWindowInsets(view, insets)
    }

    private fun intersects(a: DpRect, b: DpRect, toleranceDp: Float = 1f): Boolean {
        val overlapX = minOf(a.right.value, b.right.value) - maxOf(a.left.value, b.left.value)
        val overlapY = minOf(a.bottom.value, b.bottom.value) - maxOf(a.top.value, b.top.value)
        return overlapX > toleranceDp && overlapY > toleranceDp
    }

    private fun samplePresentationState() = ExternalPresentationState(
        availableDisplays = listOf(
            ExternalPresentationDisplay(
                displayId = 1,
                name = "External Display",
                widthPx = 1920,
                heightPx = 1080,
                refreshRateHz = 60f,
            ),
        ),
        theaterModeEnabled = true,
        activeDisplayId = 1,
        activeDisplayName = "External Display",
        activeDisplayWidthPx = 1920,
        activeDisplayHeightPx = 1080,
        externalSurfaceReady = true,
    )

    @Test
    fun worldTouchCockpitAndLoupeClearLiquidGlassChromeInLandscape() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        lateinit var hostView: View
        var measuredOverlayInsets by mutableStateOf(PaddingValues(0.dp))
        var measuredTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)
        var reticleX by mutableStateOf(12f)

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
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
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    measuredOverlayInsets = LocalShellOverlayInsets.current
                    measuredTopCenterClearance = LocalShellTopCenterClearance.current
                    Box(Modifier.fillMaxSize()) {
                        WorldTouchCockpit(
                            presentationState = samplePresentationState(),
                            cameraRig = remember { CameraRig() },
                            bodyYawRadiansProvider = { 0f },
                            onToggleShowWornHuds = {},
                            onExitTheaterMode = {},
                            chatContent = { Text("Chat") },
                            radarContent = { Text("Radar") },
                            inventoryContent = { Text("Inventory") },
                            phototoolsContent = { Text("Phototools") },
                            driveState = TouchCockpitDriveState(isConnected = true, isSeated = true),
                            modifier = Modifier
                                .fillMaxSize()
                                .worldHudOverlayInsetPadding(LocalShellOverlayInsets.current),
                        )
                        HudPrecisionLoupeOverlay(
                            snapshotBitmap = null,
                            reticleX = reticleX,
                            reticleY = 16f,
                            pinOnRelease = false,
                            onTogglePinOnRelease = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
        }

        val statusTopDp = 24f
        val navBottomDp = 20f
        val cutoutLeftDp = 32f
        val cutoutRightDp = 16f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = statusTopDp,
                navBottomDp = navBottomDp,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val railBounds = composeRule.onNodeWithTag("shell_liquid_glass_rail").getUnclippedBoundsInRoot()
        val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").getUnclippedBoundsInRoot()
        val cockpitBounds = composeRule.onNodeWithTag("world_touch_cockpit").getUnclippedBoundsInRoot()
        val loupeGroupBounds = composeRule.onNodeWithTag("world_hud_loupe_lens_group").getUnclippedBoundsInRoot()
        val loupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()

        assertEquals(
            "Wide non-split Liquid Glass World screen must publish 0.dp full-width top overlay inset",
            0f,
            measuredOverlayInsets.calculateTopPadding().value,
            0.5f,
        )
        assertTrue(
            "Wide non-split Liquid Glass World screen must publish active top-center clearance ($measuredTopCenterClearance)",
            measuredTopCenterClearance.isActive,
        )
        assertEquals(topBarBounds.bottom.value, measuredTopCenterClearance.heightDp.value, 8f)
        assertTrue(
            "Landscape LiquidGlass cockpit ($cockpitBounds) must not intersect rail ($railBounds)",
            !intersects(cockpitBounds, railBounds) && cockpitBounds.left.value >= railBounds.right.value - 1f,
        )
        assertTrue(
            "Landscape LiquidGlass cockpit ($cockpitBounds) must not intersect topbar ($topBarBounds)",
            !intersects(cockpitBounds, topBarBounds) && cockpitBounds.top.value >= topBarBounds.bottom.value - 1f,
        )
        assertEquals(
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value,
            cockpitBounds.left.value,
            2f,
        )
        assertEquals(measuredTopCenterClearance.heightDp.value, cockpitBounds.top.value, 2f)
        assertEquals(1024f - cutoutRightDp, cockpitBounds.right.value, 2f)
        assertEquals(768f - navBottomDp, cockpitBounds.bottom.value, 2f)

        assertTrue(
            "Corner loupe ($loupeCircleBounds) must not intersect rail ($railBounds) or topbar ($topBarBounds)",
            !intersects(loupeCircleBounds, railBounds) && !intersects(loupeCircleBounds, topBarBounds),
        )
        assertEquals(
            measuredOverlayInsets.calculateStartPadding(LayoutDirection.Ltr).value + 12f,
            loupeGroupBounds.left.value,
            2f,
        )
        // With reticleY=16dp and 0.dp full-width top inset, loupe flips below finger to
        // centerY = 16 + 96 = 112dp (top = 112 - 72 = 40dp), well above topBarBounds.bottom.
        assertEquals(40f, loupeCircleBounds.top.value, 2f)
        assertTrue(
            "Corner loupe (${loupeCircleBounds.top}) must sit above centered topbar bottom (${topBarBounds.bottom})",
            loupeCircleBounds.top.value < topBarBounds.bottom.value,
        )

        // Move reticle into the centered canopy span and verify the loupe clamps below the topbar.
        composeRule.runOnUiThread {
            reticleX = (topBarBounds.left.value + topBarBounds.right.value) * 0.5f * hostView.resources.displayMetrics.density
        }
        composeRule.waitForIdle()
        val centeredLoupeCircleBounds = composeRule.onNodeWithTag("world_hud_loupe_circle").getUnclippedBoundsInRoot()
        assertTrue(
            "Top-center loupe ($centeredLoupeCircleBounds) must clear Liquid Glass topbar ($topBarBounds)",
            !intersects(centeredLoupeCircleBounds, topBarBounds) &&
                centeredLoupeCircleBounds.top.value >= topBarBounds.bottom.value - 1f,
        )
    }

    @Test
    fun liquidGlassWideWorld1024x768TopCornersReclaimSpaceAndClearCenteredCanopyAndAudioInLtrAndRtl() {
        verifyLiquidGlassWideWorldTopCornersAndAudio(qualifiers = "w1024dp-h768dp-land", shellHeight = 768.dp)
    }

    @Test
    fun liquidGlassWideWorld1280x800TopCornersReclaimSpaceAndClearCenteredCanopyAndAudioInLtrAndRtl() {
        verifyLiquidGlassWideWorldTopCornersAndAudio(qualifiers = "w1280dp-h800dp-land", shellHeight = 800.dp)
    }

    private fun verifyLiquidGlassWideWorldTopCornersAndAudio(qualifiers: String, shellHeight: Dp) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-glass-wide.mp3")
            lateinit var hostView: View
            var activeDir by mutableStateOf(LayoutDirection.Ltr)
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var reportedTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)
            var measuredWorldTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                CompositionLocalProvider(LocalLayoutDirection provides activeDir) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                        Box(Modifier.fillMaxSize()) {
                            CompositionLocalProvider(
                                LocalShellTopCenterClearanceReporter provides { reportedTopCenterClearance = it },
                            ) {
                                LiquidGlassShell(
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
                                        layout = LayoutPacks.LIQUID_GLASS,
                                    ),
                                ) {
                                    ShellBodyWithOverlayInsets(
                                        host = app.host,
                                        destination = NavDestination.WORLD,
                                        shellHeight = shellHeight,
                                    ) {
                                        val overlayInsets = LocalShellOverlayInsets.current
                                        measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                        measuredWorldTopCenterClearance = LocalShellTopCenterClearance.current
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .worldHudOverlayInsetPadding(overlayInsets),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopStart)
                                                    .size(48.dp)
                                                    .testTag("lg_test_top_start_hud"),
                                            )
                                            Box(
                                                modifier = Modifier
                                                    .align(Alignment.TopEnd)
                                                    .size(48.dp)
                                                    .testTag("lg_test_top_end_hud"),
                                            )
                                        }
                                    }
                                }
                            }
                            TopOverlayStack(
                                host = app.host,
                                privacyShield = PrivacyShieldState(),
                                topCenterClearance = reportedTopCenterClearance,
                                regionRestartStateOverride = RegionRestartState(
                                    regionName = "Ahern",
                                    restartAtMs = System.currentTimeMillis() + 120_000L,
                                    rawMessage = "Region restarting soon",
                                    notificationId = "restart-lg-$qualifiers-$activeDir",
                                    updatedAtMs = System.currentTimeMillis(),
                                ),
                                modifier = Modifier.align(Alignment.TopCenter),
                            )
                        }
                    }
                }
            }

            val statusTopDp = 24f
            for (dir in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
                composeRule.runOnUiThread {
                    activeDir = dir
                    dispatchInsets(view = hostView, statusTopDp = statusTopDp, navBottomDp = 20f)
                }
                composeRule.waitForIdle()

                val topBarBounds = composeRule.onNodeWithTag("shell_liquid_glass_topbar").assertIsDisplayed().getUnclippedBoundsInRoot()
                val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
                val topStartHud = composeRule.onNodeWithTag("lg_test_top_start_hud").getUnclippedBoundsInRoot()
                val topEndHud = composeRule.onNodeWithTag("lg_test_top_end_hud").getUnclippedBoundsInRoot()
                val restartBanner = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

                assertEquals(
                    "$qualifiers ($dir): LocalShellOverlayInsets.top must remain 0.dp even with ParcelAudioBar active",
                    0f,
                    measuredTopOverlayInsetDp.value,
                    0.5f,
                )
                assertTrue(
                    "$qualifiers ($dir): parcel_audio_bar width (${audioBounds.width}) must be <= 400.dp",
                    audioBounds.width.value <= LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH.value + 1f,
                )
                assertEquals(
                    "$qualifiers ($dir): top-start HUD must sit at top safe area ($statusTopDp)",
                    statusTopDp,
                    topStartHud.top.value,
                    2f,
                )
                assertEquals(
                    "$qualifiers ($dir): top-end HUD must sit at top safe area ($statusTopDp)",
                    statusTopDp,
                    topEndHud.top.value,
                    2f,
                )
                assertTrue(
                    "$qualifiers ($dir): top-start HUD ($topStartHud) must not intersect topbar ($topBarBounds) or audio ($audioBounds)",
                    !intersects(topStartHud, topBarBounds) && !intersects(topStartHud, audioBounds),
                )
                assertTrue(
                    "$qualifiers ($dir): top-end HUD ($topEndHud) must not intersect topbar ($topBarBounds) or audio ($audioBounds)",
                    !intersects(topEndHud, topBarBounds) && !intersects(topEndHud, audioBounds),
                )
                assertTrue(
                    "$qualifiers ($dir): TopOverlayStack ($restartBanner) must clear both topbar ($topBarBounds) and audio ($audioBounds)",
                    !intersects(restartBanner, topBarBounds) &&
                        !intersects(restartBanner, audioBounds) &&
                        restartBanner.top.value >= audioBounds.bottom.value - 1f,
                )
                assertTrue(
                    "$qualifiers ($dir): LocalShellTopCenterClearance ($measuredWorldTopCenterClearance) must cover audio bottom (${audioBounds.bottom})",
                    measuredWorldTopCenterClearance.isActive &&
                        measuredWorldTopCenterClearance.heightDp.value >= audioBounds.bottom.value - 1f,
                )
            }
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun liquidGlassLandscapePhone844x390CentersAndCapsParcelAudioBarWithoutRaisingFullWidthInset() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-glass-phone.mp3")
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var reportedTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    )
                    val compactPolicy = rememberShellCompactHeightPolicy(shellState)
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalShellCompactHeightPolicy provides compactPolicy,
                            LocalShellTopCenterClearanceReporter provides { reportedTopCenterClearance = it },
                        ) {
                            LiquidGlassShell(state = shellState) {
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = 390.dp,
                                ) {
                                    val overlayInsets = LocalShellOverlayInsets.current
                                    measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .worldHudOverlayInsetPadding(overlayInsets),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .size(48.dp)
                                                .testTag("lg_phone_top_start_hud"),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(48.dp)
                                                .testTag("lg_phone_top_end_hud"),
                                        )
                                    }
                                }
                            }
                        }
                        TopOverlayStack(
                            host = app.host,
                            privacyShield = PrivacyShieldState(),
                            topCenterClearance = reportedTopCenterClearance,
                            regionRestartStateOverride = RegionRestartState(
                                regionName = "Ahern",
                                restartAtMs = System.currentTimeMillis() + 120_000L,
                                rawMessage = "Region restarting soon",
                                notificationId = "restart-lg-phone",
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }

            val statusTopDp = 24f
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = statusTopDp, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topStartHud = composeRule.onNodeWithTag("lg_phone_top_start_hud").getUnclippedBoundsInRoot()
            val topEndHud = composeRule.onNodeWithTag("lg_phone_top_end_hud").getUnclippedBoundsInRoot()
            val restartBanner = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

            assertEquals(0f, measuredTopOverlayInsetDp.value, 0.5f)
            assertTrue(
                "844x390 parcel_audio_bar width (${audioBounds.width}) must be <= 400.dp",
                audioBounds.width.value <= LIQUID_GLASS_WIDE_CANOPY_MAX_WIDTH.value + 1f,
            )
            assertEquals(statusTopDp, topStartHud.top.value, 2f)
            assertEquals(statusTopDp, topEndHud.top.value, 2f)
            assertTrue(!intersects(topStartHud, audioBounds))
            assertTrue(!intersects(topEndHud, audioBounds))
            assertTrue(
                "TopOverlayStack ($restartBanner) must clear centered parcel_audio_bar ($audioBounds)",
                !intersects(restartBanner, audioBounds) && restartBanner.top.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(reportedTopCenterClearance.isActive)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun orbitalLandscapePhone844x390SynthesizesTopLeadingClearanceForParcelAudioBarWithoutRaisingFullWidthInset() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-phone.mp3")
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var measuredStartOverlayInsetDp by mutableStateOf(0.dp)
            var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
            var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        viewportWidthDp = 844.dp,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                    )
                    val compactPolicy = rememberShellCompactHeightPolicy(shellState)
                    Box(Modifier.fillMaxSize()) {
                        CompositionLocalProvider(
                            LocalShellCompactHeightPolicy provides compactPolicy,
                            LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
                        ) {
                            OrbitalHudShell(state = shellState) {
                                ShellBodyWithOverlayInsets(
                                    host = app.host,
                                    destination = NavDestination.WORLD,
                                    shellHeight = 390.dp,
                                ) {
                                    val overlayInsets = LocalShellOverlayInsets.current
                                    val layoutDirection = LocalLayoutDirection.current
                                    val clearance = LocalShellTopLeadingClearance.current
                                    val density = LocalDensity.current
                                    val topSafeAreaDp = with(density) { WindowInsets.safeDrawing.getTop(this).toDp() }
                                    val unconsumedTopStartDp = clearance.resolveUnconsumedTopClearanceDp(topSafeAreaDp)
                                    measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                    measuredStartOverlayInsetDp = overlayInsets.calculateStartPadding(layoutDirection)
                                    measuredTopLeadingClearance = clearance
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .worldHudOverlayInsetPadding(overlayInsets),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(top = unconsumedTopStartDp)
                                                .size(48.dp)
                                                .testTag("orbital_phone_top_start_hud"),
                                        )
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .size(48.dp)
                                                .testTag("orbital_phone_top_end_hud"),
                                        )
                                    }
                                }
                            }
                        }
                        TopOverlayStack(
                            host = app.host,
                            privacyShield = PrivacyShieldState(),
                            topLeadingClearance = reportedTopLeadingClearance,
                            regionRestartStateOverride = RegionRestartState(
                                regionName = "Ahern",
                                restartAtMs = System.currentTimeMillis() + 120_000L,
                                rawMessage = "Region restarting soon",
                                notificationId = "restart-orbital-phone",
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }

            val statusTopDp = 24f
            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = statusTopDp, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed().getUnclippedBoundsInRoot()
            val topStartHud = composeRule.onNodeWithTag("orbital_phone_top_start_hud").getUnclippedBoundsInRoot()
            val topEndHud = composeRule.onNodeWithTag("orbital_phone_top_end_hud").getUnclippedBoundsInRoot()
            val restartBanner = composeRule.onNodeWithTag("top_overlay_stack").getUnclippedBoundsInRoot()

            assertEquals(0f, measuredTopOverlayInsetDp.value, 0.5f)
            assertTrue(
                "844x390 Orbital parcel_audio_bar width (${audioBounds.width}) must be <= $ORBITAL_WIDE_CANOPY_MAX_WIDTH",
                audioBounds.width.value <= ORBITAL_WIDE_CANOPY_MAX_WIDTH.value + 1f,
            )
            assertEquals(statusTopDp, topEndHud.top.value, 2f)
            assertTrue(!intersects(topEndHud, audioBounds))
            assertTrue(
                "Top-start HUD ($topStartHud) must clear parcel_audio_bar ($audioBounds)",
                !intersects(topStartHud, audioBounds) && topStartHud.top.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(
                "TopOverlayStack ($restartBanner) must clear parcel_audio_bar ($audioBounds)",
                !intersects(restartBanner, audioBounds) && restartBanner.top.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(measuredTopLeadingClearance.isActive)
            assertTrue(reportedTopLeadingClearance.isActive)
            assertEquals(measuredTopLeadingClearance, reportedTopLeadingClearance)
            assertTrue(reportedTopLeadingClearance.includesTopSafeArea)
            assertEquals(
                measuredStartOverlayInsetDp.value,
                reportedTopLeadingClearance.contentStartOffsetDp.value,
                0.5f,
            )
            assertTrue(
                "Reported clearance occupiedWidthDp (${reportedTopLeadingClearance.occupiedWidthDp}) must cover rail + parcel_audio_bar (${audioBounds.right})",
                reportedTopLeadingClearance.occupiedWidthDp.value >= audioBounds.right.value - 1f,
            )

            app.host.parcelAudio.setCustomMusicUrl("")
            composeRule.waitForIdle()
            assertEquals(ShellTopLeadingClearance.Zero, reportedTopLeadingClearance)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun orbitalLandscapePhone844x390OfflineBannerPreservesFullWidthTopInsetWithParcelAudioBar() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(false) }
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-phone-offline.mp3")
            lateinit var hostView: View
            var measuredTopOverlayInsetDp by mutableStateOf(0.dp)
            var measuredTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)
            var reportedTopLeadingClearance by mutableStateOf(ShellTopLeadingClearance.Zero)

            composeRule.setContent {
                hostView = LocalView.current
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    val shellState = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = true,
                        isCompactHeight = true,
                        viewportWidthDp = 844.dp,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                    )
                    val compactPolicy = rememberShellCompactHeightPolicy(shellState)
                    CompositionLocalProvider(
                        LocalShellCompactHeightPolicy provides compactPolicy,
                        LocalShellTopLeadingClearanceReporter provides { reportedTopLeadingClearance = it },
                    ) {
                        OrbitalHudShell(state = shellState) {
                            ShellBodyWithOverlayInsets(
                                host = app.host,
                                destination = NavDestination.WORLD,
                                shellHeight = 390.dp,
                            ) {
                                val overlayInsets = LocalShellOverlayInsets.current
                                measuredTopOverlayInsetDp = overlayInsets.calculateTopPadding()
                                measuredTopLeadingClearance = LocalShellTopLeadingClearance.current
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .worldHudOverlayInsetPadding(overlayInsets),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(48.dp)
                                            .testTag("orbital_phone_offline_top_end_hud"),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            composeRule.runOnUiThread {
                dispatchInsets(view = hostView, statusTopDp = 24f, navBottomDp = 16f)
            }
            composeRule.waitForIdle()

            val bannerBounds = composeRule.onNodeWithTag("error_recovery_banner")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val audioBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val topEndHud = composeRule.onNodeWithTag("orbital_phone_offline_top_end_hud")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertTrue(
                "Offline Orbital HUD must preserve non-zero full-width top inset ($measuredTopOverlayInsetDp)",
                measuredTopOverlayInsetDp > 0.dp && measuredTopOverlayInsetDp.value >= audioBounds.bottom.value - 1f,
            )
            assertTrue(
                "parcel_audio_bar ($audioBounds) must stack below error_recovery_banner ($bannerBounds)",
                !intersects(audioBounds, bannerBounds) && audioBounds.top.value >= bannerBounds.bottom.value - 1f,
            )
            assertTrue(
                "Top-end HUD ($topEndHud) must clear parcel_audio_bar ($audioBounds) when offline banner raises full-width inset",
                !intersects(topEndHud, audioBounds) && topEndHud.top.value >= audioBounds.bottom.value - 1f,
            )
            assertEquals(ShellTopLeadingClearance.Zero, measuredTopLeadingClearance)
            assertEquals(ShellTopLeadingClearance.Zero, reportedTopLeadingClearance)
        } finally {
            runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun liquidGlassNonWorldAndCompactPortraitPreserveFullWidthTopOverlayInset() {
        RuntimeEnvironment.setQualifiers("w1024dp-h768dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var nonWorldTopInsetDp by mutableStateOf(0.dp)
        var nonWorldTopCenterClearance by mutableStateOf(ShellTopCenterClearance.Zero)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                LiquidGlassShell(
                    state = ShellChromeState(
                        title = "Chat",
                        subtitle = "Local",
                        balance = "L$ 4,250",
                        isWide = true,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                        layout = LayoutPacks.LIQUID_GLASS,
                    ),
                ) {
                    nonWorldTopInsetDp = LocalShellOverlayInsets.current.calculateTopPadding()
                    nonWorldTopCenterClearance = LocalShellTopCenterClearance.current
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(
            "Non-World wide Liquid Glass must preserve non-zero full-width top inset ($nonWorldTopInsetDp)",
            nonWorldTopInsetDp > 0.dp,
        )
        assertEquals(ShellTopCenterClearance.Zero, nonWorldTopCenterClearance)
    }

    @Test
    fun tabletopCollapsedExpandChipClearsOrbitalDockAndCollapsesWhenImeOpens() {
        RuntimeEnvironment.setQualifiers("w540dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.ORBITAL_HUD,
                    state = ShellChromeState(
                        title = "World",
                        subtitle = "Ahern (128, 128, 24)",
                        balance = "L$ 4,250",
                        isWide = false,
                        snack = remember { SnackbarHostState() },
                        host = app.host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.WORLD,
                        onSelectDestination = {},
                        layout = orbitalLayout(),
                        splitMode = SplitCockpitMode.NONE,
                        isSplitCockpitOpen = false,
                        viewportWidthDp = 540.dp,
                    ),
                ) {
                    RootDestinationBody(
                        host = app.host,
                        currentDestination = NavDestination.WORLD,
                        isZen = false,
                        canSplit = true,
                        splitMode = SplitCockpitMode.TABLETOP,
                        splitCockpitEnabled = false,
                        mountWorldViewport = true,
                        returnDestination = null,
                        toggleZen = {},
                        onExpandSplitCockpit = {},
                        onSelectDestination = {},
                        onReturnToDestination = {},
                        worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                    )
                }
            }
        }

        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed tabletop split_cockpit_expand ($expandBounds) must sit above shell_orbital_dock ($dockBounds)",
            !intersects(expandBounds, dockBounds) && expandBounds.bottom.value <= dockBounds.top.value - 6f,
        )

        // When IME opens, orbitalDock hides, OrbitalHudShell applies imePadding(240.dp),
        // and the expand chip clears the IME by 8.dp without leftover dock padding.
        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        val imeExpandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertEquals(
            "Expand chip ($imeExpandBounds) must sit 8.dp above IME (${900f - imeBottomDp} dp) without leftover dock padding",
            900f - imeBottomDp - 8f,
            imeExpandBounds.bottom.value,
            2f,
        )
    }

    @Test
    fun bookCollapsedExpandChipClearsEndDisplayCutout() {
        RuntimeEnvironment.setQualifiers("w640dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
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
                        splitMode = SplitCockpitMode.NONE,
                        isSplitCockpitOpen = false,
                        viewportWidthDp = 640.dp,
                    ),
                ) {
                    RootDestinationBody(
                        host = app.host,
                        currentDestination = NavDestination.WORLD,
                        isZen = false,
                        canSplit = true,
                        splitMode = SplitCockpitMode.BOOK,
                        splitCockpitEnabled = false,
                        mountWorldViewport = true,
                        returnDestination = null,
                        toggleZen = {},
                        onExpandSplitCockpit = {},
                        onSelectDestination = {},
                        onReturnToDestination = {},
                        worldViewport = { _, _, _, _ -> Box(Modifier.fillMaxSize()) },
                    )
                }
            }
        }

        val cutoutRightDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = 20f,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Book split_cockpit_expand ($expandBounds) must clear end display cutout ($cutoutRightDp dp)",
            expandBounds.right.value <= 640f - cutoutRightDp - 6f,
        )
    }

    @Test
    fun tabletopCollapsedWorldScreenExpandChipClearsHingeDockAndIme() {
        RuntimeEnvironment.setQualifiers("w600dp-h800dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeTopPx = with(density) { 390.dp.roundToPx() }
            val hingeBottomPx = with(density) { 410.dp.roundToPx() }
            val widthPx = with(density) { 600.dp.roundToPx() }
            val tabletopPosture = WindowPostureState(
                kind = DevicePostureKind.TABLETOP,
                hingeBoundsPx = HingeBoundsPx(
                    left = 0,
                    top = hingeTopPx,
                    right = widthPx,
                    bottom = hingeBottomPx,
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.TABLETOP,
                            isSplitCockpitOpen = false,
                            viewportWidthDp = 600.dp,
                        ),
                    ) {
                        RootDestinationBody(
                            host = app.host,
                            currentDestination = NavDestination.WORLD,
                            isZen = false,
                            canSplit = true,
                            splitMode = SplitCockpitMode.TABLETOP,
                            splitCockpitEnabled = false,
                            mountWorldViewport = true,
                            returnDestination = null,
                            toggleZen = {},
                            onExpandSplitCockpit = {},
                            onSelectDestination = {},
                            onReturnToDestination = {},
                            worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                                val selection = remember {
                                    FakeWorldRenderEngine() to RenderBackendStatus()
                                }
                                WorldScreenHudTestHost(
                                    host = app.host,
                                    selection = selection,
                                    isActive = isActive,
                                    zenMode = isZen,
                                    onToggleZen = onToggleZen,
                                    onFocusChat = onFocusChat,
                                )
                            },
                        )
                    }
                }
            }
        }

        val navBottomDp = 24f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
            )
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("world_screen_hud_root").getUnclippedBoundsInRoot()
        assertTrue("Expected real WorldScreenHudTestHost root to have positive bounds ($worldBounds)", worldBounds.width.value > 0f && worldBounds.height.value > 0f)
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Collapsed tabletop WorldScreen split_cockpit_expand ($expandBounds) must sit above shell_orbital_dock ($dockBounds)",
            !intersects(expandBounds, dockBounds) && expandBounds.bottom.value <= dockBounds.top.value - 6f,
        )
        assertTrue(
            "Collapsed tabletop WorldScreen split_cockpit_expand ($expandBounds) must stay clear of horizontal hinge [390dp..410dp]",
            expandBounds.top.value >= 410f - 1.5f || expandBounds.bottom.value <= 390f + 1.5f,
        )

        val imeBottomDp = 240f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 28f,
                navBottomDp = navBottomDp,
                imeBottomDp = imeBottomDp,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shell_orbital_dock").assertDoesNotExist()
        val imeExpandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertEquals(
            "WorldScreen tabletop expand chip ($imeExpandBounds) must sit 8.dp above IME (${800f - imeBottomDp} dp)",
            800f - imeBottomDp - 8f,
            imeExpandBounds.bottom.value,
            2f,
        )
        assertTrue(
            "WorldScreen tabletop expand chip ($imeExpandBounds) must stay clear of horizontal hinge [390dp..410dp] with IME open",
            imeExpandBounds.top.value >= 410f - 1.5f || imeExpandBounds.bottom.value <= 390f + 1.5f,
        )
    }

    @Test
    fun bookCollapsedWorldScreenExpandChipClearsVerticalHingeAndEndCutout() {
        RuntimeEnvironment.setQualifiers("w600dp-h900dp-port")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 290.dp.roundToPx() }
            val hingeRightPx = with(density) { 310.dp.roundToPx() }
            val heightPx = with(density) { 900.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(
                    left = hingeLeftPx,
                    top = 0,
                    right = hingeRightPx,
                    bottom = heightPx,
                ),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "World",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.WORLD,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = false,
                            viewportWidthDp = 600.dp,
                        ),
                    ) {
                        RootDestinationBody(
                            host = app.host,
                            currentDestination = NavDestination.WORLD,
                            isZen = false,
                            canSplit = true,
                            splitMode = SplitCockpitMode.BOOK,
                            splitCockpitEnabled = false,
                            mountWorldViewport = true,
                            returnDestination = null,
                            toggleZen = {},
                            onExpandSplitCockpit = {},
                            onSelectDestination = {},
                            onReturnToDestination = {},
                            worldViewport = { isActive, isZen, onToggleZen, onFocusChat ->
                                val selection = remember {
                                    FakeWorldRenderEngine() to RenderBackendStatus()
                                }
                                WorldScreenHudTestHost(
                                    host = app.host,
                                    selection = selection,
                                    isActive = isActive,
                                    zenMode = isZen,
                                    onToggleZen = onToggleZen,
                                    onFocusChat = onFocusChat,
                                )
                            },
                        )
                    }
                }
            }
        }

        val cutoutRightDp = 28f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = 20f,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val worldBounds = composeRule.onNodeWithTag("world_screen_hud_root").getUnclippedBoundsInRoot()
        assertTrue("Expected real WorldScreenHudTestHost root to have positive bounds ($worldBounds)", worldBounds.width.value > 0f && worldBounds.height.value > 0f)
        val expandBounds = composeRule.onNodeWithTag("split_cockpit_expand").getUnclippedBoundsInRoot()
        assertTrue(
            "Book WorldScreen split_cockpit_expand ($expandBounds) must clear end display cutout ($cutoutRightDp dp)",
            expandBounds.right.value <= 600f - cutoutRightDp - 6f,
        )
        assertTrue(
            "Book WorldScreen split_cockpit_expand ($expandBounds) must stay right of vertical hinge [290dp..310dp]",
            expandBounds.left.value >= 310f - 1.5f,
        )
        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Book WorldScreen shell_orbital_canopy ($canopyBounds) must stay disjoint from vertical hinge [290dp..310dp]",
            canopyBounds.right.value <= 290f + 1.5f || canopyBounds.left.value >= 310f - 1.5f,
        )
        val dockBounds = composeRule.onNodeWithTag("shell_orbital_dock").getUnclippedBoundsInRoot()
        assertTrue(
            "Book WorldScreen shell_orbital_dock ($dockBounds) must stay disjoint from vertical hinge [290dp..310dp]",
            dockBounds.right.value <= 290f + 1.5f || dockBounds.left.value >= 310f - 1.5f,
        )
    }

    private fun assertCompactBookCanopyBudgetAcrossFontScales(viewportWidthDp: Int) {
        RuntimeEnvironment.setQualifiers("w${viewportWidthDp}dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val hingeHalfWidth = 10
        val hingeLeftDp = viewportWidthDp / 2 - hingeHalfWidth
        val hingeRightDp = viewportWidthDp / 2 + hingeHalfWidth
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activeDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val hingeLeftPx = with(baseDensity) { hingeLeftDp.dp.roundToPx() }
            val hingeRightPx = with(baseDensity) { hingeRightDp.dp.roundToPx() }
            val heightPx = with(baseDensity) { 700.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = if (activeDestination == NavDestination.WORLD) "World" else "Chat",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = activeDestination,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = viewportWidthDp.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (destination in listOf(NavDestination.WORLD, NavDestination.CHAT)) {
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    activeDestination = destination
                    activeFontScale = fontScale
                }
                composeRule.waitForIdle()

                val label = "${viewportWidthDp}dp book $destination @ ${fontScale}x"
                composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
                val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
                val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()

                assertTrue(
                    "$label shell_header_title_slot width (${titleBounds.width}) must be >= 48dp",
                    titleBounds.width.value >= 48f - 0.5f,
                )
                assertTrue(
                    "$label topbar_account_hub_button ($overflowBounds) must stay inside shell_orbital_canopy ($canopyBounds)",
                    overflowBounds.left.value >= canopyBounds.left.value - 1f &&
                        overflowBounds.right.value <= canopyBounds.right.value + 1f,
                )
            }
        }
    }

    @Test
    fun compactBook640dpCanopyFoldsBalanceAndPreservesTitleAcrossFontScales() {
        assertCompactBookCanopyBudgetAcrossFontScales(viewportWidthDp = 640)
    }

    @Test
    fun compactBook720dpCanopyFoldsBalanceAndPreservesTitleAcrossFontScales() {
        assertCompactBookCanopyBudgetAcrossFontScales(viewportWidthDp = 720)
    }

    @Test
    fun wide840dpBookCanopyFoldsBalanceWhenConstrainedAndPreservesTitleAcrossFontScales() {
        RuntimeEnvironment.setQualifiers("w840dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)
        var activeDestination by mutableStateOf(NavDestination.WORLD)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            val hingeLeftPx = with(baseDensity) { 410.dp.roundToPx() }
            val hingeRightPx = with(baseDensity) { 430.dp.roundToPx() }
            val heightPx = with(baseDensity) { 700.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides bookPosture,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = if (activeDestination == NavDestination.WORLD) "World" else "Chat",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = true,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = activeDestination,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
            composeRule.runOnIdle {
                activeDestination = NavDestination.WORLD
                activeFontScale = fontScale
            }
            composeRule.waitForIdle()

            val worldLabel = "840dp book WORLD @ ${fontScale}x"
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
            val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
            assertTrue(
                "$worldLabel shell_header_title_slot width (${titleBounds.width}) must be >= 48dp",
                titleBounds.width.value >= 48f - 0.5f,
            )
            assertTrue(
                "$worldLabel topbar_account_hub_button ($overflowBounds) must stay inside shell_orbital_canopy ($canopyBounds)",
                overflowBounds.left.value >= canopyBounds.left.value - 1f &&
                    overflowBounds.right.value <= canopyBounds.right.value + 1f,
            )

            composeRule.runOnIdle {
                activeDestination = NavDestination.CHAT
                activeFontScale = fontScale
            }
            composeRule.waitForIdle()

            val nonWorldLabel = "840dp book CHAT @ ${fontScale}x"
            composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
            composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
            val nonWorldTitleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
            assertTrue(
                "$nonWorldLabel shell_header_title_slot width (${nonWorldTitleBounds.width}) must be >= 48dp",
                nonWorldTitleBounds.width.value >= 48f - 0.5f,
            )
        }
    }

    @Test
    fun wide840dpSplitAndFloatingWorldCanopyBalanceBudgetAcrossFontScales() {
        RuntimeEnvironment.setQualifiers("w840dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)
        var splitOpen by mutableStateOf(true)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = activeFontScale),
                LocalWindowPosture provides WindowPostureState.FLAT,
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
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
                            splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                            isSplitCockpitOpen = splitOpen,
                            viewportWidthDp = 840.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        for (isSplit in listOf(true, false)) {
            for (fontScale in listOf(1.0f, 1.5f, 2.0f)) {
                composeRule.runOnIdle {
                    splitOpen = isSplit
                    activeFontScale = fontScale
                }
                composeRule.waitForIdle()

                val modeLabel = if (isSplit) "840dp WIDE_HORIZONTAL split" else "840dp floating WORLD"
                val label = "$modeLabel @ ${fontScale}x"
                // Balance lives inside the Account Hub sheet at every font scale;
                // the hub slot itself stays displayed in the canopy.
                composeRule.onNodeWithTag("topbar_account_hub_button").assertIsDisplayed()
                composeRule.onNodeWithTag("topbar_balance_pill").assertDoesNotExist()
                val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
                val titleBounds = composeRule.onNodeWithTag("shell_header_title_slot").getUnclippedBoundsInRoot()
                val overflowBounds = composeRule.onNodeWithTag("topbar_account_hub_button").getUnclippedBoundsInRoot()
                assertTrue(
                    "$label shell_header_title_slot width (${titleBounds.width}) must be >= 48dp",
                    titleBounds.width.value >= 48f - 0.5f,
                )
                assertTrue(
                    "$label topbar_account_hub_button ($overflowBounds) must stay inside shell_orbital_canopy ($canopyBounds)",
                    overflowBounds.left.value >= canopyBounds.left.value - 1f &&
                        overflowBounds.right.value <= canopyBounds.right.value + 1f,
                )
            }
        }
    }

    @Test
    fun nonWorldCompactBookCanopyOmitsEndCutoutPaddingAgainstHinge() {
        RuntimeEnvironment.setQualifiers("w640dp-h700dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        lateinit var hostView: View
        val panelGapDp = LpLayoutModel.geometryFor(orbitalLayout().key).panelGapDp.toFloat()

        composeRule.setContent {
            hostView = LocalView.current
            val density = LocalDensity.current
            val hingeLeftPx = with(density) { 310.dp.roundToPx() }
            val hingeRightPx = with(density) { 330.dp.roundToPx() }
            val heightPx = with(density) { 700.dp.roundToPx() }
            val bookPosture = WindowPostureState(
                kind = DevicePostureKind.BOOK,
                hingeBoundsPx = HingeBoundsPx(left = hingeLeftPx, top = 0, right = hingeRightPx, bottom = heightPx),
                isSeparating = true,
                occlusionType = FoldingFeature.OcclusionType.FULL,
                foldState = FoldingFeature.State.HALF_OPENED,
            )
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = orbitalLayout()) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.ORBITAL_HUD,
                        state = ShellChromeState(
                            title = "Chat",
                            subtitle = "Ahern (128, 128, 24)",
                            balance = "L$ 4,250",
                            isWide = false,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.CHAT,
                            onSelectDestination = {},
                            layout = orbitalLayout(),
                            splitMode = SplitCockpitMode.BOOK,
                            isSplitCockpitOpen = true,
                            viewportWidthDp = 640.dp,
                        ),
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }
        }

        val cutoutLeftDp = 12f
        val cutoutRightDp = 36f
        composeRule.runOnUiThread {
            dispatchInsets(
                view = hostView,
                statusTopDp = 24f,
                cutoutLeftDp = cutoutLeftDp,
                cutoutRightDp = cutoutRightDp,
            )
        }
        composeRule.waitForIdle()

        val canopyBounds = composeRule.onNodeWithTag("shell_orbital_canopy").getUnclippedBoundsInRoot()
        assertTrue(
            "Non-world compact book canopy ($canopyBounds) must respect start cutout ($cutoutLeftDp dp)",
            canopyBounds.left.value >= cutoutLeftDp + panelGapDp - 1.5f,
        )
        assertTrue(
            "Non-world compact book canopy ($canopyBounds) must stay left of vertical hinge [310dp..330dp]",
            canopyBounds.right.value <= 310f + 1.5f,
        )
        assertTrue(
            "Non-world compact book canopy ($canopyBounds) must omit end cutout ($cutoutRightDp dp) against the center hinge",
            canopyBounds.right.value >= 310f - panelGapDp - 2f,
        )
    }
}
