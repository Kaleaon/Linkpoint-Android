package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationScheduleWindow
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun ScheduleWindowEditor(
    matchValue: String,
    onMatchValueChange: (String) -> Unit,
    tagPrefix: String,
    editorKey: Any = Unit,
) {
    val cs = MaterialTheme.colorScheme
    val initialParsed = remember(editorKey) { AutomationScheduleWindow.parse(matchValue) }
    var startText by remember(editorKey) {
        mutableStateOf(
            initialParsed?.let { AutomationScheduleWindow.formatMinute(it.startMinuteOfDay) }
                ?: matchValue.substringBefore('-').ifBlank { "20:00" },
        )
    }
    var endText by remember(editorKey) {
        mutableStateOf(
            initialParsed?.let { AutomationScheduleWindow.formatMinute(it.endMinuteOfDay) }
                ?: matchValue.substringAfter('-', "02:00").substringBefore('@').ifBlank { "02:00" },
        )
    }
    var selectedDays by remember(editorKey) {
        mutableStateOf(initialParsed?.daysOfWeek ?: emptySet())
    }

    fun emitEncoded(start: String, end: String, days: Set<Int>) {
        val base = "${start.trim()}-${end.trim()}"
        val encoded = if (days.isEmpty()) {
            base
        } else {
            "$base@${days.sorted().joinToString(",")}"
        }
        onMatchValueChange(encoded)
    }

    val startInvalid = AutomationScheduleWindow.parseTimeToMinute(startText) == null
    val endInvalid = AutomationScheduleWindow.parseTimeToMinute(endText) == null

    val densityTokens = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        AdaptiveActionButtonGroup(
            horizontalSpacing = densityTokens.listSpacing,
            verticalSpacing = densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedTextField(
                value = startText,
                onValueChange = { raw ->
                    val cleaned = raw.filter { it.isDigit() || it == ':' }.take(5)
                    startText = cleaned
                    emitEncoded(cleaned, endText, selectedDays)
                },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("automation_schedule_start_label", "Start (HH:MM)"))) },
                isError = startInvalid,
                errorMessage = if (startInvalid) stringResource(UiComponentsR.string.automation_schedule_invalid_hint) else null,
                singleLine = true,
                modifier = itemModifier.testTag("${tagPrefix}_start_input"),
            )
            ThemedTextField(
                value = endText,
                onValueChange = { raw ->
                    val cleaned = raw.filter { it.isDigit() || it == ':' }.take(5)
                    endText = cleaned
                    emitEncoded(startText, cleaned, selectedDays)
                },
                label = { Text(stringResource(UiComponentsR.string.automation_schedule_end_label)) },
                isError = endInvalid,
                errorMessage = if (endInvalid) stringResource(UiComponentsR.string.automation_schedule_invalid_hint) else null,
                singleLine = true,
                modifier = itemModifier.testTag("${tagPrefix}_end_input"),
            )
        }
        Text(
            text = stringResource(UiComponentsR.string.automation_schedule_days_label),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
        )
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (day in 1..7) {
                val isSelected = day in selectedDays
                ThemedChip(
                    selected = isSelected,
                    onClick = {
                        val nextDays = if (isSelected) selectedDays - day else selectedDays + day
                        selectedDays = nextDays
                        emitEncoded(startText, endText, nextDays)
                    },
                    label = { Text(dayOfWeekShortLabel(day)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_day_$day"),
                )
            }
        }
    }
}
