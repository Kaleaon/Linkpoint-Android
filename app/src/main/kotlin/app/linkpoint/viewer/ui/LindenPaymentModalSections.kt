package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ObjectPayPrice
import app.linkpoint.core.model.PaymentSubmissionResult
import app.linkpoint.core.model.PaymentValidationResult
import app.linkpoint.core.model.PaymentValidator
import app.linkpoint.core.model.SpendCategoryClassifier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.AccountAccentColor
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.shoppingWishlistController
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccountRoleBadgePill
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.BlockKeypadUnitPosition
import app.linkpoint.viewer.ui.components.BuyLindenSheet
import app.linkpoint.viewer.ui.components.BuyLindenSheetLogic
import app.linkpoint.viewer.ui.components.CommerceLedgerBreakdownCard
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.rememberResolvedAccountAccentColor
import app.linkpoint.viewer.ui.components.resolveAccountAccentContainerColor
import kotlinx.coroutines.CancellationException
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal class LindenPaymentModalState(
    val host: ViewerHost,
    val target: PaymentTarget,
    val onDismiss: () -> Unit,
    val session: ViewerSession,
    val context: android.content.Context,
    val cs: ColorScheme,
    val lp: LinkpointColors,
    val balance: Int?,
    val isConnected: Boolean,
    val payBlockedByRlva: Boolean = false,
    val payBlockedMessage: String? = null,
    val guestHandoffActive: Boolean = false,
    val payingFromName: String = "",
    val payingFromAccent: AccountAccentColor = AccountAccentColor.CYAN,
    val payingFromRoleBadge: String? = null,
    val biometricPaymentEnabled: Boolean,
    val biometricPaymentThreshold: Int,
    val spendGuardrails: LindenSpendGuardrailConfig,
    val activeGrid: Grid,
    val buyCurrencyUrl: String?,
    val targetKey: String,
    val biometricAttemptGuard: BiometricPaymentAttemptGuard,
    val handleDismiss: () -> Unit,
    val recipientNameVerified: Boolean,
    val verifyingRecipientName: Boolean,
    val recipientName: String,
    val ownerDisplayName: String?,
    val evaluation: PaymentDraftEvaluation,
    val presets: List<Int>,
    val customVisible: Boolean,
    val validationText: String?,
    val guardrailEvaluation: SpendGuardrailEvaluation,
    val hasUnsavedDraft: Boolean,
    val effectiveAmount: Int?,
    val formattedAmount: String,
    val formattedBalance: String,
    val projectedBalance: Int?,
    val formattedProjectedBalance: String,
    val insufficientFunds: Boolean,
    val getStep: () -> PaymentModalStep,
    val setStep: (PaymentModalStep) -> Unit,
    val getPayPrice: () -> ObjectPayPrice?,
    val setPayPrice: (ObjectPayPrice?) -> Unit,
    val getLoadingPayPrice: () -> Boolean,
    val setLoadingPayPrice: (Boolean) -> Unit,
    val getPayPriceLoadFailed: () -> Boolean,
    val setPayPriceLoadFailed: (Boolean) -> Unit,
    val getRetryToken: () -> Int,
    val setRetryToken: (Int) -> Unit,
    val getUploadConfirmed: () -> Boolean,
    val setUploadConfirmed: (Boolean) -> Unit,
    val getSelectedPreset: () -> Int?,
    val setSelectedPreset: (Int?) -> Unit,
    val getCustomInput: () -> String,
    val setCustomInput: (String) -> Unit,
    val getPaymentNote: () -> String,
    val setPaymentNote: (String) -> Unit,
    val getInitialPayPriceApplied: () -> Boolean,
    val setInitialPayPriceApplied: (Boolean) -> Unit,
    val getSubmitError: () -> String?,
    val setSubmitError: (String?) -> Unit,
    val getSubmitRejectedReason: () -> PaymentValidationResult?,
    val setSubmitRejectedReason: (PaymentValidationResult?) -> Unit,
    val getAuthenticatingBiometric: () -> Boolean,
    val setAuthenticatingBiometric: (Boolean) -> Unit,
    val getGuardrailAcknowledged: () -> Boolean,
    val setGuardrailAcknowledged: (Boolean) -> Unit,
    val getShowGuardrailsDialog: () -> Boolean,
    val setShowGuardrailsDialog: (Boolean) -> Unit,
    val getShowDiscardConfirm: () -> Boolean,
    val setShowDiscardConfirm: (Boolean) -> Unit,
    val getShowCustomAmountKeypad: () -> Boolean,
    val setShowCustomAmountKeypad: (Boolean) -> Unit,
    val getShowBuyLindenSheet: () -> Boolean,
    val setShowBuyLindenSheet: (Boolean) -> Unit,
    val getNameLookupTimedOut: () -> Boolean,
    val setNameLookupTimedOut: (Boolean) -> Unit,
) {
    var step: PaymentModalStep get() = getStep()
        set(v) = setStep(v)
    var payPrice: ObjectPayPrice? get() = getPayPrice()
        set(v) = setPayPrice(v)
    var loadingPayPrice: Boolean get() = getLoadingPayPrice()
        set(v) = setLoadingPayPrice(v)
    var payPriceLoadFailed: Boolean get() = getPayPriceLoadFailed()
        set(v) = setPayPriceLoadFailed(v)
    var retryToken: Int get() = getRetryToken()
        set(v) = setRetryToken(v)
    var uploadConfirmed: Boolean get() = getUploadConfirmed()
        set(v) = setUploadConfirmed(v)
    var selectedPreset: Int? get() = getSelectedPreset()
        set(v) = setSelectedPreset(v)
    var customInput: String get() = getCustomInput()
        set(v) = setCustomInput(v)
    var paymentNote: String get() = getPaymentNote()
        set(v) = setPaymentNote(v)
    var initialPayPriceApplied: Boolean get() = getInitialPayPriceApplied()
        set(v) = setInitialPayPriceApplied(v)
    var submitError: String? get() = getSubmitError()
        set(v) = setSubmitError(v)
    var submitRejectedReason: PaymentValidationResult? get() = getSubmitRejectedReason()
        set(v) = setSubmitRejectedReason(v)
    var authenticatingBiometric: Boolean get() = getAuthenticatingBiometric()
        set(v) = setAuthenticatingBiometric(v)
    var guardrailAcknowledged: Boolean get() = getGuardrailAcknowledged()
        set(v) = setGuardrailAcknowledged(v)
    var showGuardrailsDialog: Boolean get() = getShowGuardrailsDialog()
        set(v) = setShowGuardrailsDialog(v)
    var showDiscardConfirm: Boolean get() = getShowDiscardConfirm()
        set(v) = setShowDiscardConfirm(v)
    var showCustomAmountKeypad: Boolean get() = getShowCustomAmountKeypad()
        set(v) = setShowCustomAmountKeypad(v)
    var showBuyLindenSheet: Boolean get() = getShowBuyLindenSheet()
        set(v) = setShowBuyLindenSheet(v)
    var nameLookupTimedOut: Boolean get() = getNameLookupTimedOut()
        set(v) = setNameLookupTimedOut(v)
}

