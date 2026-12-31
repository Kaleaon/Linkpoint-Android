package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Formats active nearby local-chat typers into a compact single-line indicator.
 *
 * Returns `null` when no peers are typing. When [redactNames] is `true` (RLVa `@shownames=n` or
 * Privacy Shield active), returns generic [someoneTypingText] so resident names are never leaked.
 */
fun formatLocalTypingText(
    typingPeers: Map<UUID, String>,
    redactNames: Boolean,
    fallbackName: String,
    someoneTypingText: String,
    singleTypingFormatter: (String) -> String,
    twoTypingFormatter: (String, String) -> String,
    manyTypingFormatter: (String, Int) -> String,
): String? {
    if (typingPeers.isEmpty()) return null
    if (redactNames) return someoneTypingText
    val names = typingPeers.values.map { raw ->
        val resolved = raw.trim().ifEmpty { fallbackName }
        LocaleFormatters.isolateBidi(resolved)
    }
    return when (names.size) {
        1 -> singleTypingFormatter(names[0])
        2 -> twoTypingFormatter(names[0], names[1])
        else -> manyTypingFormatter(names[0], names.size - 1)
    }
}

@Composable
fun rememberLocalTypingText(
    typingPeers: Map<UUID, String>,
    redactNames: Boolean,
): String? {
    if (typingPeers.isEmpty()) return null
    if (redactNames) return stringResource(UiComponentsR.string.social_chat_someone_is_typing)
    val fallbackName = stringResource(ViewerResourceBridge.stringResByName("social_people_radar_legend_resident", "Resident"))
    val names = typingPeers.values.map { raw ->
        val resolved = raw.trim().ifEmpty { fallbackName }
        LocaleFormatters.isolateBidi(resolved)
    }
    return when (names.size) {
        1 -> stringResource(ViewerResourceBridge.stringResByName("social_chat_is_typing", "%1\$s is typing…"), names[0])

        2 -> stringResource(UiComponentsR.string.social_chat_two_typing, names[0], names[1])

        else -> {
            val others = names.size - 1
            pluralStringResource(UiComponentsR.plurals.social_chat_many_typing, others, names[0], others)
        }
    }
}

@Composable
fun LocalTypingIndicatorRow(
    text: String,
    modifier: Modifier = Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        modifier = modifier.semantics(mergeDescendants = true) {},
    ) {
        Icon(
            imageVector = LinkpointIcons.Nav.MoreOverflow,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
