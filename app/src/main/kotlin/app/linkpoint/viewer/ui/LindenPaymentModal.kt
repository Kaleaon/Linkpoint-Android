package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPayPrice
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.data.biometricPaymentConfirmEnabled
import app.linkpoint.viewer.data.biometricPaymentThresholdLinden
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.BuyLindenSheet
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveListSlot
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.qr.ResidentPassSheet
import app.linkpoint.viewer.ui.qr.ResidentPassSheetMode
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Generation guard for one [LindenPaymentModal] instance's biometric prompt. A prompt callback
 * may transmit only while its attempt is still the latest and the modal has not been dismissed
 * or disposed; a success arriving after dismissal (or from a superseded prompt) is dropped, so
 * closing the modal can never leave a payment to fire behind the user's back.
 */
internal class BiometricPaymentAttemptGuard {
    private var generation = 0
    private var invalidated = false

    fun begin(): Int {
        generation += 1
        return generation
    }

    fun invalidate() {
        invalidated = true
        generation += 1
    }

    fun isCurrent(attempt: Int): Boolean = !invalidated && attempt == generation
}

/** Inline refresh feedback state for [BalanceAndPaymentsDialog]. */
internal enum class BalanceRefreshStatus {
    IDLE,
    LOADING,
    CONFIRMED,
    TIMED_OUT,
    DISCONNECTED,
}

/**
 * Confirmed L$ payment modal for both residents (`TRANS_GIFT = 5001`) and scripted in-world
 * vendors (`TRANS_PAY_OBJECT = 5008`). Enforces `PayPriceReply` button/custom visibility,
 * positive integer & balance validation, and a mandatory confirmation review showing recipient
 * name, object owner name, and exact L$ amount before transmitting `MoneyTransferRequest`.
 *
 * Uses [ThemedCommerceConfirmationDialog] (which delegates to [ThemedDialog] with
 * `decorFitsSystemWindows = false` and `dismissOnClickOutside = false` for edge-to-edge IME
 * handling and explicit confirmation).
 */
