package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Computes live object counts per tracked [TenantLeaseRecord.id] using the currently loaded
 * parcel's [objectOwners] without any background simulator polling. Only leases matching
 * [currentParcel] (by UUID or parcel+region name) are populated.
 */
fun computeLiveTenantPrimCounts(
    leases: List<TenantLeaseRecord>,
    currentParcel: ParcelInfo?,
    currentRegionName: String,
    objectOwners: List<ParcelObjectOwner>,
): Map<String, Int> {
    if (currentParcel == null || leases.isEmpty() || objectOwners.isEmpty()) return emptyMap()
    val zeroUuid = UUID(0L, 0L)
    val parcelId = currentParcel.parcelId?.takeUnless { it == zeroUuid }
    val parcelName = currentParcel.name.trim()
    val regionName = currentRegionName.trim()
    val result = LinkedHashMap<String, Int>()
    for (lease in leases) {
        val onTrackedParcel = when {
            parcelId != null && lease.parcelId != null -> lease.parcelId == parcelId

            parcelName.isNotEmpty() && lease.parcelName.isNotBlank() ->
                lease.parcelName.equals(parcelName, ignoreCase = true) &&
                    (regionName.isEmpty() || lease.regionName.isBlank() || lease.regionName.equals(regionName, ignoreCase = true))

            else -> false
        }
        if (!onTrackedParcel) continue
        val tenantId = lease.tenantId?.takeUnless { it == zeroUuid }
        val tenantName = lease.tenantName.trim()
        val matchedOwners = if (tenantId != null) {
            objectOwners.filter { it.ownerId == tenantId }
        } else if (tenantName.isNotEmpty()) {
            objectOwners.filter { it.name.equals(tenantName, ignoreCase = true) }
        } else {
            emptyList()
        }
        if (matchedOwners.isNotEmpty()) {
            result[lease.id] = matchedOwners.sumOf { it.count.coerceAtLeast(0) }
        }
    }
    return result
}

@Composable
internal fun tenantLeaseStatusLabel(status: TenantLeaseStatus): String = when (status) {
    TenantLeaseStatus.ACTIVE -> stringResource(FeatureWorldToolsR.string.land_watchdog_tenant_status_active)
    TenantLeaseStatus.EXPIRING_SOON -> stringResource(FeatureWorldToolsR.string.land_watchdog_tenant_status_expiring)
    TenantLeaseStatus.GRACE_PERIOD -> stringResource(FeatureWorldToolsR.string.land_watchdog_tenant_status_grace)
    TenantLeaseStatus.OVERDUE -> stringResource(FeatureWorldToolsR.string.land_watchdog_tenant_status_overdue)
}

internal fun tenantLeaseStatusTone(status: TenantLeaseStatus): StatusBadgeTone = when (status) {
    TenantLeaseStatus.ACTIVE -> StatusBadgeTone.POSITIVE
    TenantLeaseStatus.EXPIRING_SOON -> StatusBadgeTone.WARNING
    TenantLeaseStatus.GRACE_PERIOD -> StatusBadgeTone.WARNING
    TenantLeaseStatus.OVERDUE -> StatusBadgeTone.ERROR
}