@Composable
internal fun LindenPaymentModalEffects(state: LindenPaymentModalState) {
    with(state) {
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
    }
}

@Composable
internal fun LindenPaymentStepContent(state: LindenPaymentModalState) {
    with(state) {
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
                    ) { Text(stringResource(UiComponentsR.string.action_retry)) }
                }
            }

            target is PaymentTarget.InWorldObject && payPrice?.isPayable == false -> {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.commerce_linden_payment_modal_this_object_has_hidden_all),
                    modifier = Modifier.testTag("payment_not_payable_message"),
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodyMedium,
                    liveRegionMode = LiveRegionMode.Polite,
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

            step == PaymentModalStep.ENTRY -> LindenPaymentEntryStep(state)

            step == PaymentModalStep.CONFIRM -> LindenPaymentConfirmStep(state)
        }
    }
}

@Composable
internal fun LindenPaymentEntryStep(state: LindenPaymentModalState) {
    with(state) {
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
                    ThemedChip(
                        label = LocaleFormatters.formatLinden(amt),
                        icon = LinkpointIcons.World.PayLinden,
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
                    onClick = {
                        showCustomAmountKeypad = true
                    },
                    role = ThemedSurfaceRole.CARD,
                    shape = look.tileShape,
                    containerColor = cs.surfaceContainerLowest,
                    borderColor = if (customAmountError != null) cs.error else null,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .semantics {
                            role = Role.Button
                            onClick(label = keypadTriggerCd, action = null)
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
                    ThemedInlineStatusBanner(
                        message = customAmountError,
                        modifier = Modifier.testTag("payment_validation_error"),
                        tone = StatusBadgeTone.ERROR,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = LiveRegionMode.Assertive,
                    )
                }
            }
        }

        LindenPaymentEntryFooterSection(state = state, customAmountError = customAmountError)
    }
}

