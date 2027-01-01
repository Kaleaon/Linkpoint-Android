package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.ThermalGovernorTelemetry
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.alwaysShowFriends
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.world.RenderSettingBounds
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class AvatarRenderSettingsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.clearAvatarOverrides()
        app.host.setAlwaysShowFriends(false)
        app.host.updateNearbyAvatarComplexity(emptyMap())
    }

    @Test
    fun avatarRenderSettingsSupportsToggleSearchFilterRowEditsAndClearAll() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearAvatarOverrides()
        host.setAlwaysShowFriends(false)

        val mayaId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val kaelenId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        host.setAvatarOverride(mayaId, AvatarRenderOverride.ALWAYS_RENDER, displayName = "Maya Vance")
        host.setAvatarOverride(kaelenId, AvatarRenderOverride.ALWAYS_JELLYDOLL, displayName = "Kaelen Frost")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                AvatarRenderSettingsScreen(host = host)
            }
        }

        // Toggle Always show Friends normally and verify crowd & safety limits disclosure.
        composeRule.onNodeWithTag("avatar_render_always_show_friends_toggle")
            .performScrollTo()
            .assertExists()
            .assertTextContains("within active device crowd and safety limits", substring = true)
            .performClick()
        composeRule.runOnIdle {
            assertTrue(host.alwaysShowFriends.value)
            assertTrue(host.prefs.alwaysShowFriends)
        }

        // Both resident rows appear with names and footer count shows 2 of 500.
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$mayaId"))
        composeRule.onNodeWithTag("avatar_render_row_$mayaId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$kaelenId"))
        composeRule.onNodeWithTag("avatar_render_row_$kaelenId").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_render_footer_count").assertTextContains("2 of 500", substring = true)

        // Filter to Always Render only.
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_filter_always_render"))
        composeRule.onNodeWithTag("avatar_render_filter_always_render").performClick()
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$mayaId"))
        composeRule.onNodeWithTag("avatar_render_row_$mayaId").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_render_row_$kaelenId").assertDoesNotExist()

        // Filter back to All and search by name.
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_filter_all"))
        composeRule.onNodeWithTag("avatar_render_filter_all").performClick()
        composeRule.onNodeWithTag("avatar_render_search").performTextInput("Kaelen")
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$kaelenId"))
        composeRule.onNodeWithTag("avatar_render_row_$kaelenId").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_render_row_$mayaId").assertDoesNotExist()

        // Switch Kaelen to Always Render, then to Auto (removes Kaelen).
        composeRule.onNodeWithTag("avatar_render_row_${kaelenId}_always_render").performClick()
        composeRule.runOnIdle {
            assertEquals(AvatarRenderOverride.ALWAYS_RENDER, host.avatarOverrides.value[kaelenId])
        }
        composeRule.onNodeWithTag("avatar_render_row_${kaelenId}_auto").performClick()
        composeRule.runOnIdle {
            assertFalse(host.avatarOverrides.value.containsKey(kaelenId))
            assertEquals(1, host.avatarOverrides.value.size)
        }

        // Clear All opens confirmation dialog and clears remaining overrides on confirm.
        composeRule.onNodeWithTag("avatar_render_clear_all").performClick()
        composeRule.onNodeWithTag("avatar_render_clear_all_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("avatar_render_clear_all_confirm").performClick()
        composeRule.runOnIdle {
            assertTrue(host.avatarOverrides.value.isEmpty())
            assertTrue(host.avatarOverrideRecords.value.isEmpty())
        }
    }

    @Test
    fun radarAvatarComplexityControlsExposeAlwaysRenderAndJellyDollAndAuto() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val performerId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val report = AvatarComplexityReport(
            avatarId = performerId,
            localId = 99L,
            score = 180_000,
            attachmentCount = 8,
            triangleEstimate = 62_000,
            isJellyDoll = false,
        )
        host.clearAvatarOverrides()
        host.updateNearbyAvatarComplexity(mapOf(performerId to report))

        val nearbyField = host.session::class.java.getDeclaredField("_nearby")
        nearbyField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val nearbyFlow = nearbyField.get(host.session) as MutableStateFlow<List<NearbyAvatar>>
        nearbyFlow.value = listOf(
            NearbyAvatar(
                id = performerId,
                name = "Stage Performer",
                x = 128,
                y = 130,
                z = 25,
                distance = 3.0,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                RadarScreen(host = host)
            }
        }

        // Tap Always Render -> sets ALWAYS_RENDER and captures display name.
        composeRule.onNodeWithTag("radar_always_render_toggle_$performerId").assertExists().performClick()
        composeRule.runOnIdle {
            assertEquals(AvatarRenderOverride.ALWAYS_RENDER, host.avatarOverrides.value[performerId])
            assertEquals("Stage Performer", host.avatarOverrideRecords.value[performerId]?.displayName)
        }

        // Tap Always Render again -> restores AUTO (removes override).
        composeRule.onNodeWithTag("radar_always_render_toggle_$performerId").performClick()
        composeRule.runOnIdle {
            assertFalse(host.avatarOverrides.value.containsKey(performerId))
        }

        // Tap JellyDoll -> sets ALWAYS_JELLYDOLL.
        composeRule.onNodeWithTag("radar_jellydoll_toggle_$performerId").performClick()
        composeRule.runOnIdle {
            assertEquals(AvatarRenderOverride.ALWAYS_JELLYDOLL, host.avatarOverrides.value[performerId])
        }
    }

    @Test
    fun quickPrefsDrawerExposesAlwaysShowFriendsAndAvatarRenderSettingsButton() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearAvatarOverrides()
        host.setAlwaysShowFriends(false)
        host.setAvatarOverride(
            avatarId = UUID.fromString("44444444-4444-4444-8444-444444444444"),
            override = AvatarRenderOverride.ALWAYS_RENDER,
            displayName = "Lyra Sterling",
        )
        var openedManager = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                    onOpenAvatarRenderSettings = { openedManager = true },
                )
            }
        }

        composeRule.onNodeWithTag("quick_prefs_accordion_graphics_advanced")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("quick_prefs_always_show_friends")
            .performScrollTo()
            .assertTextContains("within active device crowd and safety limits", substring = true)
            .performClick()
        composeRule.runOnIdle {
            assertTrue(host.alwaysShowFriends.value)
        }

        composeRule.onNodeWithTag("quick_prefs_avatar_render_settings")
            .performScrollTo()
            .assertTextContains("(1)", substring = true)
            .performClick()
        composeRule.runOnIdle {
            assertTrue(openedManager)
        }
    }

    @Test
    fun addResidentPickerExcludesSelfIdFromFriendsList() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val friendId = UUID.fromString("66666666-6666-4666-8666-666666666666")

        val selfField = host.session::class.java.getDeclaredField("agentIdBacking")
        selfField.isAccessible = true
        selfField.set(host.session, selfId)

        val friendsField = host.session::class.java.getDeclaredField("_friends")
        friendsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val friendsFlow = friendsField.get(host.session) as MutableStateFlow<List<Friend>>
        friendsFlow.value = listOf(
            Friend(id = selfId, name = "Self Resident", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(id = friendId, name = "Maya Friend", online = true, rightsGiven = 0, rightsHas = 0),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                AvatarRenderSettingsScreen(host = host)
            }
        }

        composeRule.onNodeWithTag("avatar_render_add_resident").performClick()
        composeRule.onNodeWithText("Maya Friend").assertIsDisplayed()
        composeRule.onNodeWithText("Self Resident").assertDoesNotExist()
    }

    @Test
    fun avatarRenderSegmentButtonEmitsSelectionTickOnlyOnStateChange() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearAvatarOverrides()
        val mayaId = UUID.fromString("77777777-7777-4777-8777-777777777777")
        host.setAvatarOverride(mayaId, AvatarRenderOverride.ALWAYS_RENDER, displayName = "Maya Audio")
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    AvatarRenderSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("avatar_render_list")
            .performScrollToNode(hasTestTag("avatar_render_row_$mayaId"))
        composeRule.waitForIdle()
        capturedSounds.clear()

        // Tapping already-selected Always Render segment stays quiet
        composeRule.onNodeWithTag("avatar_render_row_${mayaId}_always_render").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)

        // Switching to JellyDoll emits SELECTION_TICK once
        composeRule.onNodeWithTag("avatar_render_row_${mayaId}_jellydoll").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), capturedSounds)

        // Re-tapping now-selected JellyDoll stays quiet
        capturedSounds.clear()
        composeRule.onNodeWithTag("avatar_render_row_${mayaId}_jellydoll").performClick()
        composeRule.waitForIdle()
        assertEquals(emptyList<UiInteractionSound>(), capturedSounds)
    }

    @Test
    fun maxNonImpostorAvatarsCardShowsLiveGovernorBadgeInConserveAndClearsOnFull() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        fun statsWithTier(tier: String) = WorldStats(
            thermalGovernor = ThermalGovernorTelemetry(
                budgetTier = tier,
                emaFrameTimeMs = 16.0f,
                targetFrameTimeMs = 16.67f,
                thermalPressure = "NONE",
                thermalHeadroom = null,
                thermalHeadroomTier = "NORMAL",
                effectiveBatterySaver = false,
                androidGameMode = "STANDARD",
                preferPowerEfficiency = false,
                gpuOverloaded = false,
            ),
        )

        host.setMaxNonImpostorAvatars(25)
        host.latestWorldStats.value = statsWithTier("FULL")

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("cyber_noir")) {
                    AvatarRenderSettingsScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("avatar_render_max_non_impostor_avatars_governor_badge").assertDoesNotExist()

            composeRule.runOnUiThread {
                host.latestWorldStats.value = statsWithTier("CONSERVE")
            }
            composeRule.waitForIdle()

            val badge = composeRule.onNodeWithTag("avatar_render_max_non_impostor_avatars_governor_badge")
            badge.assertExists()
            badge.assertTextContains("Governor: Conserve", substring = true)
            val _ = composeRule.onNodeWithText("25 avatars (active 12)", substring = true).assertExists()
            assertEquals(25, host.maxNonImpostorAvatars.value)

            composeRule.runOnUiThread {
                host.latestWorldStats.value = statsWithTier("FULL")
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("avatar_render_max_non_impostor_avatars_governor_badge").assertDoesNotExist()
            assertEquals(25, host.maxNonImpostorAvatars.value)
        } finally {
            host.latestWorldStats.value = WorldStats()
            host.setMaxNonImpostorAvatars(RenderSettingBounds.MAX_NON_IMPOSTOR_AVATARS_AUTO)
        }
    }
}
