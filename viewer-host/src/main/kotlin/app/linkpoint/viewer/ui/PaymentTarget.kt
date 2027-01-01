package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.model.ObjectPayPrice
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.ui.components.LocaleFormatters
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

data class PaymentDraftEvaluation(
    val effectiveAmount: Int?,
    val usingCustomInput: Boolean,
    val validation: PaymentValidationResult,
)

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

        PaymentValidationResult.InvalidAmount -> ViewerHostBridge.stringRes(ViewerHostStringKey.COMMERCE_LINDEN_PAYMENT_ERROR_INVALID_AMOUNT)

        PaymentValidationResult.BalanceUnavailable -> ViewerHostBridge.stringRes(ViewerHostStringKey.COMMERCE_LINDEN_PAYMENT_ERROR_BALANCE_UNAVAILABLE)

        is PaymentValidationResult.InsufficientBalance -> ViewerHostBridge.stringRes(ViewerHostStringKey.COMMERCE_LINDEN_PAYMENT_ERROR_INSUFFICIENT_BALANCE)

        PaymentValidationResult.SelfTransferNotAllowed -> ViewerHostBridge.stringRes(ViewerHostStringKey.COMMERCE_LINDEN_PAYMENT_ERROR_SELF_TRANSFER)

        PaymentValidationResult.CustomAmountHidden -> ViewerHostBridge.stringRes(ViewerHostStringKey.COMMERCE_LINDEN_PAYMENT_ERROR_CUSTOM_AMOUNT_HIDDEN)

        PaymentValidationResult.ObjectNotPayable -> ViewerHostBridge.stringRes(ViewerHostStringKey.COMMERCE_LINDEN_PAYMENT_ERROR_OBJECT_NOT_PAYABLE)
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
        helperUri: String? = null,
    ): Boolean = (!helperUri.isNullOrBlank() || !buyCurrencyUrl.isNullOrBlank()) &&
        validation is PaymentValidationResult.InsufficientBalance

    const val BALANCE_REFRESH_TIMEOUT_MS: Long = 8_000L
    const val NAME_LOOKUP_TIMEOUT_MS: Long = 8_000L
}

/** Explicit two-step flow so `MoneyTransferRequest` is never sent on a single tap. */
enum class PaymentModalStep {
    ENTRY,
    CONFIRM,
}
