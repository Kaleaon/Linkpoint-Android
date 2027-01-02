package app.linkpoint.viewer.widgets

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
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
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.LocalizedContextProvider
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import app.linkpoint.viewer.ui.components.LocaleFormatters
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Intent helpers for [QuickActionsGlanceWidget] landmark teleports and cold-start routine triggers. */
object QuickActionsWidgetDeepLink {
    const val EXTRA_WIDGET_ROUTINE_ID = "app.linkpoint.extra.WIDGET_ROUTINE_ID"
    const val ACTION_RUN_WIDGET_ROUTINE = "app.linkpoint.viewer.action.WIDGET_RUN_ROUTINE"
    const val TRIGGER_SOURCE = "Home Screen Widget"

    /**
     * Builds an `ACTION_VIEW` SLURL teleport intent routed through [MainActivity] and
     * `ViewerHost.handleExternalSlurl` using [CachedFavoriteLandmark] coordinates.
     */
    fun createLandmarkTeleportIntent(
        context: Context,
        landmark: CachedFavoriteLandmark,
    ): Intent? {
        val slurl = PairingPayloadCodec.encodeSlurl(
            regionName = landmark.regionName,
            x = landmark.x,
            y = landmark.y,
            z = landmark.z,
        ) ?: return null
        return Intent(Intent.ACTION_VIEW, slurl.toUri(), context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }

    /**
     * Cold-start fallback intent when [ViewerHost] is not yet initialized in memory.
     * [MainActivity] routes this strictly through `ViewerHost.runRoutineFromTrigger` so the MCP
     * kill switch and routine tool allowlist remain enforced.
     */
    fun createRoutineTriggerIntent(
        context: Context,
        routineId: String,
    ): Intent = Intent(context, MainActivity::class.java).apply {
        action = ACTION_RUN_WIDGET_ROUTINE
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        putExtra(EXTRA_WIDGET_ROUTINE_ID, routineId.trim())
    }

    fun parseRoutineId(intent: Intent?): String? = intent?.getStringExtra(EXTRA_WIDGET_ROUTINE_ID)?.trim()?.takeIf { it.isNotEmpty() }

    fun clearFromIntent(intent: Intent?) {
        intent?.removeExtra(EXTRA_WIDGET_ROUTINE_ID)
    }
}

/** Pure, JVM-testable slot representation rendered by [QuickActionsGlanceWidget]. */
internal sealed interface QuickActionWidgetSlot {
    val label: String

    data class Routine(
        val routineId: String,
        override val label: String,
    ) : QuickActionWidgetSlot

    data class Landmark(
        val landmark: CachedFavoriteLandmark,
        override val label: String,
        val subtitle: String,
    ) : QuickActionWidgetSlot
}

/** Pure, JVM-testable presentation state for [QuickActionsGlanceWidget]. */
internal data class QuickActionsWidgetPresentation(
    val slots: List<QuickActionWidgetSlot>,
    val isConfigured: Boolean,
)

internal fun mapQuickActionsPresentation(
    config: QuickActionsWidgetConfig,
    availableRoutines: List<QuickRoutine>,
    resolveRoutineLabel: (QuickRoutine) -> String = { it.name },
): QuickActionsWidgetPresentation {
    val normalized = config.normalized()
    val routinesById = availableRoutines.associateBy { it.id.lowercase() }
    val slots = ArrayList<QuickActionWidgetSlot>(WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS)

    for (routineId in normalized.pinnedRoutineIds) {
        if (slots.size >= WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS) break
        val routine = routinesById[routineId.lowercase()]
        val label = routine?.let(resolveRoutineLabel)?.trim()?.takeIf { it.isNotEmpty() } ?: routineId
        val _ = slots.add(QuickActionWidgetSlot.Routine(routineId = routine?.id ?: routineId, label = label))
    }

    for (landmark in normalized.pinnedLandmarks) {
        if (slots.size >= WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS) break
        val _ = slots.add(
            QuickActionWidgetSlot.Landmark(
                landmark = landmark,
                label = landmark.name,
                subtitle = landmark.coordinatesLabel(),
            ),
        )
    }

    return QuickActionsWidgetPresentation(
        slots = slots,
        isConfigured = normalized.configured || slots.isNotEmpty(),
    )
}

/**
 * Pure, JVM-testable coordinator for [RunRoutineWidgetAction].
 *
 * Routes routine triggers strictly through [onRunRoutineFromTrigger] (backed by
 * `ViewerHostMcpController.runRoutineFromTrigger`) when a host is available so the MCP kill switch
 * and [QuickRoutineRunner.isToolAllowedInRoutine] allowlist remain enforced, or falls back to
 * launching [MainActivity] with [QuickActionsWidgetDeepLink.createRoutineTriggerIntent] on cold start.
 */
internal fun performWidgetRoutineTrigger(
    context: Context,
    routineId: String,
    hostAvailable: Boolean,
    onRunRoutineFromTrigger: (routineId: String, triggerSource: String) -> Boolean,
    onLaunchFallbackActivity: (Context, Intent) -> Unit = { ctx, intent -> ctx.startActivity(intent) },
): Boolean {
    val cleanId = routineId.trim()
    if (cleanId.isEmpty()) return false
    if (hostAvailable) {
        return onRunRoutineFromTrigger(cleanId, QuickActionsWidgetDeepLink.TRIGGER_SOURCE)
    }
    val fallbackIntent = QuickActionsWidgetDeepLink.createRoutineTriggerIntent(context, cleanId)
    val _ = runCatching { onLaunchFallbackActivity(context, fallbackIntent) }
    return false
}

/** Glance [ActionCallback] that executes a pinned routine through `ViewerHostMcpController.runRoutineFromTrigger`. */
class RunRoutineWidgetAction : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters,
    ) {
        val routineId = parameters[PARAM_ROUTINE_ID].orEmpty()
        val host: ViewerHost? = (context.applicationContext as? LinkpointApp)?.hostOrNull
        val _ = performWidgetRoutineTrigger(
            context = context,
            routineId = routineId,
            hostAvailable = host != null,
            onRunRoutineFromTrigger = { id, source ->
                host?.runRoutineFromTrigger(
                    routineId = id,
                    triggerSource = source,
                    userInitiated = true,
                ) ?: false
            },
        )
    }

    companion object {
        val PARAM_ROUTINE_ID: ActionParameters.Key<String> = ActionParameters.Key("routine_id")
    }
}

