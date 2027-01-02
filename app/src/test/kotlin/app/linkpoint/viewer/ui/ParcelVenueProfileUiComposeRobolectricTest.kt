package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.ParcelVenueLocation
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.AvatarPbrMaterialsMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.RenderEngineBackend
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-port")
class ParcelVenueProfileUiComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHostWithActiveParcel(
        parcelName: String = "Neon Pulse Club",
        regionName: String = "Mainstage",
        parcelUuid: UUID = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
        deviceTierDefaults: DeviceTierDefaults = DeviceTierDefaults.STANDARD,
    ): ViewerHost {
        val application = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val sp = application.getSharedPreferences("venue_ui_test_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, deviceTierDefaults)
        val host = ViewerHost(application, prefs)
        host.setDrawDistanceMeters(96f)
        host.setMaxAvatarComplexity(80_000)
        host.setAudio { it.copy(musicOn = true, musicVolume = 0.45f, mediaOn = false) }
        host.session.voice.setMicrophoneMuted(true)
        host.parcelVenueProfileController.onLocationChanged(
            ParcelVenueLocation(
                gridScope = host.activeGridCacheKey.value,
                regionHandle = 123_456L,
                regionName = regionName,
                parcel = ParcelInfo(
                    localId = 9,
                    name = parcelName,
                    description = "",
                    areaSqm = 4096,
                    ownerId = null,
                    maxPrims = 1200,
                    totalPrims = 500,
                    musicUrl = "https://stream.example.com/club",
                    mediaUrl = "",
                    parcelId = parcelUuid,
                ),
                isConnected = true,
            ),
        )
        return host
    }

    @Test
    fun venueProfileSheetDisplaysCapturedSettingsAndSupportsOneTapSavePauseAndDelete() {
        val host = createHostWithActiveParcel()
        var closed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ParcelVenueProfileSheet(
                    host = host,
                    onClose = { closed = true },
                )
            }
        }

        composeRule.onNodeWithTag("venue_profile_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("venue_profile_location_subtitle")
            .assertIsDisplayed()
            .assertTextContains("Neon Pulse Club", substring = true)
        composeRule.onNodeWithTag("venue_profile_value_graphics")
            .assertTextContains("96 m Draw", substring = true)
        composeRule.onNodeWithTag("venue_profile_value_complexity")
            .assertTextContains("80k ARC", substring = true)
        composeRule.onNodeWithTag("venue_profile_value_music")
            .assertTextContains("45%", substring = true)
        composeRule.onNodeWithTag("venue_profile_value_media")
            .assertTextContains("Muted", substring = true)

        composeRule.onNodeWithTag("venue_profile_save_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val saved = host.parcelVenueProfileState.value.savedProfile
        assertNotNull("Save button must persist current parcel venue profile", saved)
        assertEquals(96f, saved!!.snapshot.drawDistanceMeters)
        assertEquals(80_000, saved.snapshot.maxAvatarComplexity)
        assertTrue(saved.autoRevertOnExit)

        // Pause profile in one tap.
        composeRule.onNodeWithTag("venue_profile_pause_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(host.parcelVenueProfileState.value.savedProfile!!.paused)

        // Toggle auto-revert switch off.
        composeRule.onNodeWithTag("venue_profile_auto_revert_switch").performClick()
        composeRule.waitForIdle()
        assertFalse(host.parcelVenueProfileState.value.savedProfile!!.autoRevertOnExit)

        // Delete / Reset to Default opens ConfirmDestructiveDialog before mutating state.
        composeRule.onNodeWithTag("venue_profile_delete_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNotNull(host.parcelVenueProfileState.value.savedProfile)
        composeRule.onNodeWithTag("venue_profile_delete_confirm")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNull(host.parcelVenueProfileState.value.savedProfile)

        // Close button invokes callback with >= 48dp target.
        composeRule.onNodeWithTag("venue_profile_close_button")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(closed)
    }

    @Test
    fun venueProfileSheetShowsDeviceCapsNoteOnConstrainedTier() {
        val host = createHostWithActiveParcel(deviceTierDefaults = DeviceTierDefaults.CONSTRAINED)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                ParcelVenueProfileSheet(
                    host = host,
                    onClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("venue_profile_device_caps_note")
            .assertIsDisplayed()
            .assertTextContains("hardware tier", substring = true)
    }

    @Test
    fun quickPrefsDrawerRendersVenueProfileCardWithOneTapActions() {
        val host = createHostWithActiveParcel()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }

        composeRule.onNodeWithTag("quick_prefs_accordion_parcel").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_prefs_venue_profile_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("quick_prefs_venue_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNotNull(host.parcelVenueProfileState.value.savedProfile)

        composeRule.onNodeWithTag("quick_prefs_venue_pause_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.parcelVenueProfileState.value.savedProfile!!.paused)

        composeRule.onNodeWithTag("quick_prefs_venue_delete_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNotNull(host.parcelVenueProfileState.value.savedProfile)
        composeRule.onNodeWithTag("quick_prefs_venue_delete_confirm")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNull(host.parcelVenueProfileState.value.savedProfile)
    }

    @Test
    fun venueProfileSheetDisplaysMatchedWorldPresetWithCustomAvatarControlsAndOpenGlEsReactively() {
        val host = createHostWithActiveParcel()
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setGpuSkinningEnabled(false)
            host.setMaxAvatarComplexity(95_000)
            host.setMaxNonImpostorAvatars(14)
            host.setAvatarLodFactor(2.25f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
            host.setAvatarDrawDistanceMeters(56f)
            host.setMaxAttachmentsPerAvatar(18)
            host.setAvatarPhysicsDetail(0.65f)
            host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                activeBackend = RenderEngineBackend.FILAMENT,
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("midnight")) {
                    ParcelVenueProfileSheet(
                        host = host,
                        onClose = {},
                    )
                }
            }

            composeRule.onNodeWithTag("venue_profile_value_graphics")
                .assertTextContains("High", substring = true)

            // Changing anti-aliasing on Filament updates the sheet reactively to Custom.
            val differingAa = if (GraphicsPreset.HIGH.antiAliasingMode == AntiAliasingMode.NONE) {
                AntiAliasingMode.MSAA_4X
            } else {
                AntiAliasingMode.NONE
            }
            composeRule.runOnIdle {
                host.setAntiAliasingMode(differingAa)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("venue_profile_value_graphics")
                .assertTextContains("Custom", substring = true)

            // Switching active backend to OpenGL ES excludes AA and reactively restores High.
            composeRule.runOnIdle {
                host.renderBackendStatus.value = host.renderBackendStatus.value.copy(
                    activeBackend = RenderEngineBackend.OPENGL_ES,
                )
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("venue_profile_value_graphics")
                .assertTextContains("High", substring = true)

            // Saving persists the matched world graphicsPresetKey.
            composeRule.onNodeWithTag("venue_profile_save_button").performClick()
            composeRule.waitForIdle()
            val saved = host.parcelVenueProfileState.value.savedProfile
            assertNotNull(saved)
            assertEquals(GraphicsPreset.HIGH.key, saved!!.snapshot.graphicsPresetKey)

            // Changing world preset reactively updates the summary row.
            composeRule.runOnIdle {
                host.applyGraphicsPreset(GraphicsPreset.LOW, scope = GraphicsPresetApplyScope.WORLD_ONLY)
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("venue_profile_value_graphics")
                .assertTextContains("Low", substring = true)
        } finally {
            host.close()
        }
    }

    @Test
    fun venueProfileSheetSummarizesAvatarBudgetsGovernorPriorityAndFriendsOnlyAndPersistsFullSnapshot() {
        val host = createHostWithActiveParcel()
        try {
            host.applyGraphicsPreset(GraphicsPreset.HIGH)
            host.setShadowDetail(0) // Makes world preset Custom
            host.setMaxAvatarComplexity(75_000)
            host.setMaxNonImpostorAvatars(14)
            host.setAvatarDrawDistanceMeters(56f)
            host.setAvatarLodFactor(1.5f)
            host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
            host.setMaxAttachmentsPerAvatar(16)
            host.setGpuSkinningEnabled(false)
            host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
            host.setRenderFriendsOnly(true)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("midnight")) {
                    ParcelVenueProfileSheet(
                        host = host,
                        onClose = {},
                    )
                }
            }

            composeRule.onNodeWithTag("venue_profile_value_graphics")
                .assertTextContains("Custom", substring = true)
            composeRule.onNodeWithTag("venue_profile_value_avatar_budgets")
                .assertTextContains("14 max", substring = true)
                .assertTextContains("56 m", substring = true)
                .assertTextContains("LOD 1.5x", substring = true)
                .assertTextContains("PBR Off", substring = true)
                .assertTextContains("16 att", substring = true)
                .assertTextContains("CPU skin", substring = true)
            composeRule.onNodeWithTag("venue_profile_value_governor_priority")
                .assertTextContains("Protect avatars", substring = true)
            composeRule.onNodeWithTag("venue_profile_value_friends_only")
                .assertTextContains("On", substring = true)

            composeRule.onNodeWithTag("venue_profile_save_button")
                .performScrollTo()
                .performClick()
            composeRule.waitForIdle()

            val saved = host.parcelVenueProfileState.value.savedProfile
            assertNotNull(saved)
            assertNull(saved!!.snapshot.graphicsPresetKey)
            assertNotNull(saved.snapshot.graphicsSnapshot)
            assertEquals(0, saved.snapshot.graphicsSnapshot!!.shadowDetail)
            assertEquals(14, saved.snapshot.graphicsSnapshot!!.maxNonImpostorAvatars)
            assertEquals(GovernorDegradationPriority.PROTECT_AVATARS.key, saved.snapshot.governorDegradationPriorityKey)
            assertEquals(true, saved.snapshot.renderFriendsOnly)
        } finally {
            host.close()
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test
    fun venueProfileSheetRendersSavedStateForVisualVerification() {
        val outputPath = System.getenv("LINKPOINT_CAPTURE_VENUE_SCREENSHOT") ?: return
        val host = createHostWithActiveParcel()
        host.applyGraphicsPreset(GraphicsPreset.HIGH)
        host.setShadowDetail(0)
        host.setDrawDistanceMeters(96f)
        host.setMaxAvatarComplexity(80_000)
        host.setMaxNonImpostorAvatars(14)
        host.setAvatarDrawDistanceMeters(56f)
        host.setAvatarLodFactor(1.5f)
        host.setAvatarPbrMaterialsMode(AvatarPbrMaterialsMode.OFF)
        host.setMaxAttachmentsPerAvatar(16)
        host.setGovernorDegradationPriority(GovernorDegradationPriority.PROTECT_AVATARS)
        host.setRenderFriendsOnly(true)
        val _ = host.saveCurrentParcelVenueProfile(autoRevertOnExit = true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("midnight")) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .width(388.dp)
                        .testTag("venue_profile_sheet_capture"),
                ) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        ParcelVenueProfileSheet(
                            host = host,
                            onClose = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("venue_profile_sheet_capture").captureRoboImage(
            filePath = outputPath,
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record),
        )
        val outFile = File(outputPath)
        assertTrue(outFile.exists() && outFile.length() > 0L)
    }
}
