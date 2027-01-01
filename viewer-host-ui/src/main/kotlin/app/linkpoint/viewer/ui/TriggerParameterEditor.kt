package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.AutomationBatteryThreshold
import app.linkpoint.core.mcp.AutomationCrowdThreshold
import app.linkpoint.core.mcp.AutomationTriggerType
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun TriggerParameterEditor(
    triggerType: AutomationTriggerType,
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    availableContactSets: List<ContactSet>,
    editorKey: Any = Unit,
) {
    when (triggerType) {
        AutomationTriggerType.REGION_ENTER,
        AutomationTriggerType.PARCEL_ENTER,
        AutomationTriggerType.BLUETOOTH_AUDIO_CONNECTED,
        AutomationTriggerType.BLUETOOTH_AUDIO_DISCONNECTED,
        -> {
            ThemedTextField(
                value = matchValue,
                onValueChange = { onMatchValueChange(it.take(96)) },
                label = {
                    Text(
                        stringResource(
                            when (triggerType) {
                                AutomationTriggerType.REGION_ENTER -> UiComponentsR.string.automation_match_region_label
                                AutomationTriggerType.PARCEL_ENTER -> UiComponentsR.string.automation_match_parcel_label
                                else -> UiComponentsR.string.automation_match_bt_device_label
                            },
                        ),
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rule_editor_match_input"),
            )
        }

        AutomationTriggerType.CROWD_COUNT_HIGH -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                CrowdThresholdEditor(
                    label = stringResource(UiComponentsR.string.automation_crowd_at_least_label),
                    value = AutomationCrowdThreshold.parseThreshold(
                        matchValue,
                        AutomationCrowdThreshold.DEFAULT_HIGH_THRESHOLD,
                    ),
                    presets = CROWD_HIGH_PRESETS,
                    onValueChange = { onMatchValueChange(it.toString()) },
                    tagPrefix = "rule_crowd",
                )
            }
        }

        AutomationTriggerType.CROWD_COUNT_LOW -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                CrowdThresholdEditor(
                    label = stringResource(UiComponentsR.string.automation_crowd_at_most_label),
                    value = AutomationCrowdThreshold.parseThreshold(
                        matchValue,
                        AutomationCrowdThreshold.DEFAULT_LOW_THRESHOLD,
                    ),
                    presets = CROWD_LOW_PRESETS,
                    onValueChange = { onMatchValueChange(it.toString()) },
                    tagPrefix = "rule_crowd",
                )
            }
        }

        AutomationTriggerType.FRIEND_NEARBY,
        AutomationTriggerType.FRIEND_ONLINE,
        -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                FriendOrContactSetEditor(
                    matchValue = matchValue,
                    onMatchValueChange = onMatchValueChange,
                    availableContactSets = availableContactSets,
                    tagPrefix = "rule",
                    editorKey = editorKey,
                )
            }
        }

        AutomationTriggerType.REGION_MATURITY_ENTER -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                MaturityTierPicker(
                    matchValue = matchValue,
                    onMatchValueChange = onMatchValueChange,
                    tagPrefix = "rule_maturity",
                )
            }
        }

        AutomationTriggerType.SCHEDULE_WINDOW_START -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                ScheduleWindowEditor(
                    matchValue = matchValue,
                    onMatchValueChange = onMatchValueChange,
                    tagPrefix = "rule_schedule",
                    editorKey = editorKey,
                )
            }
        }

        AutomationTriggerType.BATTERY_BELOW -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                BatteryThresholdEditor(
                    label = stringResource(UiComponentsR.string.automation_battery_threshold_label),
                    value = AutomationBatteryThreshold.parseThreshold(
                        matchValue,
                        AutomationBatteryThreshold.DEFAULT_BELOW_PERCENT,
                    ),
                    onValueChange = { onMatchValueChange(it.toString()) },
                    tagPrefix = "rule_battery",
                )
            }
        }

        AutomationTriggerType.BATTERY_AT_LEAST -> {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                BatteryThresholdEditor(
                    label = stringResource(UiComponentsR.string.automation_battery_threshold_label),
                    value = AutomationBatteryThreshold.parseThreshold(
                        matchValue,
                        AutomationBatteryThreshold.DEFAULT_AT_LEAST_PERCENT,
                    ),
                    onValueChange = { onMatchValueChange(it.toString()) },
                    tagPrefix = "rule_battery",
                )
            }
        }

        else -> Unit
    }
}
