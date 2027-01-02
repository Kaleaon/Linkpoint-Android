package app.linkpoint.viewer.widgets

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.lazy.LazyColumn
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.linkpoint.viewer.EconomyWidgetSnapshot
import app.linkpoint.viewer.EconomyWidgetStore
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

internal const val ECONOMY_REDACTED_MASK = "L$ ••••"

/** Pure, JVM-testable presentation state for [EconomyGlanceWidget]. */
internal data class EconomyWidgetPresentation(
    val accountLabel: String?,
    val balanceDisplay: String,
    val monthlyBudgetDisplay: String?,
    val recentSpendDisplay: String,
    val budgetPercent: Int?,
    val isOverBudget: Boolean,
    val isPrivacyRedacted: Boolean,
    val hasMonthlyCap: Boolean,
)

internal fun mapEconomyWidgetPresentation(
    snapshot: EconomyWidgetSnapshot?,
    config: EconomyWidgetConfig,
    locale: Locale = Locale.getDefault(),
): EconomyWidgetPresentation {
    val normalizedConfig = config.normalized()
    val resolvedLabel = snapshot?.accountLabel?.trim()?.takeIf { it.isNotEmpty() }
        ?: normalizedConfig.accountLabel.takeIf { it.isNotEmpty() }

    if (normalizedConfig.privacyRedacted) {
        val hasCap = (snapshot?.monthlyCapLinden ?: 0) > 0
        val capPercent = if (snapshot != null && snapshot.monthlyCapLinden > 0) {
            ((snapshot.monthlySpentLinden.toDouble() / snapshot.monthlyCapLinden.toDouble()) * 100.0)
                .roundToInt()
                .coerceAtLeast(0)
        } else {
            null
        }
        return EconomyWidgetPresentation(
            accountLabel = resolvedLabel,
            balanceDisplay = ECONOMY_REDACTED_MASK,
            monthlyBudgetDisplay = if (hasCap) ECONOMY_REDACTED_MASK else null,
            recentSpendDisplay = ECONOMY_REDACTED_MASK,
            budgetPercent = capPercent,
            isOverBudget = snapshot != null && snapshot.monthlyCapLinden > 0 && snapshot.monthlySpentLinden > snapshot.monthlyCapLinden,
            isPrivacyRedacted = true,
            hasMonthlyCap = hasCap,
        )
    }

    val formatter = NumberFormat.getIntegerInstance(locale)
    fun formatLinden(amount: Int): String = "L$ ${formatter.format(amount)}"

    if (snapshot == null) {
        return EconomyWidgetPresentation(
            accountLabel = resolvedLabel,
            balanceDisplay = PRESENCE_UNKNOWN_PLACEHOLDER,
            monthlyBudgetDisplay = null,
            recentSpendDisplay = PRESENCE_UNKNOWN_PLACEHOLDER,
            budgetPercent = null,
            isOverBudget = false,
            isPrivacyRedacted = false,
            hasMonthlyCap = false,
        )
    }

    val balanceText = snapshot.balanceLinden?.let(::formatLinden) ?: PRESENCE_UNKNOWN_PLACEHOLDER
    val hasCap = snapshot.monthlyCapLinden > 0
    val budgetPercent = if (hasCap) {
        ((snapshot.monthlySpentLinden.toDouble() / snapshot.monthlyCapLinden.toDouble()) * 100.0)
            .roundToInt()
            .coerceAtLeast(0)
    } else {
        null
    }
    val monthlyText = if (hasCap) {
        "${formatLinden(snapshot.monthlySpentLinden)} / ${formatLinden(snapshot.monthlyCapLinden)}"
    } else {
        formatLinden(snapshot.monthlySpentLinden)
    }
    val recentText = formatLinden(snapshot.recentSpendLinden)

    return EconomyWidgetPresentation(
        accountLabel = resolvedLabel,
        balanceDisplay = balanceText,
        monthlyBudgetDisplay = monthlyText,
        recentSpendDisplay = recentText,
        budgetPercent = budgetPercent,
        isOverBudget = hasCap && snapshot.monthlySpentLinden > snapshot.monthlyCapLinden,
        isPrivacyRedacted = false,
        hasMonthlyCap = hasCap,
    )
}

