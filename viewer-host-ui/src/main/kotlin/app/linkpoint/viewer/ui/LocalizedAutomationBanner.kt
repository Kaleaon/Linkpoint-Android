package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.mcp.AutomationPowerCause
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.core.mcp.AutomationTriggerPayload
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.viewer.AutomationBannerAction
import app.linkpoint.viewer.AutomationBannerEvent
import app.linkpoint.viewer.AutomationBannerState
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Shared localized formatter for [AutomationBannerState] messages, action labels, and TalkBack
 * announcements.
 *
 * Uses exhaustive `when` expressions over [AutomationBannerEvent], [AutomationTriggerPayload],
 * [AutomationPowerCause], [AutomationBannerAction], and [RegionRatingKind] so future variants
 * fail compilation until localized.
 */
object LocalizedAutomationBanner {
    fun formatMessage(
        context: Context,
        event: AutomationBannerEvent,
    ): String = when (event) {
        is AutomationBannerEvent.AutomaticRuleExecuted -> formatRuleTriggerMessage(
            context = context,
            ruleDisplayName = resolveRuleDisplayName(context, event),
            trigger = event.trigger,
        )

        is AutomationBannerEvent.VenueProfileApplied -> {
            val parcelLabel = event.parcelName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(ViewerResourceBridge.stringResByName("automation_banner_fallback_parcel", "parcel"))
            context.getString(ViewerResourceBridge.stringResByName("venue_profile_banner_applied", "Applied venue profile for %1\$s"), parcelLabel)
        }

        is AutomationBannerEvent.VenueProfileReverted -> {
            val parcelLabel = event.parcelName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(ViewerResourceBridge.stringResByName("automation_banner_fallback_parcel", "parcel"))
            context.getString(ViewerResourceBridge.stringResByName("venue_profile_banner_reverted", "Restored settings after leaving %1\$s"), parcelLabel)
        }
    }

    fun formatActionLabel(
        context: Context,
        state: AutomationBannerState,
    ): String? {
        if (state.isRunning) {
            return context.getString(ViewerResourceBridge.stringResByName("quick_routines_stop_button", "Stop"))
        }
        if (!state.canUndo) {
            return null
        }
        return when (state.action) {
            AutomationBannerAction.KEEP -> context.getString(ViewerResourceBridge.stringResByName("venue_profile_banner_keep", "Keep"))
            AutomationBannerAction.UNDO, null -> context.getString(ViewerResourceBridge.stringResByName("automation_undo_button", "Undo"))
        }
    }

    fun localizedRegionMaturity(
        context: Context,
        maturity: RegionRatingKind,
    ): String = when (maturity) {
        RegionRatingKind.GENERAL -> context.getString(ViewerResourceBridge.stringResByName("automation_maturity_general", "General"))
        RegionRatingKind.MODERATE -> context.getString(UiComponentsR.string.automation_maturity_moderate)
        RegionRatingKind.ADULT -> context.getString(UiComponentsR.string.automation_maturity_adult)
        RegionRatingKind.OFFLINE -> context.getString(ViewerResourceBridge.stringResByName("automation_maturity_offline", "Offline"))
        RegionRatingKind.WATER -> context.getString(ViewerResourceBridge.stringResByName("automation_maturity_water", "Water"))
        RegionRatingKind.UNKNOWN -> context.getString(ViewerResourceBridge.stringResByName("automation_maturity_unknown", "Unknown"))
    }

    fun resolveRuleDisplayName(
        context: Context,
        event: AutomationBannerEvent.AutomaticRuleExecuted,
    ): String {
        val rawRuleName = event.trigger.ruleName.trim()
        val localizedRoutineName = LocalizedQuickRoutines.localizedName(
            context = context,
            routineId = event.routineId,
            fallbackName = event.routineName,
        )
        if (rawRuleName.isEmpty()) {
            return localizedRoutineName
        }
        val builtInMatch = BuiltInRoutines.ALL.firstOrNull { it.id == event.routineId }
        if (builtInMatch != null && rawRuleName.equals(builtInMatch.name, ignoreCase = true)) {
            return localizedRoutineName
        }
        return rawRuleName
    }

    private fun formatRuleTriggerMessage(
        context: Context,
        ruleDisplayName: String,
        trigger: AutomationTriggerPayload,
    ): String = when (trigger) {
        is AutomationTriggerPayload.RegionEntered -> {
            val regionLabel = trigger.regionName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(ViewerResourceBridge.stringResByName("automation_banner_fallback_region", "region"))
            context.getString(ViewerResourceBridge.stringResByName("automation_banner_trigger_region_enter", "%1\$s ran on arrival at %2\$s"), ruleDisplayName, regionLabel)
        }

        is AutomationTriggerPayload.ParcelEntered -> {
            val parcelLabel = trigger.parcelName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(ViewerResourceBridge.stringResByName("automation_banner_fallback_parcel", "parcel"))
            context.getString(ViewerResourceBridge.stringResByName("automation_banner_trigger_parcel_enter", "%1\$s ran on entering %2\$s"), ruleDisplayName, parcelLabel)
        }

        is AutomationTriggerPayload.RegionMaturityEntered -> {
            val maturityLabel = localizedRegionMaturity(context, trigger.maturity)
            context.getString(
                ViewerResourceBridge.stringResByName("automation_banner_trigger_region_maturity_enter", "%1\$s ran on entering %2\$s region"),
                ruleDisplayName,
                maturityLabel,
            )
        }

        is AutomationTriggerPayload.CrowdCountHigh -> context.resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("automation_banner_trigger_crowd_count_high", "%1\$s ran when nearby crowd reached %2\$d avatar", "%1\$s ran when nearby crowd reached %2\$d avatars"),
            trigger.avatarCount,
            ruleDisplayName,
            trigger.avatarCount,
        )