@Composable
fun LindenPaymentModal(
    host: ViewerHost,
    target: PaymentTarget,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current

    val balance by session.balance.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val commerceRlva = rememberWorldCommerceRlvaUiState(session, rlvaEnabled, rlvaRestrictions)
    val payBlockedByRlva = !target.isAssetUploadFeeTarget() && commerceRlva.payBlockedByRlva
    val payBlockedMessage = if (payBlockedByRlva) commerceRlva.payBlockedMessage else null
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    val objectOwners by session.objectOwners.collectAsStateWithLifecycle()
    val groupOwnedObjects by session.groupOwnedObjects.collectAsStateWithLifecycle()
    val groups by session.groups.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val savedAccounts by host.savedAccounts.collectAsStateWithLifecycle()
    val payingFromName = host.activeAccountLabel().ifBlank { stringResource(UiComponentsR.string.notif_fallback_resident) }
    val activeAccountProfile = remember(savedAccounts, host.prefs.gridKey, payingFromName) {
        savedAccounts.firstOrNull { account ->
            account.gridKey == host.prefs.gridKey &&
                account.residentName.equals(payingFromName, ignoreCase = true)
        }
    }
    val payingFromAccent = remember(activeAccountProfile, host.prefs.gridKey, payingFromName) {
        activeAccountProfile?.resolvedAccentColor()
            ?: AccountAccentColor.defaultForIdentity(host.prefs.gridKey, payingFromName)
    }
    val payingFromRoleBadge = activeAccountProfile?.sanitizedRoleBadge()
    val biometricPaymentEnabled by host.biometricPaymentConfirmEnabled.collectAsStateWithLifecycle()
    val biometricPaymentThreshold by host.biometricPaymentThresholdLinden.collectAsStateWithLifecycle()
    val guestHandoffState by host.guestHandoffState.collectAsStateWithLifecycle()
    val ledgerNotices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    val activeGrid = remember(host.prefs.gridKey, customGrids) {
        Grid.byKey(host.prefs.gridKey, customGrids)
    }
    val buyCurrencyUrl = remember(activeGrid.buyCurrencyUrl) {
        BuyLandModalDefaults.validatedHttpsUrl(activeGrid.buyCurrencyUrl)
    }

    val targetKey = remember(target) { paymentTargetSaveKey(target) }
    var step by rememberSaveable(targetKey) {
        mutableStateOf(
            if (target.isAssetUploadFeeTarget()) PaymentModalStep.CONFIRM else PaymentModalStep.ENTRY,
        )
    }
    var payPrice by remember(targetKey) { mutableStateOf<ObjectPayPrice?>(null) }
    var loadingPayPrice by remember(targetKey) { mutableStateOf(target is PaymentTarget.InWorldObject && isConnected) }
    var payPriceLoadFailed by remember(targetKey) { mutableStateOf(false) }
    var retryToken by remember(targetKey) { mutableIntStateOf(0) }
    var uploadConfirmed by remember(targetKey) { mutableStateOf(false) }

    var selectedPreset by rememberSaveable(targetKey) { mutableStateOf<Int?>(null) }
    var customInput by rememberSaveable(targetKey) {
        mutableStateOf(
            (target as? PaymentTarget.Resident)
                ?.prefilledAmountLinden
                ?.takeIf { it in 1..PairingPayloadCodec.MAX_PAYMENT_AMOUNT_LINDEN }
                ?.toString()
                .orEmpty(),
        )
    }
    var paymentNote by rememberSaveable(targetKey) {
        mutableStateOf(
            (target as? PaymentTarget.Resident)
                ?.prefilledMemo
                ?.trim()
                ?.take(PairingPayloadCodec.MAX_PAYMENT_MEMO_LENGTH)
                .orEmpty(),
        )
    }
    var initialPayPriceApplied by rememberSaveable(targetKey) { mutableStateOf(false) }
    var submitError by remember(targetKey) { mutableStateOf<String?>(null) }
    var submitRejectedReason by remember(targetKey) { mutableStateOf<PaymentValidationResult?>(null) }
    var authenticatingBiometric by remember(targetKey) { mutableStateOf(false) }
    val biometricAttemptGuard = remember(targetKey) { BiometricPaymentAttemptGuard() }
    var guardrailAcknowledged by rememberSaveable(targetKey) { mutableStateOf(false) }
    var lastGuardrailKey by rememberSaveable(targetKey) { mutableStateOf<String?>(null) }
    var showGuardrailsDialog by remember(targetKey) { mutableStateOf(false) }
    var showDiscardConfirm by remember(targetKey) { mutableStateOf(false) }
    var showCustomAmountKeypad by rememberSaveable(targetKey) { mutableStateOf(false) }
    var showBuyLindenSheet by rememberSaveable(targetKey) { mutableStateOf(false) }

    LaunchedEffect(balance) {
        submitRejectedReason = null
    }

    val handleDismiss: () -> Unit = {
        biometricAttemptGuard.invalidate()
        if (!uploadConfirmed) {
            when (target) {
                is PaymentTarget.AssetUploadFee -> target.onCancelUpload()
                is PaymentTarget.BulkAssetUploadFee -> target.onCancelUpload()
                else -> Unit
            }
        }
        onDismiss()
    }

    DisposableEffect(biometricAttemptGuard) {
        onDispose {
            biometricAttemptGuard.invalidate()
        }
    }

    val recipientNameVerified = remember(target, knownNames) {
        LindenPaymentModalDefaults.isRecipientNameVerified(target, knownNames)
    }
    val verifyingRecipientName = target is PaymentTarget.Resident &&
        target.requiresResolvedName &&
        !recipientNameVerified
    var nameLookupTimedOut by remember(targetKey) { mutableStateOf(false) }

    LaunchedEffect(targetKey, retryToken, isConnected, verifyingRecipientName) {
        if (!verifyingRecipientName || !isConnected) {
            nameLookupTimedOut = false
            return@LaunchedEffect
        }
        nameLookupTimedOut = false
        delay(LindenPaymentModalDefaults.NAME_LOOKUP_TIMEOUT_MS)
        nameLookupTimedOut = true
    }

    val verifyingRecipientLabel = stringResource(R.string.commerce_linden_payment_modal_verifying_recipient)
    val recipientName = remember(target, knownNames, verifyingRecipientName, verifyingRecipientLabel) {
        when {
            target is PaymentTarget.AssetUploadFee -> target.assetName.ifBlank { "—" }

            target is PaymentTarget.BulkAssetUploadFee -> target.assetTypeBreakdown.ifBlank { "—" }

            verifyingRecipientName -> verifyingRecipientLabel

            else -> knownNames[target.targetId]?.takeIf { it.isNotBlank() }
                ?: target.initialName.ifBlank { "—" }
        }
    }

    val ownerDisplayName = remember(target, knownNames, objectOwners, groupOwnedObjects, groups) {
        if (target is PaymentTarget.InWorldObject) {
            session.knownObjectOwnerName(target.id, target.ownerId) ?: "—"
        } else {
            null
        }
    }

    val derived = rememberLindenPaymentDerivedMetrics(
        target = target,
        selectedPreset = selectedPreset,
        customInput = customInput,
        balance = balance,
        selfId = session.selfId,
        payPrice = payPrice,
        recipientName = recipientName,
        ledgerNotices = ledgerNotices,
        spendGuardrails = spendGuardrails,
        step = step,
        paymentNote = paymentNote,
        guardrailAcknowledged = guardrailAcknowledged,
        lastGuardrailKey = lastGuardrailKey,
        onGuardrailKeyChanged = { key, resetAck ->
            if (resetAck) guardrailAcknowledged = false
            lastGuardrailKey = key
        },
    )

    val modalState = LindenPaymentModalState(
        host = host, target = target, onDismiss = onDismiss, session = session,
        context = context, cs = cs, lp = lp, balance = balance, isConnected = isConnected,
        payBlockedByRlva = payBlockedByRlva, payBlockedMessage = payBlockedMessage,
        guestHandoffActive = guestHandoffState.active,
        payingFromName = payingFromName,
        payingFromAccent = payingFromAccent,
        payingFromRoleBadge = payingFromRoleBadge,
        biometricPaymentEnabled = biometricPaymentEnabled,
        biometricPaymentThreshold = biometricPaymentThreshold,
        spendGuardrails = spendGuardrails, activeGrid = activeGrid, buyCurrencyUrl = buyCurrencyUrl,
        targetKey = targetKey, biometricAttemptGuard = biometricAttemptGuard,
        handleDismiss = handleDismiss, recipientNameVerified = recipientNameVerified,
        verifyingRecipientName = verifyingRecipientName, recipientName = recipientName,
        ownerDisplayName = ownerDisplayName, evaluation = derived.evaluation, presets = derived.presets,
        customVisible = derived.customVisible, validationText = derived.validationText,
        guardrailEvaluation = derived.guardrailEvaluation, hasUnsavedDraft = derived.hasUnsavedDraft,
        effectiveAmount = derived.effectiveAmount, formattedAmount = derived.formattedAmount,
        formattedBalance = derived.formattedBalance, projectedBalance = derived.projectedBalance,
        formattedProjectedBalance = derived.formattedProjectedBalance, insufficientFunds = derived.insufficientFunds,
        getStep = { step }, setStep = { step = it },
        getPayPrice = { payPrice }, setPayPrice = { payPrice = it },
        getLoadingPayPrice = { loadingPayPrice }, setLoadingPayPrice = { loadingPayPrice = it },
        getPayPriceLoadFailed = { payPriceLoadFailed }, setPayPriceLoadFailed = { payPriceLoadFailed = it },
        getRetryToken = { retryToken }, setRetryToken = { retryToken = it },
        getUploadConfirmed = { uploadConfirmed }, setUploadConfirmed = { uploadConfirmed = it },
        getSelectedPreset = { selectedPreset }, setSelectedPreset = { selectedPreset = it },
        getCustomInput = { customInput }, setCustomInput = { customInput = it },
        getPaymentNote = { paymentNote }, setPaymentNote = { paymentNote = it },
        getInitialPayPriceApplied = { initialPayPriceApplied }, setInitialPayPriceApplied = { initialPayPriceApplied = it },
        getSubmitError = { submitError }, setSubmitError = { submitError = it },
        getSubmitRejectedReason = { submitRejectedReason }, setSubmitRejectedReason = { submitRejectedReason = it },
        getAuthenticatingBiometric = { authenticatingBiometric }, setAuthenticatingBiometric = { authenticatingBiometric = it },
        getGuardrailAcknowledged = { guardrailAcknowledged }, setGuardrailAcknowledged = { guardrailAcknowledged = it },
        getShowGuardrailsDialog = { showGuardrailsDialog }, setShowGuardrailsDialog = { showGuardrailsDialog = it },
        getShowDiscardConfirm = { showDiscardConfirm }, setShowDiscardConfirm = { showDiscardConfirm = it },
        getShowCustomAmountKeypad = { showCustomAmountKeypad }, setShowCustomAmountKeypad = { showCustomAmountKeypad = it },
        getShowBuyLindenSheet = { showBuyLindenSheet }, setShowBuyLindenSheet = { showBuyLindenSheet = it },
        getNameLookupTimedOut = { nameLookupTimedOut }, setNameLookupTimedOut = { nameLookupTimedOut = it },
    )
    LindenPaymentModalEffects(modalState)
    LindenPaymentModalDialogSurface(modalState)
    LindenPaymentModalOverlays(modalState)
}

