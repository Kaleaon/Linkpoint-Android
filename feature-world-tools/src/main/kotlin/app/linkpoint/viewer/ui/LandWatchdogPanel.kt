package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.calendar.ReminderLeadTime
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.land.LandQuotaAlert
import app.linkpoint.viewer.land.LandWatchdogTimeFormat
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDateTimePickerRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.requestFocusSafely
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Dismissible top-center HUD warning chip rendered when parcel prim usage reaches 90%
 * or a group's available land tier drops below zero.
 */
@Composable
fun LandQuotaHudChip(
    alert: LandQuotaAlert,
    onOpenTarget: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val headline = when (alert) {
        is LandQuotaAlert.ParcelPrimQuota -> stringResource(
            FeatureWorldToolsR.string.land_watchdog_hud_prim_title,
            alert.usagePercent,
            alert.totalPrims,
            alert.maxPrims,
        )

        is LandQuotaAlert.GroupTierDeficit -> stringResource(
            FeatureWorldToolsR.string.land_watchdog_hud_tier_title,
            alert.groupName.ifBlank { stringResource(FeatureWorldToolsR.string.land_watchdog_group_fallback) },
            alert.availableLandSqm,
        )
    }
    val subtitle = when (alert) {
        is LandQuotaAlert.ParcelPrimQuota -> if (alert.otherCleanTimeMinutes > 0) {
            stringResource(
                FeatureWorldToolsR.string.land_watchdog_hud_prim_autoreturn,
                alert.parcelName.ifBlank { stringResource(FeatureWorldToolsR.string.land_watchdog_parcel_fallback) },
                alert.otherCleanTimeMinutes,
            )
        } else {
            alert.parcelName.ifBlank { stringResource(FeatureWorldToolsR.string.land_watchdog_parcel_fallback) }
        }

        is LandQuotaAlert.GroupTierDeficit -> stringResource(
            FeatureWorldToolsR.string.land_watchdog_hud_tier_subtitle,
            alert.totalLandInUseSqm,
            alert.totalContributedSqm,
        )
    }
    val actionLabel = when (alert) {
        is LandQuotaAlert.ParcelPrimQuota -> stringResource(FeatureWorldToolsR.string.land_watchdog_hud_open_parcel)
        is LandQuotaAlert.GroupTierDeficit -> stringResource(FeatureWorldToolsR.string.land_watchdog_hud_open_group_land)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        shape = LocalLinkpointLook.current.cardShape,
        containerColor = cs.errorContainer,
        borderColor = cs.error,
        modifier = modifier
            .fillMaxWidth()
            .testTag("land_quota_hud_chip"),
    ) {
        val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .linkpointAssertiveAlert(mergeDescendants = true)
                    .testTag("land_quota_hud_alert_message"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = cs.onErrorContainer,
                    modifier = Modifier.size(18.dp),
                )
                Column {
                    Text(
                        text = headline,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onErrorContainer,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onErrorContainer,
                    )
                }
            }
            ThemedButton(
                onClick = onOpenTarget,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("land_quota_hud_open_button"),
            ) {
                Text(actionLabel)
            }
            ThemedIconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("land_quota_hud_dismiss_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(FeatureWorldToolsR.string.land_watchdog_dismiss_cd),
                    tint = cs.onErrorContainer,
                )
            }
        }
    }
}

private enum class RentLeaseConfirmGridField {
    EXPIRY,
    CYCLE,
}

/**
 * Confirmation-gated prompt shown when a rental payment or CasperLet/HippoRent object IM is
 * detected for an untracked rent box, allowing one-tap tracking with pre-filled SLURL and expiry.
 */
