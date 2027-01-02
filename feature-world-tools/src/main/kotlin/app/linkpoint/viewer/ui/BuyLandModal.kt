package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.fetchEstateCovenantText
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateCovenantInfo
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.LandPreflightState
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseSubmissionResult
import app.linkpoint.core.model.ParcelPurchaseValidationResult
import app.linkpoint.core.model.ParcelPurchaseValidator
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BuyLindenSheet
import app.linkpoint.viewer.ui.components.BuyLindenSheetLogic
import app.linkpoint.viewer.ui.components.CommerceConfirmationDialogDefaults
import app.linkpoint.viewer.ui.components.CommerceLedgerBreakdownCard
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedDropdownSelector
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Pure, host-JVM-testable state helpers for [BuyLandModal] and parcel commerce flows. */
object BuyLandModalDefaults {
    const val COVENANT_REPLY_TIMEOUT_MS = 8_000L

    private val ZERO_UUID = UUID(0L, 0L)

    /** Filter [groups] to only those where the resident holds `GP_LAND_DEED` powers. */
    fun eligibleLandGroups(groups: List<GroupInfo>): List<GroupInfo> = groups.filter { it.id != ZERO_UUID && it.canBuyLandForGroup }

    /** Return a validated `https://` URL string, or null when empty or non-HTTPS. */
    fun validatedHttpsUrl(rawUrl: String): String? = LoginClient.sanitizeOptionalHttpsUrl(rawUrl).takeIf { it.isNotEmpty() }

    /** Format an integer L$ amount or parcel area with locale grouping separators (e.g., `12,500`). */
    fun formatWholeNumber(
        value: Int,
        locale: Locale = Locale.getDefault(),
    ): String = LocaleFormatters.formatInteger(value, locale)

    /** Format parcel pass hours cleanly (e.g., `1h`, `1.5h`, `24h`). */
    fun formatPassDuration(
        passHours: Float,
        locale: Locale = Locale.getDefault(),
    ): String {
        if (passHours <= 0f) return "—"
        return if (passHours % 1f == 0f) {
            "${passHours.toInt()}h"
        } else {
            LocaleFormatters.formatDecimal(passHours, decimals = 1, template = "%sh", locale = locale)
        }
    }

    /** Localized reason when a purchase validation fails, or `null` when [reason] is [ParcelPurchaseValidationResult.Valid]. */
    fun validationSummary(
        reason: ParcelPurchaseValidationResult,
        locale: Locale = Locale.getDefault(),
    ): UiText? = when (reason) {
        is ParcelPurchaseValidationResult.Valid -> null

        ParcelPurchaseValidationResult.NoParcelSelected ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_no_parcel)

        ParcelPurchaseValidationResult.NotForSale ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_not_for_sale)

        ParcelPurchaseValidationResult.InvalidPrice ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_invalid_price)

        is ParcelPurchaseValidationResult.RestrictedToAnotherBuyer ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_restricted_buyer)

        ParcelPurchaseValidationResult.BalanceUnavailable ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_balance_unavailable)

        is ParcelPurchaseValidationResult.InsufficientBalance ->
            UiText.StringResource(
                ViewerResourceBridge.stringResByName("commerce_buy_land_validation_insufficient_balance", "Insufficient L\$ balance (short by %1\$s)."),
                LocaleFormatters.formatLinden(reason.shortfall, locale = locale),
            )

        ParcelPurchaseValidationResult.CovenantNotLoaded ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_covenant_not_loaded)

        ParcelPurchaseValidationResult.CovenantNotAccepted ->
            UiText.StringResource(ViewerResourceBridge.stringResByName("commerce_buy_land_validation_covenant_not_accepted", "You must accept the estate covenant before purchasing."))

        ParcelPurchaseValidationResult.NoEligibleGroupSelected ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_no_eligible_group)

        is ParcelPurchaseValidationResult.MissingGroupLandDeedPower ->
            UiText.StringResource(
                FeatureWorldToolsR.string.commerce_buy_land_validation_missing_group_power,
                reason.groupName,
            )

        ParcelPurchaseValidationResult.PassNotEnabled ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_pass_not_enabled)

        ParcelPurchaseValidationResult.PreflightPending ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_preflight_pending)

        is ParcelPurchaseValidationResult.PreflightFailed ->
            UiText.StringResource(
                FeatureWorldToolsR.string.commerce_buy_land_validation_preflight_failed,
                reason.message,
            )

        ParcelPurchaseValidationResult.MembershipUpgradeRequired ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_membership_upgrade_required)

        ParcelPurchaseValidationResult.TierIncreaseNotAccepted ->
            UiText.StringResource(FeatureWorldToolsR.string.commerce_buy_land_validation_tier_increase_not_accepted)
    }

    /** Localized [validationSummary] for production UI. */
    fun validationSummary(
        context: Context,
        reason: ParcelPurchaseValidationResult,
        locale: Locale = Locale.getDefault(),
    ): String = validationSummary(reason, locale)?.asString(context).orEmpty()
}

