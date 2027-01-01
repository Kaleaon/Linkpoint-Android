package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Progressive-disclosure wrapper for manual UUID entry fields.
 *
 * Hides raw UUID input controls by default so picker-first flows remain uncluttered, expands on
 * user tap, and automatically reveals the manual inputs whenever [hasError] becomes `true`.
 */
@Composable
fun ManualUuidDisclosure(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    hasError: Boolean = false,
    modifier: Modifier = Modifier,
    toggleTestTag: String? = null,
    showLabel: String = stringResource(UiComponentsR.string.manual_uuid_disclosure_show),
    hideLabel: String = stringResource(UiComponentsR.string.manual_uuid_disclosure_hide),
    content: @Composable ColumnScope.() -> Unit,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val isRevealed = expanded || hasError

    LaunchedEffect(hasError) {
        if (hasError && !expanded) {
            onExpandedChange(true)
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedButton(
            onClick = { onExpandedChange(!isRevealed) },
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .linkpointExpandableSemantics(
                    expanded = isRevealed,
                    role = Role.Button,
                )
                .let { base -> if (toggleTestTag != null) base.testTag(toggleTestTag) else base },
        ) {
            Icon(
                imageVector = if (isRevealed) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(densityTokens.compactSpacing))
            Text(if (isRevealed) hideLabel else showLabel)
        }
        if (isRevealed) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                content = content,
            )
        }
    }
}
