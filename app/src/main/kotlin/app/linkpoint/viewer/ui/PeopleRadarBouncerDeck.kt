package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.BouncerBatchAction
import app.linkpoint.viewer.BouncerBatchTarget
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.executeBouncerBatchAction
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal data class PendingBouncerBatchAction(
    val action: BouncerBatchAction,
    val targets: List<BouncerBatchTarget>,
)

@Composable
internal fun safetyWatchlistTierLabel(tier: SafetyWatchlistTier): String = when (tier) {
    SafetyWatchlistTier.WATCH -> stringResource(R.string.radar_watchlist_tier_watch)
    SafetyWatchlistTier.HOSTILE -> stringResource(R.string.radar_watchlist_tier_hostile)
    SafetyWatchlistTier.BAN_ON_SIGHT -> stringResource(R.string.radar_watchlist_tier_ban_on_sight)
}

@Composable
internal fun SafetyWatchlistTierBadge(
    avatarId: UUID,
    tier: SafetyWatchlistTier,
    modifier: Modifier = Modifier,
) {
    val label = safetyWatchlistTierLabel(tier)
    val tone = when (tier) {
        SafetyWatchlistTier.WATCH -> StatusBadgeTone.WARNING
        SafetyWatchlistTier.HOSTILE -> StatusBadgeTone.ERROR
        SafetyWatchlistTier.BAN_ON_SIGHT -> StatusBadgeTone.ERROR
    }
    val icon = when (tier) {
        SafetyWatchlistTier.WATCH -> LinkpointIcons.Status.Warning
        SafetyWatchlistTier.HOSTILE -> LinkpointIcons.System.Security
        SafetyWatchlistTier.BAN_ON_SIGHT -> LinkpointIcons.Action.BlockBan
    }
    ThemedStatusBadge(
        label = label,
        icon = icon,
        tone = tone,
        stateDescriptionText = label,
        modifier = modifier.testTagForPersonId("radar_watchlist_tier_badge", avatarId),
    )
}

/**
 * Sticky bottom Bouncer Deck displayed while Bouncer Mode is active and at least one non-self
 * resident is selected in the radar list.
 */
