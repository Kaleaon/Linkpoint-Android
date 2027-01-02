package app.linkpoint.viewer.ui

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.audio.SoundHistoryEntry
import app.linkpoint.core.audio.SoundSourceCategory
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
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
@Config(qualifiers = "w480dp-h1400dp")
class BlockedListComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setMuteEntries(host: ViewerHost, entries: List<MuteEntry>) {
        val field = host.session.javaClass.getDeclaredField("_muteList")
        field.isAccessible = true
        val flow = field.get(host.session) as MutableStateFlow<List<MuteEntry>>
        flow.value = entries
    }

    @Test
    fun summaryCardDisplaysLiveCountsAndSubViewAwareCtaAndOpensMatchingDialogMode() {
        val host = createHost("blocked_list_summary_cta_test")
        val residentId = UUID.fromString("11111111-2222-4333-8444-555555555555")
        val objectId = UUID.fromString("22222222-3333-4444-8555-666666666666")
        val soundId = UUID.fromString("33333333-4444-4555-8666-777777777777")

        setMuteEntries(
            host,
            listOf(
                MuteEntry(residentId, "Alex Mercer", MuteType.AGENT, MuteFlags.DEFAULT),
                MuteEntry(objectId, "Spam Greeter", MuteType.OBJECT, MuteFlags.DEFAULT),
            ),
        )
        assertTrue(host.derenderPermanent(soundId, "Airhorn Loop", AssetBlacklistType.SOUND))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_summary_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_summary_counts")
            .assertTextContains("Total: 3 · Residents: 1 · Objects: 1 · Sounds: 1")
        val _ = composeRule.onNodeWithTag("blocked_add_button")
            .assertTextContains("Block resident")

        // Switch to Objects sub-view -> CTA updates to Block object.
        composeRule.runOnUiThread {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "objects")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("blocked_add_button")
            .assertTextContains("Block object")

        // Switch to Sounds sub-view -> CTA updates to Block sound and opens dialog in Sound mode.
        composeRule.runOnUiThread {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("blocked_add_button")
            .assertTextContains("Block sound")
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_type_sound").assertIsSelected()
    }

    @Test
    fun searchClearButtonResetsFilterAndFiltersSoundsByNameAndUuid() {
        val host = createHost("blocked_list_search_clear_test")
        val soundA = UUID.fromString("aaaaaaaa-1111-4222-8333-444444444444")
        val soundB = UUID.fromString("bbbbbbbb-2222-4333-8444-555555555555")
        assertTrue(host.derenderTemporary(soundA, "Rain Thunder", AssetBlacklistType.SOUND))
        assertTrue(host.derenderPermanent(soundB, "Club Bass", AssetBlacklistType.SOUND))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("blocked_search_clear").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundA").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundB").assertIsDisplayed()

        // Filter by UUID prefix for soundB.
        composeRule.onNodeWithTag("blocked_search_input").performTextInput("bbbbbbbb")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_search_clear").assertIsDisplayed()
        composeRule.onNodeWithTag("blocked_sound_card_$soundA").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundB").assertIsDisplayed()

        // Tap clear -> restores both cards and hides clear button.
        val _ = composeRule.onNodeWithTag("blocked_search_clear").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("blocked_search_clear").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundA").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundB").assertIsDisplayed()
    }

    @Test
    fun addSoundDialogPersistsPermanentSoundAndUnmuteRemovesItAndUpdatesCounts() {
        val host = createHost("blocked_list_add_and_unmute_sound_test")
        val soundId = UUID.fromString("99999999-8888-4777-8666-555555555555")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_summary_counts")
            .assertTextContains("Total: 0 · Residents: 0 · Objects: 0 · Sounds: 0")

        // Open dialog in Sound mode, expand manual UUID disclosure, enter UUID + label, and confirm.
        val _ = composeRule.onNodeWithTag("blocked_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_uuid_input").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_manual_uuid_toggle").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("block_uuid_input").performTextInput(soundId.toString())
        composeRule.onNodeWithTag("block_name_input").performTextInput("Noisy Siren")
        val _ = composeRule.onNodeWithTag("block_dialog_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue(soundId in host.assetBlacklist.value.soundIds)
        assertTrue(host.assetBlacklist.value.permanentEntries.any { it.id == soundId && it.type == AssetBlacklistType.SOUND })
        val _ = composeRule.onNodeWithTag("blocked_summary_counts")
            .assertTextContains("Total: 1 · Residents: 0 · Objects: 0 · Sounds: 1")
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_play_sound_$soundId").assertIsDisplayed()

        // Copy UUID copies to system clipboard.
        val _ = composeRule.onNodeWithTag("blocked_copy_uuid_$soundId").performClick()
        composeRule.waitForIdle()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val cm = app.getSystemService(ClipboardManager::class.java)
        assertEquals(soundId.toString(), cm?.primaryClip?.getItemAt(0)?.text?.toString())

        // Tap Unmute -> removes sound from AssetBlacklistStore and updates counts.
        val _ = composeRule.onNodeWithTag("blocked_unmute_sound_$soundId").performClick()
        composeRule.waitForIdle()

        assertFalse(soundId in host.assetBlacklist.value.soundIds)
        composeRule.onNodeWithTag("blocked_sound_card_$soundId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("blocked_summary_counts")
            .assertTextContains("Total: 0 · Residents: 0 · Objects: 0 · Sounds: 0")
    }

    @Test
    fun allChannelsOffBannerRendersWhenAllFourMuteFlagsAreAllowedWithoutDeletingEntry() {
        val host = createHost("blocked_list_all_channels_off_test")
        val residentId = UUID.fromString("44444444-5555-4666-8777-888888888888")
        setMuteEntries(
            host,
            listOf(
                MuteEntry(residentId, "Jordan Vale", MuteType.AGENT, MuteFlags.DEFAULT),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_mute_card_${residentId}_Jordan Vale").assertIsDisplayed()
        composeRule.onNodeWithTag("blocked_all_channels_off_$residentId").assertDoesNotExist()

        // Transition flags to MuteFlags.ALL (all four channels allowed) -> card stays and shows notice.
        composeRule.runOnUiThread {
            setMuteEntries(
                host,
                listOf(
                    MuteEntry(residentId, "Jordan Vale", MuteType.AGENT, MuteFlags.ALL),
                ),
            )
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_mute_card_${residentId}_Jordan Vale").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_all_channels_off_$residentId")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun blockedTypeBadgeRendersThroughThemedSurfaceInBrutalistModeAcrossSummaryMuteAndSoundCards() {
        val host = createHost("blocked_list_brutalist_badge_test")
        val residentId = UUID.fromString("55555555-6666-4777-8888-999999999999")
        val soundId = UUID.fromString("66666666-7777-4888-8999-aaaaaaaaaaaa")
        setMuteEntries(
            host,
            listOf(
                MuteEntry(residentId, "Brutalist Resident", MuteType.AGENT, MuteFlags.DEFAULT),
            ),
        )
        assertTrue(host.derenderPermanent(soundId, "Brutalist Alarm", AssetBlacklistType.SOUND))

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("brutalist"),
            ) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Default 'all' view renders summary card + resident mute card + sound card badges (3 total).
        val _ = composeRule.onNodeWithTag("blocked_summary_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_mute_card_${residentId}_Brutalist Resident").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundId").assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("blocked_type_badge").assertCountEquals(3)

        // Switch to Sounds sub-view -> summary card + sound card each render a BlockedTypeBadge (2 total).
        composeRule.runOnUiThread {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("blocked_sound_card_$soundId").assertIsDisplayed()
        val _ = composeRule.onAllNodesWithTag("blocked_type_badge").assertCountEquals(2)
    }

    private fun setSoundHistory(host: ViewerHost, entries: List<SoundHistoryEntry>) {
        val field = host.soundController.javaClass.getDeclaredField("soundHistory")
        field.isAccessible = true
        field.set(host.soundController, MutableStateFlow(entries))
    }

    @Test
    fun addSoundDialogDisplaysRecentSoundsAndInventoryPickerBeforeManualUuidAndBlocksPickedSound() {
        val host = createHost("blocked_list_sound_picker_first_test")
        val sirenId = UUID.fromString("12345678-aaaa-4bbb-8ccc-111111111111")
        val chimeId = UUID.fromString("22345678-aaaa-4bbb-8ccc-222222222222")
        setSoundHistory(
            host,
            listOf(
                SoundHistoryEntry(
                    id = 1L,
                    soundId = sirenId,
                    objectId = null,
                    ownerId = null,
                    label = "Plaza Airhorn",
                    sourceCategory = SoundSourceCategory.OBJECT,
                    worldPosition = Vec3(128f, 128f, 25f),
                    distanceMeters = 6f,
                    looping = true,
                    active = true,
                    timestampMs = 2_000L,
                ),
                SoundHistoryEntry(
                    id = 2L,
                    soundId = chimeId,
                    objectId = null,
                    ownerId = null,
                    label = "Wind Chime",
                    sourceCategory = SoundSourceCategory.OBJECT,
                    worldPosition = Vec3(130f, 128f, 25f),
                    distanceMeters = 12f,
                    looping = false,
                    active = false,
                    timestampMs = 1_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_MUTE_LIST, "sounds")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                BlockedListScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("blocked_add_button").performClick()
        composeRule.waitForIdle()

        // Picker-first controls are visible while manual UUID fields are hidden behind disclosure.
        val _ = composeRule.onNodeWithTag("block_sound_search_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_sound_suggestion_$sirenId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_sound_suggestion_$chimeId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("block_sound_pick_inventory").assertIsDisplayed()
        composeRule.onNodeWithTag("block_uuid_input").assertDoesNotExist()

        // Filter recent sounds and pick one without ever opening manual UUID entry.
        composeRule.onNodeWithTag("block_sound_search_input").performTextInput("Airhorn")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("block_sound_suggestion_$sirenId").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("block_sound_suggestion_$chimeId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("block_dialog_confirm").performClick()
        composeRule.waitForIdle()

        assertTrue(sirenId in host.assetBlacklist.value.soundIds)
        assertTrue(host.assetBlacklist.value.permanentEntries.any { it.id == sirenId && it.name == "Plaza Airhorn" })
    }
}
