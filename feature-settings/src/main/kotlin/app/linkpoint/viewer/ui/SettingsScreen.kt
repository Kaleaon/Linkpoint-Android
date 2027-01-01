package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.maxAllowedTextureDimension
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.feature.settings.R as FeatureSettingsR

const val SETTINGS_BRAND_HEADER_KEY = "settings_brand_header"
const val SETTINGS_APPEARANCE_PANEL_KEY = "settings_appearance_panel"
const val SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY = "settings_display_accessibility_panel"
const val SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY = "settings_navigation_layout_panel"
const val SETTINGS_LANGUAGE_PANEL_KEY = "settings_language_panel"
const val SETTINGS_DISPLAY_NAME_PANEL_KEY = "settings_display_name_panel"
const val SETTINGS_CHAT_BEHAVIOR_PANEL_KEY = "settings_chat_behavior_panel"
const val SETTINGS_MATURITY_PANEL_KEY = "settings_account_maturity_panel"
const val SETTINGS_GRAPHICS_PANEL_KEY = "settings_graphics_panel"
const val SETTINGS_CONTROLS_PANEL_KEY = "settings_controls_panel"
const val SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY = "settings_hud_overlay_layout_panel"
const val SETTINGS_CHAT_TRANSLATION_PANEL_KEY = "settings_chat_translation_panel"
const val SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY = "settings_chat_intelligence_panel"
const val SETTINGS_LOVENSE_PANEL_KEY = "settings_lovense_panel"
const val SETTINGS_ADVANCED_PANEL_KEY = "settings_advanced_panel"
const val SETTINGS_LOCAL_REGION_PANEL_KEY = "settings_local_region_panel"
const val SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY = "settings_account_privacy_panel"
const val SETTINGS_SECURITY_PANEL_KEY = "settings_security_panel"
const val SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY = "settings_firebase_account_panel"
const val SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY = "settings_backup_restore_reset_panel"
const val SETTINGS_DIAGNOSTICS_PANEL_KEY = "settings_diagnostics_panel"

