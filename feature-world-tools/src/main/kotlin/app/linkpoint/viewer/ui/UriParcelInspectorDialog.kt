package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun UriParcelInspectorDialog(host: ViewerHost) {
    val state by host.parcelInspectorState.collectAsStateWithLifecycle()
    val current = state ?: return
    val cs = MaterialTheme.colorScheme

    when (current) {
        is app.linkpoint.viewer.UriParcelInspectorState.Loading -> {
            UriInspectorLoadingDialog(
                title = stringResource(FeatureWorldToolsR.string.uri_parcel_inspector_title),
                loadingMessage = stringResource(ViewerResourceBridge.stringResByName("uri_parcel_inspector_loading", "Loading parcel details…")),
                onDismiss = host::dismissParcelInspector,
                dialogTestTag = "uri_parcel_inspector_dialog",
            )
        }

        is app.linkpoint.viewer.UriParcelInspectorState.Error -> {
            UriInspectorErrorDialog(
                title = stringResource(FeatureWorldToolsR.string.uri_parcel_inspector_title),
                message = current.message,
                fallbackMessage = stringResource(ViewerResourceBridge.stringResByName("uri_parcel_inspector_unavailable", "Parcel details could not be loaded.")),
                onRetry = { host.openParcelInspector(current.parcelId) },
                onDismiss = host::dismissParcelInspector,
                dialogTestTag = "uri_parcel_inspector_dialog",
                retryTestTag = "uri_parcel_inspector_retry",
                closeTestTag = "uri_parcel_inspector_close",
            )
        }

        is app.linkpoint.viewer.UriParcelInspectorState.Loaded -> {
            val info = current.info
            val simDisplayName = info.simName.ifBlank {
                stringResource(ViewerResourceBridge.stringResByName("shell_root_region_grid_coords", "Region %1\$d, %2\$d"), info.gridX, info.gridY)
            }
            ThemedDialog(
                title = info.name.ifBlank { stringResource(FeatureWorldToolsR.string.uri_parcel_inspector_title) },
                subtitle = "$simDisplayName (${info.localX.toInt()}, ${info.localY.toInt()}, ${info.localZ.toInt()}) · ${info.maturityLabel}",
                accentColor = cs.primary,
                onDismissRequest = host::dismissParcelInspector,
                enableReaderTypographyToggle = true,
                modifier = Modifier.testTag("uri_parcel_inspector_dialog"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text =
                    info.description.ifBlank {
                        stringResource(
                            FeatureWorldToolsR.string.uri_parcel_inspector_no_description,
                        )
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                )
                val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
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
                            Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_owner_profile", "Owner Profile")))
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
                        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_show_on_map", "Show on Map")))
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
                            Text(stringResource(ViewerResourceBridge.stringResByName("shell_root_teleport", "Teleport")))
                        }
                    }
                }
            }
        }
    }
}
