package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = TestLinkpointApp::class)
class SettingsSearchAndRoutingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun panelDescriptorsHaveUniqueKeysAndDefaultCollapseStateForNichePanels() {
        val keys = SETTINGS_PANEL_DESCRIPTORS.map { it.key }
        assertEquals("Every Settings panel key must be unique", keys.size, keys.toSet().size)
        assertEquals(18, SETTINGS_PANEL_DESCRIPTORS.size)

        val expectedCollapsed = setOf(
            SETTINGS_LOVENSE_PANEL_KEY,
            SETTINGS_ADVANCED_PANEL_KEY,
            SETTINGS_LOCAL_REGION_PANEL_KEY,
            SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
            SETTINGS_DIAGNOSTICS_PANEL_KEY,
        )
        val defaultExpanded = defaultSettingsPanelExpandedState()
        for (descriptor in SETTINGS_PANEL_DESCRIPTORS) {
            val expected = descriptor.key !in expectedCollapsed
            assertEquals(
                "Unexpected defaultExpanded state for ${descriptor.key}",
                expected,
                defaultExpanded[descriptor.key],
            )
        }
    }

    @Test
    fun resolveSettingsPanelIndexTracksKeyAcrossInsertionsAndReordering() {
        val baseNotifications = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_NOTIFICATIONS_PANEL_KEY)
        val baseConnection = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_CONNECTION_PANEL_KEY)
        val baseMaturity = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_MATURITY_PANEL_KEY)

        assertTrue(baseNotifications >= 0)
        assertEquals(baseNotifications + 1, baseConnection)
        assertEquals(baseConnection + 1, baseMaturity)
        assertEquals(-1, resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, "settings_unknown_panel"))

        val syntheticPanel = SettingsPanelDescriptor(
            key = "settings_synthetic_top_panel",
            titleRes = R.string.settings_brand_header_title,
            keywords = listOf("synthetic"),
            category = SettingsPanelCategory.OVERVIEW,
        )
        val withInsertedTop = listOf(syntheticPanel) + SETTINGS_PANEL_DESCRIPTORS
        assertEquals(
            baseNotifications + 1,
            resolveSettingsPanelIndex(withInsertedTop, SETTINGS_NOTIFICATIONS_PANEL_KEY),
        )
        assertEquals(
            baseConnection + 1,
            resolveSettingsPanelIndex(withInsertedTop, SETTINGS_CONNECTION_PANEL_KEY),
        )
        assertEquals(
            baseMaturity + 1,
            resolveSettingsPanelIndex(withInsertedTop, SETTINGS_MATURITY_PANEL_KEY),
        )

        val reversed = SETTINGS_PANEL_DESCRIPTORS.reversed()
        val lastIndex = SETTINGS_PANEL_DESCRIPTORS.lastIndex
        assertEquals(
            lastIndex - baseNotifications,
            resolveSettingsPanelIndex(reversed, SETTINGS_NOTIFICATIONS_PANEL_KEY),
        )
        assertEquals(
            lastIndex - baseConnection,
            resolveSettingsPanelIndex(reversed, SETTINGS_CONNECTION_PANEL_KEY),
        )
        assertEquals(
            lastIndex - baseMaturity,
            resolveSettingsPanelIndex(reversed, SETTINGS_MATURITY_PANEL_KEY),
        )
    }

    @Test
    fun filterSettingsPanelsMatchesTitleSubtitleAndKeywords() {
        val titles = mapOf(
            SETTINGS_LOVENSE_PANEL_KEY to "Lovense Haptics",
            SETTINGS_ADVANCED_PANEL_KEY to "Advanced & RLVa",
            SETTINGS_CONNECTION_PANEL_KEY to "Connection",
            SETTINGS_MATURITY_PANEL_KEY to "Account Maturity",
        )
        val subtitles = mapOf(
            SETTINGS_LOVENSE_PANEL_KEY to "Disabled",
            SETTINGS_ADVANCED_PANEL_KEY to "RLVa disabled",
            SETTINGS_CONNECTION_PANEL_KEY to "Auto-reconnect on Wi-Fi",
            SETTINGS_MATURITY_PANEL_KEY to "Moderate (Max: Adult)",
        )

        val all = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "   ",
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { subtitles[it.key].orEmpty() },
        )
        assertEquals(SETTINGS_PANEL_DESCRIPTORS.size, all.size)

        val byKeyword = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "haptic",
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { subtitles[it.key].orEmpty() },
        )
        assertTrue(SETTINGS_LOVENSE_PANEL_KEY in byKeyword.map { it.key })

        val byLovenseKeyword = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "bluetooth",
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { subtitles[it.key].orEmpty() },
        )
        assertEquals(listOf(SETTINGS_LOVENSE_PANEL_KEY), byLovenseKeyword.map { it.key })

        val bySubtitle = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "auto-reconnect wi-fi",
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { subtitles[it.key].orEmpty() },
        )
        assertEquals(listOf(SETTINGS_CONNECTION_PANEL_KEY), bySubtitle.map { it.key })

        val byTitle = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "MATURITY",
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { subtitles[it.key].orEmpty() },
        )
        assertEquals(listOf(SETTINGS_MATURITY_PANEL_KEY), byTitle.map { it.key })

        val none = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "nonexistent_xyz_123",
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { subtitles[it.key].orEmpty() },
        )
        assertTrue(none.isEmpty())
    }

    @Test
    fun searchBarFiltersPanelsAndClearAndEmptyStateResetWork() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }

        val searchInput = composeRule.onNodeWithTag("settings_search_input")
        val _ = searchInput.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        searchInput.performTextInput("Lovense")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_search_clear").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("${SETTINGS_LOVENSE_PANEL_KEY}_header").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_language_picker_button").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_search_clear").assertDoesNotExist()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_brand_header_title)).assertIsDisplayed()

        searchInput.performTextInput("zzzz_no_such_setting_xyz")
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_search_empty_state").assertIsDisplayed()
        val clearSearchLabel = app.getString(R.string.settings_search_reset_action)
        val _ = composeRule.onNodeWithText(clearSearchLabel).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_search_empty_state").assertDoesNotExist()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_brand_header_title)).assertIsDisplayed()
    }

    @Test
    fun collapsedNichePanelKeepsSubtitleVisibleAndExpandsOnHeaderClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }

        composeRule.onNodeWithTag("settings_search_input").performTextInput("Backup")
        composeRule.waitForIdle()

        val backupHeader = composeRule.onNodeWithTag("${SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY}_header")
        val _ = backupHeader.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        // Live subtitle remains visible even while the panel body is collapsed
        val backupSubtitle = app.getString(R.string.settings_backup_panel_subtitle)
        val _ = composeRule.onNodeWithText(backupSubtitle, substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_backup_export_button").assertDoesNotExist()

        val _ = backupHeader.performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_backup_export_button").assertIsDisplayed()
    }

    @Test
    fun openSettingsTargetKeySwitchesSubViewClearsSearchExpandsTargetAndClearsKey() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "cache")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()
        assertEquals("cache", app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS])

        // Trigger deep-link to a collapsed niche panel from the Cache sub-view
        app.host.openSettingsTargetKey.value = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY
        composeRule.waitForIdle()

        assertEquals("prefs", app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS])
        assertNull(app.host.openSettingsTargetKey.value)
        val _ = composeRule.onNodeWithTag("settings_backup_export_button").assertIsDisplayed()

        // Filter to a different panel, then trigger deep-link to Account Maturity
        composeRule.onNodeWithTag("settings_search_input").performTextInput("Lovense")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(SETTINGS_MATURITY_PANEL_KEY).assertDoesNotExist()

        app.host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
        composeRule.waitForIdle()

        assertNull(app.host.openSettingsTargetKey.value)
        composeRule.onNodeWithTag("settings_search_clear").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag(SETTINGS_MATURITY_PANEL_KEY).assertIsDisplayed()
        assertFalse(
            "Sub-view must stay on prefs after deep-link routing",
            app.host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS] == "cache",
        )
    }
}
