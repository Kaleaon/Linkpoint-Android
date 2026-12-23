package app.linkpoint.viewer.ui.qr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.DefaultNfcAvailabilityChecker
import app.linkpoint.viewer.NfcAvailabilityChecker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.LindenPaymentModalDefaults
import app.linkpoint.viewer.ui.buildAgentProfileUri
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import java.util.UUID

/** Active display mode inside [ResidentPassSheet]. */
enum class ResidentPassSheetMode {
    RESIDENT_PASS,
    REQUEST_LINDEN,
}

private val REQUEST_LINDEN_PRESET_AMOUNTS: List<Int> = listOf(50, 100, 250)

/**
 * Unified Resident Pass and Guarded L$ Payment Request bottom sheet built on [QrPairingSheet].
 *
 * Always renders QR codes through [QrPairingSheet] with pure-white quiet zones and pure-black
 * modules, hides NFC write controls when [nfcAvailabilityChecker] reports NFC unavailable, and
 * never embeds credentials or session tokens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResidentPassSheet(
    agentId: UUID,
    displayName: String,
    allowRequestLinden: Boolean,
    onCopyPayload: (payload: String, isPaymentRequest: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    initialMode: ResidentPassSheetMode = ResidentPassSheetMode.RESIDENT_PASS,
    onScanQrClick: (() -> Unit)? = null,
    nfcAvailabilityChecker: NfcAvailabilityChecker = DefaultNfcAvailabilityChecker,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cleanName = displayName.trim().ifBlank { "—" }
    val resolvedInitialMode = if (allowRequestLinden) initialMode else ResidentPassSheetMode.RESIDENT_PASS
    var mode by rememberSaveable(agentId.toString(), allowRequestLinden) {
        mutableStateOf(resolvedInitialMode)
    }
    var selectedPresetAmount by rememberSaveable(agentId.toString()) { mutableIntStateOf(100) }
    var useCustomAmount by rememberSaveable(agentId.toString()) { mutableStateOf(false) }
    var customAmountText by rememberSaveable(agentId.toString()) { mutableStateOf("") }
    var memoText by rememberSaveable(agentId.toString()) { mutableStateOf("") }

    val effectiveAmount: Int? = if (useCustomAmount) {
        customAmountText.toIntOrNull()?.takeIf { it in 1..PairingPayloadCodec.MAX_PAYMENT_AMOUNT_LINDEN }
    } else {
        selectedPresetAmount
    }

    val passNameArg = cleanName.takeIf { it != "—" }
    val qrPayload: String? = when (mode) {
        ResidentPassSheetMode.RESIDENT_PASS -> PairingPayloadCodec.encodeResidentPass(
            agentId = agentId,
            displayName = passNameArg,
        )

        ResidentPassSheetMode.REQUEST_LINDEN -> effectiveAmount?.let { amount ->
            PairingPayloadCodec.encodePaymentRequest(
                recipientId = agentId,
                amountLinden = amount,
                recipientName = passNameArg,
                memo = memoText.trim().takeIf { it.isNotEmpty() },
            )
        }
    }

    val slurlFallback = buildAgentProfileUri(agentId)
    val summaryRows = when (mode) {
        ResidentPassSheetMode.RESIDENT_PASS -> listOf(
            QrSummaryRow(
                label = stringResource(R.string.qr_pass_summary_resident),
                value = cleanName,
            ),
            QrSummaryRow(
                label = stringResource(R.string.qr_pass_summary_slurl),
                value = slurlFallback,
            ),
        )

        ResidentPassSheetMode.REQUEST_LINDEN -> buildList {
            add(
                QrSummaryRow(
                    label = stringResource(R.string.qr_pass_summary_resident),
                    value = cleanName,
                ),
            )
            add(
                QrSummaryRow(
                    label = stringResource(R.string.qr_pass_summary_amount),
                    value = effectiveAmount?.let { LocaleFormatters.formatLinden(it) } ?: "—",
                ),
            )
            val trimmedMemo = memoText.trim()
            if (trimmedMemo.isNotEmpty()) {
                add(
                    QrSummaryRow(
                        label = stringResource(R.string.qr_pass_summary_memo),
                        value = trimmedMemo,
                    ),
                )
            }
        }
    }

    val sheetTitle = stringResource(R.string.qr_sheet_title_resident_pass)
    val copyActionLabel = stringResource(R.string.qr_pass_copy_link)
    val guardrailNotice = if (mode == ResidentPassSheetMode.REQUEST_LINDEN) {
        stringResource(R.string.qr_pay_guardrail_notice)
    } else {
        null
    }

    QrPairingSheet(
        title = sheetTitle,
        qrPayload = qrPayload,
        summaryRows = summaryRows,
        isSensitive = false,
        copyActionLabel = copyActionLabel,
        onCopyClick = {
            val copyValue = qrPayload ?: slurlFallback
            onCopyPayload(copyValue, mode == ResidentPassSheetMode.REQUEST_LINDEN)
        },
        onDismiss = onDismiss,
        modifier = modifier.testTag("resident_pass_sheet"),
        onScanQrClick = onScanQrClick,
        nfcAvailabilityChecker = nfcAvailabilityChecker,
        footerNotice = guardrailNotice,
        headerContent = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (allowRequestLinden) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("resident_pass_mode_switcher"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ThemedButton(
                                onClick = { mode = ResidentPassSheetMode.RESIDENT_PASS },
                                variant = if (mode == ResidentPassSheetMode.RESIDENT_PASS) {
                                    ThemedButtonVariant.PRIMARY
                                } else {
                                    ThemedButtonVariant.TEXT
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics { selected = mode == ResidentPassSheetMode.RESIDENT_PASS }
                                    .testTag("resident_pass_tab_pass"),
                            ) {
                                Text(
                                    text = stringResource(R.string.qr_pass_mode_resident),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedButton(
                                onClick = { mode = ResidentPassSheetMode.REQUEST_LINDEN },
                                variant = if (mode == ResidentPassSheetMode.REQUEST_LINDEN) {
                                    ThemedButtonVariant.PRIMARY
                                } else {
                                    ThemedButtonVariant.TEXT
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics { selected = mode == ResidentPassSheetMode.REQUEST_LINDEN }
                                    .testTag("resident_pass_tab_request"),
                            ) {
                                Text(
                                    text = stringResource(R.string.qr_pass_mode_request_linden),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                if (mode == ResidentPassSheetMode.REQUEST_LINDEN) {
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("resident_pass_amount_chips"),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        REQUEST_LINDEN_PRESET_AMOUNTS.forEach { preset ->
                            ThemedHudChip(
                                label = LocaleFormatters.formatLinden(preset),
                                checked = !useCustomAmount && selectedPresetAmount == preset,
                                onClick = {
                                    useCustomAmount = false
                                    selectedPresetAmount = preset
                                },
                                modifier = Modifier.testTag("resident_pass_amount_$preset"),
                            )
                        }
                        ThemedHudChip(
                            label = stringResource(R.string.qr_pay_amount_custom),
                            checked = useCustomAmount,
                            onClick = { useCustomAmount = true },
                            modifier = Modifier.testTag("resident_pass_amount_custom"),
                        )
                    }

                    if (useCustomAmount) {
                        ThemedTextField(
                            value = customAmountText,
                            onValueChange = { raw ->
                                customAmountText = LindenPaymentModalDefaults.sanitizeDigitsInput(raw, maxDigits = 8)
                            },
                            label = { Text(stringResource(R.string.qr_pay_custom_amount_label)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("resident_pass_custom_amount_input"),
                        )
                    }

                    ThemedTextField(
                        value = memoText,
                        onValueChange = { raw ->
                            val filtered = raw.filterNot(Char::isISOControl)
                            memoText = filtered.take(PairingPayloadCodec.MAX_PAYMENT_MEMO_LENGTH)
                        },
                        label = { Text(stringResource(R.string.qr_pass_summary_memo)) },
                        placeholder = { Text(stringResource(R.string.qr_pay_memo_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("resident_pass_memo_input"),
                    )
                }
            }
        },
    )
}

/**
 * Shareable Group Invite QR/NFC sheet built on [QrPairingSheet].
 */