@Composable
fun RentLeaseConfirmDialog(
    signal: DetectedRentalSignal,
    onConfirm: (name: String, slurl: String, cycleDays: Int, expiryUtcMs: Long) -> Unit,
    onDismiss: () -> Unit,
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    val defaultCycle = (signal.estimatedCycleDays ?: RentLeaseRecord.DEFAULT_CYCLE_DAYS).coerceIn(1, 365)
    val defaultExpiry = signal.estimatedExpiryUtcMs
        ?: ((signal.detectedAtUtcMs.takeIf { it > 0L } ?: System.currentTimeMillis()) + defaultCycle * RentLeaseRecord.MS_PER_DAY)

    var nameInput by remember(signal) { mutableStateOf(signal.rentBoxName) }
    var slurlInput by remember(signal) { mutableStateOf(signal.slurl) }
    var cycleInput by remember(signal) { mutableStateOf(defaultCycle.toString()) }
    var expiryInput by remember(signal) {
        mutableStateOf(
            LandWatchdogTimeFormat.formatInput(defaultExpiry, zoneId),
        )
    }
    var formError by remember(signal) { mutableStateOf<String?>(null) }
    val invalidDateMsg = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_error_expiry_format"))
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val slurlFocusRequester = remember { FocusRequester() }
    val expiryFocusRequester = remember { FocusRequester() }
    val cycleFocusRequester = remember { FocusRequester() }

    fun submitConfirm() {
        val parsedExpiry = parseLeaseDateTime(expiryInput, zoneId)
        if (parsedExpiry == null) {
            formError = invalidDateMsg
        } else {
            val cycleDays = cycleInput.trim().toIntOrNull()?.coerceIn(1, 365) ?: defaultCycle
            onConfirm(
                nameInput.trim().ifBlank { signal.rentBoxName },
                slurlInput.trim(),
                cycleDays,
                parsedExpiry,
            )
        }
    }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.land_watchdog_confirm_title),
        subtitle = stringResource(FeatureWorldToolsR.string.land_watchdog_confirm_subtitle),
        onDismissRequest = onDismiss,
        maxWidth = 480.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("rent_lease_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rent_lease_confirm_dismiss"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.land_watchdog_not_now))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { submitConfirm() },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rent_lease_confirm_track"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.land_watchdog_track_lease))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = nameInput,
                onValueChange = { nameInput = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_box_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = slurlFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier.fillMaxWidth().testTag("rent_lease_confirm_name_field"),
            )
            ThemedTextField(
                value = slurlInput,
                onValueChange = { slurlInput = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_slurl)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = expiryFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(slurlFocusRequester)
                    .testTag("rent_lease_confirm_slurl_field"),
            )
            val confirmGridFields = remember {
                listOf(RentLeaseConfirmGridField.EXPIRY, RentLeaseConfirmGridField.CYCLE)
            }
            AdaptiveTwoColumnGrid(
                items = confirmGridFields,
                modifier = Modifier.fillMaxWidth(),
            ) { field, itemModifier ->
                when (field) {
                    RentLeaseConfirmGridField.EXPIRY -> ThemedTextField(
                        value = expiryInput,
                        onValueChange = {
                            expiryInput = it
                            formError = null
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("land_watchdog_field_expiry"))) },
                        isError = formError != null,
                        errorMessage = formError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(
                            onNext = { val _ = cycleFocusRequester.requestFocusSafely() },
                        ),
                        modifier = itemModifier
                            .focusRequester(expiryFocusRequester)
                            .testTag("rent_lease_confirm_expiry_field"),
                    )

                    RentLeaseConfirmGridField.CYCLE -> ThemedTextField(
                        value = cycleInput,
                        onValueChange = { cycleInput = it },
                        label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_cycle_days)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                                submitConfirm()
                            },
                        ),
                        modifier = itemModifier
                            .focusRequester(cycleFocusRequester)
                            .testTag("rent_lease_confirm_cycle_field"),
                    )
                }
            }
            Text(
                text = stringResource(FeatureWorldToolsR.string.land_watchdog_stages_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            formError?.let { error ->
                ThemedInlineStatusBanner(
                    message = error,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rent_lease_confirm_error_banner"),
                )
            }
        }
    }
}

/** View mode selector for [LandWatchdogPanel]: outgoing tenant leases vs. landlord tenant ledger. */
enum class LandWatchdogMode {
    MY_LEASES,
    MY_TENANTS,
}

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

/**
 * Land Watchdog management panel listing tracked rent leases (My Leases) and landlord tenant
 * leases (My Tenants) with manual creation, editing, deletion, Teleport Now, calendar export,
 * live prim overage detection, and reviewable renewal IM drafts.
 */