internal fun evaluateLindenPaymentDraft(
    target: PaymentTarget,
    selectedPreset: Int?,
    customInput: String,
    balance: Int?,
    selfId: UUID?,
    payPrice: ObjectPayPrice?,
): PaymentDraftEvaluation = when (target) {
    is PaymentTarget.AssetUploadFee -> PaymentDraftEvaluation(
        effectiveAmount = target.quotedFeeLinden,
        usingCustomInput = false,
        validation = LindenPaymentModalDefaults.evaluateAssetUploadFee(
            quotedFeeLinden = target.quotedFeeLinden,
            currentBalance = balance,
        ),
    )

    is PaymentTarget.BulkAssetUploadFee -> PaymentDraftEvaluation(
        effectiveAmount = target.totalFeeLinden,
        usingCustomInput = false,
        validation = LindenPaymentModalDefaults.evaluateAssetUploadFee(
            quotedFeeLinden = target.totalFeeLinden,
            currentBalance = balance,
        ),
    )

    else -> LindenPaymentModalDefaults.evaluateDraft(
        selectedPreset = selectedPreset,
        customInput = customInput,
        currentBalance = balance,
        isResident = target.isResident,
        targetId = target.targetId,
        selfId = selfId,
        payPrice = payPrice,
    )
}

internal fun PaymentTarget.isAssetUploadFeeTarget(): Boolean = this is PaymentTarget.AssetUploadFee || this is PaymentTarget.BulkAssetUploadFee

@Composable
internal fun PaymentConfirmationSummaryRows(
    target: PaymentTarget,
    recipientName: String,
    ownerDisplayName: String?,
    confirmedAmount: Int,
    balance: Int?,
    cleanNote: String,
    verifyingRecipientName: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = when (target) {
                is PaymentTarget.BulkAssetUploadFee ->
                    stringResource(R.string.commerce_linden_payment_modal_please_confirm_bulk_upload_fee)

                is PaymentTarget.AssetUploadFee ->
                    stringResource(R.string.commerce_linden_payment_modal_please_confirm_upload_fee)

                else ->
                    stringResource(R.string.commerce_linden_payment_modal_please_confirm_exact_payment_details)
            },
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurface,
            fontWeight = FontWeight.Bold,
        )
        when (target) {
            is PaymentTarget.BulkAssetUploadFee -> {
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_bulk_upload_items_label),
                    value = pluralStringResource(
                        R.plurals.upload_bulk_items_count,
                        target.itemCount,
                        target.itemCount,
                    ),
                )
                if (target.assetTypeBreakdown.isNotBlank()) {
                    ConfirmationDetailRow(
                        label = stringResource(R.string.commerce_linden_payment_modal_asset_types),
                        value = LocaleFormatters.isolateBidi(target.assetTypeBreakdown),
                    )
                }
                target.targetFolderName?.takeIf { it.isNotBlank() }?.let { folder ->
                    ConfirmationDetailRow(
                        label = stringResource(R.string.commerce_linden_payment_modal_target_folder),
                        value = LocaleFormatters.isolateBidi(folder),
                    )
                }
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_total_upload_fee),
                    value = LocaleFormatters.formatLinden(confirmedAmount),
                    emphasize = true,
                )
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_balance_after),
                    value = balance?.let { LocaleFormatters.formatSignedLinden(it - confirmedAmount) }
                        ?: LocaleFormatters.isolateLtr("L$ —"),
                )
            }

            is PaymentTarget.AssetUploadFee -> {
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_asset),
                    value = LocaleFormatters.isolateBidi(recipientName),
                )
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_asset_type),
                    value = LocaleFormatters.isolateBidi(target.assetTypeLabel),
                )
                target.targetFolderName?.takeIf { it.isNotBlank() }?.let { folder ->
                    ConfirmationDetailRow(
                        label = stringResource(R.string.commerce_linden_payment_modal_target_folder),
                        value = LocaleFormatters.isolateBidi(folder),
                    )
                }
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_upload_fee),
                    value = LocaleFormatters.formatLinden(confirmedAmount),
                    emphasize = true,
                )
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_balance_after),
                    value = balance?.let { LocaleFormatters.formatSignedLinden(it - confirmedAmount) }
                        ?: LocaleFormatters.isolateLtr("L$ —"),
                )
            }

            else -> {
                ConfirmationDetailRow(
                    label = if (target.isResident) {
                        stringResource(R.string.commerce_linden_payment_modal_recipient)
                    } else {
                        stringResource(R.string.commerce_linden_payment_modal_object)
                    },
                    value = LocaleFormatters.isolateBidi(recipientName),
                )
                if (target is PaymentTarget.Resident && (target.requiresResolvedName || verifyingRecipientName)) {
                    ConfirmationDetailRow(
                        label = stringResource(R.string.commerce_linden_payment_modal_recipient_uuid),
                        value = LocaleFormatters.isolateLtr(target.targetId.toString()),
                    )
                }
                if (target is PaymentTarget.InWorldObject) {
                    ConfirmationDetailRow(
                        label = stringResource(R.string.commerce_linden_payment_modal_owner),
                        value = ownerDisplayName?.let { LocaleFormatters.isolateBidi(it) } ?: "—",
                    )
                }
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_exact_amount),
                    value = LocaleFormatters.formatLinden(confirmedAmount),
                    emphasize = true,
                )
                ConfirmationDetailRow(
                    label = stringResource(R.string.commerce_linden_payment_modal_balance_after),
                    value = balance?.let { LocaleFormatters.formatSignedLinden(it - confirmedAmount) }
                        ?: LocaleFormatters.isolateLtr("L$ —"),
                )
                if (target.isResident && cleanNote.isNotEmpty()) {
                    ConfirmationDetailRow(
                        label = stringResource(R.string.commerce_linden_payment_modal_note),
                        value = cleanNote,
                    )
                }
            }
        }
    }
}

