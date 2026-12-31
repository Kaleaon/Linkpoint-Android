package app.linkpoint.viewer.ui

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.core.tools.TeleportRallyMemberStatus
import app.linkpoint.core.tools.TeleportRallyState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

data class PendingBatchTeleport(
    val title: String,
    val onlineRecipients: List<Friend>,
    val offlineRecipients: List<Friend>,
)

fun launchRallyConference(
    host: ViewerHost,
    rally: TeleportRallyState,
    onLaunched: () -> Unit = {},
) {
    val participantIds = rally.conferenceEligibleIds
    if (participantIds.size < 2) return
    val sid = runCatching {
        host.session.startConferenceSession(
            participantIds = participantIds,
            title = rally.title.ifBlank { null },
        )
    }.getOrNull() ?: return
    val title = host.session.conferenceSessions.value[sid]?.title.orEmpty()
    onLaunched()
    host.conferenceTarget.value = sid to title
}

@Composable
fun FriendsTeleportRallyOverlays(
    host: ViewerHost,
    sessionState: ConnectionState,
    contactSetState: ContactSetState,
    mutedIds: Set<java.util.UUID>,
    pendingBatchTeleport: PendingBatchTeleport?,
    activeRally: TeleportRallyState?,
    showRallySheet: Boolean,
    onClearPendingBatchTeleport: () -> Unit,
    onClearSelectionMode: () -> Unit,
    onBatchTeleportFeedback: (AsyncActionFeedback) -> Unit,
    onCloseRallySheet: () -> Unit,
) {
    val localCtx = LocalContext.current
    val isConnected = sessionState == ConnectionState.CONNECTED
    pendingBatchTeleport?.let { pending ->
        val hostSlurl = remember(pending, sessionState) { host.currentHostSlurl() }
        val resolveName: (Friend) -> String = { friend ->
            ContactSets.resolve(contactSetState, friend.id, isBlocked = friend.id in mutedIds)
                .displayName(friend.name)
        }
        BatchTeleportConfirmDialog(
            setName = pending.title,
            recipients = pending.onlineRecipients,
            offlineRecipients = pending.offlineRecipients,
            hostSlurl = hostSlurl,
            resolveDisplayName = resolveName,
            onConfirm = { message, sendOfflineSlurl ->
                onClearPendingBatchTeleport()
                onClearSelectionMode()
                host.startTeleportRally(
                    title = pending.title,
                    onlineTargets = pending.onlineRecipients.map { it.id to resolveName(it) },
                    offlineTargets = pending.offlineRecipients.map { it.id to resolveName(it) },
                    message = message,
                    sendOfflineSlurl = sendOfflineSlurl,
                ) { sentCount ->
                    onBatchTeleportFeedback(
                        AsyncActionFeedback.Success(
                            localCtx.resources.getQuantityString(
                                UiComponentsR.plurals.social_contact_sets_teleport_sent_feedback,
                                sentCount,
                                sentCount,
                            ),
                        ),
                    )
                }
            },
            onDismiss = onClearPendingBatchTeleport,
        )
    }
    if (showRallySheet) {
        activeRally?.let { rally ->
            TeleportRallyDetailSheet(
                rally = rally,
                isConnected = isConnected,
                onResendPending = { host.resendTeleportRallyToPending() },
                onStartConference = { launchRallyConference(host, rally, onCloseRallySheet) },
                onDismissRally = { host.dismissTeleportRally() },
                onCloseSheet = onCloseRallySheet,
            )
        } ?: onCloseRallySheet()
    }
}

/**
 * Expandable modal bottom sheet listing grouped teleport rally participants and quick actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TeleportRallyDetailSheet(
    rally: TeleportRallyState,
    isConnected: Boolean,
    onResendPending: () -> Unit,
    onStartConference: () -> Unit,
    onDismissRally: () -> Unit,
    onCloseSheet: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val heading = rally.title.ifBlank { stringResource(ViewerResourceBridge.stringResByName("social_rally_card_title", "Teleport Rally")) }
    ThemedBottomSheet(
        onDismissRequest = onCloseSheet,
        title = heading,
        sheetState = sheetState,
        onClose = onCloseSheet,
        closeTestTag = "teleport_rally_sheet_close_btn",
        compactBodyHeaderReserve = 120.dp,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        TeleportRallyDetailContent(
            rally = rally,
            isConnected = isConnected,
            onResendPending = onResendPending,
            onStartConference = onStartConference,
            onDismissRally = {
                onDismissRally()
                onCloseSheet()
            },
            onCloseSheet = onCloseSheet,
            showTitleHeader = false,
            modifier = if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
fun rallyStatusLabel(status: TeleportRallyMemberStatus): String = when (status) {
    TeleportRallyMemberStatus.QUEUED -> stringResource(UiComponentsR.string.social_rally_status_queued)
    TeleportRallyMemberStatus.INVITED -> stringResource(UiComponentsR.string.social_rally_status_invited)
    TeleportRallyMemberStatus.ACCEPTED -> stringResource(UiComponentsR.string.social_rally_status_accepted)
    TeleportRallyMemberStatus.ARRIVED -> stringResource(UiComponentsR.string.social_rally_status_arrived)
    TeleportRallyMemberStatus.DECLINED -> stringResource(UiComponentsR.string.social_rally_status_declined)
    TeleportRallyMemberStatus.OFFLINE_SLURL_SENT -> stringResource(UiComponentsR.string.social_rally_status_offline_slurl_sent)
}

@Composable
fun rallyStatusTint(status: TeleportRallyMemberStatus): Color {
    val cs = MaterialTheme.colorScheme
    return when (status) {
        TeleportRallyMemberStatus.ARRIVED -> cs.primary

        TeleportRallyMemberStatus.ACCEPTED -> cs.secondary

        TeleportRallyMemberStatus.DECLINED -> cs.error

        TeleportRallyMemberStatus.QUEUED,
        TeleportRallyMemberStatus.INVITED,
        TeleportRallyMemberStatus.OFFLINE_SLURL_SENT,
        -> cs.onSurfaceVariant
    }
}
