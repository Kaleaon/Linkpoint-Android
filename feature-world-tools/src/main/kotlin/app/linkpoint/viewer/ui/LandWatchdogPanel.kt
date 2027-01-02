package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.DetectedRentalSignal
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ChatDraftKey
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseRecord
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
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.requestFocusSafely
import java.time.ZoneId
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

enum class GroupDetailTab {
    OVERVIEW,
    NOTICES,
    MEMBERS,
    ROLES,
    BANS,
    LAND_AND_MONEY,
    EXPERIENCES,
}
