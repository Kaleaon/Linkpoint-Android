package app.linkpoint.viewer.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.CompanionWindowLauncher
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.hapticFeedbackEnabled
import app.linkpoint.viewer.data.reduceMotionEnabled
import app.linkpoint.viewer.locale.AppLanguages
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.UiEffectsPolicy
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.LocalWorldInputController
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer

internal class CompanionWindowCoordinator(
    val tryFocusPoppedOutPane: (SplitCockpitPane) -> Boolean,
    val tryFocusPoppedOutDestination: (NavDestination) -> Boolean,
    val openDesktopFloater: (String) -> Unit,
    val openDockedPane: (SplitCockpitPane) -> Unit,
    val popOutPane: (SplitCockpitPane) -> Unit,
    val dockBackPane: (SplitCockpitPane) -> Unit,
)

@Composable
internal fun rememberCompanionWindowCoordinator(
    host: ViewerHost,
    windowClass: LinkpointWindowClass,
    guestHandoffActive: Boolean,
    isDesktopFloatersMode: () -> Boolean,
    desktopMoreModalOpen: Boolean,
    onDismissDesktopMoreModal: () -> Unit,
    zenMode: Boolean,
    splitCockpitEnabled: Boolean,
    splitPaneTab: SplitCockpitPane,
    onUpdateSplitWorkspace: (enabled: Boolean?, pane: SplitCockpitPane?, pinWorld: Boolean) -> Unit,
): CompanionWindowCoordinator {
    val context = LocalContext.current
    val hostActivity = LocalActivity.current
    val performUiAudio = rememberUiAudioPerformer()
    val performHaptic = rememberHapticPerformer()
    val openCompanionPanes by host.companionWindowRegistry.openPanes.collectAsStateWithLifecycle()
    LaunchedEffect(openCompanionPanes, splitCockpitEnabled, splitPaneTab) {
        if (splitCockpitEnabled && splitPaneTab.name in openCompanionPanes) {
            onUpdateSplitWorkspace(false, null, false)
        }
    }
    val tryFocusPane: (SplitCockpitPane) -> Boolean = { pane ->
        val focused = host.companionWindowRegistry.isPanePoppedOut(pane.name) &&
            host.companionWindowRegistry.focusExisting(pane.name)
        if (focused) {
            performUiAudio(UiInteractionSound.SELECTION_TICK)
        }
        focused
    }
    return CompanionWindowCoordinator(
        tryFocusPoppedOutPane = tryFocusPane,
        tryFocusPoppedOutDestination = { tapped ->
            val poppedPane = when (tapped) {
                NavDestination.CHAT -> SplitCockpitPane.CHAT
                NavDestination.FRIENDS, NavDestination.RADAR -> SplitCockpitPane.PEOPLE
                NavDestination.MAP -> SplitCockpitPane.MAP
                else -> null
            }
            val focused = poppedPane != null &&
                host.companionWindowRegistry.isPanePoppedOut(poppedPane.name) &&
                host.companionWindowRegistry.focusExisting(poppedPane.name)
            if (focused) {
                performUiAudio(UiInteractionSound.SELECTION_TICK)
                performHaptic(HapticEffect.SELECTION_TICK)
            }
            focused
        },
        openDesktopFloater = { floaterId ->
            val poppedPane = CompanionWindowLauncher.resolveSplitCockpitPaneForFloaterPanel(floaterId)
            val focusedPopped = poppedPane != null &&
                host.companionWindowRegistry.isPanePoppedOut(poppedPane.name) &&
                host.companionWindowRegistry.focusExisting(poppedPane.name)
            if (!guestHandoffActive && !focusedPopped) {
                if (desktopMoreModalOpen) onDismissDesktopMoreModal()
                openDesktopFloaterInWorkspace(floaterId, host) { onUpdateSplitWorkspace(null, null, true) }
            }
        },
        openDockedPane = { pane ->
            if (!tryFocusPane(pane)) {
                val sound = resolveOpenDockedPaneSound(zenMode, splitCockpitEnabled, splitPaneTab, pane)
                onUpdateSplitWorkspace(true, pane, false)
                performUiAudio(sound)
            }
        },
        popOutPane = { pane ->
            val launchAdjacent = CompanionWindowLauncher.shouldLaunchAdjacent(
                windowClass = windowClass,
                isInMultiWindowMode = CompanionWindowLauncher.isHostInMultiWindowMode(hostActivity),
            )
            val launched = CompanionWindowLauncher.openOrFocusPane(
                context = context,
                host = host,
                pane = pane,
                launchAdjacent = launchAdjacent,
            )
            if (launched && splitCockpitEnabled && splitPaneTab == pane) {
                onUpdateSplitWorkspace(false, null, false)
            }
        },
        dockBackPane = { pane ->
            if (!guestHandoffActive) {
                val floaterId = if (isDesktopFloatersMode()) {
                    CompanionWindowLauncher.resolveFloaterPanelIdForSplitCockpitPane(pane)
                } else {
                    null
                }
                if (floaterId != null) {
                    openDesktopFloaterInWorkspace(floaterId, host) { onUpdateSplitWorkspace(null, null, true) }
                } else {
                    onUpdateSplitWorkspace(true, pane, true)
                }
                performUiAudio(UiInteractionSound.DRAWER_OPEN)
            }
        },
    )
}

