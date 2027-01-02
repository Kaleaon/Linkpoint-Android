package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import kotlin.math.roundToInt

internal fun buildConnectivityAndSystemCatalogEntries(): List<QuickPrefsCatalogEntry> = listOf(
    // ---- Grids & Navigation ----
    quickPrefsCatalogEntry(
        prefKey = "auto_reconnect",
        titleRes = R.string.world_quick_prefs_catalog_item_auto_reconnect,
        control = quickPrefsSimpleToggle(
            read = { host -> host.autoReconnect.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setAutoReconnect(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_KEEP_WIFI_ON,
        titleRes = R.string.world_quick_prefs_catalog_item_keep_wifi_on,
        control = quickPrefsSimpleToggle(
            read = { host -> host.keepWifiOn.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setKeepWifiOn(v) },
        ),
    ),
    quickPrefsCatalogEntry(
        prefKey = Prefs.KEY_MAX_BANDWIDTH_KBPS,
        titleRes = R.string.world_quick_prefs_catalog_item_max_bandwidth,
        control = QuickPrefsControlSpec.Slider(
            defaultMin = 250f,
            defaultMax = 3000f,
            defaultStep = 50f,
            unit = SliderValueUnit.INTEGER,
            readValue = { host ->
                val v by host.maxBandwidthKbps.collectAsStateWithLifecycle()
                v.toFloat()
            },
            writeValue = { host, value -> host.setMaxBandwidthKbps(value.roundToInt()) },
            valueFormatter = { value, locale ->
                "${LocaleFormatters.formatInteger(value.roundToInt(), locale)} kbps"
            },
            rangeFormatter = { min, max, locale ->
                "${LocaleFormatters.formatInteger(min.roundToInt(), locale)}–" +
                    "${LocaleFormatters.formatInteger(max.roundToInt(), locale)} kbps"
            },
        ),
    ),
    // ---- Social & AO ----
    quickPrefsCatalogEntry(
        prefKey = "chat_logs_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_chat_logs,
        control = quickPrefsSimpleToggle(
            read = { host -> host.chatLogsEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setChatLogsEnabled(v) },
        ),
    ),
    // ---- Advanced & Storage ----
    quickPrefsCatalogEntry(
        prefKey = "performance_monitor_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_performance_monitor,
        control = quickPrefsSimpleToggle(
            read = { host -> host.performanceMonitorEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setPerformanceMonitorEnabled(v) },
        ),
        developerOnly = true,
    ),
    quickPrefsCatalogEntry(
        prefKey = "developer_mode_enabled",
        titleRes = R.string.world_quick_prefs_catalog_item_developer_mode,
        control = quickPrefsSimpleToggle(
            read = { host -> host.developerModeEnabled.collectAsStateWithLifecycle().value },
            write = { host, v -> host.setDeveloperModeEnabled(v) },
        ),
        developerOnly = true,
    ),
)
