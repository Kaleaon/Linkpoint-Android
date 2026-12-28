package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import kotlinx.coroutines.CancellationException

/**
 * Contextual detail inspector for a selected nearby avatar on [NavDestination.RADAR] in tablet
 * split layouts, paired with a quick toggle to switch back to the complementary Map view.
 */
@Composable
internal fun RadarDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    onShowMapView: () -> Unit,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val ctx = LocalContext.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val nearby by host.session.nearby.collectAsStateWithLifecycle()
    val agentPos by host.session.agentPosition.collectAsStateWithLifecycle()
    val friends by host.session.friends.collectAsStateWithLifecycle()
    val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val selfId = host.session.selfId
    val selectedId = selectionState.selectedRadarAvatarId

    val selectedAvatar = remember(nearby, selectedId) {
        selectedId?.let { id -> nearby.firstOrNull { it.id == id } }
    }

    LaunchedEffect(nearby, selectedId) {
        if (selectedId != null && nearby.isNotEmpty() && nearby.none { it.id == selectedId }) {
            selectionState.selectRadarAvatar(null)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_radar"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.tab_radar),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            ThemedButton(
                onClick = onShowMapView,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("detail_radar_toggle_map"),
            ) {
                Text(stringResource(R.string.tab_map))
            }
        }

        if (selectedAvatar == null) {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("detail_inspector_empty"),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.cmd_palette_shortcut_open_radar_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_region),
                        value = region?.name ?: "—",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.inventory_share_tab_nearby),
                        value = LocaleFormatters.formatInteger(nearby.size),
                    )
                }
            }
            return@Column
        }

        val knownNames = rememberResolvedAgentNames(host, selectedAvatar.id)
        val displayName = selectedAvatar.name?.takeIf { it.isNotBlank() }
            ?: knownNames.resolveAgentName(selectedAvatar.id)
        val refX = agentPos?.x ?: 128f
        val refY = agentPos?.y ?: 128f
        val distanceMeters = RadarFilterSortLogic.avatarDistanceMeters(selectedAvatar, refX, refY)
        val band = RadarAccessibility.classifyDistanceBand(distanceMeters)
        val bandLabel = when (band) {
            RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
            RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
            RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
            RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
        }
        val isFriend = remember(friends, selectedAvatar.id) {
            friends.any { it.id == selectedAvatar.id }
        }
        val isMuted = selectedAvatar.id in mutedIds
        val isSelfAvatar = selfId != null && selectedAvatar.id == selfId
        val residentFallback = stringResource(R.string.notif_fallback_resident)
        val isolatedName = LocaleFormatters.isolateBidi(displayName)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_radar_avatar_name"),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedStatusBadge(
                            label = bandLabel,
                            tone = StatusBadgeTone.PRIMARY,
                        )
                        if (isFriend) {
                            ThemedStatusBadge(
                                label = stringResource(R.string.radar_filter_friends),
                                tone = StatusBadgeTone.POSITIVE,
                            )
                        }
                        if (isMuted) {
                            ThemedStatusBadge(
                                label = stringResource(R.string.social_people_badge_blocked),
                                tone = StatusBadgeTone.ERROR,
                            )
                        }
                    }
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_distance),
                        value = LocaleFormatters.formatMeters(distanceMeters),
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_position),
                        value = "${selectedAvatar.x}, ${selectedAvatar.y}, ${selectedAvatar.z}",
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_region),
                        value = region?.name ?: "—",
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = { host.openProfile(selectedAvatar.id, displayName) },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_radar_action_profile"),
                ) {
                    Text(stringResource(R.string.transactions_action_view_profile))
                }
                if (!isSelfAvatar) {
                    ThemedButton(
                        onClick = {
                            openDirectImThread(host, selectedAvatar.id, displayName, residentFallback)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_radar_action_im"),
                    ) {
                        Text(stringResource(R.string.tab_chat))
                    }
                }
                ThemedButton(
                    onClick = {
                        ObjectInspectorActions.focusCamera(
                            host = host,
                            fallbackPosition = Vec3(
                                selectedAvatar.x.toFloat(),
                                selectedAvatar.y.toFloat(),
                                selectedAvatar.z.toFloat(),
                            ),
                            localId = 0L,
                            fullId = selectedAvatar.id,
                            displayName = displayName,
                        )
                    },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("detail_radar_action_focus"),
                ) {
                    Text(stringResource(R.string.world_area_search_action_focus))
                }
                if (!isSelfAvatar) {
                    ThemedButton(
                        onClick = {
                            if (!isConnected) return@ThemedButton
                            try {
                                if (isMuted) {
                                    host.session.unmuteEntity(selectedAvatar.id, displayName)
                                    actionCoordinator.showStatus(
                                        message = ctx.getString(
                                            R.string.split_detail_object_unmuted_notice,
                                            isolatedName,
                                        ),
                                        tone = DetailInspectorStatusTone.SUCCESS,
                                    )
                                } else {
                                    host.session.muteEntity(
                                        id = selectedAvatar.id,
                                        name = displayName,
                                        isObject = false,
                                    )
                                    actionCoordinator.showStatus(
                                        message = ctx.getString(
                                            R.string.split_detail_object_muted_notice,
                                            isolatedName,
                                        ),
                                        tone = DetailInspectorStatusTone.SUCCESS,
                                    )
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                actionCoordinator.showError(e.toUserFacingError(ctx))
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("detail_radar_action_mute"),
                    ) {
                        Text(
                            stringResource(
                                if (isMuted) R.string.shell_more_unblock else R.string.group_mute_chip_label,
                            ),
                        )
                    }
                }
            }
        }
    }
}