/**
 * Reconfigurable Jetpack Glance widget displaying up to 6 user-pinned MCP routines and favorite
 * landmarks for one-tap execution from the Android home screen.
 *
 * Strictly push-driven (`updatePeriodMillis = 0`) with per-instance settings persisted via
 * [PreferencesGlanceStateDefinition].
 */
class QuickActionsGlanceWidget : GlanceAppWidget() {
    override val stateDefinition: GlanceStateDefinition<Preferences> = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(COMPACT_SIZE, EXPANDED_SIZE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localizedContext = LocalizedContextProvider.wrap(context)
        val palette = PresenceWidgetColors.resolveForContext(localizedContext)
        val availableRoutines = loadAvailableWidgetRoutines(localizedContext)
        provideContent {
            val prefs = currentState<Preferences>()
            val config = WidgetInstancePrefs.readQuickActionsConfig(prefs)
            val model = mapQuickActionsPresentation(
                config = config,
                availableRoutines = availableRoutines,
                resolveRoutineLabel = { routine -> LocalizedQuickRoutines.localizedName(localizedContext, routine) },
            )
            QuickActionsWidgetContent(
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
                    QuickActionsGlanceWidget().updateAll(appContext)
                }
            }
        }
    }
}

open class QuickActionsGlanceWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = QuickActionsGlanceWidget()
}

internal fun loadAvailableWidgetRoutines(context: Context): List<QuickRoutine> {
    val hostRoutines = (context.applicationContext as? LinkpointApp)?.hostOrNull?.allRoutines?.value
    if (!hostRoutines.isNullOrEmpty()) {
        return hostRoutines.filter { routine ->
            routine.steps.all { step -> QuickRoutineRunner.isToolAllowedInRoutine(step.toolName) }
        }
    }
    val customRoutines = runCatching {
        val prefs = Prefs(context.applicationContext ?: context)
        prefs.loadCustomRoutines(prefs.activeGridCacheKey)
    }.getOrDefault(emptyList())
    return (BuiltInRoutines.ALL + customRoutines).filter { routine ->
        routine.steps.all { step -> QuickRoutineRunner.isToolAllowedInRoutine(step.toolName) }
    }
}