@Composable
fun LandWatchdogPanel(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    clock: () -> Long = System::currentTimeMillis,
) {
    val leases by host.landWatchdog.leases.collectAsStateWithLifecycle()
    val tenantLeases by host.landWatchdog.tenantLeases.collectAsStateWithLifecycle()
    val currentParcel by host.session.parcel.collectAsStateWithLifecycle()
    val currentRegionState by host.session.region.collectAsStateWithLifecycle()
    val parcelObjectOwners by host.session.parcelObjectOwners.collectAsStateWithLifecycle()
    val pos by host.session.agentPosition.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    DisposableEffect(host.landWatchdog) {
        host.landWatchdog.onPanelOpened()
        onDispose { host.landWatchdog.onPanelClosed() }
    }
    val ctx = LocalContext.current
    val calendarExportState = rememberCalendarExportState(key = "land_watchdog")
    var mode by rememberSaveable { mutableStateOf(LandWatchdogMode.MY_LEASES) }
    var editingLease by remember { mutableStateOf<RentLeaseRecord?>(null) }
    var pendingDeleteLease by remember { mutableStateOf<RentLeaseRecord?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingTenantLease by remember { mutableStateOf<TenantLeaseRecord?>(null) }
    var showCreateTenantDialog by remember { mutableStateOf(false) }
    var actionErrorMessage by remember { mutableStateOf<String?>(null) }
    val teleportFailedMsg = stringResource(FeatureWorldToolsR.string.land_watchdog_error_teleport_failed)

    LaunchedEffect(mode, currentParcel?.localId) {
        if (mode == LandWatchdogMode.MY_TENANTS && currentParcel != null) {
            val _ = runCatching { host.session.requestParcelObjectOwners() }
        }
    }

    val currentRegion = currentRegionState?.name.orEmpty()
    val livePrimCounts = remember(tenantLeases, currentParcel, currentRegion, parcelObjectOwners) {
        computeLiveTenantPrimCounts(
            leases = tenantLeases,
            currentParcel = currentParcel,
            currentRegionName = currentRegion,
            objectOwners = parcelObjectOwners,
        )
    }

    LandWatchdogPanelContent(
        leases = leases,
        nowMs = clock(),
        onAddLeaseClick = {
            calendarExportState.clearError()
            actionErrorMessage = null
            showCreateDialog = true
        },
        onEditLeaseClick = {
            calendarExportState.clearError()
            actionErrorMessage = null
            editingLease = it
        },
        onDeleteLeaseClick = {
            calendarExportState.clearError()
            actionErrorMessage = null
            pendingDeleteLease = it
        },
        onTeleportLeaseClick = { lease ->
            actionErrorMessage = null
            if (lease.slurl.isBlank() || !host.handleReminderSlurl(lease.slurl, lease.gridScope)) {
                actionErrorMessage = teleportFailedMsg
            }
        },
        onExportCalendarClick = { lease ->
            actionErrorMessage = null
            val draft = EventCalendarIntents.fromRentLease(lease, context = ctx)
            calendarExportState.exportDraft(draft)
        },
        isExportingCalendar = calendarExportState.isExporting,
        exportErrorBanner = {
            CalendarExportErrorBanner(
                state = calendarExportState,
                modifier = Modifier.testTag("land_watchdog_export_error"),
                retryButtonTestTag = "land_watchdog_export_retry",
            )
        },
        tenantLeases = tenantLeases,
        selectedMode = mode,
        onModeChange = {
            actionErrorMessage = null
            mode = it
        },
        livePrimCountsByLeaseId = livePrimCounts,
        onAddTenantLeaseClick = {
            actionErrorMessage = null
            showCreateTenantDialog = true
        },
        onEditTenantLeaseClick = {
            actionErrorMessage = null
            editingTenantLease = it
        },
        onDeleteTenantLeaseClick = {
            actionErrorMessage = null
            host.landWatchdog.deleteTenantLease(it.id)
        },
        onTeleportTenantLeaseClick = { tenantLease ->
            actionErrorMessage = null
            if (tenantLease.slurl.isBlank() || !host.handleReminderSlurl(tenantLease.slurl, tenantLease.gridScope)) {
                actionErrorMessage = teleportFailedMsg
            }
        },
        onSendRenewalImClick = { tenantLease ->
            actionErrorMessage = null
            val tenantId = tenantLease.tenantId ?: return@LandWatchdogPanelContent
            val dueText = formatEventLocalDateTime(tenantLease.paidThroughUtcMs)
            val livePrims = livePrimCounts[tenantLease.id]
            val primCap = tenantLease.primCap
            val draftText = if (livePrims != null && primCap != null && livePrims > primCap) {
                ctx.getString(
                    FeatureWorldToolsR.string.land_watchdog_tenant_renewal_im_overage_template,
                    tenantLease.displayTenantName(),
                    tenantLease.displayParcelTitle(),
                    LocaleFormatters.formatInteger(tenantLease.rentAmountLinden),
                    dueText,
                    LocaleFormatters.formatInteger(livePrims),
                    LocaleFormatters.formatInteger(primCap),
                )
            } else {
                ctx.getString(
                    FeatureWorldToolsR.string.land_watchdog_tenant_renewal_im_template,
                    tenantLease.displayTenantName(),
                    LocaleFormatters.formatInteger(tenantLease.rentAmountLinden),
                    tenantLease.displayParcelTitle(),
                    dueText,
                )
            }
            host.chatDrafts.setDraft(ChatDraftKey.Im(tenantId), draftText)
            host.imTarget.value = tenantId to tenantLease.displayTenantName()
            val _ = host.requestAppNavigation(tab = "CHAT")
        },
        actionErrorMessage = actionErrorMessage,
        onDismissActionError = { actionErrorMessage = null },
        modifier = modifier,
    )

    val defaultSlurl = if (currentRegion.isNotBlank()) {
        EventCalendarIntents.formatAppSlurl(
            regionName = currentRegion,
            localX = pos?.x?.toInt() ?: SlurlParser.DEFAULT_X,
            localY = pos?.y?.toInt() ?: SlurlParser.DEFAULT_Y,
            localZ = pos?.z?.toInt() ?: SlurlParser.DEFAULT_Z,
            gridHost = activeGridCacheKey,
        )
    } else {
        ""
    }

    if (showCreateDialog) {
        RentLeaseEditorDialog(
            initial = null,
            defaultSlurl = defaultSlurl,
            defaultParcelName = currentParcel?.name.orEmpty(),
            onSave = { lease ->
                val _ = host.landWatchdog.saveManualLease(lease)
                showCreateDialog = false
            },
            onDismiss = { showCreateDialog = false },
        )
    }

    editingLease?.let { target ->
        RentLeaseEditorDialog(
            initial = target,
            defaultSlurl = target.slurl,
            defaultParcelName = target.parcelName,
            onSave = { updated ->
                val _ = host.landWatchdog.saveManualLease(updated)
                editingLease = null
            },
            onDismiss = { editingLease = null },
        )
    }

    if (showCreateTenantDialog) {
        TenantLeaseEditorDialog(
            initial = null,
            defaultParcelId = currentParcel?.parcelId,
            defaultParcelName = currentParcel?.name.orEmpty(),
            defaultRegionName = currentRegion,
            defaultLocalX = pos?.x?.toInt() ?: SlurlParser.DEFAULT_X,
            defaultLocalY = pos?.y?.toInt() ?: SlurlParser.DEFAULT_Y,
            defaultLocalZ = pos?.z?.toInt() ?: SlurlParser.DEFAULT_Z,
            defaultSlurl = defaultSlurl,
            onSave = { tenantLease ->
                val _ = host.landWatchdog.saveTenantLease(tenantLease)
                showCreateTenantDialog = false
            },
            onDismiss = { showCreateTenantDialog = false },
        )
    }

    editingTenantLease?.let { target ->
        TenantLeaseEditorDialog(
            initial = target,
            defaultParcelId = target.parcelId,
            defaultParcelName = target.parcelName,
            defaultRegionName = target.regionName,
            defaultLocalX = target.localX,
            defaultLocalY = target.localY,
            defaultLocalZ = target.localZ,
            defaultSlurl = target.slurl,
            onSave = { updated ->
                val _ = host.landWatchdog.saveTenantLease(updated)
                editingTenantLease = null
            },
            onDismiss = { editingTenantLease = null },
        )
    }

    pendingDeleteLease?.let { target ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.land_watchdog_delete_confirm_title),
            message = stringResource(
                FeatureWorldToolsR.string.land_watchdog_delete_confirm_body,
                target.displayTitle(),
            ),
            confirmLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_action_delete),
            onConfirm = {
                pendingDeleteLease = null
                actionErrorMessage = null
                calendarExportState.clearError()
                host.landWatchdog.deleteLease(target.id)
            },
            onDismiss = { pendingDeleteLease = null },
            confirmTestTag = "rent_lease_delete_confirm",
            dismissTestTag = "rent_lease_delete_cancel",
        )
    }
}

