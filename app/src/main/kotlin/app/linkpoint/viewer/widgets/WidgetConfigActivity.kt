package app.linkpoint.viewer.widgets

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.data.loadSavedAccounts
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.theme.ColorVisionMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.LocalizedQuickRoutines
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import kotlinx.coroutines.launch

/** Distinguishes which Glance widget receiver invoked [WidgetConfigActivity]. */
enum class ConfigurableWidgetKind {
    QUICK_ACTIONS,
    ECONOMY,
    ;

    companion object {
        fun fromProviderClassName(className: String?): ConfigurableWidgetKind? {
            val clean = className?.trim().orEmpty()
            return when {
                clean.endsWith("EconomyGlanceWidgetReceiver") -> ECONOMY
                clean.endsWith("QuickActionsGlanceWidgetReceiver") -> QUICK_ACTIONS
                else -> null
            }
        }
    }
}

/**
 * Shared Compose configuration and reconfiguration activity for [QuickActionsGlanceWidget] and
 * [EconomyGlanceWidget].
 *
 * Updates strictly the single [appWidgetId] / `GlanceId` being placed or long-press reconfigured,
 * persisting per-instance settings with [PreferencesGlanceStateDefinition].
 */
class WidgetConfigActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleController.wrapContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val providerClassName = runCatching {
            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider?.className
        }.getOrNull()
        val widgetKind = ConfigurableWidgetKind.fromProviderClassName(providerClassName)
            ?: ConfigurableWidgetKind.QUICK_ACTIONS

        val prefs = Prefs(applicationContext)
        val palette = Palettes.byKey(prefs.paletteKey)
        val layoutPack = LayoutPacks.byKey(prefs.layoutKey)
        val colorVision = ColorVisionMode.fromStorageKey(prefs.colorVisionModeKey)

        setContent {
            LinkpointTheme(
                palette = palette,
                layout = layoutPack,
                colorVisionMode = colorVision,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    WidgetConfigScreen(
                        appWidgetId = appWidgetId,
                        widgetKind = widgetKind,
                        onCancel = {
                            setResult(RESULT_CANCELED)
                            finish()
                        },
                        onSaved = {
                            val resultValue = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                            setResult(RESULT_OK, resultValue)
                            finish()
                        },
                    )
                }
            }
        }
    }
}

private data class SavedAccountOption(
    val canonicalAccountId: String,
    val profile: SavedAccountProfile,
)

