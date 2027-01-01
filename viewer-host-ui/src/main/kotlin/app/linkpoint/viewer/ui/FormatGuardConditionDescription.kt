package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.AutomationBatteryThreshold
import app.linkpoint.core.mcp.AutomationCondition
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.mcp.AutomationMaturityMatcher
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
@Composable
fun formatGuardConditionDescription(
    condition: AutomationCondition,
    availableContactSets: List<ContactSet>,
): String = when (condition.type) {
    AutomationConditionType.LOCAL_SCHEDULE -> stringResource(
        UiComponentsR.string.automation_guard_desc_schedule,
        formatScheduleSummary(condition.matchValue),
    )

    AutomationConditionType.REGION_MATURITY -> {
        val tiers = AutomationMaturityMatcher.parseTiers(condition.matchValue)
        val label = if (tiers.isEmpty()) {
            stringResource(UiComponentsR.string.automation_maturity_any)
        } else {
            AutomationMaturityMatcher.SELECTABLE_TIERS
                .filter { it in tiers }
                .map { maturityTierLabel(it) }
                .joinToString(", ")
        }
        stringResource(UiComponentsR.string.automation_guard_desc_maturity, label)
    }

    AutomationConditionType.CROWD_AT_LEAST -> stringResource(
        UiComponentsR.string.automation_guard_desc_crowd_at_least,
        AutomationCrowdThreshold.parseThreshold(
            condition.matchValue,
            AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
        ),
    )

    AutomationConditionType.CROWD_AT_MOST -> stringResource(
        UiComponentsR.string.automation_guard_desc_crowd_at_most,
        AutomationCrowdThreshold.parseThreshold(
            condition.matchValue,
            AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
        ),
    )

    AutomationConditionType.FRIEND_NEARBY -> stringResource(
        UiComponentsR.string.automation_guard_desc_friend_nearby,
        formatFriendTargetSummary(condition.matchValue, availableContactSets),
    )

    AutomationConditionType.FRIEND_ONLINE -> stringResource(
        ViewerResourceBridge.stringResByName("automation_guard_desc_friend_online", "Online · %1\$s"),
        formatFriendTargetSummary(condition.matchValue, availableContactSets),
    )

    AutomationConditionType.REGION_NAME -> stringResource(
        ViewerResourceBridge.stringResByName("automation_guard_desc_region", "Region · %1\$s"),
        condition.matchValue.ifBlank { "—" },
    )

    AutomationConditionType.PARCEL_NAME -> stringResource(
        UiComponentsR.string.automation_guard_desc_parcel,
        condition.matchValue.ifBlank { "—" },
    )

    AutomationConditionType.BATTERY_BELOW -> stringResource(
        UiComponentsR.string.automation_guard_desc_battery_below,
        AutomationBatteryThreshold.parseThreshold(
            condition.matchValue,
            AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
        ),
    )

    AutomationConditionType.BATTERY_AT_LEAST -> stringResource(
        UiComponentsR.string.automation_guard_desc_battery_at_least,
        AutomationBatteryThreshold.parseThreshold(
            condition.matchValue,
            AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
        ),
    )

    AutomationConditionType.CHARGING -> stringResource(UiComponentsR.string.automation_guard_desc_charging)

    AutomationConditionType.ON_BATTERY -> stringResource(UiComponentsR.string.automation_guard_desc_on_battery)

    AutomationConditionType.BATTERY_SAVER_ACTIVE -> stringResource(UiComponentsR.string.automation_guard_desc_battery_saver)

    AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> stringResource(UiComponentsR.string.automation_guard_desc_thermal)

    AutomationConditionType.NETWORK_WIFI -> stringResource(UiComponentsR.string.automation_guard_desc_wifi)

    AutomationConditionType.NETWORK_CELLULAR -> stringResource(UiComponentsR.string.automation_guard_desc_cellular)

    AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(UiComponentsR.string.automation_guard_desc_bt)
}