@Composable
internal fun BouncerDeck(
    selectedCount: Int,
    isConnected: Boolean,
    canModerateParcelAvatars: Boolean,
    canModerateLand: Boolean,
    canManageEstate: Boolean,
    onClearSelection: () -> Unit,
    onActionRequested: (BouncerBatchAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = look,
                defaultHorizontal = density.screenPadding,
            ),
            vertical = density.compactSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("radar_bouncer_deck"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.radar_bouncer_selected_count, selectedCount),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("radar_bouncer_selected_count"),
                )
                ThemedButton(
                    onClick = onClearSelection,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("radar_bouncer_clear_btn"),
                ) {
                    Text(
                        text = stringResource(R.string.radar_bouncer_action_clear),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }

            ThemedButton(
                onClick = { onActionRequested(BouncerBatchAction.CONTAIN_AND_LOG) },
                variant = ThemedButtonVariant.PRIMARY,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("radar_bouncer_contain_btn"),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(vertical = 2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Security,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.radar_bouncer_action_contain_and_log, selectedCount),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(R.string.radar_bouncer_action_contain_subtitle),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                ThemedChip(
                    label = stringResource(R.string.radar_bouncer_action_freeze),
                    icon = LinkpointIcons.Action.ScrollFreeze,
                    accent = cs.error,
                    enabled = isConnected && canModerateParcelAvatars,
                    onClick = { onActionRequested(BouncerBatchAction.FREEZE) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("radar_bouncer_freeze_btn"),
                )
                ThemedChip(
                    label = stringResource(R.string.radar_bouncer_action_eject),
                    icon = LinkpointIcons.System.Logout,
                    accent = cs.error,
                    enabled = isConnected && canModerateParcelAvatars,
                    onClick = { onActionRequested(BouncerBatchAction.EJECT) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("radar_bouncer_eject_btn"),
                )
                ThemedChip(
                    label = stringResource(R.string.radar_bouncer_action_ban_24h),
                    icon = LinkpointIcons.Action.BlockBan,
                    accent = cs.error,
                    enabled = isConnected && canModerateLand,
                    onClick = { onActionRequested(BouncerBatchAction.PARCEL_BAN) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("radar_bouncer_parcel_ban_btn"),
                )
                if (canManageEstate) {
                    ThemedChip(
                        label = stringResource(R.string.radar_bouncer_action_estate_ban),
                        icon = LinkpointIcons.System.Moderation,
                        accent = cs.error,
                        enabled = isConnected,
                        onClick = { onActionRequested(BouncerBatchAction.ESTATE_BAN) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("radar_bouncer_estate_ban_btn"),
                    )
                }
            }
        }
    }
}

/**
 * Single consolidated confirmation dialog shown before any destructive Bouncer Mode batch
 * moderation or Contain & Log macro executes.
 */
@Composable
internal fun BouncerBatchConfirmSheet(
    pending: PendingBouncerBatchAction,
    isConnected: Boolean,
    canModerateParcelAvatars: Boolean,
    canModerateLand: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (parcelBanExpiryEpochSeconds: Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val count = pending.targets.size

    val showBanDurationPicker = pending.action == BouncerBatchAction.PARCEL_BAN ||
        (pending.action == BouncerBatchAction.CONTAIN_AND_LOG && isConnected && canModerateLand)
    var banDurationMode by rememberSaveable(pending.action) {
        mutableStateOf(ParcelBanDurationMode.TEMPORARY)
    }
    var banHoursText by rememberSaveable(pending.action) {
        mutableStateOf(PARCEL_BAN_DEFAULT_TEMPORARY_HOURS.toString())
    }
    val parsedBanHours = remember(banHoursText) { parseParcelBanHours(banHoursText) }
    val banDurationValid = !showBanDurationPicker ||
        banDurationMode == ParcelBanDurationMode.ALWAYS ||
        parsedBanHours != null

    val title = when (pending.action) {
        BouncerBatchAction.FREEZE -> stringResource(R.string.radar_bouncer_confirm_freeze_title, count)
        BouncerBatchAction.EJECT -> stringResource(R.string.radar_bouncer_confirm_eject_title, count)
        BouncerBatchAction.PARCEL_BAN -> stringResource(R.string.radar_bouncer_confirm_parcel_ban_title, count)
        BouncerBatchAction.ESTATE_BAN -> stringResource(R.string.radar_bouncer_confirm_estate_ban_title, count)
        BouncerBatchAction.CONTAIN_AND_LOG -> stringResource(R.string.radar_bouncer_confirm_contain_title, count)
    }

    val skippedNotices = buildList {
        when (pending.action) {
            BouncerBatchAction.FREEZE -> {
                if (!isConnected || !canModerateParcelAvatars) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_freeze))
                }
            }

            BouncerBatchAction.EJECT -> {
                if (!isConnected || !canModerateParcelAvatars) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_eject))
                }
            }

            BouncerBatchAction.PARCEL_BAN -> {
                if (!isConnected || !canModerateLand) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_parcel_ban))
                }
            }

            BouncerBatchAction.ESTATE_BAN -> {
                if (!isConnected || !canManageEstate) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_estate_ban))
                }
            }

            BouncerBatchAction.CONTAIN_AND_LOG -> {
                if (!isConnected) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_mute))
                }
                if (!isConnected || !canModerateParcelAvatars) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_eject))
                }
                if (!isConnected || !canModerateLand) {
                    add(stringResource(R.string.radar_bouncer_confirm_skipped_parcel_ban))
                }
            }
        }
    }

    val redactedName = stringResource(R.string.social_people_a_resident_fallback)

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val expiry = if (showBanDurationPicker) {
                        computeParcelBanExpiryEpochSeconds(
                            mode = banDurationMode,
                            hours = parsedBanHours ?: PARCEL_BAN_DEFAULT_TEMPORARY_HOURS,
                        )
                    } else {
                        0
                    }
                    onConfirm(expiry)
                },
                enabled = banDurationValid && count > 0,
                variant = ThemedButtonVariant.PRIMARY,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.error,
                    contentColor = cs.onError,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("radar_bouncer_confirm_btn"),
            ) {
                Text(stringResource(R.string.radar_bouncer_confirm_btn, count))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("radar_bouncer_cancel_btn"),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("radar_bouncer_confirm_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            if (pending.action == BouncerBatchAction.CONTAIN_AND_LOG) {
                Text(
                    text = stringResource(R.string.radar_bouncer_confirm_contain_summary),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            Text(
                text = stringResource(R.string.radar_bouncer_confirm_targets_header, count),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                modifier = Modifier.testTag("radar_bouncer_confirm_targets_list"),
            ) {
                pending.targets.forEach { target ->
                    val label = if (hideNames) {
                        redactedName
                    } else {
                        LocaleFormatters.isolateBidi(target.displayName.ifBlank { redactedName })
                    }
                    Text(
                        text = "• $label",
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (showBanDurationPicker) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .testTag("radar_bouncer_ban_duration_section"),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    ThemedRadioRow(
                        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_temporary),
                        selected = banDurationMode == ParcelBanDurationMode.TEMPORARY,
                        onClick = { banDurationMode = ParcelBanDurationMode.TEMPORARY },
                        modifier = Modifier.testTag("radar_bouncer_ban_mode_temporary"),
                    )
                    if (banDurationMode == ParcelBanDurationMode.TEMPORARY) {
                        ThemedFlowActionRow(horizontalSpacing = 6.dp, verticalSpacing = 6.dp) {
                            listOf(
                                1 to FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_preset_1h,
                                24 to FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_preset_24h,
                                168 to FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_preset_7d,
                            ).forEach { (hours, labelRes) ->
                                ThemedChip(
                                    label = stringResource(labelRes),
                                    checked = parsedBanHours == hours,
                                    onClick = { banHoursText = hours.toString() },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("radar_bouncer_ban_preset_${hours}h"),
                                )
                            }
                        }
                        ThemedTextField(
                            value = banHoursText,
                            onValueChange = { raw ->
                                banHoursText = raw.filter { it.isDigit() }.take(5)
                            },
                            label = {
                                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_hours_label))
                            },
                            isError = parsedBanHours == null,
                            errorMessage = if (parsedBanHours == null) {
                                stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_hours_invalid)
                            } else {
                                null
                            },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("radar_bouncer_ban_hours_input"),
                        )
                    }
                    ThemedRadioRow(
                        title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_ban_duration_always),
                        selected = banDurationMode == ParcelBanDurationMode.ALWAYS,
                        onClick = { banDurationMode = ParcelBanDurationMode.ALWAYS },
                        modifier = Modifier.testTag("radar_bouncer_ban_mode_always"),
                    )
                }
            }

            if (skippedNotices.isNotEmpty()) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    modifier = Modifier.testTag("radar_bouncer_confirm_skipped"),
                ) {
                    Text(
                        text = stringResource(R.string.radar_bouncer_confirm_skipped_header),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.error,
                    )
                    skippedNotices.forEach { notice ->
                        Text(
                            text = "• $notice",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun RadarWatchlistFilterChip(
    nearbyWatchlistCount: Int,
    hideNames: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val watchlistLabel = if (nearbyWatchlistCount > 0 && !hideNames) {
        stringResource(R.string.radar_filter_watchlist_count, nearbyWatchlistCount)
    } else {
        stringResource(R.string.radar_filter_watchlist)
    }
    ThemedChip(
        label = watchlistLabel,
        icon = LinkpointIcons.System.Security,
        checked = selected,
        enabled = !hideNames,
        accent = MaterialTheme.colorScheme.error,
        onClick = onToggle,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("radar_filter_watchlist"),
    )
}

@Composable
internal fun RadarBouncerModeChip(
    uiState: RadarUiState,
) {
    with(uiState) {
        ThemedChip(
            label = stringResource(
                if (bouncerMode) R.string.radar_bouncer_mode_active else R.string.radar_bouncer_mode_toggle,
            ),
            icon = LinkpointIcons.System.Moderation,
            checked = bouncerMode,
            accent = MaterialTheme.colorScheme.error,
            onClick = {
                bouncerMode = !bouncerMode
                selectedBouncerIds = emptySet()
                pendingBouncerAction = null
                if (bouncerMode) {
                    conferenceSelectMode = false
                    selectedConferenceIds = emptySet()
                    selectedAvatarId = null
                    moderationAvatarId = null
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("radar_bouncer_mode_toggle"),
        )
    }
}

@Composable
internal fun RadarBouncerConfirmHost(
    host: ViewerHost,
    uiState: RadarUiState,
    nearby: List<NearbyAvatar>,
    isConnected: Boolean,
    canModerateParcelAvatars: Boolean,
    canModerateLand: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
) {
    val uiScope = rememberCoroutineScope()
    with(uiState) {
        LaunchedEffect(nearby, host.session.selfId) {
            val validIds = nearby.asSequence()
                .map { it.id }
                .filter { it != host.session.selfId }
                .toHashSet()
            if (selectedBouncerIds.any { it !in validIds }) {
                selectedBouncerIds = selectedBouncerIds.filterTo(LinkedHashSet()) { it in validIds }
            }
        }
        pendingBouncerAction?.let { pending ->
            BouncerBatchConfirmSheet(
                pending = pending,
                isConnected = isConnected,
                canModerateParcelAvatars = canModerateParcelAvatars,
                canModerateLand = canModerateLand,
                canManageEstate = canManageEstate,
                hideNames = hideNames,
                onDismiss = { pendingBouncerAction = null },
                onConfirm = { expiryEpochSeconds ->
                    pendingBouncerAction = null
                    selectedBouncerIds = emptySet()
                    val _ = uiScope.launch {
                        val _ = host.executeBouncerBatchAction(
                            action = pending.action,
                            targets = pending.targets,
                            parcelBanExpiryEpochSeconds = expiryEpochSeconds,
                            isConnected = isConnected,
                            canModerateParcelAvatars = canModerateParcelAvatars,
                            canModerateLand = canModerateLand,
                            canManageEstate = canManageEstate,
                        )
                    }
                },
            )
        }
    }
}

@Composable
internal fun RadarBouncerDeckSlot(
    host: ViewerHost,
    uiState: RadarUiState,
    nearby: List<NearbyAvatar>,
    contactSetState: ContactSetState,
    mutedIds: Set<UUID>,
    isConnected: Boolean,
    canModerateParcelAvatars: Boolean,
    canModerateLand: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
) {
    with(uiState) {
        if (!bouncerMode || selectedBouncerIds.isEmpty()) return
        val bouncerTargets = remember(selectedBouncerIds, nearby, contactSetState, mutedIds, hideNames, host.session.selfId) {
            nearby.asSequence()
                .filter { it.id in selectedBouncerIds && it.id != host.session.selfId }
                .map { av ->
                    val resolved = ContactSets.resolve(contactSetState, av.id, isBlocked = av.id in mutedIds)
                    val displayName = if (hideNames) "" else resolved.alias?.takeIf { it.isNotBlank() } ?: av.name.orEmpty()
                    BouncerBatchTarget(
                        avatarId = av.id,
                        displayName = displayName,
                        entryName = av.name.orEmpty(),
                        avatar = av,
                    )
                }
                .toList()
        }
        if (bouncerTargets.isNotEmpty()) {
            BouncerDeck(
                selectedCount = bouncerTargets.size,
                isConnected = isConnected,
                canModerateParcelAvatars = canModerateParcelAvatars,
                canModerateLand = canModerateLand,
                canManageEstate = canManageEstate,
                onClearSelection = { selectedBouncerIds = emptySet() },
                onActionRequested = { action ->
                    pendingBouncerAction = PendingBouncerBatchAction(
                        action = action,
                        targets = bouncerTargets,
                    )
                },
            )
        }
    }
}
