package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.dismissShoppingWishlist
import app.linkpoint.viewer.ui.components.showUndoSnackbar

@Composable
internal fun RootMainNavigationEffects(
    host: ViewerHost,
    session: ViewerSession,
    snack: SnackbarHostState,
    destination: NavDestination,
    returnDestination: NavDestination?,
    splitCockpitAvailable: Boolean,
    desktopFloatersModeActive: Boolean,
    onSetDestination: (NavDestination) -> Unit,
    onSetReturnDestination: (NavDestination?) -> Unit,
    onSetZenMode: (Boolean) -> Unit,
    onApplyDeepLinkNavigation: (DeepLinkNavResult) -> Unit,
    onApplyProgrammaticNavigation: (NavDestination, Pair<Long, String?>?) -> Unit,
    onDockBackCompanionPane: (SplitCockpitPane) -> Unit = {},
) {
    val imTarget by host.imTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = imTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onNavigate = onApplyDeepLinkNavigation,
    )
    val groupTarget by host.groupTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = groupTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onNavigate = onApplyDeepLinkNavigation,
    )
    val conferenceTarget by host.conferenceTarget.collectAsStateWithLifecycle()
    DeepLinkNavigationEffect(
        target = conferenceTarget,
        currentDestination = destination,
        splitCockpitAvailable = splitCockpitAvailable,
        desktopFloatersModeActive = desktopFloatersModeActive,
        onNavigate = onApplyDeepLinkNavigation,
    )
    val chatTabTarget by host.chatTabTarget.collectAsStateWithLifecycle()
    LaunchedEffect(chatTabTarget) {
        if (chatTabTarget != null) {
            if (desktopFloatersModeActive) {
                onSetZenMode(false)
            }
            onApplyProgrammaticNavigation(NavDestination.CHAT, null)
        }
    }
    val debugTab by host.debugTab.collectAsStateWithLifecycle()
    LaunchedEffect(debugTab) {
        debugTab?.let { name ->
            NavDestination.fromRouteName(name)?.let { target ->
                if (target == NavDestination.RADAR) {
                    host.peopleHubTab.value = PeopleHubTab.NEARBY
                }
                onSetDestination(target)
            }
        }
    }
    val mcpTabReq by host.pendingTabNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(mcpTabReq) {
        val req = mcpTabReq ?: return@LaunchedEffect
        NavDestination.fromRouteName(req.second)?.let { target ->
            if (target == NavDestination.RADAR) {
                host.peopleHubTab.value = PeopleHubTab.NEARBY
            }
            if (!desktopFloatersModeActive &&
                target == NavDestination.MORE &&
                destination != NavDestination.MORE &&
                host.pendingTabReturnPreserve.value == req.first
            ) {
                onSetReturnDestination(destination)
            }
            if (target != NavDestination.MORE) {
                host.pendingMoreNavigation.value
                    ?.takeIf { it.second == null }
                    ?.let { host.consumeMoreNavigation(it.first) }
            }
            onApplyProgrammaticNavigation(
                target,
                if (target == NavDestination.MORE) host.pendingMoreNavigation.value else null,
            )
        }
        host.consumeTabNavigation(req.first)
    }
    val mcpZenReq by host.pendingZenModeRequest.collectAsStateWithLifecycle()
    LaunchedEffect(mcpZenReq) {
        val req = mcpZenReq ?: return@LaunchedEffect
        if (req.second && destination != NavDestination.WORLD) {
            onSetDestination(NavDestination.WORLD)
        }
        onSetZenMode(req.second)
        host.consumeZenModeRequest(req.first)
    }
    val hud2dEditReq by host.pendingHud2dEditLayoutRequest.collectAsStateWithLifecycle()
    LaunchedEffect(hud2dEditReq) {
        hud2dEditReq ?: return@LaunchedEffect
        onSetZenMode(false)
        onSetDestination(NavDestination.WORLD)
    }
    val dockBackReq by host.companionWindowRegistry.pendingDockBackPane.collectAsStateWithLifecycle()
    LaunchedEffect(dockBackReq) {
        val req = dockBackReq ?: return@LaunchedEffect
        SplitCockpitPane.entries
            .firstOrNull { it.name.equals(req.second, ignoreCase = true) }
            ?.let(onDockBackCompanionPane)
        host.companionWindowRegistry.consumeDockBack(req.first)
    }
    LaunchedEffect(destination) {
        if (destination != NavDestination.MORE && returnDestination != null) onSetReturnDestination(null)
        val reportedTab = if (destination == NavDestination.RADAR) "RADAR" else destination.toTelemetryTabName()
        host.reportAppTab(reportedTab)
        if (destination != NavDestination.MORE) {
            host.reportMoreSubscreen(destination.toCompatMoreSubscreen())
        }
    }

    RootSessionNoticeEffect(
        session = session,
        snack = snack,
        host = host,
    )
    RootPendingNavigationEffects(
        host = host,
        onNavigate = { target -> onApplyProgrammaticNavigation(target, null) },
    )
}

@Composable
internal fun RootMainSnackbarEffects(
    host: ViewerHost,
    snack: SnackbarHostState,
) {
    val automationBanner by host.automationBannerState.collectAsStateWithLifecycle()
    val bannerMessage = automationBanner?.let { localizedAutomationBannerMessage(it.event) }
    val bannerActionLabel = automationBanner?.let { localizedAutomationBannerActionLabel(it) }

    val automationExecutionId = automationBanner?.executionId
    val automationIsRunning = automationBanner?.isRunning
    LaunchedEffect(automationExecutionId, automationIsRunning, bannerMessage, bannerActionLabel) {
        val current = automationBanner ?: return@LaunchedEffect
        val message = bannerMessage ?: return@LaunchedEffect
        val actionLabel = bannerActionLabel ?: return@LaunchedEffect
        if (current.isRunning) {
            val _ = showUndoSnackbar(
                hostState = snack,
                message = message,
                undoLabel = actionLabel,
                onUndo = { host.stopQuickRoutine() },
            )
        } else if (current.canUndo) {
            val _ = showUndoSnackbar(
                hostState = snack,
                message = message,
                undoLabel = actionLabel,
                onUndo = { host.undoLastAutomationExecution() },
            )
        }
    }

    val unsupportedUriNotice by host.pendingUnsupportedUriNotice.collectAsStateWithLifecycle()
    val rootContext = LocalContext.current
    LaunchedEffect(unsupportedUriNotice) {
        val command = unsupportedUriNotice ?: return@LaunchedEffect
        host.consumeUnsupportedUriNotice()
        val message = rootContext.getString(R.string.uri_unsupported_command_notice, command)
        val _ = snack.showSnackbar(message)
    }
}

@Composable
internal fun GuestHandoffResetEffect(
    guestHandoffActive: Boolean,
    host: ViewerHost,
    onResetUiState: () -> Unit,
) {
    LaunchedEffect(guestHandoffActive) {
        if (guestHandoffActive) {
            onResetUiState()
            host.layoutPackController.closeAllInventoryFloaters()
            host.dismissShoppingWishlist()
        }
    }
}
