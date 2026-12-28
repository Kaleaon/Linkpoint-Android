package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.linkpoint.viewer.ui.components.ThemedSwitchRow

@Composable
internal fun GroupAdminSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
) {
    ThemedSwitchRow(
        title = label,
        summary = description,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}
