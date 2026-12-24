package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.QrCode2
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
import app.linkpoint.core.model.PaymentSubmissionResult
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.BlockKeypadUnitPosition
import app.linkpoint.viewer.ui.components.CommerceLedgerBreakdownCard
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.qr.ResidentPassSheet
import app.linkpoint.viewer.ui.qr.ResidentPassSheetMode
import app.linkpoint.viewer.ui.qr.rememberQrScannerLauncher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID

/** Target of an in-viewer L$ transfer opened via [ViewerHost.openPaymentModal]. */
sealed class PaymentTarget {
    abstract val targetId: UUID
    abstract val initialName: String
    abstract val isResident: Boolean

    data class Resident(
        val id: UUID,
        val name: String,
        val prefilledAmountLinden: Int? = null,
        val prefilledMemo: String? = null,
        val requiresResolvedName: Boolean = false,
    ) : PaymentTarget() {
        override val targetId: UUID get() = id
        override val initialName: String get() = name
        override val isResident: Boolean get() = true
    }

    data class InWorldObject(
        val id: UUID,
        val name: String,
        val localId: Long? = null,
        val ownerId: UUID? = null,
    ) : PaymentTarget() {
        override val targetId: UUID get() = id
        override val initialName: String get() = name
        override val isResident: Boolean get() = false
    }

    data class AssetUploadFee(
        val assetName: String,
        val assetTypeLabel: String,
        val quotedFeeLinden: Int,
        val targetFolderName: String? = null,
        val onConfirmUpload: () -> Unit,
        val onCancelUpload: () -> Unit = {},
    ) : PaymentTarget() {
        override val targetId: UUID get() = ASSET_UPLOAD_TARGET_ID
        override val initialName: String get() = assetName
        override val isResident: Boolean get() = false
    }

    data class BulkAssetUploadFee(
        val itemCount: Int,
        val assetTypeBreakdown: String,
        val totalFeeLinden: Int,
        val targetFolderName: String? = null,
        val onConfirmUpload: () -> Unit,
        val onCancelUpload: () -> Unit = {},
    ) : PaymentTarget() {
        override val targetId: UUID get() = ASSET_UPLOAD_TARGET_ID
        override val initialName: String get() = assetTypeBreakdown
        override val isResident: Boolean get() = false
    }

    companion object {
        val ASSET_UPLOAD_TARGET_ID: UUID = UUID(0L, 0L)
    }
}

/** Explicit two-step flow so `MoneyTransferRequest` is never sent on a single tap. */
enum class PaymentModalStep {
    ENTRY,
    CONFIRM,
}

data class PaymentDraftEvaluation(
    val effectiveAmount: Int?,
    val usingCustomInput: Boolean,
    val validation: PaymentValidationResult,
)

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

/**
 * Pure presentation & guardrail rules for [LindenPaymentModal], mirroring Official Viewer
 * `llfloaterpay.cpp` / `llpayinfo.h` (`PAY_HIDE = -1`, `PAY_DEFAULT = -2`, `[1, 5, 10, 20]`).
 */
object LindenPaymentModalDefaults {
    val RESIDENT_KEYPAD_PRESETS: List<Int> = listOf(50, 100, 250, 500)

    fun visiblePresetAmounts(isResident: Boolean, payPrice: ObjectPayPrice?): List<Int> = if (isResident) {
        ObjectPayPrice.DEFAULT_BUTTONS
    } else {
        payPrice?.visiblePresetButtons ?: emptyList()
    }

    fun keypadPresets(isResident: Boolean, payPrice: ObjectPayPrice?): List<Int> = if (isResident) {
        RESIDENT_KEYPAD_PRESETS
    } else {
        payPrice?.visiblePresetButtons?.takeIf { it.isNotEmpty() } ?: RESIDENT_KEYPAD_PRESETS
    }

    fun isCustomInputVisible(isResident: Boolean, payPrice: ObjectPayPrice?): Boolean = if (isResident) {
        true
    } else {
        payPrice?.allowCustomAmount == true
    }

    fun initialCustomInput(isResident: Boolean, payPrice: ObjectPayPrice?): String = if (isResident) {
        ""
    } else {
        payPrice?.suggestedCustomAmount?.toString().orEmpty()
    }

    fun sanitizeDigitsInput(raw: String, maxDigits: Int = 9): String = raw.filter(Char::isDigit).take(maxDigits)

    fun evaluateDraft(
        selectedPreset: Int?,
        customInput: String,
        currentBalance: Int?,
        isResident: Boolean,
        targetId: UUID,
        selfId: UUID?,
        payPrice: ObjectPayPrice?,
    ): PaymentDraftEvaluation {
        val trimmedCustom = customInput.trim()
        val usingCustom = selectedPreset == null || trimmedCustom.isNotEmpty()
        val parsedAmount = if (!usingCustom) {
            selectedPreset
        } else {
            PaymentValidator.parsePositiveAmount(trimmedCustom)
        }
        val rawEmpty = usingCustom && trimmedCustom.isEmpty()
        val validation = PaymentValidator.validate(
            amount = parsedAmount,
            rawInputEmpty = rawEmpty,
            currentBalance = currentBalance,
            isResident = isResident,
            targetId = targetId,
            selfId = selfId,
            payPrice = payPrice,
            usingCustomInput = usingCustom,
        )
        return PaymentDraftEvaluation(
            effectiveAmount = parsedAmount,
            usingCustomInput = usingCustom,
            validation = validation,
        )
    }