@Composable
fun LandWatchdogPanelContent(
    leases: List<RentLeaseRecord>,
    nowMs: Long,
    onAddLeaseClick: () -> Unit,
    onEditLeaseClick: (RentLeaseRecord) -> Unit,
    onDeleteLeaseClick: (RentLeaseRecord) -> Unit,
    onTeleportLeaseClick: (RentLeaseRecord) -> Unit,
    onExportCalendarClick: (RentLeaseRecord) -> Unit,
    modifier: Modifier = Modifier,
    isExportingCalendar: Boolean = false,
    exportErrorBanner: (@Composable () -> Unit)? = null,
    tenantLeases: List<TenantLeaseRecord> = emptyList(),
    selectedMode: LandWatchdogMode? = null,
    onModeChange: ((LandWatchdogMode) -> Unit)? = null,
    livePrimCountsByLeaseId: Map<String, Int> = emptyMap(),
    onAddTenantLeaseClick: () -> Unit = {},
    onEditTenantLeaseClick: (TenantLeaseRecord) -> Unit = {},
    onDeleteTenantLeaseClick: (TenantLeaseRecord) -> Unit = {},
    onTeleportTenantLeaseClick: (TenantLeaseRecord) -> Unit = {},
    onSendRenewalImClick: (TenantLeaseRecord) -> Unit = {},
    actionErrorMessage: String? = null,
    onDismissActionError: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var internalMode by rememberSaveable { mutableStateOf(LandWatchdogMode.MY_LEASES) }
    val activeMode = selectedMode ?: internalMode
    val handleModeChange: (LandWatchdogMode) -> Unit = { next ->
        internalMode = next
        onModeChange?.invoke(next)
    }
    val modeOptions = listOf(
        ThemedSegmentedOption(
            value = LandWatchdogMode.MY_LEASES,
            label = stringResource(FeatureWorldToolsR.string.land_watchdog_mode_my_leases),
            testTag = "land_watchdog_mode_my_leases",
        ),
        ThemedSegmentedOption(
            value = LandWatchdogMode.MY_TENANTS,
            label = stringResource(FeatureWorldToolsR.string.land_watchdog_mode_my_tenants),
            testTag = "land_watchdog_mode_my_tenants",
        ),
    )

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.land_watchdog_panel_title),
        modifier = modifier.testTag("land_watchdog_panel"),
    ) {
        ThemedSegmentedSelector(
            options = modeOptions,
            selectedValue = activeMode,
            onSelect = handleModeChange,
            containerTestTag = "land_watchdog_mode_selector",
            modifier = Modifier.fillMaxWidth(),
        )

        exportErrorBanner?.invoke()

        actionErrorMessage?.let { errorMessage ->
            ThemedInlineStatusBanner(
                message = errorMessage,
                tone = StatusBadgeTone.ERROR,
                icon = LinkpointIcons.Status.ErrorOutline,
                liveRegionMode = LiveRegionMode.Assertive,
                trailingAction = onDismissActionError?.let { onDismiss ->
                    {
                        ThemedIconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("land_watchdog_action_error_dismiss"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureWorldToolsR.string.land_watchdog_action_error_dismiss_cd),
                                tint = LocalContentColor.current,
                            )
                        }
                    }
                },
                modifier = Modifier.testTag("land_watchdog_action_error_banner"),
            )
        }

        when (activeMode) {
            LandWatchdogMode.MY_LEASES -> {
                AdaptiveContentActionRow(
                    horizontalSpacing = LocalLinkpointDensity.current.itemSpacing,
                    content = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.land_watchdog_panel_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    },
                    actions = {
                        ThemedButton(
                            onClick = onAddLeaseClick,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("land_watchdog_add_lease_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.microSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.land_watchdog_add_lease))
                        }
                    },
                )

                if (leases.isEmpty()) {
                    LinkpointStateBlock(
                        kind = StateBlockKind.EMPTY,
                        surface = StateBlockSurface.CARD,
                        icon = LinkpointIcons.World.ParcelHome,
                        title = stringResource(FeatureWorldToolsR.string.land_watchdog_empty_title),
                        message = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_empty_state")),
                        actionLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_add_lease),
                        onAction = onAddLeaseClick,
                        scrollable = false,
                        primaryActionTestTag = "land_watchdog_empty_add_lease",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("land_watchdog_empty_state"),
                    )
                } else {
                    val (urgentLeases, upcomingLeases) = remember(leases, nowMs) {
                        leases.partition { it.expiryTimeUtcMs - nowMs <= 24L * 60L * 60_000L }
                    }
                    var urgentExpanded by rememberSaveable {
                        mutableStateOf(
                            isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.WATCHDOG_URGENT_LEASES),
                        )
                    }
                    var upcomingExpanded by rememberSaveable {
                        mutableStateOf(
                            isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.WATCHDOG_UPCOMING_LEASES),
                        )
                    }
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        if (urgentLeases.isNotEmpty()) {
                            ThemedAccordionSection(
                                title = stringResource(ViewerResourceBridge.stringResByName("land_watchdog_urgent_badge")),
                                expanded = urgentExpanded,
                                onToggle = { urgentExpanded = !urgentExpanded },
                                count = urgentLeases.size,
                                isDanger = true,
                                modifier = Modifier.testTag("land_watchdog_urgent_accordion"),
                                containerModifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    for (lease in urgentLeases) {
                                        RentLeaseCard(
                                            lease = lease,
                                            nowMs = nowMs,
                                            onEdit = { onEditLeaseClick(lease) },
                                            onDelete = { onDeleteLeaseClick(lease) },
                                            onTeleport = { onTeleportLeaseClick(lease) },
                                            onExportCalendar = { onExportCalendarClick(lease) },
                                            isExportingCalendar = isExportingCalendar,
                                        )
                                    }
                                }
                            }
                        }
                        if (upcomingLeases.isNotEmpty()) {
                            ThemedAccordionSection(
                                title = stringResource(FeatureWorldToolsR.string.land_watchdog_panel_title),
                                expanded = upcomingExpanded,
                                onToggle = { upcomingExpanded = !upcomingExpanded },
                                count = upcomingLeases.size,
                                modifier = Modifier.testTag("land_watchdog_upcoming_accordion"),
                                containerModifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    for (lease in upcomingLeases) {
                                        RentLeaseCard(
                                            lease = lease,
                                            nowMs = nowMs,
                                            onEdit = { onEditLeaseClick(lease) },
                                            onDelete = { onDeleteLeaseClick(lease) },
                                            onTeleport = { onTeleportLeaseClick(lease) },
                                            onExportCalendar = { onExportCalendarClick(lease) },
                                            isExportingCalendar = isExportingCalendar,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            LandWatchdogMode.MY_TENANTS -> {
                AdaptiveContentActionRow(
                    horizontalSpacing = LocalLinkpointDensity.current.itemSpacing,
                    content = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.land_watchdog_tenants_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    },
                    actions = {
                        ThemedButton(
                            onClick = onAddTenantLeaseClick,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("land_watchdog_add_tenant_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.microSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.land_watchdog_add_tenant))
                        }
                    },
                )

                if (tenantLeases.isEmpty()) {
                    LinkpointStateBlock(
                        kind = StateBlockKind.EMPTY,
                        surface = StateBlockSurface.CARD,
                        icon = LinkpointIcons.Avatar.People,
                        title = stringResource(FeatureWorldToolsR.string.land_watchdog_tenants_empty_title),
                        message = stringResource(FeatureWorldToolsR.string.land_watchdog_tenants_empty_message),
                        actionLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_add_tenant),
                        onAction = onAddTenantLeaseClick,
                        scrollable = false,
                        primaryActionTestTag = "land_watchdog_empty_add_tenant",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("land_watchdog_tenants_empty_state"),
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        for (tenantLease in tenantLeases) {
                            TenantLeaseCard(
                                lease = tenantLease,
                                nowMs = nowMs,
                                livePrimCount = livePrimCountsByLeaseId[tenantLease.id],
                                onEdit = { onEditTenantLeaseClick(tenantLease) },
                                onDelete = { onDeleteTenantLeaseClick(tenantLease) },
                                onTeleport = { onTeleportTenantLeaseClick(tenantLease) },
                                onSendRenewalIm = { onSendRenewalImClick(tenantLease) },
                            )
                        }
                    }
                }
            }
        }
    }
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
private fun TenantLeaseCard(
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
private fun RentLeaseCard(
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

@Composable
fun RentLeaseEditorDialog(
    initial: RentLeaseRecord?,
    defaultSlurl: String,
    defaultParcelName: String,
    onSave: (RentLeaseRecord) -> Unit,
    onDismiss: () -> Unit,
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    val defaultExpiryMs = initial?.expiryTimeUtcMs
        ?: (System.currentTimeMillis() + RentLeaseRecord.DEFAULT_CYCLE_DAYS * RentLeaseRecord.MS_PER_DAY)
    var nameInput by remember(initial) { mutableStateOf(initial?.rentBoxName.orEmpty()) }
    var parcelInput by remember(initial) { mutableStateOf(initial?.parcelName ?: defaultParcelName) }
    var slurlInput by remember(initial) { mutableStateOf(initial?.slurl ?: defaultSlurl) }
    var cycleInput by remember(initial) {
        mutableStateOf((initial?.cycleDurationDays ?: RentLeaseRecord.DEFAULT_CYCLE_DAYS).toString())
    }
    var expiryDateTime by remember(initial, zoneId) {
        mutableStateOf(
            Instant.ofEpochMilli(defaultExpiryMs)
                .atZone(zoneId)
                .toLocalDateTime()
                .truncatedTo(ChronoUnit.MINUTES),
        )
    }
    val initialLeads = initial?.normalizedLeadTimesMinutes() ?: RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES
    var stage48h by remember(initial) { mutableStateOf(ReminderLeadTime.HOURS_48.minutes in initialLeads) }
    var stage24h by remember(initial) { mutableStateOf(ReminderLeadTime.HOURS_24.minutes in initialLeads) }
    var stage2h by remember(initial) { mutableStateOf(ReminderLeadTime.HOURS_2.minutes in initialLeads) }
    var validationError by remember(initial) { mutableStateOf<String?>(null) }
    val nameRequiredMsg = stringResource(FeatureWorldToolsR.string.land_watchdog_error_name_required)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val parcelFocusRequester = remember { FocusRequester() }
    val slurlFocusRequester = remember { FocusRequester() }
    val cycleFocusRequester = remember { FocusRequester() }

    fun submitSave() {
        val cleanName = nameInput.trim()
        val parsedExpiry = expiryDateTime.atZone(zoneId).toInstant().toEpochMilli()
        if (cleanName.isEmpty()) {
            validationError = nameRequiredMsg
        } else {
            val cleanSlurl = slurlInput.trim()
            val dest = cleanSlurl.takeIf { it.isNotEmpty() }?.let { SlurlParser.parse(it) }
            val selectedLeads = buildList {
                if (stage48h) add(ReminderLeadTime.HOURS_48.minutes)
                if (stage24h) add(ReminderLeadTime.HOURS_24.minutes)
                if (stage2h) add(ReminderLeadTime.HOURS_2.minutes)
            }.ifEmpty { RentLeaseRecord.DEFAULT_LEAD_TIMES_MINUTES }
            val cycleDays = cycleInput.trim().toIntOrNull()?.coerceIn(1, 365)
                ?: RentLeaseRecord.DEFAULT_CYCLE_DAYS
            onSave(
                (initial ?: RentLeaseRecord(id = "", rentBoxName = cleanName, expiryTimeUtcMs = parsedExpiry)).copy(
                    rentBoxName = cleanName,
                    parcelName = parcelInput.trim(),
                    regionName = dest?.region?.trim().orEmpty().ifBlank { initial?.regionName.orEmpty() },
                    localX = dest?.x ?: (initial?.localX ?: SlurlParser.DEFAULT_X),
                    localY = dest?.y ?: (initial?.localY ?: SlurlParser.DEFAULT_Y),
                    localZ = dest?.z ?: (initial?.localZ ?: SlurlParser.DEFAULT_Z),
                    slurl = cleanSlurl,
                    cycleDurationDays = cycleDays,
                    expiryTimeUtcMs = parsedExpiry,
                    leadTimesMinutes = selectedLeads,
                ),
            )
        }
    }

    ThemedDialog(
        title = if (initial == null) {
            stringResource(FeatureWorldToolsR.string.land_watchdog_add_lease_title)
        } else {
            stringResource(FeatureWorldToolsR.string.land_watchdog_edit_lease_title)
        },
        onDismissRequest = onDismiss,
        maxWidth = 480.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("rent_lease_editor_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_cancel_short")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { submitSave() },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rent_lease_editor_save"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.land_watchdog_save_lease))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = nameInput,
                onValueChange = {
                    nameInput = it
                    validationError = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_box_name)) },
                isError = validationError != null,
                errorMessage = validationError,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = parcelFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier.fillMaxWidth().testTag("rent_lease_editor_name"),
            )
            ThemedTextField(
                value = parcelInput,
                onValueChange = { parcelInput = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_parcel_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = slurlFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(parcelFocusRequester)
                    .testTag("rent_lease_editor_parcel"),
            )
            ThemedTextField(
                value = slurlInput,
                onValueChange = { slurlInput = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_slurl)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { val _ = cycleFocusRequester.requestFocusSafely() },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(slurlFocusRequester)
                    .testTag("rent_lease_editor_slurl"),
            )
            ThemedDateTimePickerRow(
                dateTime = expiryDateTime,
                onDateTimeChange = {
                    expiryDateTime = it
                    validationError = null
                },
                dateLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_field_expiry_date),
                timeLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_field_expiry_time),
                dateTestTag = "rent_lease_editor_expiry_date",
                timeTestTag = "rent_lease_editor_expiry_time",
            )
            ThemedTextField(
                value = cycleInput,
                onValueChange = { cycleInput = it.filter(Char::isDigit).take(3) },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_cycle_days)) },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        if (nameInput.trim().isNotEmpty()) {
                            submitSave()
                        }
                    },
                ),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(cycleFocusRequester)
                    .testTag("rent_lease_editor_cycle"),
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.land_watchdog_lead_stages_label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_stage_48h),
                    selected = stage48h,
                    onClick = { stage48h = !stage48h },
                    modifier = Modifier.testTag("rent_lease_stage_48h"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_stage_24h),
                    selected = stage24h,
                    onClick = { stage24h = !stage24h },
                    modifier = Modifier.testTag("rent_lease_stage_24h"),
                )
                ThemedChip(
                    label = stringResource(FeatureWorldToolsR.string.land_watchdog_stage_2h),
                    selected = stage2h,
                    onClick = { stage2h = !stage2h },
                    modifier = Modifier.testTag("rent_lease_stage_2h"),
                )
            }
            validationError?.let { error ->
                ThemedInlineStatusBanner(
                    message = error,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rent_lease_editor_error_banner"),
                )
            }
        }
    }
}

