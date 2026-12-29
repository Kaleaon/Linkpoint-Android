package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedChip

@Composable
internal fun GridConsoleSeverityToggleChip(
    label: String,
    selected: Boolean,
    activeContainerColor: Color,
    activeContentColor: Color,
    inactiveContainerColor: Color,
    inactiveContentColor: Color,
    testTag: String,
    onClick: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    ThemedChip(
        onClick = onClick,
        selected = selected,
        checked = selected,
        role = Role.Checkbox,
        shape = look.badgeShape,
        accent = activeContainerColor,
        compactHairline = true,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag),
        label = {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}
