package app.linkpoint.viewer.ui

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.earsAtCamera
import app.linkpoint.viewer.data.headTrackedSpatialAudio
import app.linkpoint.viewer.data.masterMuted
import app.linkpoint.viewer.data.masterVolume
import app.linkpoint.viewer.data.mediaOn
import app.linkpoint.viewer.data.musicOn
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.data.soundOn
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

@RunWith(RobolectricTestRunner::class)
class SettingsSearchAndRoutingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private var previousAnimatorDurationScale: Float? = null

    @Before
    fun enableOsReducedMotionForIdle() {
        previousAnimatorDurationScale = ReducedMotionTestHarness.enableOsReducedMotion()
    }

    @After
    fun restoreAnimatorDurationScale() {
        ReducedMotionTestHarness.restoreOsReducedMotion(previousAnimatorDurationScale)
        previousAnimatorDurationScale = null
    }

    @Test
    fun panelDescriptorsHaveUniqueKeysAndDefaultCollapseStateForNichePanels() {
        val keys = SETTINGS_PANEL_DESCRIPTORS.map { it.key }
        assertEquals("Every Settings panel key must be unique", keys.size, keys.toSet().size)
        assertEquals(30, SETTINGS_PANEL_DESCRIPTORS.size)
        assertEquals(
            listOf(
                SETTINGS_BRAND_HEADER_KEY,
                SETTINGS_APPEARANCE_PANEL_KEY,
                SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY,
                SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY,
                SETTINGS_LANGUAGE_PANEL_KEY,
                SETTINGS_DISPLAY_NAME_PANEL_KEY,
                SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY,
                SETTINGS_CHAT_BEHAVIOR_PANEL_KEY,
                SETTINGS_KEYWORD_ALERTS_PANEL_KEY,
                SETTINGS_NOTIFICATIONS_PANEL_KEY,
                SETTINGS_CONNECTION_PANEL_KEY,
                SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY,
                SETTINGS_PROXY_HANDOFF_PANEL_KEY,
                SETTINGS_MATURITY_PANEL_KEY,
                SETTINGS_AUDIO_VOICE_PANEL_KEY,
                SETTINGS_VOICE_SHORTCUTS_PANEL_KEY,
                SETTINGS_GRAPHICS_PANEL_KEY,
                SETTINGS_CONTROLS_PANEL_KEY,
                SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
                SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
                SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
                SETTINGS_LOVENSE_PANEL_KEY,
                SETTINGS_ADVANCED_PANEL_KEY,
                SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY,
                SETTINGS_LOCAL_REGION_PANEL_KEY,
                SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY,
                SETTINGS_SECURITY_PANEL_KEY,
                SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                SETTINGS_DIAGNOSTICS_PANEL_KEY,
            ),
            keys,
        )

        // Declutter slice 12 (#2444): only brand header + Appearance start expanded.
        val expectedExpanded = setOf(
            SETTINGS_BRAND_HEADER_KEY,
            SETTINGS_APPEARANCE_PANEL_KEY,
        )
        val defaultExpanded = defaultSettingsPanelExpandedState()
        for (descriptor in SETTINGS_PANEL_DESCRIPTORS) {
            val expected = descriptor.key in expectedExpanded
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
        val baseCellular = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY)
        val baseProxyHandoff = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_PROXY_HANDOFF_PANEL_KEY)
        val baseMaturity = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_MATURITY_PANEL_KEY)

        assertTrue(baseNotifications >= 0)
        assertEquals(baseNotifications + 1, baseConnection)
        assertEquals(baseConnection + 1, baseCellular)
        assertEquals(baseCellular + 1, baseProxyHandoff)
        assertEquals(baseProxyHandoff + 1, baseMaturity)
        assertEquals(-1, resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, "settings_unknown_panel"))

        val syntheticPanel = SettingsPanelDescriptor(
            key = "settings_synthetic_top_panel",
            titleRes = R.string.settings_brand_header_title,
            keywords = listOf("synthetic"),
            category = SettingsPanelCategory.SYSTEM_DATA,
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
    fun filterSettingsPanelsMatchesPanelCategory() {
        // Legacy category terms ("storage", "connectivity", "overview", "diagnostics")
        // remain searchable via panel keywords, while consolidated category names
        // ("integrations", "safety", "alerts") match their assigned panels.
        fun keysFor(query: String) = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = query,
            titleProvider = { "" },
        ).map { it.key }

        assertEquals(listOf(SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY), keysFor("storage"))
        assertEquals(listOf(SETTINGS_CONNECTION_PANEL_KEY), keysFor("connectivity"))
        assertEquals(listOf(SETTINGS_BRAND_HEADER_KEY), keysFor("overview"))
        assertEquals(listOf(SETTINGS_DIAGNOSTICS_PANEL_KEY), keysFor("diagnostics"))
        assertEquals(
            listOf(
                SETTINGS_CONNECTION_PANEL_KEY,
                SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY,
                SETTINGS_PROXY_HANDOFF_PANEL_KEY,
                SETTINGS_LOVENSE_PANEL_KEY,
                SETTINGS_ADVANCED_PANEL_KEY,
                SETTINGS_LOCAL_REGION_PANEL_KEY,
            ),
            keysFor("integrations"),
        )
        assertEquals(
            listOf(
                SETTINGS_DISPLAY_NAME_PANEL_KEY,
                SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY,
                SETTINGS_MATURITY_PANEL_KEY,
                SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY,
                SETTINGS_SECURITY_PANEL_KEY,
            ),
            keysFor("safety"),
        )
        assertEquals(
            listOf(
                SETTINGS_CHAT_BEHAVIOR_PANEL_KEY,
                SETTINGS_KEYWORD_ALERTS_PANEL_KEY,
                SETTINGS_NOTIFICATIONS_PANEL_KEY,
                SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
                SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
            ),
            keysFor("alerts"),
        )
    }

    @Test
    fun filterSettingsPanelsMatchesLocalizedCategoryAndSubtitleVocabulary() {
        // Localized category names (French here) match beside the
        // retained English enum name, and displayed-subtitle words
        // find their panel even with empty titles/keywords.
        val categories = mapOf(
            SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to "Stockage",
            SETTINGS_CONNECTION_PANEL_KEY to "Connectivité",
        )
        val subtitles = mapOf(
            SETTINGS_KEYWORD_ALERTS_PANEL_KEY to "Highlight mentions and bypass muted channels",
            SETTINGS_SECURITY_PANEL_KEY to "No biometric or screen lock enrolled",
        )
        fun keysFor(query: String) = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = query,
            titleProvider = { "" },
            subtitleProvider = { subtitles[it.key].orEmpty() },
            categoryProvider = { categories[it.key].orEmpty() },
            locale = Locale.FRENCH,
        ).map { it.key }

        assertEquals(listOf(SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY), keysFor("stockage"))
        assertEquals(listOf(SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY), keysFor("storage"))
        assertEquals(listOf(SETTINGS_CONNECTION_PANEL_KEY), keysFor("connectivite"))
        assertEquals(listOf(SETTINGS_KEYWORD_ALERTS_PANEL_KEY), keysFor("muted"))
        assertEquals(listOf(SETTINGS_SECURITY_PANEL_KEY), keysFor("biometric enrolled"))
    }

    @Test
    fun panelCategoryTitlesResolveDistinctly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titles = SettingsPanelCategory.entries.map { app.getString(it.titleRes) }
        assertEquals(7, SettingsPanelCategory.entries.size)
        assertTrue(titles.all { it.isNotBlank() })
        assertEquals(titles.size, titles.toSet().size)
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
    fun isSettingsPanelExpandedAutoExpandsFilteredPanelsAndRespectsManualOverrides() {
        val brandDescriptor = SETTINGS_PANEL_DESCRIPTORS.first { it.key == SETTINGS_BRAND_HEADER_KEY }
        val appearanceDescriptor = SETTINGS_PANEL_DESCRIPTORS.first { it.key == SETTINGS_APPEARANCE_PANEL_KEY }
        val backupDescriptor = SETTINGS_PANEL_DESCRIPTORS.first { it.key == SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY }

        // Default overview (All + blank search): Brand + Appearance expanded, niche panels collapsed
        assertTrue(isSettingsPanelExpanded(brandDescriptor, null, "", emptyMap()))
        assertTrue(isSettingsPanelExpanded(appearanceDescriptor, null, "", emptyMap()))
        assertFalse(isSettingsPanelExpanded(backupDescriptor, null, "", emptyMap()))

        // Selecting a non-All category auto-expands matching niche panels
        assertTrue(isSettingsPanelExpanded(backupDescriptor, SettingsPanelCategory.SYSTEM_DATA, "", emptyMap()))

        // Manual collapse overrides auto-expansion while category filter stays active
        assertFalse(
            isSettingsPanelExpanded(
                descriptor = backupDescriptor,
                selectedCategory = SettingsPanelCategory.SYSTEM_DATA,
                searchQuery = "",
                manualOverrides = mapOf(SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to false),
            ),
        )

        // Non-blank search query auto-expands matching niche panels, while manual collapse still works
        assertTrue(isSettingsPanelExpanded(backupDescriptor, null, "Backup", emptyMap()))
        assertFalse(
            isSettingsPanelExpanded(
                descriptor = backupDescriptor,
                selectedCategory = null,
                searchQuery = "Backup",
                manualOverrides = mapOf(SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to false),
            ),
        )

        // Non-collapsible Brand Header always remains expanded regardless of overrides
        assertTrue(
            isSettingsPanelExpanded(
                descriptor = brandDescriptor,
                selectedCategory = null,
                searchQuery = "",
                manualOverrides = mapOf(SETTINGS_BRAND_HEADER_KEY to false),
            ),
        )
    }

    @Test
    fun searchedNichePanelAutoExpandsAndSupportsManualCollapseAndReExpand() {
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
        // Search auto-expands the matching Backup panel immediately without a second tap
        val _ = composeRule.onNodeWithTag("settings_backup_export_button").assertIsDisplayed()

        // Tapping the panel header collapses it while keeping the live subtitle visible
        val _ = backupHeader.performClick()
        composeRule.waitForIdle()
        val backupSubtitle = app.getString(R.string.settings_backup_panel_subtitle)
        val _ = composeRule.onNodeWithText(backupSubtitle, substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("settings_backup_export_button").assertDoesNotExist()

        // Tapping the panel header again re-expands it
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

    private fun localizedContext(base: Context, bcp47Tag: String): Pair<Context, Locale> {
        val locale = Locale.forLanguageTag(bcp47Tag)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config) to locale
    }

    @Test
    fun allDescriptorsResolveLocalizedKeywordsAndMatchConceptQueriesAcrossAll10NonEnglishLocales() {
        val baseApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()

        val localeQueries = linkedMapOf(
            "es" to listOf(
                "sombras" to SETTINGS_GRAPHICS_PANEL_KEY,
                "copia de seguridad" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "huella" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "fr" to listOf(
                "sécurité" to SETTINGS_SECURITY_PANEL_KEY,
                "ombres" to SETTINGS_GRAPHICS_PANEL_KEY,
                "sauvegarde" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
            ),
            "de" to listOf(
                "schatten" to SETTINGS_GRAPHICS_PANEL_KEY,
                "sicherung" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "fingerabdruck" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "it" to listOf(
                "ombre" to SETTINGS_GRAPHICS_PANEL_KEY,
                "sicurezza" to SETTINGS_SECURITY_PANEL_KEY,
                "ripristino" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
            ),
            "pt-BR" to listOf(
                "notificações" to SETTINGS_NOTIFICATIONS_PANEL_KEY,
                "sombras" to SETTINGS_GRAPHICS_PANEL_KEY,
                "segurança" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "ru" to listOf(
                "тени" to SETTINGS_GRAPHICS_PANEL_KEY,
                "резервная копия" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "безопасность" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "ja" to listOf(
                "シャドウ" to SETTINGS_GRAPHICS_PANEL_KEY,
                "バックアップ" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "生体認証" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "ko" to listOf(
                "그림자" to SETTINGS_GRAPHICS_PANEL_KEY,
                "백업" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "지문" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "zh-CN" to listOf(
                "阴影" to SETTINGS_GRAPHICS_PANEL_KEY,
                "备份" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "指纹" to SETTINGS_SECURITY_PANEL_KEY,
            ),
            "ar" to listOf(
                "الظلال" to SETTINGS_GRAPHICS_PANEL_KEY,
                "نسخ احتياطي" to SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                "البصمة" to SETTINGS_SECURITY_PANEL_KEY,
            ),
        )

        for ((tag, queries) in localeQueries) {
            val (ctx, locale) = localizedContext(baseApp, tag)
            val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to ctx.getString(it.titleRes) }
            val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
                assertTrue("Descriptor ${descriptor.key} must declare keywordsRes", descriptor.keywordsRes != 0)
                val resolved = ctx.getString(descriptor.keywordsRes)
                assertTrue("Localized keywords for ${descriptor.key} in $tag must not be blank", resolved.isNotBlank())
                descriptor.key to resolved
            }

            for ((query, expectedPanelKey) in queries) {
                val matches = filterSettingsPanels(
                    descriptors = SETTINGS_PANEL_DESCRIPTORS,
                    query = query,
                    titleProvider = { titles[it.key].orEmpty() },
                    keywordsProvider = { keywords[it.key].orEmpty() },
                    locale = locale,
                ).map { it.key }
                assertTrue(
                    "Expected query '$query' in locale '$tag' to match $expectedPanelKey (got $matches)",
                    expectedPanelKey in matches,
                )
            }

            // Bilingual English / technical fallback tokens still match in every locale.
            for ((technicalQuery, expectedPanelKey) in listOf(
                "RLVa" to SETTINGS_ADVANCED_PANEL_KEY,
                "FPS" to SETTINGS_GRAPHICS_PANEL_KEY,
                "HUD" to SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
                "navigation" to SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY,
            )) {
                val fallbackMatches = filterSettingsPanels(
                    descriptors = SETTINGS_PANEL_DESCRIPTORS,
                    query = technicalQuery,
                    titleProvider = { titles[it.key].orEmpty() },
                    keywordsProvider = { keywords[it.key].orEmpty() },
                    locale = locale,
                ).map { it.key }
                assertTrue(
                    "Expected fallback query '$technicalQuery' in locale '$tag' to match $expectedPanelKey (got $fallbackMatches)",
                    expectedPanelKey in fallbackMatches,
                )
            }
        }
    }

    @Test
    fun diacriticFoldingMatchesAccentedAndUnaccentedQueriesIdentically() {
        val baseApp = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val pairs = listOf(
            Triple("es", "notificación", "notificacion"),
            Triple("es", "conexión", "conexion"),
            Triple("fr", "sécurité", "securite"),
            Triple("fr", "paramètres", "parametres"),
            Triple("de", "übersicht", "ubersicht"),
            Triple("de", "schlüsselwort", "schlusselwort"),
            Triple("pt-BR", "notificações", "notificacoes"),
            Triple("pt-BR", "segurança", "seguranca"),
        )

        for ((tag, accented, unaccented) in pairs) {
            val (ctx, locale) = localizedContext(baseApp, tag)
            val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to ctx.getString(it.titleRes) }
            val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to ctx.getString(it.keywordsRes) }

            val accentedMatches = filterSettingsPanels(
                descriptors = SETTINGS_PANEL_DESCRIPTORS,
                query = accented,
                titleProvider = { titles[it.key].orEmpty() },
                keywordsProvider = { keywords[it.key].orEmpty() },
                locale = locale,
            ).map { it.key }
            val unaccentedMatches = filterSettingsPanels(
                descriptors = SETTINGS_PANEL_DESCRIPTORS,
                query = unaccented,
                titleProvider = { titles[it.key].orEmpty() },
                keywordsProvider = { keywords[it.key].orEmpty() },
                locale = locale,
            ).map { it.key }

            assertTrue(
                "Expected '$accented' in $tag to match at least one panel",
                accentedMatches.isNotEmpty(),
            )
            assertEquals(
                "Accented '$accented' and unaccented '$unaccented' in $tag must produce identical matches",
                accentedMatches,
                unaccentedMatches,
            )
        }
    }

    @Test
    fun turkishLocaleCaseFoldingAndNonLatinScriptPreservationWork() {
        val turkishLocale = Locale.forLanguageTag("tr")
        val englishLocale = Locale.ENGLISH

        val dotlessPanel = SettingsPanelDescriptor(
            key = "tr_dotless",
            titleRes = R.string.settings_graphics_panel_title,
            category = SettingsPanelCategory.GRAPHICS_CONTROLS,
        )
        val dottedPanel = SettingsPanelDescriptor(
            key = "tr_dotted",
            titleRes = R.string.settings_connection_panel_title,
            category = SettingsPanelCategory.CONNECTIONS_INTEGRATIONS,
        )
        val trTitles = mapOf(
            "tr_dotless" to "Işık",
            "tr_dotted" to "İletişim",
        )

        // In Turkish, uppercase 'I' folds to dotless 'ı' (matches "Işık", not "İletişim").
        val trDotlessMatches = filterSettingsPanels(
            descriptors = listOf(dotlessPanel, dottedPanel),
            query = "ISIK",
            titleProvider = { trTitles[it.key].orEmpty() },
            locale = turkishLocale,
        ).map { it.key }
        assertEquals(listOf("tr_dotless"), trDotlessMatches)

        // In Turkish, uppercase 'İ' folds to dotted 'i' (matches "İletişim", not "Işık").
        val trDottedMatches = filterSettingsPanels(
            descriptors = listOf(dotlessPanel, dottedPanel),
            query = "İLETİŞİM",
            titleProvider = { trTitles[it.key].orEmpty() },
            locale = turkishLocale,
        ).map { it.key }
        assertEquals(listOf("tr_dotted"), trDottedMatches)

        // In English, uppercase 'I' folds to 'i' (so "ILETISIM" matches "İletişim").
        val enMatches = filterSettingsPanels(
            descriptors = listOf(dotlessPanel, dottedPanel),
            query = "ILETISIM",
            titleProvider = { trTitles[it.key].orEmpty() },
            locale = englishLocale,
        ).map { it.key }
        assertEquals(listOf("tr_dotted"), enMatches)

        // Non-Latin scripts keep meaningful base characters (including Japanese dakuten).
        val jaVoiced = normalizeSettingsSearchText("が", Locale.JAPANESE)
        val jaUnvoiced = normalizeSettingsSearchText("か", Locale.JAPANESE)
        assertFalse("Japanese dakuten must remain distinct from unvoiced kana", jaVoiced == jaUnvoiced)
        assertEquals(
            normalizeSettingsSearchText("그림자", Locale.KOREAN),
            normalizeSettingsSearchText("그림자", Locale.KOREAN),
        )
        assertTrue(normalizeSettingsSearchText("الظلال", Locale.forLanguageTag("ar")).isNotBlank())
        assertTrue(normalizeSettingsSearchText("阴影", Locale.SIMPLIFIED_CHINESE) == "阴影")
    }

    @Test
    @Config(qualifiers = "+es")
    fun dynamicPanelSubtitlesRenderLocalizedSpanishWithoutHardcodedEnglish() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null
        app.host.setBatterySaverEnabled(true)
        app.host.setRlvaEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        // Graphics label on the hero banner uses Spanish Eco string (not hardcoded English)
        val _ = composeRule.onNodeWithText("30 FPS Eco ahorro", substring = true).assertIsDisplayed()

        // Search in Spanish using a localized concept query ("sombras" -> Graphics panel)
        composeRule.onNodeWithTag("settings_search_input").performTextInput("sombras")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_GRAPHICS_PANEL_KEY}_header").assertIsDisplayed()

        // Clear and search for RLVa panel -> subtitle must be Spanish "RLVa desactivado"
        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("RLVa")
        composeRule.waitForIdle()
        val expectedRlvaDisabled = app.getString(R.string.settings_advanced_subtitle_rlva_disabled)
        assertEquals("RLVa desactivado", expectedRlvaDisabled)
        val _ = composeRule.onNodeWithText(expectedRlvaDisabled, substring = true).assertIsDisplayed()

        // Clear and search for Diagnostics panel without accent -> diacritic folding matches "diagnóstico"
        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("diagnostico")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_DIAGNOSTICS_PANEL_KEY}_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("captura automática", substring = true).assertIsDisplayed()
    }

    @Test
    fun filterSettingsPanelsByCategoryScopesPanelsDeterministically() {
        assertEquals(7, SettingsPanelCategory.entries.size)
        assertEquals(
            SETTINGS_PANEL_DESCRIPTORS,
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, null),
        )
        for (category in SettingsPanelCategory.entries) {
            val filtered = filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, category)
            assertTrue(
                "Category $category must map to 1..6 panels (got ${filtered.size})",
                filtered.size in 1..6,
            )
            assertTrue("All filtered panels must belong to $category", filtered.all { it.category == category })
        }
        assertEquals(
            listOf(
                SETTINGS_APPEARANCE_PANEL_KEY,
                SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY,
                SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY,
                SETTINGS_LANGUAGE_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.APPEARANCE).map { it.key },
        )
        assertEquals(
            listOf(
                SETTINGS_DISPLAY_NAME_PANEL_KEY,
                SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY,
                SETTINGS_MATURITY_PANEL_KEY,
                SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY,
                SETTINGS_SECURITY_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.ACCOUNT_SAFETY).map { it.key },
        )
        assertEquals(
            listOf(
                SETTINGS_CHAT_BEHAVIOR_PANEL_KEY,
                SETTINGS_KEYWORD_ALERTS_PANEL_KEY,
                SETTINGS_NOTIFICATIONS_PANEL_KEY,
                SETTINGS_CHAT_TRANSLATION_PANEL_KEY,
                SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.CHAT_ALERTS).map { it.key },
        )
        assertEquals(
            listOf(
                SETTINGS_AUDIO_VOICE_PANEL_KEY,
                SETTINGS_VOICE_SHORTCUTS_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.AUDIO_AND_VOICE).map { it.key },
        )
        assertEquals(
            listOf(
                SETTINGS_GRAPHICS_PANEL_KEY,
                SETTINGS_CONTROLS_PANEL_KEY,
                SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.GRAPHICS_CONTROLS).map { it.key },
        )
        assertEquals(
            listOf(
                SETTINGS_CONNECTION_PANEL_KEY,
                SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY,
                SETTINGS_PROXY_HANDOFF_PANEL_KEY,
                SETTINGS_LOVENSE_PANEL_KEY,
                SETTINGS_ADVANCED_PANEL_KEY,
                SETTINGS_LOCAL_REGION_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.CONNECTIONS_INTEGRATIONS).map { it.key },
        )
        assertEquals(
            listOf(
                SETTINGS_BRAND_HEADER_KEY,
                SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY,
                SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY,
                SETTINGS_DIAGNOSTICS_PANEL_KEY,
            ),
            filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, SettingsPanelCategory.SYSTEM_DATA).map { it.key },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhoneHeaderRendersSingleRowWithin130Dp() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val headerBounds = composeRule.onNodeWithTag("settings_search_and_category_header")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected compact phone Settings header height <= 130.dp (was ${headerBounds.height})",
            headerBounds.height <= 130.dp,
        )
        val pillBarBounds = composeRule.onNodeWithTag("settings_category_pill_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected single-row horizontal category pill bar height in 48..56.dp (was ${pillBarBounds.height})",
            pillBarBounds.height in 48.dp..56.dp,
        )
    }

    @Test
    fun categoryPillsFilterPanelsCombineWithSearchResetAndDeepLink() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val pillBar = composeRule.onNodeWithTag("settings_category_pill_bar")
        val prefsList = composeRule.onNodeWithTag("settings_prefs_section")
        val allPill = composeRule.onNodeWithTag(settingsCategoryPillTag(null))
        val _ = allPill.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)

        // Category pills live in a single-row horizontally scrollable LazyRow:
        // scroll each chip into view to confirm all 6 categories are reachable with >= 48dp height.
        for (category in SettingsPanelCategory.entries) {
            val tag = settingsCategoryPillTag(category)
            val _ = pillBar.performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val pill = composeRule.onNodeWithTag(tag)
            val _ = pill.assertIsDisplayed().assertIsNotSelected().assertHeightIsAtLeast(48.dp)
        }

        // Tap Account & Safety pill -> Display Name, Account Maturity, and Security panels auto-expand immediately
        val accountSafetyTag = settingsCategoryPillTag(SettingsPanelCategory.ACCOUNT_SAFETY)
        val _ = pillBar.performScrollToNode(hasTestTag(accountSafetyTag))
        composeRule.waitForIdle()
        val accountSafetyPill = composeRule.onNodeWithTag(accountSafetyTag)
        val _ = accountSafetyPill.assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = accountSafetyPill.assertIsSelected()
        val _ = composeRule.onNodeWithTag("${SETTINGS_DISPLAY_NAME_PANEL_KEY}_header").assertIsDisplayed()
        // Body controls inside Display Name are visible immediately without a second tap
        val _ = composeRule.onNodeWithTag("settings_display_name_format_display_name_with_username").assertIsDisplayed()
        composeRule.onNodeWithTag("${SETTINGS_APPEARANCE_PANEL_KEY}_header").assertDoesNotExist()

        // Manual header tap collapses and re-expands Display Name while Account & Safety remains active
        val displayNameHeader = composeRule.onNodeWithTag("${SETTINGS_DISPLAY_NAME_PANEL_KEY}_header")
        val _ = displayNameHeader.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_display_name_format_display_name_with_username").assertDoesNotExist()
        val _ = displayNameHeader.performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_display_name_format_display_name_with_username").assertIsDisplayed()

        // Other panels in Account & Safety remain shown & expanded
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_MATURITY_PANEL_KEY}_header"))
        val _ = composeRule.onNodeWithTag("${SETTINGS_MATURITY_PANEL_KEY}_header").assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_SECURITY_PANEL_KEY}_header"))
        val _ = composeRule.onNodeWithTag("${SETTINGS_SECURITY_PANEL_KEY}_header").assertIsDisplayed()

        // Tapping All restores the default overview state (Brand + Appearance expanded, niche panels collapsed)
        val _ = pillBar.performScrollToNode(hasTestTag(settingsCategoryPillTag(null)))
        composeRule.waitForIdle()
        val _ = allPill.assertIsDisplayed().assertIsNotSelected().performClick()
        composeRule.waitForIdle()
        val _ = allPill.assertIsSelected()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_brand_header_title)).assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_DISPLAY_NAME_PANEL_KEY}_header"))
        composeRule.onNodeWithTag("settings_display_name_format_display_name_with_username").assertDoesNotExist()

        // Re-select Account & Safety, then search for a panel in another category -> empty state
        val _ = pillBar.performScrollToNode(hasTestTag(accountSafetyTag))
        composeRule.waitForIdle()
        val _ = accountSafetyPill.performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("Lovense")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("settings_search_empty_state").assertIsDisplayed()

        // Empty-state reset clears search & category back to All and restores default overview state
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_search_reset_action)).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_empty_state").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_search_clear").assertDoesNotExist()
        val _ = pillBar.performScrollToNode(hasTestTag(settingsCategoryPillTag(null)))
        composeRule.waitForIdle()
        val _ = allPill.assertIsDisplayed().assertIsSelected()
        val _ = composeRule.onNodeWithText(app.getString(R.string.settings_brand_header_title)).assertIsDisplayed()
        // Default overview state keeps non-default panels collapsed again
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_DISPLAY_NAME_PANEL_KEY}_header"))
        composeRule.onNodeWithTag("settings_display_name_format_display_name_with_username").assertDoesNotExist()

        // Select Connections & Integrations category, search within it, then clear search (keeping category active)
        val connectionsIntegrationsTag = settingsCategoryPillTag(SettingsPanelCategory.CONNECTIONS_INTEGRATIONS)
        val _ = pillBar.performScrollToNode(hasTestTag(connectionsIntegrationsTag))
        composeRule.waitForIdle()
        val connectionsIntegrationsPill = composeRule.onNodeWithTag(connectionsIntegrationsTag)
        val _ = connectionsIntegrationsPill.assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = connectionsIntegrationsPill.assertIsSelected()
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_CONNECTION_PANEL_KEY}_header"))
        val _ = composeRule.onNodeWithTag("${SETTINGS_CONNECTION_PANEL_KEY}_header").assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_LOVENSE_PANEL_KEY}_header"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_LOVENSE_PANEL_KEY}_header").assertIsDisplayed()
        composeRule.onNodeWithTag("${SETTINGS_SECURITY_PANEL_KEY}_header").assertDoesNotExist()

        composeRule.onNodeWithTag("settings_search_input").performTextInput("RLVa")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_ADVANCED_PANEL_KEY}_header").assertIsDisplayed()
        composeRule.onNodeWithTag("${SETTINGS_LOVENSE_PANEL_KEY}_header").assertDoesNotExist()

        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()
        val _ = pillBar.performScrollToNode(hasTestTag(connectionsIntegrationsTag))
        val _ = connectionsIntegrationsPill.assertIsDisplayed().assertIsSelected()
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_LOVENSE_PANEL_KEY}_header"))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_LOVENSE_PANEL_KEY}_header").assertIsDisplayed()

        // Deep-link to a panel outside Connections & Integrations resets category to All, expands target, and scrolls to it
        app.host.openSettingsTargetKey.value = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY
        composeRule.waitForIdle()
        assertNull(app.host.openSettingsTargetKey.value)
        val _ = pillBar.performScrollToNode(hasTestTag(settingsCategoryPillTag(null)))
        composeRule.waitForIdle()
        val _ = allPill.assertIsDisplayed().assertIsSelected()
        val _ = composeRule.onNodeWithTag("settings_backup_export_button").assertIsDisplayed()

        // Switching SettingsScreen to cache sub-view hides category pills and retains full CacheSectionMode.ALL controls
        composeRule.runOnUiThread {
            app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "cache")
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_category_pill_bar").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("settings_cache_budget_slider").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_cache_clear_current_grid").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_cache_autopurge_switch").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_cache_toggle_textures").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun audioAndVoiceKeywordsMatchAudioVoicePanel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to app.getString(it.titleRes) }
        val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to if (descriptor.keywordsRes != 0) app.getString(descriptor.keywordsRes) else ""
        }
        for (query in listOf("volume", "music", "voice", "moap", "spatial", "vivox", "audio", "autoplay")) {
            val matches = filterSettingsPanels(
                descriptors = SETTINGS_PANEL_DESCRIPTORS,
                query = query,
                titleProvider = { titles[it.key].orEmpty() },
                keywordsProvider = { keywords[it.key].orEmpty() },
            ).map { it.key }
            assertTrue(
                "Expected query '$query' to match $SETTINGS_AUDIO_VOICE_PANEL_KEY (got $matches)",
                SETTINGS_AUDIO_VOICE_PANEL_KEY in matches,
            )
        }
    }

    @Test
    fun audioAndVoiceCategoryPillFiltersSyncsAudioSettingsAndOpensSoundMixerCleanly() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null
        app.host.setAudio {
            it.copy(
                masterMuted = false,
                masterVolume = 0.7f,
                soundOn = true,
                earsAtCamera = true,
                headTrackedSpatialAudio = true,
                musicOn = true,
                mediaOn = false,
            )
        }
        var openSoundMixerCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(
                    host = app.host,
                    onOpenSoundMixer = { openSoundMixerCount += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val pillBar = composeRule.onNodeWithTag("settings_category_pill_bar")
        val prefsList = composeRule.onNodeWithTag("settings_prefs_section")
        val audioTag = settingsCategoryPillTag(SettingsPanelCategory.AUDIO_AND_VOICE)
        val _ = pillBar.performScrollToNode(hasTestTag(audioTag))
        composeRule.waitForIdle()
        val audioPill = composeRule.onNodeWithTag(audioTag)
        val _ = audioPill.assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val _ = audioPill.assertIsSelected()
        val _ = composeRule.onNodeWithTag("${SETTINGS_AUDIO_VOICE_PANEL_KEY}_header").assertIsDisplayed()
        composeRule.onNodeWithTag("${SETTINGS_APPEARANCE_PANEL_KEY}_header").assertDoesNotExist()

        // Thinned Audio & Voice panel renders read-only status summary and omits duplicated mixer controls.
        val _ = composeRule.onNodeWithTag("settings_audio_voice_status_summary").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_audio_voice_mute_button").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_master_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_3d_ambient_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_spatial_camera_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_head_tracked_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_parcel_music_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_parcel_media_switch").assertDoesNotExist()

        // Tapping Open Sound & Voice Mixer clears stale openSoundTargetKey and invokes onOpenSoundMixer.
        app.host.openSoundTargetKey.value = SOUND_NOTIFICATIONS_PANEL_KEY
        val _ = composeRule.onNodeWithTag("settings_audio_voice_open_mixer_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertNull(app.host.openSoundTargetKey.value)
        assertEquals(1, openSoundMixerCount)
    }

    @Test
    fun audioAndVoicePanelInlineUiSoundsVoiceControlsGuardsAndDeepLinksStayInSync() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null
        app.host.openSoundTargetKey.value = null
        app.host.setAudio {
            it.copy(
                masterMuted = true,
                masterVolume = 0.7f,
            )
        }
        var openSoundMixerCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(
                    host = app.host,
                    onOpenSoundMixer = { openSoundMixerCount += 1 },
                )
            }
        }
        composeRule.waitForIdle()

        val pillBar = composeRule.onNodeWithTag("settings_category_pill_bar")
        val audioTag = settingsCategoryPillTag(SettingsPanelCategory.AUDIO_AND_VOICE)
        val _ = pillBar.performScrollToNode(hasTestTag(audioTag))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(audioTag).assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        // Duplicated UI sounds, voice PTT switches, and secondary deep-link buttons are no longer rendered in Settings.
        composeRule.onNodeWithTag("settings_audio_voice_ui_sounds_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_ui_sounds_slider").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_ui_interaction_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_open_ui_sounds_button").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_listen_only_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_ptt_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_ptt_toggle_switch").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_audio_voice_open_voice_button").assertDoesNotExist()

        // Status summary and single primary SoundScreen CTA remain visible and responsive.
        val _ = composeRule.onNodeWithTag("settings_audio_voice_status_summary").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_audio_voice_open_mixer_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertNull(app.host.openSoundTargetKey.value)
        assertEquals(1, openSoundMixerCount)
    }

    @Test
    fun appearanceChatAlertsAndGraphicsControlsFiltersIsolateExtractedPanels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null
        app.host.setCompactDensityEnabled(false)
        app.host.setLargeTypeEnabled(false)
        app.host.setDesktopFloatersEnabled(false)
        app.host.setReduceMotionEnabled(false)
        app.host.setAutoSendDictatedChat(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val pillBar = composeRule.onNodeWithTag("settings_category_pill_bar")
        val prefsList = composeRule.onNodeWithTag("settings_prefs_section")

        // 1. Appearance pill shows Theme & Layout Studio, Display & Accessibility (expanded with 4 switches), and Language
        val appearanceTag = settingsCategoryPillTag(SettingsPanelCategory.APPEARANCE)
        val _ = pillBar.performScrollToNode(hasTestTag(appearanceTag))
        val _ = composeRule.onNodeWithTag(appearanceTag).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("${SETTINGS_APPEARANCE_PANEL_KEY}_header").assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY}_header"))
        val _ = composeRule.onNodeWithTag("${SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY}_header").assertIsDisplayed()

        for (toggleTag in listOf(
            "settings_compact_density_toggle",
            "settings_large_type_toggle",
            "settings_desktop_floaters_toggle",
            "settings_reduce_motion_toggle",
        )) {
            val _ = prefsList.performScrollToNode(hasTestTag(toggleTag))
            val _ = composeRule.onNodeWithTag(toggleTag).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        val _ = composeRule.onNodeWithTag("settings_reduce_motion_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(app.host.reduceMotionEnabled.value)

        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_LANGUAGE_PANEL_KEY}_header"))
        val _ = composeRule.onNodeWithTag("${SETTINGS_LANGUAGE_PANEL_KEY}_header").assertIsDisplayed()

        // 2. Chat & Alerts pill shows Chat Behavior & Input with all 4 chat sections alongside alerts/translation/AI
        val chatAlertsTag = settingsCategoryPillTag(SettingsPanelCategory.CHAT_ALERTS)
        val _ = pillBar.performScrollToNode(hasTestTag(chatAlertsTag))
        val _ = composeRule.onNodeWithTag(chatAlertsTag).performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("${SETTINGS_CHAT_BEHAVIOR_PANEL_KEY}_header").assertIsDisplayed()
        for (toggleTag in listOf(
            "settings_auto_send_dictated_chat_toggle",
            "settings_play_typing_animation_toggle",
            "settings_chat_allow_mu_pose_toggle",
            "settings_overhead_chat_bubbles_toggle",
        )) {
            val _ = prefsList.performScrollToNode(hasTestTag(toggleTag))
            val _ = composeRule.onNodeWithTag(toggleTag).performScrollTo()
                .assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        }
        val _ = prefsList.performScrollToNode(hasTestTag("${SETTINGS_KEYWORD_ALERTS_PANEL_KEY}_header"))
        val _ = composeRule.onNodeWithTag("${SETTINGS_KEYWORD_ALERTS_PANEL_KEY}_header").assertIsDisplayed()

        // 3. Graphics & Controls pill keeps Controls & Input focused on haptics and gamepad controls only
        val graphicsControlsTag = settingsCategoryPillTag(SettingsPanelCategory.GRAPHICS_CONTROLS)
        val _ = pillBar.performScrollToNode(hasTestTag(graphicsControlsTag))
        val _ = composeRule.onNodeWithTag(graphicsControlsTag).performClick()
        composeRule.waitForIdle()

        val _ = prefsList.performScrollToNode(hasTestTag("settings_haptics_toggle"))
        val _ = composeRule.onNodeWithTag("settings_haptics_toggle").assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("settings_open_controls"))
        val _ = composeRule.onNodeWithTag("settings_open_controls").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_compact_density_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_reduce_motion_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_auto_send_dictated_chat_toggle").assertDoesNotExist()
        composeRule.onNodeWithTag("settings_overhead_chat_bubbles_toggle").assertDoesNotExist()
    }

    @Test
    fun searchQueriesForExtractedDisplayAndChatControlsExpandMatchingPanels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to app.getString(it.titleRes) }
        val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to if (descriptor.keywordsRes != 0) app.getString(descriptor.keywordsRes) else ""
        }

        for (query in listOf("floaters", "desktop", "reduce motion", "accessibility")) {
            val matches = filterSettingsPanels(
                descriptors = SETTINGS_PANEL_DESCRIPTORS,
                query = query,
                titleProvider = { titles[it.key].orEmpty() },
                keywordsProvider = { keywords[it.key].orEmpty() },
            ).map { it.key }
            assertTrue(
                "Expected query '$query' to match $SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY (got $matches)",
                SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY in matches,
            )
            assertFalse(
                "Did not expect query '$query' to match $SETTINGS_CONTROLS_PANEL_KEY (got $matches)",
                SETTINGS_CONTROLS_PANEL_KEY in matches,
            )
        }

        for (query in listOf("bubbles", "overhead", "auto-replace", "dictation")) {
            val matches = filterSettingsPanels(
                descriptors = SETTINGS_PANEL_DESCRIPTORS,
                query = query,
                titleProvider = { titles[it.key].orEmpty() },
                keywordsProvider = { keywords[it.key].orEmpty() },
            ).map { it.key }
            assertTrue(
                "Expected query '$query' to match $SETTINGS_CHAT_BEHAVIOR_PANEL_KEY (got $matches)",
                SETTINGS_CHAT_BEHAVIOR_PANEL_KEY in matches,
            )
            assertFalse(
                "Did not expect query '$query' to match $SETTINGS_CONTROLS_PANEL_KEY (got $matches)",
                SETTINGS_CONTROLS_PANEL_KEY in matches,
            )
        }

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_search_input").performTextInput("floaters")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY}_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_desktop_floaters_toggle").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("auto-replace")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_CHAT_BEHAVIOR_PANEL_KEY}_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_prefs_section").performScrollToNode(hasTestTag("settings_chat_auto_replace_toggle"))
        val _ = composeRule.onNodeWithTag("settings_chat_auto_replace_toggle").assertIsDisplayed()
    }

    @Test
    fun resolveSettingsLazyListIndexAppliesFoldedHeaderOffset() {
        val baseIndex = resolveSettingsPanelIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY)
        assertTrue(baseIndex >= 0)
        assertEquals(
            baseIndex,
            resolveSettingsLazyListIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY, headerFoldedInList = false),
        )
        assertEquals(
            baseIndex + 1,
            resolveSettingsLazyListIndex(SETTINGS_PANEL_DESCRIPTORS, SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY, headerFoldedInList = true),
        )
        assertEquals(
            -1,
            resolveSettingsLazyListIndex(SETTINGS_PANEL_DESCRIPTORS, "settings_unknown_panel", headerFoldedInList = true),
        )
    }

    @Test
    fun settingsScreenFoldsHeaderInCompactLandscapeAndDeepLinksWithoutOffByOne() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(Modifier.size(width = 640.dp, height = 240.dp)) {
                    SettingsScreen(host = app.host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("settings_search_and_category_header").assertIsDisplayed()

        // Deep-link to a bottom niche panel while header is folded inside LazyColumn.
        app.host.openSettingsTargetKey.value = SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY
        composeRule.waitForIdle()

        assertNull(app.host.openSettingsTargetKey.value)
        val _ = composeRule.onNodeWithTag("${SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY}_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_backup_export_button").assertExists()
        // Header scrolled off-screen with the LazyColumn, confirming it folded into the list.
        composeRule.onNodeWithTag("settings_search_and_category_header").assertDoesNotExist()
    }

    @Test
    fun searchCoverageContractCoversSplitConnectionPanelsSiblingKeywordsAndSectionTitles() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to app.getString(it.titleRes) }
        val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to if (descriptor.keywordsRes != 0) app.getString(descriptor.keywordsRes) else ""
        }
        val sectionTitles = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to descriptor.sectionTitleResIds.joinToString(" ") { resId -> app.getString(resId) }
        }
        val categories = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to app.getString(descriptor.category.titleRes)
        }

        fun matchesFor(query: String): List<String> = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = query,
            titleProvider = { titles[it.key].orEmpty() },
            sectionTitlesProvider = { sectionTitles[it.key].orEmpty() },
            keywordsProvider = { keywords[it.key].orEmpty() },
            categoryProvider = { categories[it.key].orEmpty() },
        ).map { it.key }

        for (query in listOf("cellular", "data saver", "metered", "budget", "forecast", "thermal")) {
            val matches = matchesFor(query)
            assertTrue(
                "Expected query '$query' to match $SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY (got $matches)",
                SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY in matches,
            )
        }

        for (query in listOf("proxy", "socks", "handoff", "continuity")) {
            val matches = matchesFor(query)
            assertTrue(
                "Expected query '$query' to match $SETTINGS_PROXY_HANDOFF_PANEL_KEY (got $matches)",
                SETTINGS_PROXY_HANDOFF_PANEL_KEY in matches,
            )
        }

        for (query in listOf("colors", "text colors")) {
            val matches = matchesFor(query)
            assertTrue(
                "Expected query '$query' to match $SETTINGS_CHAT_BEHAVIOR_PANEL_KEY (got $matches)",
                SETTINGS_CHAT_BEHAVIOR_PANEL_KEY in matches,
            )
        }

        for (query in listOf("avatar", "complexity", "impostor", "preset", "thermal")) {
            val matches = matchesFor(query)
            assertTrue(
                "Expected query '$query' to match $SETTINGS_GRAPHICS_PANEL_KEY (got $matches)",
                SETTINGS_GRAPHICS_PANEL_KEY in matches,
            )
        }

        for (query in listOf("password", "passwords", "mfa")) {
            val matches = matchesFor(query)
            assertTrue(
                "Expected query '$query' to match $SETTINGS_SECURITY_PANEL_KEY (got $matches)",
                SETTINGS_SECURITY_PANEL_KEY in matches,
            )
        }

        val descriptorsWithSections = SETTINGS_PANEL_DESCRIPTORS.filter { it.sectionTitleResIds.isNotEmpty() }
        assertTrue("Expected descriptors to declare sectionTitleResIds", descriptorsWithSections.isNotEmpty())
        for (descriptor in descriptorsWithSections) {
            for (sectionResId in descriptor.sectionTitleResIds) {
                val sectionTitle = app.getString(sectionResId)
                assertTrue(
                    "Section title resource $sectionResId on ${descriptor.key} must not be blank",
                    sectionTitle.isNotBlank(),
                )
                val matches = matchesFor(sectionTitle)
                assertTrue(
                    "Expected section title '$sectionTitle' to match owning panel ${descriptor.key} (got $matches)",
                    descriptor.key in matches,
                )
            }
        }
    }

    @Test
    fun splitConnectionPanelsExpandOnSearchAndRenderInConnectionsCategory() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val searchInput = composeRule.onNodeWithTag("settings_search_input")
        val prefsList = composeRule.onNodeWithTag("settings_prefs_section")

        searchInput.performTextInput("cellular")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY}_header").assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("settings_cellular_preset_ultra"))
        val _ = composeRule.onNodeWithTag("settings_cellular_preset_ultra").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()
        searchInput.performTextInput("proxy")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_PROXY_HANDOFF_PANEL_KEY}_header").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("settings_proxy_row").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()
        searchInput.performTextInput("handoff")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("${SETTINGS_PROXY_HANDOFF_PANEL_KEY}_header").assertIsDisplayed()
        val _ = prefsList.performScrollToNode(hasTestTag("settings_android_handoff_toggle"))
        val _ = composeRule.onNodeWithTag("settings_android_handoff_toggle").assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("settings_search_clear").performClick()
        composeRule.waitForIdle()

        val pillBar = composeRule.onNodeWithTag("settings_category_pill_bar")
        val connectionsTag = settingsCategoryPillTag(SettingsPanelCategory.CONNECTIONS_INTEGRATIONS)
        val _ = pillBar.performScrollToNode(hasTestTag(connectionsTag))
        val _ = composeRule.onNodeWithTag(connectionsTag).performClick()
        composeRule.waitForIdle()

        for (panelKey in listOf(
            SETTINGS_CONNECTION_PANEL_KEY,
            SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY,
            SETTINGS_PROXY_HANDOFF_PANEL_KEY,
        )) {
            val _ = prefsList.performScrollToNode(hasTestTag("${panelKey}_header"))
            val _ = composeRule.onNodeWithTag("${panelKey}_header").assertIsDisplayed()
        }
    }

    @Test
    fun subSectionSearchAutoExpandAndManualTogglePrecedence() {
        // Default collapsed sub-sections stay collapsed when search query is blank.
        assertFalse(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR,
                searchQuery = "",
            ),
        )
        assertFalse(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.CHAT_PRIVACY_LOOKAT,
                searchQuery = "",
            ),
        )

        // Searching "SSAO" auto-expands the Anti-Aliasing/SSAO/SSR sub-section and leaves unrelated collapsed sections closed.
        assertTrue(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR,
                searchQuery = "SSAO",
            ),
        )
        assertFalse(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS,
                searchQuery = "SSAO",
            ),
        )

        // Searching "LookAt" auto-expands the LookAt Privacy sub-section.
        assertTrue(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.CHAT_PRIVACY_LOOKAT,
                searchQuery = "LookAt",
            ),
        )

        // Manual toggles take precedence over search auto-expand (both collapse and expand).
        assertFalse(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR,
                searchQuery = "SSAO",
                manualOverrides = mapOf(SettingsSubSectionIds.GRAPHICS_LIGHTING_AA_SSAO_SSR to false),
            ),
        )
        assertTrue(
            resolveSettingsSubSectionExpanded(
                sectionId = SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS,
                searchQuery = "SSAO",
                manualOverrides = mapOf(SettingsSubSectionIds.GRAPHICS_LIGHTING_AURORA_SHADERS to true),
            ),
        )

        // Top-level Settings panel search also matches SSAO (Graphics) and LookAt (Security).
        val ssaoPanels = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "SSAO",
            titleProvider = { "" },
            subtitleProvider = { "" },
        ).map { it.key }
        assertTrue(SETTINGS_GRAPHICS_PANEL_KEY in ssaoPanels)

        val lookAtPanels = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = "LookAt",
            titleProvider = { "" },
            subtitleProvider = { "" },
        ).map { it.key }
        assertTrue(SETTINGS_SECURITY_PANEL_KEY in lookAtPanels)
    }

    @Test
    fun backfilledSettingsPanelSearchQueriesMatchOwningPanels() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to app.getString(it.titleRes) }
        val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to if (descriptor.keywordsRes != 0) app.getString(descriptor.keywordsRes) else ""
        }
        val sectionTitles = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to descriptor.sectionTitleResIds.joinToString(" ") { resId -> app.getString(resId) }
        }
        val categories = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to app.getString(descriptor.category.titleRes)
        }

        fun matchesFor(query: String): List<String> = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = query,
            titleProvider = { titles[it.key].orEmpty() },
            sectionTitlesProvider = { sectionTitles[it.key].orEmpty() },
            keywordsProvider = { keywords[it.key].orEmpty() },
            categoryProvider = { categories[it.key].orEmpty() },
        ).map { it.key }

        val expectedByPanel = mapOf(
            SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY to listOf(
                "visual comfort",
                "flashing",
                "glare",
                "pause live telemetry",
            ),
            SETTINGS_SECURITY_PANEL_KEY to listOf(
                "guest",
                "guest handoff",
                "pinning",
            ),
            SETTINGS_CONTROLS_PANEL_KEY to listOf(
                "quiet mode",
                "beat haptics",
                "compass",
                "wayfinding",
            ),
            SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY to listOf(
                "vault",
                "lpvault",
                "encrypted",
                "auto backup",
            ),
            SETTINGS_NOTIFICATIONS_PANEL_KEY to listOf(
                "friend presence",
                "young avatar",
                "chime",
                "incoming voice",
            ),
        )

        for ((panelKey, queries) in expectedByPanel) {
            for (query in queries) {
                val matches = matchesFor(query)
                assertTrue(
                    "Expected query '$query' to match $panelKey (got $matches)",
                    panelKey in matches,
                )
            }
        }

        val handoffMatches = matchesFor("handoff")
        assertTrue(
            "Expected query 'handoff' to match $SETTINGS_SECURITY_PANEL_KEY (got $handoffMatches)",
            SETTINGS_SECURITY_PANEL_KEY in handoffMatches,
        )
        assertTrue(
            "Expected query 'handoff' to match $SETTINGS_PROXY_HANDOFF_PANEL_KEY (got $handoffMatches)",
            SETTINGS_PROXY_HANDOFF_PANEL_KEY in handoffMatches,
        )
    }

    @Test
    fun collapsedSettingsPanelsRenderedSectionAndPrimarySwitchTitlesMatchSearchIndex() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val collapsedDescriptors = SETTINGS_PANEL_DESCRIPTORS.filter { !it.defaultExpanded }
        assertEquals(SETTINGS_PANEL_DESCRIPTORS.size - 2, collapsedDescriptors.size)

        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
        app.host.openSettingsTargetKey.value = null

        var capturedSearchText: SettingsPanelSearchText? = null
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                capturedSearchText = settingsPanelSearchText(
                    brandSubtitle = "",
                    graphicsLabel = "",
                    lovenseSubtitle = "",
                    advancedSubtitle = "",
                    diagnosticsSubtitle = "",
                )
                SettingsScreen(host = app.host)
            }
        }
        composeRule.waitForIdle()

        val searchText = requireNotNull(capturedSearchText) { "settingsPanelSearchText must be captured" }
        val titles = SETTINGS_PANEL_DESCRIPTORS.associate { it.key to app.getString(it.titleRes) }
        val keywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
            descriptor.key to if (descriptor.keywordsRes != 0) app.getString(descriptor.keywordsRes) else ""
        }

        fun matchesFor(query: String): List<String> = filterSettingsPanels(
            descriptors = SETTINGS_PANEL_DESCRIPTORS,
            query = query,
            titleProvider = { titles[it.key].orEmpty() },
            subtitleProvider = { searchText.subtitles[it.key].orEmpty() },
            sectionTitlesProvider = { searchText.sectionTitles[it.key].orEmpty() },
            keywordsProvider = { keywords[it.key].orEmpty() },
            categoryProvider = { searchText.categories[it.key].orEmpty() },
        ).map { it.key }

        fun findPanelRoot(headerNode: SemanticsNode): SemanticsNode {
            var current: SemanticsNode? = headerNode.parent
            while (current != null) {
                if (SemanticsProperties.PaneTitle in current.config) {
                    return current
                }
                current = current.parent
            }
            return headerNode.parent ?: headerNode
        }

        fun collectRenderedTitles(
            panelRoot: SemanticsNode,
            headerId: Int,
        ): List<Pair<String, String>> {
            val collected = mutableListOf<Pair<String, String>>()
            val stack = ArrayDeque<SemanticsNode>()
            stack.addLast(panelRoot)
            while (stack.isNotEmpty()) {
                val node = stack.removeLast()
                if (node.id == headerId) continue
                val isHeading = SemanticsProperties.Heading in node.config
                val isSwitch = node.config.getOrNull(SemanticsProperties.Role) == Role.Switch
                if (isHeading) {
                    val headingText = node.config.getOrNull(SemanticsProperties.Text)
                        ?.firstOrNull()
                        ?.text
                        ?.replace(Regex("\\s*\\(\\d+/\\d+\\)$"), "")
                        ?.trim()
                        .orEmpty()
                    if (headingText.isNotBlank()) {
                        collected += "section" to headingText
                    }
                } else if (isSwitch) {
                    val switchTitle = node.config.getOrNull(SemanticsProperties.Text)
                        ?.firstOrNull()
                        ?.text
                        ?.trim()
                        .orEmpty()
                    if (switchTitle.isNotBlank()) {
                        collected += "switch" to switchTitle
                    }
                }
                for (child in node.children) {
                    stack.addLast(child)
                }
            }
            return collected
        }

        val explicitSubsectionTitlesByPanel = mapOf(
            SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY to listOf(
                app.getString(R.string.world_visual_comfort_title),
            ),
            SETTINGS_NOTIFICATIONS_PANEL_KEY to listOf(
                app.getString(R.string.radar_alerts_sheet_title),
                app.getString(FeatureSettingsR.string.friend_presence_alerts_title),
            ),
        )

        val failures = mutableListOf<String>()
        for (descriptor in collapsedDescriptors) {
            app.host.openSettingsTargetKey.value = descriptor.key
            composeRule.waitForIdle()

            val headerTag = "${descriptor.key}_header"
            val headerNode = composeRule.onNodeWithTag(headerTag).fetchSemanticsNode()
            val panelRoot = findPanelRoot(headerNode)
            val renderedTitles = collectRenderedTitles(panelRoot, headerNode.id)

            // Also verify explicit non-ThemedSectionTitle subsection headings rendered inside the panel.
            val allPanelText = buildSet {
                val stack = ArrayDeque<SemanticsNode>()
                stack.addLast(panelRoot)
                while (stack.isNotEmpty()) {
                    val node = stack.removeLast()
                    node.config.getOrNull(SemanticsProperties.Text)?.forEach { this += it.text.trim() }
                    node.children.forEach { stack.addLast(it) }
                }
            }
            for (expectedSubsection in explicitSubsectionTitlesByPanel[descriptor.key].orEmpty()) {
                if (expectedSubsection !in allPanelText) {
                    failures += "${descriptor.key}: expected rendered subsection '$expectedSubsection' was not found in panel tree"
                } else if (descriptor.key !in matchesFor(expectedSubsection)) {
                    failures += "${descriptor.key}: rendered subsection '$expectedSubsection' does not match via filterSettingsPanels"
                }
            }

            for ((kind, title) in renderedTitles) {
                val matches = matchesFor(title)
                if (descriptor.key !in matches) {
                    failures += "${descriptor.key}: rendered $kind title '$title' does not match via filterSettingsPanels (got $matches)"
                }
            }
        }

        assertTrue(
            "Collapsed settings panel search parity failures (${failures.size}):\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }
}
