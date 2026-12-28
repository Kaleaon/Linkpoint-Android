package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.AutomationCondition
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.mcp.AutomationMaturityMatcher
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.R

@Composable
internal fun formatGuardConditionDescription(
    condition: AutomationCondition,
    availableContactSets: List<ContactSet>,
): String = when (condition.type) {
    AutomationConditionType.LOCAL_SCHEDULE -> stringResource(
        R.string.automation_guard_desc_schedule,
        formatScheduleSummary(condition.matchValue),
    )

    AutomationConditionType.REGION_MATURITY -> {
        val tiers = AutomationMaturityMatcher.parseTiers(condition.matchValue)
        val label = if (tiers.isEmpty()) {
            stringResource(R.string.automation_maturity_any)
        } else {
            AutomationMaturityMatcher.SELECTABLE_TIERS
                .filter { it in tiers }
                .map { maturityTierLabel(it) }
                .joinToString(", ")
        }
        stringResource(R.string.automation_guard_desc_maturity, label)
    }

    AutomationConditionType.CROWD_AT_LEAST -> stringResource(
        R.string.automation_guard_desc_crowd_at_least,
        AutomationCrowdThreshold.parseThreshold(
            condition.matchValue,
            AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
        ),
    )

    AutomationConditionType.CROWD_AT_MOST -> stringResource(
        R.string.automation_guard_desc_crowd_at_most,
        AutomationCrowdThreshold.parseThreshold(
            condition.matchValue,
            AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
        ),
    )

    AutomationConditionType.FRIEND_NEARBY -> stringResource(
        R.string.automation_guard_desc_friend_nearby,
        formatFriendTargetSummary(condition.matchValue, availableContactSets),
    )

    AutomationConditionType.FRIEND_ONLINE -> stringResource(
        R.string.automation_guard_desc_friend_online,
        formatFriendTargetSummary(condition.matchValue, availableContactSets),
    )

    AutomationConditionType.REGION_NAME -> stringResource(
        R.string.automation_guard_desc_region,
        condition.matchValue.ifBlank { "—" },
    )

    AutomationConditionType.PARCEL_NAME -> stringResource(
        R.string.automation_guard_desc_parcel,
        condition.matchValue.ifBlank { "—" },
    )

    AutomationConditionType.BATTERY_SAVER_ACTIVE -> stringResource(R.string.automation_guard_desc_battery_saver)

    AutomationConditionType.THERMAL_THROTTLE_ACTIVE -> stringResource(R.string.automation_guard_desc_thermal)

    AutomationConditionType.NETWORK_WIFI -> stringResource(R.string.automation_guard_desc_wifi)

    AutomationConditionType.NETWORK_CELLULAR -> stringResource(R.string.automation_guard_desc_cellular)

    AutomationConditionType.BLUETOOTH_AUDIO_CONNECTED -> stringResource(R.string.automation_guard_desc_bt)
}
