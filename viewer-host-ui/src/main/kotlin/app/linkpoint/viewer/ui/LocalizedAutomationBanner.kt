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
                ?: context.getString(UiComponentsR.string.automation_banner_fallback_parcel)
            context.getString(UiComponentsR.string.venue_profile_banner_applied, parcelLabel)
        }

        is AutomationBannerEvent.VenueProfileReverted -> {
            val parcelLabel = event.parcelName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(UiComponentsR.string.automation_banner_fallback_parcel)
            context.getString(UiComponentsR.string.venue_profile_banner_reverted, parcelLabel)
        }
    }

    fun formatActionLabel(
        context: Context,
        state: AutomationBannerState,
    ): String? {
        if (state.isRunning) {
            return context.getString(UiComponentsR.string.quick_routines_stop_button)
        }
        if (!state.canUndo) {
            return null
        }
        return when (state.action) {
            AutomationBannerAction.KEEP -> context.getString(UiComponentsR.string.venue_profile_banner_keep)
            AutomationBannerAction.UNDO, null -> context.getString(UiComponentsR.string.automation_undo_button)
        }
    }

    fun localizedRegionMaturity(
        context: Context,
        maturity: RegionRatingKind,
    ): String = when (maturity) {
        RegionRatingKind.GENERAL -> context.getString(UiComponentsR.string.automation_maturity_general)
        RegionRatingKind.MODERATE -> context.getString(UiComponentsR.string.automation_maturity_moderate)
        RegionRatingKind.ADULT -> context.getString(UiComponentsR.string.automation_maturity_adult)
        RegionRatingKind.OFFLINE -> context.getString(UiComponentsR.string.automation_maturity_offline)
        RegionRatingKind.WATER -> context.getString(UiComponentsR.string.automation_maturity_water)
        RegionRatingKind.UNKNOWN -> context.getString(UiComponentsR.string.automation_maturity_unknown)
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
                ?: context.getString(UiComponentsR.string.automation_banner_fallback_region)
            context.getString(UiComponentsR.string.automation_banner_trigger_region_enter, ruleDisplayName, regionLabel)
        }

        is AutomationTriggerPayload.ParcelEntered -> {
            val parcelLabel = trigger.parcelName
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: context.getString(UiComponentsR.string.automation_banner_fallback_parcel)
            context.getString(UiComponentsR.string.automation_banner_trigger_parcel_enter, ruleDisplayName, parcelLabel)
        }

        is AutomationTriggerPayload.RegionMaturityEntered -> {
            val maturityLabel = localizedRegionMaturity(context, trigger.maturity)
            context.getString(
                UiComponentsR.string.automation_banner_trigger_region_maturity_enter,
                ruleDisplayName,
                maturityLabel,
            )
        }

        is AutomationTriggerPayload.CrowdCountHigh -> context.resources.getQuantityString(
            UiComponentsR.plurals.automation_banner_trigger_crowd_count_high,
            trigger.avatarCount,
            ruleDisplayName,
            trigger.avatarCount,
        )

        is AutomationTriggerPayload.CrowdCountLow -> context.resources.getQuantityString(
            UiComponentsR.plurals.automation_banner_trigger_crowd_count_low,
            trigger.avatarCount,
            ruleDisplayName,
            trigger.avatarCount,
        )

        is AutomationTriggerPayload.FriendNearby -> context.getString(
            UiComponentsR.string.automation_banner_trigger_friend_nearby,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.FriendOnline -> context.getString(
            UiComponentsR.string.automation_banner_trigger_friend_online,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.ScheduleWindowStarted -> context.getString(
            UiComponentsR.string.automation_banner_trigger_schedule_window_start,
            ruleDisplayName,
            formatScheduleWindow(context, trigger.scheduleWindow),
        )

        is AutomationTriggerPayload.BatterySaverActivated -> context.getString(
            UiComponentsR.string.automation_banner_trigger_battery_saver,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.ThermalThrottleActivated -> context.getString(
            UiComponentsR.string.automation_banner_trigger_thermal_throttle,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.BatteryOrThermalActivated -> when (trigger.cause) {
            AutomationPowerCause.BATTERY_SAVER -> context.getString(
                UiComponentsR.string.automation_banner_trigger_power_battery_saver,
                ruleDisplayName,
            )

            AutomationPowerCause.THERMAL_THROTTLE -> context.getString(
                UiComponentsR.string.automation_banner_trigger_power_thermal_throttle,
                ruleDisplayName,
            )
        }

        is AutomationTriggerPayload.AppBackgrounded -> context.getString(
            UiComponentsR.string.automation_banner_trigger_app_background,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.BluetoothAudioConnected -> {
            val cleanLabel = trigger.deviceLabel?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanLabel != null) {
                context.getString(
                    UiComponentsR.string.automation_banner_trigger_bt_connected_device,
                    ruleDisplayName,
                    cleanLabel,
                )
            } else {
                context.getString(
                    UiComponentsR.string.automation_banner_trigger_bt_connected,
                    ruleDisplayName,
                )
            }
        }

        is AutomationTriggerPayload.BluetoothAudioDisconnected -> context.getString(
            UiComponentsR.string.automation_banner_trigger_bt_disconnected,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.NetworkWifiConnected -> context.getString(
            UiComponentsR.string.automation_banner_trigger_network_wifi,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.NetworkCellularConnected -> context.getString(
            UiComponentsR.string.automation_banner_trigger_network_cellular,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.CarModeConnected -> context.getString(
            UiComponentsR.string.automation_banner_trigger_car_connected,
            ruleDisplayName,
        )

        is AutomationTriggerPayload.CarModeDisconnected -> context.getString(
            UiComponentsR.string.automation_banner_trigger_car_disconnected,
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