/**
 * Glance [ActionCallback] that toggles per-instance privacy redaction for [EconomyGlanceWidget]
 * without affecting any other widget instance.
 */
class ToggleEconomyPrivacyWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val _ = updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
            prefs.toMutablePreferences().apply {
                val current = this[WidgetInstancePrefs.KEY_PRIVACY_REDACTED] ?: false
                this[WidgetInstancePrefs.KEY_PRIVACY_REDACTED] = !current
            }
        }
        EconomyGlanceWidget().update(context, glanceId)
    }
}

/**
 * Reconfigurable Jetpack Glance widget displaying account-scoped L$ balance, monthly budget
 * progress, and recent spend with optional per-instance privacy masking.
 *
 * Strictly push-driven (`updatePeriodMillis = 0`) from [EconomyWidgetStore] whenever
 * `LindenLedgerStore`, `LindenSpendGuardrails`, or live `ViewerSession.balance` changes.
 */
class EconomyGlanceWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<Preferences> = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(COMPACT_SIZE, EXPANDED_SIZE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localizedContext = LocalizedContextProvider.wrap(context)
        val palette = PresenceWidgetColors.resolveForContext(localizedContext)
        provideContent {
            val prefs = currentState<Preferences>()
            val config = WidgetInstancePrefs.readEconomyConfig(prefs)
            val (resolvedAccountKey, resolvedAccountLabel) = resolveEconomyAccount(localizedContext, config)
            val snapshot = if (resolvedAccountKey.isNotEmpty()) {
                EconomyWidgetStore.readOrComputeFromDisk(
                    context = localizedContext,
                    accountKey = resolvedAccountKey,
                    accountLabel = resolvedAccountLabel,
                )
            } else {
                null
            }
            val model = mapEconomyWidgetPresentation(
                snapshot = snapshot,
                config = config.copy(accountLabel = resolvedAccountLabel),
            )
            EconomyWidgetContent(
                context = localizedContext,
                model = model,
                palette = palette,
            )
        }
    }

    companion object {
        internal val COMPACT_SIZE = DpSize(250.dp, 110.dp)
        internal val EXPANDED_SIZE = DpSize(250.dp, 180.dp)

        private val updateScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        fun pushUpdate(context: Context) {
            val appContext = context.applicationContext ?: context
            val _ = updateScope.launch {
                val _ = runCatching {
                    EconomyGlanceWidget().updateAll(appContext)
                }
            }
        }
    }
}

open class EconomyGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = EconomyGlanceWidget()
}

private fun resolveEconomyAccount(
    context: Context,
    config: EconomyWidgetConfig,
): Pair<String, String> {
    if (config.accountId.isNotEmpty()) {
        return config.accountId to config.accountLabel
    }
    return runCatching {
        val prefs = Prefs(context.applicationContext ?: context)
        val accounts = prefs.loadSavedAccounts()
        val first = accounts.firstOrNull()
        if (first != null) {
            prefs.canonicalAccountScope(first.gridKey, first.residentName) to first.residentName
        } else {
            "" to ""
        }
    }.getOrDefault("" to "")
}

