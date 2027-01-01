package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.model.SpendCategoryClassifier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.BalanceRunwayForecast
import app.linkpoint.viewer.data.BalanceRunwayStatus
import app.linkpoint.viewer.data.CategorySpendTotal
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.MonthlyBudgetCycle
import app.linkpoint.viewer.data.SpendGuardrailEvaluation
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.Locale
import java.util.UUID

/**
 * Shared spend-guardrail warning / hard-block banner used by [LindenPaymentModal] and
 * [ObjectBuySheet] to surface daily cap, single-payment threshold, and rapid duplicate-payment
 * alerts with an accessible explicit confirmation toggle.
 */
@Composable
internal fun SpendGuardrailBanner(
    evaluation: SpendGuardrailEvaluation,
    paymentAmount: Int,
    acknowledged: Boolean,
    onAcknowledgedChange: (Boolean) -> Unit,
    bannerTestTag: String,
    ackToggleTestTag: String,
    modifier: Modifier = Modifier,
    onAdjustGuardrails: (() -> Unit)? = null,
    adjustGuardrailsTestTag: String = "guardrail_adjust_button",
) {
    if (!evaluation.hasAnyAlert) return
    val cs = MaterialTheme.colorScheme
    val isHardBlock = evaluation.isHardBlocked
    val containerColor = if (isHardBlock) cs.errorContainer else cs.tertiaryContainer
    val contentColor = if (isHardBlock) cs.onErrorContainer else cs.onTertiaryContainer
    val borderColor = if (isHardBlock) cs.error else cs.tertiary

    ThemedSurface(
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = containerColor,
        border = LocalLinkpointLook.current.borderStroke(color = MaterialTheme.colorScheme.themedBorderTint(borderColor, alpha = 0.7f), containerColor = containerColor),
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Assertive }
            .testTag(bannerTestTag),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = borderColor,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        if (isHardBlock) {
                            R.string.commerce_guardrail_hard_block_title
                        } else {
                            R.string.commerce_guardrail_warning_title
                        },
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = contentColor,
                )
            }

            if (evaluation.exceedsDailyCap) {
                Text(
                    text = stringResource(
                        R.string.commerce_guardrail_daily_cap_exceeded,
                        evaluation.projectedDailyOutflowLinden,
                        evaluation.dailyCapLinden,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
            if (evaluation.exceedsWeeklyCap) {
                val locale = Locale.getDefault()
                Text(
                    text = stringResource(
                        R.string.commerce_guardrail_weekly_cap_exceeded,
                        LocaleFormatters.formatLinden(evaluation.projectedWeeklyOutflowLinden, locale = locale),
                        LocaleFormatters.formatLinden(evaluation.weeklyCapLinden, locale = locale),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
            if (evaluation.exceedsMonthlyCap) {
                val locale = Locale.getDefault()
                Text(
                    text = stringResource(
                        R.string.commerce_guardrail_monthly_cap_exceeded,
                        LocaleFormatters.formatLinden(evaluation.projectedMonthlyOutflowLinden, locale = locale),
                        LocaleFormatters.formatLinden(evaluation.monthlyCapLinden, locale = locale),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
            if (evaluation.exceedsCategoryMonthlyCap) {
                val exceededCat = evaluation.proposedCategory
                if (exceededCat != null) {
                    val locale = Locale.getDefault()
                    Text(
                        text = stringResource(
                            R.string.commerce_guardrail_category_cap_exceeded,
                            spendCategoryLabel(exceededCat),
                            LocaleFormatters.formatLinden(evaluation.projectedCategoryMonthlyOutflowLinden, locale = locale),
                            LocaleFormatters.formatLinden(evaluation.categoryMonthlyCapLinden, locale = locale),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor,
                    )
                }
            }
            if (evaluation.exceedsSinglePaymentThreshold) {
                Text(
                    text = stringResource(
                        R.string.commerce_guardrail_single_limit_exceeded,
                        paymentAmount,
                        evaluation.singlePaymentThresholdLinden,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }
            evaluation.recentDuplicate?.let { dup ->
                val currentLocale = Locale.getDefault()
                val priorTime = remember(dup.timestampMs, currentLocale) {
                    LocaleFormatters.formatLocalizedTime(dup.timestampMs, locale = currentLocale)
                }
                Text(
                    text = stringResource(
                        R.string.commerce_guardrail_duplicate_detected,
                        dup.amount,
                        LocaleFormatters.isolateBidi(dup.targetName.ifBlank { "—" }),
                        LocaleFormatters.isolateLtr(priorTime),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor,
                )
            }

            if (isHardBlock) {
                Text(
                    text = stringResource(R.string.commerce_guardrail_hard_block_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                )
                if (onAdjustGuardrails != null) {
                    ThemedButton(
                        onClick = onAdjustGuardrails,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(adjustGuardrailsTestTag),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.PermissionsShield,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(R.string.commerce_guardrail_adjust_button))
                    }
                }
            } else if (evaluation.requiresExplicitConfirmation) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioToggleable(
                            drawBorder = false,
                            value = acknowledged,
                            role = Role.Switch,
                            onValueChange = onAcknowledgedChange,
                        )
                        .testTag(ackToggleTestTag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.commerce_guardrail_ack_label),
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = contentColor,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    ThemedSwitch(
                        checked = acknowledged,
                        onCheckedChange = null,
                    )
                }
            }
        }
    }
}

internal enum class GuardrailInputError {
    NONE,
    EXCEEDS_MAX_LINDEN,
    EXCEEDS_MAX_DUPLICATE_WINDOW,
    INVALID_RESET_DAY,
}

internal data class SpendGuardrailsValidationState(
    val dailyCapValue: Int?,
    val singleLimitValue: Int?,
    val duplicateWindowValue: Int?,
    val dailyCapError: GuardrailInputError,
    val singleLimitError: GuardrailInputError,
    val duplicateWindowError: GuardrailInputError,
    val weeklyCapValue: Int? = 0,
    val monthlyCapValue: Int? = 0,
    val resetDayValue: Int? = LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY,
    val weeklyCapError: GuardrailInputError = GuardrailInputError.NONE,
    val monthlyCapError: GuardrailInputError = GuardrailInputError.NONE,
    val resetDayError: GuardrailInputError = GuardrailInputError.NONE,
    val categoryCapValues: Map<SpendCategory, Int?> = emptyMap(),
    val categoryCapErrors: Map<SpendCategory, GuardrailInputError> = emptyMap(),
) {
    val isValid: Boolean
        get() = dailyCapError == GuardrailInputError.NONE &&
            singleLimitError == GuardrailInputError.NONE &&
            duplicateWindowError == GuardrailInputError.NONE &&
            weeklyCapError == GuardrailInputError.NONE &&
            monthlyCapError == GuardrailInputError.NONE &&
            resetDayError == GuardrailInputError.NONE &&
            categoryCapErrors.values.all { it == GuardrailInputError.NONE }
}

internal fun validateSpendGuardrailsInput(
    dailyCapText: String,
    singleLimitText: String,
    duplicateWindowText: String,
    weeklyCapText: String = "",
    monthlyCapText: String = "",
    resetDayText: String = LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY.toString(),
    categoryCapTexts: Map<SpendCategory, String> = emptyMap(),
): SpendGuardrailsValidationState {
    fun parseRange(raw: String, maxValue: Int, overflowError: GuardrailInputError): Pair<Int?, GuardrailInputError> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0 to GuardrailInputError.NONE
        val parsed = trimmed.toLongOrNull()
        return if (parsed == null || parsed < 0L || parsed > maxValue.toLong()) {
            null to overflowError
        } else {
            parsed.toInt() to GuardrailInputError.NONE
        }
    }

    val (dailyCapValue, dailyCapError) = parseRange(
        raw = dailyCapText,
        maxValue = LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT,
        overflowError = GuardrailInputError.EXCEEDS_MAX_LINDEN,
    )
    val (weeklyCapValue, weeklyCapError) = parseRange(
        raw = weeklyCapText,
        maxValue = LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT,
        overflowError = GuardrailInputError.EXCEEDS_MAX_LINDEN,
    )
    val (monthlyCapValue, monthlyCapError) = parseRange(
        raw = monthlyCapText,
        maxValue = LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT,
        overflowError = GuardrailInputError.EXCEEDS_MAX_LINDEN,
    )
    val (singleLimitValue, singleLimitError) = parseRange(
        raw = singleLimitText,
        maxValue = LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT,
        overflowError = GuardrailInputError.EXCEEDS_MAX_LINDEN,
    )
    val (duplicateWindowValue, duplicateWindowError) = parseRange(
        raw = duplicateWindowText,
        maxValue = LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS,
        overflowError = GuardrailInputError.EXCEEDS_MAX_DUPLICATE_WINDOW,
    )
    val trimmedResetDay = resetDayText.trim()
    val (resetDayValue, resetDayError) = if (trimmedResetDay.isEmpty()) {
        LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY to GuardrailInputError.NONE
    } else {
        val parsedDay = trimmedResetDay.toLongOrNull()
        if (parsedDay == null ||
            parsedDay < LindenSpendGuardrailConfig.MIN_BUDGET_RESET_DAY.toLong() ||
            parsedDay > LindenSpendGuardrailConfig.MAX_BUDGET_RESET_DAY.toLong()
        ) {
            null to GuardrailInputError.INVALID_RESET_DAY
        } else {
            parsedDay.toInt() to GuardrailInputError.NONE
        }
    }
    val categoryValues = LinkedHashMap<SpendCategory, Int?>()
    val categoryErrors = LinkedHashMap<SpendCategory, GuardrailInputError>()
    for ((category, rawText) in categoryCapTexts) {
        val (value, error) = parseRange(
            raw = rawText,
            maxValue = LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT,
            overflowError = GuardrailInputError.EXCEEDS_MAX_LINDEN,
        )
        categoryValues[category] = value
        categoryErrors[category] = error
    }
    return SpendGuardrailsValidationState(
        dailyCapValue = dailyCapValue,
        singleLimitValue = singleLimitValue,
        duplicateWindowValue = duplicateWindowValue,
        dailyCapError = dailyCapError,
        singleLimitError = singleLimitError,
        duplicateWindowError = duplicateWindowError,
        weeklyCapValue = weeklyCapValue,
        monthlyCapValue = monthlyCapValue,
        resetDayValue = resetDayValue,
        weeklyCapError = weeklyCapError,
        monthlyCapError = monthlyCapError,
        resetDayError = resetDayError,
        categoryCapValues = categoryValues,
        categoryCapErrors = categoryErrors,
    )
}

/** Per-account spend guardrail settings dialog launched from [TransactionsScreen] or commerce flows. */
@Composable
internal fun SpendGuardrailsConfigDialog(
    host: ViewerHost,
    initialConfig: LindenSpendGuardrailConfig,
    onDismiss: () -> Unit,
    onSave: (LindenSpendGuardrailConfig) -> Unit,
) {
    var dailyCapText by remember(initialConfig) {
        mutableStateOf(initialConfig.dailyCapLinden.toString())
    }
    var weeklyCapText by remember(initialConfig) {
        mutableStateOf(initialConfig.weeklyCapLinden.toString())
    }
    var monthlyCapText by remember(initialConfig) {
        mutableStateOf(initialConfig.monthlyCapLinden.toString())
    }
    var resetDayText by remember(initialConfig) {
        mutableStateOf(initialConfig.budgetResetDayOfMonth.toString())
    }
    var singleLimitText by remember(initialConfig) {
        mutableStateOf(initialConfig.singlePaymentThresholdLinden.toString())
    }
    var duplicateWindowText by remember(initialConfig) {
        mutableStateOf(initialConfig.duplicateWindowSeconds.toString())
    }
    var selectedMode by remember(initialConfig) {
        mutableStateOf(initialConfig.mode)
    }
    var categoryCapTexts by remember(initialConfig) {
        mutableStateOf(
            SpendCategory.entries.associateWith { category ->
                val cap = initialConfig.categoryMonthlyCaps[category] ?: 0
                if (cap > 0) cap.toString() else ""
            },
        )
    }

    val validation = remember(
        dailyCapText,
        weeklyCapText,
        monthlyCapText,
        resetDayText,
        singleLimitText,
        duplicateWindowText,
        categoryCapTexts,
    ) {
        validateSpendGuardrailsInput(
            dailyCapText = dailyCapText,
            singleLimitText = singleLimitText,
            duplicateWindowText = duplicateWindowText,
            weeklyCapText = weeklyCapText,
            monthlyCapText = monthlyCapText,
            resetDayText = resetDayText,
            categoryCapTexts = categoryCapTexts,
        )
    }
    val lindenRangeError = stringResource(
        R.string.transactions_guardrails_limit_range_error,
        LindenSpendGuardrailConfig.MAX_LINDEN_LIMIT,
    )
    val resetDayRangeError = stringResource(R.string.transactions_guardrails_reset_day_range_error)
    val duplicateRangeError = pluralStringResource(
        R.plurals.transactions_guardrails_duplicate_window_range_error,
        LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS,
        LindenSpendGuardrailConfig.MAX_DUPLICATE_WINDOW_SECONDS,
    )

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(R.string.transactions_guardrails_title)) },
        text = {
            val contentCs = MaterialTheme.colorScheme
            // No inner verticalScroll: ThemedAlertDialog's body already
            // scrolls (scrollableBody), and nesting a second vertical
            // scrollable inside it measures with infinite height.
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = dailyCapText,
                    onValueChange = { dailyCapText = it.filter(Char::isDigit).take(9) },
                    label = { Text(stringResource(R.string.transactions_guardrails_daily_cap_label)) },
                    errorMessage = if (validation.dailyCapError != GuardrailInputError.NONE) lindenRangeError else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("guardrails_daily_cap_input"),
                )
                ThemedTextField(
                    value = weeklyCapText,
                    onValueChange = { weeklyCapText = it.filter(Char::isDigit).take(9) },
                    label = { Text(stringResource(R.string.transactions_guardrails_weekly_cap_label)) },
                    errorMessage = if (validation.weeklyCapError != GuardrailInputError.NONE) lindenRangeError else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("guardrails_weekly_cap_input"),
                )
                ThemedTextField(
                    value = monthlyCapText,
                    onValueChange = { monthlyCapText = it.filter(Char::isDigit).take(9) },
                    label = { Text(stringResource(R.string.transactions_guardrails_monthly_cap_label)) },
                    errorMessage = if (validation.monthlyCapError != GuardrailInputError.NONE) lindenRangeError else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("guardrails_monthly_cap_input"),
                )
                ThemedTextField(
                    value = resetDayText,
                    onValueChange = { resetDayText = it.filter(Char::isDigit).take(2) },
                    label = { Text(stringResource(R.string.transactions_guardrails_reset_day_label)) },
                    errorMessage = if (validation.resetDayError != GuardrailInputError.NONE) resetDayRangeError else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("guardrails_reset_day_input"),
                )
                ThemedTextField(
                    value = singleLimitText,
                    onValueChange = { singleLimitText = it.filter(Char::isDigit).take(9) },
                    label = { Text(stringResource(R.string.transactions_guardrails_single_limit_label)) },
                    errorMessage = if (validation.singleLimitError != GuardrailInputError.NONE) lindenRangeError else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("guardrails_single_limit_input"),
                )
                ThemedTextField(
                    value = duplicateWindowText,
                    onValueChange = { duplicateWindowText = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.transactions_guardrails_duplicate_window_label)) },
                    errorMessage = if (validation.duplicateWindowError != GuardrailInputError.NONE) duplicateRangeError else null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("guardrails_duplicate_window_input"),
                )
                Text(
                    text = stringResource(R.string.transactions_guardrails_mode_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 6.dp,
                ) {
                    ThemedChip(
                        selected = selectedMode == SpendGuardrailMode.SOFT_WARNING,
                        role = Role.RadioButton,
                        onClick = { selectedMode = SpendGuardrailMode.SOFT_WARNING },
                        label = { Text(stringResource(R.string.transactions_guardrails_mode_soft)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("guardrails_mode_soft"),
                    )
                    ThemedChip(
                        selected = selectedMode == SpendGuardrailMode.HARD_BLOCK,
                        role = Role.RadioButton,
                        onClick = { selectedMode = SpendGuardrailMode.HARD_BLOCK },
                        label = { Text(stringResource(R.string.transactions_guardrails_mode_hard)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("guardrails_mode_hard"),
                    )
                }
                Text(
                    text = stringResource(R.string.transactions_guardrails_category_caps_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                SpendCategory.entries.forEach { category ->
                    val currentValue = categoryCapTexts[category].orEmpty()
                    val catError = validation.categoryCapErrors[category] ?: GuardrailInputError.NONE
                    ThemedTextField(
                        value = currentValue,
                        onValueChange = { updated ->
                            val filteredDigits = updated.filter(Char::isDigit).take(9)
                            categoryCapTexts = categoryCapTexts.toMutableMap().apply {
                                put(category, filteredDigits)
                            }
                        },
                        label = { Text(spendCategoryLabel(category)) },
                        errorMessage = if (catError != GuardrailInputError.NONE) lindenRangeError else null,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("guardrails_category_cap_${category.name}"),
                    )
                }
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = validation.isValid,
                onClick = {
                    if (!validation.isValid) return@ThemedButton
                    val normalizedCategoryCaps = buildMap {
                        for ((category, value) in validation.categoryCapValues) {
                            val cap = value ?: 0
                            if (cap > 0) put(category, cap)
                        }
                    }
                    val config = LindenSpendGuardrailConfig(
                        dailyCapLinden = validation.dailyCapValue ?: 0,
                        singlePaymentThresholdLinden = validation.singleLimitValue ?: 0,
                        mode = selectedMode,
                        duplicateWindowSeconds = validation.duplicateWindowValue ?: 0,
                        weeklyCapLinden = validation.weeklyCapValue ?: 0,
                        monthlyCapLinden = validation.monthlyCapValue ?: 0,
                        budgetResetDayOfMonth = validation.resetDayValue ?: LindenSpendGuardrailConfig.DEFAULT_BUDGET_RESET_DAY,
                        categoryMonthlyCaps = normalizedCategoryCaps,
                    )
                    onSave(config)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("guardrails_save_button"),
            ) {
                Text(stringResource(R.string.transactions_guardrails_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.commerce_grid_search_cancel))
            }
        },
    )
}

@Composable
internal fun TransactionLedgerCard(
    notice: PaymentNotice,
    onViewReceipt: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val currentLocale = Locale.getDefault()
    val timeText = remember(notice.timestampMs, currentLocale) {
        LocaleFormatters.formatLocalizedTime(notice.timestampMs, locale = currentLocale)
    }
    val isFailed = notice.status == PaymentStatus.FAILED
    val accentColor = when {
        isFailed -> cs.error
        notice.direction == PaymentDirection.INCOMING -> lp.ok
        notice.direction == PaymentDirection.OUTGOING -> cs.secondary
        else -> lp.info
    }
    val badgeIcon = when {
        isFailed -> LinkpointIcons.Status.ErrorOutline
        notice.direction == PaymentDirection.INCOMING -> LinkpointIcons.World.TxInboundArrow
        notice.direction == PaymentDirection.OUTGOING -> LinkpointIcons.World.TxOutboundArrow
        else -> LinkpointIcons.Status.Info
    }
    val badgeTagSuffix = when {
        isFailed -> "failed"
        notice.direction == PaymentDirection.INCOMING -> "incoming"
        notice.direction == PaymentDirection.OUTGOING -> "outgoing"
        else -> "system"
    }
    val badgeContentDescription = stringResource(
        when {
            isFailed -> R.string.transactions_direction_failed_cd
            notice.direction == PaymentDirection.INCOMING -> R.string.transactions_direction_incoming_cd
            notice.direction == PaymentDirection.OUTGOING -> R.string.transactions_direction_outgoing_cd
            else -> R.string.transactions_direction_system_cd
        },
    )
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
            LocaleFormatters.lindenFallback(currentLocale)
        }
    }
    val counterpartyName = notice.targetName
        .takeIf { it.isNotBlank() }
        ?.let { LocaleFormatters.isolateBidi(it, locale = currentLocale) }
        ?: "—"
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
    val categoryMeta = spendCategoryLabel(SpendCategoryClassifier.resolve(notice))
    val detail = notice.description.ifBlank { notice.simulatorMessage }
    val residentTargetId = notice.targetId?.takeIf { notice.isResident }
    val footerButtonPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)

    ThemedCard(
        accentBarColor = accentColor,
        contentPadding = PaddingValues(
            start = resolveThemedCardHorizontalPadding(
                look = look,
                defaultHorizontal = if (look.cardAccentBarWidth > 0.dp) {
                    LocalLinkpointDensity.current.listSpacing
                } else {
                    LocalLinkpointDensity.current.screenPadding
                },
            ),
            end = resolveThemedCardHorizontalPadding(
                look = look,
                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
            ),
            top = LocalLinkpointDensity.current.rowVerticalPadding,
            bottom = LocalLinkpointDensity.current.microSpacing,
        ),
        modifier = modifier
            .fillMaxWidth()
            .testTag("transactions_notice_row_${notice.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            val densityTokens = LocalLinkpointLook.current.densityTokens
            val effectiveFontScale = currentEffectiveFontScale()
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackAmountBlock = isCompactActionBarSpace(
                    maxWidth = maxWidth,
                    fontScale = effectiveFontScale,
                    compactWidthThreshold = 360.dp,
                    compactFontScaleThreshold = 1.5f,
                )
                val leadingAndMeta: @Composable RowScope.() -> Unit = {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(look.tileShape)
                            .background(MaterialTheme.colorScheme.themedSurfaceTint(accentColor, alpha = 0.14f))
                            .testTag("transactions_notice_badge_${badgeTagSuffix}_${notice.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = badgeIcon,
                            contentDescription = badgeContentDescription,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    ) {
                        Text(
                            text = counterpartyName,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = listOfNotNull(categoryMeta, statusLabel, ownerMeta, balanceMeta, timeText).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                val amountBlock: @Composable (Alignment.Horizontal) -> Unit = { horizontalAlignment ->
                    Column(
                        horizontalAlignment = horizontalAlignment,
                        verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                    ) {
                        Text(
                            text = signedAmount,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = look.monoFontFamily,
                                fontWeight = FontWeight.Bold,
                            ),
                            color = accentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("transactions_notice_amount_${notice.id}"),
                        )
                        if (notice.amount > 0) {
                            val approxUsd = LocaleFormatters.formatDecimal(
                                TransactionsLogic.approximateUsd(notice.amount),
                                decimals = 2,
                                locale = currentLocale,
                            )
                            Text(
                                text = stringResource(R.string.transactions_approx_usd_format, approxUsd),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("transactions_notice_usd_${notice.id}"),
                            )
                        }
                    }
                }

                if (stackAmountBlock) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            content = leadingAndMeta,
                        )
                        amountBlock(Alignment.Start)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        leadingAndMeta()
                        amountBlock(Alignment.End)
                    }
                }
            }

            if (detail.isNotBlank()) {
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            ThemedFlowActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedButton(
                    onClick = onViewReceipt,
                    variant = ThemedButtonVariant.TEXT,
                    contentPadding = footerButtonPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("transactions_view_receipt_button_${notice.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.TransactionReceipt,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        text = stringResource(R.string.transactions_action_view_receipt),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (residentTargetId != null) {
                    ThemedButton(
                        onClick = { onOpenProfile(residentTargetId, notice.targetName) },
                        variant = ThemedButtonVariant.TEXT,
                        contentPadding = footerButtonPadding,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("transactions_profile_button_${notice.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Profile,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(
                            text = stringResource(R.string.transactions_action_profile),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun TransactionsInsightsSection(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    todayInflow: Int = 0,
    sevenDayInflow: Int = 0,
    thirtyDayInflow: Int = 0,
    todayOutflow: Int,
    sevenDayOutflow: Int,
    thirtyDayOutflow: Int = 0,
    dailyCapLinden: Int,
    topPayers: List<TopPayerTotal> = emptyList(),
    topRecipients: List<TopRecipientTotal>,
    hasNotices: Boolean,
    exportEnabled: Boolean = hasNotices,
    compactCardPadding: PaddingValues,
    onCopySummary: () -> Unit = {},
    onExportCsv: () -> Unit = {},
    onOpenGuardrails: () -> Unit,
    onRequestClearHistory: () -> Unit,
    weeklyOutflow: Int = 0,
    weeklyCapLinden: Int = 0,
    monthlyOutflow: Int = 0,
    monthlyCapLinden: Int = 0,
    monthlyCycle: MonthlyBudgetCycle? = null,
    balanceRunway: BalanceRunwayForecast? = null,
    categoryBreakdown: List<CategorySpendTotal> = emptyList(),
    selectedCategoryFilter: SpendCategory? = null,
    onToggleCategoryFilter: (SpendCategory) -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    var activeMode by remember { mutableStateOf(TransactionsInsightsMode.NET) }
    val todayNet = todayInflow - todayOutflow
    val sevenDayNet = sevenDayInflow - sevenDayOutflow
    val thirtyDayNet = thirtyDayInflow - thirtyDayOutflow
    val overBy = if (dailyCapLinden > 0) (todayOutflow - dailyCapLinden).coerceAtLeast(0) else 0
    val weeklyOverBy = if (weeklyCapLinden > 0) (weeklyOutflow - weeklyCapLinden).coerceAtLeast(0) else 0
    val monthlyOverBy = if (monthlyCapLinden > 0) (monthlyOutflow - monthlyCapLinden).coerceAtLeast(0) else 0
    val maxOverBy = maxOf(overBy, weeklyOverBy, monthlyOverBy)
    val isOverBudget = maxOverBy > 0
    val stateText = stringResource(
        if (expanded) {
            R.string.settings_panel_state_expanded
        } else {
            R.string.settings_panel_state_collapsed
        },
    )

    ThemedCard(
        accentBarColor = if (isOverBudget) cs.error else null,
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardHorizontalPadding(
                look = look,
                defaultHorizontal = density.listSpacing,
            ),
            vertical = 2.dp,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transactions_insights_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { stateDescription = stateText }
                    .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = onToggleExpanded)
                    .testTag("transactions_insights_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.transactions_insights_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
                if (isOverBudget && !expanded) {
                    ThemedStatusBadge(
                        label = stringResource(
                            R.string.transactions_budget_over_pill,
                            LocaleFormatters.formatLinden(maxOverBy),
                        ),
                        tone = StatusBadgeTone.ERROR,
                        modifier = Modifier.testTag("transactions_budget_alert_pill"),
                    )
                }
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            val motion = rememberEffectiveLinkpointMotion()
            AnimatedVisibility(
                visible = expanded,
                enter = motion.expandEnterTransition(),
                exit = motion.shrinkExitTransition(),
            ) {
                val controlExtraSpacing = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = density.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                ) {
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing)
                            .selectableGroup()
                            .testTag("transactions_insights_mode_toggle"),
                        horizontalSpacing = density.compactSpacing,
                        verticalSpacing = density.compactSpacing,
                    ) {
                        ThemedChip(
                            selected = activeMode == TransactionsInsightsMode.INFLOW,
                            role = Role.RadioButton,
                            onClick = { activeMode = TransactionsInsightsMode.INFLOW },
                            label = { Text(stringResource(R.string.transactions_insights_mode_inflow)) },
                            modifier = Modifier.testTag("transactions_insights_mode_inflow"),
                        )
                        ThemedChip(
                            selected = activeMode == TransactionsInsightsMode.OUTFLOW,
                            role = Role.RadioButton,
                            onClick = { activeMode = TransactionsInsightsMode.OUTFLOW },
                            label = { Text(stringResource(R.string.transactions_insights_mode_outflow)) },
                            modifier = Modifier.testTag("transactions_insights_mode_outflow"),
                        )
                        ThemedChip(
                            selected = activeMode == TransactionsInsightsMode.NET,
                            role = Role.RadioButton,
                            onClick = { activeMode = TransactionsInsightsMode.NET },
                            label = { Text(stringResource(R.string.transactions_insights_mode_net)) },
                            modifier = Modifier.testTag("transactions_insights_mode_net"),
                        )
                    }

                    val todayLabelRes = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> R.string.transactions_today_inflow
                        TransactionsInsightsMode.OUTFLOW -> R.string.transactions_today_outflow
                        TransactionsInsightsMode.NET -> R.string.transactions_today_net
                    }
                    val sevenDayLabelRes = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> R.string.transactions_7d_inflow
                        TransactionsInsightsMode.OUTFLOW -> R.string.transactions_7d_outflow
                        TransactionsInsightsMode.NET -> R.string.transactions_7d_net
                    }
                    val thirtyDayLabelRes = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> R.string.transactions_30d_inflow
                        TransactionsInsightsMode.OUTFLOW -> R.string.transactions_30d_outflow
                        TransactionsInsightsMode.NET -> R.string.transactions_30d_net
                    }
                    val todayAmount = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> todayInflow
                        TransactionsInsightsMode.OUTFLOW -> -todayOutflow
                        TransactionsInsightsMode.NET -> todayNet
                    }
                    val sevenDayAmount = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> sevenDayInflow
                        TransactionsInsightsMode.OUTFLOW -> -sevenDayOutflow
                        TransactionsInsightsMode.NET -> sevenDayNet
                    }
                    val thirtyDayAmount = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> thirtyDayInflow
                        TransactionsInsightsMode.OUTFLOW -> -thirtyDayOutflow
                        TransactionsInsightsMode.NET -> thirtyDayNet
                    }
                    val todayTag = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> "transactions_today_inflow_card"
                        TransactionsInsightsMode.OUTFLOW -> "transactions_today_outflow_card"
                        TransactionsInsightsMode.NET -> "transactions_today_net_card"
                    }
                    val sevenDayTag = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> "transactions_7d_inflow_card"
                        TransactionsInsightsMode.OUTFLOW -> "transactions_7d_outflow_card"
                        TransactionsInsightsMode.NET -> "transactions_7d_net_card"
                    }
                    val thirtyDayTag = when (activeMode) {
                        TransactionsInsightsMode.INFLOW -> "transactions_30d_inflow_card"
                        TransactionsInsightsMode.OUTFLOW -> "transactions_30d_outflow_card"
                        TransactionsInsightsMode.NET -> "transactions_30d_net_card"
                    }

                    val metricSpecs = listOf(
                        InsightsMetricSpec(
                            label = stringResource(todayLabelRes),
                            signedAmount = todayAmount,
                            valueColor = if (todayAmount > 0) {
                                lp.ok
                            } else if (todayAmount < 0 && activeMode == TransactionsInsightsMode.NET) {
                                contentCs.error
                            } else {
                                contentCs.onSurface
                            },
                            testTag = todayTag,
                        ),
                        InsightsMetricSpec(
                            label = stringResource(sevenDayLabelRes),
                            signedAmount = sevenDayAmount,
                            valueColor = if (sevenDayAmount > 0) {
                                lp.ok
                            } else if (sevenDayAmount < 0 && activeMode == TransactionsInsightsMode.NET) {
                                contentCs.error
                            } else {
                                contentCs.onSurface
                            },
                            testTag = sevenDayTag,
                        ),
                        InsightsMetricSpec(
                            label = stringResource(thirtyDayLabelRes),
                            signedAmount = thirtyDayAmount,
                            valueColor = if (thirtyDayAmount > 0) {
                                lp.ok
                            } else if (thirtyDayAmount < 0 && activeMode == TransactionsInsightsMode.NET) {
                                contentCs.error
                            } else {
                                contentCs.onSurface
                            },
                            testTag = thirtyDayTag,
                        ),
                    )
                    val effectiveFontScale = currentEffectiveFontScale()
                    val tileSpacing = look.densityTokens.listSpacing
                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val columns = resolveAdaptiveMetricColumnCount(
                            containerWidth = maxWidth,
                            effectiveFontScale = effectiveFontScale,
                        )
                        when (columns) {
                            3 -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(tileSpacing),
                                ) {
                                    metricSpecs.forEach { metric ->
                                        InsightsMetricTile(
                                            label = metric.label,
                                            signedAmount = metric.signedAmount,
                                            valueColor = metric.valueColor,
                                            compactCardPadding = compactCardPadding,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag(metric.testTag),
                                        )
                                    }
                                }
                            }

                            2 -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(tileSpacing),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(tileSpacing),
                                    ) {
                                        metricSpecs.take(2).forEach { metric ->
                                            InsightsMetricTile(
                                                label = metric.label,
                                                signedAmount = metric.signedAmount,
                                                valueColor = metric.valueColor,
                                                compactCardPadding = compactCardPadding,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag(metric.testTag),
                                            )
                                        }
                                    }
                                    val trailingMetric = metricSpecs[2]
                                    InsightsMetricTile(
                                        label = trailingMetric.label,
                                        signedAmount = trailingMetric.signedAmount,
                                        valueColor = trailingMetric.valueColor,
                                        compactCardPadding = compactCardPadding,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag(trailingMetric.testTag),
                                    )
                                }
                            }

                            else -> {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(tileSpacing),
                                ) {
                                    metricSpecs.forEach { metric ->
                                        InsightsMetricTile(
                                            label = metric.label,
                                            signedAmount = metric.signedAmount,
                                            valueColor = metric.valueColor,
                                            compactCardPadding = compactCardPadding,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag(metric.testTag),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (activeMode == TransactionsInsightsMode.INFLOW) {
                        ThemedAdaptiveKeyValueRow(
                            modifier = Modifier
                                .padding(vertical = controlExtraSpacing)
                                .testTag("transactions_30d_net_summary_line"),
                            labelWeight = 0.5f,
                            valueWeight = 0.5f,
                            rowVerticalAlignment = Alignment.CenterVertically,
                            stackWidthThreshold = 260.dp,
                            label = { labelModifier ->
                                Text(
                                    text = stringResource(R.string.transactions_30d_net),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = labelModifier,
                                )
                            },
                            value = { valueModifier ->
                                Text(
                                    text = LocaleFormatters.formatSignedLinden(thirtyDayNet),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = look.monoFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = if (thirtyDayNet >= 0) lp.ok else contentCs.error,
                                    modifier = valueModifier,
                                )
                            },
                        )
                    }

                    if (balanceRunway != null && balanceRunway.status != BalanceRunwayStatus.BALANCE_UNAVAILABLE) {
                        BalanceRunwayCard(
                            forecast = balanceRunway,
                            compactCardPadding = compactCardPadding,
                        )
                    }

                    val locale = Locale.getDefault()
                    if (monthlyCapLinden > 0) {
                        val resetLabel = monthlyCycle?.let { cycle ->
                            stringResource(
                                R.string.transactions_monthly_budget_resets,
                                formatShortMonthDay(cycle.nextResetDateExclusive, locale),
                            )
                        }
                        BudgetEnvelopeTile(
                            title = stringResource(R.string.transactions_monthly_budget_title),
                            resetDateLabel = resetLabel,
                            progressText = stringResource(
                                R.string.transactions_monthly_budget_progress,
                                LocaleFormatters.formatLinden(monthlyOutflow, locale = locale),
                                LocaleFormatters.formatLinden(monthlyCapLinden, locale = locale),
                            ),
                            spentLinden = monthlyOutflow,
                            capLinden = monthlyCapLinden,
                            overMessage = stringResource(
                                R.string.transactions_monthly_budget_over,
                                LocaleFormatters.formatLinden(monthlyOverBy, locale = locale),
                            ),
                            compactCardPadding = compactCardPadding,
                            cardTestTag = "transactions_monthly_budget_card",
                            overBannerTestTag = "transactions_monthly_budget_over_banner",
                        )
                    }

                    if (weeklyCapLinden > 0) {
                        BudgetEnvelopeTile(
                            title = stringResource(R.string.transactions_weekly_budget_title),
                            progressText = stringResource(
                                R.string.transactions_weekly_budget_progress,
                                LocaleFormatters.formatLinden(weeklyOutflow, locale = locale),
                                LocaleFormatters.formatLinden(weeklyCapLinden, locale = locale),
                            ),
                            spentLinden = weeklyOutflow,
                            capLinden = weeklyCapLinden,
                            overMessage = stringResource(
                                R.string.transactions_weekly_budget_over,
                                LocaleFormatters.formatLinden(weeklyOverBy, locale = locale),
                            ),
                            compactCardPadding = compactCardPadding,
                            cardTestTag = "transactions_weekly_budget_card",
                            overBannerTestTag = "transactions_weekly_budget_over_banner",
                        )
                    }

                    if (dailyCapLinden > 0) {
                        BudgetEnvelopeTile(
                            title = stringResource(R.string.transactions_daily_budget_title),
                            progressText = stringResource(R.string.transactions_daily_budget_progress, todayOutflow, dailyCapLinden),
                            spentLinden = todayOutflow,
                            capLinden = dailyCapLinden,
                            overMessage = stringResource(R.string.transactions_daily_budget_over, overBy),
                            compactCardPadding = compactCardPadding,
                            cardTestTag = "transactions_daily_budget_card",
                            overBannerTestTag = "transactions_daily_budget_over_banner",
                        )
                    }

                    if (activeMode != TransactionsInsightsMode.INFLOW && categoryBreakdown.isNotEmpty()) {
                        SpendByCategoryCard(
                            breakdown = categoryBreakdown,
                            selectedCategory = selectedCategoryFilter,
                            onSelectCategory = onToggleCategoryFilter,
                            compactCardPadding = compactCardPadding,
                        )
                    }

                    val showTopPayers = activeMode != TransactionsInsightsMode.OUTFLOW && topPayers.isNotEmpty()
                    if (showTopPayers) {
                        if (look.look.card == CardStyle.BOX) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = contentCs.surfaceContainerLow,
                            useDefaultBorder = false,
                            contentPadding = compactCardPadding,
                            modifier = Modifier.fillMaxWidth().testTag("transactions_top_payers_card"),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                                Text(
                                    text = stringResource(R.string.transactions_top_payers_title),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.linkpointHeading(),
                                )
                                topPayers.forEach { payer ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${LocaleFormatters.isolateBidi(payer.name)} (${LocaleFormatters.formatInteger(payer.count)})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = contentCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = LocaleFormatters.formatSignedLinden(payer.totalInflow),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = look.monoFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = lp.ok,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val showTopRecipients = activeMode != TransactionsInsightsMode.INFLOW && topRecipients.isNotEmpty()
                    if (showTopRecipients) {
                        if (look.look.card == CardStyle.BOX) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = contentCs.surfaceContainerLow,
                            useDefaultBorder = false,
                            contentPadding = compactCardPadding,
                            modifier = Modifier.fillMaxWidth().testTag("transactions_top_recipients_card"),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
                                Text(
                                    text = stringResource(R.string.transactions_top_recipients_title),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.linkpointHeading(),
                                )
                                topRecipients.forEach { recipient ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = "${LocaleFormatters.isolateBidi(recipient.name)} (${LocaleFormatters.formatInteger(recipient.count)})",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = contentCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = LocaleFormatters.formatSignedLinden(-recipient.totalOutflow),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontFamily = look.monoFontFamily,
                                                fontWeight = FontWeight.SemiBold,
                                            ),
                                            color = contentCs.onSurface,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = controlExtraSpacing)
                            .testTag("transactions_ledger_actions"),
                        horizontalSpacing = density.listSpacing,
                        verticalSpacing = density.compactSpacing,
                    ) {
                        ThemedButton(
                            enabled = hasNotices,
                            onClick = onCopySummary,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("transactions_copy_summary_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(stringResource(R.string.transactions_copy_summary_button))
                        }
                        ThemedButton(
                            enabled = exportEnabled,
                            onClick = onExportCsv,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("transactions_insights_export_csv_button"),
                        ) {
                            Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(stringResource(R.string.transactions_export_csv))
                        }
                        ThemedButton(
                            onClick = onOpenGuardrails,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("transactions_guardrails_button"),
                        ) {
                            Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(stringResource(R.string.transactions_guardrails_button))
                        }
                        ThemedButton(
                            enabled = hasNotices,
                            onClick = onRequestClearHistory,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("transactions_clear_history_button"),
                        ) {
                            Icon(LinkpointIcons.Action.ClearList, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(stringResource(R.string.transactions_clear_history))
                        }
                    }
                }
            }
        }
    }
}

private data class InsightsMetricSpec(
    val label: String,
    val signedAmount: Int,
    val valueColor: androidx.compose.ui.graphics.Color,
    val testTag: String,
)

@Composable
private fun InsightsMetricTile(
    label: String,
    signedAmount: Int,
    valueColor: androidx.compose.ui.graphics.Color,
    compactCardPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        useDefaultBorder = false,
        contentPadding = compactCardPadding,
        modifier = modifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
            )
            Text(
                text = LocaleFormatters.formatSignedLinden(signedAmount),
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = look.monoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                color = valueColor,
            )
        }
    }
}