@Composable
fun TenantLeaseEditorDialog(
    initial: TenantLeaseRecord?,
    onSave: (TenantLeaseRecord) -> Unit,
    onDismiss: () -> Unit,
    defaultParcelId: UUID? = null,
    defaultParcelName: String = "",
    defaultRegionName: String = "",
    defaultLocalX: Int = SlurlParser.DEFAULT_X,
    defaultLocalY: Int = SlurlParser.DEFAULT_Y,
    defaultLocalZ: Int = SlurlParser.DEFAULT_Z,
    defaultSlurl: String = "",
    zoneId: ZoneId = ZoneId.systemDefault(),
) {
    val defaultPaidThroughMs = initial?.paidThroughUtcMs
        ?: (System.currentTimeMillis() + TenantLeaseRecord.DEFAULT_CYCLE_DAYS * RentLeaseRecord.MS_PER_DAY)
    var tenantNameInput by remember(initial) { mutableStateOf(initial?.tenantName.orEmpty()) }
    var tenantUuidInput by remember(initial) { mutableStateOf(initial?.tenantId?.toString().orEmpty()) }
    var parcelInput by remember(initial, defaultParcelName) { mutableStateOf(initial?.parcelName ?: defaultParcelName) }
    var slurlInput by remember(initial, defaultSlurl) { mutableStateOf(initial?.slurl ?: defaultSlurl) }
    var rentAmountInput by remember(initial) { mutableStateOf(initial?.rentAmountLinden?.toString().orEmpty()) }
    var cycleInput by remember(initial) {
        mutableStateOf((initial?.billingCycleDays ?: TenantLeaseRecord.DEFAULT_CYCLE_DAYS).toString())
    }
    var graceInput by remember(initial) {
        mutableStateOf((initial?.gracePeriodDays ?: TenantLeaseRecord.DEFAULT_GRACE_PERIOD_DAYS).toString())
    }
    var primCapInput by remember(initial) { mutableStateOf(initial?.primCap?.toString().orEmpty()) }
    var paidThroughDateTime by remember(initial, zoneId) {
        mutableStateOf(
            Instant.ofEpochMilli(defaultPaidThroughMs)
                .atZone(zoneId)
                .toLocalDateTime()
                .truncatedTo(ChronoUnit.MINUTES),
        )
    }
    var validationError by remember(initial) { mutableStateOf<String?>(null) }
    val tenantNameRequiredMsg = stringResource(FeatureWorldToolsR.string.land_watchdog_error_tenant_name_required)
    val tenantUuidInvalidMsg = stringResource(FeatureWorldToolsR.string.land_watchdog_error_tenant_uuid_invalid)
    val rentAmountRequiredMsg = stringResource(FeatureWorldToolsR.string.land_watchdog_error_rent_amount_required)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    fun submitSave() {
        val cleanTenantName = tenantNameInput.trim()
        val rawTenantUuid = tenantUuidInput.trim()
        val parsedTenantUuid = if (rawTenantUuid.isEmpty()) {
            null
        } else {
            runCatching { UUID.fromString(rawTenantUuid) }.getOrNull()
        }
        val rentAmount = rentAmountInput.trim().toIntOrNull()
        when {
            cleanTenantName.isEmpty() -> {
                validationError = tenantNameRequiredMsg
            }

            rawTenantUuid.isNotEmpty() && parsedTenantUuid == null -> {
                validationError = tenantUuidInvalidMsg
            }

            rentAmount == null || rentAmount <= 0 -> {
                validationError = rentAmountRequiredMsg
            }

            else -> {
                val cleanSlurl = slurlInput.trim()
                val dest = cleanSlurl.takeIf { it.isNotEmpty() }?.let { SlurlParser.parse(it) }
                val cycleDays = cycleInput.trim().toIntOrNull()?.coerceIn(1, 365)
                    ?: TenantLeaseRecord.DEFAULT_CYCLE_DAYS
                val graceDays = graceInput.trim().toIntOrNull()?.coerceIn(0, 90)
                    ?: TenantLeaseRecord.DEFAULT_GRACE_PERIOD_DAYS
                val primCap = primCapInput.trim().toIntOrNull()?.takeIf { it > 0 }
                val paidThroughMs = paidThroughDateTime.atZone(zoneId).toInstant().toEpochMilli()
                val resolvedRegion = dest?.region?.trim().orEmpty()
                    .ifBlank { initial?.regionName.orEmpty() }
                    .ifBlank { defaultRegionName.trim() }
                onSave(
                    (
                        initial ?: TenantLeaseRecord(
                            id = "",
                            tenantName = cleanTenantName,
                            rentAmountLinden = rentAmount,
                            paidThroughUtcMs = paidThroughMs,
                        )
                        ).copy(
                        tenantId = parsedTenantUuid,
                        tenantName = cleanTenantName,
                        parcelId = initial?.parcelId ?: defaultParcelId?.takeUnless { it == UUID(0L, 0L) },
                        parcelName = parcelInput.trim(),
                        regionName = resolvedRegion,
                        localX = dest?.x ?: (initial?.localX ?: defaultLocalX),
                        localY = dest?.y ?: (initial?.localY ?: defaultLocalY),
                        localZ = dest?.z ?: (initial?.localZ ?: defaultLocalZ),
                        slurl = cleanSlurl,
                        rentAmountLinden = rentAmount,
                        billingCycleDays = cycleDays,
                        paidThroughUtcMs = paidThroughMs,
                        gracePeriodDays = graceDays,
                        primCap = primCap,
                    ),
                )
            }
        }
    }

    ThemedDialog(
        title = if (initial == null) {
            stringResource(FeatureWorldToolsR.string.land_watchdog_add_tenant_title)
        } else {
            stringResource(FeatureWorldToolsR.string.land_watchdog_edit_tenant_title)
        },
        onDismissRequest = onDismiss,
        maxWidth = 480.dp,
        scrollableBody = true,
        modifier = Modifier.testTag("tenant_lease_editor_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("event_reminder_cancel_short")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { submitSave() },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("tenant_lease_editor_save"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.land_watchdog_save_tenant))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = tenantNameInput,
                onValueChange = {
                    tenantNameInput = it
                    validationError = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_tenant_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_name"),
            )
            ThemedTextField(
                value = tenantUuidInput,
                onValueChange = {
                    tenantUuidInput = it
                    validationError = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_tenant_uuid)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_uuid"),
            )
            ThemedTextField(
                value = parcelInput,
                onValueChange = { parcelInput = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_parcel_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_parcel"),
            )
            ThemedTextField(
                value = slurlInput,
                onValueChange = { slurlInput = it },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_slurl)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_slurl"),
            )
            ThemedTextField(
                value = rentAmountInput,
                onValueChange = {
                    rentAmountInput = it.filter(Char::isDigit).take(7)
                    validationError = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_rent_amount)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_rent"),
            )
            ThemedDateTimePickerRow(
                dateTime = paidThroughDateTime,
                onDateTimeChange = {
                    paidThroughDateTime = it
                    validationError = null
                },
                dateLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_field_paid_through_date),
                timeLabel = stringResource(FeatureWorldToolsR.string.land_watchdog_field_paid_through_time),
                dateTestTag = "tenant_lease_editor_paid_date",
                timeTestTag = "tenant_lease_editor_paid_time",
            )
            ThemedTextField(
                value = cycleInput,
                onValueChange = { cycleInput = it.filter(Char::isDigit).take(3) },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_cycle_days)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_cycle"),
            )
            ThemedTextField(
                value = graceInput,
                onValueChange = { graceInput = it.filter(Char::isDigit).take(2) },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_grace_days)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_grace"),
            )
            ThemedTextField(
                value = primCapInput,
                onValueChange = { primCapInput = it.filter(Char::isDigit).take(6) },
                label = { Text(stringResource(FeatureWorldToolsR.string.land_watchdog_field_prim_cap)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        keyboardController?.hide()
                        focusManager.clearFocus()
                        submitSave()
                    },
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("tenant_lease_editor_prim_cap"),
            )
            validationError?.let { error ->
                ThemedInlineStatusBanner(
                    message = error,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("tenant_lease_editor_error_banner"),
                )
            }
        }
    }
}