@Composable
private fun WidgetConfigScreen(
    appWidgetId: Int,
    widgetKind: ConfigurableWidgetKind,
    onCancel: () -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext ?: context
    val scope = rememberCoroutineScope()
    val prefs = remember(appContext) { Prefs(appContext) }
    val accountOptions = remember(appContext) {
        prefs.loadSavedAccounts().map { profile ->
            SavedAccountOption(
                canonicalAccountId = prefs.canonicalAccountScope(profile.gridKey, profile.residentName),
                profile = profile,
            )
        }
    }
    val availableRoutines = remember(appContext) { loadAvailableWidgetRoutines(appContext) }

    var selectedAccountId by remember {
        mutableStateOf(accountOptions.firstOrNull()?.canonicalAccountId.orEmpty())
    }
    var selectedRoutineIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedLandmarks by remember { mutableStateOf<List<CachedFavoriteLandmark>>(emptyList()) }
    var privacyRedacted by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    LaunchedEffect(appWidgetId, widgetKind) {
        val manager = GlanceAppWidgetManager(appContext)
        val glanceId = runCatching { manager.getGlanceIdBy(appWidgetId) }.getOrNull()
        if (glanceId != null) {
            val existing = runCatching {
                getAppWidgetState(appContext, PreferencesGlanceStateDefinition, glanceId)
            }.getOrNull()
            if (existing != null) {
                when (widgetKind) {
                    ConfigurableWidgetKind.QUICK_ACTIONS -> {
                        val cfg = WidgetInstancePrefs.readQuickActionsConfig(existing)
                        if (cfg.accountId.isNotEmpty()) {
                            selectedAccountId = cfg.accountId
                        }
                        selectedRoutineIds = cfg.pinnedRoutineIds
                        selectedLandmarks = cfg.pinnedLandmarks
                    }

                    ConfigurableWidgetKind.ECONOMY -> {
                        val cfg = WidgetInstancePrefs.readEconomyConfig(existing)
                        if (cfg.accountId.isNotEmpty()) {
                            selectedAccountId = cfg.accountId
                        }
                        privacyRedacted = cfg.privacyRedacted
                    }
                }
            }
        }
        loaded = true
    }

    val selectedOption = accountOptions.firstOrNull { it.canonicalAccountId == selectedAccountId }
        ?: accountOptions.firstOrNull()
    val cachedLandmarks = remember(selectedOption) {
        if (selectedOption != null) {
            prefs.loadCachedFavoriteLandmarks(
                gridKey = selectedOption.profile.gridKey,
                residentName = selectedOption.profile.residentName,
            )
        } else {
            emptyList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .padding(16.dp),
    ) {
        Text(
            text = stringResource(
                if (widgetKind == ConfigurableWidgetKind.ECONOMY) {
                    R.string.widget_config_economy_title
                } else {
                    R.string.widget_config_quick_actions_title
                },
            ),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = stringResource(
                if (widgetKind == ConfigurableWidgetKind.ECONOMY) {
                    R.string.widget_config_economy_subtitle
                } else {
                    R.string.widget_config_quick_actions_subtitle
                },
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.height(12.dp))

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.widget_config_account_section),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (accountOptions.isEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.widget_config_no_saved_accounts),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                items(accountOptions, key = { it.canonicalAccountId }) { option ->
                    val isSelected = option.canonicalAccountId == (selectedOption?.canonicalAccountId ?: "")
                    ThemedSwitchRow(
                        title = option.profile.residentName,
                        summary = option.profile.gridLabel,
                        checked = isSelected,
                        onCheckedChange = { checked ->
                            if (checked) {
                                selectedAccountId = option.canonicalAccountId
                            }
                        },
                    )
                }
            }

            if (widgetKind == ConfigurableWidgetKind.ECONOMY) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.widget_config_privacy_section),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                item {
                    ThemedSwitchRow(
                        title = stringResource(R.string.widget_config_privacy_redaction_title),
                        summary = stringResource(R.string.widget_config_privacy_redaction_summary),
                        checked = privacyRedacted,
                        onCheckedChange = { privacyRedacted = it },
                    )
                }
            } else {
                val totalSelected = selectedRoutineIds.size + selectedLandmarks.size
                val slotsFull = totalSelected >= WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS

                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            R.string.widget_config_slots_count,
                            totalSelected,
                            WidgetInstancePrefs.MAX_QUICK_ACTION_SLOTS,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                item {
                    Text(
                        text = stringResource(R.string.widget_config_routines_section),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(availableRoutines, key = { "routine_${it.id}" }) { routine: QuickRoutine ->
                    val checked = selectedRoutineIds.any { it.equals(routine.id, ignoreCase = true) }
                    val displayName = LocalizedQuickRoutines.localizedName(context, routine)
                    ThemedSwitchRow(
                        title = displayName,
                        summary = routine.summary.takeIf { it.isNotBlank() },
                        checked = checked,
                        enabled = checked || !slotsFull,
                        onCheckedChange = { next ->
                            selectedRoutineIds = if (next) {
                                (selectedRoutineIds + routine.id).distinctBy { it.lowercase() }
                            } else {
                                selectedRoutineIds.filterNot { it.equals(routine.id, ignoreCase = true) }
                            }
                        },
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.widget_config_landmarks_section),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (cachedLandmarks.isEmpty()) {
                    item {
                        Text(
                            text = stringResource(R.string.widget_config_no_landmarks),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(
                        cachedLandmarks,
                        key = { "lm_${QuickActionsWidgetConfig.landmarkDedupKey(it)}" },
                    ) { landmark ->
                        val dedupKey = QuickActionsWidgetConfig.landmarkDedupKey(landmark)
                        val checked = selectedLandmarks.any {
                            QuickActionsWidgetConfig.landmarkDedupKey(it) == dedupKey
                        }
                        ThemedSwitchRow(
                            title = landmark.name,
                            summary = landmark.coordinatesLabel(),
                            checked = checked,
                            enabled = checked || !slotsFull,
                            onCheckedChange = { next ->
                                selectedLandmarks = if (next) {
                                    (selectedLandmarks + landmark).distinctBy(QuickActionsWidgetConfig::landmarkDedupKey)
                                } else {
                                    selectedLandmarks.filterNot {
                                        QuickActionsWidgetConfig.landmarkDedupKey(it) == dedupKey
                                    }
                                }
                            },
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = onCancel,
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(text = stringResource(android.R.string.cancel))
            }
            Spacer(modifier = Modifier.width(8.dp))
            ThemedButton(
                enabled = loaded,
                onClick = {
                    scope.launch {
                        val manager = GlanceAppWidgetManager(appContext)
                        val glanceId = runCatching { manager.getGlanceIdBy(appWidgetId) }.getOrNull()
                        if (glanceId != null) {
                            when (widgetKind) {
                                ConfigurableWidgetKind.QUICK_ACTIONS -> {
                                    val config = QuickActionsWidgetConfig(
                                        accountId = selectedOption?.canonicalAccountId.orEmpty(),
                                        pinnedRoutineIds = selectedRoutineIds,
                                        pinnedLandmarks = selectedLandmarks,
                                        configured = true,
                                    ).normalized()
                                    val _ = updateAppWidgetState(appContext, PreferencesGlanceStateDefinition, glanceId) { state ->
                                        state.toMutablePreferences().apply {
                                            WidgetInstancePrefs.writeQuickActionsConfig(this, config)
                                        }
                                    }
                                    QuickActionsGlanceWidget().update(appContext, glanceId)
                                }

                                ConfigurableWidgetKind.ECONOMY -> {
                                    val config = EconomyWidgetConfig(
                                        accountId = selectedOption?.canonicalAccountId.orEmpty(),
                                        accountLabel = selectedOption?.profile?.residentName.orEmpty(),
                                        privacyRedacted = privacyRedacted,
                                        configured = true,
                                    ).normalized()
                                    val _ = updateAppWidgetState(appContext, PreferencesGlanceStateDefinition, glanceId) { state ->
                                        state.toMutablePreferences().apply {
                                            WidgetInstancePrefs.writeEconomyConfig(this, config)
                                        }
                                    }
                                    EconomyGlanceWidget().update(appContext, glanceId)
                                }
                            }
                        }
                        onSaved()
                    }
                },
            ) {
                Text(text = stringResource(R.string.widget_config_save))
            }
        }
    }
}
