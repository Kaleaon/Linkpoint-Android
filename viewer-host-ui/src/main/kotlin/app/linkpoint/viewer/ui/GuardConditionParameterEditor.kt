package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.AutomationConditionType
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun GuardConditionParameterEditor(
    conditionType: AutomationConditionType,
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    availableContactSets: List<ContactSet>,
    editorKey: Any = Unit,
) {
    when (conditionType) {
        AutomationConditionType.LOCAL_SCHEDULE -> {
            ScheduleWindowEditor(
                matchValue = matchValue,
                onMatchValueChange = onMatchValueChange,
                tagPrefix = "guard_schedule",
                editorKey = editorKey,
            )
        }

        AutomationConditionType.REGION_MATURITY -> {
            MaturityTierPicker(
                matchValue = matchValue,
                onMatchValueChange = onMatchValueChange,
                tagPrefix = "guard_maturity",
            )
        }

        AutomationConditionType.FRIEND_NEARBY,
        AutomationConditionType.FRIEND_ONLINE,
        -> {
            FriendOrContactSetEditor(
                matchValue = matchValue,
                onMatchValueChange = onMatchValueChange,
                availableContactSets = availableContactSets,
                tagPrefix = "guard",
                editorKey = editorKey,
            )
        }

        AutomationConditionType.CROWD_AT_LEAST -> {
            CrowdThresholdEditor(
                label = stringResource(UiComponentsR.string.automation_crowd_at_least_label),
                value = AutomationCrowdThreshold.parseThreshold(
                    matchValue,
                    AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                ),
                presets = CROWD_HIGH_PRESETS,
                onValueChange = { onMatchValueChange(it.toString()) },
                tagPrefix = "guard_crowd",
            )
        }

        AutomationConditionType.CROWD_AT_MOST -> {
            CrowdThresholdEditor(
                label = stringResource(UiComponentsR.string.automation_crowd_at_most_label),
                value = AutomationCrowdThreshold.parseThreshold(
                    matchValue,
                    AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                ),
                presets = CROWD_LOW_PRESETS,
                onValueChange = { onMatchValueChange(it.toString()) },
                tagPrefix = "guard_crowd",
            )
        }

        else -> Unit
    }
}