@Composable
private fun EconomyWidgetContent(
    context: Context,
    model: EconomyWidgetPresentation,
    palette: PresenceWidgetPalette,
) {
    val size = LocalSize.current
    val isCompact = size.height < EconomyGlanceWidget.EXPANDED_SIZE.height
    val density = LookResolver.densityTokensFor(
        if (isCompact) DensityProfile.COMPACT else DensityProfile.STANDARD,
    )
    val borderWidth = if (palette.highContrast) 2.dp else 1.dp
    val innerCornerRadius = if (palette.highContrast) 8.dp else 9.dp
    val chipBorderProvider = ColorProvider(palette.chipBorder)
    val openAppIntent = PresenceWidgetDeepLink.createLaunchIntent(context, PresenceWidgetDestination.WORLD)

    val accountTitle = model.accountLabel?.let { LocaleFormatters.isolateBidi(it) }
        ?: context.getString(R.string.economy_widget_no_account)
    val privacyToggleLabel = context.getString(
        if (model.isPrivacyRedacted) {
            R.string.economy_widget_privacy_show
        } else {
            R.string.economy_widget_privacy_hide
        },
    )
    val budgetStatusBg = when {
        model.isOverBudget -> ColorProvider(palette.unreadBadgeBackground)
        model.hasMonthlyCap -> ColorProvider(palette.accentOnline)
        else -> ColorProvider(palette.chipBackground)
    }
    val budgetStatusFg = when {
        model.isOverBudget -> ColorProvider(palette.textOnUnreadBadge)
        model.hasMonthlyCap -> ColorProvider(palette.textOnOnlineBadge)
        else -> ColorProvider(palette.textOnChip)
    }

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(palette.surface))
            .cornerRadius(16.dp)
            .clickable(actionStartActivity(openAppIntent))
            .padding(
                horizontal = density.screenPadding,
                vertical = density.cardPadding,
            ),
    ) {
        LazyColumn(modifier = GlanceModifier.fillMaxSize()) {
            item {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically,
                    ) {
                        Column(modifier = GlanceModifier.defaultWeight()) {
                            Text(
                                text = context.getString(R.string.economy_widget_label),
                                style = TextStyle(
                                    color = ColorProvider(palette.secondaryTextOnSurface),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                maxLines = 1,
                            )
                            Text(
                                text = accountTitle,
                                style = TextStyle(
                                    color = ColorProvider(palette.textOnSurface),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                            )
                        }
                        Spacer(modifier = GlanceModifier.width(density.compactSpacing))
                        Box(
                            modifier = GlanceModifier
                                .background(chipBorderProvider)
                                .cornerRadius(10.dp)
                                .clickable(actionRunCallback<ToggleEconomyPrivacyWidgetAction>())
                                .semantics { contentDescription = privacyToggleLabel }
                                .padding(borderWidth),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = GlanceModifier
                                    .background(ColorProvider(palette.chipBackground))
                                    .cornerRadius(innerCornerRadius)
                                    .padding(horizontal = density.textButtonHorizontalPadding, vertical = 4.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = privacyToggleLabel,
                                    style = TextStyle(
                                        color = ColorProvider(palette.textOnChip),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(modifier = GlanceModifier.height(density.compactSpacing))
                }
            }

            item {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Vertical.CenterVertically,
                    ) {
                        Text(
                            text = model.balanceDisplay,
                            modifier = GlanceModifier.defaultWeight(),
                            style = TextStyle(
                                color = ColorProvider(palette.textOnSurface),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                        if (model.budgetPercent != null) {
                            Spacer(modifier = GlanceModifier.width(density.compactSpacing))
                            Box(
                                modifier = GlanceModifier
                                    .background(chipBorderProvider)
                                    .cornerRadius(10.dp)
                                    .padding(borderWidth),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = GlanceModifier
                                        .background(budgetStatusBg)
                                        .cornerRadius(innerCornerRadius)
                                        .padding(horizontal = density.textButtonHorizontalPadding, vertical = 3.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = context.getString(R.string.economy_widget_budget_pct, model.budgetPercent),
                                        style = TextStyle(
                                            color = budgetStatusFg,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        ),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(modifier = GlanceModifier.height(density.compactSpacing))
                }
            }

            item {
                Column(modifier = GlanceModifier.fillMaxWidth()) {
                    val monthlyLine = model.monthlyBudgetDisplay?.let {
                        context.getString(R.string.economy_widget_monthly_spend, it)
                    } ?: context.getString(R.string.economy_widget_no_monthly_cap)
                    Text(
                        text = monthlyLine,
                        style = TextStyle(
                            color = ColorProvider(palette.secondaryTextOnSurface),
                            fontSize = 12.sp,
                        ),
                        maxLines = 1,
                    )
                    if (!isCompact) {
                        Spacer(modifier = GlanceModifier.height(density.microSpacing))
                        Text(
                            text = context.getString(R.string.economy_widget_today_spend, model.recentSpendDisplay),
                            style = TextStyle(
                                color = ColorProvider(palette.secondaryTextOnSurface),
                                fontSize = 12.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
