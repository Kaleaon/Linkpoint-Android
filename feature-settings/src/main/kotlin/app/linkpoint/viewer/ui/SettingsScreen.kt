package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.DisplayNameFormat
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseError
import app.linkpoint.core.tools.LovenseLocalTlsPolicy
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.family
import app.linkpoint.viewer.theme.localizedName
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.MovableFoldableHeaderList
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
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
    val rlvaOwnerVerificationMode by host.rlvaOwnerVerificationMode.collectAsStateWithLifecycle()
    val rlvaTrustedOwners by host.rlvaTrustedOwners.collectAsStateWithLifecycle()
    val rlvaTrustPolicy by host.rlvaTrustPolicy.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val lovenseConfig by host.lovenseConfig.collectAsStateWithLifecycle()
    val lovenseStatus by host.lovenseStatus.collectAsStateWithLifecycle()
    val lslBridgeConfig by host.lslBridgeConfig.collectAsStateWithLifecycle()
    val lslBridgeStatus by host.lslBridgeStatus.collectAsStateWithLifecycle()
    val lovenseScope = rememberCoroutineScope()
    val ctx = LocalContext.current
    var lovenseHostText by rememberSaveable(lovenseConfig.host) { mutableStateOf(lovenseConfig.host) }
    var lovenseHttpPortText by rememberSaveable(lovenseConfig.httpPort) { mutableStateOf(lovenseConfig.httpPort.toString()) }
    var lovenseHttpsPortText by rememberSaveable(lovenseConfig.httpsPort) { mutableStateOf(lovenseConfig.httpsPort.toString()) }
    var lovenseFeedback by remember { mutableStateOf<String?>(null) }
    var lovenseBusy by remember { mutableStateOf(false) }
    var showLovenseControl by remember { mutableStateOf(false) }
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val worldHapticsEnabled by host.worldHapticsEnabled.collectAsStateWithLifecycle()
    val gamepadRumbleEnabled by host.gamepadRumbleEnabled.collectAsStateWithLifecycle()
    val worldHapticsIntensity by host.worldHapticsIntensity.collectAsStateWithLifecycle()
    val worldHapticsQuietMode by host.worldHapticsQuietMode.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val desktopFloatersEnabled by host.desktopFloatersEnabled.collectAsStateWithLifecycle()
    val colorVisionModeKey by host.colorVisionModeKey.collectAsStateWithLifecycle()
    val dyslexiaReadingModeEnabled by host.dyslexiaReadingModeEnabled.collectAsStateWithLifecycle()
    val colorVisionMode = app.linkpoint.viewer.theme.ColorVisionMode.fromStorageKey(colorVisionModeKey)
    val autoSendDictatedChat by host.autoSendDictatedChat.collectAsStateWithLifecycle()
    val autoCapture by host.bugReporter.autoCaptureEnabled.collectAsStateWithLifecycle()
    val autoSaveDownloads by host.bugReporter.autoSaveToDownloadsEnabled.collectAsStateWithLifecycle()
    val developerMode by host.developerModeEnabled.collectAsStateWithLifecycle()
    val performanceMonitor by host.performanceMonitorEnabled.collectAsStateWithLifecycle()
    val reportCount by host.bugReporter.reports.collectAsStateWithLifecycle()
    LaunchedEffect(host.bugReporter) {
        host.bugReporter.ensureReportsHydratedAsync()
    }
    val settingsView = LocalView.current
    var showRlvaAudit by remember { mutableStateOf(false) }
    var rlvaTrustedOwnerInput by rememberSaveable { mutableStateOf("") }
    var rlvaTrustedOwnerInvalid by remember { mutableStateOf(false) }

    val excludeAntiAliasingForDisplay = renderBackendStatus.activeBackend == RenderEngineBackend.OPENGL_ES
    val matchingGraphicsPreset = remember(graphicsSnapshot, excludeAntiAliasingForDisplay) {
        WorldRenderOptimization.matchingPreset(
            graphicsSnapshot,
            excludeAntiAliasing = excludeAntiAliasingForDisplay,
        )
    }
    val nearestGraphicsPreset = remember(graphicsSnapshot, excludeAntiAliasingForDisplay) {
        GraphicsPreset.byLevel(
            WorldRenderOptimization.nearestPresetLevel(
                graphicsSnapshot,
                excludeAntiAliasing = excludeAntiAliasingForDisplay,
            ),
        )
    }
    val graphicsBaseLabel = if (matchingGraphicsPreset != null) {
        stringResource(graphicsPresetLabelResId(matchingGraphicsPreset))
    } else {
        stringResource(FeatureSettingsR.string.settings_graphics_subtitle_custom, stringResource(graphicsPresetLabelResId(nearestGraphicsPreset)))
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
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedCategory = remember(selectedCategoryName) {
        selectedCategoryName?.let { name ->
            SettingsPanelCategory.entries.firstOrNull { it.name == name }
        }
    }
    var manualExpandedOverrides by rememberSaveable(
        stateSaver = listSaver(
            save = { map -> map.entries.map { (k, v) -> "$k=${if (v) "1" else "0"}" } },
            restore = { saved ->
                buildMap {
                    for (entry in saved) {
                        val idx = entry.lastIndexOf('=')
                        if (idx > 0) {
                            this[entry.substring(0, idx)] = entry.substring(idx + 1) == "1"
                        }
                    }
                }
            },
        ),
    ) {
        mutableStateOf(emptyMap<String, Boolean>())
    }
    fun isPanelExpanded(descriptor: SettingsPanelDescriptor): Boolean = isSettingsPanelExpanded(
        descriptor = descriptor,
        selectedCategory = selectedCategory,
        searchQuery = searchQuery,
        manualOverrides = manualExpandedOverrides,
    )
    fun togglePanelExpanded(descriptor: SettingsPanelDescriptor) {
        if (!descriptor.collapsible) return
        val currentlyExpanded = isPanelExpanded(descriptor)
        manualExpandedOverrides = manualExpandedOverrides + (descriptor.key to !currentlyExpanded)
    }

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

        else -> stringResource(FeatureSettingsR.string.settings_lovense_subtitle_enabled, lovenseConfig.host, lovenseConfig.intensityCap)
    }
    val advancedSubtitle = settingsAdvancedSubtitle(rlvaEnabled, rlvaRestrictions.size)
    val diagnosticsSubtitle = settingsDiagnosticsSubtitle(autoCapture, reportCount.size)
    val (panelSubtitles, panelCategories) = settingsPanelSearchText(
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
        searchQuery,
        panelTitles,
        panelSubtitles,
        panelCategories,
        panelKeywords,
        activeLocale,
    ) {
        filterSettingsPanels(
            descriptors = categoryDescriptors,
            query = searchQuery,
            titleProvider = { descriptor -> panelTitles[descriptor.key].orEmpty() },
            subtitleProvider = { descriptor -> panelSubtitles[descriptor.key].orEmpty() },
            keywordsProvider = { descriptor -> panelKeywords[descriptor.key].orEmpty() },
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
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inner settings header and LazyColumn own scroll insets
        contentModifier = Modifier.testTag("settings_screen_content"),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val effectiveFontScale = currentEffectiveFontScale()
            val foldSearchHeaderIntoList = shouldFoldSearchFilterHeaderIntoList(maxHeight, effectiveFontScale)
            val headerOffset = if (foldSearchHeaderIntoList) 1 else 0

            LaunchedEffect(pendingScrollTargetKey, foldSearchHeaderIntoList) {
                val targetKey = pendingScrollTargetKey ?: return@LaunchedEffect
                val needsRecompose = activeSubView != "prefs" || searchQuery.isNotBlank() || selectedCategoryName != null
                if (activeSubView != "prefs") {
                    host.subViews.select(ScreenSubViewRegistry.SCREEN_SETTINGS, "prefs")
                }
                searchQuery = ""
                selectedCategoryName = null
                manualExpandedOverrides = mapOf(targetKey to true)
                val expectedTotal = SETTINGS_PANEL_DESCRIPTORS.size + headerOffset
                if (needsRecompose) {
                    snapshotFlow {
                        val currentSubView = host.subViews.activeSubViews.value[ScreenSubViewRegistry.SCREEN_SETTINGS] ?: "prefs"
                        currentSubView == "prefs" &&
                            searchQuery.isEmpty() &&
                            selectedCategoryName == null &&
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
                    searchQuery = searchQuery,
                    onSearchQueryChange = { nextQuery ->
                        if (nextQuery != searchQuery) {
                            searchQuery = nextQuery
                            manualExpandedOverrides = emptyMap()
                            settingsScrollScope.launch { settingsListState.scrollToItem(0) }
                        }
                    },
                    onClearSearch = {
                        searchQuery = ""
                        manualExpandedOverrides = emptyMap()
                        val expectedCount = categoryDescriptors.size + headerOffset
                        settingsScrollScope.launch {
                            snapshotFlow { settingsListState.layoutInfo.totalItemsCount }.first { it >= expectedCount }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    selectedCategory = selectedCategory,
                    onSelectCategory = { nextCategory ->
                        selectedCategoryName = nextCategory?.name
                        manualExpandedOverrides = emptyMap()
                        settingsScrollScope.launch {
                            withFrameNanos { }
                            settingsListState.scrollToItem(0)
                        }
                    },
                    foldedInList = folded,
                )
            }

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
                                searchQuery = searchQuery,
                                onReset = {
                                    searchQuery = ""
                                    selectedCategoryName = null
                                    manualExpandedOverrides = emptyMap()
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
                            val panelExpanded = isPanelExpanded(descriptor)
                            val togglePanel = { togglePanelExpanded(descriptor) }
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
                                    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
                                    var showAppearanceStudio by rememberSaveable { mutableStateOf(false) }
                                    AppearanceStudioLauncherCard(
                                        currentPaletteKey = currentPalette,
                                        crtEffectsEnabled = uiEffects.crtEffectsEnabled,
                                        crtPausedByPowerPolicy = uiEffects.crtPausedByPowerPolicy,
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
                                    ThemedToolPanel(
                                        title = stringResource(FeatureSettingsR.string.settings_display_accessibility_panel_title),
                                        subtitle = settingsDisplayAccessibilitySubtitle(
                                            compactDensityEnabled = compactDensityEnabled,
                                            largeTypeEnabled = largeTypeEnabled,
                                            desktopFloatersEnabled = desktopFloatersEnabled,
                                            reduceMotionEnabled = reduceMotionEnabled,
                                            colorVisionMode = colorVisionMode,
                                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                                        ),
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag(SETTINGS_DISPLAY_ACCESSIBILITY_PANEL_KEY),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_compact_density_title),
                                            summary =
                                            stringResource(
                                                if (compactDensityEnabled) {
                                                    FeatureSettingsR.string.settings_compact_density_summary_on
                                                } else {
                                                    FeatureSettingsR.string.settings_compact_density_summary_off
                                                },
                                            ),
                                            checked = compactDensityEnabled,
                                            onCheckedChange = { enabled -> host.setCompactDensityEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_compact_density_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_large_type_title),
                                            summary =
                                            stringResource(
                                                if (largeTypeEnabled) {
                                                    FeatureSettingsR.string.settings_large_type_summary_on
                                                } else {
                                                    FeatureSettingsR.string.settings_large_type_summary_off
                                                },
                                            ),
                                            checked = largeTypeEnabled,
                                            onCheckedChange = { enabled -> host.setLargeTypeEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_large_type_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_desktop_floaters_title),
                                            summary =
                                            stringResource(
                                                if (desktopFloatersEnabled) {
                                                    FeatureSettingsR.string.settings_desktop_floaters_summary_on
                                                } else {
                                                    FeatureSettingsR.string.settings_desktop_floaters_summary_off
                                                },
                                            ),
                                            checked = desktopFloatersEnabled,
                                            onCheckedChange = { enabled -> host.setDesktopFloatersEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_desktop_floaters_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = viewerStringResource("settings_reduce_motion", "Reduce motion"),
                                            summary =
                                            stringResource(
                                                if (reduceMotionEnabled) {
                                                    FeatureSettingsR.string.settings_reduce_motion_enabled_summary
                                                } else {
                                                    FeatureSettingsR.string.settings_reduce_motion_disabled_summary
                                                },
                                            ),
                                            checked = reduceMotionEnabled,
                                            onCheckedChange = { enabled -> host.setReduceMotionEnabled(enabled) },
                                            modifier = Modifier.testTag("settings_reduce_motion_toggle"),
                                        )
                                        DisplayAccessibilityColorVisionSection(
                                            colorVisionMode = colorVisionMode,
                                            onSelectMode = { mode -> host.setColorVisionModeKey(mode.storageKey) },
                                        )
                                        DisplayAccessibilityDyslexiaSection(
                                            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
                                            onToggle = { enabled -> host.setDyslexiaReadingModeEnabled(enabled) },
                                        )
                                        FeatureSettingsHostBridge.host.VisualComfortSettingsSection(host = host)
                                    }
                                }

                                SETTINGS_LANGUAGE_PANEL_KEY -> item(key = "settings_language_panel") {
                                    val appLanguageTag by host.appLanguageTag.collectAsStateWithLifecycle()
                                    val shareLanguageWithObjects by host.shareLanguageWithObjects.collectAsStateWithLifecycle()
                                    var showLanguagePicker by rememberSaveable { mutableStateOf(false) }
                                    val context = LocalContext.current
                                    val configuration = LocalConfiguration.current
                                    val systemLocale = remember(context, configuration) {
                                        AppLocaleController.resolveSystemLocale(context)
                                    }
                                    val activeLanguageSummary = if (appLanguageTag.isBlank()) {
                                        stringResource(FeatureSettingsR.string.settings_language_system_default_summary, AppLanguages.systemDefaultNativeName(systemLocale))
                                    } else {
                                        AppLanguages.resolveActive(appLanguageTag, systemLocale).nativeName
                                    }
                                    ThemedToolPanel(
                                        title = stringResource(FeatureSettingsR.string.settings_language_title),
                                        subtitle = activeLanguageSummary,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_language_panel"),
                                    ) {
                                        ThemedButton(
                                            onClick = { showLanguagePicker = true },
                                            variant = ThemedButtonVariant.TONAL,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("settings_language_picker_button"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.System.Language,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                            Text(stringResource(FeatureSettingsR.string.settings_language_change_action))
                                        }
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_language_share_with_objects_title),
                                            summary = stringResource(FeatureSettingsR.string.settings_language_share_with_objects_summary),
                                            checked = shareLanguageWithObjects,
                                            onCheckedChange = { host.setShareLanguageWithObjects(it) },
                                            modifier = Modifier.testTag("settings_language_share_with_objects_toggle"),
                                        )
                                    }
                                    if (showLanguagePicker) {
                                        LanguagePickerSheet(host = host, onDismiss = { showLanguagePicker = false })
                                    }
                                }

                                SETTINGS_DISPLAY_NAME_PANEL_KEY -> item(key = "settings_display_name_panel") {
                                    val displayNameFormat by host.session.displayNameFormat.collectAsStateWithLifecycle()
                                    val currentFormatLabel =
                                        stringResource(
                                            when (displayNameFormat) {
                                                DisplayNameFormat.DISPLAY_NAME_ONLY -> {
                                                    FeatureSettingsR.string.social_display_name_format_display_only
                                                }

                                                DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME -> {
                                                    FeatureSettingsR.string.social_display_name_format_display_and_username
                                                }

                                                DisplayNameFormat.LEGACY_ONLY -> {
                                                    FeatureSettingsR.string.social_display_name_format_legacy_only
                                                }
                                            },
                                        )
                                    ThemedToolPanel(
                                        title = stringResource(FeatureSettingsR.string.social_display_name_format_title),
                                        subtitle = currentFormatLabel,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.APPEARANCE, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_display_name_panel"),
                                    ) {
                                        val options =
                                            listOf(
                                                DisplayNameFormat.DISPLAY_NAME_WITH_USERNAME to
                                                    FeatureSettingsR.string.social_display_name_format_display_and_username,
                                                DisplayNameFormat.DISPLAY_NAME_ONLY to FeatureSettingsR.string.social_display_name_format_display_only,
                                                DisplayNameFormat.LEGACY_ONLY to FeatureSettingsR.string.social_display_name_format_legacy_only,
                                            )
                                        for ((fmt, labelRes) in options) {
                                            ThemedRadioRow(
                                                title = stringResource(labelRes),
                                                selected = displayNameFormat == fmt,
                                                onClick = { host.setDisplayNameFormat(fmt) },
                                                modifier = Modifier.testTag("settings_display_name_format_${fmt.name.lowercase()}"),
                                            )
                                        }
                                    }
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
                                    val inputCfg by host.worldInput.config.collectAsStateWithLifecycle()
                                    val connectedPads by host.worldInput.connectedGamepads.collectAsStateWithLifecycle()
                                    val presetName = stringResource(remember(inputCfg) { inputCfg.matchingGamepadPreset()?.labelRes } ?: FeatureSettingsR.string.settings_graphics_game_mode_custom)
                                    val jumpPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.JUMP_FLY_UP] ?: 0)
                                    val flyPad = KeyChord.gamepadButtonLabel(inputCfg.gamepadBindings[WorldAction.TOGGLE_FLY] ?: 0)

                                    ThemedToolPanel(
                                        title = stringResource(FeatureSettingsR.string.settings_controls_panel_title),
                                        subtitle =
                                        if (connectedPads.isNotEmpty()) {
                                            stringResource(FeatureSettingsR.string.settings_controls_subtitle_gamepad, connectedPads.first(), presetName)
                                        } else if (hapticsEnabled) {
                                            stringResource(FeatureSettingsR.string.settings_controls_subtitle_haptics_active, presetName)
                                        } else {
                                            stringResource(FeatureSettingsR.string.settings_controls_subtitle_haptics_off, presetName)
                                        },
                                        accentColor =
                                        SettingsThemeStyle.sectionAccent(
                                            SettingsSectionRole.CONTROLS,
                                            activeGroup,
                                            cs,
                                            lp,
                                        ),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_controls_panel"),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_tactile_haptic_feedback),
                                            summary = stringResource(
                                                if (hapticsEnabled) {
                                                    FeatureSettingsR.string.settings_tactile_haptics_enabled_summary
                                                } else {
                                                    FeatureSettingsR.string.settings_tactile_haptics_disabled_summary
                                                },
                                            ),
                                            checked = hapticsEnabled,
                                            onCheckedChange = { enabled ->
                                                host.haptics.setHapticFeedbackEnabled(enabled)
                                                if (enabled) {
                                                    // Immediate confirmation pulse when re-enabling haptics
                                                    LinkpointHaptics.performToggle(settingsView, checked = true, enabled = true)
                                                }
                                            },
                                            modifier = Modifier.testTag("settings_haptics_toggle"),
                                        )
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_world_haptics_title),
                                            summary =
                                            stringResource(
                                                if (worldHapticsEnabled) {
                                                    FeatureSettingsR.string.settings_world_haptics_summary_on
                                                } else {
                                                    FeatureSettingsR.string.settings_world_haptics_summary_off
                                                },
                                            ),
                                            checked = worldHapticsEnabled,
                                            onCheckedChange = { enabled -> host.haptics.setWorldHapticsEnabled(enabled) },
                                            enabled = hapticsEnabled,
                                            modifier = Modifier.testTag("settings_world_haptics_toggle"),
                                        )
                                        WorldAndBeatHapticsSettingsControls(
                                            haptics = host.haptics,
                                            hapticsEnabled = hapticsEnabled,
                                            worldHapticsEnabled = worldHapticsEnabled,
                                            gamepadRumbleEnabled = gamepadRumbleEnabled,
                                            worldHapticsIntensity = worldHapticsIntensity,
                                            worldHapticsQuietMode = worldHapticsQuietMode,
                                        )
                                        ThemedCard(
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            val contentCs = MaterialTheme.colorScheme
                                            Text(
                                                text = stringResource(FeatureSettingsR.string.shell_more_controller_l_stick_move_r, jumpPad, flyPad),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = contentCs.onSurfaceVariant,
                                            )
                                        }
                                        ThemedButton(
                                            onClick = onOpenControls,
                                            shape = buttonShape,
                                            modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("settings_open_controls"),
                                            variant = ThemedButtonVariant.TONAL,
                                        ) {
                                            Icon(LinkpointIcons.System.Gamepad, contentDescription = null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                            Text(stringResource(FeatureSettingsR.string.shell_more_visual_game_controller_key_mapping))
                                        }
                                    }
                                }

                                SETTINGS_HUD_OVERLAY_LAYOUT_PANEL_KEY -> item(key = "settings_hud_overlay_layout_panel") {
                                    SettingsHudOverlayLayoutPanel(
                                        host = host,
                                        accentColor = SettingsThemeStyle.sectionAccent(
                                            SettingsSectionRole.CONTROLS,
                                            activeGroup,
                                            cs,
                                            lp,
                                        ),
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
                                    ThemedToolPanel(
                                        title = stringResource(FeatureSettingsR.string.settings_lovense_panel_title),
                                        subtitle = lovenseSubtitle,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_lovense_panel"),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_lovense_enable_title),
                                            summary =
                                            if (lovenseConfig.enabled) {
                                                stringResource(FeatureSettingsR.string.settings_lovense_enable_summary_on)
                                            } else {
                                                stringResource(FeatureSettingsR.string.settings_lovense_enable_summary_off)
                                            },
                                            checked = lovenseConfig.enabled,
                                            onCheckedChange = { host.setLovenseEnabled(it) },
                                            modifier = Modifier.testTag("settings_lovense_toggle"),
                                        )
                                        if (lovenseConfig.enabled) {
                                            ThemedTextField(
                                                value = lovenseHostText,
                                                onValueChange = { lovenseHostText = it },
                                                label = { Text(stringResource(FeatureSettingsR.string.settings_lovense_host_label)) },
                                                singleLine = true,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .testTag("settings_lovense_host_field"),
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                            ) {
                                                ThemedTextField(
                                                    value = lovenseHttpPortText,
                                                    onValueChange = { lovenseHttpPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                                    label = { Text(stringResource(FeatureSettingsR.string.settings_lovense_http_port_label)) },
                                                    singleLine = true,
                                                    modifier =
                                                    Modifier
                                                        .weight(1f)
                                                        .testTag("settings_lovense_http_port_field"),
                                                )
                                                ThemedTextField(
                                                    value = lovenseHttpsPortText,
                                                    onValueChange = { lovenseHttpsPortText = it.filter { ch -> ch.isDigit() }.take(5) },
                                                    label = { Text(stringResource(FeatureSettingsR.string.settings_lovense_https_port_label)) },
                                                    singleLine = true,
                                                    modifier =
                                                    Modifier
                                                        .weight(1f)
                                                        .testTag("settings_lovense_https_port_field"),
                                                )
                                            }
                                            ThemedSwitchRow(
                                                title = stringResource(FeatureSettingsR.string.settings_lovense_https_title),
                                                summary = stringResource(FeatureSettingsR.string.settings_lovense_https_summary),
                                                checked = lovenseConfig.useHttps,
                                                onCheckedChange = { useHttps ->
                                                    host.updateLovenseEndpoint(
                                                        host = lovenseHostText,
                                                        httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                                        httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                                        useHttps = useHttps,
                                                    )
                                                },
                                                modifier = Modifier.testTag("settings_lovense_https_toggle"),
                                            )
                                            ThemedButton(
                                                onClick = {
                                                    val candidateHost = lovenseHostText.trim().ifBlank { LovenseConfig.DEFAULT_HOST }
                                                    if (!LovenseLocalTlsPolicy.isAllowedLocalEndpointHost(candidateHost)) {
                                                        lovenseFeedback =
                                                            ctx.getString(FeatureSettingsR.string.settings_lovense_endpoint_host_invalid)
                                                    } else {
                                                        host.updateLovenseEndpoint(
                                                            host = candidateHost,
                                                            httpPort = lovenseHttpPortText.toIntOrNull() ?: lovenseConfig.httpPort,
                                                            httpsPort = lovenseHttpsPortText.toIntOrNull() ?: lovenseConfig.httpsPort,
                                                            useHttps = lovenseConfig.useHttps,
                                                        )
                                                        lovenseFeedback =
                                                            ctx.getString(
                                                                FeatureSettingsR.string.settings_lovense_endpoint_saved,
                                                                LovenseLocalTlsPolicy.buildCommandUrl(
                                                                    host.lovenseConfig.value,
                                                                ),
                                                            )
                                                    }
                                                },
                                                shape = buttonShape,
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_lovense_save_endpoint_button"),
                                            ) {
                                                Text(stringResource(FeatureSettingsR.string.settings_lovense_save_endpoint))
                                            }
                                            ThemedLabeledSlider(
                                                label = stringResource(FeatureSettingsR.string.settings_lovense_intensity_cap_label),
                                                value = lovenseConfig.intensityCap.toFloat(),
                                                onValueChange = { host.setLovenseIntensityCap(it.roundToInt()) },
                                                sliderModifier = Modifier.testTag("settings_lovense_intensity_slider"),
                                                valueRange =
                                                LovenseConfig.MIN_INTENSITY_CAP.toFloat()..LovenseConfig.MAX_INTENSITY_CAP.toFloat(),
                                                steps = LovenseConfig.MAX_INTENSITY_CAP - LovenseConfig.MIN_INTENSITY_CAP - 1,
                                                unit = SliderValueUnit.INTEGER,
                                                valueFormatter = { v -> "${v.roundToInt()} / 20 (${v.roundToInt() * 5}%)" },
                                                summary = stringResource(FeatureSettingsR.string.settings_lovense_intensity_cap_summary),
                                            )
                                            AdaptiveActionButtonGroup(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                            ) { itemModifier ->
                                                ThemedButton(
                                                    enabled = !lovenseBusy,
                                                    onClick = {
                                                        lovenseBusy = true
                                                        lovenseFeedback = ctx.getString(FeatureSettingsR.string.settings_lovense_discovering)
                                                        lovenseScope.launch {
                                                            try {
                                                                val res = host.discoverLovenseToys()
                                                                lovenseFeedback = if (res.ok) {
                                                                    if (res.toys.isEmpty()) {
                                                                        ctx.getString(FeatureSettingsR.string.settings_lovense_connected_no_toys)
                                                                    } else {
                                                                        ctx.resources.getQuantityString(
                                                                            ViewerResourceBridge.pluralResByName("settings_lovense_found_toys", "Found %1\$d toy: %2\$s", "Found %1\$d toys: %2\$s"),
                                                                            res.toys.size,
                                                                            res.toys.size,
                                                                            res.toys.joinToString { it.displayName },
                                                                        )
                                                                    }
                                                                } else {
                                                                    val reason = (res.error ?: LovenseError.CompanionUnreachable())
                                                                        .formatLocalized(ctx)
                                                                    ctx.getString(FeatureSettingsR.string.settings_lovense_discovery_failed, reason)
                                                                }
                                                            } catch (e: CancellationException) {
                                                                throw e
                                                            } catch (e: Exception) {
                                                                lovenseFeedback = formatLovenseError(ctx, FeatureSettingsR.string.settings_lovense_discovery_error, e)
                                                            } finally {
                                                                lovenseBusy = false
                                                            }
                                                        }
                                                    },
                                                    shape = buttonShape,
                                                    variant = ThemedButtonVariant.TONAL,
                                                    modifier =
                                                    itemModifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_lovense_discover_button"),
                                                ) {
                                                    Text(stringResource(FeatureSettingsR.string.settings_lovense_discover_toys))
                                                }
                                                ThemedButton(
                                                    enabled = !lovenseBusy,
                                                    onClick = {
                                                        lovenseBusy = true
                                                        lovenseFeedback = ctx.getString(FeatureSettingsR.string.settings_lovense_sending_pulse)
                                                        lovenseScope.launch {
                                                            try {
                                                                val res = host.sendLovenseTestPulse()
                                                                lovenseFeedback = formatLovensePulseFeedback(ctx, res.ok, res.error)
                                                            } catch (e: CancellationException) {
                                                                throw e
                                                            } catch (e: Exception) {
                                                                lovenseFeedback = formatLovenseError(ctx, FeatureSettingsR.string.settings_lovense_pulse_error, e)
                                                            } finally {
                                                                lovenseBusy = false
                                                            }
                                                        }
                                                    },
                                                    shape = buttonShape,
                                                    variant = ThemedButtonVariant.OUTLINED,
                                                    modifier =
                                                    itemModifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_lovense_test_pulse_button"),
                                                ) {
                                                    Text(stringResource(FeatureSettingsR.string.settings_lovense_test_pulse))
                                                }
                                            }
                                            val statusLine = lovenseFeedback ?: lovenseStatus.lastErrorReason?.let { err ->
                                                viewerStringResource("settings_lovense_error_status", "Error: %1\$s", err.formatLocalized())
                                            }
                                            if (!statusLine.isNullOrBlank()) {
                                                Text(
                                                    text = statusLine,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (lovenseStatus.lastErrorReason != null) cs.error else cs.onSurfaceVariant,
                                                    modifier = Modifier.linkpointPoliteStatus(),
                                                )
                                            }
                                            if (lovenseStatus.toys.isNotEmpty()) {
                                                ThemedSectionTitle(
                                                    stringResource(FeatureSettingsR.string.settings_lovense_discovered_toys_header, lovenseStatus.toys.size),
                                                )
                                                for (toy in lovenseStatus.toys) {
                                                    val bat = if (toy.battery >= 0) "${toy.battery}%" else "—"
                                                    val stateLabel =
                                                        if (toy.connected) {
                                                            viewerStringResource("settings_lovense_status_online", "Online")
                                                        } else {
                                                            viewerStringResource("settings_lovense_status_offline", "Offline")
                                                        }
                                                    Text(
                                                        text =
                                                        stringResource(FeatureSettingsR.string.settings_lovense_toy_item, toy.displayName, stateLabel, bat),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurface,
                                                    )
                                                }
                                            }
                                            if (lovenseConfig.trustedOwners.isNotEmpty()) {
                                                ThemedSectionTitle(
                                                    stringResource(FeatureSettingsR.string.settings_lovense_trusted_owners_header, lovenseConfig.trustedOwners.size),
                                                )
                                                for (ownerId in lovenseConfig.trustedOwners) {
                                                    val label = host.session.knownName(ownerId) ?: ownerId.toString().take(13)
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically,
                                                    ) {
                                                        Text(
                                                            text = label,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            modifier = Modifier.weight(1f),
                                                        )
                                                        ThemedButton(
                                                            onClick = { host.revokeLovenseOwner(ownerId) },
                                                            variant = ThemedButtonVariant.TEXT,
                                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                                        ) {
                                                            Text(viewerStringResource("settings_lovense_revoke", "Revoke"))
                                                        }
                                                    }
                                                }
                                            }
                                            ThemedButton(
                                                onClick = { showLovenseControl = !showLovenseControl },
                                                shape = buttonShape,
                                                variant = ThemedButtonVariant.OUTLINED,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_lovense_control_button"),
                                            ) {
                                                Text(
                                                    if (showLovenseControl) {
                                                        stringResource(FeatureSettingsR.string.settings_lovense_hide_control_sheet)
                                                    } else {
                                                        stringResource(FeatureSettingsR.string.settings_lovense_open_control_sheet)
                                                    },
                                                )
                                            }
                                            if (showLovenseControl) {
                                                FeatureSettingsHostBridge.host.LovenseControlSheet(host = host, onClose = { showLovenseControl = false })
                                            }
                                        }
                                    }
                                }

                                SETTINGS_ADVANCED_PANEL_KEY -> item(key = "settings_advanced_panel") {
                                    ThemedToolPanel(
                                        title = stringResource(FeatureSettingsR.string.settings_advanced_rlva_panel_title),
                                        subtitle = advancedSubtitle,
                                        accentColor = SettingsThemeStyle.sectionAccent(SettingsSectionRole.ADVANCED, activeGroup, cs, lp),
                                        collapsible = descriptor.collapsible,
                                        expanded = panelExpanded,
                                        onToggleExpanded = togglePanel,
                                        collapseToggleTestTag = headerTag,
                                        modifier = Modifier.testTag("settings_advanced_panel"),
                                    ) {
                                        ThemedSwitchRow(
                                            title = stringResource(FeatureSettingsR.string.settings_enable_rlva_title),
                                            summary = if (rlvaEnabled) {
                                                viewerPluralStringResource("settings_rlva_enabled_summary", "Active (%1\$d restriction) — objects you wear can issue @commands", "Active (%1\$d restrictions) — objects you wear can issue @commands", rlvaRestrictions.size, rlvaRestrictions.size)
                                            } else {
                                                stringResource(FeatureSettingsR.string.settings_rlva_disabled_summary)
                                            },
                                            checked = rlvaEnabled,
                                            onCheckedChange = { host.setRlvaEnabled(it) },
                                            modifier = Modifier.testTag("settings_rlva_toggle"),
                                        )
                                        if (rlvaEnabled) {
                                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                            ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_rlva_owner_verification_title))
                                            FlowRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                                            ) {
                                                ThemedChip(
                                                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.OWNER_ONLY,
                                                    onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY) },
                                                    label = { Text(viewerStringResource("settings_rlva_mode_owner_only", "Owner Only")) },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_mode_owner_only"),
                                                )
                                                ThemedChip(
                                                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                                                    onClick = {
                                                        host.setRlvaOwnerVerificationMode(
                                                            RlvaOwnerVerificationMode.TRUSTED_OWNERS,
                                                        )
                                                    },
                                                    label = { Text(viewerStringResource("settings_rlva_mode_trusted_owners", "Trusted Owners")) },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_mode_trusted_owners"),
                                                )
                                                ThemedChip(
                                                    selected = rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL,
                                                    onClick = { host.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.ALLOW_ALL) },
                                                    label = { Text(viewerStringResource("settings_rlva_mode_allow_all", "Allow All")) },
                                                    modifier =
                                                    Modifier
                                                        .defaultMinSize(minHeight = 48.dp)
                                                        .testTag("settings_rlva_mode_allow_all"),
                                                )
                                            }
                                            Text(
                                                text = when (rlvaOwnerVerificationMode) {
                                                    RlvaOwnerVerificationMode.OWNER_ONLY ->
                                                        stringResource(FeatureSettingsR.string.settings_rlva_mode_owner_only_desc)

                                                    RlvaOwnerVerificationMode.TRUSTED_OWNERS ->
                                                        stringResource(FeatureSettingsR.string.settings_rlva_mode_trusted_owners_desc)

                                                    RlvaOwnerVerificationMode.ALLOW_ALL ->
                                                        stringResource(FeatureSettingsR.string.settings_rlva_mode_allow_all_desc)
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color =
                                                if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.ALLOW_ALL) {
                                                    cs.error
                                                } else {
                                                    cs.onSurfaceVariant
                                                },
                                            )
                                            if (rlvaOwnerVerificationMode == RlvaOwnerVerificationMode.TRUSTED_OWNERS) {
                                                Text(
                                                    text =
                                                    stringResource(FeatureSettingsR.string.settings_rlva_trusted_owners_header, rlvaTrustedOwners.size),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = cs.onSurface,
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    ThemedTextField(
                                                        value = rlvaTrustedOwnerInput,
                                                        onValueChange = {
                                                            rlvaTrustedOwnerInput = it
                                                            rlvaTrustedOwnerInvalid = false
                                                        },
                                                        label = { Text(stringResource(FeatureSettingsR.string.settings_rlva_trusted_owner_uuid_label)) },
                                                        singleLine = true,
                                                        isError = rlvaTrustedOwnerInvalid,
                                                        errorMessage =
                                                        if (rlvaTrustedOwnerInvalid) {
                                                            stringResource(FeatureSettingsR.string.settings_rlva_trusted_owner_invalid)
                                                        } else {
                                                            null
                                                        },
                                                        modifier =
                                                        Modifier
                                                            .weight(1f)
                                                            .testTag("settings_rlva_trusted_owner_input"),
                                                    )
                                                    ThemedButton(
                                                        onClick = {
                                                            val parsed =
                                                                runCatching {
                                                                    UUID.fromString(
                                                                        rlvaTrustedOwnerInput.trim(),
                                                                    )
                                                                }.getOrNull()
                                                            if (parsed != null && host.addRlvaTrustedOwner(parsed)) {
                                                                rlvaTrustedOwnerInput = ""
                                                                rlvaTrustedOwnerInvalid = false
                                                            } else {
                                                                rlvaTrustedOwnerInvalid = true
                                                            }
                                                        },
                                                        shape = buttonShape,
                                                        modifier =
                                                        Modifier
                                                            .defaultMinSize(minHeight = 48.dp)
                                                            .testTag("settings_rlva_trusted_owner_add"),
                                                    ) {
                                                        Text(viewerStringResource("settings_rlva_trusted_owner_add", "Add"))
                                                    }
                                                }
                                                if (rlvaTrustedOwners.isEmpty()) {
                                                    Text(
                                                        text = stringResource(FeatureSettingsR.string.settings_rlva_trusted_owner_empty),
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = cs.onSurfaceVariant,
                                                    )
                                                } else {
                                                    val sortedOwners =
                                                        remember(rlvaTrustedOwners) {
                                                            rlvaTrustedOwners.sortedBy { it.toString() }
                                                        }
                                                    Column(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                                    ) {
                                                        for (ownerId in sortedOwners) {
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                            ) {
                                                                Text(
                                                                    text = ownerId.toString(),
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    color = cs.onSurface,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.weight(1f),
                                                                )
                                                                ThemedIconButton(
                                                                    onClick = { host.removeRlvaTrustedOwner(ownerId) },
                                                                    modifier =
                                                                    Modifier
                                                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                                        .testTag("settings_rlva_trusted_owner_remove_$ownerId"),
                                                                ) {
                                                                    Icon(
                                                                        imageVector = LinkpointIcons.Action.Trash,
                                                                        contentDescription =
                                                                        stringResource(FeatureSettingsR.string.settings_rlva_remove_trusted_owner_cd, ownerId.toString()),
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                            Text(
                                                text = viewerStringResource(
                                                    "settings_rlva_trust_policy_summary",
                                                    "Trust policy: %1\$s",
                                                    rlvaPresetDisplayName(rlvaTrustPolicy.preset),
                                                ),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                                modifier = Modifier.testTag("settings_rlva_trust_policy_summary"),
                                            )
                                            ThemedButton(
                                                onClick = { showRlvaAudit = !showRlvaAudit },
                                                shape = buttonShape,
                                                modifier =
                                                Modifier
                                                    .fillMaxWidth()
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .testTag("settings_rlva_audit_button"),
                                                variant = ThemedButtonVariant.OUTLINED,
                                            ) {
                                                Text(
                                                    if (showRlvaAudit) {
                                                        stringResource(FeatureSettingsR.string.settings_rlva_hide_safety_hub)
                                                    } else {
                                                        viewerPluralStringResource(
                                                            "settings_rlva_open_safety_hub",
                                                            "Open RLVa Safety Hub (%1\$d active)",
                                                            "Open RLVa Safety Hub (%1\$d active)",
                                                            rlvaRestrictions.size,
                                                            rlvaRestrictions.size,
                                                        )
                                                    },
                                                )
                                            }
                                        }
                                        if (showRlvaAudit) {
                                            FeatureSettingsHostBridge.host.RlvaAuditSheet(host = host, onClose = { showRlvaAudit = false })
                                        }
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        ThemedSectionTitle(stringResource(FeatureSettingsR.string.lsl_bridge_section_title))
                                        FeatureSettingsHostBridge.host.LslBridgeControlsContent(
                                            config = lslBridgeConfig,
                                            status = lslBridgeStatus,
                                            rlvaCanFly = !rlvaEnabled || (rlvaRestrictions.isEmpty() || host.session.rlva.canFly()),
                                            showEnableToggle = true,
                                            onSetEnabled = host::setLslBridgeEnabled,
                                            onSetFlightAssist = host::setLslBridgeFlightAssist,
                                            onSetMoveLock = host::setLslBridgeMoveLock,
                                            onSetMoveLockAutoRelease = host::setLslBridgeMoveLockAutoRelease,
                                            onReconnect = {
                                                val _ = host.reconnectLslBridge()
                                            },
                                            modifier = Modifier.testTag("settings_lsl_bridge_section"),
                                        )
                                    }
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

private fun formatLovenseError(
    ctx: android.content.Context,
    @androidx.annotation.StringRes errorRes: Int,
    err: Exception,
): String = ctx.getString(errorRes, err.message ?: ctx.getString(FeatureSettingsR.string.settings_lovense_unreachable))

private fun formatLovensePulseFeedback(
    ctx: android.content.Context,
    ok: Boolean,
    error: LovenseError?,
): String = if (ok) {
    ctx.getString(FeatureSettingsR.string.settings_lovense_test_pulse_sent)
} else {
    val reason = (error ?: LovenseError.TestPulseFailed()).formatLocalized(ctx)
    ctx.getString(FeatureSettingsR.string.settings_lovense_test_pulse_failed, reason)
}
