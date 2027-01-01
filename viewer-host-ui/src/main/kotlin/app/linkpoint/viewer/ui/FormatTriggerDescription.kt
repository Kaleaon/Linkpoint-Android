package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.AutomationBatteryThreshold
import app.linkpoint.core.mcp.AutomationConditionMatchMode
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.mcp.AutomationMaturityMatcher
import app.linkpoint.core.mcp.AutomationRule
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
@Composable
fun formatTriggerDescription(
    rule: AutomationRule,
    availableContactSets: List<ContactSet> = emptyList(),
): String {
    val primary = when (rule.triggerType) {
        AutomationTriggerType.REGION_ENTER -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_region, rule.matchValue)
            } else {
                stringResource(UiComponentsR.string.automation_trigger_desc_any_region)
            }
        }

        AutomationTriggerType.PARCEL_ENTER -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_parcel, rule.matchValue)
            } else {
                stringResource(UiComponentsR.string.automation_trigger_desc_any_parcel)
            }
        }

        AutomationTriggerType.REGION_MATURITY_ENTER -> {
            val tiers = AutomationMaturityMatcher.parseTiers(rule.matchValue)
            if (tiers.isEmpty()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_maturity_any)
            } else {
                val label = AutomationMaturityMatcher.SELECTABLE_TIERS
                    .filter { it in tiers }
                    .map { maturityTierLabel(it) }
                    .joinToString(", ")
                stringResource(UiComponentsR.string.automation_trigger_desc_maturity, label)
            }
        }

        AutomationTriggerType.CROWD_COUNT_HIGH -> {
            val threshold = AutomationCrowdThreshold.parseThreshold(
                rule.matchValue,
                AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
            )
            pluralStringResource(
                UiComponentsR.plurals.automation_trigger_desc_crowd_high,
                threshold,
                threshold,
            )
        }

        AutomationTriggerType.CROWD_COUNT_LOW -> {
            val threshold = AutomationCrowdThreshold.parseThreshold(
                rule.matchValue,
                AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
            )
            pluralStringResource(
                UiComponentsR.plurals.automation_trigger_desc_crowd_low,
                threshold,
                threshold,
            )
        }

        AutomationTriggerType.FRIEND_NEARBY -> {
            if (rule.matchValue.isBlank()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_friend_nearby_any)
            } else {
                stringResource(
                    UiComponentsR.string.automation_trigger_desc_friend_nearby_target,
                    formatFriendTargetSummary(rule.matchValue, availableContactSets),
                )
            }
        }

        AutomationTriggerType.FRIEND_ONLINE -> {
            if (rule.matchValue.isBlank()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_friend_online_any)
            } else {
                stringResource(
                    UiComponentsR.string.automation_trigger_desc_friend_online_target,
                    formatFriendTargetSummary(rule.matchValue, availableContactSets),
                )
            }
        }

        AutomationTriggerType.SCHEDULE_WINDOW_START -> stringResource(
            UiComponentsR.string.automation_trigger_desc_schedule,
            formatScheduleSummary(rule.matchValue),
        )

        AutomationTriggerType.BATTERY_BELOW -> stringResource(
            UiComponentsR.string.automation_trigger_desc_battery_below,
            AutomationBatteryThreshold.parseThreshold(
                rule.matchValue,
                AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
            ),
        )

        AutomationTriggerType.BATTERY_AT_LEAST -> stringResource(
            UiComponentsR.string.automation_trigger_desc_battery_at_least,
            AutomationBatteryThreshold.parseThreshold(
                rule.matchValue,
                AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
            ),
        )

        AutomationTriggerType.CHARGER_CONNECTED -> stringResource(UiComponentsR.string.automation_trigger_desc_charger_connected)

        AutomationTriggerType.CHARGER_DISCONNECTED -> stringResource(UiComponentsR.string.automation_trigger_desc_charger_disconnected)

        AutomationTriggerType.BATTERY_SAVER -> stringResource(UiComponentsR.string.automation_trigger_desc_battery)

        AutomationTriggerType.THERMAL_THROTTLE -> stringResource(UiComponentsR.string.automation_trigger_desc_thermal)

        AutomationTriggerType.BATTERY_OR_THERMAL -> stringResource(UiComponentsR.string.automation_trigger_desc_battery_or_thermal)

        AutomationTriggerType.APP_BACKGROUND -> stringResource(
            UiComponentsR.string.automation_trigger_desc_background,
            (rule.debounceMs / 1_000L).toInt(),
        )

        AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_bt_connected_device, rule.matchValue)
            } else {
                stringResource(UiComponentsR.string.automation_trigger_desc_bt_connected)
            }
        }

        AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED -> {
            if (rule.matchValue.isNotBlank()) {
                stringResource(UiComponentsR.string.automation_trigger_desc_bt_disconnected_device, rule.matchValue)
            } else {
                stringResource(UiComponentsR.string.automation_trigger_desc_bt_disconnected)
            }
        }

        AutomationTriggerType.NETWORK_WIFI -> stringResource(UiComponentsR.string.automation_trigger_desc_network_wifi)

        AutomationTriggerType.NETWORK_CELLULAR -> stringResource(UiComponentsR.string.automation_trigger_desc_network_cellular)

        AutomationTriggerType.CAR_MODE_CONNECTED -> stringResource(UiComponentsR.string.automation_trigger_desc_car_connected)

        AutomationTriggerType.CAR_MODE_DISCONNECTED -> stringResource(UiComponentsR.string.automation_trigger_desc_car_disconnected)
    }

    if (rule.conditions.isEmpty()) return primary
    val guardsSummary = rule.conditions
        .map { formatGuardConditionDescription(it, availableContactSets) }
        .joinToString("; ")
    return stringResource(
        if (rule.conditionMatchMode == AutomationConditionMatchMode.ALL) {
            UiComponentsR.string.automation_trigger_desc_with_guards_all
        } else {
            UiComponentsR.string.automation_trigger_desc_with_guards_any
        },
        primary,
        guardsSummary,
    )
}