@Composable
fun GroupPassSheet(
    groupId: UUID,
    groupName: String,
    onCopyPayload: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onScanQrClick: (() -> Unit)? = null,
    nfcAvailabilityChecker: NfcAvailabilityChecker = DefaultNfcAvailabilityChecker,
) {
    val cleanName = groupName.trim().ifBlank { "—" }
    val payload = PairingPayloadCodec.encodeGroupInvite(
        groupId = groupId,
        groupName = cleanName.takeIf { it != "—" },
    )
    QrPairingSheet(
        title = stringResource(R.string.qr_sheet_title_group_pass),
        qrPayload = payload,
        summaryRows = listOf(
            QrSummaryRow(
                label = stringResource(R.string.qr_pass_summary_group),
                value = cleanName,
            ),
            QrSummaryRow(
                label = stringResource(R.string.qr_pass_summary_link),
                value = payload ?: "—",
            ),
        ),
        isSensitive = false,
        copyActionLabel = stringResource(R.string.qr_pass_copy_link),
        onCopyClick = {
            payload?.let(onCopyPayload)
        },
        onDismiss = onDismiss,
        modifier = modifier.testTag("group_pass_sheet"),
        onScanQrClick = onScanQrClick,
        nfcAvailabilityChecker = nfcAvailabilityChecker,
    )
}