@Composable
internal fun TenantLeaseCard(
    lease: TenantLeaseRecord,
    nowMs: Long,
    livePrimCount: Int?,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTeleport: () -> Unit,
    onSendRenewalIm: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val status = lease.statusAt(nowMs)
    val statusLabel = tenantLeaseStatusLabel(status)
    val statusTone = tenantLeaseStatusTone(status)
    val primCap = lease.primCap
    val isPrimOverCap = livePrimCount != null && primCap != null && livePrimCount > primCap
    val isAlertBorder = status == TenantLeaseStatus.OVERDUE || status == TenantLeaseStatus.GRACE_PERIOD || isPrimOverCap
    val countdownLabel = when (status) {
        TenantLeaseStatus.GRACE_PERIOD -> stringResource(
            FeatureWorldToolsR.string.land_watchdog_tenant_grace_countdown,
            formatReminderCountdownLabel(startTimeUtcMs = lease.graceExpiryUtcMs, nowMs = nowMs),
        )

        TenantLeaseStatus.OVERDUE -> statusLabel

        TenantLeaseStatus.ACTIVE, TenantLeaseStatus.EXPIRING_SOON -> formatReminderCountdownLabel(
            startTimeUtcMs = lease.paidThroughUtcMs,
            nowMs = nowMs,
        )
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        borderColor = if (isAlertBorder) cs.error else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("tenant_lease_card_${lease.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val tenantName = lease.displayTenantName()
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = tenantName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("tenant_lease_name_${lease.id}"),
                )
                ThemedStatusBadge(
                    label = statusLabel,
                    icon = if (status == TenantLeaseStatus.OVERDUE || status == TenantLeaseStatus.GRACE_PERIOD) {
                        LinkpointIcons.Status.Warning
                    } else {
                        null
                    },
                    tone = statusTone,
                    surface = contentCs.surfaceContainerLow,
                    modifier = Modifier.testTag("tenant_lease_status_${lease.id}"),
                )
                Text(
                    text = countdownLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (status == TenantLeaseStatus.OVERDUE || status == TenantLeaseStatus.GRACE_PERIOD) {
                        contentCs.error
                    } else {
                        contentCs.primary
                    },
                    modifier = Modifier.testTag("tenant_lease_countdown_${lease.id}"),
                )
            }
            val parcelLine = buildString {
                val parcel = lease.parcelName.trim()
                val region = lease.regionName.trim()
                if (parcel.isNotEmpty()) append(parcel)
                if (region.isNotEmpty()) {
                    if (isNotEmpty()) append(" · ")
                    append(region)
                }
            }
            if (parcelLine.isNotEmpty()) {
                Text(
                    text = parcelLine,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.land_watchdog_tenant_meta,
                    LocaleFormatters.formatInteger(lease.rentAmountLinden),
                    lease.billingCycleDays,
                    lease.gracePeriodDays,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            if (isPrimOverCap) {
                ThemedStatusBadge(
                    label = stringResource(
                        FeatureWorldToolsR.string.land_watchdog_tenant_prim_overage,
                        LocaleFormatters.formatInteger(livePrimCount),
                        LocaleFormatters.formatInteger(primCap),
                    ),
                    icon = LinkpointIcons.Status.Warning,
                    tone = StatusBadgeTone.ERROR,
                    surface = contentCs.surfaceContainerLow,
                    modifier = Modifier.testTag("tenant_lease_prim_overage_${lease.id}"),
                )
            } else if (livePrimCount != null && primCap != null) {
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.land_watchdog_tenant_prim_live,
                        LocaleFormatters.formatInteger(livePrimCount),
                        LocaleFormatters.formatInteger(primCap),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("tenant_lease_prim_live_${lease.id}"),
                )
            } else if (primCap != null) {
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.land_watchdog_tenant_prim_cap_meta,
                        LocaleFormatters.formatInteger(primCap),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (lease.tenantId != null) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.land_watchdog_tenant_action_renewal_im),
                        icon = LinkpointIcons.Comms.Chat,
                        contentDescription = stringResource(
                            FeatureWorldToolsR.string.land_watchdog_tenant_action_renewal_im_cd,
                            tenantName,
                        ),
                        labelMaxLines = 2,
                        onClick = onSendRenewalIm,
                        modifier = Modifier.testTag("tenant_lease_renewal_im_${lease.id}"),
                    )
                }
                if (lease.slurl.isNotBlank()) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_teleport),
                        icon = LinkpointIcons.World.LocationPlace,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_teleport_cd"), tenantName),
                        labelMaxLines = 2,
                        onClick = onTeleport,
                        modifier = Modifier.testTag("tenant_lease_teleport_${lease.id}"),
                    )
                }
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_edit),
                    icon = LinkpointIcons.Action.Edit,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_edit_cd"), tenantName),
                    labelMaxLines = 2,
                    onClick = onEdit,
                    modifier = Modifier.testTag("tenant_lease_edit_${lease.id}"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_delete),
                    icon = LinkpointIcons.Action.Trash,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_delete_cd"), tenantName),
                    labelMaxLines = 2,
                    onClick = onDelete,
                    modifier = Modifier.testTag("tenant_lease_delete_${lease.id}"),
                )
            }
        }
    }
}