@Composable
fun ParcelGeneralLandWatchdogAction(host: ViewerHost) {
    var showLandWatchdogDialog by remember { mutableStateOf(false) }
    ThemedButton(
        onClick = { showLandWatchdogDialog = true },
        variant = ThemedButtonVariant.TONAL,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("parcel_general_land_watchdog_button"),
        playInteractionSound = false,
    ) {
        Text(stringResource(FeatureWorldToolsR.string.land_watchdog_open_panel_action))
    }
    if (showLandWatchdogDialog) {
        ThemedDialog(
            title = stringResource(FeatureWorldToolsR.string.land_watchdog_panel_title),
            onDismissRequest = { showLandWatchdogDialog = false },
            archetype = AdaptiveDialogArchetype.STANDARD,
            modifier = Modifier.testTag("parcel_land_watchdog_dialog"),
            confirmButton = {
                ThemedButton(
                    onClick = { showLandWatchdogDialog = false },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_land_watchdog_close_button"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.land_watchdog_dialog_close))
                }
            },
        ) {
            LandWatchdogPanel(host = host)
        }
    }
}

@Composable
fun LandWatchdogLeasePromptHost(
    host: ViewerHost,
    signal: DetectedRentalSignal?,
) {
    signal ?: return
    RentLeaseConfirmDialog(
        signal = signal,
        onConfirm = { name, slurl, cycleDays, expiryUtcMs ->
            val _ = host.landWatchdog.confirmPendingLease(
                rentBoxNameOverride = name,
                slurlOverride = slurl,
                cycleDurationDaysOverride = cycleDays,
                expiryTimeUtcMsOverride = expiryUtcMs,
            )
        },
        onDismiss = host.landWatchdog::dismissPendingLease,
    )
}

