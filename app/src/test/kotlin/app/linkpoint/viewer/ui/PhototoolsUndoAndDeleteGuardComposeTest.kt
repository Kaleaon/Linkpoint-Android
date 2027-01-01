package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.PhotoLookFilter
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhototoolsUndoAndDeleteGuardComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun resetLookShowsUndoSnackbarAndSkipsWhenAlreadyDefault() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.auroraWeather.resetCinematicLook()

        val customLook = CinematicLookSettings.DEFAULT.copy(
            lookFilter = PhotoLookFilter.entries.first { it != CinematicLookSettings.DEFAULT.lookFilter },
            exposureEv = 0.75f,
            contrast = 1.25f,
            saturation = 1.15f,
        )
        host.auroraWeather.updateCinematicLook(customLook)
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(Modifier.fillMaxSize()) {
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = CameraRig(),
                        )
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()

        // Reset from modified look -> resets immediately and offers Undo.
        val _ = composeRule.onNodeWithTag("phototools_reset_cinematic").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(CinematicLookSettings.DEFAULT, host.cinematicLook.value)
        val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(customLook, host.cinematicLook.value)

        // Reset again when already at DEFAULT -> no undo snackbar shown.
        host.auroraWeather.resetCinematicLook()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_reset_cinematic").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertNull(
            "Resetting an already-default look must not show an undo snackbar",
            snackbarHostState.currentSnackbarData,
        )
    }

    @Test
    fun resetCamShowsUndoSnackbarAndRestoresOrbitFovAndRoll() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rig = CameraRig().apply {
            yaw = 1.45f
            pitch = -0.35f
            distance = 2.4f
            fovDegrees = 38f
            rollDegrees = 14f
        }
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(Modifier.fillMaxSize()) {
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = rig,
                        )
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_reset_cam").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(60f, rig.fovDegrees, 0.001f)
        assertEquals(0f, rig.rollDegrees, 0.001f)

        val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(1.45f, rig.yaw, 0.001f)
        assertEquals(-0.35f, rig.pitch, 0.001f)
        assertEquals(2.4f, rig.distance, 0.001f)
        assertEquals(38f, rig.fovDegrees, 0.001f)
        assertEquals(14f, rig.rollDegrees, 0.001f)
    }

    @Test
    fun overwriteCameraBookmarkShowsUndoSnackbarAndRestoresPreviousBookmark() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.cameraBookmarks.value) {
            host.removeCameraBookmark(existing.name)
        }
        val original = CameraBookmark(
            id = "bm_hero",
            name = "Hero Shot",
            yaw = 0.6f,
            pitch = 0.15f,
            distance = 3.2f,
            fovDegrees = 45f,
            rollDegrees = -6f,
        )
        host.addCameraBookmark(original)
        val rig = CameraRig().apply {
            yaw = 2.2f
            pitch = -0.4f
            distance = 1.6f
            fovDegrees = 72f
            rollDegrees = 12f
        }
        val snackbarHostState = SnackbarHostState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    Box(Modifier.fillMaxSize()) {
                        PhototoolsDrawer(
                            host = host,
                            cameraRig = rig,
                        )
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_camera_presets").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_overwrite_bookmark_${original.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        val overwritten = host.cameraBookmarks.value.single { it.id == original.id }
        assertEquals(72f, overwritten.fovDegrees, 0.001f)

        val _ = composeRule.onNodeWithText("Undo").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val restored = host.cameraBookmarks.value.single { it.id == original.id }
        assertEquals(original, restored)
    }

    @Test
    fun deleteSavedLookRequiresConfirmationAndRespectsCancelAndConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.savedLookPresets.value) {
            host.auroraWeather.deleteSavedLookPreset(existing.id)
        }
        host.auroraWeather.updateCinematicLook(
            CinematicLookSettings.DEFAULT.copy(exposureEv = 0.5f),
        )
        host.auroraWeather.saveCurrentLookPreset("Sunset Glow")
        val saved = host.savedLookPresets.value.single { it.name == "Sunset Glow" }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_look").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_look_grading").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_delete_look_${saved.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.savedLookPresets.value.any { it.id == saved.id })

        // Cancel leaves saved look intact.
        val _ = composeRule.onNodeWithTag("phototools_delete_look_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.savedLookPresets.value.any { it.id == saved.id })

        // Confirm deletes saved look.
        val _ = composeRule.onNodeWithTag("phototools_delete_look_${saved.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_delete_look_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.savedLookPresets.value.none { it.id == saved.id })
    }

    @Test
    fun deleteCameraRailRequiresConfirmationAndRespectsCancelAndConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.cameraRails.value) {
            host.removeCameraRail(existing.id)
        }
        val rail = CameraRail(
            id = "rail_orbit",
            name = "Hero Dolly",
            keyframes = listOf(
                CameraBookmark(id = "k1", name = "A", yaw = 0f, pitch = 0.1f, distance = 4f),
                CameraBookmark(id = "k2", name = "B", yaw = 1f, pitch = 0.2f, distance = 2.5f),
            ),
            durationSeconds = 4f,
        )
        host.addCameraRail(rail)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_camera_rail").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_delete_rail_${rail.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.cameraRails.value.any { it.id == rail.id })

        // Cancel preserves rail.
        val _ = composeRule.onNodeWithTag("phototools_delete_rail_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.cameraRails.value.any { it.id == rail.id })

        // Confirm removes rail.
        val _ = composeRule.onNodeWithTag("phototools_delete_rail_${rail.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_delete_rail_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.cameraRails.value.none { it.id == rail.id })
    }

    @Test
    fun deleteCameraBookmarkRequiresConfirmationAndRespectsCancelAndConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.cameraBookmarks.value) {
            host.removeCameraBookmark(existing.name)
        }
        val bookmark = CameraBookmark(
            id = "bm_keep_or_delete",
            name = "Portrait Close-up",
            yaw = 0.4f,
            pitch = 0.1f,
            distance = 2.0f,
            fovDegrees = 50f,
            rollDegrees = 0f,
        )
        host.addCameraBookmark(bookmark)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = CameraRig(),
                )
            }
        }

        val _ = composeRule.onNodeWithTag("phototools_tab_camera").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_accordion_camera_presets").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("phototools_delete_bookmark_${bookmark.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(host.cameraBookmarks.value.any { it.id == bookmark.id })

        // Cancel preserves bookmark.
        val _ = composeRule.onNodeWithTag("phototools_delete_bookmark_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.cameraBookmarks.value.any { it.id == bookmark.id })

        // Confirm removes bookmark.
        val _ = composeRule.onNodeWithTag("phototools_delete_bookmark_${bookmark.id}").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("phototools_delete_bookmark_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.cameraBookmarks.value.none { it.id == bookmark.id })
    }

    @Test
    fun deleteSavedGraphicsPresetRequiresConfirmationAndRespectsCancelAndConfirm() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.savedGraphicsPresets.value) {
            host.deleteSavedGraphicsPreset(existing.name)
        }
        val _ = host.saveGraphicsPreset("Studio Ultra")
        assertTrue(host.savedGraphicsPresets.value.any { it.name == "Studio Ultra" })

        composeRule.setContent {
            val palette = Palettes.ALL.first()
            LinkpointTheme(palette = palette) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                ) {
                    GraphicsSettingsPanel(
                        host = host,
                        presetGroup = PaletteFamily.entries.first(),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("settings_delete_preset_studio_ultra").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.savedGraphicsPresets.value.any { it.name == "Studio Ultra" })

        // Cancel preserves preset.
        val _ = composeRule.onNodeWithTag("settings_delete_preset_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.savedGraphicsPresets.value.any { it.name == "Studio Ultra" })

        // Confirm removes preset.
        val _ = composeRule.onNodeWithTag("settings_delete_preset_studio_ultra").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_delete_preset_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.savedGraphicsPresets.value.none { it.name == "Studio Ultra" })
    }

    @Test
    fun deleteStreamBookmarkRequiresConfirmationAndRespectsCancel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        for (existing in host.parcelAudio.bookmarks.value) {
            val _ = host.parcelAudio.removeBookmark(existing.id)
        }
        val added = host.parcelAudio.addBookmark(
            label = "Ambient Lounge",
            url = "https://stream.example.test/ambient.mp3",
        )
        val bookmarkId = requireNotNull(added).id

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val snackbarHostState = remember { SnackbarHostState() }
                CompositionLocalProvider(LocalSnackbarHostState provides snackbarHostState) {
                    SoundScreen(host = host)
                }
            }
        }

        val list = composeRule.onNodeWithTag("sound_mixer_list")
        val _ = list.performScrollToNode(hasTestTag("sound_panel_toggle_parcel_music"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_panel_toggle_parcel_music").performClick()
        composeRule.waitForIdle()
        val _ = list.performScrollToNode(hasTestTag("sound_bookmarks_accordion"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_bookmarks_accordion").performClick()
        composeRule.waitForIdle()
        val _ = list.performScrollToNode(hasTestTag("sound_bookmark_row_$bookmarkId"))
        composeRule.waitForIdle()

        // Open overflow -> tap Delete -> Cancel keeps bookmark intact.
        val _ = composeRule.onNodeWithTag("sound_bookmark_more_$bookmarkId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_$bookmarkId").performClick()
        composeRule.waitForIdle()
        assertTrue(host.parcelAudio.bookmarks.value.any { it.id == bookmarkId })

        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_dismiss").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.parcelAudio.bookmarks.value.any { it.id == bookmarkId })

        // Open overflow -> tap Delete -> Confirm deletes bookmark.
        val _ = composeRule.onNodeWithTag("sound_bookmark_more_$bookmarkId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_$bookmarkId").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sound_bookmark_delete_confirm").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertTrue(host.parcelAudio.bookmarks.value.none { it.id == bookmarkId })
    }
}