private fun paymentTargetSaveKey(target: PaymentTarget): String = when (target) {
    is PaymentTarget.Resident -> "resident:${target.id}:${target.prefilledAmountLinden ?: ""}:${target.prefilledMemo.orEmpty()}:${target.requiresResolvedName}"
    is PaymentTarget.InWorldObject -> "object:${target.id}:${target.ownerId}"
    is PaymentTarget.AssetUploadFee -> "upload:${target.assetName}:${target.assetTypeLabel}:${target.quotedFeeLinden}"
    is PaymentTarget.BulkAssetUploadFee -> "bulk_upload:${target.itemCount}:${target.assetTypeBreakdown}:${target.totalFeeLinden}"
}

internal fun hasPaymentUnsavedDraft(
    target: PaymentTarget,
    payPrice: ObjectPayPrice?,
    step: PaymentModalStep,
    selectedPreset: Int?,
    customInput: String,
    paymentNote: String,
    guardrailAcknowledged: Boolean,
): Boolean {
    if (target.isAssetUploadFeeTarget()) return false
    val initialCustom = when {
        target is PaymentTarget.InWorldObject && payPrice != null ->
            LindenPaymentModalDefaults.initialCustomInput(false, payPrice)

        target is PaymentTarget.Resident ->
            target.prefilledAmountLinden
                ?.takeIf { it in 1..PairingPayloadCodec.MAX_PAYMENT_AMOUNT_LINDEN }
                ?.toString()
                .orEmpty()

        else -> ""
    }
    val initialNote = (target as? PaymentTarget.Resident)
        ?.prefilledMemo
        ?.trim()
        ?.take(PairingPayloadCodec.MAX_PAYMENT_MEMO_LENGTH)
        .orEmpty()
    return selectedPreset != null ||
        customInput != initialCustom ||
        paymentNote != initialNote ||
        step == PaymentModalStep.CONFIRM ||
        guardrailAcknowledged
}

@Composable
internal fun LindenPaymentSecondaryDialogs(
    host: ViewerHost,
    spendGuardrails: app.linkpoint.viewer.data.LindenSpendGuardrailConfig,
    showGuardrailsDialog: Boolean,
    showDiscardConfirm: Boolean,
    onDismissGuardrails: () -> Unit,
    onSaveGuardrails: (app.linkpoint.viewer.data.LindenSpendGuardrailConfig) -> Unit,
    onDiscard: () -> Unit,
    onKeepEditing: () -> Unit,
) {
    if (showGuardrailsDialog) {
        SpendGuardrailsConfigDialog(
            host = host,
            initialConfig = spendGuardrails,
            onDismiss = onDismissGuardrails,
            onSave = onSaveGuardrails,
        )
    }
    if (showDiscardConfirm) {
        ConfirmDiscardChangesDialog(
            onDiscard = onDiscard,
            onKeepEditing = onKeepEditing,
            discardTestTag = "payment_discard_confirm",
            keepEditingTestTag = "payment_discard_keep_editing",
        )
    }
}

