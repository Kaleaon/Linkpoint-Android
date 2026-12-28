package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.crystal.localizedTeleportFailureNotice

internal suspend fun showViewerErrorNotice(
    context: android.content.Context,
    snack: SnackbarHostState,
    host: ViewerHost,
    notice: ViewerNotice.Error,
) {
    val message = localizedTeleportFailureNotice(
        context = context,
        reasonCode = notice.reasonCode,
        fallbackText = notice.typedReason.formatLocalized(context),
    )
    if (notice.reasonCode == ViewerNotice.REASON_BROKEN_OUTFIT_LINKS) {
        val snackResult = snack.showSnackbar(
            message = message,
            actionLabel = context.getString(R.string.link_manager_action_clean_up),
            duration = SnackbarDuration.Long,
        )
        if (snackResult == SnackbarResult.ActionPerformed) {
            host.openLinkManagerBrokenLinks()
        }
    } else {
        val _ = snack.showSnackbar(message)
    }
}

@Composable
internal fun SyncPersistedZenMode(
    host: ViewerHost,
    zenMode: Boolean,
    onZenModeSync: (Boolean) -> Unit,
) {
    val persistedLayoutState by host.layoutState.collectAsStateWithLifecycle()
    var skipInitialZenReport by remember { mutableStateOf(true) }
    LaunchedEffect(persistedLayoutState.zen) {
        if (zenMode != persistedLayoutState.zen) onZenModeSync(persistedLayoutState.zen)
    }
    LaunchedEffect(zenMode) {
        if (skipInitialZenReport) {
            skipInitialZenReport = false
            return@LaunchedEffect
        }
        if (zenMode != host.layoutState.value.zen) {
            host.reportZenMode(zenMode)
        }
    }
}

@Composable
internal fun DeepLinkNavigationEffect(
    target: Any?,
    currentDestination: NavDestination,
    splitCockpitAvailable: Boolean,
    desktopFloatersModeActive: Boolean,
    onNavigate: (DeepLinkNavResult) -> Unit,
) {
    LaunchedEffect(target) {
        if (target != null) {
            val nav =
                resolveDeepLinkNavigation(
                    currentDestination = currentDestination,
                    isSplitViewport = shouldRouteChatTriggerToDockedCockpit(currentDestination, splitCockpitAvailable),
                    desktopFloatersModeActive = desktopFloatersModeActive,
                )
            onNavigate(nav)
        }
    }
}

@Composable
internal fun RootPendingNavigationEffects(
    host: ViewerHost,
    onNavigate: (NavDestination) -> Unit,
) {
    val currentOnNavigate by rememberUpdatedState(onNavigate)
    val pendingMapRegionQuery by host.pendingMapRegionQuery.collectAsStateWithLifecycle()
    val pendingOpenEepEditor by host.pendingOpenEepEditor.collectAsStateWithLifecycle()
    val pendingOpenLinkManager by host.pendingOpenLinkManager.collectAsStateWithLifecycle()
    LaunchedEffect(pendingMapRegionQuery) {
        if (!pendingMapRegionQuery.isNullOrBlank()) {
            currentOnNavigate(NavDestination.MAP)
        }
    }
    LaunchedEffect(pendingOpenEepEditor) {
        if (pendingOpenEepEditor) {
            currentOnNavigate(NavDestination.WORLD)
        }
    }
    LaunchedEffect(pendingOpenLinkManager) {
        if (pendingOpenLinkManager != null) {
            currentOnNavigate(NavDestination.INVENTORY)
        }
    }
}

internal fun openSettingsFromWorld(
    host: ViewerHost,
    targetKey: String? = null,
    onSetReturnDestination: (NavDestination) -> Unit,
    onNavigate: (NavDestination) -> Unit,
) {
    onSetReturnDestination(NavDestination.WORLD)
    if (targetKey != null) {
        host.openSettingsTargetKey.value = targetKey
    }
    host.openSettingsRequested.value = true
    onNavigate(NavDestination.MORE)
}

@Composable
internal fun RootSessionNoticeEffect(
    session: ViewerSession,
    snack: SnackbarHostState,
    host: ViewerHost,
) {
    val context = LocalContext.current
    LaunchedEffect(session) {
        session.notices.collect { n ->
            when (n) {
                is ViewerNotice.Teleport -> Unit

                is ViewerNotice.Info -> {
                    val _ = snack.showSnackbar(n.typedReason.formatLocalized(context))
                }

                is ViewerNotice.Disconnected -> snack.showSnackbar(
                    context.getString(R.string.shell_root_disconnected_reason, n.typedReason.formatLocalized(context)),
                )

                is ViewerNotice.Error -> if (session.teleportSession.value == null) showViewerErrorNotice(context, snack, host, n)
            }
        }
    }
}
