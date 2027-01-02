package app.linkpoint.viewer

import android.os.Build
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.viewer.data.*
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.layout.LayoutPackStateController
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpLayoutPackSwitcher
import app.linkpoint.viewer.layout.LpLayoutState
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.CustomTheme
import app.linkpoint.viewer.theme.CustomThemeJsonCodec
import app.linkpoint.viewer.theme.DeviceHardwareTier
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.theme.UiEffectsState
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.wear.WearPresencePublisher
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.viewer.world.MultiHudPersistenceController
import app.linkpoint.viewer.world.MultiHudState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

interface ViewerHostHudQuickPrefsDomain {
    val hudOverlayLayoutSettings: MutableStateFlow<app.linkpoint.viewer.data.HudOverlayLayoutSettings>
    val navigationLayoutSettings: MutableStateFlow<app.linkpoint.viewer.data.NavigationLayoutSettings>
    val quickPrefsLayoutSettings: MutableStateFlow<app.linkpoint.viewer.data.QuickPrefsLayoutSettings>
    val hudToolbarLayoutSettings: MutableStateFlow<app.linkpoint.viewer.data.HudToolbarLayoutSettings>
    val hudClusterVisibility: StateFlow<HudClusterVisibilitySettings>
    val multiHudState: MultiHudState
    val hudTapMacros: StateFlow<List<HudTapMacro>>
    val hudMacroStripVisible: StateFlow<Boolean>
    val customTheme: MutableStateFlow<CustomTheme?>
    val layout: MutableStateFlow<String>
    val appLanguageTag: MutableStateFlow<String>
    val layoutPackSwitcher: LpLayoutPackSwitcher
    val layoutPackController: LayoutPackStateController
    val layoutState: StateFlow<LpLayoutState>
    val shadedLayoutPanels: StateFlow<Set<String>>
    fun setExternalDisplayShowWornHuds(show: Boolean)
    val quickTouchEnabled: MutableStateFlow<Boolean>
    val radialPieMenuEnabled: MutableStateFlow<Boolean>
    val uiEffectsState: StateFlow<UiEffectsState>
    val desktopFloatersEnabled: MutableStateFlow<Boolean>
    val debugTab: MutableStateFlow<String?>
    val peopleHubTab: MutableStateFlow<app.linkpoint.viewer.ui.PeopleHubTab?>
    val canUndoQuickRoutine: StateFlow<Boolean>
    val activeAppTab: MutableStateFlow<String>
    val activePeopleHubTab: MutableStateFlow<String?>
    val pendingTabNavigation: MutableStateFlow<Pair<Long, String>?>
    val pendingMoreNavigation: MutableStateFlow<Pair<Long, String?>?>
    val pendingHud2dEditLayoutRequest: MutableStateFlow<Long?>
    val zenModeActive: MutableStateFlow<Boolean>
    val pendingZenModeRequest: MutableStateFlow<Pair<Long, Boolean>?>
    val pendingStartupOverlayNavigation: MutableStateFlow<Pair<Long, String>?>
    fun setCustomThemePreview(theme: CustomTheme?)
    fun discardCustomThemePreview()
    fun saveCustomTheme(theme: CustomTheme)
    fun resetCustomTheme()
    fun setLayout(key: String)
    fun setLayoutPanelVisible(panelId: String, visible: Boolean)
    fun updateLayoutViewport(
        widthDp: Int,
        heightDp: Int,
        headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    )
    fun floatLayoutPanel(
        panelId: String,
        rect: LpRect? = null,
        persist: Boolean = true,
        headerHeightDp: Int = LayoutPackStateController.DEFAULT_SHADED_HEADER_HEIGHT_DP,
    )
    fun resetLayoutPanelFloatRect(panelId: String)
    fun commitLayoutState()
    fun focusLayoutPanel(panelId: String)
    fun closeLayoutPanel(panelId: String)
    fun toggleLayoutPanelShaded(panelId: String)
    fun setDesktopFloatersEnabled(enabled: Boolean)
    fun setAppLanguage(tag: String)
    fun syncAppLanguageTagFromPlatform(tag: String)
    fun startQuickRoutine(routine: QuickRoutine): QuickRoutineStartResult
    fun stopQuickRoutine()
    fun dismissQuickRoutineStatus()
    fun undoLastQuickRoutine()
    fun requestAppNavigation(
        tab: String? = null,
        moreScreen: String? = null,
        clearMoreScreen: Boolean = false,
        worldTool: String? = null,
        zenMode: Boolean? = null,
        startupOverlay: String? = null,
        preserveReturnDestination: Boolean = false,
        pushMoreScreen: Boolean = false,
    ): Long
    fun reportAppTab(tabName: String)
    fun consumeTabNavigation(requestId: Long)
    fun consumeMoreNavigation(requestId: Long)
    fun reportZenMode(enabled: Boolean)
    fun consumeZenModeRequest(requestId: Long)
    fun consumeStartupOverlayNavigation(requestId: Long)
    fun setQuickTouchEnabled(enabled: Boolean)
    fun onMultiHudStateMutated(immediate: Boolean)
    fun setHudMacroStripVisible(visible: Boolean)
    fun addHudTapMacro(macro: HudTapMacro): Boolean
    fun renameHudTapMacro(macroId: String, newLabel: String): Boolean
    fun reorderHudTapMacro(macroId: String, delta: Int): Boolean
    fun deleteHudTapMacro(macroId: String): Boolean
    fun triggerHudTapMacroById(macroId: String): HudTapMacroExecutionResult
    fun triggerHudTapMacroByName(macroName: String): HudTapMacroExecutionResult
    fun triggerHudTapMacro(macro: HudTapMacro): HudTapMacroExecutionResult
    fun updateHudOverlayLayoutSettings(
        transform: (HudOverlayLayoutSettings) -> HudOverlayLayoutSettings,
    )
    fun setGlobalHudScale(scale: Float)
    fun setHudTopEssentialsScale(scale: Float)
    fun setHudActionClusterScale(scale: Float)
    fun setHudMacroStripScale(scale: Float)
    fun setHudHorizontalPadding(padding: Float)
    fun setHudTopPadding(padding: Float)
    fun setHudBottomPadding(padding: Float)
    fun setHudOneHandedMode(mode: OneHandedHudMode)
    fun swapHudOneHandedSide()
    fun setHud2dGridDensity(density: Hud2dGridDensity)
    fun setHud2dSnapToGrid(enabled: Boolean)
    fun requestHud2dEditLayoutMode()
    fun consumeHud2dEditLayoutRequest(requestId: Long)
    fun resetHudOverlayLayoutSettings()
    fun updateNavigationLayoutSettings(
        transform: (NavigationLayoutSettings) -> NavigationLayoutSettings,
    )
    fun resetNavigationLayoutSettings()
    fun setHudTopEssentialsBarVisible(visible: Boolean)
    fun setHudActionClusterVisible(visible: Boolean)
    fun setHudInlineCamGfxOverlayVisible(visible: Boolean)
    fun toggleHudInlineCamGfxOverlayVisible()
    fun showAllHudClusters()
    fun reloadHudClusterVisibilityFromPrefs()
}