@Composable
private fun PaymentTargetRecipientHeader(
    target: PaymentTarget,
    recipientName: String,
    ownerDisplayName: String?,
    cs: androidx.compose.material3.ColorScheme,
    verifyingRecipientName: Boolean = false,
    nameLookupTimedOut: Boolean = false,
    isConnected: Boolean = true,
    onRetryRecipientLookup: () -> Unit = {},
) {
    Text(
        text = when (target) {
            is PaymentTarget.BulkAssetUploadFee -> stringResource(R.string.commerce_linden_payment_modal_bulk_upload_subtitle)
            is PaymentTarget.AssetUploadFee -> stringResource(R.string.commerce_linden_payment_modal_asset)
            is PaymentTarget.Resident -> stringResource(R.string.commerce_linden_payment_modal_recipient)
            is PaymentTarget.InWorldObject -> stringResource(R.string.commerce_linden_payment_modal_object)
        },
        style = MaterialTheme.typography.labelSmall,
        color = cs.onSurfaceVariant,
    )
    Text(
        text = LocaleFormatters.isolateBidi(recipientName),
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("payment_recipient_name"),
    )

    if (target is PaymentTarget.Resident && (target.requiresResolvedName || verifyingRecipientName)) {
        Text(
            text = "${stringResource(R.string.commerce_linden_payment_modal_recipient_uuid)}: ${LocaleFormatters.isolateLtr(target.targetId.toString())}",
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("payment_recipient_uuid"),
        )
        if (verifyingRecipientName) {
            ThemedInlineStatusBanner(
                message = stringResource(
                    if (nameLookupTimedOut) {
                        R.string.commerce_linden_payment_modal_verifying_recipient_timeout
                    } else {
                        R.string.commerce_linden_payment_modal_verifying_recipient_hint
                    },
                ),
                tone = if (nameLookupTimedOut) {
                    StatusBadgeTone.ERROR
                } else {
                    StatusBadgeTone.NEUTRAL
                },
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("payment_recipient_verification_status"),
            )
            ThemedButton(
                enabled = isConnected,
                onClick = onRetryRecipientLookup,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("payment_retry_recipient_name"),
            ) {
                Text(stringResource(UiComponentsR.string.action_retry))
            }
        }
    }

    if (target is PaymentTarget.InWorldObject) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedAdaptiveKeyValueRow(
            labelWeight = 0.4f,
            valueWeight = 0.6f,
            rowVerticalAlignment = Alignment.CenterVertically,
            stackWidthThreshold = 260.dp,
            label = { labelModifier ->
                Text(
                    text = stringResource(R.string.commerce_linden_payment_modal_owner),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = labelModifier,
                )
            },
            value = { valueModifier ->
                Text(
                    text = ownerDisplayName?.let { LocaleFormatters.isolateBidi(it) } ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = valueModifier.testTag("payment_owner_name"),
                )
            },
        )
    }
}

@Composable
internal fun localizedValidationMessage(validation: PaymentValidationResult): String? {
    val resId = LindenPaymentModalDefaults.validationMessageRes(validation) ?: return null
    return when (validation) {
        is PaymentValidationResult.InsufficientBalance -> stringResource(
            resId,
            LocaleFormatters.formatLinden(validation.requested),
            LocaleFormatters.formatLinden(validation.available),
        )

        PaymentValidationResult.InvalidAmount -> stringResource(
            resId,
            LocaleFormatters.formatLinden(1),
        )

        else -> stringResource(resId)
    }
}

@Composable
private fun ConfirmationDetailRow(
    label: String,
    value: String,
    emphasize: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    ThemedAdaptiveKeyValueRow(
        labelWeight = 0.42f,
        valueWeight = 0.58f,
        rowVerticalAlignment = Alignment.CenterVertically,
        stackWidthThreshold = 260.dp,
        label = { labelModifier ->
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = labelModifier,
            )
        },
        value = { valueModifier ->
            Text(
                text = value,
                style = if (emphasize) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium,
                color = if (emphasize) cs.primary else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = valueModifier,
            )
        },
    )
}

@Composable
internal fun PaymentTargetSummaryCard(
    target: PaymentTarget,
    recipientName: String,
    ownerDisplayName: String?,
    dailyCapLinden: Int,
    todayOutflowLinden: Int,
    exceedsDailyCap: Boolean,
    verifyingRecipientName: Boolean = false,
    nameLookupTimedOut: Boolean = false,
    isConnected: Boolean = true,
    onRetryRecipientLookup: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
            ),
            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
        ),
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            PaymentTargetRecipientHeader(
                target = target,
                recipientName = recipientName,
                ownerDisplayName = ownerDisplayName,
                cs = cs,
                verifyingRecipientName = verifyingRecipientName,
                nameLookupTimedOut = nameLookupTimedOut,
                isConnected = isConnected,
                onRetryRecipientLookup = onRetryRecipientLookup,
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedInlineStatusBanner(
                message = if (dailyCapLinden > 0) {
                    stringResource(
                        FeatureWorldToolsR.string.commerce_spend_today_with_cap,
                        todayOutflowLinden,
                        dailyCapLinden,
                    )
                } else {
                    stringResource(
                        FeatureWorldToolsR.string.commerce_spend_today_summary,
                        todayOutflowLinden,
                    )
                },
                tone = if (exceedsDailyCap) {
                    StatusBadgeTone.ERROR
                } else {
                    StatusBadgeTone.NEUTRAL
                },
                textStyle = MaterialTheme.typography.labelMedium,
                liveRegionMode = null,
                modifier = Modifier.testTag("payment_daily_spend_summary"),
            )
        }
    }
}

/**
 * L$ balance, spend guardrail summary, and persisted ledger sheet opened by tapping the top-bar
 * `L$` pill in any of the 6 Layout Packs (`MoneyBalanceRequest` Low 313 + persisted
 * [ViewerHost.lindenLedger] history).
 */
@Composable
fun BalanceAndPaymentsDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenTransactions: (() -> Unit)? = null,
) {
    BalanceAndPaymentsDialogContent(
        host = host,
        onDismiss = onDismiss,
        onOpenTransactions = onOpenTransactions,
        requestRefresh = { host.session.refreshBalance() },
    )
}