@Composable
private fun LindenPaymentEntryFooterSection(
    state: LindenPaymentModalState,
    customAmountError: String?,
) {
    with(state) {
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
                    .testTag("payment_description_input"),
            )
        }

        val inlineIssue = submitError ?: validationText?.takeIf { customAmountError == null }
        if (inlineIssue != null) {
            ThemedInlineStatusBanner(
                message = inlineIssue,
                modifier = Modifier.testTag("payment_validation_error"),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
            )
        }
        if (
            LindenPaymentModalDefaults.shouldOfferBuyLinden(
                validation = evaluation.validation,
                buyCurrencyUrl = buyCurrencyUrl,
                helperUri = activeGrid.helperUri,
            )
        ) {
            ThemedButton(
                onClick = { showBuyLindenSheet = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("payment_entry_buy_l_button"),
                playInteractionSound = false,
            ) {
                Text(stringResource(FeatureWorldToolsR.string.commerce_linden_payment_modal_buy_l))
            }
        }

        val canReview = LindenPaymentModalDefaults.canAdvanceToConfirmation(
            step = step,
            validation = evaluation.validation,
            isConnected = isConnected,
            recipientNameVerified = recipientNameVerified,
        ) && !payBlockedByRlva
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
                    if (payBlockedByRlva) {
                        submitError = payBlockedMessage
                        return@ThemedButton
                    }
                    submitError = null
                    submitRejectedReason = null
                    step = PaymentModalStep.CONFIRM
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        if (payBlockedByRlva && payBlockedMessage != null) {
                            stateDescription = payBlockedMessage
                        }
                    }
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
}

@Composable
internal fun LindenPaymentConfirmStep(state: LindenPaymentModalState) {
    with(state) {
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
            guestHandoffActive,
        ) {
            if (guestHandoffActive) {
                GateDecision.BlockedByGuestHandoff
            } else if (target.isAssetUploadFeeTarget()) {
                GateDecision.AllowDirectly
            } else {
                BiometricGatePolicy.evaluatePaymentGate(
                    enabled = biometricPaymentEnabled,
                    amountLinden = confirmedAmount,
                    thresholdLinden = biometricPaymentThreshold,
                    capability = BiometricGate.capability(context),
                    guestHandoffActive = false,
                )
            }
        }
        if (paymentGateDecision is GateDecision.BlockedByGuestHandoff) {
            ThemedInlineStatusBanner(
                message = stringResource(R.string.guest_handoff_payment_blocked_notice),
                modifier = Modifier.testTag("payment_guest_handoff_blocked_notice"),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
            )
        } else if (paymentGateDecision is GateDecision.RequirePrompt) {
            ThemedInlineStatusBanner(
                message = stringResource(
                    R.string.commerce_linden_payment_biometric_required_notice,
                    confirmedAmount,
                ),
                modifier = Modifier.testTag("payment_biometric_required_notice"),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
            )
        }
        if (confirmIssue != null) {
            ThemedInlineStatusBanner(
                message = confirmIssue,
                modifier = Modifier.testTag("payment_confirm_error"),
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
            )
        }
        val offerConfirmBuyLinden =
            LindenPaymentModalDefaults.shouldOfferBuyLinden(
                validation = evaluation.validation,
                buyCurrencyUrl = buyCurrencyUrl,
                helperUri = activeGrid.helperUri,
            ) || LindenPaymentModalDefaults.shouldOfferBuyLinden(
                validation = submitRejectedReason,
                buyCurrencyUrl = buyCurrencyUrl,
                helperUri = activeGrid.helperUri,
            )
        if (offerConfirmBuyLinden) {
            ThemedButton(
                onClick = { showBuyLindenSheet = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("payment_confirm_buy_l_button"),
                playInteractionSound = false,
            ) {
                Text(stringResource(FeatureWorldToolsR.string.commerce_linden_payment_modal_buy_l))
            }
        }

        LindenPaymentConfirmActionsRow(
            state = state,
            confirmedAmount = confirmedAmount,
            cleanNote = cleanNote,
        )
    }
}

