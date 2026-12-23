package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog

@Composable
internal fun UriParcelInspectorDialog(host: ViewerHost) {
    val state by host.parcelInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val cs = MaterialTheme.colorScheme

    when (current) {
        is app.linkpoint.viewer.UriParcelInspectorState.Loading -> {
            ThemedDialog(
                title = stringResource(R.string.uri_parcel_inspector_title),
                subtitle = current.parcelId.toString(),
                accentColor = cs.primary,
                onDismissRequest = host::dismissParcelInspector,
                modifier = Modifier.testTag("uri_parcel_inspector_dialog"),
            ) {
                val loadingText = stringResource(R.string.uri_parcel_inspector_loading)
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

        is app.linkpoint.viewer.UriParcelInspectorState.Error -> {
            ThemedDialog(
                title = stringResource(R.string.uri_parcel_inspector_title),
                subtitle = current.parcelId.toString(),
                accentColor = cs.error,
                onDismissRequest = host::dismissParcelInspector,
                modifier = Modifier.testTag("uri_parcel_inspector_dialog"),
                confirmButton = {
                    ThemedButton(
                        onClick = host::dismissParcelInspector,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.uri_dialog_close))
                    }
                },
            ) {
                Text(
                    text = current.message.ifBlank { stringResource(R.string.uri_parcel_inspector_unavailable) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.error,
                )
            }
        }

        is app.linkpoint.viewer.UriParcelInspectorState.Loaded -> {
            val info = current.info
            val simDisplayName = info.simName.ifBlank {
                stringResource(R.string.shell_root_region_grid_coords, info.gridX, info.gridY)
            }
            ThemedDialog(
                title = info.name.ifBlank { stringResource(R.string.uri_parcel_inspector_title) },
                subtitle = "$simDisplayName (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()}) · ${info.maturityLabel}",
                accentColor = cs.primary,
                onDismissRequest = host::dismissParcelInspector,
                modifier = Modifier.testTag("uri_parcel_inspector_dialog"),
            ) {
                Text(
                    text =
                    info.description.ifBlank {
                        stringResource(
                            R.string.uri_parcel_inspector_no_description,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                )
                val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(listSpacing, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    if (info.ownerId != app.linkpoint.core.net.Messages.NULL_UUID) {
                        ThemedButton(
                            onClick = {
                                val ownerId = info.ownerId
                                val ownerName = host.session.knownName(ownerId).orEmpty()
                                host.dismissParcelInspector()
                                host.openProfile(ownerId, ownerName)
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_parcel_inspector_owner"),
                        ) {
                            Text(stringResource(R.string.commerce_grid_search_owner_profile))
                        }
                    }
                    ThemedButton(
                        onClick = {
                            val dest =
                                app.linkpoint.core.tools.SlurlDestination(
                                    region = info.simName,
                                    x = info.localX.toInt().coerceIn(0, 255),
                                    y = info.localY.toInt().coerceIn(0, 255),
                                    z = info.localZ.toInt().coerceIn(0, 4095),
                                )
                            host.dismissParcelInspector()
                            host.openLocationOnMap(dest)
                        },
                        enabled = info.simName.isNotBlank(),
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier =
                        Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("uri_parcel_inspector_show_on_map"),
                    ) {
                        Text(stringResource(R.string.commerce_grid_search_show_on_map))
                    }
                    if (info.simName.isNotBlank() || info.regionHandle != 0L) {
                        ThemedButton(
                            onClick = {
                                host.dismissParcelInspector()
                                if (info.simName.isNotBlank()) {
                                    val dest =
                                        app.linkpoint.core.tools.SlurlDestination(
                                            region = info.simName,
                                            x = info.localX.toInt().coerceIn(0, 255),
                                            y = info.localY.toInt().coerceIn(0, 255),
                                            z = info.localZ.toInt().coerceIn(0, 4095),
                                        )
                                    host.pendingTeleportPrompt.value = dest
                                } else {
                                    host.teleportToParcel(info.parcelId)
                                }
                            },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier =
                            Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("uri_parcel_inspector_teleport"),
                        ) {
                            Text(stringResource(R.string.shell_root_teleport))
                        }
                    }
                }
            }
        }
    }
}