internal class ViewerHostHudQuickPrefsDomainImpl(
    private val runtime: ViewerHostRuntime,
) : ViewerHostHudQuickPrefsDomain {
    private val host: ViewerHost get() = runtime.host
    private val _deviceTier get() = runtime._deviceTier
    private val app get() = runtime.app
    private val bugReporter get() = runtime.bugReporter
    private val caches get() = runtime.caches
    private val canUndoQuickRoutineStateFlow get() = runtime.canUndoQuickRoutineStateFlow
    private val crtEffectsEnabled get() = runtime.crtEffectsEnabled
    private val deviceTierState get() = runtime.deviceTierState
    private val displayPowerMonitor get() = runtime.displayPowerMonitor
    private val glassEffectsEnabled get() = runtime.glassEffectsEnabled
    private val navigationRequestSeq get() = runtime.navigationRequestSeq
    private val palette get() = runtime.palette
    private val prefs get() = runtime.prefs
    private val reduceMotionEnabled get() = runtime.reduceMotionEnabled
    private val scope get() = runtime.scope
    private val session get() = runtime.session
    override val hudOverlayLayoutSettings = MutableStateFlow(prefs.hudOverlayLayoutSettings)

    override val navigationLayoutSettings = MutableStateFlow(prefs.navigationLayoutSettings)

    override val quickPrefsLayoutSettings = MutableStateFlow(prefs.quickPrefsLayoutSettings)

    override val hudToolbarLayoutSettings = MutableStateFlow(prefs.hudToolbarLayoutSettings)

    internal val _hudClusterVisibility = MutableStateFlow(prefs.hudClusterVisibilitySettings)

    override val hudClusterVisibility: StateFlow<HudClusterVisibilitySettings> = _hudClusterVisibility.asStateFlow()

    override val multiHudState = MultiHudState().apply {
        val initial = hudOverlayLayoutSettings.value
        val _ = setGlobalLayout(
            globalScale = initial.globalScale,
            paddingH = initial.horizontalPadding,
            paddingTop = initial.topPadding,
            paddingBottom = initial.bottomPadding,
        )
    }

    internal val multiHudPersistence = MultiHudPersistenceController(
        multiHudState = multiHudState,
        loadPersisted = { avatarId, gridScope -> with(host) { prefs.loadMultiHudState(avatarId, gridScope) } },
        savePersisted = { avatarId, entries, gridScope -> with(host) { prefs.saveMultiHudState(avatarId, entries, gridScope) } },
        scope = scope,
        loadMacros = { avatarId, gridScope -> with(host) { prefs.loadHudTapMacros(avatarId, gridScope) } },
        saveMacros = { avatarId, macros, gridScope -> with(host) { prefs.saveHudTapMacros(avatarId, macros, gridScope) } },
    )

    internal val _hudTapMacros = MutableStateFlow<List<HudTapMacro>>(emptyList())

    override val hudTapMacros: StateFlow<List<HudTapMacro>> = _hudTapMacros.asStateFlow()

    internal val _hudMacroStripVisible = MutableStateFlow(prefs.hudMacroStripVisible)

    override val hudMacroStripVisible: StateFlow<Boolean> = _hudMacroStripVisible.asStateFlow()

    override val customTheme: MutableStateFlow<CustomTheme?> = MutableStateFlow(
        CustomThemeJsonCodec.parsePersistedOrNull(
            prefs.customThemeJson,
            ViewerHostBridge.getString(LocalizedContextProvider.wrap(app), ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER),
        ),
    )

    override val layout: MutableStateFlow<String> = MutableStateFlow(ViewerHostBridge.resolveLayoutPackKey(prefs.layoutKey))

    override val appLanguageTag: MutableStateFlow<String> = MutableStateFlow(
        AppLocaleController.readInitialTag(app, prefs),
    )

    /** Layout pack switcher backed by persisted per-pack panel/slot overrides in [Prefs]. */
    override val layoutPackSwitcher: LpLayoutPackSwitcher = LpLayoutPackSwitcher

    override val layoutPackController = LayoutPackStateController(
        initialPackKey = layout.value,
        initialPaletteKey = palette.value,
        loadOverrides = { prefs.layoutPackOverrides },
        saveOverrides = { prefs.layoutPackOverrides = it },
        switcher = layoutPackSwitcher,
    )

    /** Active per-pack [LpLayoutState] managed by [LpLayoutPackSwitcher] and persisted via `mergeSave`. */
    override val layoutState: StateFlow<LpLayoutState> = layoutPackController.layoutState

    /** Set of panel IDs currently rolled up (shaded) to their titlebar strip in desktop floaters mode. */
    override val shadedLayoutPanels: StateFlow<Set<String>> = layoutPackController.shadedPanels

    override fun setExternalDisplayShowWornHuds(show: Boolean) {
        with(host) {
            _externalPresentationState.update { current ->
                if (current.showWornHudsOnExternalDisplay == show) {
                    current
                } else {
                    current.copy(showWornHudsOnExternalDisplay = show)
                }
            }
        }
    }

    /** Quick-touch mode toggle: short 3D taps send ObjectGrab/ObjectDeGrab directly instead of opening the sheet. */
    override val quickTouchEnabled = MutableStateFlow(prefs.quickTouchEnabled)

    /** Anchored 8-slice radial pie menu toggle for in-world object/avatar picks. */
    override val radialPieMenuEnabled = MutableStateFlow(prefs.radialPieMenuEnabled)

    /**
     * Live effective UI effects policy combining user preferences, live [deviceTierState],
     * live power/thermal telemetry from [displayPowerMonitor], and reduced-motion preference.
     */
    override val uiEffectsState: StateFlow<UiEffectsState> = combine(
        combine(crtEffectsEnabled, glassEffectsEnabled, layout) { crtPref, glassPref, layoutKey ->
            Triple(crtPref, glassPref, layoutKey)
        },
        deviceTierState,
        displayPowerMonitor.telemetry,
        reduceMotionEnabled,
    ) { (crtPref, glassPref, layoutKey), tier, telemetry, reduceMotion ->
        val effectiveHardwareTier = if (tier == DeviceTier.CONSTRAINED) {
            DeviceHardwareTier.CONSTRAINED
        } else {
            prefs.hardwareTier
        }
        UiEffectsPolicy.resolve(
            crtPreference = crtPref,
            glassPreference = glassPref,
            hardwareTier = effectiveHardwareTier,
            powerState = telemetry.powerState,
            reducedMotion = reduceMotion,
            motionProfile = ViewerHostBridge.resolveLayoutPackMotionProfile(layoutKey),
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = UiEffectsPolicy.resolve(
            crtPreference = prefs.crtEffectsEnabled,
            glassPreference = prefs.glassEffectsEnabled,
            hardwareTier = if (_deviceTier.value == DeviceTier.CONSTRAINED) {
                DeviceHardwareTier.CONSTRAINED
            } else {
                prefs.hardwareTier
            },
            powerState = displayPowerMonitor.telemetry.value.powerState,
            reducedMotion = prefs.reduceMotionEnabled,
            motionProfile = ViewerHostBridge.resolveLayoutPackMotionProfile(prefs.layoutKey),
        ),
    )

    override val desktopFloatersEnabled = MutableStateFlow(prefs.desktopFloatersEnabled)

    /** Debug builds only: a tab to switch to (set by an intent extra). */
    override val debugTab = MutableStateFlow<String?>(null)

    /** Optional target sub-tab inside PeopleHubScreen (e.g. legacy `debug_tab=RADAR` -> Nearby). */
    override val peopleHubTab = MutableStateFlow<app.linkpoint.viewer.ui.PeopleHubTab?>(null)

    override val canUndoQuickRoutine: StateFlow<Boolean> = canUndoQuickRoutineStateFlow.asStateFlow()

    /** Live UI navigation & overlay telemetry + remote automation triggers for MCP App Control. */
    override val activeAppTab = MutableStateFlow("CHAT")

    override val activePeopleHubTab = MutableStateFlow<String?>(null)

    override val pendingTabNavigation = MutableStateFlow<Pair<Long, String>?>(null)

    override val pendingMoreNavigation = MutableStateFlow<Pair<Long, String?>?>(null)

    override val pendingHud2dEditLayoutRequest = MutableStateFlow<Long?>(null)

    override val zenModeActive = MutableStateFlow(layoutPackController.layoutState.value.zen)

    override val pendingZenModeRequest = MutableStateFlow<Pair<Long, Boolean>?>(null)

    override val pendingStartupOverlayNavigation = MutableStateFlow<Pair<Long, String>?>(null)

    /** Updates the in-memory custom theme immediately for live preview across the app. */
    override fun setCustomThemePreview(theme: CustomTheme?) {
        with(host) {
            customTheme.value = theme?.copy(
                version = CustomThemeJsonCodec.SCHEMA_VERSION,
                active = true,
                name = theme.name.take(CustomThemeJsonCodec.MAX_THEME_NAME_LENGTH),
            )
        }
    }

    /** Reverts any unsaved in-memory custom theme preview back to the last persisted theme. */
    override fun discardCustomThemePreview() {
        with(host) {
            customTheme.value = CustomThemeJsonCodec.parsePersistedOrNull(prefs.customThemeJson, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)))
        }
    }

    /** Persists [theme] to [Prefs] as version 1 JSON and activates it immediately. */
    override fun saveCustomTheme(theme: CustomTheme) {
        with(host) {
            val normalized = theme.copy(
                version = CustomThemeJsonCodec.SCHEMA_VERSION,
                active = true,
                name = CustomThemeJsonCodec.normalizeThemeName(theme.name, localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER))),
            )
            prefs.customThemeJson = CustomThemeJsonCodec.toJsonString(
                normalized,
                pretty = false,
                localizedDefaultName = localizedHostString(ViewerHostBridge.stringRes(ViewerHostStringKey.THEME_STUDIO_NAME_PLACEHOLDER)),
            )
            customTheme.value = normalized
            ViewerHostBridge.pushPresenceWidgetUpdate(app)
            ViewerHostBridge.pushQuickActionsWidgetUpdate(app)
            ViewerHostBridge.pushEconomyWidgetUpdate(app)
        }
    }

    /** Clears any active custom theme override and restores the selected base palette. */
    override fun resetCustomTheme() {
        with(host) {
            prefs.customThemeJson = ""
            customTheme.value = null
            ViewerHostBridge.pushPresenceWidgetUpdate(app)
            ViewerHostBridge.pushQuickActionsWidgetUpdate(app)
            ViewerHostBridge.pushEconomyWidgetUpdate(app)
        }
    }

    override fun setLayout(key: String) {
        with(host) {
            val resolvedKey = ViewerHostBridge.resolveLayoutPackKey(key)
            val changed = resolvedKey != layout.value
            val outcome = layoutPackController.switchPack(resolvedKey, palette.value)
            if (outcome.switched) inventoryPaneCoordinator.disposeAllSecondaryPanes()
            prefs.layoutKey = resolvedKey
            layout.value = resolvedKey
            if (changed) {
                uiSounds.playInteraction(UiInteractionSound.LAYOUT_SWITCH, ViewerHostBridge.resolveLayoutPackNavChrome(resolvedKey))
                ViewerHostBridge.pushPresenceWidgetUpdate(app)
                ViewerHostBridge.pushQuickActionsWidgetUpdate(app)
                ViewerHostBridge.pushEconomyWidgetUpdate(app)
                val _ = WearPresencePublisher.publishLayoutPackUpdate(app)
            }
        }
    }

    override fun setLayoutPanelVisible(panelId: String, visible: Boolean) {
        with(host) {
            layoutPackController.setPanelVisible(panelId, visible)
        }
    }

    override fun updateLayoutViewport(
        widthDp: Int,
        heightDp: Int,
        headerHeightDp: Int,
    ) {
        with(host) {
            layoutPackController.updateViewport(LpViewport(widthDp = widthDp, heightDp = heightDp), headerHeightDp)
        }
    }

    override fun floatLayoutPanel(
        panelId: String,
        rect: LpRect?,
        persist: Boolean,
        headerHeightDp: Int,
    ) {
        with(host) {
            layoutPackController.floatPanel(
                panelId = panelId,
                rect = rect,
                persist = persist,
                headerHeightDp = headerHeightDp,
            )
        }
    }

    override fun resetLayoutPanelFloatRect(panelId: String) {
        with(host) {
            layoutPackController.resetPanelFloatRect(panelId)
        }
    }

    /** Flushes any pending transient layout edits (such as floater drag/resize) to [Prefs]. */
    override fun commitLayoutState() {
        with(host) {
            layoutPackController.commitLayoutState()
        }
    }

    override fun focusLayoutPanel(panelId: String) {
        with(host) {
            layoutPackController.focusPanel(panelId)
        }
    }

    override fun closeLayoutPanel(panelId: String) {
        with(host) {
            layoutPackController.closePanel(panelId)
            if (LpLayoutModel.isSecondaryInventoryPanelId(panelId)) {
                inventoryPaneCoordinator.disposePane(panelId)
            }
        }
    }

    override fun toggleLayoutPanelShaded(panelId: String) {
        with(host) {
            layoutPackController.togglePanelShaded(panelId)
        }
    }

    override fun setDesktopFloatersEnabled(enabled: Boolean) {
        with(host) {
            prefs.desktopFloatersEnabled = enabled
            desktopFloatersEnabled.value = enabled
        }
    }

    override fun setAppLanguage(tag: String) {
        with(host) {
            val normalized = AppLocaleController.writeStoredTag(prefs, tag)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                prefs.appLocaleMigratedToPlatform = true
            }
            appLanguageTag.value = normalized
            AppLocaleController.applyAppLocaleAndRefresh(
                context = app,
                languageTag = normalized,
                onRefresh = { ctx -> if (!ViewerHostBridge.enqueueLocaleRefresh(ctx)) LocaleRefreshCoordinator.refresh(ctx) },
            )
            refreshChatTranslationTargetLocale(app)
            syncAgentLanguageToSession()
        }
    }

    override fun syncAppLanguageTagFromPlatform(tag: String) {
        with(host) {
            appLanguageTag.value = AppLocaleController.normalizeStoredTag(tag)
            refreshChatTranslationTargetLocale(app)
            syncAgentLanguageToSession()
        }
    }

    @IgnorableReturnValue
    override fun startQuickRoutine(routine: QuickRoutine): QuickRoutineStartResult = with(host) {
        mcpController.startQuickRoutine(routine)
    }

    override fun stopQuickRoutine() = with(host) {
        mcpController.stopQuickRoutine()
    }

    override fun dismissQuickRoutineStatus() = with(host) {
        mcpController.dismissQuickRoutineStatus()
    }

    override fun undoLastQuickRoutine() = with(host) {
        mcpController.undoLastQuickRoutine()
    }

    @IgnorableReturnValue
    override fun requestAppNavigation(
        tab: String?,
        moreScreen: String?,
        clearMoreScreen: Boolean,
        worldTool: String?,
        zenMode: Boolean?,
        startupOverlay: String?,
        preserveReturnDestination: Boolean,
        pushMoreScreen: Boolean,
    ): Long {
        with(host) {
            if (isGuestHandoffActive) {
                val requestedTab = tab?.trim()?.uppercase()
                val isWorldOnlyReset = (requestedTab == null || requestedTab == "WORLD") &&
                    moreScreen.isNullOrBlank() &&
                    worldTool.isNullOrBlank() &&
                    startupOverlay.isNullOrBlank()
                if (!isWorldOnlyReset) {
                    return navigationRequestSeq.get()
                }
            }
            val stamp = navigationRequestSeq.incrementAndGet()
            if (!tab.isNullOrBlank()) {
                val cleanTab = tab.trim().uppercase()
                pendingTabReturnPreserve.value = if (preserveReturnDestination) stamp else null
                pendingTabNavigation.value = stamp to cleanTab
            }
            if (clearMoreScreen) {
                pendingMorePush.value = null
                pendingMoreNavigation.value = stamp to null
            } else if (!moreScreen.isNullOrBlank()) {
                val cleanMore = moreScreen.trim().uppercase()
                pendingMorePush.value = if (pushMoreScreen) stamp else null
                pendingMoreNavigation.value = stamp to cleanMore
            }
            if (!worldTool.isNullOrBlank()) {
                val cleanTool = worldTool.trim().uppercase()
                pendingWorldToolNavigation.value = stamp to cleanTool
            }
            if (zenMode != null) {
                pendingZenModeRequest.value = stamp to zenMode
            }
            if (!startupOverlay.isNullOrBlank()) {
                val cleanOverlay = startupOverlay.trim().uppercase()
                pendingStartupOverlayNavigation.value = stamp to cleanOverlay
            }
            return stamp
        }
    }

    override fun reportAppTab(tabName: String) {
        with(host) {
            val pending = pendingTabNavigation.value
            if (pending != null && !pending.second.equals(tabName, ignoreCase = true)) {
                return
            }
            activeAppTab.value = tabName
            bugReporter.noteCurrentScreen(tabName)
        }
    }

    override fun consumeTabNavigation(requestId: Long) {
        with(host) {
            if (pendingTabNavigation.value?.first == requestId) pendingTabNavigation.value = null
            if (pendingTabReturnPreserve.value == requestId) pendingTabReturnPreserve.value = null
        }
    }

    override fun consumeMoreNavigation(requestId: Long) {
        with(host) {
            if (pendingMoreNavigation.value?.first == requestId) pendingMoreNavigation.value = null
            if (pendingMorePush.value == requestId) pendingMorePush.value = null
        }
    }

    override fun reportZenMode(enabled: Boolean) {
        with(host) {
            zenModeActive.value = enabled
            layoutPackController.setZen(enabled)
        }
    }

    override fun consumeZenModeRequest(requestId: Long) {
        with(host) {
            if (pendingZenModeRequest.value?.first == requestId) pendingZenModeRequest.value = null
        }
    }

    override fun consumeStartupOverlayNavigation(requestId: Long) {
        with(host) {
            if (pendingStartupOverlayNavigation.value?.first == requestId) pendingStartupOverlayNavigation.value = null
        }
    }

    override fun setQuickTouchEnabled(enabled: Boolean) {
        with(host) {
            prefs.quickTouchEnabled = enabled
            quickTouchEnabled.value = enabled
        }
    }

    override fun onMultiHudStateMutated(immediate: Boolean) = with(host) {
        onMultiHudStateMutatedImpl(immediate)
    }

    override fun setHudMacroStripVisible(visible: Boolean) = with(host) {
        setHudMacroStripVisibleImpl(visible)
    }

    override fun addHudTapMacro(macro: HudTapMacro): Boolean = with(host) {
        addHudTapMacroImpl(macro)
    }

    override fun renameHudTapMacro(macroId: String, newLabel: String): Boolean = with(host) {
        renameHudTapMacroImpl(macroId, newLabel)
    }

    override fun reorderHudTapMacro(macroId: String, delta: Int): Boolean = with(host) {
        reorderHudTapMacroImpl(macroId, delta)
    }

    override fun deleteHudTapMacro(macroId: String): Boolean = with(host) {
        deleteHudTapMacroImpl(macroId)
    }

    override fun triggerHudTapMacroById(macroId: String): HudTapMacroExecutionResult = with(host) {
        triggerHudTapMacroByIdImpl(macroId)
    }

    override fun triggerHudTapMacroByName(macroName: String): HudTapMacroExecutionResult = with(host) {
        triggerHudTapMacroByNameImpl(macroName)
    }

    override fun triggerHudTapMacro(macro: HudTapMacro): HudTapMacroExecutionResult = with(host) {
        triggerHudTapMacroImpl(macro)
    }

    override fun updateHudOverlayLayoutSettings(
        transform: (HudOverlayLayoutSettings) -> HudOverlayLayoutSettings,
    ) = with(host) {
        updateHudOverlayLayoutSettingsImpl(transform)
    }

    override fun setGlobalHudScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(globalScale = scale) }
    }

    override fun setHudTopEssentialsScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(topEssentialsScale = scale) }
    }

    override fun setHudActionClusterScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(actionClusterScale = scale) }
    }

    override fun setHudMacroStripScale(scale: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(macroStripScale = scale) }
    }

    override fun setHudHorizontalPadding(padding: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(horizontalPadding = padding) }
    }

    override fun setHudTopPadding(padding: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(topPadding = padding) }
    }

    override fun setHudBottomPadding(padding: Float) = with(host) {
        updateHudOverlayLayoutSettings { it.copy(bottomPadding = padding) }
    }

    override fun setHudOneHandedMode(mode: OneHandedHudMode) = with(host) {
        updateHudOverlayLayoutSettings { it.withOneHandedMode(mode) }
    }

    override fun swapHudOneHandedSide() = with(host) {
        updateHudOverlayLayoutSettings { it.withSwappedOneHandedHand() }
    }

    override fun setHud2dGridDensity(density: Hud2dGridDensity) = with(host) {
        updateHudOverlayLayoutSettings { it.withGridDensity(density) }
    }

    override fun setHud2dSnapToGrid(enabled: Boolean) = with(host) {
        updateHudOverlayLayoutSettings { it.withSnapToGrid(enabled) }
    }

    override fun requestHud2dEditLayoutMode() = with(host) {
        requestHud2dEditLayoutModeImpl()
    }

    override fun consumeHud2dEditLayoutRequest(requestId: Long) = with(host) {
        consumeHud2dEditLayoutRequestImpl(requestId)
    }

    override fun resetHudOverlayLayoutSettings() = with(host) {
        updateHudOverlayLayoutSettings { HudOverlayLayoutSettings.DEFAULT }
    }

    override fun updateNavigationLayoutSettings(
        transform: (NavigationLayoutSettings) -> NavigationLayoutSettings,
    ) = with(host) {
        updateNavigationLayoutSettingsImpl(transform)
    }

    override fun resetNavigationLayoutSettings() = with(host) {
        updateNavigationLayoutSettings { NavigationLayoutSettings.DEFAULT }
    }

    override fun setHudTopEssentialsBarVisible(visible: Boolean) = with(host) {
        setHudTopEssentialsBarVisibleImpl(visible)
    }

    override fun setHudActionClusterVisible(visible: Boolean) = with(host) {
        setHudActionClusterVisibleImpl(visible)
    }

    override fun setHudInlineCamGfxOverlayVisible(visible: Boolean) = with(host) {
        setHudInlineCamGfxOverlayVisibleImpl(visible)
    }

    override fun toggleHudInlineCamGfxOverlayVisible() = with(host) {
        setHudInlineCamGfxOverlayVisible(!_hudClusterVisibility.value.showInlineCamGfxOverlay)
    }

    override fun showAllHudClusters() = with(host) {
        showAllHudClustersImpl()
    }

    override fun reloadHudClusterVisibilityFromPrefs() = with(host) {
        reloadHudClusterVisibilityFromPrefsImpl()
    }
}
