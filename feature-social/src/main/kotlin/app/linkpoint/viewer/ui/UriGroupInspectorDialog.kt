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
import app.linkpoint.viewer.UriGroupInspectorState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun UriGroupInspectorDialog(host: ViewerHost) {
    UriGroupInspectorDialog(
        host = host,
        joinGroupAction = { groupId -> host.session.joinGroup(groupId) },
    )
}

@Composable
fun UriGroupInspectorDialog(
    host: ViewerHost,
    joinGroupAction: suspend (UUID) -> Boolean,
) {
    val state by host.groupInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val myGroups by host.session.groups.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val joinController = rememberGroupJoinController(current)

    when (current) {
        is UriGroupInspectorState.Loading -> {
            UriInspectorLoadingDialog(
                title = stringResource(FeatureSocialR.string.uri_group_inspector_title),
                loadingMessage = stringResource(ViewerResourceBridge.stringResByName("uri_group_inspector_loading", "Loading group profile…")),
                onDismiss = host::dismissGroupInspector,
                dialogTestTag = "uri_group_inspector_dialog",
            )
        }

        is UriGroupInspectorState.Error -> {
            UriInspectorErrorDialog(
                title = stringResource(FeatureSocialR.string.uri_group_inspector_title),
                message = current.message,
                fallbackMessage = stringResource(ViewerResourceBridge.stringResByName("uri_group_inspector_unavailable", "Group profile could not be loaded.")),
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
                if (profile.openEnrollment) FeatureSocialR.string.shell_root_group_open_enrollment else FeatureSocialR.string.shell_root_group_invite_only,
            )
            val feeText = if (profile.membershipFee > 0) {
                stringResource(FeatureSocialR.string.shell_root_group_fee_amount, profile.membershipFee)
            } else {
                stringResource(FeatureSocialR.string.shell_root_group_fee_free)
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
                title = profile.name.ifBlank { stringResource(FeatureSocialR.string.uri_group_inspector_title) },
                subtitle = pluralStringResource(
                    FeatureSocialR.plurals.shell_root_group_inspector_subtitle,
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
                            Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_group_chat", "Group Chat")))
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
                                joinFreeLabel = stringResource(ViewerResourceBridge.stringResByName("uri_group_inspector_join", "Join Group")),
                                joinWithFeeLabel = stringResource(
                                    FeatureSocialR.string.uri_group_inspector_join_fee,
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
                            Text(stringResource(FeatureSocialR.string.uri_group_inspector_invite_only))
                        }
                    }
                },
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = profile.charter.ifBlank { stringResource(FeatureSocialR.string.uri_group_inspector_no_charter) },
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
                    ThemedInlineStatusBanner(
                        message = errorText,
                        tone = StatusBadgeTone.ERROR,
                        modifier = Modifier.testTag("uri_group_inspector_join_error"),
                    )
                }
            }
        }
    }
}
