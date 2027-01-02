package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.calendar.ReminderLeadTime
import app.linkpoint.viewer.data.RentLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.land.LandWatchdogTimeFormat
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDateTimePickerRow
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.requestFocusSafely
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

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

fun parseLeaseDateTime(
    raw: String,
    zoneId: ZoneId = ZoneId.systemDefault(),
): Long? = LandWatchdogTimeFormat.parseInput(raw, zoneId)