@Composable
internal fun CompanionPaneActivityContent(
    host: ViewerHost?,
    pane: SplitCockpitPane,
    onOpenInMainApp: () -> Unit,
    onDockBack: (ViewerHost, SplitCockpitPane) -> Unit,
    onCloseWindow: () -> Unit,
) {
    val context = LocalContext.current
    val appLanguageTag = if (host != null) {
        host.appLanguageTag.collectAsStateWithLifecycle().value
    } else {
        remember(context) { AppLocaleController.readActiveTag(context) }
    }
    val systemLayoutDirection = LocalLayoutDirection.current
    val resolvedLayoutDirection = remember(appLanguageTag, systemLayoutDirection) {
        if (appLanguageTag.isBlank()) {
            systemLayoutDirection
        } else if (AppLanguages.isRtl(appLanguageTag)) {
            LayoutDirection.Rtl
        } else {
            LayoutDirection.Ltr
        }
    }
    if (host == null) {
        CompanionPaneUnavailableScreen(
            resolvedLayoutDirection = resolvedLayoutDirection,
            onOpenInMainApp = onOpenInMainApp,
        )
    } else {
        CompanionPaneConnectedContent(
            host = host,
            pane = pane,
            resolvedLayoutDirection = resolvedLayoutDirection,
            onDockBack = { onDockBack(host, pane) },
            onCloseWindow = onCloseWindow,
            onSessionDisconnected = onCloseWindow,
        )
    }
}

@Composable
private fun CompanionPaneUnavailableScreen(
    resolvedLayoutDirection: LayoutDirection,
    onOpenInMainApp: () -> Unit,
) {
    val context = LocalContext.current
    val fallbackUiEffects = remember(context) {
        UiEffectsPolicy.resolve(
            crtPreference = null,
            glassPreference = null,
            hardwareTier = UiEffectsPolicy.detectHardwareTier(context),
        )
    }
    val fallbackKeypadMode = rememberKeypadMode()
    CompositionLocalProvider(
        LocalLayoutDirection provides resolvedLayoutDirection,
        LocalKeypadMode provides fallbackKeypadMode,
    ) {
        LinkpointTheme(
            palette = Palettes.byKey(""),
            crtEffectsEnabled = fallbackUiEffects.crtEffectsEnabled,
            glassEffectsEnabled = fallbackUiEffects.glassEffectsEnabled,
            decorativeMotionAllowed = fallbackUiEffects.decorativeAnimationsEnabled,
            uiEffectsState = fallbackUiEffects,
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.background,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = true,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                val density = LocalLinkpointDensity.current
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeAreaChromePadding()
                        .imePadding()
                        .padding(density.sectionSpacing * 2)
                        .testTag("companion_window_unavailable"),
                    verticalArrangement = Arrangement.spacedBy(density.cardPadding, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(R.string.companion_window_unavailable),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedButton(onClick = onOpenInMainApp) {
                        Text(stringResource(R.string.companion_window_open_in_app))
                    }
                }
            }
        }
    }
}