@Composable
private fun LindenPaymentConfirmActionsRow(
    state: LindenPaymentModalState,
    confirmedAmount: Int,
    cleanNote: String,
) {
    with(state) {
        val canConfirmSend =
            LindenPaymentModalDefaults.canTransmitMoneyTransfer(
                step = step,
                validation = evaluation.validation,
                guardrailBlocked = guardrailEvaluation.isHardBlocked,
                requiresGuardrailAck = guardrailEvaluation.requiresExplicitConfirmation,
                guardrailAcknowledged = guardrailAcknowledged,
                isConnected = isConnected,
                recipientNameVerified = recipientNameVerified,
            ) && !authenticatingBiometric && !payBlockedByRlva && !guestHandoffActive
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
                    if (target is PaymentTarget.InWorldObject) {
                        val _ = host.shoppingWishlistController.onVendorPurchased(
                            vendorObjectId = target.id.toString(),
                            objectName = recipientName,
                            salePrice = confirmedAmount,
                        )
                    }
                    onDismiss()
                }

                is PaymentSubmissionResult.Rejected -> {
                    submitRejectedReason = result.reason
                    submitError = LindenPaymentModalDefaults.validationMessage(result.reason, context)
                        ?: context.getString(R.string.commerce_linden_payment_error_rejected_locally)
                }

                is PaymentSubmissionResult.BlockedByRlva -> {
                    submitRejectedReason = null
                    submitError = result.typedReason.formatLocalized(context)
                }

                PaymentSubmissionResult.BlockedByGuestHandoff -> {
                    submitRejectedReason = null
                    submitError = context.getString(R.string.guest_handoff_payment_blocked_notice)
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
                    if (guestHandoffActive) {
                        submitError = context.getString(R.string.guest_handoff_payment_blocked_notice)
                        return@ThemedButton
                    }
                    if (payBlockedByRlva) {
                        submitError = payBlockedMessage
                        return@ThemedButton
                    }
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
                            guestHandoffActive = guestHandoffActive,
                        )
                        when (gateDecision) {
                            GateDecision.BlockedByGuestHandoff -> {
                                submitError = context.getString(R.string.guest_handoff_payment_blocked_notice)
                            }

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
                    .semantics {
                        if (payBlockedByRlva && payBlockedMessage != null) {
                            stateDescription = payBlockedMessage
                        }
                    }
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

@Composable
internal fun LindenPaymentModalOverlays(state: LindenPaymentModalState) {
    with(state) {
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

        if (showBuyLindenSheet) {
            BuyLindenSheet(
                activeGrid = activeGrid,
                currentBalance = balance,
                shortfallAmountLinden = BuyLindenSheetLogic.computeShortfall(effectiveAmount ?: 0, balance),
                purchaseContextLabel = recipientName.takeIf { it.isNotBlank() && it != "—" },
                session = session,
                onDismiss = { showBuyLindenSheet = false },
                onPurchaseSuccess = {
                    showBuyLindenSheet = false
                    submitError = null
                    submitRejectedReason = null
                },
            )
        }
    }
}

@Composable
internal fun LindenPaymentModalDialogSurface(state: LindenPaymentModalState) {
    with(state) {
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
                if (payBlockedByRlva && payBlockedMessage != null) {
                    CommerceRlvaBlockedBanner(
                        message = payBlockedMessage,
                        testTag = "payment_rlva_blocked_banner",
                    )
                }
                if (payingFromName.isNotBlank()) {
                    PaymentPayingFromIdentityBanner(
                        accountName = payingFromName,
                        accent = payingFromAccent,
                        roleBadge = payingFromRoleBadge,
                    )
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
                CommerceLedgerBreakdownCard(
                    amountLabel = stringResource(FeatureWorldToolsR.string.commerce_ledger_amount),
                    amountValue = formattedAmount,
                    amountTestTag = "payment_ledger_amount",
                    amountIsError = insufficientFunds,
                    currentBalanceLabel = stringResource(FeatureWorldToolsR.string.commerce_linden_payment_modal_current_balance),
                    currentBalanceValue = formattedBalance,
                    currentBalanceTestTag = "payment_current_balance",
                    currentBalanceIsError = insufficientFunds,
                    projectedBalanceLabel = stringResource(FeatureWorldToolsR.string.commerce_ledger_projected_balance),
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
                LindenPaymentStepContent(state)
            }
        }
    }
}

@Composable
internal fun PaymentPayingFromIdentityBanner(
    accountName: String,
    accent: AccountAccentColor,
    roleBadge: String?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val accentColor = rememberResolvedAccountAccentColor(
        accent = accent,
        surfaceColor = cs.surfaceContainerLow,
    )
    val bannerContainerColor = resolveAccountAccentContainerColor(
        accentColor = accentColor,
        surfaceColor = cs.surfaceContainerLow,
        alpha = 0.12f,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = bannerContainerColor,
        borderColor = accentColor,
        modifier = modifier
            .fillMaxWidth()
            .testTag("payment_paying_from_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .fillMaxHeight()
                    .background(accentColor),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = stringResource(R.string.commerce_linden_payment_paying_from),
                    style = MaterialTheme.typography.labelSmall,
                    color = accentColor,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = LocaleFormatters.isolateBidi(accountName),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .testTag("payment_paying_from_name"),
                    )
                    if (!roleBadge.isNullOrBlank()) {
                        AccountRoleBadgePill(
                            label = roleBadge,
                            accentColor = accentColor,
                            surfaceColor = bannerContainerColor,
                            modifier = Modifier.testTag("payment_paying_from_role_badge"),
                        )
                    }
                }
            }
        }
    }
}