@Composable
internal fun BalanceAndPaymentsDialogContent(
    host: ViewerHost,
    onDismiss: () -> Unit,
    onOpenTransactions: (() -> Unit)? = null,
    requestRefresh: () -> Unit = { host.session.refreshBalance() },
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val balance by session.balance.collectAsStateWithLifecycle()
    val balanceReplySeq by session.balanceReplySequence.collectAsStateWithLifecycle()
    val notices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val context = LocalContext.current

    val activeGrid = remember(host.prefs.gridKey, customGrids) {
        Grid.byKey(host.prefs.gridKey, customGrids)
    }
    val buyCurrencyUrl = remember(activeGrid.buyCurrencyUrl) {
        BuyLandModalDefaults.validatedHttpsUrl(activeGrid.buyCurrencyUrl)
    }
    val transactionHistoryUrl = remember(activeGrid.transactionHistoryUrl) {
        BuyLandModalDefaults.validatedHttpsUrl(activeGrid.transactionHistoryUrl)
    }
    val todayOutflow = remember(notices) {
        TransactionsLogic.computeTodayOutflow(notices)
    }

    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED

    var refreshStatus by remember { mutableStateOf(BalanceRefreshStatus.IDLE) }
    var pendingRefreshBaselineSeq by remember { mutableStateOf<Long?>(null) }
    var refreshAttempt by remember { mutableIntStateOf(0) }
    var showGuardrailsDialog by remember { mutableStateOf(false) }
    var showReceiveLindenSheet by remember { mutableStateOf(false) }
    var showBuyLindenSheet by remember { mutableStateOf(false) }
    val selfId = session.selfId
    val selfDisplayName = session.selfName?.takeIf { it.isNotBlank() }
        ?: selfId?.let { session.knownName(it) }?.takeIf { it.isNotBlank() }
        ?: "—"
    val launchBalanceQrScanner = rememberQrScannerLauncher(
        onPayloadScanned = { payload ->
            onDismiss()
            val _ = host.handleScannedPairingPayload(payload)
        },
        onScanError = {},
    )

    val isRefreshing = refreshStatus == BalanceRefreshStatus.LOADING
    val disconnectedRefreshMessage = stringResource(R.string.commerce_balance_refresh_disconnected)

    LaunchedEffect(isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(session) {
                requestRefresh()
            }
        }
    }

    LaunchedEffect(balanceReplySeq, pendingRefreshBaselineSeq) {
        val baseline = pendingRefreshBaselineSeq ?: return@LaunchedEffect
        if (balanceReplySeq > baseline) {
            pendingRefreshBaselineSeq = null
            refreshStatus = BalanceRefreshStatus.CONFIRMED
        }
    }

    LaunchedEffect(isConnected, refreshStatus) {
        if (!isConnected && refreshStatus == BalanceRefreshStatus.LOADING) {
            pendingRefreshBaselineSeq = null
            refreshStatus = BalanceRefreshStatus.DISCONNECTED
        }
    }

    LaunchedEffect(refreshAttempt, refreshStatus) {
        if (refreshStatus == BalanceRefreshStatus.LOADING && refreshAttempt > 0) {
            delay(LindenPaymentModalDefaults.BALANCE_REFRESH_TIMEOUT_MS)
            if (refreshStatus == BalanceRefreshStatus.LOADING) {
                pendingRefreshBaselineSeq = null
                refreshStatus = BalanceRefreshStatus.TIMED_OUT
            }
        }
    }

    ThemedDialog(
        title = stringResource(R.string.commerce_balance_dialog_title),
        subtitle = stringResource(R.string.commerce_balance_dialog_subtitle),
        onDismissRequest = onDismiss,
        accentColor = cs.primary,
        scrollableBody = false,
        modifier = Modifier.testTag("balance_and_payments_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.commerce_inventory_shopping_too_close))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "balance_reconnecting_banner")
        }
        val look = LocalLinkpointLook.current
        val sectionExtraSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
        val unifiedScroll = LocalCompactChromeUnifiedScroll.current
        val summaryCardContent: @Composable () -> Unit = {
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.commerce_linden_payment_modal_current_balance),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                            )
                            Text(
                                text = balance?.let { LocaleFormatters.formatLinden(it) }
                                    ?: LocaleFormatters.isolateLtr(stringResource(R.string.commerce_linden_placeholder)),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = contentCs.primary,
                                modifier = Modifier.testTag("balance_dialog_amount"),
                            )
                        }
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        ThemedButton(
                            enabled = isConnected && !isRefreshing,
                            onClick = {
                                val baseline = session.balanceReplySequence.value
                                val dispatched = runConnectedSessionAction(
                                    session = session,
                                    disconnectedMessage = disconnectedRefreshMessage,
                                    onDisconnected = {
                                        pendingRefreshBaselineSeq = null
                                        refreshStatus = BalanceRefreshStatus.DISCONNECTED
                                    },
                                ) {
                                    requestRefresh()
                                }
                                if (dispatched) {
                                    pendingRefreshBaselineSeq = baseline
                                    refreshStatus = BalanceRefreshStatus.LOADING
                                    refreshAttempt++
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("balance_dialog_refresh_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(
                                text = stringResource(
                                    if (isRefreshing) {
                                        R.string.commerce_balance_refreshing
                                    } else {
                                        FeatureInventoryR.string.commerce_linden_payment_modal_refresh
                                    },
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    if (isRefreshing) {
                        Box(modifier = Modifier.testTag("balance_dialog_refresh_loading")) {
                            LinkpointLoadingState(
                                layout = LinkpointLoadingLayout.Inline,
                                size = 16.dp,
                                label = stringResource(R.string.commerce_balance_refreshing),
                            )
                        }
                    } else {
                        val statusText = when (refreshStatus) {
                            BalanceRefreshStatus.CONFIRMED -> stringResource(R.string.commerce_balance_refresh_confirmed)
                            BalanceRefreshStatus.TIMED_OUT -> stringResource(R.string.commerce_balance_refresh_timeout)
                            BalanceRefreshStatus.DISCONNECTED -> disconnectedRefreshMessage
                            BalanceRefreshStatus.IDLE, BalanceRefreshStatus.LOADING -> null
                        }
                        if (statusText != null) {
                            ThemedInlineStatusBanner(
                                message = statusText,
                                tone = if (refreshStatus == BalanceRefreshStatus.CONFIRMED) {
                                    StatusBadgeTone.POSITIVE
                                } else {
                                    StatusBadgeTone.ERROR
                                },
                                textStyle = MaterialTheme.typography.labelSmall,
                                liveRegionMode = LiveRegionMode.Polite,
                                modifier = Modifier.testTag("balance_dialog_refresh_status"),
                            )
                        }
                    }
                }
            }
        }
        val noticesHeaderContent: @Composable () -> Unit = {
            ThemedSectionTitle(
                title = stringResource(R.string.commerce_session_payment_notices_section, notices.size),
                modifier = Modifier.padding(vertical = sectionExtraSpace),
            )
        }
        val emptyNoticesContent: @Composable () -> Unit = {
            Text(
                text = stringResource(R.string.payment_notices_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier
                    .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .testTag("balance_dialog_empty_notices"),
            )
        }
        val guardrailCardContent: @Composable () -> Unit = {
            BalanceGuardrailSummaryCard(
                spendGuardrails = spendGuardrails,
                todayOutflow = todayOutflow,
                onConfigure = { showGuardrailsDialog = true },
            )
        }
        val receiveLindenButtonContent: @Composable () -> Unit = {
            ThemedButton(
                onClick = { showReceiveLindenSheet = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = sectionExtraSpace)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("balance_dialog_receive_linden_button"),
                playInteractionSound = false,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.QrCode,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(
                    text = stringResource(FeatureSocialR.string.qr_pass_mode_request_linden),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        val openTransactionsButtonContent: @Composable () -> Unit = {
            if (onOpenTransactions != null) {
                ThemedButton(
                    onClick = onOpenTransactions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = sectionExtraSpace)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("balance_dialog_open_transactions_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Wallet,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        text = stringResource(R.string.commerce_balance_dialog_open_transactions),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val externalLinksContent: @Composable () -> Unit = {
            val buyLabel = stringResource(FeatureWorldToolsR.string.commerce_linden_payment_modal_buy_l)
            val historyLabel = stringResource(R.string.commerce_linden_payment_modal_transaction_history)
            val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                modifier = Modifier.padding(top = sectionExtraSpace),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = spacing,
                verticalSpacing = spacing,
                actions = buildList {
                    if (activeGrid.helperUri.isNotBlank() || buyCurrencyUrl != null) {
                        add(
                            AdaptiveCardButtonAction(
                                label = buyLabel,
                                onClick = { showBuyLindenSheet = true },
                                variant = if (onOpenTransactions != null) {
                                    ThemedButtonVariant.OUTLINED
                                } else {
                                    ThemedButtonVariant.PRIMARY
                                },
                                testTag = "balance_dialog_buy_l_button",
                            ),
                        )
                    }
                    if (transactionHistoryUrl != null) {
                        add(
                            AdaptiveCardButtonAction(
                                label = historyLabel,
                                onClick = { launchValidatedHttpsUrl(context, transactionHistoryUrl) },
                                variant = ThemedButtonVariant.OUTLINED,
                                testTag = "balance_dialog_history_button",
                            ),
                        )
                    }
                },
            )
        }
        CompactChromeAdaptiveList(
            items = notices,
            key = { it.id },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false))
                .testTag("balance_dialog_notices_list"),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            headerSlots = listOf(
                CompactChromeAdaptiveListSlot(key = "balance_summary_card", content = summaryCardContent),
                CompactChromeAdaptiveListSlot(key = "balance_notices_header", content = noticesHeaderContent),
            ),
            footerSlots = buildList {
                add(CompactChromeAdaptiveListSlot(key = "balance_guardrail_card", content = guardrailCardContent))
                if (selfId != null) {
                    add(CompactChromeAdaptiveListSlot(key = "balance_receive_linden_button", content = receiveLindenButtonContent))
                }
                if (onOpenTransactions != null) {
                    add(CompactChromeAdaptiveListSlot(key = "balance_open_transactions_button", content = openTransactionsButtonContent))
                }
                if (activeGrid.helperUri.isNotBlank() || buyCurrencyUrl != null || transactionHistoryUrl != null) {
                    add(CompactChromeAdaptiveListSlot(key = "balance_external_links", content = externalLinksContent))
                }
            },
            emptyContent = emptyNoticesContent,
        ) { notice ->
            PaymentNoticeRow(notice = notice, okColor = lp.ok, errColor = contentCs.error, infoColor = lp.info)
        }
    }

    if (showReceiveLindenSheet && selfId != null) {
        ResidentPassSheet(
            agentId = selfId,
            displayName = selfDisplayName,
            allowRequestLinden = true,
            initialMode = ResidentPassSheetMode.REQUEST_LINDEN,
            onCopyPayload = { payload, _ ->
                val _ = copyTextToClipboard(
                    context = context,
                    label = context.getString(FeatureSocialR.string.qr_pass_mode_request_linden),
                    text = payload,
                )
            },
            onDismiss = { showReceiveLindenSheet = false },
            onScanQrClick = {
                showReceiveLindenSheet = false
                launchBalanceQrScanner()
            },
        )
    }

    if (showGuardrailsDialog) {
        SpendGuardrailsConfigDialog(
            host = host,
            initialConfig = spendGuardrails,
            onDismiss = { showGuardrailsDialog = false },
            onSave = { updated ->
                host.updateLindenSpendGuardrails(updated)
                showGuardrailsDialog = false
            },
        )
    }

    if (showBuyLindenSheet) {
        BuyLindenSheet(
            activeGrid = activeGrid,
            currentBalance = balance,
            session = session,
            onDismiss = { showBuyLindenSheet = false },
            onPurchaseSuccess = {
                showBuyLindenSheet = false
                val _ = runConnectedSessionAction(session) {
                    requestRefresh()
                }
            },
        )
    }
}

@Composable
private fun BalanceGuardrailSummaryCard(
    spendGuardrails: LindenSpendGuardrailConfig,
    todayOutflow: Int,
    onConfigure: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val dailyCap = spendGuardrails.dailyCapLinden
    val overBy = if (dailyCap > 0) (todayOutflow - dailyCap).coerceAtLeast(0) else 0
    val isOverBudget = dailyCap > 0 && overBy > 0
    val modeLabel = stringResource(
        when (spendGuardrails.mode) {
            SpendGuardrailMode.SOFT_WARNING -> R.string.transactions_guardrails_mode_soft
            SpendGuardrailMode.HARD_BLOCK -> R.string.transactions_guardrails_mode_hard
        },
    )

    ThemedCard(
        accentBarColor = if (isOverBudget) cs.error else cs.primary,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("balance_dialog_guardrails_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.PermissionsShield,
                            contentDescription = null,
                            tint = if (isOverBudget) contentCs.error else contentCs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.transactions_guardrails_button),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(R.string.commerce_balance_guardrails_mode_format, modeLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("balance_dialog_guardrails_mode"),
                    )
                }
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                ThemedButton(
                    onClick = onConfigure,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("balance_dialog_guardrails_button"),
                ) {
                    Text(stringResource(R.string.commerce_balance_guardrails_configure))
                }
            }

            if (dailyCap > 0) {
                val ratio = (todayOutflow.toFloat() / dailyCap.toFloat()).coerceIn(0f, 1f)
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.5f,
                    valueWeight = 0.5f,
                    rowVerticalAlignment = Alignment.CenterVertically,
                    label = { labelModifier ->
                        Text(
                            text = stringResource(R.string.transactions_daily_budget_title),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = stringResource(R.string.transactions_daily_budget_progress, todayOutflow, dailyCap),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            color = if (isOverBudget) contentCs.error else contentCs.onSurface,
                            modifier = valueModifier.testTag("balance_dialog_guardrails_progress"),
                        )
                    },
                )
                ThemedLinearTrack(
                    progress = ratio,
                    fillColor = if (isOverBudget) contentCs.error else contentCs.primary,
                    contentDescription = stringResource(R.string.transactions_daily_budget_title),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isOverBudget) {
                    ThemedInlineStatusBanner(
                        message = stringResource(R.string.transactions_daily_budget_over, overBy),
                        tone = StatusBadgeTone.ERROR,
                        textStyle = MaterialTheme.typography.labelSmall,
                        liveRegionMode = LiveRegionMode.Assertive,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.commerce_balance_guardrails_no_daily_cap),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("balance_dialog_guardrails_no_cap"),
                )
            }
        }
    }
}