@Composable
fun LandWatchdogTopBanner(
    host: ViewerHost,
    alert: LandQuotaAlert?,
) {
    alert ?: return
    LandQuotaHudChip(
        alert = alert,
        onOpenTarget = {
            when (alert) {
                is LandQuotaAlert.ParcelPrimQuota -> host.openParcelAdminFromWatchdog()
                is LandQuotaAlert.GroupTierDeficit -> host.openGroupLandAndMoney(alert.groupId)
            }
        },
        onDismiss = host.landWatchdog::dismissActiveQuotaAlert,
    )
}

fun ViewerHost.openGroupLandAndMoney(groupId: UUID) {
    val stamp = requestAppNavigation(tab = "MORE", moreScreen = "GROUPS")
    pendingGroupLandNavigation.value = stamp to groupId
}

private fun ViewerHost.consumeGroupLandNavigation(requestId: Long) {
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

private fun ViewerHost.openParcelAdminFromWatchdog() {
    val _ = requestAppNavigation(tab = "MORE", moreScreen = "PARCEL")
}

enum class GroupDetailTab {
    OVERVIEW,
    NOTICES,
    MEMBERS,
    ROLES,
    BANS,
    LAND_AND_MONEY,
    EXPERIENCES,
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

fun parseLeaseDateTime(
    raw: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Long? = LandWatchdogTimeFormat.parseInput(raw, zoneId)
