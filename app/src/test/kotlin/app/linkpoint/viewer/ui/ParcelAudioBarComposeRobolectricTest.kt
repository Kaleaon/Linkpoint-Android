package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.down
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.core.graphics.Insets
import androidx.core.graphics.createBitmap
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalAeroGlossHost
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.ParcelAudioBar
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceBackdropPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelAudioBarComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun rendersAllStreamStatesAndInvokesTransportAndMuteCallbacks() {
        var state by mutableStateOf(
            ParcelAudioState(
                activeMusicUrl = "https://radio.example.com/live",
                music = StreamStatus.PLAYING,
                musicMeta = StreamMeta(nowPlaying = "Synthwave - Night Drive", station = "Neon FM"),
            ),
        )
        var settings by mutableStateOf(AudioSettings(musicOn = true, musicVolume = 0.65f))
        var primaryClicks = 0
        var muteClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAudioBarContent(
                    audioState = state,
                    audioSettings = settings,
                    compact = false,
                    onPrimaryAction = { primaryClicks++ },
                    onToggleMusicMute = {
                        muteClicks++
                        settings = settings.copy(musicOn = !settings.musicOn)
                    },
                    onVolumeChange = { v -> settings = settings.copy(musicVolume = v) },
                )
            }
        }

        // PLAYING -> LIVE badge, title, 48dp touch targets, semantics (starts collapsed; expand to inspect volume)
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title").assertTextEquals("Synthwave - Night Drive")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("LIVE")
        composeRule.onNodeWithTag("parcel_audio_bar_volume_percent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_percent").assertTextEquals("65%")
        composeRule.onNodeWithTag("parcel_audio_bar_alert").assertDoesNotExist()

        val primaryBtn = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
        val _ = primaryBtn
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertContentDescriptionContains("Pause parcel music")
            .performClick()

        val muteBtn = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
        val _ = muteBtn
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
            .assertContentDescriptionContains("Mute parcel music")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unmuted"))
            .performClick()

        composeRule.waitForIdle()
        assertEquals(1, primaryClicks)
        assertEquals(1, muteClicks)
        assertFalse(settings.musicOn)
        assertEquals(0.65f, settings.musicVolume, 0.001f)
        val _ = muteBtn.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Muted"))

        // PREPARING -> BUFFERING badge
        composeRule.runOnUiThread {
            settings = settings.copy(musicOn = true)
            state = state.copy(music = StreamStatus.PREPARING, musicMeta = StreamMeta(station = "Neon FM"))
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title").assertTextEquals("Neon FM")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("BUFFERING")

        // PAUSED -> PAUSED badge
        composeRule.runOnUiThread {
            state = state.copy(music = StreamStatus.PAUSED, musicMeta = StreamMeta())
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title").assertTextEquals("radio.example.com")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("PAUSED")
        val _ = primaryBtn.assertContentDescriptionContains("Play parcel music")

        // ERROR -> ERROR badge + inline alert + Retry button
        composeRule.runOnUiThread {
            state = state.copy(music = StreamStatus.ERROR, musicMessage = "Connection timed out")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("ERROR")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert")
            .assertIsDisplayed()
            .assertTextContains("Connection timed out")
        val _ = primaryBtn
            .assertContentDescriptionContains("Retry parcel music stream")
            .performClick()
        assertEquals(2, primaryClicks)

        // meteredPaused -> PAUSED badge + inline metered alert + Allow metered button
        composeRule.runOnUiThread {
            state = state.copy(music = StreamStatus.IDLE, musicMessage = null, meteredPaused = true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("PAUSED")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert").assertIsDisplayed()
        val _ = primaryBtn
            .assertContentDescriptionContains("Allow parcel audio on metered network")
            .performClick()
        assertEquals(3, primaryClicks)

        // IDLE with configured parcel musicUrl (activeMusicUrl null) -> host title + STOPPED badge + enabled Play button
        composeRule.runOnUiThread {
            state = ParcelAudioState(
                musicUrl = "https://radio.baycity.example/jazz.mp3",
                music = StreamStatus.IDLE,
            )
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("STOPPED")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title")
            .assertTextEquals("radio.baycity.example")
        val _ = primaryBtn
            .assertContentDescriptionContains("Play parcel music")
            .performClick()
        assertEquals(4, primaryClicks)

        // IDLE with no URL -> STOPPED badge + fallback label + disabled primary button
        composeRule.runOnUiThread {
            state = ParcelAudioState()
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("STOPPED")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title")
            .assertTextEquals("No parcel music stream configured")
        val _ = primaryBtn.assertIsNotEnabled()
    }

    @Test
    fun compactModeStartsCollapsedAndExpandsToRevealMuteAndVolumeSlider() {
        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(station = "Flip Radio"),
        )
        val settings = AudioSettings(musicOn = true, musicVolume = 0.5f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.5f)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(Modifier.size(width = 320.dp, height = 240.dp)) {
                        ParcelAudioBarContent(
                            audioState = state,
                            audioSettings = settings,
                            compact = true,
                            onPrimaryAction = {},
                            onToggleMusicMute = {},
                            onVolumeChange = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button").assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("parcel_audio_bar_volume_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_audio_bar_mute_button").assertDoesNotExist()

        val expandToggle = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle")
        val _ = expandToggle
            .assertHeightIsAtLeast(48.dp)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .performClick()
        composeRule.waitForIdle()

        val _ = expandToggle.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_slider").assertIsDisplayed()
    }

    @Test
    fun hostWiredParcelAudioBarUpdatesAudioSettingsAndSynchronizesState() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setAudio { it.copy(musicOn = true, musicVolume = 0.42f, masterMuted = false) }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAudioBar(host = host, compactOverride = false)
            }
        }

        val _ = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_percent").assertTextEquals("42%")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button").performClick()
        composeRule.waitForIdle()

        assertFalse(host.audioSettings.value.musicOn)
        assertEquals(0.42f, host.audioSettings.value.musicVolume, 0.001f)

        composeRule.runOnUiThread {
            host.setAudio { it.copy(musicOn = true, musicVolume = 0.8f) }
        }
        composeRule.waitForIdle()

        assertTrue(host.audioSettings.value.musicOn)
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_percent").assertTextEquals("80%")
    }

    @Test
    fun disconnectedLoginScreenOmitsParcelAudioBar() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val _ = composeRule.onNodeWithTag("login_grid_selector").assertExists()
        composeRule.onNodeWithTag("parcel_audio_bar").assertDoesNotExist()
    }

    @Test
    fun navChromeShellMountsParcelAudioBarAlongsideMasterAudioMuteButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var activeChrome by mutableStateOf(NavChrome.BOTTOM_DOCK)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.navChrome == activeChrome }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                LinkpointNavChromeShell(
                    navChrome = activeChrome,
                    state = ShellChromeState(
                        title = "Local Chat",
                        subtitle = "Welcome Island",
                        balance = "L$1,000",
                        isWide = false,
                        snack = SnackbarHostState(),
                        host = host,
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        selectedDestination = NavDestination.CHAT,
                        onSelectDestination = {},
                    ),
                ) {
                    Column(Modifier.fillMaxSize()) {
                        ParcelAudioBar(host = host, modifier = Modifier.fillMaxWidth())
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            Text("Authenticated Screen Body")
                        }
                    }
                }
            }
        }

        for (chrome in listOf(
            NavChrome.BOTTOM_DOCK,
            NavChrome.TOP_PIVOT,
            NavChrome.LCARS_SPLIT_FRAME,
            NavChrome.LEFT_RAIL,
            NavChrome.PIP_BOY,
        )) {
            composeRule.runOnUiThread { activeChrome = chrome }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("topbar_sound_button").assertExists()
            val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        }
    }

    @Test
    fun parcelAudioBarHonorsPackTokensAcrossSurfaceTreatmentsAndDensities() {
        val samplePackIds = listOf(
            "brutalist",
            "win95",
            "frutiger_aero",
            "mac_aqua",
            "liquid_glass",
            "metro",
            "swiss",
        )
        var activePackId by mutableStateOf(samplePackIds.first())
        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Pack Token Suite", station = "Grid FM"),
        )
        val settings = AudioSettings(musicOn = true, musicVolume = 0.72f)

        composeRule.setContent {
            val layout = LayoutPacks.ALL.first { it.key == activePackId }
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                ParcelAudioBarContent(
                    audioState = state,
                    audioSettings = settings,
                    compact = false,
                    onPrimaryAction = {},
                    onToggleMusicMute = {},
                    onVolumeChange = {},
                )
            }
        }

        for (packId in samplePackIds) {
            composeRule.runOnUiThread { activePackId = packId }
            composeRule.waitForIdle()
            val expectedToolbarHeight = LpLayoutModel.geometryFor(packId).toolbarHeightDp.dp
            val _ = composeRule.onNodeWithTag("parcel_audio_bar")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(expectedToolbarHeight)
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun shellBottomBarContainerPreservesFullDockBarHeightAboveGestureNavInset() {
        lateinit var hostView: View
        val dockBarHeight = 60.dp

        composeRule.setContent {
            hostView = LocalView.current
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 400.dp, height = 600.dp)) {
                    ShellBottomBarContainer(
                        minHeight = dockBarHeight,
                        color = Color.DarkGray,
                        modifier = Modifier.testTag("test_bottom_bar_inner"),
                    ) {
                        Text("Tab Bar Content")
                    }
                }
            }
        }

        composeRule.runOnUiThread {
            val insets = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 24))
                .build()
            val _ = ViewCompat.dispatchApplyWindowInsets(hostView, insets)
        }
        composeRule.waitForIdle()

        // Inner bar must keep its full dockBarHeight above the 24dp gesture navigation inset.
        val bounds = composeRule.onNodeWithTag("test_bottom_bar_inner").getUnclippedBoundsInRoot()
        val innerHeightDp = bounds.bottom - bounds.top
        assertTrue(
            "Expected inner bar height ($innerHeightDp) to be >= $dockBarHeight above 24dp bottom nav inset",
            innerHeightDp >= dockBarHeight - 0.5.dp,
        )
    }

    @Test
    fun skeuomorphParcelAudioBarUsesRoundedBevelTokensAndInteractiveControls() {
        assertEquals(
            SurfaceTreatment.BEVEL,
            LookResolver.surfaceTreatmentFor(LayoutPacks.SKEUOMORPH),
        )
        assertFalse(
            "SKEUOMORPH must not resolve as a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
        )
        assertTrue(
            "WIN95 must remain a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WIN95),
        )
        assertTrue(
            "WINAMP must remain a sharp retro bevel pack",
            LookResolver.isSharpBevel(LayoutPacks.WINAMP),
        )

        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Skeuomorph Lounge", station = "Tactile FM"),
        )
        var settings by mutableStateOf(AudioSettings(musicOn = true, musicVolume = 0.60f))
        var primaryClicks = 0
        var muteClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("midcentury"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                ParcelAudioBarContent(
                    audioState = state,
                    audioSettings = settings,
                    compact = false,
                    onPrimaryAction = { primaryClicks++ },
                    onToggleMusicMute = {
                        muteClicks++
                        settings = settings.copy(musicOn = !settings.musicOn)
                    },
                    onVolumeChange = { volume -> settings = settings.copy(musicVolume = volume) },
                )
            }
        }
        composeRule.waitForIdle()

        val expectedToolbarHeight = LpLayoutModel.geometryFor(LayoutPacks.SKEUOMORPH.key).toolbarHeightDp.dp
        val _ = composeRule.onNodeWithTag("parcel_audio_bar")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(expectedToolbarHeight)
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title")
            .assertTextEquals("Skeuomorph Lounge")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge")
            .assertTextContains("LIVE")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_percent")
            .assertTextEquals("60%")

        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(1, primaryClicks)
        assertEquals(1, muteClicks)
        assertFalse(settings.musicOn)
    }

    @Test
    fun frostedParcelAudioBarRendersSingleRimFallbackAndNestedAlertAcrossGlassModesAndPacks() {
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var glassEnabled by mutableStateOf(true)
        var outerFrostedHost by mutableStateOf(false)
        var state by mutableStateOf(
            ParcelAudioState(
                activeMusicUrl = "https://radio.example.com/live",
                music = StreamStatus.ERROR,
                musicMessage = "Stream disconnected",
                musicMeta = StreamMeta(nowPlaying = "Glass Stream", station = "Prism FM"),
            ),
        )
        var settings by mutableStateOf(AudioSettings(musicOn = true, musicVolume = 0.70f))
        var primaryClicks = 0
        var muteClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides glassEnabled,
                    LocalFrostedBackdropHost provides outerFrostedHost,
                ) {
                    ParcelAudioBarContent(
                        audioState = state,
                        audioSettings = settings,
                        compact = false,
                        onPrimaryAction = { primaryClicks++ },
                        onToggleMusicMute = {
                            muteClicks++
                            settings = settings.copy(musicOn = !settings.musicOn)
                        },
                        onVolumeChange = { volume -> settings = settings.copy(musicVolume = volume) },
                    )
                }
            }
        }

        // 1. SurfaceTreatment.FROSTED with LocalGlassEffectsEnabled = true + nested error alert
        composeRule.waitForIdle()
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(activePack))
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert")
            .assertIsDisplayed()
            .assertTextContains("Stream disconnected")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, primaryClicks)
        assertEquals(1, muteClicks)

        // 2. SurfaceTreatment.FROSTED with LocalGlassEffectsEnabled = false (opaque fallback) + metered alert
        composeRule.runOnUiThread {
            glassEnabled = false
            state = state.copy(music = StreamStatus.IDLE, musicMessage = null, meteredPaused = true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, primaryClicks)

        // 3. Nested inside an outer LocalFrostedBackdropHost = true with glass enabled
        composeRule.runOnUiThread {
            glassEnabled = true
            outerFrostedHost = true
            state = state.copy(music = StreamStatus.ERROR, musicMessage = "Outer host alert", meteredPaused = false)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert")
            .assertIsDisplayed()
            .assertTextContains("Outer host alert")

        // 4. Non-frosted packs preserve alert rendering and 48.dp controls
        for (pack in listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.WIN95,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.M3_EXPRESSIVE,
        )) {
            composeRule.runOnUiThread {
                outerFrostedHost = false
                glassEnabled = true
                activePack = pack
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun highContrastAndLiquidGlassFloatingOverlaySuppressPillDividerWhileDockedPreservesIt() {
        var activePack by mutableStateOf(LayoutPacks.LIQUID_GLASS)
        var floatingOverlay by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Liquid Pill Stream", station = "Prism FM"),
        )
        val settings = AudioSettings(musicOn = true, musicVolume = 0.75f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                ParcelAudioBarContent(
                    audioState = state,
                    audioSettings = settings,
                    compact = false,
                    floatingOverlay = floatingOverlay,
                    onPrimaryAction = {},
                    onToggleMusicMute = {},
                    onVolumeChange = {},
                )
            }
        }

        // 1. Floating LIQUID_GLASS pill suppresses bottom divider
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()

        // 2. Floating LIQUID_GLASS pill in High Contrast still suppresses bottom divider and keeps 48dp controls
        composeRule.runOnUiThread {
            highContrast = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        // 3. Docked LIQUID_GLASS suppresses bottom divider in High Contrast (surfaceBorder present)
        //    and displays it in standard frosted mode (surfaceBorder omitted)
        composeRule.runOnUiThread {
            floatingOverlay = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()

        composeRule.runOnUiThread {
            highContrast = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_divider").assertIsDisplayed()

        // 4. ORBITAL suppresses bottom divider in both floating and docked modes because CardStyle.SOFT
        //    draws a four-sided surfaceBorder
        composeRule.runOnUiThread {
            activePack = LayoutPacks.ORBITAL
            floatingOverlay = true
            highContrast = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()

        composeRule.runOnUiThread {
            floatingOverlay = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()

        // 5. Non-capsule floating DEFAULT bar suppresses bottom divider in High Contrast (2dp surfaceBorder)
        //    and retains it in standard contrast (null surfaceBorder)
        composeRule.runOnUiThread {
            activePack = LayoutPacks.DEFAULT
            floatingOverlay = true
            highContrast = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()

        composeRule.runOnUiThread {
            highContrast = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_divider").assertIsDisplayed()

        // 6. TERMINAL wireframe bar suppresses bottom divider in docked and floating modes across
        //    standard and High Contrast because surfaceBorder already draws the bottom edge
        for (floating in listOf(false, true)) {
            for (hc in listOf(false, true)) {
                composeRule.runOnUiThread {
                    activePack = LayoutPacks.TERMINAL
                    floatingOverlay = floating
                    highContrast = hc
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
                composeRule.onNodeWithTag("parcel_audio_bar_divider").assertDoesNotExist()
            }
        }
    }

    @Test
    fun frutigerAeroReducedTransparencyDrawsFallbackGlossSheenOverOpaqueSurfaceAndKeepsControlsInteractive() {
        var rootView: View? = null
        var expectedBaseBg = Color.Unspecified
        var settings by mutableStateOf(AudioSettings(musicOn = true, musicVolume = 0.65f))
        var primaryClicks = 0
        var muteClicks = 0
        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/aero",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Aero Lounge", station = "Glass FM"),
        )

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                expectedBaseBg = MaterialTheme.colorScheme.surfaceContainerLow
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    ParcelAudioBarContent(
                        audioState = state,
                        audioSettings = settings,
                        compact = false,
                        onPrimaryAction = { primaryClicks++ },
                        onToggleMusicMute = {
                            muteClicks++
                            settings = settings.copy(musicOn = !settings.musicOn)
                        },
                        onVolumeChange = { volume -> settings = settings.copy(musicVolume = volume) },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals(SurfaceTreatment.GLOSS, LookResolver.surfaceTreatmentFor(LayoutPacks.FRUTIGER_AERO))
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_title").assertTextEquals("Aero Lounge")
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_badge").assertTextContains("LIVE")

        // Verify fallback gloss sheen paints above the opaque surfaceContainerLow fill:
        // sample inside the left padding strip (x = 4 px, clear of icon/text/buttons) in the upper
        // 48% sheen band vs. the lower 52% plain opaque band.
        val collapsedBitmap = captureNodeBitmap(checkNotNull(rootView), "parcel_audio_bar")
        val sampleX = 4.coerceAtMost(collapsedBitmap.width - 1)
        val upperY = (collapsedBitmap.height * 0.15f).roundToInt().coerceIn(2, collapsedBitmap.height - 2)
        val lowerY = (collapsedBitmap.height * 0.78f).roundToInt().coerceIn(2, collapsedBitmap.height - 2)
        val upperPixel = Color(collapsedBitmap.getPixel(sampleX, upperY))
        val lowerPixel = Color(collapsedBitmap.getPixel(sampleX, lowerY))

        val lowerBaseDelta = maxOf(
            abs(lowerPixel.red - expectedBaseBg.red),
            abs(lowerPixel.green - expectedBaseBg.green),
            abs(lowerPixel.blue - expectedBaseBg.blue),
        )
        assertTrue(
            "Lower band should render opaque surfaceContainerLow (expected=$expectedBaseBg, actual=$lowerPixel, delta=$lowerBaseDelta)",
            lowerBaseDelta <= 0.03f,
        )
        val upperVsLowerDelta = maxOf(
            abs(upperPixel.red - lowerPixel.red),
            abs(upperPixel.green - lowerPixel.green),
            abs(upperPixel.blue - lowerPixel.blue),
        )
        assertTrue(
            "Upper 48% fallback gloss sheen must paint over opaque surfaceContainerLow " +
                "(upper=$upperPixel, lower=$lowerPixel, delta=$upperVsLowerDelta)",
            upperVsLowerDelta > 0.02f,
        )

        // Verify controls remain interactive and meet 48.dp touch target in collapsed state
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(1, primaryClicks)
        assertEquals(1, muteClicks)
        assertFalse(settings.musicOn)

        // Expand volume row and verify sheen adapts while expanded controls remain interactive
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_slider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_percent").assertTextEquals("65%")

        val expandedBitmap = captureNodeBitmap(checkNotNull(rootView), "parcel_audio_bar")
        assertTrue(
            "Expanded bar should be taller than collapsed bar (${expandedBitmap.height} vs ${collapsedBitmap.height})",
            expandedBitmap.height > collapsedBitmap.height,
        )
        val expandedUpperY = (expandedBitmap.height * 0.15f).roundToInt().coerceIn(2, expandedBitmap.height - 2)
        val expandedLowerY = (expandedBitmap.height * 0.80f).roundToInt().coerceIn(2, expandedBitmap.height - 2)
        val expandedUpperPixel = Color(expandedBitmap.getPixel(sampleX, expandedUpperY))
        val expandedLowerPixel = Color(expandedBitmap.getPixel(sampleX, expandedLowerY))
        val expandedDelta = maxOf(
            abs(expandedUpperPixel.red - expandedLowerPixel.red),
            abs(expandedUpperPixel.green - expandedLowerPixel.green),
            abs(expandedUpperPixel.blue - expandedLowerPixel.blue),
        )
        assertTrue(
            "Expanded bar should preserve fallback gloss sheen over opaque fill " +
                "(upper=$expandedUpperPixel, lower=$expandedLowerPixel, delta=$expandedDelta)",
            expandedDelta > 0.02f,
        )

        val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button").performClick()
        composeRule.waitForIdle()
        assertEquals(2, muteClicks)
        assertTrue(settings.musicOn)
    }

    @Test
    fun flatCardPackParcelAudioBarDividerScalesToTwoDpInHighContrast() {
        var highContrast by mutableStateOf(false)
        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Metro High Contrast", station = "Grid FM"),
        )
        val settings = AudioSettings(musicOn = true, musicVolume = 0.75f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("material_design_light"),
                layout = LayoutPacks.METRO,
                highContrastOverride = highContrast,
            ) {
                ParcelAudioBarContent(
                    audioState = state,
                    audioSettings = settings,
                    compact = false,
                    floatingOverlay = false,
                    onPrimaryAction = {},
                    onToggleMusicMute = {},
                    onVolumeChange = {},
                    onOpenSleepTimer = {},
                )
            }
        }
        composeRule.waitForIdle()

        // Docked METRO (CardStyle.FLAT, panelBorder == null) renders bottom divider at ~1.dp in standard mode
        val stdDividerHeight = composeRule.onNodeWithTag("parcel_audio_bar_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "Standard Metro parcel_audio_bar_divider height ($stdDividerHeight) must stay ~1.dp",
            stdDividerHeight >= 0.5.dp && stdDividerHeight <= 1.5.dp,
        )

        // In High Contrast mode, docked METRO bottom divider scales to >= 2.dp while controls keep 48.dp targets
        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()

        val hcDividerHeight = composeRule.onNodeWithTag("parcel_audio_bar_divider")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
            .height
        assertTrue(
            "High Contrast Metro parcel_audio_bar_divider height ($hcDividerHeight) must be >= 2.dp",
            hcDividerHeight >= 2.dp,
        )
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun hostWiredParcelAudioBarSwitchesToCompactAcrossPhoneContainersAtNormalAndLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setAudio { it.copy(musicOn = true, musicVolume = 0.6f, masterMuted = false) }
        host.parcelAudio.setCustomMusicUrl("https://stream.example.test/midnight-synth-radio.mp3")
        host.cancelSleepTimer()

        var containerWidth by mutableStateOf(360.dp)
        var fontScale by mutableFloatStateOf(1.0f)

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        Box(Modifier.size(width = containerWidth, height = 240.dp)) {
                            ParcelAudioBar(
                                host = host,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            for (width in listOf(360.dp, 411.dp)) {
                for (scale in listOf(1.0f, 1.3f)) {
                    composeRule.runOnUiThread {
                        containerWidth = width
                        fontScale = scale
                    }
                    composeRule.waitForIdle()

                    // Must resolve compact mode automatically from container width
                    composeRule.onNodeWithTag("parcel_audio_bar_mute_button").assertDoesNotExist()
                    composeRule.onNodeWithTag("parcel_audio_bar_beat_haptics_button").assertDoesNotExist()

                    val barBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "Bar right (${barBounds.right}) must fit within $width at ${scale}x",
                        barBounds.right <= width + 0.5.dp,
                    )

                    val titleBounds = composeRule.onNodeWithTag("parcel_audio_bar_title")
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "Title width (${titleBounds.width}) must stay >= 72.dp at $width / ${scale}x",
                        titleBounds.width >= 72.dp,
                    )

                    for (tag in listOf(
                        "parcel_audio_bar_sleep_timer_chip",
                        "parcel_audio_bar_primary_button",
                        "parcel_audio_bar_expand_toggle",
                    )) {
                        val node = composeRule.onNodeWithTag(tag)
                        val _ = node
                            .assertIsDisplayed()
                            .assertWidthIsAtLeast(48.dp)
                            .assertHeightIsAtLeast(48.dp)
                        val bounds = node.getUnclippedBoundsInRoot()
                        assertTrue(
                            "$tag ($bounds) must stay within $width at ${scale}x",
                            bounds.left >= -0.5.dp && bounds.right <= width + 0.5.dp,
                        )
                    }
                }
            }
        } finally {
            host.cancelSleepTimer()
            host.parcelAudio.setCustomMusicUrl("")
        }
    }

    @Test
    fun floatingLiquidGlass336dpAt13xDefersInlineBadgeToExpandedRowAndPreservesTitleAndTimer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setAudio { it.copy(musicOn = true, musicVolume = 0.65f, masterMuted = false) }
        host.parcelAudio.setCustomMusicUrl("https://stream.example.test/liquid-glass-lounge.mp3")
        host.startSleepTimer(durationMinutes = 30, fadeSeconds = 30)

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = 1.3f),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.LIQUID_GLASS,
                    ) {
                        Box(Modifier.size(width = 336.dp, height = 240.dp)) {
                            ParcelAudioBar(
                                host = host,
                                floatingOverlay = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Collapsed row defers badge, keeps sleep timer chip and legible title, and keeps status on primary button
            composeRule.onNodeWithTag("parcel_audio_bar_badge").assertDoesNotExist()
            composeRule.onNodeWithTag("parcel_audio_bar_mute_button").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_sleep_timer_chip")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val primaryButton = composeRule.onNodeWithTag("parcel_audio_bar_primary_button")
            val _ = primaryButton
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assert(
                    SemanticsMatcher("primary button preserves status badge stateDescription") { node ->
                        !node.config.getOrNull(SemanticsProperties.StateDescription).isNullOrBlank()
                    },
                )

            val titleBounds = composeRule.onNodeWithTag("parcel_audio_bar_title")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Deferred badge should preserve legible title width (${titleBounds.width}) >= 72.dp at 336.dp / 1.3x",
                titleBounds.width >= 72.dp,
            )

            for (tag in listOf(
                "parcel_audio_bar_title",
                "parcel_audio_bar_sleep_timer_chip",
                "parcel_audio_bar_primary_button",
                "parcel_audio_bar_expand_toggle",
            )) {
                val bounds = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
                assertTrue(
                    "Collapsed $tag ($bounds) must stay within 336.dp container",
                    bounds.left >= -0.5.dp && bounds.right <= 336.5.dp,
                )
            }

            // Expanding reveals deferred status badge alongside compact controls without overflowing 336.dp
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_expand_toggle").performClick()
            composeRule.waitForIdle()

            val expandedBadgeBounds = composeRule.onNodeWithTag("parcel_audio_bar_badge")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "Expanded badge ($expandedBadgeBounds) must stay within 336.dp container",
                expandedBadgeBounds.left >= -0.5.dp && expandedBadgeBounds.right <= 336.5.dp,
            )
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_mute_button")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("parcel_audio_bar_volume_slider").assertIsDisplayed()
        } finally {
            host.cancelSleepTimer()
            host.parcelAudio.setCustomMusicUrl("")
        }
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-land")
    fun capped360dpOrbitalHudContainerResolvesCompactModeInsideWideViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setAudio { it.copy(musicOn = true, musicVolume = 0.7f, masterMuted = false) }
        host.parcelAudio.setCustomMusicUrl("https://stream.example.test/orbital-canopy-radio.mp3")
        host.cancelSleepTimer()

        var fontScale by mutableFloatStateOf(1.0f)

        try {
            composeRule.setContent {
                val baseDensity = LocalDensity.current
                CompositionLocalProvider(
                    LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
                ) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.ORBITAL,
                    ) {
                        Box(Modifier.size(width = 840.dp, height = 240.dp)) {
                            ParcelAudioBar(
                                host = host,
                                floatingOverlay = true,
                                modifier = Modifier
                                    .widthIn(max = 360.dp)
                                    .fillMaxWidth(),
                            )
                        }
                    }
                }
            }

            for (scale in listOf(1.0f, 1.3f)) {
                composeRule.runOnUiThread { fontScale = scale }
                composeRule.waitForIdle()

                // Despite 840dp window width, the 360dp container cap must engage compact mode
                composeRule.onNodeWithTag("parcel_audio_bar_mute_button").assertDoesNotExist()
                composeRule.onNodeWithTag("parcel_audio_bar_beat_haptics_button").assertDoesNotExist()

                val barBounds = composeRule.onNodeWithTag("parcel_audio_bar")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Orbital bar right (${barBounds.right}) must fit within 360.dp cap at ${scale}x",
                    barBounds.right <= 360.5.dp,
                )

                val titleBounds = composeRule.onNodeWithTag("parcel_audio_bar_title")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Orbital title width (${titleBounds.width}) must stay >= 72.dp at ${scale}x",
                    titleBounds.width >= 72.dp,
                )

                for (tag in listOf(
                    "parcel_audio_bar_sleep_timer_chip",
                    "parcel_audio_bar_primary_button",
                    "parcel_audio_bar_expand_toggle",
                )) {
                    val bounds = composeRule.onNodeWithTag(tag)
                        .assertIsDisplayed()
                        .getUnclippedBoundsInRoot()
                    assertTrue(
                        "Orbital $tag ($bounds) must stay within 360.dp cap at ${scale}x",
                        bounds.left >= -0.5.dp && bounds.right <= 360.5.dp,
                    )
                }
            }
        } finally {
            host.cancelSleepTimer()
            host.parcelAudio.setCustomMusicUrl("")
        }
    }

    @Test
    fun win95ParcelAudioControlsRenderRaisedToSunkenBevelsAndSingleFocusRing() {
        var settings by mutableStateOf(AudioSettings(musicOn = true, musicVolume = 0.65f))
        var beatHapticsEnabled by mutableStateOf(false)
        var primaryClicks = 0
        var inputModeManager: InputModeManager? = null
        val state = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/live",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Win95 FM"),
        )

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                ParcelAudioBarContent(
                    audioState = state,
                    audioSettings = settings,
                    compact = false,
                    onPrimaryAction = { primaryClicks++ },
                    onToggleMusicMute = { settings = settings.copy(musicOn = !settings.musicOn) },
                    onVolumeChange = { settings = settings.copy(musicVolume = it) },
                    beatHapticsEnabled = beatHapticsEnabled,
                    onToggleBeatHaptics = { beatHapticsEnabled = !beatHapticsEnabled },
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        composeRule.waitForIdle()

        // 1. Focus ring checks before touch mode: single LinkpointFocusRingElement, zero LinkpointFocusIndication.
        val actionTags = listOf("parcel_audio_bar_primary_button", "parcel_audio_bar_expand_toggle")
        val toggleTags = listOf("parcel_audio_bar_beat_haptics_button", "parcel_audio_bar_mute_button")
        for (tag in actionTags + toggleTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.requestFocus().assertIsFocused()
            val focusedMods = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            assertEquals(
                "$tag must attach exactly one LinkpointFocusRingElement",
                1,
                focusedMods.count { it.javaClass.simpleName == "LinkpointFocusRingElement" },
            )
            assertEquals(
                "$tag must not pair LocalIndication LinkpointFocusIndication",
                0,
                focusedMods.count { it.toString().contains("LinkpointFocusIndication") },
            )
        }

        // 2. Action buttons: raised at rest, sunken while pressed, raised on release.
        for (tag in actionTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

            val idleBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertEquals("Win95 $tag must attach one Bevel3DFrameElement", 1, idleBevels.size)
            assertEquals(2.dp, idleBevels.single().strokeWidth)
            assertTrue(idleBevels.single().doubleBevel)
            assertFalse("Idle Win95 $tag bevel must be raised", idleBevels.single().sunken)

            val _ = node.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressedBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertTrue("Pressed Win95 $tag bevel must be sunken", pressedBevels.single().sunken)

            val _ = node.performTouchInput { up() }
            composeRule.waitForIdle()
            val releasedBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertFalse("Released Win95 $tag bevel must return to raised", releasedBevels.single().sunken)
        }
        assertEquals(1, primaryClicks)

        // 3. Toggle buttons: raised when unchecked, sunken while pressed and while checked.
        for (tag in toggleTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

            val idleBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertEquals("Win95 $tag must attach one Bevel3DFrameElement", 1, idleBevels.size)
            assertEquals(2.dp, idleBevels.single().strokeWidth)
            assertTrue(idleBevels.single().doubleBevel)
            assertFalse("Unchecked Win95 $tag bevel must be raised", idleBevels.single().sunken)

            val _ = node.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressedBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertTrue("Pressed Win95 $tag bevel must be sunken", pressedBevels.single().sunken)

            val _ = node.performTouchInput { up() }
            composeRule.waitForIdle()
            val checkedBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertTrue("Checked Win95 $tag bevel must stay sunken after toggle", checkedBevels.single().sunken)
        }
    }

    private fun collectSubtreeModifiers(root: LayoutInfo): List<Modifier.Element> {
        val out = mutableListOf<Modifier.Element>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    out += element
                }
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = runCatching { childrenMethod?.invoke(current) as? List<*> }.getOrNull().orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return out
    }

    private fun captureNodeBitmap(rootView: View, tag: String): Bitmap {
        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }

    @Test
    fun frutigerAeroParcelAudioBarAlertSkipsSecondGlossPassAndClearsHostWhenGlassOffOrHighContrast() {
        var glassEnabled by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var rootInAeroGlossHost = true
        var alertContainerColor = Color.Unspecified
        var errorCs: androidx.compose.material3.ColorScheme? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aero"),
                layout = LayoutPacks.FRUTIGER_AERO,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    rootInAeroGlossHost = LocalAeroGlossHost.current
                    errorCs = MaterialTheme.colorScheme
                    alertContainerColor = MaterialTheme.colorScheme.errorContainer
                    ParcelAudioBarContent(
                        audioState = ParcelAudioState(
                            activeMusicUrl = "https://radio.example.com/live",
                            music = StreamStatus.ERROR,
                            musicMessage = "Stream offline",
                        ),
                        audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f),
                        compact = false,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertFalse("Root outside ParcelAudioBarContent must not be an Aero gloss host", rootInAeroGlossHost)
        val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert").assertIsDisplayed()

        // Verify that nested parcel_audio_bar_alert inside an active Aero gloss host suppresses
        // the second gloss pass while preserving its semantic errorContainer fill.
        val cs = requireNotNull(errorCs)
        val nestedAlertPolicy = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = SurfaceTreatment.GLOSS,
            colorScheme = cs,
            glassEnabled = true,
            resolvedContainerColor = alertContainerColor,
            defaultBorder = null,
            inAeroGlossHost = true,
        )
        assertFalse(
            "parcel_audio_bar_alert inside Aero gloss host must not paint a second gloss shader pass",
            nestedAlertPolicy.useShaderBackdrop,
        )
        assertEquals(
            "parcel_audio_bar_alert must preserve semantic errorContainer fill inside Aero gloss host",
            alertContainerColor,
            nestedAlertPolicy.surfaceColor,
        )

        glassEnabled = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert").assertIsDisplayed()

        glassEnabled = true
        highContrast = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_audio_bar_alert").assertIsDisplayed()
    }
}
