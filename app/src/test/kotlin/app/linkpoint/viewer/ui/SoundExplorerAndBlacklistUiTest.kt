package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.audio.SoundHistoryEntry
import app.linkpoint.core.audio.SoundSourceCategory
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class SoundExplorerAndBlacklistUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun createHost(prefsName: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp))
    }

    @Test
    fun soundExplorerFiltersDeduplicatesAndDispatchesAllPerEntryActions() {
        val avatarSoundId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val objectSoundId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee")
        val avatarId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val objectId = UUID.fromString("20000000-0000-4000-8000-000000000002")

        val entries = listOf(
            SoundHistoryEntry(
                id = 1L,
                soundId = avatarSoundId,
                objectId = avatarId,
                ownerId = avatarId,
                label = "Loud Gesture",
                sourceCategory = SoundSourceCategory.AVATAR,
                worldPosition = Vec3(120f, 130f, 25f),
                distanceMeters = 4.2f,
                looping = false,
                active = false,
                timestampMs = 1_700_000_000_000L,
            ),
            SoundHistoryEntry(
                id = 2L,
                soundId = avatarSoundId,
                objectId = avatarId,
                ownerId = avatarId,
                label = "Loud Gesture",
                sourceCategory = SoundSourceCategory.AVATAR,
                worldPosition = Vec3(120f, 130f, 25f),
                distanceMeters = 4.2f,
                looping = false,
                active = false,
                timestampMs = 1_699_999_999_000L,
            ),
            SoundHistoryEntry(
                id = 3L,
                soundId = objectSoundId,
                objectId = objectId,
                ownerId = avatarId,
                label = "Radio Box",
                sourceCategory = SoundSourceCategory.OBJECT,
                worldPosition = Vec3(140f, 150f, 26f),
                distanceMeters = 9.5f,
                looping = true,
                active = true,
                timestampMs = 1_699_999_998_000L,
            ),
        )

        var logPaused by mutableStateOf(false)
        var previewingSoundId by mutableStateOf<UUID?>(null)
        var stopAllClicks = 0
        val playedLocally = mutableListOf<UUID>()
        var stopLocalClicks = 0
        val lookAtEntries = mutableListOf<SoundHistoryEntry>()
        val stoppedSounds = mutableListOf<UUID>()
        val tempBlacklisted = mutableListOf<SoundHistoryEntry>()
        val permBlacklisted = mutableListOf<SoundHistoryEntry>()
        val mutedEntries = mutableListOf<SoundHistoryEntry>()
        val copiedUuids = mutableListOf<UUID>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SoundExplorerSection(
                        entries = entries,
                        activeChannelCount = 1,
                        logPaused = logPaused,
                        previewingSoundId = previewingSoundId,
                        blacklistedSoundIds = emptySet(),
                        permanentBlacklistedSoundIds = emptySet(),
                        selfAvatarId = null,
                        onTogglePauseLog = { logPaused = it },
                        onStopAllSounds = { stopAllClicks++ },
                        onPlayLocally = {
                            playedLocally += it
                            previewingSoundId = it
                        },
                        onStopLocally = {
                            stopLocalClicks++
                            previewingSoundId = null
                        },
                        onLookAt = { lookAtEntries += it },
                        onStopSound = { stoppedSounds += it },
                        onBlacklistTemporary = { tempBlacklisted += it },
                        onBlacklistPermanent = { permBlacklisted += it },
                        onMuteSource = { mutedEntries += it },
                        onCopySoundUuid = { copiedUuids += it },
                    )
                }
            }
        }

        // Toggle Pause Log and click Stop All Sounds.
        val _ = composeRule.onNodeWithTag("sound_explorer_pause_log").performClick()
        assertTrue(logPaused)
        val _ = composeRule.onNodeWithTag("sound_explorer_stop_all").performClick()
        assertEquals(1, stopAllClicks)

        // Filter to Objects -> only row 3 visible.
        val _ = composeRule.onNodeWithTag("sound_explorer_filter_objects").performClick()
        val _ = composeRule.onNodeWithTag("sound_explorer_row_3").assertIsDisplayed()
        composeRule.onNodeWithTag("sound_explorer_row_1").assertDoesNotExist()

        // Filter to All and enable Repeated Asset deduplication -> row 2 collapses into row 1.
        val _ = composeRule.onNodeWithTag("sound_explorer_filter_all").performClick()
        val _ = composeRule.onNodeWithTag("sound_explorer_deduplicate").performClick()
        val _ = composeRule.onNodeWithTag("sound_explorer_row_1").assertIsDisplayed()
        composeRule.onNodeWithTag("sound_explorer_row_2").assertDoesNotExist()

        // Expand row 3 (active object sound) and verify all per-entry actions.
        val _ = composeRule.onNodeWithTag("sound_explorer_row_3").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("sound_explorer_play_local_3").performScrollTo().performClick()
        assertEquals(listOf(objectSoundId), playedLocally)
        val _ = composeRule.onNodeWithTag("sound_explorer_stop_local_3").performScrollTo().performClick()
        assertEquals(1, stopLocalClicks)
        val _ = composeRule.onNodeWithTag("sound_explorer_look_at_3").performScrollTo().performClick()
        assertEquals(listOf(entries[2]), lookAtEntries)
        val _ = composeRule.onNodeWithTag("sound_explorer_stop_3").performScrollTo().performClick()
        assertEquals(listOf(objectSoundId), stoppedSounds)
        val _ = composeRule.onNodeWithTag("sound_explorer_blacklist_temp_3").performScrollTo().performClick()
        assertEquals(listOf(entries[2]), tempBlacklisted)
        val _ = composeRule.onNodeWithTag("sound_explorer_blacklist_perm_3").performScrollTo().performClick()
        assertEquals(listOf(entries[2]), permBlacklisted)
        val _ = composeRule.onNodeWithTag("sound_explorer_mute_source_3").performScrollTo().performClick()
        assertEquals(listOf(entries[2]), mutedEntries)
        val _ = composeRule.onNodeWithTag("sound_explorer_copy_uuid_3").performScrollTo().performClick()
        assertEquals(listOf(objectSoundId), copiedUuids)
    }

    @Test
    fun assetBlacklistScreenShowsPlaySoundPreviewAndRestoreForBlacklistedSounds() {
        val host = createHost("asset_blacklist_sound_preview_ui_test")
        val soundId = UUID.fromString("99999999-8888-4777-8666-555555555555")
        val added = host.derenderPermanent(
            id = soundId,
            name = "Annoying Airhorn",
            type = AssetBlacklistType.SOUND,
        )
        assertTrue(added)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                AssetBlacklistScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("blacklist_type_sound").performClick()
        val _ = composeRule.onNodeWithTag("blacklist_play_sound_$soundId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blacklist_restore_$soundId").assertIsDisplayed()

        // Restoring removes the sound from the blacklist immediately.
        val _ = composeRule.onNodeWithTag("blacklist_restore_$soundId").performClick()
        composeRule.waitForIdle()
        assertFalse(soundId in host.assetBlacklist.value.soundIds)
    }

    @Test
    fun soundControllerPauseLogAndStopActionsPreserveStateSafely() {
        val host = createHost("sound_controller_explorer_state_test")
        assertFalse(host.soundController.logPaused.value)

        host.soundController.setLogPaused(true)
        assertTrue(host.soundController.logPaused.value)

        host.soundController.stopSound(UUID.randomUUID())
        host.soundController.stopAllSounds()
        assertEquals(0, host.soundController.playing.value)

        host.soundController.setLogPaused(false)
        assertFalse(host.soundController.logPaused.value)
    }
}