    fun evaluateAssetUploadFee(
        quotedFeeLinden: Int,
        currentBalance: Int?,
    ): PaymentValidationResult {
        if (quotedFeeLinden < 0) return PaymentValidationResult.InvalidAmount
        if (quotedFeeLinden == 0) return PaymentValidationResult.Valid(0)
        if (currentBalance == null) return PaymentValidationResult.BalanceUnavailable
        if (quotedFeeLinden > currentBalance) {
            return PaymentValidationResult.InsufficientBalance(
                available = currentBalance,
                requested = quotedFeeLinden,
            )
        }
        return PaymentValidationResult.Valid(quotedFeeLinden)
    }

    @StringRes
    fun validationMessageRes(validation: PaymentValidationResult): Int? = when (validation) {
        is PaymentValidationResult.Valid,
        PaymentValidationResult.EmptyAmount,
        -> null

        PaymentValidationResult.InvalidAmount -> R.string.commerce_linden_payment_error_invalid_amount

        PaymentValidationResult.BalanceUnavailable -> R.string.commerce_linden_payment_error_balance_unavailable

        is PaymentValidationResult.InsufficientBalance -> R.string.commerce_linden_payment_error_insufficient_balance

        PaymentValidationResult.SelfTransferNotAllowed -> R.string.commerce_linden_payment_error_self_transfer

        PaymentValidationResult.CustomAmountHidden -> R.string.commerce_linden_payment_error_custom_amount_hidden

        PaymentValidationResult.ObjectNotPayable -> R.string.commerce_linden_payment_error_object_not_payable
    }

    fun validationMessage(
        validation: PaymentValidationResult,
        resolveString: (resId: Int, args: Array<out Any>) -> String,
        locale: Locale = Locale.getDefault(),
    ): String? {
        val resId = validationMessageRes(validation) ?: return null
        return when (validation) {
            is PaymentValidationResult.InsufficientBalance -> resolveString(
                resId,
                arrayOf(
                    LocaleFormatters.formatLinden(validation.requested, locale = locale),
                    LocaleFormatters.formatLinden(validation.available, locale = locale),
                ),
            )

            PaymentValidationResult.InvalidAmount -> resolveString(
                resId,
                arrayOf(LocaleFormatters.formatLinden(1, locale = locale)),
            )

            else -> resolveString(resId, emptyArray())
        }
    }

    fun validationMessage(
        validation: PaymentValidationResult,
        context: Context,
        locale: Locale = Locale.getDefault(),
    ): String? = validationMessage(
        validation = validation,
        resolveString = { resId, args ->
            if (args.isEmpty()) context.getString(resId) else context.getString(resId, *args)
        },
        locale = locale,
    )

    fun isRecipientNameVerified(
        target: PaymentTarget,
        knownNames: Map<UUID, String>,
    ): Boolean {
        if (target !is PaymentTarget.Resident || !target.requiresResolvedName) return true
        return !knownNames[target.id].isNullOrBlank()
    }

    fun canAdvanceToConfirmation(
        step: PaymentModalStep,
        validation: PaymentValidationResult,
        isConnected: Boolean = true,
        recipientNameVerified: Boolean = true,
    ): Boolean = isConnected &&
        recipientNameVerified &&
        step == PaymentModalStep.ENTRY &&
        validation is PaymentValidationResult.Valid

    fun canTransmitMoneyTransfer(
        step: PaymentModalStep,
        validation: PaymentValidationResult,
        guardrailBlocked: Boolean = false,
        requiresGuardrailAck: Boolean = false,
        guardrailAcknowledged: Boolean = false,
        isConnected: Boolean = true,
        recipientNameVerified: Boolean = true,
    ): Boolean = isConnected &&
        recipientNameVerified &&
        step == PaymentModalStep.CONFIRM &&
        validation is PaymentValidationResult.Valid &&
        !guardrailBlocked &&
        (!requiresGuardrailAck || guardrailAcknowledged)

    fun shouldOfferBuyLinden(
        validation: PaymentValidationResult?,
        buyCurrencyUrl: String?,
    ): Boolean = !buyCurrencyUrl.isNullOrBlank() && validation is PaymentValidationResult.InsufficientBalance

