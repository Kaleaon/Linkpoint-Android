package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.media.CastMediaSource
import app.linkpoint.viewer.media.CastRouteState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CastControlsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    private fun assertPhoneStressInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        val castState = CastRouteState(
            isPlayServicesAvailable = true,
            isCastAvailable = true,
            isConnected = true,
            deviceName = "Living Room Speaker",
            activeSource = CastMediaSource.PARCEL_MUSIC,
            activeMediaTitle = "Lofi Chill Radio",
            isRemotePlaying = true,
            remoteVolume = 0.72f,
        )
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CastRouteButton(
                                castState = castState,
                                onClick = {},
                                testTag = "cast_stress_button",
                            )
                            ActiveCastRouteStrip(
                                castState = castState,
                                onTogglePlayPause = {},
                                onStop = {},
                                onVolumeChange = {},
                                onDisconnect = {},
                                testTagPrefix = "cast_stress_strip",
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "cast_controls",
            surfaceDisplayName = "Cast Controls",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )
        assertTrue(
            "Expected zero layout invariant violations for $configName, got:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun castRouteButtonHidesWhenCastUnavailableAndShowsWhenAvailable() {
        var clicked = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CastRouteButton(
                    castState = CastRouteState(isPlayServicesAvailable = false, isCastAvailable = false),
                    onClick = { clicked = true },
                    testTag = "test_cast_hidden",
                )
                CastRouteButton(
                    castState = CastRouteState(isPlayServicesAvailable = true, isCastAvailable = true),
                    onClick = { clicked = true },
                    testTag = "test_cast_visible",
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("test_cast_hidden").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("test_cast_visible").assertIsDisplayed().performClick()
        assertTrue(clicked)
    }

    @Test
    fun activeCastRouteStripShowsDeviceVoiceAssuranceAndActionsWhenConnected() {
        var toggleCount = 0
        var stopCount = 0
        var disconnectCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ActiveCastRouteStrip(
                    castState = CastRouteState(
                        isPlayServicesAvailable = true,
                        isCastAvailable = true,
                        isConnected = true,
                        deviceName = "Living Room Speaker",
                        activeSource = CastMediaSource.PARCEL_MUSIC,
                        activeMediaTitle = "Lofi Chill Radio",
                        isRemotePlaying = true,
                        remoteVolume = 0.72f,
                    ),
                    onTogglePlayPause = { toggleCount++ },
                    onStop = { stopCount++ },
                    onVolumeChange = {},
                    onDisconnect = { disconnectCount++ },
                    testTagPrefix = "test_strip",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("test_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("test_strip_play_pause").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("test_strip_stop").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("test_strip_disconnect").assertIsDisplayed().performClick()
        assertTrue(toggleCount == 1)
        assertTrue(stopCount == 1)
        assertTrue(disconnectCount == 1)
    }

    @Test
    fun activeCastRouteStripRendersInMetroLayoutPackWithAllControlsClickable() {
        var toggleCount = 0
        var stopCount = 0
        var disconnectCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                ActiveCastRouteStrip(
                    castState = CastRouteState(
                        isPlayServicesAvailable = true,
                        isCastAvailable = true,
                        isConnected = true,
                        deviceName = "Living Room TV",
                        activeSource = CastMediaSource.PARCEL_VIDEO,
                        activeMediaTitle = "Live Concert Stream",
                        activeMediaSubtitle = "Main Stage",
                        isRemotePlaying = true,
                        remoteVolume = 0.65f,
                    ),
                    onTogglePlayPause = { toggleCount++ },
                    onStop = { stopCount++ },
                    onVolumeChange = {},
                    onDisconnect = { disconnectCount++ },
                    testTagPrefix = "metro_strip",
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("metro_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("metro_strip_volume").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("metro_strip_play_pause").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("metro_strip_stop").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("metro_strip_disconnect").assertIsDisplayed().performClick()
        assertTrue(toggleCount == 1)
        assertTrue(stopCount == 1)
        assertTrue(disconnectCount == 1)
    }

    @Test
    fun soundScreenShowsCastRouteButtonAndActiveStripWhenCastConnected() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.castCoordinator.setRouteStateForTesting(
            CastRouteState(
                isPlayServicesAvailable = true,
                isCastAvailable = true,
                isConnected = true,
                deviceName = "Studio Speaker",
                activeSource = CastMediaSource.PARCEL_MUSIC,
                activeMediaTitle = "Grid Radio",
                isRemotePlaying = true,
                remoteVolume = 0.6f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SoundScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToKey("parcel_music_stream")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_music_cast_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip").assertIsDisplayed()
    }

    @Test
    fun parcelCastStripDispatchesUserPlayPauseAndStopThroughParcelTransport() {
        val state = mutableStateOf(
            CastRouteState(
                isConnected = true,
                activeSource = CastMediaSource.PARCEL_MUSIC,
                isRemotePlaying = true,
            ),
        )
        val requests = mutableListOf<String>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAudioCastRouteStrip(
                    castState = state.value,
                    onPlay = { requests += "play" },
                    onPause = { requests += "pause" },
                    onStop = { requests += "stop" },
                    onVolumeChange = {},
                    onDisconnect = {},
                )
            }
        }
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip_play_pause").performClick()
        assertTrue(requests == listOf("pause"))
        composeRule.runOnIdle { state.value = state.value.copy(isRemotePlaying = false) }
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip_play_pause").performClick()
        val _ = composeRule.onNodeWithTag("sound_music_cast_strip_stop").performClick()
        assertTrue(requests == listOf("pause", "play", "stop"))
    }

    private fun assertCastControlsPhoneInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScales: List<Float>,
    ) {
        var activeFontScale by mutableFloatStateOf(fontScales.first())
        RuntimeEnvironment.setFontScale(activeFontScale)

        val connectedState = CastRouteState(
            isPlayServicesAvailable = true,
            isCastAvailable = true,
            isConnected = true,
            deviceName = "Living Room Speaker",
            activeSource = CastMediaSource.PARCEL_MUSIC,
            activeMediaTitle = "Lofi Chill Radio",
            activeMediaSubtitle = "Main Stage",
            isRemotePlaying = true,
            remoteVolume = 0.72f,
        )

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        CastRouteButton(
                            castState = connectedState,
                            onClick = {},
                            testTag = "stress_cast_route_button",
                        )
                        ActiveCastRouteStrip(
                            castState = connectedState,
                            onTogglePlayPause = {},
                            onStop = {},
                            onVolumeChange = {},
                            onDisconnect = {},
                            testTagPrefix = "stress_cast_strip",
                        )
                    }
                }
            }
        }

        for (scale in fontScales) {
            composeRule.runOnUiThread {
                activeFontScale = scale
            }
            composeRule.waitForIdle()

            val violations = LayoutInvariantChecker.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = "cast_controls",
                surfaceDisplayName = "Cast Controls",
                configName = "${configName}_font_${scale}x",
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                fontScale = scale,
            )
            assertTrue(
                "Unexpected layout invariant violations on Cast Controls " +
                    "(${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, ${scale}x): " +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun phone320dpCastControlsPassLayoutInvariants() {
        assertCastControlsPhoneInvariants(
            configName = "cast_controls_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScales = listOf(1.0f),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dpScaledFontCastControlsPassLayoutInvariants() {
        assertCastControlsPhoneInvariants(
            configName = "cast_controls_phone_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScales = listOf(1.0f, 1.5f, 2.0f),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun castControlsPassPhone320dpInvariants() {
        assertPhoneStressInvariants(
            configName = "cast_controls_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun castControlsPassPhone360dpFontScale1_5xInvariants() {
        assertPhoneStressInvariants(
            configName = "cast_controls_phone_360dp_1.5x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun castControlsPassPhone360dpFontScale2_0xInvariants() {
        assertPhoneStressInvariants(
            configName = "cast_controls_phone_360dp_2.0x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 2.0f,
        )
    }

    @Test
    fun activeCastRouteStripStacksDisconnectBelowStatusOnCompactWidthAndLargeFont() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        ActiveCastRouteStrip(
                            castState = CastRouteState(
                                isPlayServicesAvailable = true,
                                isCastAvailable = true,
                                isConnected = true,
                                deviceName = "Living Room Speaker",
                                activeSource = CastMediaSource.PARCEL_MUSIC,
                                activeMediaTitle = "Lofi Chill Radio",
                                isRemotePlaying = true,
                                remoteVolume = 0.72f,
                            ),
                            onTogglePlayPause = {},
                            onStop = {},
                            onVolumeChange = {},
                            onDisconnect = {},
                            testTagPrefix = "compact_strip",
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val statusBounds = composeRule.onNodeWithText("Living Room Speaker", substring = true).getUnclippedBoundsInRoot()
        val disconnectBounds = composeRule.onNodeWithTag("compact_strip_disconnect")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Disconnect button (${disconnectBounds.top}) to stack below status text (${statusBounds.bottom})",
            disconnectBounds.top >= statusBounds.bottom,
        )
    }
}