internal data class LindenPaymentDerivedMetrics(
    val evaluation: PaymentDraftEvaluation,
    val presets: List<Int>,
    val customVisible: Boolean,
    val validationText: String?,
    val guardrailEvaluation: SpendGuardrailEvaluation,
    val hasUnsavedDraft: Boolean,
    val effectiveAmount: Int?,
    val formattedAmount: String,
    val formattedBalance: String,
    val projectedBalance: Int?,
    val formattedProjectedBalance: String,
    val insufficientFunds: Boolean,
)

@Composable
internal fun rememberLindenPaymentDerivedMetrics(
    target: PaymentTarget,
    selectedPreset: Int?,
    customInput: String,
    balance: Int?,
    selfId: java.util.UUID?,
    payPrice: ObjectPayPrice?,
    recipientName: String,
    ledgerNotices: List<app.linkpoint.core.model.PaymentNotice>,
    spendGuardrails: LindenSpendGuardrailConfig,
    step: PaymentModalStep,
    paymentNote: String,
    guardrailAcknowledged: Boolean,
    lastGuardrailKey: String?,
    onGuardrailKeyChanged: (String, Boolean) -> Unit,
): LindenPaymentDerivedMetrics {
    val evaluation = remember(selectedPreset, customInput, balance, target, payPrice) {
        evaluateLindenPaymentDraft(
            target = target,
            selectedPreset = selectedPreset,
            customInput = customInput,
            balance = balance,
            selfId = selfId,
            payPrice = payPrice,
        )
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
        paymentNote,
        ledgerNotices,
        spendGuardrails,
    ) {
        val paymentCategory = if (target.isAssetUploadFeeTarget()) {
            app.linkpoint.core.model.SpendCategory.UPLOADS_AND_FEES
        } else {
            SpendCategoryClassifier.classifyTarget(
                targetName = recipientName,
                description = paymentNote,
                isResident = target.isResident,
            )
        }
        app.linkpoint.viewer.data.LindenSpendGuardrailEvaluator.evaluate(
            amount = evaluation.effectiveAmount ?: 0,
            targetId = target.targetId,
            targetName = recipientName,
            ledger = ledgerNotices,
            config = spendGuardrails,
            checkDuplicate = !target.isAssetUploadFeeTarget(),
            category = paymentCategory,
        )
    }
    val currentGuardrailKey = "${evaluation.effectiveAmount}:$step"
    LaunchedEffect(currentGuardrailKey) {
        onGuardrailKeyChanged(
            currentGuardrailKey,
            lastGuardrailKey != null && lastGuardrailKey != currentGuardrailKey,
        )
    }
    val hasUnsavedDraft = hasPaymentUnsavedDraft(
        target,
        payPrice,
        step,
        selectedPreset,
        customInput,
        paymentNote,
        guardrailAcknowledged,
    )
    val effectiveAmount = evaluation.effectiveAmount
    val formattedAmount = effectiveAmount?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.isolateLtr("L$ —")
    val formattedBalance = balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.isolateLtr("L$ —")
    val projectedBalance = if (balance != null && effectiveAmount != null) balance - effectiveAmount else null
    val formattedProjectedBalance = projectedBalance?.let {
        LocaleFormatters.formatSignedLinden(it)
    } ?: LocaleFormatters.isolateLtr("L$ —")
    val insufficientFunds = evaluation.validation is PaymentValidationResult.InsufficientBalance ||
        (projectedBalance != null && projectedBalance < 0)
    return LindenPaymentDerivedMetrics(
        evaluation = evaluation,
        presets = presets,
        customVisible = customVisible,
        validationText = validationText,
        guardrailEvaluation = guardrailEvaluation,
        hasUnsavedDraft = hasUnsavedDraft,
        effectiveAmount = effectiveAmount,
        formattedAmount = formattedAmount,
        formattedBalance = formattedBalance,
        projectedBalance = projectedBalance,
        formattedProjectedBalance = formattedProjectedBalance,
        insufficientFunds = insufficientFunds,
    )
}