    const val BALANCE_REFRESH_TIMEOUT_MS: Long = 8_000L
    const val NAME_LOOKUP_TIMEOUT_MS: Long = 8_000L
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
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    val objectOwners by session.objectOwners.collectAsStateWithLifecycle()
    val groupOwnedObjects by session.groupOwnedObjects.collectAsStateWithLifecycle()
    val groups by session.groups.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val biometricPaymentEnabled by host.biometricPaymentConfirmEnabled.collectAsStateWithLifecycle()
    val biometricPaymentThreshold by host.biometricPaymentThresholdLinden.collectAsStateWithLifecycle()
    val ledgerNotices by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()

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
            host.worldInput.textInputFocused = false
        }
    }

    LaunchedEffect(target, retryToken, isConnected) {
        if (!isConnected) {
            loadingPayPrice = false
            payPriceLoadFailed = false
            return@LaunchedEffect
        }
        if (session.balance.value == null) {
            val _ = runConnectedSessionAction(session) {
                session.refreshBalance()
            }
        }
        when (target) {
            is PaymentTarget.Resident -> {
                val _ = runConnectedSessionAction(session) {
                    session.ensureNamesRequested(listOf(target.id))
                }
                loadingPayPrice = false
                payPriceLoadFailed = false
            }

            is PaymentTarget.InWorldObject -> {
                if (payPrice != null && retryToken == 0) {
                    loadingPayPrice = false
                    payPriceLoadFailed = false
                    return@LaunchedEffect
                }
                loadingPayPrice = true
                payPriceLoadFailed = false
                val reply = try {
                    session.requestObjectPayPrice(target.id, target.ownerId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                payPrice = reply
                loadingPayPrice = false
                if (reply != null) {
                    if (!initialPayPriceApplied && customInput.isEmpty() && selectedPreset == null) {
                        customInput = LindenPaymentModalDefaults.initialCustomInput(false, reply)
                        selectedPreset = null
                    }
                    initialPayPriceApplied = true
                } else {
                    payPriceLoadFailed = session.isConnected()
                }
            }

            is PaymentTarget.AssetUploadFee,
            is PaymentTarget.BulkAssetUploadFee,
            -> {
                loadingPayPrice = false
                payPriceLoadFailed = false
            }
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

    val evaluation = remember(selectedPreset, customInput, balance, target, payPrice) {
        when (target) {
            is PaymentTarget.AssetUploadFee -> {
                val validation = LindenPaymentModalDefaults.evaluateAssetUploadFee(
                    quotedFeeLinden = target.quotedFeeLinden,
                    currentBalance = balance,
                )
                PaymentDraftEvaluation(
                    effectiveAmount = target.quotedFeeLinden,
                    usingCustomInput = false,
                    validation = validation,
                )
            }

            is PaymentTarget.BulkAssetUploadFee -> {
                val validation = LindenPaymentModalDefaults.evaluateAssetUploadFee(
                    quotedFeeLinden = target.totalFeeLinden,
                    currentBalance = balance,
                )
                PaymentDraftEvaluation(
                    effectiveAmount = target.totalFeeLinden,
                    usingCustomInput = false,
                    validation = validation,
                )
            }

            else -> LindenPaymentModalDefaults.evaluateDraft(
                selectedPreset = selectedPreset,
                customInput = customInput,
                currentBalance = balance,
                isResident = target.isResident,
                targetId = target.targetId,
                selfId = session.selfId,
                payPrice = payPrice,
            )
        }
    }

    val presets = remember(target.isResident, payPrice) {
        LindenPaymentModalDefaults.visiblePresetAmounts(target.isResident, payPrice)
    }
    val customVisible = remember(target.isResident, payPrice) {
        LindenPaymentModalDefaults.isCustomInputVisible(target.isResident, payPrice)
    }
    val validationText = localizedValidationMessage(evaluation.validation)
    val guardrailEvaluation = remember(
        evaluation.effectiveAmount,
        target,
        recipientName,
        ledgerNotices,
        spendGuardrails,
    ) {
        LindenSpendGuardrailEvaluator.evaluate(
            amount = evaluation.effectiveAmount ?: 0,
            targetId = target.targetId,
            targetName = recipientName,
            ledger = ledgerNotices,
            config = spendGuardrails,
            checkDuplicate = !target.isAssetUploadFeeTarget(),
        )
    }
    val currentGuardrailKey = "${evaluation.effectiveAmount}:$step"
    LaunchedEffect(currentGuardrailKey) {
        if (lastGuardrailKey != null && lastGuardrailKey != currentGuardrailKey) guardrailAcknowledged = false
        lastGuardrailKey = currentGuardrailKey
    }
    val hasUnsavedDraft = hasPaymentUnsavedDraft(target, payPrice, step, selectedPreset, customInput, paymentNote, guardrailAcknowledged)

    val effectiveAmount = evaluation.effectiveAmount
    val formattedAmount = effectiveAmount?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.isolateLtr("L$ —")
    val formattedBalance = balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.isolateLtr("L$ —")
    val projectedBalance = if (balance != null && effectiveAmount != null) balance!! - effectiveAmount else null
    val formattedProjectedBalance = projectedBalance?.let {
        LocaleFormatters.formatSignedLinden(it)
    } ?: LocaleFormatters.isolateLtr("L$ —")
    val insufficientFunds = evaluation.validation is PaymentValidationResult.InsufficientBalance ||
        (projectedBalance != null && projectedBalance < 0)

    ThemedCommerceConfirmationDialog(
        title = when {
            target is PaymentTarget.BulkAssetUploadFee -> stringResource(R.string.commerce_linden_payment_modal_bulk_upload_confirm_title)
            target is PaymentTarget.AssetUploadFee -> stringResource(R.string.commerce_linden_payment_modal_confirm_upload_fee)
            step == PaymentModalStep.CONFIRM -> stringResource(R.string.commerce_linden_payment_modal_confirm_title)
            else -> stringResource(R.string.commerce_linden_payment_modal_pay_title)
        },
        subtitle = when (target) {
            is PaymentTarget.BulkAssetUploadFee -> stringResource(R.string.commerce_linden_payment_modal_bulk_upload_subtitle)

            is PaymentTarget.AssetUploadFee -> stringResource(
                R.string.commerce_linden_payment_modal_asset_upload_subtitle,
                LocaleFormatters.isolateBidi(target.assetTypeLabel),
            )

            is PaymentTarget.Resident -> stringResource(R.string.commerce_linden_payment_modal_resident_transfer_subtitle)

            is PaymentTarget.InWorldObject -> stringResource(R.string.commerce_linden_payment_modal_object_payment_subtitle)
        },
        onDismissRequest = handleDismiss,
        canDismiss = !authenticatingBiometric && !hasUnsavedDraft,
        dismissOnBackPress = !authenticatingBiometric,
        onDismissBlocked = {
            if (authenticatingBiometric) {
                submitError = context.getString(R.string.commerce_linden_payment_biometric_required_notice, effectiveAmount ?: 0)
            } else if (hasUnsavedDraft) {
                showDiscardConfirm = true
            }
        },
        modifier = Modifier.testTag("linden_payment_modal"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "payment_reconnecting_banner")
            }

            PaymentTargetSummaryCard(
                target = target,
                recipientName = recipientName,
                ownerDisplayName = ownerDisplayName,
                dailyCapLinden = spendGuardrails.dailyCapLinden,
                todayOutflowLinden = guardrailEvaluation.todayOutflowLinden,
                exceedsDailyCap = guardrailEvaluation.exceedsDailyCap,
                verifyingRecipientName = verifyingRecipientName,
                nameLookupTimedOut = nameLookupTimedOut,
                isConnected = isConnected,
                onRetryRecipientLookup = { retryToken++ },
            )

            // Itemized Amount, Current Balance, and Projected Balance ledger card
            CommerceLedgerBreakdownCard(
                amountLabel = stringResource(R.string.commerce_ledger_amount),
                amountValue = formattedAmount,
                amountTestTag = "payment_ledger_amount",
                amountIsError = insufficientFunds,
                currentBalanceLabel = stringResource(R.string.commerce_linden_payment_modal_current_balance),
                currentBalanceValue = formattedBalance,
                currentBalanceTestTag = "payment_current_balance",
                currentBalanceIsError = insufficientFunds,
                projectedBalanceLabel = stringResource(R.string.commerce_ledger_projected_balance),
                projectedBalanceValue = formattedProjectedBalance,
                projectedBalanceTestTag = "payment_projected_balance",
                projectedBalanceIsError = projectedBalance != null && projectedBalance < 0,
                currentBalanceTrailingAction = {
                    ThemedIconButton(
                        enabled = isConnected,
                        onClick = {
                            val _ = runConnectedSessionAction(session) {
                                session.refreshBalance()
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("payment_modal_refresh_balance"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = stringResource(R.string.commerce_refresh_linden_balance_cd),
                            tint = cs.onSurfaceVariant,
                        )
                    }
                },
            )

            when {
                target is PaymentTarget.InWorldObject && loadingPayPrice -> {
                    LinkpointLoadingState(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_pay_price_loading"),
                        layout = LinkpointLoadingLayout.Block,
                        label = stringResource(R.string.loading_pay_price),
                    )
                }

                target is PaymentTarget.InWorldObject && payPriceLoadFailed && payPrice == null -> {
                    Text(
                        text = stringResource(R.string.pay_price_load_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    ThemedFlowActionRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    ) {
                        ThemedButton(
                            onClick = handleDismiss,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) { Text(stringResource(R.string.commerce_inventory_shopping_too_close)) }
                        ThemedButton(
                            enabled = isConnected,
                            onClick = { retryToken++ },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("payment_retry_pay_price"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) { Text(stringResource(R.string.action_retry)) }
                    }
                }

                target is PaymentTarget.InWorldObject && payPrice?.isPayable == false -> {
                    Text(
                        text = stringResource(R.string.commerce_linden_payment_modal_this_object_has_hidden_all),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("payment_not_payable_message"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        ThemedButton(
                            onClick = handleDismiss,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) { Text(stringResource(R.string.commerce_inventory_shopping_too_close)) }
                    }
                }

                step == PaymentModalStep.ENTRY -> {
                    if (presets.isNotEmpty()) {
                        ThemedSectionTitle(
                            stringResource(
                                if (target.isResident) {
                                    R.string.commerce_linden_payment_modal_quick_amounts
                                } else {
                                    R.string.commerce_linden_payment_modal_vendor_amounts
                                },
                            ),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectableGroup(),
                        ) {
                            for (amt in presets) {
                                val isSelected = selectedPreset == amt && customInput.isEmpty()
                                ThemedHudChip(
                                    label = LocaleFormatters.formatLinden(amt),
                                    icon = Icons.Filled.AttachMoney,
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        selectedPreset = amt
                                        customInput = ""
                                        submitError = null
                                        submitRejectedReason = null
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("payment_preset_$amt"),
                                )
                            }
                        }
                    }

                    val customAmountError = if (customVisible && customInput.isNotEmpty() && evaluation.validation !is PaymentValidationResult.Valid) {
                        validationText
                    } else {
                        null
                    }
                    if (customVisible) {
                        val look = LocalLinkpointLook.current
                        val keypadTriggerCd = stringResource(R.string.commerce_linden_payment_keypad_trigger_cd)
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.CARD,
                                shape = look.tileShape,
                                containerColor = cs.surfaceContainerLowest,
                                border = look.borderStroke(
                                    if (customAmountError != null) cs.error else cs.outlineVariant,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .audioClickable(
                                        role = Role.Button,
                                        onClickLabel = keypadTriggerCd,
                                    ) {
                                        showCustomAmountKeypad = true
                                    }
                                    .linkpointFieldError(customAmountError)
                                    .testTag("payment_custom_amount_input"),
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                                            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Text(
                                            text = stringResource(R.string.commerce_linden_payment_modal_custom_l_amount),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (customAmountError != null) cs.error else cs.onSurfaceVariant,
                                        )
                                        if (customInput.isNotEmpty()) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                            ) {
                                                Text(
                                                    text = "L$",
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontFamily = look.monoFontFamily,
                                                        fontWeight = FontWeight.Medium,
                                                    ),
                                                    color = cs.onSurfaceVariant,
                                                )
                                                Text(
                                                    text = customInput,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontFamily = look.monoFontFamily,
                                                        fontWeight = FontWeight.SemiBold,
                                                    ),
                                                    color = if (customAmountError != null) cs.error else cs.primary,
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = stringResource(R.string.commerce_linden_payment_keypad_tap_hint),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = cs.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.TilesGrid,
                                        contentDescription = null,
                                        tint = cs.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                            if (customAmountError != null) {
                                Text(
                                    text = customAmountError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.error,
                                    modifier = Modifier
                                        .linkpointAssertiveAlert()
                                        .testTag("payment_validation_error"),
                                )
                            }
                        }
                    }

                    if (target.isResident) {
                        ThemedTextField(
                            value = paymentNote,
                            onValueChange = {
                                paymentNote = it.take(PaymentValidator.MAX_DESCRIPTION_BYTES)
                            },
                            label = { Text(stringResource(R.string.commerce_linden_payment_modal_payment_note_optional)) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .onFocusChanged { host.worldInput.textInputFocused = it.isFocused }
                                .testTag("payment_description_input"),
                        )
                    }

                    val inlineIssue = submitError ?: validationText?.takeIf { customAmountError == null }
                    if (inlineIssue != null) {
                        Text(
                            text = inlineIssue,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier
                                .linkpointAssertiveAlert()
                                .testTag("payment_validation_error"),
                        )
                    }
                    if (
                        LindenPaymentModalDefaults.shouldOfferBuyLinden(
                            validation = evaluation.validation,
                            buyCurrencyUrl = buyCurrencyUrl,
                        ) && buyCurrencyUrl != null
                    ) {
                        ThemedButton(
                            onClick = { launchValidatedHttpsUrl(context, buyCurrencyUrl) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("payment_entry_buy_l_button"),
                        ) {
                            Text(stringResource(R.string.commerce_linden_payment_modal_buy_l))
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    val canReview = LindenPaymentModalDefaults.canAdvanceToConfirmation(
                        step = step,
                        validation = evaluation.validation,
                        isConnected = isConnected,
                        recipientNameVerified = recipientNameVerified,
                    )
                    val validAmt = (evaluation.validation as? PaymentValidationResult.Valid)?.amount
                    ThemedFlowActionRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    ) {
                        ThemedButton(
                            onClick = { if (hasUnsavedDraft) showDiscardConfirm = true else handleDismiss() },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("payment_cancel_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(R.string.commerce_grid_search_cancel))
                        }
                        ThemedButton(
                            enabled = canReview,
                            onClick = {
                                submitError = null
                                submitRejectedReason = null
                                step = PaymentModalStep.CONFIRM
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("payment_review_button"),
                        ) {
                            Text(
                                if (validAmt != null) {
                                    stringResource(
                                        R.string.commerce_linden_payment_modal_review_amount,
                                        LocaleFormatters.formatLinden(validAmt),
                                    )
                                } else {
                                    stringResource(R.string.commerce_linden_payment_modal_review_payment)
                                },
                            )
                        }
                    }
                }

                step == PaymentModalStep.CONFIRM -> {
                    val confirmedAmount = evaluation.effectiveAmount ?: 0
                    val cleanNote = PaymentValidator.sanitizeDescription(paymentNote)
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        borderColor = lp.warn,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("payment_confirmation_summary"),
                    ) {
                        PaymentConfirmationSummaryRows(
                            target = target,
                            recipientName = recipientName,
                            ownerDisplayName = ownerDisplayName,
                            confirmedAmount = confirmedAmount,
                            balance = balance,
                            cleanNote = cleanNote,
                            verifyingRecipientName = verifyingRecipientName,
                        )
                    }

                    val confirmIssue = submitError ?: validationText
                    if (guardrailEvaluation.hasAnyAlert) {
                        SpendGuardrailBanner(
                            evaluation = guardrailEvaluation,
                            paymentAmount = confirmedAmount,
                            acknowledged = guardrailAcknowledged,
                            onAcknowledgedChange = { guardrailAcknowledged = it },
                            bannerTestTag = "payment_guardrail_banner",
                            ackToggleTestTag = "payment_guardrail_ack_toggle",
                            onAdjustGuardrails = { showGuardrailsDialog = true },
                            adjustGuardrailsTestTag = "payment_guardrail_adjust_button",
                        )
                    }
                    val paymentGateDecision = remember(
                        biometricPaymentEnabled,
                        confirmedAmount,
                        biometricPaymentThreshold,
                        target,
                    ) {
                        if (target.isAssetUploadFeeTarget()) {
                            GateDecision.AllowDirectly
                        } else {
                            BiometricGatePolicy.evaluatePaymentGate(
                                enabled = biometricPaymentEnabled,
                                amountLinden = confirmedAmount,
                                thresholdLinden = biometricPaymentThreshold,
                                capability = BiometricGate.capability(context),
                            )
                        }
                    }
                    if (paymentGateDecision is GateDecision.RequirePrompt) {
                        Text(
                            text = stringResource(
                                R.string.commerce_linden_payment_biometric_required_notice,
                                confirmedAmount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("payment_biometric_required_notice"),
                        )
                    }
                    if (confirmIssue != null) {
                        Text(
                            text = confirmIssue,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier
                                .linkpointAssertiveAlert()
                                .testTag("payment_confirm_error"),
                        )
                    }
                    val offerConfirmBuyLinden =
                        LindenPaymentModalDefaults.shouldOfferBuyLinden(
                            validation = evaluation.validation,
                            buyCurrencyUrl = buyCurrencyUrl,
                        ) || LindenPaymentModalDefaults.shouldOfferBuyLinden(
                            validation = submitRejectedReason,
                            buyCurrencyUrl = buyCurrencyUrl,
                        )
                    if (offerConfirmBuyLinden && buyCurrencyUrl != null) {
                        ThemedButton(
                            onClick = { launchValidatedHttpsUrl(context, buyCurrencyUrl) },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("payment_confirm_buy_l_button"),
                        ) {
                            Text(stringResource(R.string.commerce_linden_payment_modal_buy_l))
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    val canConfirmSend =
                        LindenPaymentModalDefaults.canTransmitMoneyTransfer(
                            step = step,
                            validation = evaluation.validation,
                            guardrailBlocked = guardrailEvaluation.isHardBlocked,
                            requiresGuardrailAck = guardrailEvaluation.requiresExplicitConfirmation,
                            guardrailAcknowledged = guardrailAcknowledged,
                            isConnected = isConnected,
                            recipientNameVerified = recipientNameVerified,
                        ) && !authenticatingBiometric
                    val biometricPromptTitle = stringResource(
                        R.string.commerce_linden_payment_biometric_title,
                        confirmedAmount,
                    )
                    val biometricPromptSubtitle = stringResource(
                        R.string.commerce_linden_payment_biometric_subtitle,
                        confirmedAmount,
                        LocaleFormatters.isolateBidi(recipientName),
                    )
                    val biometricCancelledMsg = stringResource(
                        R.string.commerce_linden_payment_biometric_cancelled,
                    )
                    val transmitConfirmedPayment: () -> Unit = {
                        val result = session.submitConfirmedPayment(
                            targetId = target.targetId,
                            targetName = recipientName,
                            amount = confirmedAmount,
                            isResident = target.isResident,
                            ownerName = ownerDisplayName?.takeIf { it != "—" },
                            description = cleanNote,
                            usingCustomInput = evaluation.usingCustomInput,
                        )
                        when (result) {
                            is PaymentSubmissionResult.Sent -> {
                                submitRejectedReason = null
                                onDismiss()
                            }

                            is PaymentSubmissionResult.Rejected -> {
                                submitRejectedReason = result.reason
                                submitError = LindenPaymentModalDefaults.validationMessage(result.reason, context)
                                    ?: context.getString(R.string.commerce_linden_payment_error_rejected_locally)
                            }

                            PaymentSubmissionResult.Disconnected -> {
                                submitRejectedReason = null
                                submitError = context.getString(R.string.commerce_linden_payment_error_disconnected)
                            }
                        }
                    }
                    ThemedFlowActionRow(
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    ) {
                        if (target.isAssetUploadFeeTarget()) {
                            ThemedButton(
                                onClick = handleDismiss,
                                enabled = !authenticatingBiometric,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("payment_cancel_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.commerce_grid_search_cancel))
                            }
                        } else {
                            ThemedButton(
                                onClick = {
                                    submitError = null
                                    submitRejectedReason = null
                                    step = PaymentModalStep.ENTRY
                                },
                                enabled = !authenticatingBiometric,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("payment_back_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(R.string.commerce_linden_payment_modal_back))
                            }
                        }
                        ThemedButton(
                            enabled = canConfirmSend,
                            onClick = {
                                if (target is PaymentTarget.AssetUploadFee) {
                                    uploadConfirmed = true
                                    onDismiss()
                                    target.onConfirmUpload()
                                } else if (target is PaymentTarget.BulkAssetUploadFee) {
                                    uploadConfirmed = true
                                    onDismiss()
                                    target.onConfirmUpload()
                                } else {
                                    val gateDecision = BiometricGatePolicy.evaluatePaymentGate(
                                        enabled = biometricPaymentEnabled,
                                        amountLinden = confirmedAmount,
                                        thresholdLinden = biometricPaymentThreshold,
                                        capability = BiometricGate.capability(context),
                                    )
                                    when (gateDecision) {
                                        GateDecision.AllowDirectly,
                                        is GateDecision.FallbackUnavailable,
                                        -> transmitConfirmedPayment()

                                        GateDecision.RequirePrompt -> {
                                            submitError = null
                                            submitRejectedReason = null
                                            val attempt = biometricAttemptGuard.begin()
                                            authenticatingBiometric = true
                                            BiometricGate.authenticate(
                                                context = context,
                                                title = biometricPromptTitle,
                                                subtitle = biometricPromptSubtitle,
                                            ) { authResult ->
                                                if (biometricAttemptGuard.isCurrent(attempt)) {
                                                    authenticatingBiometric = false
                                                    when (authResult) {
                                                        BiometricAuthResult.Succeeded,
                                                        is BiometricAuthResult.NotAvailable,
                                                        -> transmitConfirmedPayment()

                                                        BiometricAuthResult.Cancelled -> {
                                                            submitError = biometricCancelledMsg
                                                        }

                                                        is BiometricAuthResult.Failed -> {
                                                            submitError = context.getString(
                                                                R.string.commerce_linden_payment_biometric_failed,
                                                                authResult.message,
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("payment_confirm_send_button"),
                        ) {
                            val formattedConfirmedAmount = LocaleFormatters.isolateLtr(
                                LocaleFormatters.formatInteger(confirmedAmount),
                            )
                            Text(
                                if (target.isAssetUploadFeeTarget()) {
                                    stringResource(R.string.commerce_linden_payment_modal_confirm_upload_l, formattedConfirmedAmount)
                                } else {
                                    stringResource(R.string.commerce_linden_payment_modal_confirm_pay_l, formattedConfirmedAmount)
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCustomAmountKeypad && customVisible && step == PaymentModalStep.ENTRY) {
        val keypadPresets = remember(target.isResident, payPrice) {
            LindenPaymentModalDefaults.keypadPresets(target.isResident, payPrice)
        }
        val keypadSubtitle = if (balance != null) {
            stringResource(R.string.commerce_linden_payment_keypad_balance_subtitle, formattedBalance)
        } else {
            stringResource(R.string.commerce_linden_payment_keypad_subtitle)
        }
        BlockKeypadDialog(
            title = stringResource(R.string.commerce_linden_payment_keypad_title),
            subtitle = keypadSubtitle,
            systemCode = "FIN-01-SEND",
            unit = "L$",
            unitPosition = BlockKeypadUnitPosition.PREFIX,
            minValue = 1,
            maxValue = balance,
            presets = keypadPresets,
            initialValue = customInput.toIntOrNull(),
            onConfirm = { amount ->
                customInput = amount.toString()
                selectedPreset = null
                submitError = null
                submitRejectedReason = null
                showCustomAmountKeypad = false
            },
            onDismiss = { showCustomAmountKeypad = false },
        )
    }

    LindenPaymentSecondaryDialogs(
        host = host,
        spendGuardrails = spendGuardrails,
        showGuardrailsDialog = showGuardrailsDialog,
        showDiscardConfirm = showDiscardConfirm && !authenticatingBiometric,
        onDismissGuardrails = { showGuardrailsDialog = false },
        onSaveGuardrails = { updated ->
            host.updateLindenSpendGuardrails(updated)
            guardrailAcknowledged = false
            showGuardrailsDialog = false
        },
        onDiscard = {
            showDiscardConfirm = false
            handleDismiss()
        },
        onKeepEditing = { showDiscardConfirm = false },
    )
}

private fun PaymentTarget.isAssetUploadFeeTarget(): Boolean = this is PaymentTarget.AssetUploadFee || this is PaymentTarget.BulkAssetUploadFee

@Composable
private fun PaymentConfirmationSummaryRows(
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

private fun hasPaymentUnsavedDraft(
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
private fun LindenPaymentSecondaryDialogs(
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
            Text(
                text = stringResource(
                    if (nameLookupTimedOut) {
                        R.string.commerce_linden_payment_modal_verifying_recipient_timeout
                    } else {
                        R.string.commerce_linden_payment_modal_verifying_recipient_hint
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = if (nameLookupTimedOut) cs.error else cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("payment_recipient_verification_status"),
            )
            ThemedButton(
                enabled = isConnected,
                onClick = onRetryRecipientLookup,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("payment_retry_recipient_name"),
            ) {
                Text(stringResource(R.string.action_retry))
            }
        }
    }

    if (target is PaymentTarget.InWorldObject) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.commerce_linden_payment_modal_owner),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = ownerDisplayName?.let { LocaleFormatters.isolateBidi(it) } ?: "—",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.testTag("payment_owner_name"),
            )
        }
    }
}

@Composable
private fun localizedValidationMessage(validation: PaymentValidationResult): String? {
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
        Text(
            text = value,
            style = if (emphasize) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
            fontWeight = if (emphasize) FontWeight.Bold else FontWeight.Medium,
            color = if (emphasize) cs.primary else cs.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PaymentTargetSummaryCard(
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
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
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
            Text(
                text = if (dailyCapLinden > 0) {
                    stringResource(
                        R.string.commerce_spend_today_with_cap,
                        todayOutflowLinden,
                        dailyCapLinden,
                    )
                } else {
                    stringResource(
                        R.string.commerce_spend_today_summary,
                        todayOutflowLinden,
                    )
                },
                style = MaterialTheme.typography.labelMedium,
                color = if (exceedsDailyCap) cs.error else cs.onSurfaceVariant,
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
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .testTag("balance_dialog_notices_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                item(key = "balance_reconnecting_banner") {
                    SimulatorReconnectingBanner(testTag = "balance_reconnecting_banner")
                }
            }

            item(key = "balance_summary_card") {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    borderColor = cs.outlineVariant,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.commerce_linden_payment_modal_current_balance),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                )
                                Text(
                                    text = balance?.let { LocaleFormatters.formatLinden(it) }
                                        ?: LocaleFormatters.isolateLtr(stringResource(R.string.commerce_linden_placeholder)),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = cs.primary,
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
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (isRefreshing) {
                                            R.string.commerce_balance_refreshing
                                        } else {
                                            R.string.commerce_linden_payment_modal_refresh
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
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (refreshStatus == BalanceRefreshStatus.CONFIRMED) lp.ok else cs.error,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .linkpointPoliteStatus()
                                        .testTag("balance_dialog_refresh_status"),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "balance_guardrail_card") {
                BalanceGuardrailSummaryCard(
                    spendGuardrails = spendGuardrails,
                    todayOutflow = todayOutflow,
                    onConfigure = { showGuardrailsDialog = true },
                )
            }

            if (selfId != null) {
                item(key = "balance_receive_linden_button") {
                    ThemedButton(
                        onClick = { showReceiveLindenSheet = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("balance_dialog_receive_linden_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.QrCode2,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.qr_pass_mode_request_linden),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (onOpenTransactions != null) {
                item(key = "balance_open_transactions_button") {
                    ThemedButton(
                        onClick = onOpenTransactions,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("balance_dialog_open_transactions_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Wallet,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.commerce_balance_dialog_open_transactions),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (buyCurrencyUrl != null || transactionHistoryUrl != null) {
                item(key = "balance_external_links") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        if (buyCurrencyUrl != null) {
                            val buyButtonVariant = if (onOpenTransactions != null) {
                                ThemedButtonVariant.OUTLINED
                            } else {
                                ThemedButtonVariant.PRIMARY
                            }
                            ThemedButton(
                                onClick = { launchValidatedHttpsUrl(context, buyCurrencyUrl) },
                                variant = buyButtonVariant,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("balance_dialog_buy_l_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.commerce_linden_payment_modal_buy_l),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (transactionHistoryUrl != null) {
                            ThemedButton(
                                onClick = { launchValidatedHttpsUrl(context, transactionHistoryUrl) },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("balance_dialog_history_button"),
                            ) {
                                Text(
                                    text = stringResource(R.string.commerce_linden_payment_modal_transaction_history),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "balance_notices_header") {
                ThemedSectionTitle(stringResource(R.string.commerce_session_payment_notices_section, notices.size))
            }

            if (notices.isEmpty()) {
                item(key = "balance_notices_empty") {
                    Text(
                        text = stringResource(R.string.payment_notices_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("balance_dialog_empty_notices"),
                    )
                }
            } else {
                items(notices, key = { it.id }) { notice ->
                    PaymentNoticeRow(notice = notice, okColor = lp.ok, errColor = cs.error, infoColor = lp.info)
                }
            }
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
                    label = context.getString(R.string.qr_pass_mode_request_linden),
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
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("balance_dialog_guardrails_card"),
    ) {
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
                            tint = if (isOverBudget) cs.error else cs.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.transactions_guardrails_button),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(R.string.commerce_balance_guardrails_mode_format, modeLabel),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.transactions_daily_budget_title),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.transactions_daily_budget_progress, todayOutflow, dailyCap),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (isOverBudget) cs.error else cs.onSurface,
                        modifier = Modifier.testTag("balance_dialog_guardrails_progress"),
                    )
                }
                ThemedLinearTrack(
                    progress = ratio,
                    fillColor = if (isOverBudget) cs.error else cs.primary,
                    contentDescription = stringResource(R.string.transactions_daily_budget_title),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isOverBudget) {
                    Text(
                        text = stringResource(R.string.transactions_daily_budget_over, overBy),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.error,
                        modifier = Modifier.linkpointAssertiveAlert(),
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.commerce_balance_guardrails_no_daily_cap),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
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
    val cs = MaterialTheme.colorScheme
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

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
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
                    color = if (notice.status == PaymentStatus.FAILED) errColor else cs.primary,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Icon(
                        imageVector = if (notice.status == PaymentStatus.FAILED) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = statusColor,
                        modifier = Modifier.size(14.dp),
                    )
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
                        color = cs.onSurfaceVariant,
                    )
                }
                Text(
                    text = timeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            val detail = notice.description.ifBlank { notice.simulatorMessage }
            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
