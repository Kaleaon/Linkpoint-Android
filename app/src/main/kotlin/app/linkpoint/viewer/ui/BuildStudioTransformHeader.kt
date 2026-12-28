package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle

@Composable
internal fun TransformSectionHeader(
    title: String,
    copyContentDescription: String,
    pasteContentDescription: String,
    pasteEnabled: Boolean,
    copyTag: String,
    pasteTag: String,
    onCopy: () -> Unit,
    onPaste: () -> Unit,
    leadingActions: (@Composable RowScope.() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        ThemedSectionTitle(
            title = title,
            modifier = Modifier.weight(1f),
        )
        leadingActions?.invoke(this)
        ThemedIconButton(
            onClick = onCopy,
            modifier = Modifier.testTag(copyTag),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Copy,
                contentDescription = copyContentDescription,
                modifier = Modifier.size(18.dp),
            )
        }
        ThemedIconButton(
            onClick = onPaste,
            enabled = pasteEnabled,
            modifier = Modifier.testTag(pasteTag),
        ) {
            Icon(
                imageVector = BuildStudioPasteIcon,
                contentDescription = pasteContentDescription,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