@Composable
private fun QuickActionsWidgetContent(
    context: Context,
    model: QuickActionsWidgetPresentation,
    palette: PresenceWidgetPalette,
) {
    val size = LocalSize.current
    val isCompact = size.height < QuickActionsGlanceWidget.EXPANDED_SIZE.height
    val density = LookResolver.densityTokensFor(
        if (isCompact) DensityProfile.COMPACT else DensityProfile.STANDARD,
    )
    val openAppIntent = PresenceWidgetDeepLink.createLaunchIntent(context, PresenceWidgetDestination.WORLD)

    Box(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(ColorProvider(palette.surface))
            .cornerRadius(16.dp)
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
                        Text(
                            text = context.getString(R.string.quick_actions_widget_label),
                            modifier = GlanceModifier.defaultWeight(),
                            style = TextStyle(
                                color = ColorProvider(palette.textOnSurface),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                    }
                    Spacer(modifier = GlanceModifier.height(density.itemSpacing))
                }
            }

            if (model.slots.isEmpty()) {
                item {
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .background(ColorProvider(palette.chipBackground))
                            .cornerRadius(10.dp)
                            .clickable(actionStartActivity(openAppIntent))
                            .padding(horizontal = density.screenPadding, vertical = density.cardPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = context.getString(R.string.quick_actions_widget_empty_hint),
                            style = TextStyle(
                                color = ColorProvider(palette.textOnChip),
                                fontSize = 12.sp,
                            ),
                            maxLines = 3,
                        )
                    }
                }
            } else {
                val rows = model.slots.chunked(2)
                for (rowSlots in rows) {
                    item {
                        Column(modifier = GlanceModifier.fillMaxWidth()) {
                            Row(
                                modifier = GlanceModifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Vertical.CenterVertically,
                            ) {
                                QuickActionSlotChip(
                                    context = context,
                                    slot = rowSlots[0],
                                    palette = palette,
                                    density = density,
                                    modifier = GlanceModifier.defaultWeight(),
                                )
                                if (rowSlots.size > 1) {
                                    Spacer(modifier = GlanceModifier.width(density.menuItemVerticalPadding))
                                    QuickActionSlotChip(
                                        context = context,
                                        slot = rowSlots[1],
                                        palette = palette,
                                        density = density,
                                        modifier = GlanceModifier.defaultWeight(),
                                    )
                                }
                            }
                            Spacer(modifier = GlanceModifier.height(density.menuItemVerticalPadding))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionSlotChip(
    context: Context,
    slot: QuickActionWidgetSlot,
    palette: PresenceWidgetPalette,
    density: ResolvedDensityTokens,
    modifier: GlanceModifier = GlanceModifier,
) {
    val borderWidth = if (palette.highContrast) 2.dp else 1.dp
    val innerCornerRadius = if (palette.highContrast) 8.dp else 9.dp
    val displayLabel = LocaleFormatters.isolateBidi(slot.label)
    val (subtitle, accessibleLabel, clickModifier) = when (slot) {
        is QuickActionWidgetSlot.Routine -> {
            val typeLabel = context.getString(R.string.quick_actions_widget_slot_routine_type)
            val cd = context.getString(R.string.quick_actions_widget_slot_cd, displayLabel, typeLabel)
            val action = actionRunCallback<RunRoutineWidgetAction>(
                actionParametersOf(RunRoutineWidgetAction.PARAM_ROUTINE_ID to slot.routineId),
            )
            Triple(typeLabel, cd, GlanceModifier.clickable(action))
        }

        is QuickActionWidgetSlot.Landmark -> {
            val subtitleText = LocaleFormatters.isolateBidi(slot.landmark.regionName)
            val cd = context.getString(
                R.string.quick_actions_widget_slot_cd,
                displayLabel,
                context.getString(R.string.quick_actions_widget_slot_landmark_type),
            )
            val teleportIntent = QuickActionsWidgetDeepLink.createLandmarkTeleportIntent(context, slot.landmark)
            val clickableMod = if (teleportIntent != null) {
                GlanceModifier.clickable(actionStartActivity(teleportIntent))
            } else {
                GlanceModifier
            }
            Triple(subtitleText, cd, clickableMod)
        }
    }

    Box(
        modifier = modifier
            .then(clickModifier)
            .background(ColorProvider(palette.chipBorder))
            .cornerRadius(10.dp)
            .semantics { contentDescription = accessibleLabel }
            .padding(borderWidth),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(ColorProvider(palette.chipBackground))
                .cornerRadius(innerCornerRadius),
            contentAlignment = Alignment.CenterStart,
        ) {
            Spacer(modifier = GlanceModifier.height(PresenceGlanceWidget.MIN_TOUCH_TARGET_HEIGHT))
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = density.textButtonHorizontalPadding,
                        vertical = density.rowVerticalPadding,
                    ),
            ) {
                Text(
                    text = displayLabel,
                    style = TextStyle(
                        color = ColorProvider(palette.textOnChip),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = subtitle,
                    style = TextStyle(
                        color = ColorProvider(palette.secondaryTextOnSurface),
                        fontSize = 10.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}
