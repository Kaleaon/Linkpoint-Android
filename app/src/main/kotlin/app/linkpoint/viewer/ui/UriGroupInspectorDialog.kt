package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun UriGroupInspectorDialog(host: ViewerHost) {
    val state by host.groupInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val myGroups by host.session.groups.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    var joining by remember(current) { mutableStateOf(false) }

    when (current) {
        is app.linkpoint.viewer.UriGroupInspectorState.Loading -> {
            ThemedDialog(
                title = stringResource(R.string.uri_group_inspector_title),
                subtitle = current.groupId.toString(),
                accentColor = cs.primary,
                onDismissRequest = host::dismissGroupInspector,
                modifier = Modifier.testTag("uri_group_inspector_dialog"),
            ) {
                val loadingText = stringResource(R.string.uri_group_inspector_loading)
                Text(
                    text = loadingText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                SkeletonDetail(
                    contentDescription = loadingText,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        is app.linkpoint.viewer.UriGroupInspectorState.Error -> {
            ThemedDialog(
                title = stringResource(R.string.uri_group_inspector_title),
                subtitle = current.groupId.toString(),
                accentColor = cs.error,
                onDismissRequest = host::dismissGroupInspector,
                modifier = Modifier.testTag("uri_group_inspector_dialog"),
                confirmButton = {
                    ThemedButton(
                        onClick = host::dismissGroupInspector,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.uri_dialog_close))
                    }
                },
            ) {
                Text(
                    text = current.message.ifBlank { stringResource(R.string.uri_group_inspector_unavailable) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.error,
                )
            }
        }

        is app.linkpoint.viewer.UriGroupInspectorState.Loaded -> {
            val profile = current.profile
            val isMember = myGroups.any { it.id == profile.groupId }
            val enrollmentText = stringResource(
                if (profile.openEnrollment) R.string.shell_root_group_open_enrollment else R.string.shell_root_group_invite_only,
            )
            val feeText = if (profile.membershipFee > 0) {
                stringResource(R.string.shell_root_group_fee_amount, profile.membershipFee)
            } else {
                stringResource(R.string.shell_root_group_fee_free)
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
                confirmButton = {
                    if (isMember) {
                        ThemedButton(
                            onClick = {
                                host.groupTarget.value = profile.groupId to profile.name
                                host.dismissGroupInspector()
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_group_inspector_chat"),
                        ) {
                            Text(stringResource(R.string.commerce_grid_search_group_chat))
                        }
                    } else if (profile.openEnrollment) {
                        ThemedButton(
                            enabled = !joining,
                            variant = ThemedButtonVariant.PRIMARY,
                            onClick = {
                                scope.launch {
                                    joining = true
                                    val result = runCatching { host.session.joinGroup(profile.groupId) }
                                    val failure = result.exceptionOrNull()
                                    if (failure is kotlinx.coroutines.CancellationException) throw failure
                                    joining = false
                                    if (result.getOrDefault(false)) {
                                        host.dismissGroupInspector()
                                    }
                                }
                            },
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_group_inspector_join"),
                        ) {
                            Text(
                                if (profile.membershipFee > 0) {
                                    stringResource(R.string.uri_group_inspector_join_fee, profile.membershipFee)
                                } else {
                                    stringResource(R.string.uri_group_inspector_join)
                                },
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
                Text(
                    text = profile.charter.ifBlank { stringResource(R.string.uri_group_inspector_no_charter) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
            }
        }
    }
}