/** Open a validated `https://` URL in the system browser; returns false if rejected or unable to launch. */
fun launchValidatedHttpsUrl(context: Context, rawUrl: String): Boolean {
    val safeUrl = BuyLandModalDefaults.validatedHttpsUrl(rawUrl) ?: return false
    return runCatching {
        val intent = Intent(Intent.ACTION_VIEW, safeUrl.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
        true
    }.getOrDefault(false)
}

/** Load state for an estate covenant notecard shared by [BuyLandModal] and [EstateToolsSection]. */
sealed class CovenantLoadState {
    data object Loading : CovenantLoadState()
    data object NoCovenant : CovenantLoadState()
    data class Loaded(val text: String) : CovenantLoadState()
    data class Failed(val message: String) : CovenantLoadState()
}

/**
 * Shared estate covenant notecard loader used by both [BuyLandModal] and [EstateToolsSection].
 * Requests [ViewerSession.requestEstateCovenant] when [covenant] is null (with timeout fallback),
 * short-circuits to [CovenantLoadState.NoCovenant] when the estate has no covenant UUID, and
 * fetches readable text via [ViewerSession.fetchNotecardTextByAssetId] otherwise.
 */
@Composable
fun rememberEstateCovenantState(
    session: ViewerSession,
    covenant: EstateCovenantInfo?,
    retryNonce: Int,
    enabled: Boolean = true,
    onCovenantIdChanged: (() -> Unit)? = null,
): CovenantLoadState {
    val context = LocalContext.current
    var state by remember { mutableStateOf<CovenantLoadState>(CovenantLoadState.Loading) }
    val covenantId = covenant?.covenantId

    LaunchedEffect(covenantId, retryNonce, enabled) {
        onCovenantIdChanged?.invoke()
        if (!enabled) {
            if (covenantId == null) {
                state = CovenantLoadState.Failed(
                    context.getString(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected.")),
                )
            }
            return@LaunchedEffect
        }
        val cid = covenantId
        if (cid == null) {
            state = CovenantLoadState.Loading
            try {
                session.requestEstateCovenant()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state = CovenantLoadState.Failed(
                    e.toUserFacingError(
                        context = context,
                        fallbackResId = ViewerResourceBridge.stringResByName("commerce_buy_land_covenant_request_failed", "Unable to fetch covenant."),
                    ),
                )
                return@LaunchedEffect
            }
            delay(BuyLandModalDefaults.COVENANT_REPLY_TIMEOUT_MS)
            state = CovenantLoadState.Failed(
                context.getString(ViewerResourceBridge.stringResByName("commerce_buy_land_covenant_timeout", "Timed out waiting for simulator reply.")),
            )
            return@LaunchedEffect
        }
        if (!ParcelPurchaseValidator.requiresCovenantAcceptance(cid)) {
            state = CovenantLoadState.NoCovenant
            return@LaunchedEffect
        }
        state = CovenantLoadState.Loading
        state = try {
            val text = session.fetchEstateCovenantText(cid)
            CovenantLoadState.Loaded(text)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            CovenantLoadState.Failed(
                e.toUserFacingError(
                    context = context,
                    fallbackResId = ViewerResourceBridge.stringResByName("commerce_buy_land_covenant_request_failed", "Unable to fetch covenant."),
                ),
            )
        }
    }
    return state
}

/**
 * Shared estate covenant renderer displaying loading, empty-covenant, retryable error, or
 * scrollable covenant text states.
 */
@Composable
fun EstateCovenantViewer(
    state: CovenantLoadState,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    retryEnabled: Boolean = true,
    loadingTestTag: String = "estate_covenant_loading",
    noneTestTag: String = "estate_covenant_none",
    errorTestTag: String = "estate_covenant_error",
    textBoxTestTag: String = "estate_covenant_text_box",
    retryButtonModifier: Modifier = Modifier
        .fillMaxWidth()
        .defaultMinSize(minHeight = 48.dp)
        .testTag("estate_covenant_retry_btn"),
    maxHeight: Dp = 160.dp,
) {
    val cs = MaterialTheme.colorScheme
    Box(modifier = modifier.fillMaxWidth()) {
        when (state) {
            CovenantLoadState.Loading -> {
                ThemedSurface(
                    shape = LocalLinkpointLook.current.tileShape,
                    containerColor = cs.surfaceContainerLowest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .testTag(loadingTestTag),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(LocalLinkpointDensity.current.sectionSpacing),
                        contentAlignment = Alignment.Center,
                    ) {
                        LinkpointLoadingState(
                            layout = LinkpointLoadingLayout.Inline,
                            label = stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_loading),
                        )
                    }
                }
            }

            CovenantLoadState.NoCovenant -> {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag(noneTestTag),
                )
            }

            is CovenantLoadState.Failed -> {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_error, state.message),
                    modifier = Modifier.testTag(errorTestTag),
                    bottomAction = {
                        ThemedButton(
                            onClick = onRetry,
                            enabled = retryEnabled,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = retryButtonModifier,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_retry))
                        }
                    },
                )
            }

            is CovenantLoadState.Loaded -> {
                ThemedSurface(
                    shape = LocalLinkpointLook.current.tileShape,
                    containerColor = cs.surfaceContainerLowest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 84.dp, max = maxHeight)
                        .testTag(textBoxTestTag),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Text(
                        text = state.text.ifBlank {
                            stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_empty)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .compactChromeAdaptiveVerticalScroll()
                            .padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                                ),
                                vertical = LocalLinkpointDensity.current.cardPadding,
                            ),
                    )
                }
            }
        }
    }
}

