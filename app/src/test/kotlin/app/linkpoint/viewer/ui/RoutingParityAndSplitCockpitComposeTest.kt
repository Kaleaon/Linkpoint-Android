package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class RoutingParityAndSplitCockpitComposeTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionParcel(session: Any, parcel: ParcelInfo?) {
        val field = session.javaClass.getDeclaredField("_parcel")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ParcelInfo?>).value = parcel
    }

    @Test
    fun moreHubExposesGroupsUnderWorldSocialAndOpensGroupsScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                MoreScreen(host = host)
            }
        }

        val _ = composeRule
            .onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_groups"))
        val _ = composeRule
            .onNodeWithTag("more_item_groups")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals("GROUPS", host.activeMoreSubscreen.value)
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed()
    }

    @Test
    fun parcelAdminSeparatesGeneralAndMediaSubViewsWithSharedMediaAction() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val parcel = ParcelInfo(
            localId = 7,
            name = "Lakeside Plaza",
            description = "Community plaza",
            areaSqm = 2048,
            ownerId = UUID.randomUUID(),
            musicUrl = "https://stream.ambientchill.fm/radio/8000/radio.mp3",
            mediaUrl = "https://media.worldviewer.io/lakeside-plaza/feed.m3u8",
            totalPrims = 120,
            maxPrims = 500,
        )
        setSessionParcel(host.session, parcel)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "general")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ParcelAdminScreen(host = host)
            }
        }

        // General tab renders visitor-first summary cards without disabled edit controls or media controls.
        val _ = composeRule.onNodeWithTag("parcel_hero_description").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_prim_usage_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_ownership_access_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_flags_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_readonly_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_name_input").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_save_general").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_audio_stream_card").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_music_url_input").assertDoesNotExist()
        composeRule.onNodeWithTag("parcel_media_url_input").assertDoesNotExist()

        // Switching to the Media sub-view renders self-contained Audio Stream and Shared Media cards.
        composeRule.runOnUiThread {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_PARCEL, "media")
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_audio_stream_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_status_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("parcel_audio_play_stop").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("parcel_audio_volume_slider").assertExists()
        val _ = composeRule.onNodeWithTag("parcel_music_url_input").assertExists()
        val _ = composeRule.onNodeWithTag("parcel_shared_media_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("parcel_media_url_input").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_shared_media_accordion").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("parcel_media_url_input").assertExists()
        val _ = composeRule
            .onNodeWithTag("parcel_reload_shared_media")
            .assertExists()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule
            .onNodeWithTag("parcel_open_shared_media")
            .assertExists()
            .assertIsEnabled()
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("parcel_prim_usage_card").assertDoesNotExist()
    }

    @Test
    fun splitCockpitThemedToolsMenuAppliesPackUppercaseAndSelectsTools() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        var selectedPane by mutableStateOf(SplitCockpitPane.PARCEL)
        val uppercaseLayout = LayoutPacks.ALL.first { it.uppercaseHeaders }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = uppercaseLayout) {
                Box(Modifier.fillMaxSize()) {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = selectedPane,
                        onSelect = { selectedPane = it },
                        onCollapse = {},
                    )
                }
            }
        }

        // Parcel sub-view bar exposes Media tab in the split cockpit.
        val _ = composeRule.onNodeWithTag("parcel_tab_media").assertExists()

        // Open themed Tools menu and verify all three cockpit-only tools have >= 48dp touch targets.
        val toolsTrigger = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger")
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_collapsed),
            toolsTrigger.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val _ = toolsTrigger.performClick()
        composeRule.waitForIdle()

        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_expanded),
            toolsTrigger.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        val toolsMenu = composeRule.onNodeWithTag("split_cockpit_tools_menu")
        val _ = toolsMenu.assertIsDisplayed()
        val menuSemantics = toolsMenu.fetchSemanticsNode().config
        assertEquals(
            app.getString(R.string.shell_root_split_cockpit_tools_cd),
            menuSemantics.getOrNull(SemanticsProperties.PaneTitle),
        )
        assertEquals(true, menuSemantics.getOrNull(SemanticsProperties.IsTraversalGroup))
        val _ = composeRule
            .onNodeWithTag("split_pane_tab_search")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("SEARCH")
        val _ = composeRule
            .onNodeWithTag("split_pane_tab_sound")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertTextContains("SOUND")
        composeRule.onNodeWithTag("split_pane_tab_voice").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("split_pane_tab_sound").performClick()
        composeRule.waitForIdle()

        assertEquals(SplitCockpitPane.SOUND, selectedPane)
        composeRule.onNodeWithTag("split_cockpit_tools_menu").assertDoesNotExist()
        assertEquals(
            app.getString(UiComponentsR.string.a11y_state_collapsed),
            toolsTrigger.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun splitCockpitFocusRequestFocusesDockedPaneAndControllerEscapeReturnsToViewport() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        assertFalse(host.worldInput.textInputFocused)
        host.worldInput.overlayOpen = false
        var selectedPane by mutableStateOf(SplitCockpitPane.SEARCH)
        var focusNonce by mutableIntStateOf(0)
        var returnToViewportCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.ALL.first()) {
                Box(Modifier.fillMaxSize()) {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = selectedPane,
                        onSelect = { selectedPane = it },
                        onCollapse = {},
                        focusRequestNonce = focusNonce,
                        onReturnFocusToViewport = { returnToViewportCount++ },
                    )
                }
            }
        }

        val toolsTrigger = composeRule.onNodeWithTag("split_cockpit_tools_menu_trigger")
        focusNonce++
        composeRule.waitForIdle()
        val _ = toolsTrigger.assertIsFocused()

        // Controller ButtonB, ButtonStart, and Escape return focus to the 3D viewport when no overlay/text input is open.
        for (escapeKey in listOf(
            Key.ButtonB,
            Key.ButtonStart,
            Key.Escape,
        )) {
            val before = returnToViewportCount
            val _ = toolsTrigger.performKeyInput { pressKey(escapeKey) }
            composeRule.waitForIdle()
            assertEquals("Key $escapeKey must invoke onReturnFocusToViewport", before + 1, returnToViewportCount)
        }

        // While a text input or modal overlay is active, return-to-viewport must not hijack ButtonB.
        val countBeforeTextFocus = returnToViewportCount
        host.worldInput.acquireTextInputFocus().use {
            val _ = toolsTrigger.performKeyInput { pressKey(Key.ButtonB) }
            composeRule.waitForIdle()
            assertEquals(countBeforeTextFocus, returnToViewportCount)
        }
    }

    @Test
    fun peopleHubScreenRendersAllFourLocalizedTabs() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PeopleHubScreen(host = host)
            }
        }

        val _ = composeRule.onNodeWithTag("people_hub_tab_friends").assertExists()
        val _ = composeRule.onNodeWithTag("people_hub_tab_nearby").assertExists()
        val _ = composeRule.onNodeWithTag("people_hub_tab_groups").assertExists()
        val _ = composeRule.onNodeWithTag("people_hub_tab_contacts").assertExists()
    }

    @Test
    fun profileAndCacheScreensRespondToShellSubViewSelections() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val originalOverview = host.cacheOverview.value
        try {
            host.subViews.reset()
            host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

            var showCache by mutableStateOf(false)
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showCache) {
                        CacheScreen(host = host)
                    } else {
                        ProfileScreen(host = host)
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("profile_screen").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("profile_2nd_life_error").assertIsDisplayed()
            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "picks")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("profile_picks_error").assertIsDisplayed()

            composeRule.runOnUiThread { showCache = true }
            composeRule.waitForIdle()
            // This is a routing test, not a storage scan. Pin the existing snapshot after mount
            // so a live refresh cannot insert panels above the texture switch during scrolling.
            composeRule.runOnUiThread { host.setCacheOverviewForTest(originalOverview) }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("cache_subview_cache").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_current_grid").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_clear_all").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_bucket_card_textures").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_toggle_textures").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_budget_slider").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_external_switch").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_autopurge_switch").assertDoesNotExist()

            composeRule.runOnUiThread {
                host.subViews.select(ScreenSubViewRegistry.SCREEN_CACHE, "prefs")
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("cache_subview_prefs").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_budget_slider").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_external_switch").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("settings_cache_autopurge_switch").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithTag("settings_cache_clear_current_grid").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_clear_all").assertDoesNotExist()
            composeRule.onNodeWithTag("settings_cache_toggle_textures").assertDoesNotExist()
        } finally {
            host.cacheOverview.value = originalOverview
            host.subViews.reset()
        }
    }
}
