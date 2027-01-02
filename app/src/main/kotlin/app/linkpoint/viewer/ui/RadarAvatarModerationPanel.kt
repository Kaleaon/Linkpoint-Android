package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.clipRadarAvatarToEvidenceLocker
import app.linkpoint.viewer.removeSafetyWatchlistEntry
import app.linkpoint.viewer.safetyWatchlist
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.upsertSafetyWatchlistEntry
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun RadarAvatarModerationPanel(
    host: ViewerHost,
    uiState: RadarUiState,
    a: NearbyAvatar,
    blocked: Boolean,
    isModerationOpen: Boolean,
    residentDisplayName: String,
    isConnected: Boolean,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val primary = cs.primary
    with(uiState) {
        if (isModerationOpen) {
            RadarModerationBar(
                headerText = stringResource(R.string.radar_moderation_avatar_header),
                permissionHint = if (!canModerateLand || !canModerateParcelAvatars) {
                    stringResource(R.string.radar_moderation_no_land_permission)
                } else {
                    null
                },
                modifier = Modifier.testTagForPersonId("radar_moderation_bar", a.id),
            ) {
                val muteLabel = stringResource(
                    if (blocked) UiComponentsR.string.chat_action_unblock else R.string.voice_action_mute,
                )
                ThemedChip(
                    label = muteLabel,
                    icon = LinkpointIcons.Media.VolumeMuted,
                    accent = if (blocked) cs.primary else cs.error,
                    checked = blocked,
                    enabled = isConnected,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        muteLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        val label = a.name.orEmpty()
                        val _ = runConnectedSessionAction(host.session) {
                            if (blocked) {
                                host.session.unmuteEntity(a.id, label)
                            } else {
                                host.session.muteEntity(a.id, label, isObject = false)
                            }
                        }
                    },
                    modifier = Modifier.testTag("radar_action_block"),
                )
                val derenderLabel = stringResource(R.string.radar_action_derender)
                ThemedChip(
                    label = derenderLabel,
                    icon = LinkpointIcons.Action.VisibilityOff,
                    accent = cs.error,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        derenderLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        val _ = host.derenderTemporary(
                            id = a.id,
                            name = a.name ?: "—",
                            type = AssetBlacklistType.AVATAR,
                        )
                    },
                    modifier = Modifier.testTag("radar_action_derender"),
                )
                val freezeLabel = stringResource(FeatureWorldToolsR.string.radar_action_freeze)
                ThemedChip(
                    label = freezeLabel,
                    icon = LinkpointIcons.Action.ScrollFreeze,
                    accent = cs.error,
                    enabled = isConnected && canModerateParcelAvatars && a.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        freezeLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        confirmFreezeTarget = a.id to residentDisplayName
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("radar_action_freeze"),
                )
                val ejectLabel = stringResource(FeatureWorldToolsR.string.group_action_eject)
                ThemedChip(
                    label = ejectLabel,
                    icon = LinkpointIcons.System.Logout,
                    accent = cs.error,
                    enabled = isConnected && canModerateParcelAvatars && a.id != host.session.selfId,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        ejectLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        confirmEjectTarget = a.id to residentDisplayName
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("radar_action_eject"),
                )
                val banLabel = stringResource(FeatureWorldToolsR.string.group_action_ban)
                ThemedChip(
                    label = banLabel,
                    icon = LinkpointIcons.Action.BlockBan,
                    accent = cs.error,
                    enabled = isConnected && canModerateLand,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        banLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        pendingParcelBanTarget = PendingParcelBanTarget(
                            agentId = a.id,
                            displayName = residentDisplayName,
                            entryName = a.name.orEmpty(),
                        )
                    },
                    modifier = Modifier.testTag("radar_action_ban"),
                )
                if (canManageEstate) {
                    val estateBanLabel = stringResource(R.string.radar_action_estate_ban)
                    ThemedChip(
                        label = estateBanLabel,
                        icon = LinkpointIcons.System.Moderation,
                        accent = cs.error,
                        enabled = isConnected,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            estateBanLabel,
                            residentDisplayName,
                            stringResource(R.string.social_people_resident_fallback),
                        ),
                        onClick = {
                            confirmEstateBanTarget = a.id to residentDisplayName
                        },
                        modifier = Modifier.testTag("radar_action_estate_ban"),
                    )
                }
                val clipEvidenceLabel = stringResource(R.string.evidence_locker_clip_action)
                ThemedChip(
                    label = clipEvidenceLabel,
                    icon = LinkpointIcons.Action.Save,
                    accent = cs.primary,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        clipEvidenceLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        val _ = host.clipRadarAvatarToEvidenceLocker(
                            avatar = a,
                            resolvedDisplayName = residentDisplayName,
                        )
                    },
                    modifier = Modifier.testTag("radar_action_clip_evidence"),
                )
                if (a.id != host.session.selfId) {
                    val watchlistSnapshot by host.safetyWatchlist.collectAsStateWithLifecycle()
                    val isWatchlisted = watchlistSnapshot.entries.any { it.avatarId == a.id && !it.isExpired() }
                    val watchlistLabel = stringResource(
                        if (isWatchlisted) R.string.radar_action_watchlist_remove else R.string.radar_action_watchlist_add,
                    )
                    ThemedChip(
                        label = watchlistLabel,
                        icon = LinkpointIcons.System.Security,
                        accent = if (isWatchlisted) cs.primary else cs.error,
                        checked = isWatchlisted,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                            watchlistLabel,
                            residentDisplayName,
                            stringResource(R.string.social_people_resident_fallback),
                        ),
                        onClick = {
                            if (isWatchlisted) {
                                val _ = host.removeSafetyWatchlistEntry(a.id)
                            } else {
                                val _ = host.upsertSafetyWatchlistEntry(
                                    avatarId = a.id,
                                    displayName = a.name?.takeIf { it.isNotBlank() } ?: residentDisplayName,
                                    tier = SafetyWatchlistTier.WATCH,
                                )
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("radar_action_watchlist"),
                    )
                }
                val reportRadarLabel = stringResource(UiComponentsR.string.report_abuse_title)
                ThemedChip(
                    label = reportRadarLabel,
                    icon = LinkpointIcons.Status.ReportAbuse,
                    accent = cs.error,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                        reportRadarLabel,
                        residentDisplayName,
                        stringResource(R.string.social_people_resident_fallback),
                    ),
                    onClick = {
                        host.openAbuseReport(
                            ViewerHost.AbuseReportTarget(
                                abuserId = a.id,
                                abuserName = a.name,
                                position = Vec3(a.x.toFloat(), a.y.toFloat(), a.z.toFloat()),
                            ),
                        )
                    },
                    modifier = Modifier.testTag("radar_action_report_abuse"),
                )
            }
        }
    }
}