/**
 * Inline Land Tier Impact card rendered inside [BuyLandModal] between the L$ ledger breakdown and
 * Estate Covenant section. Displays loading, no-change, monthly tier-increase warning (with
 * explicit 48dp acknowledgment checkbox), membership-upgrade blocker (with HTTPS upgrade link),
 * or retryable error states. Hidden when [state] is [LandPreflightState.NotApplicable].
 */
@Composable
internal fun LandTierImpactCard(
    state: LandPreflightState,
    tierIncreaseAccepted: Boolean,
    onTierIncreaseAcceptedChange: (Boolean) -> Unit,
    onRetry: () -> Unit,
    onOpenUpgradeUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (state is LandPreflightState.NotApplicable) return
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("buy_land_tier_impact_section"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
    ) {
        ThemedSectionTitle(
            title = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_section_title),
        )

        when (state) {
            LandPreflightState.NotApplicable -> Unit

            LandPreflightState.Loading -> {
                ThemedSurface(
                    shape = look.tileShape,
                    containerColor = cs.surfaceContainerLowest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("buy_land_preflight_loading"),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(density.sectionSpacing),
                        contentAlignment = Alignment.Center,
                    ) {
                        LinkpointLoadingState(
                            layout = LinkpointLoadingLayout.Inline,
                            label = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_loading),
                        )
                    }
                }
            }

            is LandPreflightState.Error -> {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_error, state.message),
                    modifier = Modifier.testTag("buy_land_preflight_error"),
                    bottomAction = {
                        ThemedButton(
                            onClick = onRetry,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("buy_land_preflight_retry_btn"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(density.compactSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_retry))
                        }
                    },
                )
            }

            is LandPreflightState.Ready -> {
                val membership = state.result.membership
                val landUse = state.result.landUse
                when {
                    membership.upgradeRequired -> {
                        val safeUpgradeUrl = remember(membership.upgradeUrl) {
                            BuyLandModalDefaults.validatedHttpsUrl(membership.upgradeUrl)
                        }
                        ThemedSurface(
                            shape = look.tileShape,
                            containerColor = cs.surfaceContainer,
                            borderColor = cs.error,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointAssertiveAlert()
                                .testTag("buy_land_preflight_membership_blocker"),
                        ) {
                            val surfaceCs = MaterialTheme.colorScheme
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                            look = LocalLinkpointLook.current,
                                            defaultHorizontal = density.cardPadding,
                                        ),
                                        vertical = density.cardPadding,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.ErrorOutline,
                                        contentDescription = null,
                                        tint = surfaceCs.error,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_membership_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = surfaceCs.onSurface,
                                    )
                                }
                                Text(
                                    text = membership.action.ifBlank {
                                        stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_membership_body)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = surfaceCs.onSurfaceVariant,
                                )
                                if (membership.planLabels.isNotEmpty()) {
                                    Text(
                                        text = stringResource(
                                            FeatureWorldToolsR.string.commerce_buy_land_tier_membership_plans,
                                            membership.planLabels.joinToString(", "),
                                        ),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = surfaceCs.onSurface,
                                    )
                                }
                                if (safeUpgradeUrl != null) {
                                    ThemedButton(
                                        onClick = { onOpenUpgradeUrl(safeUpgradeUrl) },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("buy_land_membership_upgrade_btn"),
                                    ) {
                                        Text(stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_membership_upgrade_action))
                                        Spacer(Modifier.width(density.compactSpacing))
                                        Icon(
                                            imageVector = LinkpointIcons.Action.OpenExternal,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    landUse.upgradeRequired -> {
                        ThemedSurface(
                            shape = look.tileShape,
                            containerColor = cs.surfaceContainer,
                            borderColor = cs.tertiary,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus()
                                .testTag("buy_land_preflight_tier_increase"),
                        ) {
                            val surfaceCs = MaterialTheme.colorScheme
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                            look = LocalLinkpointLook.current,
                                            defaultHorizontal = density.cardPadding,
                                        ),
                                        vertical = density.cardPadding,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.WarningAmber,
                                        contentDescription = null,
                                        tint = surfaceCs.tertiary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_increase_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = surfaceCs.onSurface,
                                    )
                                }
                                if (landUse.action.isNotBlank()) {
                                    Text(
                                        text = landUse.action,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = surfaceCs.tertiary,
                                        modifier = Modifier.testTag("buy_land_preflight_tier_action_text"),
                                    )
                                }
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_increase_note),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = surfaceCs.onSurfaceVariant,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(look.tileShape)
                                .themedAudioToggleable(
                                    shape = look.tileShape,
                                    drawBorder = false,
                                    value = tierIncreaseAccepted,
                                    role = Role.Checkbox,
                                    onValueChange = onTierIncreaseAcceptedChange,
                                )
                                .padding(horizontal = density.microSpacing)
                                .testTag("buy_land_tier_ack_checkbox"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            SkinCheckboxIndicator(
                                checked = tierIncreaseAccepted,
                                enabled = true,
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_ack_label),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurface,
                            )
                        }
                    }

                    else -> {
                        ThemedSurface(
                            shape = look.tileShape,
                            containerColor = cs.surfaceContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus()
                                .testTag("buy_land_preflight_no_change"),
                        ) {
                            val surfaceCs = MaterialTheme.colorScheme
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                            look = LocalLinkpointLook.current,
                                            defaultHorizontal = density.cardPadding,
                                        ),
                                        vertical = density.cardPadding,
                                    ),
                                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.CheckCircle,
                                        contentDescription = null,
                                        tint = surfaceCs.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_no_change_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = surfaceCs.onSurface,
                                    )
                                }
                                Text(
                                    text = landUse.action.ifBlank {
                                        stringResource(FeatureWorldToolsR.string.commerce_buy_land_tier_no_change_body)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = surfaceCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Guarded Land Purchase modal built on [ThemedToolPanel], mirroring the Official Second Life Viewer
 * (`llfloaterbuyland.cpp`) and approved Stitch mockup (`35b2bdbd94b64419a5cdf44a3eca3704`).
 */
@Composable
fun BuyLandModal(
    host: ViewerHost,
    parcel: ParcelInfo,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit,
    modifier: Modifier = Modifier,
    preflightLoader: (suspend (billableArea: Int, currencyBuy: Int, language: String, grid: Grid) -> LandPreflightState)? = null,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()

    val balance by session.balance.collectAsStateWithLifecycle()
    val connectionState by session.state.collectAsStateWithLifecycle()
    val covenant by session.estateCovenant.collectAsStateWithLifecycle()
    val allGroups by session.groups.collectAsStateWithLifecycle()
    val activeGroupId by session.activeGroupId.collectAsStateWithLifecycle()
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaBlockReason = remember(rlvaEnabled, rlvaRestrictions) {
        session.rlvaLandPurchaseBlockReason(rlvaEnabled = rlvaEnabled)
    }

    val activeGrid = remember(host.prefs.gridKey, customGrids) {
        Grid.byKey(host.prefs.gridKey, customGrids)
    }
    val buyCurrencyUrl = remember(activeGrid.buyCurrencyUrl) {
        BuyLandModalDefaults.validatedHttpsUrl(activeGrid.buyCurrencyUrl)
    }
    val eligibleGroups = remember(allGroups) {
        BuyLandModalDefaults.eligibleLandGroups(allGroups)
    }

    var buyForGroup by remember { mutableStateOf(false) }
    var selectedGroupId by remember(eligibleGroups, activeGroupId) {
        mutableStateOf(
            eligibleGroups.firstOrNull { it.id == activeGroupId }?.id
                ?: eligibleGroups.firstOrNull()?.id,
        )
    }
    var groupMenuOpen by remember { mutableStateOf(false) }
    var covenantAccepted by remember { mutableStateOf(false) }
    var covenantRetryNonce by remember { mutableIntStateOf(0) }
    var tierIncreaseAccepted by remember { mutableStateOf(false) }
    var preflightRetryNonce by remember { mutableIntStateOf(0) }
    val preflightEnabled = activeGrid.helperUri.isNotBlank() &&
        (preflightLoader != null || connectionState == ConnectionState.CONNECTED)
    var preflightState by remember(preflightEnabled, activeGrid.helperUri) {
        mutableStateOf<LandPreflightState>(
            if (preflightEnabled) LandPreflightState.Loading else LandPreflightState.NotApplicable,
        )
    }
    var submissionError by remember { mutableStateOf<String?>(null) }
    var showBuyLindenSheet by remember { mutableStateOf(false) }

    val billableArea = if (buyForGroup) 0 else parcel.areaSqm.coerceAtLeast(0)

    LaunchedEffect(Unit) {
        try {
            session.refreshBalance()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Balance remains null/stale until next refresh
        }
    }

    LaunchedEffect(preflightEnabled, activeGrid.helperUri, buyForGroup, billableArea, preflightRetryNonce) {
        tierIncreaseAccepted = false
        if (!preflightEnabled) {
            preflightState = LandPreflightState.NotApplicable
            return@LaunchedEffect
        }
        preflightState = LandPreflightState.Loading
        preflightState = try {
            val language = activeLocale.language.ifBlank { "en" }
            if (preflightLoader != null) {
                preflightLoader(billableArea, 0, language, activeGrid)
            } else {
                session.preflightLandPurchase(
                    billableArea = billableArea,
                    currencyBuy = 0,
                    language = language,
                    grid = activeGrid,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LandPreflightState.Error(
                e.toUserFacingError(
                    context = context,
                    fallbackResId = FeatureWorldToolsR.string.commerce_buy_land_tier_error_fallback,
                ),
            )
        }
    }

    val covenantId = covenant?.covenantId
    val covenantState = rememberEstateCovenantState(
        session = session,
        covenant = covenant,
        retryNonce = covenantRetryNonce,
        onCovenantIdChanged = { covenantAccepted = false },
    )

    val selectedGroup = remember(eligibleGroups, selectedGroupId) {
        eligibleGroups.firstOrNull { it.id == selectedGroupId }
    }
    val requiresCovenant = covenant != null && ParcelPurchaseValidator.requiresCovenantAcceptance(covenantId)
    val covenantReady = covenant != null && (!requiresCovenant || covenantState is CovenantLoadState.Loaded)
    val validation = ParcelPurchaseValidator.validatePurchase(
        parcel = parcel,
        selfId = session.selfId,
        currentBalance = balance,
        buyForGroup = buyForGroup,
        selectedGroup = selectedGroup,
        covenantId = covenantId,
        covenantLoaded = covenantReady,
        covenantAccepted = covenantAccepted,
        preflightState = preflightState,
        tierIncreaseAccepted = tierIncreaseAccepted,
    )
    val canConfirm = covenant != null &&
        validation is ParcelPurchaseValidationResult.Valid &&
        rlvaBlockReason == null

    val parcelFallback = stringResource(ViewerResourceBridge.stringResByName("settings_estate_tools_parcel_fallback", "Parcel"))
    val parcelTitle = parcel.name.ifBlank { parcelFallback }
    val formattedArea = BuyLandModalDefaults.formatWholeNumber(parcel.areaSqm, locale = activeLocale)
    val formattedPrice = BuyLandModalDefaults.formatWholeNumber(parcel.salePrice, locale = activeLocale)
    val formattedBalance = balance?.let { LocaleFormatters.formatLinden(it, locale = activeLocale) } ?: LocaleFormatters.isolateLtr("L$ —")
    val projectedBalance = balance?.let { it - parcel.salePrice }
    val formattedProjectedBalance = projectedBalance?.let {
        CommerceConfirmationDialogDefaults.formatSignedLinden(it) { amount ->
            BuyLandModalDefaults.formatWholeNumber(amount, locale = activeLocale)
        }
    } ?: LocaleFormatters.isolateLtr("L$ —")

    ThemedCommerceConfirmationDialog(
        title = stringResource(FeatureWorldToolsR.string.commerce_buy_land_title),
        subtitle = stringResource(
            ViewerResourceBridge.stringResByName("commerce_buy_land_subtitle", "%1\$s · %2\$s m²"),
            LocaleFormatters.isolateBidi(parcelTitle),
            LocaleFormatters.isolateLtr(formattedArea),
        ),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("buy_land_modal"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            // 1. Segmented ownership toggle: Buy for Myself / Buy for Group
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                val myselfLabel = stringResource(FeatureWorldToolsR.string.commerce_buy_land_for_myself)
                val groupLabel = stringResource(FeatureWorldToolsR.string.commerce_buy_land_for_group)
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = false,
                            label = myselfLabel,
                            testTag = "buy_land_mode_myself",
                        ),
                        ThemedSegmentedOption(
                            value = true,
                            label = groupLabel,
                            testTag = "buy_land_mode_group",
                        ),
                    ),
                    selectedValue = buyForGroup,
                    onSelect = { selected ->
                        buyForGroup = selected
                        submissionError = null
                    },
                    role = Role.RadioButton,
                    fillMaxWidth = true,
                    scrollable = false,
                )

                if (buyForGroup) {
                    if (eligibleGroups.isEmpty()) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_no_eligible_groups),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("buy_land_no_eligible_groups"),
                        )
                    } else {
                        val chosenLabel = selectedGroup?.name
                            ?: stringResource(FeatureWorldToolsR.string.commerce_buy_land_select_group)
                        ThemedDropdownSelector(
                            label = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_perms_group", "Group")),
                            selectedValue = chosenLabel,
                            expanded = groupMenuOpen,
                            onExpandedChange = { groupMenuOpen = it },
                            modifier = Modifier.testTag("buy_land_group_selector"),
                        ) {
                            for (group in eligibleGroups) {
                                ThemedDropdownMenuItem(
                                    text = { Text(group.name) },
                                    onClick = {
                                        selectedGroupId = group.id
                                        groupMenuOpen = false
                                        submissionError = null
                                    },
                                )
                            }
                        }
                    }
                }
            }

            // 2. Parcel Price, Current Balance, and Projected Balance ledger card
            val hasShortfall = balance != null && parcel.salePrice > 0 && balance!! < parcel.salePrice
            val isBalanceUnavailable = balance == null && parcel.salePrice > 0
            CommerceLedgerBreakdownCard(
                amountLabel = stringResource(FeatureWorldToolsR.string.commerce_buy_land_sale_price),
                amountValue = LocaleFormatters.formatLinden(parcel.salePrice, locale = activeLocale),
                amountTestTag = "buy_land_sale_price",
                amountIsError = hasShortfall,
                currentBalanceLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_linden_payment_modal_current_balance", "Current Balance")),
                currentBalanceValue = formattedBalance,
                currentBalanceTestTag = "buy_land_current_balance",
                currentBalanceIsError = balance != null && balance!! < parcel.salePrice,
                projectedBalanceLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_ledger_projected_balance", "Projected Balance")),
                projectedBalanceValue = formattedProjectedBalance,
                projectedBalanceTestTag = "buy_land_projected_balance",
                projectedBalanceIsError = projectedBalance != null && projectedBalance < 0,
                currentBalanceTrailingAction = if (activeGrid.helperUri.isNotBlank() || buyCurrencyUrl != null) {
                    {
                        ThemedButton(
                            onClick = { showBuyLindenSheet = true },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("buy_land_buy_l_btn"),
                            playInteractionSound = false,
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("commerce_linden_payment_modal_buy_l", "Buy L\$")))
                        }
                    }
                } else {
                    null
                },
                warningCallout = if (hasShortfall || isBalanceUnavailable) {
                    {
                        when {
                            hasShortfall -> {
                                val shortfall = BuyLandModalDefaults.formatWholeNumber(parcel.salePrice - balance!!, locale = activeLocale)
                                Text(
                                    text = stringResource(
                                        FeatureWorldToolsR.string.commerce_buy_land_shortfall,
                                        LocaleFormatters.isolateLtr(shortfall),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.error,
                                    modifier = Modifier
                                        .linkpointAssertiveAlert()
                                        .testTag("buy_land_shortfall_error"),
                                )
                            }

                            isBalanceUnavailable -> {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_balance_unavailable),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.error,
                                    modifier = Modifier
                                        .linkpointAssertiveAlert()
                                        .testTag("buy_land_balance_unavailable"),
                                )
                            }
                        }
                    }
                } else {
                    null
                },
            )

            // 3. Inline Land Tier Impact card (hidden when grid has no helperUri)
            LandTierImpactCard(
                state = preflightState,
                tierIncreaseAccepted = tierIncreaseAccepted,
                onTierIncreaseAcceptedChange = { accepted ->
                    tierIncreaseAccepted = accepted
                    submissionError = null
                },
                onRetry = {
                    submissionError = null
                    preflightRetryNonce++
                },
                onOpenUpgradeUrl = { url ->
                    val _ = launchValidatedHttpsUrl(context, url)
                },
            )

            // 4. Estate Covenant section
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedSectionTitle(
                        title = stringResource(FeatureWorldToolsR.string.commerce_buy_land_estate_covenant),
                    )
                    val estateName = covenant?.estateName?.takeIf { it.isNotBlank() }
                    if (estateName != null) {
                        Text(
                            text = estateName,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                EstateCovenantViewer(
                    state = covenantState,
                    onRetry = {
                        submissionError = null
                        covenantRetryNonce++
                    },
                    noneTestTag = "buy_land_covenant_none",
                    errorTestTag = "buy_land_covenant_error",
                    textBoxTestTag = "buy_land_covenant_text_box",
                    retryButtonModifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("buy_land_covenant_retry_btn"),
                )

                if (covenantState is CovenantLoadState.Loaded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(LocalLinkpointLook.current.tileShape)
                            .themedAudioToggleable(
                                shape = LocalLinkpointLook.current.tileShape,
                                drawBorder = false,
                                value = covenantAccepted,
                                role = Role.Checkbox,
                                onValueChange = {
                                    covenantAccepted = it
                                    submissionError = null
                                },
                            )
                            .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
                            .testTag("buy_land_covenant_checkbox"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        SkinCheckboxIndicator(
                            checked = covenantAccepted,
                            enabled = true,
                        )
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.commerce_buy_land_covenant_accept),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                        )
                    }
                }
            }

            rlvaBlockReason?.let { reason ->
                ThemedInlineStatusBanner(
                    message = reason.formatLocalized(context),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("buy_land_rlva_warning_banner"),
                )
            }

            submissionError?.let { errorMessage ->
                ThemedInlineStatusBanner(
                    message = errorMessage,
                    modifier = Modifier.testTag("buy_land_submission_error"),
                )
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            // 4. Bottom action bar: Cancel + Confirm Purchase
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 10.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("buy_land_cancel_btn"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
                }
                ThemedButton(
                    onClick = {
                        val result = session.buyCurrentParcel(
                            buyForGroup = buyForGroup,
                            groupId = selectedGroup?.id,
                            covenantLoaded = covenantReady,
                            covenantAccepted = covenantAccepted,
                            preflightState = preflightState,
                            tierIncreaseAccepted = tierIncreaseAccepted,
                        )
                        when (result) {
                            is ParcelPurchaseSubmissionResult.Sent -> {
                                submissionError = null
                                onStatus(
                                    context.getString(
                                        FeatureWorldToolsR.string.commerce_buy_land_sent,
                                        LocaleFormatters.isolateLtr(BuyLandModalDefaults.formatWholeNumber(result.notice.amount, locale = activeLocale)),
                                    ),
                                )
                                onDismiss()
                            }

                            is ParcelPurchaseSubmissionResult.Rejected -> {
                                val message = context.getString(
                                    FeatureWorldToolsR.string.commerce_buy_land_rejected,
                                    BuyLandModalDefaults.validationSummary(context, result.reason, locale = activeLocale),
                                )
                                submissionError = message
                                onStatus(message)
                            }

                            is ParcelPurchaseSubmissionResult.BlockedByRlva -> {
                                val message = result.reason.formatLocalized(context)
                                submissionError = message
                                onStatus(message)
                            }

                            ParcelPurchaseSubmissionResult.Disconnected -> {
                                val message = context.getString(
                                    FeatureWorldToolsR.string.commerce_buy_land_rejected,
                                    context.getString(ViewerResourceBridge.stringResByName("commerce_buy_land_disconnected", "Not connected to a simulator.")),
                                )
                                submissionError = message
                                onStatus(message)
                            }
                        }
                    },
                    enabled = canConfirm,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("buy_land_confirm_btn"),
                ) {
                    Text(
                        text = stringResource(
                            ViewerResourceBridge.stringResByName("commerce_buy_land_confirm_price", "Confirm Purchase · L\$ %1\$s"),
                            LocaleFormatters.isolateLtr(formattedPrice),
                        ),
                    )
                }
            }
        }
    }

    if (showBuyLindenSheet) {
        BuyLindenSheet(
            activeGrid = activeGrid,
            currentBalance = balance,
            shortfallAmountLinden = BuyLindenSheetLogic.computeShortfall(parcel.salePrice, balance),
            purchaseContextLabel = parcel.name.ifBlank { null },
            session = session,
            onDismiss = { showBuyLindenSheet = false },
            onPurchaseSuccess = {
                showBuyLindenSheet = false
                submissionError = null
            },
        )
    }
}