@Composable
fun SettingsScreen(
    host: ViewerHost,
    onOpenControls: () -> Unit = {},
    onOpenBugReports: () -> Unit = {},
    onOpenDeveloperSettings: () -> Unit = {},
    onOpenSoundNotifications: () -> Unit = {},
    onOpenSoundMixer: () -> Unit = {},
    onOpenAvatarRenderSettings: () -> Unit = {},
    onEdit2dHudLayout: (() -> Unit)? = host::requestHud2dEditLayoutMode,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val activeLayout = LocalLinkpointLayout.current
    val currentPalette by host.palette.collectAsStateWithLifecycle()
    val activePalette = Palettes.byKey(currentPalette)
    val activeGroup = activePalette.family()

    val graphicsSnapshot by host.graphicsQualitySnapshot.collectAsStateWithLifecycle()
    val batterySaver by host.batterySaverEnabled.collectAsStateWithLifecycle()
    val renderBackendStatus by host.renderBackendStatus.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
    val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsStateWithLifecycle()
    val autoSaveDownloads by host.bugReporter.autoSaveToDownloadsEnabled.collectAsStateWithLifecycle()
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val performanceMonitor by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val reportCount by host.bugReporter.reports.collectAsStateWithLifecycle()
    LaunchedEffect(host.bugReporter) {
        host.bugReporter.ensureReportsHydratedAsync()
    }
    val state = rememberSettingsScreenState(lovenseConfig)

    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val excludeAntiAliasingForDisplay = renderBackendStatus.activeBackend == RenderEngineBackend.OPENGL_ES
    val maxAllowedTextureDimension = remember(deviceTier, graphicsSnapshot.maxTextureDimension) {
        host.maxAllowedTextureDimension
    }
    val matchingGraphicsPreset = remember(graphicsSnapshot, excludeAntiAliasingForDisplay, maxAllowedTextureDimension) {
        WorldRenderOptimization.matchingPreset(
            graphicsSnapshot,
            excludeAntiAliasing = excludeAntiAliasingForDisplay,
            maxAllowedTextureDimension = maxAllowedTextureDimension,
        )
    }
    val nearestGraphicsPreset = remember(graphicsSnapshot, excludeAntiAliasingForDisplay, maxAllowedTextureDimension) {
        GraphicsPreset.byLevel(
            WorldRenderOptimization.nearestPresetLevel(
                graphicsSnapshot,
                excludeAntiAliasing = excludeAntiAliasingForDisplay,
                maxAllowedTextureDimension = maxAllowedTextureDimension,
            ),
        )
    }
    val graphicsBaseLabel = if (matchingGraphicsPreset != null) {
        stringResource(graphicsPresetLabelResId(matchingGraphicsPreset))
    } else {
        stringResource(
            FeatureSettingsR.string.settings_graphics_subtitle_custom,
            stringResource(graphicsPresetLabelResId(nearestGraphicsPreset)),
        )
    }
    val graphicsLabel = if (batterySaver) {
        stringResource(FeatureSettingsR.string.settings_graphics_subtitle_eco, graphicsBaseLabel)
    } else {
        graphicsBaseLabel
    }

    val densityTokens = LocalLinkpointLook.current.densityTokens
    val buttonShape = SettingsThemeStyle.buttonShape(activeLayout)
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
    val settingsListState = rememberLazyListState()
    val settingsScrollScope = rememberCoroutineScope()
    val selectedCategory = state.selectedCategory

    val activeConfiguration = LocalConfiguration.current
    val activeLocale = remember(activeConfiguration) {
        activeConfiguration.locales.takeIf { !it.isEmpty }?.get(0) ?: Locale.getDefault()
    }
    val panelTitles = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to stringResource(descriptor.titleRes)
    }
    val panelKeywords = SETTINGS_PANEL_DESCRIPTORS.associate { descriptor ->
        descriptor.key to if (descriptor.keywordsRes != 0) stringResource(descriptor.keywordsRes) else ""
    }
    val lovenseSubtitle = when {
        !lovenseConfig.enabled -> stringResource(FeatureSettingsR.string.settings_lovense_subtitle_disabled)

        lovenseStatus.panicStopped -> stringResource(FeatureSettingsR.string.settings_lovense_subtitle_paused)

        lovenseStatus.toys.isNotEmpty() -> viewerPluralStringResource(
            "settings_lovense_subtitle_toys",
            "%1\$d toy · Cap %2\$d/20",
            "%1\$d toys · Cap %2\$d/20",
            lovenseStatus.toys.size,
            lovenseStatus.toys.size,
            lovenseConfig.intensityCap,
        )

        else -> stringResource(
            FeatureSettingsR.string.settings_lovense_subtitle_enabled,
            lovenseConfig.host,
            lovenseConfig.intensityCap,
        )
    }
    val advancedSubtitle = settingsAdvancedSubtitle(rlvaEnabled, rlvaRestrictions.size)
    val diagnosticsSubtitle = settingsDiagnosticsSubtitle(autoCapture, reportCount.size)
    val (panelSubtitles, panelSectionTitles, panelCategories) = settingsPanelSearchText(
        brandSubtitle = "${activeLayout.localizedName()} · ${activePalette.localizedName()} · ${stringResource(activeGroup.labelRes)}",
        graphicsLabel = graphicsLabel,
        lovenseSubtitle = lovenseSubtitle,
        advancedSubtitle = advancedSubtitle,
        diagnosticsSubtitle = diagnosticsSubtitle,
    )
    val categoryDescriptors = remember(selectedCategory) {
        filterSettingsPanelsByCategory(SETTINGS_PANEL_DESCRIPTORS, selectedCategory)
    }
    val visibleDescriptors = remember(
        categoryDescriptors,
        state.searchQuery,
        panelTitles,
        panelSubtitles,
        panelSectionTitles,
        panelCategories,
        panelKeywords,
        activeLocale,
    ) {
        filterSettingsPanels(
            descriptors = categoryDescriptors,
            query = state.searchQuery,
            titleProvider = { descriptor -> panelTitles[descriptor.key].orEmpty() },
            subtitleProvider = { descriptor -> panelSubtitles[descriptor.key].orEmpty() },
            keywordsProvider = { descriptor -> panelKeywords[descriptor.key].orEmpty() },
            sectionTitlesProvider = { descriptor -> panelSectionTitles[descriptor.key].orEmpty() },
            categoryProvider = { descriptor -> panelCategories[descriptor.key].orEmpty() },
            locale = activeLocale,
        )
    }
    val pendingScrollTargetKey by host.openSettingsTargetKey.collectAsStateWithLifecycle()
    val rootBackground = if (activeLayout.navChrome == NavChrome.PSP_XMB) Color.Transparent else cs.background
    ResponsiveScreenContainer(
        modifier =
        Modifier
            .fillMaxSize()
            .background(rootBackground)
            .testTag("settings_screen_root"),
        maxWidth = 760.dp,
        contentPadding = PaddingValues(),
        contentModifier = Modifier.testTag("settings_screen_content"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val effectiveFontScale = currentEffectiveFontScale()
            val foldSearchHeaderIntoList = shouldFoldSearchFilterHeaderIntoList(maxHeight, effectiveFontScale)
            val headerOffset = if (foldSearchHeaderIntoList) 1 else 0

            LaunchedEffect(pendingScrollTargetKey, foldSearchHeaderIntoList) {
                val targetKey = pendingScrollTargetKey ?: return@LaunchedEffect
                val needsRecompose = activeSubView != "prefs" || state.searchQuery.isNotBlank() || state.selectedCategoryName != null
                if (activeSubView != "prefs") {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
                }
                state.searchQuery = ""
                state.selectedCategoryName = null
                state.manualExpandedOverrides = mapOf(targetKey to true)
                val expectedTotal = SETTINGS_PANEL_DESCRIPTORS.size + headerOffset
                if (needsRecompose) {
                    snapshotFlow {
                        val currentSubView = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
                        currentSubView == "prefs" &&
                            state.searchQuery.isEmpty() &&
                            state.selectedCategoryName == null &&
                            settingsListState.layoutInfo.totalItemsCount >= expectedTotal
                    }.first { it }
                    withFrameNanos { }
                }
                val targetIndex = resolveSettingsLazyListIndex(SETTINGS_PANEL_DESCRIPTORS, targetKey, foldSearchHeaderIntoList)
                if (targetIndex >= 0) {
                    settingsListState.animateScrollToItem(targetIndex)
                    if (settingsListState.layoutInfo.visibleItemsInfo.none { it.index == targetIndex }) {
                        settingsListState.scrollToItem(targetIndex)
                    }
                }
                host.openSettingsTargetKey.value = null
            }

            val searchHeader: @Composable (Boolean) -> Unit = { folded ->
                SettingsSearchAndCategoryHeader(
                    searchQuery = state.searchQuery,
                    onSearchQueryChange = { nextQuery ->
                        if (nextQuery != state.searchQuery) {
                            state.searchQuery = nextQuery
                            state.manualExpandedOverrides = emptyMap()
                            settingsScrollScope.launch { settingsListState.scrollToItem(0) }
                        }
                    },
                    onClearSearch = {
                        state.searchQuery = ""
                        state.manualExpandedOverrides = emptyMap()
                        val expectedCount = categoryDescriptors.size + headerOffset
                        settingsScrollScope.launch {
                            snapshotFlow { settingsListState.layoutInfo.totalItemsCount }.first { it >= expectedCount }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    selectedCategory = selectedCategory,
                    onSelectCategory = { nextCategory ->
                        state.selectedCategoryName = nextCategory?.name
                        state.manualExpandedOverrides = emptyMap()
                        settingsScrollScope.launch {
                            withFrameNanos { }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    foldedInList = folded,
                )
            }

            CompositionLocalProvider(LocalSettingsSearchQuery provides state.searchQuery) {
                MovableFoldableHeaderList(
                    foldHeaderIntoList = foldSearchHeaderIntoList,
                    headerContent = searchHeader,
                    modifier = Modifier.fillMaxSize(),
                    showHeader = activeSubView != "cache",
                    headerKey = "settings_search_and_category_header",
                    listState = settingsListState,
                    listModifier = {
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag(if (activeSubView == "cache") "settings_cache_section" else "settings_prefs_section")
                    },
                    contentPadding = densityTokens.screenContentPadding.withShellOverlayBottom(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    if (activeSubView == "cache") {
                        storageAndCacheSettingsItems(host)
                    } else {
                        if (visibleDescriptors.isEmpty()) {
                            item(key = "settings_search_empty_state") {
                                SettingsSearchEmptyState(
                                    searchQuery = state.searchQuery,
                                    onReset = {
                                        state.searchQuery = ""
                                        state.selectedCategoryName = null
                                        state.manualExpandedOverrides = emptyMap()
                                        val expectedCount = SETTINGS_PANEL_DESCRIPTORS.size + headerOffset
                                        settingsScrollScope.launch {
                                            snapshotFlow { settingsListState.layoutInfo.totalItemsCount }.first { it >= expectedCount }
                                            settingsListState.scrollToItem(0)
                                        }
                                    },
                                )
                            }
                        } else {
                            for (descriptor in visibleDescriptors) {
                                val panelExpanded = state.isPanelExpanded(descriptor)
                                val togglePanel = { state.togglePanelExpanded(descriptor) }
                                val headerTag = "${descriptor.key}_header"
                                when (descriptor.key) {
                                    SETTINGS_BRAND_HEADER_KEY -> item(key = "settings_brand_header") {
                                        SettingsHeroBanner(
                                            host = host,
                                            palette = activePalette,
                                            layout = activeLayout,
                                            activeGraphicsLabel = graphicsLabel,
                                        )
                                    }

                                    SETTINGS_APPEARANCE_PANEL_KEY -> item(key = "settings_appearance_panel") {
                                        val crtEffectsEnabled by host.crtEffectsEnabled.collectAsStateWithLifecycle()
                                        val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
                                        var showAppearanceStudio by rememberSaveable { mutableStateOf(false) }
                                        AppearanceStudioLauncherCard(
                                            currentPaletteKey = currentPalette,
                                            crtEffectsEnabled = crtEffectsEnabled,
                                            crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
                                            crtPausedByReducedMotion = uiEffects.crtPausedByReducedMotion,
                                            onOpenStudio = { showAppearanceStudio = true },
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                        if (showAppearanceStudio) {
                                            AppearanceBottomSheet(host = host, onDismiss = { showAppearanceStudio = false })
                                        }
                                    }

                                    SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY -> item(key = SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY) {
                                        SettingsDisplayAccessibilityPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_LANGUAGE_PANEL_KEY -> item(key = "settings_language_panel") {
                                        SettingsLanguagePanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_DISPLAY_NAME_PANEL_KEY -> item(key = "settings_display_name_panel") {
                                        SettingsDisplayNamePanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY -> item(key = SETTINGS_AVATAR_NAMEPLATES_PANEL_KEY) {
                                        SettingsAvatarNameplatesPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_CHAT_BEHAVIOR_PANEL_KEY -> item(key = SETTINGS_CHAT_BEHAVIOR_PANEL_KEY) {
                                        SettingsChatBehaviorPanel(
                                            host = host,
                                            autoSendDictatedChat = autoSendDictatedChat,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.NOTIFICATIONS, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                            buttonShape = buttonShape,
                                        )
                                    }

                                    SETTINGS_KEYWORD_ALERTS_PANEL_KEY -> item(key = SETTINGS_KEYWORD_ALERTS_PANEL_KEY) {
                                        KeywordAlertsSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_NOTIFICATIONS_PANEL_KEY -> item(key = SETTINGS_NOTIFICATIONS_PANEL_KEY) {
                                        NotificationsSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            onOpenSoundNotifications = onOpenSoundNotifications,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_CONNECTION_PANEL_KEY -> item(key = SETTINGS_CONNECTION_PANEL_KEY) {
                                        ConnectionSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            onOpenCacheManager = {
                                                host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "cache")
                                            },
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY -> item(key = SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY) {
                                        CellularDataSaverSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_PROXY_HANDOFF_PANEL_KEY -> item(key = SETTINGS_PROXY_HANDOFF_PANEL_KEY) {
                                        ProxyAndHandoffSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_MATURITY_PANEL_KEY -> item(key = SETTINGS_MATURITY_PANEL_KEY) {
                                        AccountMaturitySettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_AUDIO_VOICE_PANEL_KEY -> item(key = SETTINGS_AUDIO_VOICE_PANEL_KEY) {
                                        AudioAndVoiceSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            onOpenSoundMixer = onOpenSoundMixer,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_VOICE_SHORTCUTS_PANEL_KEY -> item(key = SETTINGS_VOICE_SHORTCUTS_PANEL_KEY) {
                                        VoiceShortcutsSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_GRAPHICS_PANEL_KEY -> item(key = "settings_graphics_panel") {
                                        GraphicsSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            onOpenAvatarRenderSettings = onOpenAvatarRenderSettings,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_CONTROLS_PANEL_KEY -> item(key = "settings_controls_panel") {
                                        SettingsControlsPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, activeGroup, cs, lp),
                                            buttonShape = buttonShape,
                                            onOpenControls = onOpenControls,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY -> item(key = "settings_hud_overlay_layout_panel") {
                                        SettingsHudOverlayLayoutPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.CONTROLS, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                            onEdit2dHudLayout = onEdit2dHudLayout,
                                        )
                                    }

                                    SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY -> item(key = SETTINGS_NAVIGATION_LAYOUT_PANEL_KEY) {
                                        SettingsNavigationLayoutPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(
                                                SettingsSectionRole.APPEARANCE,
                                                activeGroup,
                                                cs,
                                                lp,
                                            ),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                            chromeMode = LocalRenderedNavChromeMode.current,
                                        )
                                    }

                                    SETTINGS_CHAT_TRANSLATION_PANEL_KEY -> item(key = "settings_chat_translation_panel") {
                                        ChatTranslationSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_CHAT_INTELLIGENCE_PANEL_KEY -> item(key = "settings_chat_intelligence_panel") {
                                        FeatureSettingsHostBridge.host.ChatIntelligenceSettingsPanel(
                                            host = host,
                                            presetGroup = activeGroup,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_LOVENSE_PANEL_KEY -> item(key = "settings_lovense_panel") {
                                        SettingsLovensePanel(
                                            host = host,
                                            state = state,
                                            lovenseConfig = lovenseConfig,
                                            lovenseStatus = lovenseStatus,
                                            lovenseSubtitle = lovenseSubtitle,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                            buttonShape = buttonShape,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_ADVANCED_PANEL_KEY -> item(key = "settings_advanced_panel") {
                                        SettingsAdvancedRlvaPanel(
                                            host = host,
                                            state = state,
                                            rlvaEnabled = rlvaEnabled,
                                            rlvaRestrictions = rlvaRestrictions,
                                            advancedSubtitle = advancedSubtitle,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                            buttonShape = buttonShape,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_LOCAL_REGION_PANEL_KEY -> item(key = "settings_local_region_panel") {
                                        LocalRegionSettingsPanel(
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY -> item(key = SETTINGS_BUILD_LSL_PREPROCESSOR_PANEL_KEY) {
                                        LslPreprocessorSettingsPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY -> item(key = SETTINGS_ACCOUNT_PRIVACY_PANEL_KEY) {
                                        AccountPrivacySettingsPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_SECURITY_PANEL_KEY -> item(key = "settings_security_panel") {
                                        SecurityBiometricSettingsPanel(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                            buttonShape = buttonShape,
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY -> item(key = SETTINGS_FIREBASE_ACCOUNT_PANEL_KEY) {
                                        FeatureSettingsHostBridge.host.FirebaseAccountSettingsPanel(
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_BACKUP_RESTORE_RESET_PANEL_KEY -> item(key = "settings_backup_restore_reset_panel") {
                                        BackupRestoreResetSection(
                                            host = host,
                                            accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.STORAGE, activeGroup, cs, lp),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                        )
                                    }

                                    SETTINGS_DIAGNOSTICS_PANEL_KEY -> item(key = "settings_diagnostics_panel") {
                                        SettingsDiagnosticsPanel(
                                            subtitle = diagnosticsSubtitle,
                                            accentColor =
                                            SettingsThemeStyle.sectionAccent(
                                                SettingsSectionRole.DIAGNOSTICS,
                                                activeGroup,
                                                cs,
                                                lp,
                                            ),
                                            collapsible = descriptor.collapsible,
                                            expanded = panelExpanded,
                                            onToggleExpanded = togglePanel,
                                            collapseToggleTestTag = headerTag,
                                            buttonShape = buttonShape,
                                            developerMode = developerMode,
                                            autoSaveDownloads = autoSaveDownloads,
                                            performanceMonitor = performanceMonitor,
                                            onOpenDeveloperSettings = onOpenDeveloperSettings,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