@Composable
internal fun PaymentNoticeRow(
    notice: PaymentNotice,
    okColor: androidx.compose.ui.graphics.Color,
    errColor: androidx.compose.ui.graphics.Color,
    infoColor: androidx.compose.ui.graphics.Color,
) {
    val currentLocale = Locale.getDefault()
    val timeText = remember(notice.timestampMs, currentLocale) {
        LocaleFormatters.formatLocalizedTime(notice.timestampMs, locale = currentLocale)
    }
    val statusColor = when (notice.status) {
        PaymentStatus.CONFIRMED, PaymentStatus.RECEIVED -> okColor
        PaymentStatus.FAILED -> errColor
        PaymentStatus.SENT -> infoColor
    }
    val statusLabel = stringResource(
        when (notice.status) {
            PaymentStatus.SENT -> R.string.commerce_payment_status_sent
            PaymentStatus.CONFIRMED -> R.string.commerce_payment_status_confirmed
            PaymentStatus.RECEIVED -> R.string.commerce_payment_status_received
            PaymentStatus.FAILED -> R.string.commerce_payment_status_failed
        },
    )
    val signedAmount = when (notice.direction) {
        PaymentDirection.OUTGOING -> LocaleFormatters.formatSignedLinden(-notice.amount, locale = currentLocale)

        PaymentDirection.INCOMING -> LocaleFormatters.formatSignedLinden(
            notice.amount,
            alwaysShowPositiveSign = true,
            locale = currentLocale,
        )

        PaymentDirection.SYSTEM -> if (notice.amount > 0) {
            LocaleFormatters.formatLinden(notice.amount, locale = currentLocale)
        } else {
            LocaleFormatters.isolateLtr("L$ —", locale = currentLocale)
        }
    }

    ThemedCard(
        modifier = Modifier.fillMaxWidth(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = notice.targetName
                        .takeIf { it.isNotBlank() }
                        ?.let { LocaleFormatters.isolateBidi(it, locale = currentLocale) }
                        ?: "—",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = signedAmount,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (notice.status == PaymentStatus.FAILED) errColor else contentCs.primary,
                )
            }
            AdaptiveCompactEntityHeader(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                leading = {
                    Icon(
                        imageVector = if (notice.status == PaymentStatus.FAILED) LinkpointIcons.Status.ErrorOutline else LinkpointIcons.Status.CheckCircle,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(14.dp),
                    )
                },
                title = {
                    val ownerMeta = if (!notice.isResident && !notice.ownerName.isNullOrBlank()) {
                        stringResource(
                            R.string.commerce_payment_notice_owner_prefix,
                            LocaleFormatters.isolateBidi(notice.ownerName.orEmpty(), locale = currentLocale),
                        )
                    } else {
                        null
                    }
                    val balanceMeta = notice.balanceAfter?.let {
                        stringResource(
                            R.string.commerce_payment_notice_balance_prefix,
                            LocaleFormatters.formatLinden(it, locale = currentLocale),
                        )
                    }
                    Text(
                        text = listOfNotNull(statusLabel, ownerMeta, balanceMeta).joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                },
                trailing = {
                    Text(
                        text = timeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                },
            )
            val detail = notice.description.ifBlank { notice.simulatorMessage }
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
