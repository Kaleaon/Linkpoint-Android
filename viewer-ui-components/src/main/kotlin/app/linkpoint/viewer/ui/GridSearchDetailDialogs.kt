package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.EventDirectoryInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.ParcelDirectoryInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val EVENT_DETAIL_DIALOG_MAX_PRIMARY_FOOTER_ACTIONS = 2
val EVENT_DETAIL_DIALOG_PRIMARY_FOOTER_ACTIONS = listOf("teleport", "remindMe")
val EVENT_DETAIL_DIALOG_OVERFLOW_ACTIONS = listOf(
    "createLandmark",
    "saveToCalendar",
    "showOnMap",
    "hostProfile",
)

@Composable
fun GridSearchPlaceDetailDialog(
    info: ParcelDirectoryInfo,
    parcelFallbackLabel: String,
    isConnected: Boolean,
    onOpenOwnerProfile: () -> Unit,
    onShowOnMap: () -> Unit,
    onTeleport: () -> Unit,
    onDismiss: () -> Unit,
) {
    val regionText = info.simName.ifBlank {
        stringResource(
            ViewerResourceBridge.stringResByName("commerce_grid_search_region_coords", "Region %1\$s, %2\$s"),
            LocaleFormatters.formatInteger(info.gridX),
            LocaleFormatters.formatInteger(info.gridY),
        )
    }
    val coordsText = LocaleFormatters.isolateLtr(
        "(${LocaleFormatters.formatInteger(info.localX.toInt())}, " +
            "${LocaleFormatters.formatInteger(info.localY.toInt())}, " +
            "${LocaleFormatters.formatInteger(info.localZ.toInt())})",
    )
    val trafficText = stringResource(
        ViewerResourceBridge.stringResByName("commerce_grid_search_traffic", "Traffic: %1\$s"),
        LocaleFormatters.formatInteger(info.dwell.roundToInt()),
    )
    ThemedDialog(
        title = info.name.ifBlank { parcelFallbackLabel },
        subtitle = listOf(
            "${LocaleFormatters.isolateBidi(regionText)} $coordsText",
            info.maturityLabel,
            trafficText,
        ).joinToString(" · "),
        onDismissRequest = onDismiss,
        maxWidth = 520.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("grid_search_place_dialog"),
        dismissButton = {
            if (info.ownerId != Messages.NULL_UUID) {
                ThemedButton(
                    onClick = onOpenOwnerProfile,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_place_owner_profile"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_owner_profile", "Owner Profile")))
                }
            }
            ThemedButton(
                onClick = onShowOnMap,
                enabled = info.simName.isNotBlank(),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_place_show_on_map"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_show_on_map", "Show on Map")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onTeleport,
                enabled = isConnected && (info.regionHandle != 0L || info.simName.isNotBlank()),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_place_teleport"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_teleport", "Teleport")))
            }
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = info.description.ifBlank { stringResource(UiComponentsR.string.commerce_grid_search_no_description) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val areaMeta = if (info.actualArea > 0) {
                stringResource(
                    ViewerResourceBridge.stringResByName("commerce_grid_search_meta_area", "Area: %1\$s m²"),
                    LocaleFormatters.formatInteger(info.actualArea),
                )
            } else {
                null
            }
            val saleMeta = if (info.salePrice > 0) {
                stringResource(
                    UiComponentsR.string.commerce_grid_search_meta_for_sale,
                    LocaleFormatters.formatLinden(info.salePrice, template = "L$%s"),
                )
            } else {
                null
            }
            val auctionMeta = if (info.auctionId > 0) {
                stringResource(
                    UiComponentsR.string.commerce_grid_search_meta_auction,
                    LocaleFormatters.formatInteger(info.auctionId),
                )
            } else {
                null
            }
            val meta = listOfNotNull(areaMeta, saleMeta, auctionMeta)
            if (meta.isNotEmpty()) {
                Text(
                    text = meta.joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun GridSearchEventDetailDialog(
    info: EventDirectoryInfo,
    ownerId: UUID,
    hasEventDraft: Boolean,
    hasExistingReminder: Boolean,
    isConnected: Boolean,
    onSaveCalendar: () -> Unit,
    onRemindMe: () -> Unit,
    onOpenHostProfile: () -> Unit,
    onShowOnMap: () -> Unit,
    onTeleport: () -> Unit,
    onDismiss: () -> Unit,
    isExportingCalendar: Boolean = false,
    exportErrorBanner: (@Composable () -> Unit)? = null,
    isReminderGridSynced: Boolean = false,
    reminderLeadTimeMinutes: Int? = null,
    landmarkFeedback: String? = null,
    landmarkFeedbackIsError: Boolean = false,
    onCreateLandmark: (() -> Unit)? = null,
) {
    val isReminderActive = hasExistingReminder || isReminderGridSynced
    val durationText = if (info.durationMinutes > 0L) {
        stringResource(
            UiComponentsR.string.commerce_grid_search_duration_minutes,
            LocaleFormatters.formatInteger(info.durationMinutes),
        )
    } else {
        null
    }
    var moreMenuExpanded by remember(info.eventId) { mutableStateOf(false) }
    ThemedDialog(
        title = info.name.ifBlank {
            stringResource(
                UiComponentsR.string.commerce_grid_search_fallback_event,
                LocaleFormatters.formatInteger(info.eventId),
            )
        },
        subtitle = listOfNotNull(
            info.category.takeIf { it.isNotBlank() },
            info.date.takeIf { it.isNotBlank() },
            durationText,
            info.maturityLabel,
        ).joinToString(" · "),
        onDismissRequest = onDismiss,
        maxWidth = 520.dp,
        scrollableBody = false,
        modifier = Modifier.testTag("grid_search_event_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onRemindMe,
                enabled = hasEventDraft,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_event_remind_me"),
                variant = if (isReminderActive) {
                    ThemedButtonVariant.TONAL
                } else {
                    ThemedButtonVariant.OUTLINED
                },
            ) {
                Text(
                    stringResource(
                        if (isReminderActive) {
                            ViewerResourceBridge.stringResByName("event_action_reminder_set", "Reminder Set")
                        } else {
                            ViewerResourceBridge.stringResByName("event_action_remind_me", "Remind Me")
                        },
                    ),
                )
            }
            Box {
                ThemedIconButton(
                    onClick = { moreMenuExpanded = true },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("grid_search_event_more_actions"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.MoreVertical,
                        contentDescription = stringResource(UiComponentsR.string.outfits_action_more),
                    )
                }
                ThemedDropdownMenu(
                    expanded = moreMenuExpanded,
                    onDismissRequest = { moreMenuExpanded = false },
                    modifier = Modifier.testTag("grid_search_event_more_menu"),
                ) {
                    if (onCreateLandmark != null) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(UiComponentsR.string.commerce_grid_search_create_landmark)) },
                            leadingIcon = {
                                Icon(LinkpointIcons.World.LocationPlace, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            enabled = isConnected && info.eventId > 0L,
                            onClick = {
                                moreMenuExpanded = false
                                onCreateLandmark()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_create_landmark"),
                        )
                    }
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    ViewerResourceBridge.stringResByName("event_action_save_to_calendar", "Save to Calendar"),
                                ),
                            )
                        },
                        leadingIcon = {
                            Icon(LinkpointIcons.World.Calendar, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = hasEventDraft && !isExportingCalendar,
                        onClick = {
                            moreMenuExpanded = false
                            onSaveCalendar()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_save_calendar"),
                    )
                    ThemedDropdownMenuItem(
                        text = {
                            Text(
                                stringResource(
                                    ViewerResourceBridge.stringResByName("commerce_grid_search_show_on_map", "Show on Map"),
                                ),
                            )
                        },
                        leadingIcon = {
                            Icon(LinkpointIcons.World.TargetCrosshair, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        enabled = info.simName.isNotBlank(),
                        onClick = {
                            moreMenuExpanded = false
                            onShowOnMap()
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_event_show_on_map"),
                    )
                    if (ownerId != Messages.NULL_UUID) {
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(
                                        ViewerResourceBridge.stringResByName("commerce_grid_search_host_profile", "Host Profile"),
                                    ),
                                )
                            },
                            leadingIcon = {
                                Icon(LinkpointIcons.Avatar.Profile, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                moreMenuExpanded = false
                                onOpenHostProfile()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_search_event_host_profile"),
                        )
                    }
                }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onTeleport,
                enabled = isConnected && (info.regionHandle != 0L || info.simName.isNotBlank()),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("grid_search_event_teleport"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_teleport", "Teleport")))
            }
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            exportErrorBanner?.invoke()
            Text(
                text = info.description.ifBlank { stringResource(UiComponentsR.string.commerce_grid_search_no_description) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val eventRegionText = info.simName.ifBlank {
                stringResource(
                    ViewerResourceBridge.stringResByName("commerce_grid_search_region_coords", "Region %1\$s, %2\$s"),
                    LocaleFormatters.formatInteger(info.gridX),
                    LocaleFormatters.formatInteger(info.gridY),
                )
            }
            val eventCoordsText = LocaleFormatters.isolateLtr(
                "(${LocaleFormatters.formatInteger(info.localX.toInt())}, " +
                    "${LocaleFormatters.formatInteger(info.localY.toInt())}, " +
                    "${LocaleFormatters.formatInteger(info.localZ.toInt())})",
            )
            val coverMeta = if (info.cover > 0L) {
                stringResource(
                    UiComponentsR.string.commerce_grid_search_meta_cover,
                    LocaleFormatters.formatLinden(info.amount.toInt(), template = "L$%s"),
                )
            } else {
                null
            }
            val hostMeta = if (info.creator.isNotBlank()) {
                stringResource(
                    UiComponentsR.string.commerce_grid_search_meta_host,
                    LocaleFormatters.isolateBidi(info.creator),
                )
            } else {
                null
            }
            val locationLabel = listOfNotNull(
                "${LocaleFormatters.isolateBidi(eventRegionText)} $eventCoordsText",
                coverMeta,
                hostMeta,
            ).joinToString(" · ")
            Text(
                text = locationLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (isReminderActive) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("grid_search_event_sync_status"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.itemSpacing),
                ) {
                    if (isReminderGridSynced) {
                        Icon(
                            imageVector = LinkpointIcons.Status.CloudSynced,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    val statusText = when {
                        isReminderGridSynced && reminderLeadTimeMinutes != null -> stringResource(
                            UiComponentsR.string.commerce_grid_search_reminder_synced_status,
                            reminderLeadTimeMinutes,
                        )

                        isReminderGridSynced -> stringResource(
                            UiComponentsR.string.commerce_grid_search_reminder_synced_short,
                        )

                        reminderLeadTimeMinutes != null -> stringResource(
                            UiComponentsR.string.commerce_grid_search_reminder_local_status,
                            reminderLeadTimeMinutes,
                        )

                        else -> stringResource(
                            ViewerResourceBridge.stringResByName("event_action_reminder_set", "Reminder Set"),
                        )
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (!landmarkFeedback.isNullOrBlank()) {
                Text(
                    text = landmarkFeedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (landmarkFeedbackIsError) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    modifier = Modifier.testTag("grid_search_event_landmark_feedback"),
                )
            } else if (!isConnected && onCreateLandmark != null) {
                Text(
                    text = stringResource(UiComponentsR.string.commerce_grid_search_landmark_offline_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("grid_search_event_landmark_offline_hint"),
                )
            }
        }
    }
}

@Composable
fun GridSearchGroupDetailDialog(
    profile: GroupProfile,
    isMember: Boolean,
    needsFeeConfirmation: Boolean,
    isConnected: Boolean,
    groupJoinController: GroupJoinController,
    onOpenFounderProfile: () -> Unit,
    onActivateTag: () -> Unit,
    onStartGroupChat: () -> Unit,
    onDispatchJoin: () -> Unit,
    onDismiss: () -> Unit,
    canSetGroup: Boolean = true,
) {
    val membersCountText = pluralStringResource(
        ViewerResourceBridge.pluralResByName("commerce_grid_search_members_count", "%1\$s member", "%1\$s members"),
        profile.memberCount,
        LocaleFormatters.formatInteger(profile.memberCount),
    )
    val rolesCountText = pluralStringResource(
        UiComponentsR.plurals.commerce_grid_search_roles_count,
        profile.roleCount,
        LocaleFormatters.formatInteger(profile.roleCount),
    )
    val enrollmentText = stringResource(
        if (profile.openEnrollment) {
            UiComponentsR.string.commerce_grid_search_open_enrollment
        } else {
            UiComponentsR.string.commerce_grid_search_invite_only
        },
    )
    val feeText = if (profile.membershipFee > 0) {
        stringResource(
            UiComponentsR.string.commerce_grid_search_meta_fee,
            LocaleFormatters.formatLinden(profile.membershipFee, template = "L$%s"),
        )
    } else {
        stringResource(UiComponentsR.string.commerce_grid_search_meta_free)
    }
    ThemedDialog(
        title = profile.name.ifBlank { stringResource(UiComponentsR.string.commerce_grid_search_fallback_group) },
        subtitle = listOf(membersCountText, rolesCountText, enrollmentText, feeText).joinToString(" · "),
        onDismissRequest = onDismiss,
        maxWidth = 520.dp,
        scrollableBody = false,
        modifier = Modifier.testTag("grid_search_group_dialog"),
        dismissButton = if (profile.founderId != Messages.NULL_UUID || isMember) {
            {
                if (profile.founderId != Messages.NULL_UUID) {
                    ThemedButton(
                        onClick = onOpenFounderProfile,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_group_founder_profile"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_owner_profile", "Owner Profile")))
                    }
                }
                if (isMember) {
                    ThemedButton(
                        enabled = isConnected && canSetGroup,
                        onClick = onActivateTag,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("grid_search_group_activate"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        if (!canSetGroup) {
                            Icon(
                                imageVector = LinkpointIcons.System.Locked,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                        }
                        Text(stringResource(UiComponentsR.string.commerce_grid_search_activate_tag))
                    }
                }
            }
        } else {
            null
        },
        confirmButton = {
            if (isMember) {
                ThemedButton(
                    enabled = isConnected,
                    onClick = onStartGroupChat,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_group_chat"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_group_chat", "Group Chat")))
                }
            } else if (profile.openEnrollment) {
                GroupJoinActionButtons(
                    profile = profile,
                    isMember = isMember,
                    isConnected = isConnected,
                    controller = groupJoinController,
                    onDispatchJoin = onDispatchJoin,
                    joinTestTag = "grid_search_group_join",
                    confirmTestTag = "grid_search_group_join_confirm",
                    requireConnectedToEnable = true,
                )
            } else {
                ThemedButton(
                    onClick = {},
                    enabled = false,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("grid_search_group_invite_only"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(UiComponentsR.string.commerce_grid_search_invite_only))
                }
            }
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = profile.charter.ifBlank { stringResource(UiComponentsR.string.commerce_grid_search_no_group_charter) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (isMember && !canSetGroup) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("grid_search_group_rlva_lock"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("social_rlva_group_locked_notice", "Active group and title are locked by RLVa")),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
            if (needsFeeConfirmation) {
                GroupJoinFeeConfirmationNotice(profile = profile)
            }
        }
    }
}
