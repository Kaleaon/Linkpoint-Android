package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UriGroupInspectorState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import java.util.UUID

@Composable
internal fun UriGroupInspectorDialog(host: ViewerHost) {
    UriGroupInspectorDialog(
        host = host,
        joinGroupAction = { groupId -> host.session.joinGroup(groupId) },
    )
}

@Composable
internal fun UriGroupInspectorDialog(
    host: ViewerHost,
    joinGroupAction: suspend (UUID) -> Boolean,
) {
    val state by host.groupInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val myGroups by host.session.groups.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val joinController = rememberGroupJoinController(current)

    when (current) {
        is UriGroupInspectorState.Loading -> {
            UriInspectorLoadingDialog(
                title = stringResource(R.string.uri_group_inspector_title),
                loadingMessage = stringResource(R.string.uri_group_inspector_loading),
                onDismiss = host::dismissGroupInspector,
                dialogTestTag = "uri_group_inspector_dialog",
            )
        }

        is UriGroupInspectorState.Error -> {
            UriInspectorErrorDialog(
                title = stringResource(R.string.uri_group_inspector_title),
                message = current.message,
                fallbackMessage = stringResource(R.string.uri_group_inspector_unavailable),
                onRetry = { host.openGroupInspector(current.groupId) },
                onDismiss = host::dismissGroupInspector,
                dialogTestTag = "uri_group_inspector_dialog",
                retryTestTag = "uri_group_inspector_retry",
                closeTestTag = "uri_group_inspector_close",
            )
        }

        is UriGroupInspectorState.Loaded -> {
            val profile = current.profile
            val isMember = myGroups.any { it.id == profile.groupId }
            val needsFeeConfirmation = joinController.isConfirmingFee(profile, isMember)
            val enrollmentText = stringResource(
                if (profile.openEnrollment) R.string.shell_root_group_open_enrollment else R.string.shell_root_group_invite_only,
            )
            val feeText = if (profile.membershipFee > 0) {
                stringResource(R.string.shell_root_group_fee_amount, profile.membershipFee)
            } else {
                stringResource(R.string.shell_root_group_fee_free)
            }
            val dispatchJoin: () -> Unit = {
                executeGroupJoin(
                    scope = scope,
                    session = host.session,
                    context = context,
                    profile = profile,
                    disconnectedMessage = disconnectedMsg,
                    controller = joinController,
                    onJoined = { host.dismissGroupInspector() },
                    joinGroup = joinGroupAction,
                )
            }
            ThemedDialog(
                title = profile.name.ifBlank { stringResource(R.string.uri_group_inspector_title) },
                subtitle = pluralStringResource(
                    R.plurals.shell_root_group_inspector_subtitle,
                    profile.memberCount,
                    profile.memberCount,
                    profile.roleCount,
                    enrollmentText,
                    feeText,
                ),
                accentColor = cs.primary,
                onDismissRequest = host::dismissGroupInspector,
                modifier = Modifier.testTag("uri_group_inspector_dialog"),
                dismissButton = if (needsFeeConfirmation) {
                    {
                        GroupJoinCancelButton(
                            controller = joinController,
                            testTag = "uri_group_inspector_join_cancel",
                        )
                    }
                } else {
                    null
                },
                confirmButton = {
                    if (isMember) {
                        ThemedButton(
                            onClick = {
                                host.groupTarget.value = profile.groupId to profile.name
                                host.dismissGroupInspector()
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_group_inspector_chat"),
                        ) {
                            Text(stringResource(R.string.commerce_grid_search_group_chat))
                        }
                    } else if (profile.openEnrollment) {
                        if (needsFeeConfirmation) {
                            GroupJoinConfirmButton(
                                profile = profile,
                                controller = joinController,
                                enabled = true,
                                onConfirmJoin = dispatchJoin,
                                testTag = "uri_group_inspector_join_confirm",
                                loaderTestTag = "uri_group_inspector_join_loader",
                            )
                        } else {
                            GroupJoinPrimaryButton(
                                profile = profile,
                                controller = joinController,
                                enabled = true,
                                joinFreeLabel = stringResource(R.string.uri_group_inspector_join),
                                joinWithFeeLabel = stringResource(
                                    R.string.uri_group_inspector_join_fee,
                                    profile.membershipFee,
                                ),
                                onJoinFree = dispatchJoin,
                                testTag = "uri_group_inspector_join",
                                loaderTestTag = "uri_group_inspector_join_loader",
                            )
                        }
                    } else {
                        ThemedButton(
                            onClick = {},
                            enabled = false,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(R.string.uri_group_inspector_invite_only))
                        }
                    }
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = profile.charter.ifBlank { stringResource(R.string.uri_group_inspector_no_charter) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                )
                if (needsFeeConfirmation) {
                    GroupJoinFeeConfirmationNotice(
                        profile = profile,
                        modifier = Modifier.testTag("uri_group_inspector_fee_notice"),
                    )
                }
                joinController.errorMessage?.let { errorText ->
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.error,
                        modifier = Modifier.testTag("uri_group_inspector_join_error"),
                    )
                }
            }
        }
    }
}