        is AutomationTriggerPayload.CrowdCountLow -> context.resources.getQuantityString(
            ViewerResourceBridge.pluralResByName("automation_banner_trigger_crowd_count_low", "%1\$s ran when nearby crowd dropped to %2\$d avatar", "%1\$s ran when nearby crowd dropped to %2\$d avatars"),
            trigger.avatarCount,
            ruleDisplayName,
            trigger.avatarCount,
        )

        is AutomationTriggerPayload.FriendNearby -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_friend_nearby", "%1\$s ran when a matching friend arrived nearby"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.FriendOnline -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_friend_online", "%1\$s ran when a matching friend came online"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.ScheduleWindowStarted -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_schedule_window_start", "%1\$s ran at scheduled window %2\$s"),
            ruleDisplayName,
            formatScheduleWindow(context, trigger.scheduleWindow),
        )

        is AutomationTriggerPayload.BatteryBelow -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_battery_below", "%1\$s ran when battery dropped to %2\$d%%"),
            ruleDisplayName,
            trigger.batteryPercent,
        )

        is AutomationTriggerPayload.BatteryAtLeast -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_battery_at_least", "%1\$s ran when battery reached %2\$d%%"),
            ruleDisplayName,
            trigger.batteryPercent,
        )

        is AutomationTriggerPayload.ChargerConnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_charger_connected", "%1\$s ran when charger connected"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.ChargerDisconnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_charger_disconnected", "%1\$s ran when charger disconnected"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.BatterySaverActivated -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_battery_saver", "%1\$s ran when Battery Saver activated"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.ThermalThrottleActivated -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_thermal_throttle", "%1\$s ran on thermal throttling"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.BatteryOrThermalActivated -> when (trigger.cause) {
            AutomationPowerCause.BATTERY_SAVER -> context.getString(
                ViewerResourceBridge.stringResByName("automation_banner_trigger_power_battery_saver", "%1\$s ran on Battery Saver"),
                ruleDisplayName,
            )

            AutomationPowerCause.THERMAL_THROTTLE -> context.getString(
                ViewerResourceBridge.stringResByName("automation_banner_trigger_power_thermal_throttle", "%1\$s ran on thermal throttling"),
                ruleDisplayName,
            )
        }

        is AutomationTriggerPayload.AppBackgrounded -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_app_background", "%1\$s ran when app moved to background"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.BluetoothAudioConnected -> {
            val cleanLabel = trigger.deviceLabel?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanLabel != null) {
                context.getString(
                    ViewerResourceBridge.stringResByName("automation_banner_trigger_bt_connected_device", "%1\$s ran when Bluetooth audio connected (%2\$s)"),
                    ruleDisplayName,
                    cleanLabel,
                )
            } else {
                context.getString(
                    ViewerResourceBridge.stringResByName("automation_banner_trigger_bt_connected", "%1\$s ran when Bluetooth audio connected"),
                    ruleDisplayName,
                )
            }
        }

        is AutomationTriggerPayload.BluetoothAudioDisconnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_bt_disconnected", "%1\$s ran when Bluetooth audio disconnected"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.NetworkWifiConnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_network_wifi", "%1\$s ran when connected to Wi-Fi"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.NetworkCellularConnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_network_cellular", "%1\$s ran when switched to cellular data"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.CarModeConnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_car_connected", "%1\$s ran when Android Auto connected"),
            ruleDisplayName,
        )

        is AutomationTriggerPayload.CarModeDisconnected -> context.getString(
            ViewerResourceBridge.stringResByName("automation_banner_trigger_car_disconnected", "%1\$s ran when Android Auto disconnected"),
            ruleDisplayName,
        )
    }

    private fun formatScheduleWindow(
        context: Context,
        window: AutomationScheduleWindow,
    ): String {
        val range = "${AutomationScheduleWindow.formatMinute(window.startMinuteOfDay)}–" +
            AutomationScheduleWindow.formatMinute(window.endMinuteOfDay)
        if (window.daysOfWeek.isEmpty()) return range
        val daysText = window.daysOfWeek
            .filter { it in 1..7 }
            .sorted()
            .joinToString(", ") { isoDay -> localizedDayOfWeekShort(context, isoDay) }
        return if (daysText.isEmpty()) range else "$range · $daysText"
    }

    private fun localizedDayOfWeekShort(context: Context, isoDay: Int): String = when (isoDay) {
        1 -> context.getString(UiComponentsR.string.automation_day_mon)
        2 -> context.getString(UiComponentsR.string.automation_day_tue)
        3 -> context.getString(UiComponentsR.string.automation_day_wed)
        4 -> context.getString(UiComponentsR.string.automation_day_thu)
        5 -> context.getString(UiComponentsR.string.automation_day_fri)
        6 -> context.getString(UiComponentsR.string.automation_day_sat)
        else -> context.getString(UiComponentsR.string.automation_day_sun)
    }
}

@Composable
fun localizedAutomationBannerMessage(event: AutomationBannerEvent): String {
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    return remember(context, activeLocaleTags, event) {
        LocalizedAutomationBanner.formatMessage(context, event)
    }
}

@Composable
fun localizedAutomationBannerActionLabel(state: AutomationBannerState): String? {
    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    return remember(context, activeLocaleTags, state.isRunning, state.canUndo, state.action) {
        LocalizedAutomationBanner.formatActionLabel(context, state)
    }
}
