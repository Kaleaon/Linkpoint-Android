package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.DanceBarInterval
import app.linkpoint.core.tools.DanceSyncRole
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.audio.BeatClockSource
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying local-only AO pose preview, preview banner and
 * dispose cleanup, the beat-locked Dance Deck tab, Tap Tempo, bar intervals, and Synced Group Dance.
 */
@RunWith(RobolectricTestRunner::class)
class WorldAoDanceDeckRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedSelfId(host: app.linkpoint.viewer.ViewerHost, selfId: UUID) {
        host.session.javaClass.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(host.session, selfId)
        }
    }

    @Test
    fun localPreviewOnAoSlotRowShowsBannerStopsOnButtonAndClearsOnDispose() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        seedSelfId(host, selfId)

        val standAsset = UUID.randomUUID()
        host.addAnimationToAo(
            AoSlot.STAND,
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = UUID.randomUUID(),
                name = "Club Stand 01",
                assetId = standAsset,
                assetType = 20,
                invType = 19,
                description = "",
            ),
        )

        var showDrawer by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showDrawer) {
                    WorldAoDrawer(
                        host = host,
                        onClose = { showDrawer = false },
                    )
                }
            }
        }

        // 1. Expand Animation Slots accordion, then tap local preview icon on AO slot row -> SceneStore
        //    localPreviewAnimation updates, active banner appears, and no live AgentAnimation is sent.
        val _ = composeRule.onNodeWithTag("ao_slot_details_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val previewButton = composeRule.onNodeWithTag("ao_preview_anim_$standAsset")
        val _ = previewButton
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(standAsset, host.session.scene.localPreviewAnimation(selfId))
        assertNull(host.aoRuntime.value.playingAssetId)
        val _ = composeRule.onNodeWithTag("ao_local_preview_banner")
            .performScrollTo()
            .assertIsDisplayed()

        // 2. Tap Stop Preview button -> clears local preview and hides banner.
        val _ = composeRule.onNodeWithTag("ao_stop_preview_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertNull(host.session.scene.localPreviewAnimation(selfId))

        // 3. Re-enable preview and dispose drawer -> DisposableEffect clears local preview automatically.
        val _ = previewButton.performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(standAsset, host.session.scene.localPreviewAnimation(selfId))

        showDrawer = false
        composeRule.waitForIdle()
        assertNull(host.session.scene.localPreviewAnimation(selfId))
    }

    @Test
    fun danceDeckTabSupportsTapTempoBarIntervalsLocalPreviewAndSyncedGroupControls() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        seedSelfId(host, selfId)

        val dance1 = UUID.randomUUID()
        val dance2 = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        host.danceDeck.addDance(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Club Groove 04",
                assetId = dance1,
                assetType = 20,
                invType = 19,
                description = "",
            ),
        )
        host.danceDeck.addDance(
            InventoryItem(
                id = UUID.randomUUID(),
                parentId = folderId,
                name = "Neon Bounce 02",
                assetId = dance2,
                assetType = 20,
                invType = 19,
                description = "",
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldAoDrawer(
                    host = host,
                    onClose = {},
                )
            }
        }

        // Switch to Dance Deck tab.
        val _ = composeRule.onNodeWithTag("ao_tab_dance_deck")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("ao_dance_deck_pane").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ao_dance_beat_clock_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("ao_dance_beat_bar").assertIsDisplayed()

        // Tap Tempo switches to MANUAL_TAP.
        val tapTempoButton = composeRule.onNodeWithTag("ao_dance_tap_tempo_button")
        val _ = tapTempoButton
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(BeatClockSource.MANUAL_TAP, host.beatClock.value.source)

        // Select 16 Beats bar interval.
        val _ = composeRule.onNodeWithTag("ao_dance_interval_16")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(DanceBarInterval.BEATS_16, host.danceDeckState.value.barInterval)

        // Synced Group Dance and Dance Queue accordions start collapsed by default.
        composeRule.onNodeWithTag("ao_dance_start_sync_button").assertDoesNotExist()
        composeRule.onNodeWithTag("ao_dance_preview_$dance2").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("ao_dance_queue_accordion_override_badge", useUnmergedTree = true)
            .assertIsDisplayed()

        // Expand Synced Group Dance, then start and leave.
        val _ = composeRule.onNodeWithTag("ao_dance_sync_accordion_header").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_dance_start_sync_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(DanceSyncRole.HOST, host.syncedGroupDanceState.value.role)
        assertTrue(host.syncedGroupDanceState.value.isActive)

        val _ = composeRule.onNodeWithTag("ao_dance_leave_sync_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(DanceSyncRole.IDLE, host.syncedGroupDanceState.value.role)

        // Expand Dance Queue and preview a queued dance locally.
        val _ = composeRule.onNodeWithTag("ao_dance_queue_accordion_header").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("ao_dance_preview_$dance2")
            .performScrollTo()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(dance2, host.session.scene.localPreviewAnimation(selfId))
    }
}
