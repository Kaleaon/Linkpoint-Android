package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelMedia
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.feature.worldtools.TestFeatureWorldToolsApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.audio.ParcelAudioPlayer
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class ParcelAdminVisitorCardsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val ownerId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
    private val visitorId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
    private val groupId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
    private val snapshotId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")
        setAudioState(app.host.parcelAudio, ParcelAudioState())
        app.host.setAudio { it.copy(musicOn = false) }
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureSession(
        session: ViewerSession,
        parcel: ParcelInfo,
        selfId: UUID,
        knownNames: Map<UUID, String> = emptyMap(),
        groups: List<GroupInfo> = emptyList(),
    ) {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())

        val parcelField = ViewerSession::class.java.getDeclaredField("_parcel")
        parcelField.isAccessible = true
        (parcelField.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel

        val namesField = ViewerSession::class.java.getDeclaredField("_knownNames")
        namesField.isAccessible = true
        (namesField.get(session) as MutableStateFlow<Map<UUID, String>>).value = knownNames

        val groupsField = ViewerSession::class.java.getDeclaredField("_groups")
        groupsField.isAccessible = true
        (groupsField.get(session) as MutableStateFlow<List<GroupInfo>>).value = groups

        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9002),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAudioState(player: ParcelAudioPlayer, state: ParcelAudioState) {
        val field = ParcelAudioPlayer::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(player) as MutableStateFlow<ParcelAudioState>).value = state
    }

    @Test
    fun visitorGeneralShowsHeroDescriptionAndThreeSummaryCardsWithNoDisabledEditControls() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val parcel = ParcelInfo(
            localId = 41,
            name = "Harbor Botanical Park",
            description = "Relaxing lakeside gardens with ambient audio and open sky.",
            areaSqm = 4096,
            ownerId = ownerId,
            groupId = groupId,
            isGroupOwned = true,
            salePrice = 1500,
            snapshotId = snapshotId,
            maxPrims = 937,
            totalPrims = 215,
            ownerPrims = 120,
            groupPrims = 64,
            otherPrims = 23,
            tempPrims = 8,
            musicUrl = "https://stream.harbor.example/live",
            mediaUrl = "https://media.harbor.example/board",
            parcelFlags = ParcelFlags.ALLOW_VOICE_CHAT or
                ParcelFlags.ALLOW_OTHER_SCRIPTS or
                ParcelFlags.ALLOW_FLY or
                ParcelFlags.RESTRICT_PUSHOBJECT or
                ParcelFlags.FOR_SALE or
                ParcelFlags.SHOW_DIRECTORY,
        )
        configureSession(
            session = host.session,
            parcel = parcel,
            selfId = visitorId,
            knownNames = mapOf(ownerId to "Aria Voss"),
            groups = listOf(
                GroupInfo(
                    id = groupId,
                    name = "Harbor Builders",
                    powers = 0L,
                    acceptNotices = false,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Hero displays description and quick actions without read-only banner
        val _ = composeRule
            .onNodeWithTag("parcel_hero_description")
            .assertIsDisplayed()
            .assertTextContains("Relaxing lakeside gardens", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_hero_actions_row").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_readonly_banner").assertDoesNotExist()

        // Prim Capacity card starts collapsed, then expands to show breakdown while hiding Return Others' Prims
        val _ = composeRule.onNodeWithTag("parcel_prim_usage_card").assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_prim_breakdown_grid").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_return_others").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_prim_breakdown_grid").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_return_others").assertDoesNotExist()

        // Ownership & Access card starts collapsed, then expands to show 4 summary tiles
        val _ = composeRule.onNodeWithTag("parcel_ownership_access_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_ownership_owner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_ownership_access_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_ownership_owner").performScrollTo().assertTextContains("Harbor Builders", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_ownership_group").assertTextContains("Harbor Builders (Deeded)", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_ownership_sale").assertTextContains("1500", substring = true)
        val _ = composeRule.onNodeWithTag("parcel_ownership_snapshot").assertTextContains("Public · Snapshot set", substring = true)

        // Parcel Flags card displays enabled/disabled states
        val _ = composeRule.onNodeWithTag("parcel_flags_card").performScrollTo().assertIsDisplayed()
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_enabled),
            composeRule.onNodeWithTag("parcel_flag_voice_chat").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_enabled),
            composeRule.onNodeWithTag("parcel_flag_run_scripts").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_enabled),
            composeRule.onNodeWithTag("parcel_flag_fly_enabled").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_enabled),
            composeRule.onNodeWithTag("parcel_flag_push_restricted").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_enabled),
            composeRule.onNodeWithTag("parcel_flag_safe_area").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_disabled),
            composeRule.onNodeWithTag("parcel_flag_create_objects").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(
            app.getString(FeatureWorldToolsR.string.parcel_flag_state_disabled),
            composeRule.onNodeWithTag("parcel_flag_edit_terrain").fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )

        // No disabled name, description, or Save controls rendered for visitors
        composeRule.onNodeWithTag("parcel_edit_details_card").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_name_input").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_description_input").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_save_general").assertDoesNotExist()
    }

    @Test
    fun managerGeneralExposesEditToggleAndReturnOthersConfirmationInsidePrimCard() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val parcel = ParcelInfo(
            localId = 42,
            name = "Creator Studio",
            description = "",
            areaSqm = 2048,
            ownerId = ownerId,
            maxPrims = 500,
            totalPrims = 120,
            otherPrims = 14,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.ALLOW_FLY,
        )
        configureSession(session = host.session, parcel = parcel, selfId = ownerId)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Blank description is omitted from hero
        composeRule.onNodeWithTag("parcel_hero_description").assertDoesNotExist()

        // Return Others' Prims is gated inside collapsed Prim Capacity accordion and opens confirmation dialog once expanded
        composeRule.onNodeWithTag("parcel_return_others").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_prim_capacity_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val returnBtn = composeRule.onNodeWithTag("parcel_return_others")
        val _ = returnBtn.performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = returnBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_confirm_return_others").assertIsDisplayed()
        val _ = composeRule.onNodeWithText(app.getString(UiComponentsR.string.action_cancel)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_confirm_return_others").assertDoesNotExist()

        // Edit parcel details toggle collapses and re-expands edit controls
        val toggle = composeRule.onNodeWithTag("parcel_edit_details_toggle")
        val _ = toggle.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("parcel_name_input").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_save_general").performScrollTo().assertIsDisplayed()

        val _ = toggle.performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("parcel_name_input").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_save_general").assertDoesNotExist()

        val _ = toggle.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_name_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun mediaTabShowsLiveAndStoppedBadgesHonorsObscureFlagsAndReloadsSharedMedia() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureWorldToolsApp>()
        val host = app.host
        val parcel = ParcelInfo(
            localId = 43,
            name = "Private Lounge",
            description = "Obscured media test",
            areaSqm = 1024,
            ownerId = ownerId,
            maxPrims = 351,
            totalPrims = 40,
            musicUrl = "https://secret.stream.example/private.mp3",
            mediaUrl = "https://secret.media.example/stage.html",
            media = ParcelMedia(
                url = "https://secret.media.example/stage.html",
                mediaId = null,
                autoScale = true,
                type = "text/html",
                description = "",
                width = 0,
                height = 0,
                loop = false,
            ),
            obscureMusic = true,
            obscureMedia = true,
        )
        configureSession(session = host.session, parcel = parcel, selfId = visitorId)
        setAudioState(host.parcelAudio, ParcelAudioState(music = StreamStatus.IDLE))
        host.setAudio { it.copy(musicOn = false) }
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        // Visitor does not see readonly banner or manager-only media cards on Media tab
        composeRule.onNodeWithTag("parcel_readonly_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_media_config_card").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_audio_privacy_card").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_save_media").assertDoesNotExist()

        // Badge shows STOPPED when inactive
        val _ = composeRule
            .onNodeWithTag("parcel_audio_status_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(FeatureWorldToolsR.string.parcel_audio_status_stopped))

        // Obscured URLs are hidden for visitors and Open Shared Media is disabled (after expanding Shared Media)
        val _ = composeRule
            .onNodeWithTag("parcel_music_url_input")
            .performScrollTo()
            .assertTextContains(app.getString(FeatureWorldToolsR.string.parcel_audio_url_hidden))
        composeRule.onNodeWithTag("parcel_media_url_input").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_shared_media_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("parcel_media_url_input")
            .performScrollTo()
            .assertTextContains(app.getString(FeatureWorldToolsR.string.parcel_media_url_hidden))
        val _ = composeRule.onNodeWithTag("parcel_open_shared_media").performScrollTo().assertIsNotEnabled()

        // Reload media button is enabled and triggers reload feedback
        val reloadBtn = composeRule.onNodeWithTag("parcel_reload_shared_media")
        val _ = reloadBtn.performScrollTo().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val _ = reloadBtn.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_admin_status_banner").assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText(app.getString(FeatureWorldToolsR.string.parcel_media_reloaded_feedback), substring = true)
            .assertIsDisplayed()

        // Badge flips to STREAMING LIVE when audio stream is active
        host.setAudio { it.copy(musicOn = true) }
        setAudioState(
            host.parcelAudio,
            ParcelAudioState(
                music = StreamStatus.PLAYING,
                activeMusicUrl = "https://secret.stream.example/private.mp3",
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("parcel_audio_status_badge")
            .assertIsDisplayed()
            .assertTextContains(app.getString(FeatureWorldToolsR.string.parcel_audio_status_streaming_live))
    }
}
