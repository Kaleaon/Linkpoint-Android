package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.HeadStyle
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PanelDividerRule
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.panelChromeStyle

@Composable
fun MoreSubscreenInlineHeader(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
    backButtonTestTag: String = "more_back_button",
    titleTestTag: String = "more_subscreen_title",
) {
    val layout = LocalLinkpointLayout.current
    val look = LocalLinkpointLook.current
    val densityTokens = LocalLinkpointDensity.current
    val cs = MaterialTheme.colorScheme
    val panelChrome = panelChromeStyle(
        pack = layout,
        accentColor = cs.primary,
        colorScheme = cs,
        typography = MaterialTheme.typography,
        extra = LocalLinkpoint.current,
        resolvedLook = look,
        glassEnabled = LocalGlassEffectsEnabled.current,
    )
    val titleStyle = if (layout.look.head == HeadStyle.PIVOT) {
        panelChrome.titleStyle.copy(letterSpacing = layout.headerLetterSpacing.sp)
    } else {
        panelChrome.titleStyle
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = densityTokens.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedIconButton(
                onClick = onBack,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(backButtonTestTag),
            ) {
                Icon(LinkpointIcons.Nav.Back, stringResource(ViewerResourceBridge.stringResByName("shell_more_back_cd", "Back")))
            }
            val formattedTitle = panelChrome.formatTitle(title)
            Text(
                text = formattedTitle,
                style = titleStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        heading()
                        if (formattedTitle != title) {
                            contentDescription = title
                        }
                    }
                    .testTag(titleTestTag),
            )
            trailingContent?.let { Box(modifier = Modifier.widthIn(max = 176.dp)) { it() } }
        }
        PanelDividerRule(panelChrome)
    }
}
