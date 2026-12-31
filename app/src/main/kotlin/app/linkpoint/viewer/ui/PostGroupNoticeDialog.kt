package app.linkpoint.viewer.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.groups.ScheduledGroupNoticeCoordinator
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun PostGroupNoticeDialog(
    host: ViewerHost,
    group: GroupInfo,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val inv by host.session.inventory.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || host.session.rlva.canShare()
    }
    val isConnected = connectionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val accountScope = remember(host, activeGridCacheKey, connectionState) {
        ScheduledGroupNoticeCoordinator.resolveAccountScope(host)
    }
    val composerStore = remember(host) { host.groupNoticeComposerStore }
    val storeRevision by composerStore.revision.collectAsStateWithLifecycle()
    val initialDraft = remember(group.id, accountScope) {
        composerStore.loadDraft(accountScope, group.id)
    }
    val templates = remember(group.id, accountScope, storeRevision) {
        composerStore.loadTemplates(accountScope, group.id)
    }
    PostGroupNoticeDialogContent(
        inv = inv,
        isConnected = isConnected,
        rlvaAllowsShare = rlvaAllowsShare,
        initialDraft = initialDraft,
        templates = templates,
        onSaveDraft = { subject, body, attachmentItemId, attachmentName ->
            val _ = composerStore.saveDraft(
                accountScope = accountScope,
                groupId = group.id,
                subject = subject,
                body = body,
                attachmentItemId = attachmentItemId,
                attachmentName = attachmentName,
            )
        },
        onClearDraft = {
            composerStore.clearDraft(accountScope, group.id)
        },
        onSaveTemplate = { name, subject, body, attachmentItemId, attachmentName ->
            val _ = composerStore.saveTemplate(
                accountScope = accountScope,
                groupId = group.id,
                name = name,
                subject = subject,
                body = body,
                attachmentItemId = attachmentItemId,
                attachmentName = attachmentName,
            )
        },
        onDeleteTemplate = { templateId ->
            val _ = composerStore.deleteTemplate(accountScope, group.id, templateId)
        },
        onScheduleNotice = { subject, body, attachment, scheduledAtMs ->
            runCatching {
                val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
                    context = ctx,
                    accountScope = accountScope,
                    groupId = group.id,
                    groupName = group.name,
                    subject = subject,
                    body = body,
                    attachmentItemId = attachment?.id?.toString(),
                    attachmentName = attachment?.name,
                    scheduledAtMs = scheduledAtMs,
                )
                composerStore.clearDraft(accountScope, group.id)
            }
        },
        onSendNotice = { subject, body, attachment ->
            var disconnectedError: String? = null
            val dispatched = try {
                runConnectedSessionAction(
                    session = host.session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { disconnectedError = it },
                ) {
                    host.session.sendGroupNotice(
                        groupId = group.id,
                        subject = subject,
                        body = body,
                        attachment = attachment,
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                return@PostGroupNoticeDialogContent Result.failure(e)
            }
            if (dispatched) {
                composerStore.clearDraft(accountScope, group.id)
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(disconnectedError ?: disconnectedMsg))
            }
        },
        onDismiss = onDismiss,
        inputModifier = Modifier.worldTextInputFocus(host.worldInput),
        attachmentPickerSheet = { onSelectItem, onDismissPicker ->
            GroupNoticeAttachmentPickerSheet(
                host = host,
                onSelectItem = onSelectItem,
                onDismiss = onDismissPicker,
            )
        },
    )
}