@Composable
private fun CompanionPaneConnectedContent(
    host: ViewerHost,
    pane: SplitCockpitPane,
    resolvedLayoutDirection: LayoutDirection,
    onDockBack: () -> Unit,
    onCloseWindow: () -> Unit,
    onSessionDisconnected: () -> Unit,
) {
    LaunchedEffect(host) {
        host.displayPowerMonitor.refresh()
    }
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    var sawActiveSession by remember(host) { mutableStateOf(connectionState != ConnectionState.DISCONNECTED) }
    LaunchedEffect(connectionState) {
        if (connectionState != ConnectionState.DISCONNECTED) {
            sawActiveSession = true
        } else if (sawActiveSession) {
            onSessionDisconnected()
        }
    }

    val paletteKey by host.palette.collectAsStateWithLifecycle()
    val layoutKey by host.layout.collectAsStateWithLifecycle()
    val customTheme by host.customTheme.collectAsStateWithLifecycle()
    val hapticsEnabled by host.hapticFeedbackEnabled.collectAsStateWithLifecycle()
    val reduceMotionEnabled by host.reduceMotionEnabled.collectAsStateWithLifecycle()
    val crtEffectsEnabled by host.crtEffectsEnabled.collectAsStateWithLifecycle()
    val uiEffects by host.uiEffectsState.collectAsStateWithLifecycle()
    val largeTypeEnabled by host.largeTypeEnabled.collectAsStateWithLifecycle()
    val compactDensityEnabled by host.compactDensityEnabled.collectAsStateWithLifecycle()
    val colorVisionModeKey by host.colorVisionModeKey.collectAsStateWithLifecycle()
    val colorVisionMode = remember(colorVisionModeKey) {
        ColorVisionMode.fromStorageKey(colorVisionModeKey)
    }
    val dyslexiaReadingModeEnabled by host.dyslexiaReadingModeEnabled.collectAsStateWithLifecycle()
    val keypadModeOverride by host.keypadModeOverride.collectAsStateWithLifecycle()
    val keypadMode = rememberKeypadMode(developerOverride = keypadModeOverride)
    val activePack = LayoutPacks.byKey(layoutKey)
    val displayPrivacyPolicy by host.displayPrivacyPolicy.collectAsStateWithLifecycle()
    val uiAudioFeedback = remember(host, activePack.navChrome) {
        { sound: UiInteractionSound ->
            host.uiSounds.playInteraction(sound, activePack.navChrome)
        }
    }
    val windowClass = currentLinkpointWindowClass()

    CompositionLocalProvider(
        LocalHapticsEnabled provides hapticsEnabled,
        LocalUiAudioFeedback provides uiAudioFeedback,
        LocalReduceMotionPreference provides reduceMotionEnabled,
        LocalLayoutDirection provides resolvedLayoutDirection,
        LocalKeypadMode provides keypadMode,
        LocalSoftKeyRegistry provides host.softKeyHost,
        LocalWorldInputController provides host.worldInput,
        LocalLinkpointWindowClass provides windowClass,
        LocalDisplayPrivacyPolicy provides displayPrivacyPolicy,
    ) {
        LinkpointTheme(
            palette = Palettes.byKey(paletteKey),
            layout = activePack,
            customTheme = customTheme,
            crtEffectsEnabled = crtEffectsEnabled,
            glassEffectsEnabled = uiEffects.glassEffectsEnabled,
            decorativeMotionAllowed = uiEffects.decorativeAnimationsEnabled,
            largeTypeEnabled = largeTypeEnabled,
            compactDensityEnabled = compactDensityEnabled,
            uiEffectsState = uiEffects,
            colorVisionMode = colorVisionMode,
            dyslexiaReadingModeEnabled = dyslexiaReadingModeEnabled,
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.PANEL,
                shape = RectangleShape,
                containerColor = MaterialTheme.colorScheme.background,
                useDefaultBorder = false,
                allowBorderlessInBrutalist = true,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .safeAreaChromePadding()
                        .imePadding()
                        .testTag("companion_pane_panel"),
                ) {
                    CompanionPaneShell(
                        host = host,
                        pane = pane,
                        onDockBack = onDockBack,
                        onCloseWindow = onCloseWindow,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompanionPaneShell(
    host: ViewerHost,
    pane: SplitCockpitPane,
    onDockBack: () -> Unit,
    onCloseWindow: () -> Unit,
) {
    val performUiAudio = rememberUiAudioPerformer()
    val paneLabel = stringResource(pane.labelRes)
    val cs = MaterialTheme.colorScheme

    ThemedToolPanel(
        title = paneLabel,
        titleTestTag = "companion_window_title",
        accentColor = cs.primary,
        onClose = {
            performUiAudio(UiInteractionSound.DRAWER_CLOSE)
            onCloseWindow()
        },
        playCloseSound = false,
        closeTestTag = "companion_window_close",
        closeContentDescription = stringResource(R.string.companion_window_close_cd, paneLabel),
        leadingHeaderContent = {
            Icon(
                imageVector = pane.icon,
                contentDescription = null,
                tint = LocalContentColor.current,
                modifier = Modifier.size(18.dp),
            )
        },
        headerActions = {
            val headerContentTint = LocalContentColor.current
            ThemedIconButton(
                onClick = {
                    performUiAudio(UiInteractionSound.TAB_SWITCH)
                    onDockBack()
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("companion_window_dock_back"),
                playInteractionSound = false,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Layout.Workspace,
                    contentDescription = stringResource(R.string.companion_window_dock_back_cd, paneLabel),
                    tint = headerContentTint,
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        fillHeight = true,
        compactHeightScrollAdaptive = false,
        bodyPaddingOverride = PaddingValues(0.dp),
        bodySpacingOverride = 0.dp,
        modifier = Modifier
            .fillMaxSize()
            .testTag("companion_window_pane_${pane.name.lowercase()}"),
    ) {
        SplitCockpitPaneBody(
            host = host,
            selected = pane,
            isStackedVertical = false,
            modifier = Modifier.weight(1f),
        )
    }
}