@Composable
internal fun RentLeaseCard(
    lease: RentLeaseRecord,
    nowMs: Long,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTeleport: () -> Unit,
    onExportCalendar: () -> Unit,
    isExportingCalendar: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val countdown = formatReminderCountdownLabel(startTimeUtcMs = lease.expiryTimeUtcMs, nowMs = nowMs)
    val localExpiry = formatEventLocalDateTime(lease.expiryTimeUtcMs)
    val isUrgent = lease.expiryTimeUtcMs - nowMs <= 24L * 60L * 60_000L

    ThemedAccordionBodyContainer(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        borderColor = if (isUrgent) cs.error else null,
        boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.listSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rent_lease_card_${lease.id}"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val leaseTitle = lease.displayTitle()
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = leaseTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("rent_lease_title_${lease.id}"),
                )
                if (isUrgent) {
                    ThemedStatusBadge(
                        label = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_urgent_badge")),
                        icon = LinkpointIcons.Status.Warning,
                        tone = StatusBadgeTone.ERROR,
                        surface = contentCs.surfaceContainerLow,
                        modifier = Modifier.testTag("rent_lease_urgent_badge_${lease.id}"),
                    )
                }
                Text(
                    text = countdown,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isUrgent) contentCs.error else contentCs.primary,
                    modifier = Modifier.testTag("rent_lease_countdown_${lease.id}"),
                )
            }
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.land_watchdog_lease_meta,
                    localExpiry,
                    lease.cycleDurationDays,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            if (lease.slurl.isNotBlank()) {
                Text(
                    text = lease.slurl,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                if (lease.slurl.isNotBlank()) {
                    ThemedChip(
                        label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_teleport),
                        icon = LinkpointIcons.World.LocationPlace,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_teleport_cd"), leaseTitle),
                        labelMaxLines = 2,
                        onClick = onTeleport,
                        modifier = Modifier.testTag("rent_lease_teleport_${lease.id}"),
                    )
                }
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_calendar),
                    icon = LinkpointIcons.World.Event,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_calendar_cd"), leaseTitle),
                    labelMaxLines = 2,
                    enabled = !isExportingCalendar,
                    onClick = onExportCalendar,
                    modifier = Modifier.testTag("rent_lease_calendar_${lease.id}"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_edit),
                    icon = LinkpointIcons.Action.Edit,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_edit_cd"), leaseTitle),
                    labelMaxLines = 2,
                    onClick = onEdit,
                    modifier = Modifier.testTag("rent_lease_edit_${lease.id}"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_action_delete),
                    icon = LinkpointIcons.Action.Trash,
                    active = true,
                    accent = contentCs.error,
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_action_delete_cd"), leaseTitle),
                    labelMaxLines = 2,
                    onClick = onDelete,
                    modifier = Modifier.testTag("rent_lease_delete_${lease.id}"),
                )
            }
        }
    }
}

fun ViewerHost.openGroupLandAndMoney(groupId: UUID) {
    val stamp = requestAppNavigation(tab = "MORE", moreScreen = "GROUPS")
    pendingGroupLandNavigation.value = stamp to groupId
}

internal fun ViewerHost.consumeGroupLandNavigation(requestId: Long) {
    if (pendingGroupLandNavigation.value?.first == requestId) {
        pendingGroupLandNavigation.value = null
    }
}

fun ViewerHost.openGroupNotices(groupId: UUID) {
    val stamp = requestAppNavigation(tab = "MORE", moreScreen = "GROUPS")
    pendingGroupNoticesNavigation.value = stamp to groupId
}

fun ViewerHost.consumeGroupNoticesNavigation(requestId: Long) {
    if (pendingGroupNoticesNavigation.value?.first == requestId) {
        pendingGroupNoticesNavigation.value = null
    }
}

internal fun ViewerHost.openParcelAdminFromWatchdog() {
    val _ = requestAppNavigation(tab = "MORE", moreScreen = "PARCEL")
}

@Composable
fun rememberPendingGroupLandTab(
    host: ViewerHost,
    groups: List<GroupInfo>,
    activeSubView: String,
    selectedGroup: GroupInfo?,
    onSelectGroup: (GroupInfo) -> Unit,
): GroupDetailTab {
    var pendingTab by remember { mutableStateOf<GroupDetailTab?>(null) }
    val pendingGroupLandNav by host.pendingGroupLandNavigation.collectAsStateWithLifecycle()
    val pendingGroupNoticesNav by host.pendingGroupNoticesNavigation.collectAsStateWithLifecycle()
    LaunchedEffect(pendingGroupLandNav, groups) {
        val request = pendingGroupLandNav ?: return@LaunchedEffect
        val target = groups.firstOrNull { it.id == request.second } ?: return@LaunchedEffect
        if (activeSubView != "groups") {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")
        }
        onSelectGroup(target)
        pendingTab = GroupDetailTab.LAND_AND_MONEY
        host.consumeGroupLandNavigation(request.first)
    }
    LaunchedEffect(pendingGroupNoticesNav, groups) {
        val request = pendingGroupNoticesNav ?: return@LaunchedEffect
        val target = groups.firstOrNull { it.id == request.second } ?: return@LaunchedEffect
        if (activeSubView != "groups") {
            host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")
        }
        onSelectGroup(target)
        pendingTab = GroupDetailTab.NOTICES
        host.consumeGroupNoticesNavigation(request.first)
    }
    LaunchedEffect(selectedGroup) {
        if (selectedGroup == null) {
            pendingTab = null
        }
    }
    return pendingTab ?: GroupDetailTab.OVERVIEW
}
