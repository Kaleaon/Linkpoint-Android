package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant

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
    val cs = MaterialTheme.colorScheme
    ThemedButton(
        onClick = onClick,
        checked = selected,
        shape = look.badgeShape,
        variant = if (selected) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) activeContainerColor else inactiveContainerColor,
            contentColor = if (selected) activeContentColor else inactiveContentColor,
        ),
        border = LocalLinkpointLook.current.borderStroke(color = if (selected) activeContainerColor else cs.outlineVariant),
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
