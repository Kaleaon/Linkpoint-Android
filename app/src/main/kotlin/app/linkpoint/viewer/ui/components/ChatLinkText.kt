package app.linkpoint.viewer.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import app.linkpoint.core.tools.ChatLinkKind
import app.linkpoint.core.tools.ChatLinkParser

/**
 * Builds an [AnnotatedString] with Compose [LinkAnnotation.Clickable] spans for every inline
 * SLURL and `http`/`https` web link detected by [ChatLinkParser].
 */
fun buildChatLinkAnnotatedString(
    text: String,
    linkColor: Color,
    onSlurlClick: (String) -> Unit,
    onWebLinkClick: (String) -> Unit,
): AnnotatedString {
    val spans = ChatLinkParser.parse(text)
    if (spans.isEmpty()) return AnnotatedString(text)
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            textDecoration = TextDecoration.Underline,
        ),
    )
    return buildAnnotatedString {
        var cursor = 0
        for (span in spans) {
            if (span.start > cursor) {
                append(text.substring(cursor, span.start))
            }
            val tag = if (span.kind == ChatLinkKind.SLURL) "slurl" else "web"
            withLink(
                LinkAnnotation.Clickable(
                    tag = tag,
                    styles = linkStyles,
                    linkInteractionListener = {
                        when (span.kind) {
                            ChatLinkKind.SLURL -> onSlurlClick(span.url)
                            ChatLinkKind.WEB -> onWebLinkClick(span.url)
                        }
                    },
                ),
            ) {
                append(span.rawText)
            }
            cursor = span.endExclusive
        }
        if (cursor < text.length) {
            append(text.substring(cursor))
        }
    }
}

/**
 * Compact chat message body [Text] that renders inline SLURLs and web URLs as underlined,
 * clickable [LinkAnnotation.Clickable] spans while keeping plain text unchanged.
 */
@Composable
fun ChatLinkText(
    text: String,
    onSlurlClick: (String) -> Unit,
    onWebLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = LocalContentColor.current,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(text, linkColor, onSlurlClick, onWebLinkClick) {
        buildChatLinkAnnotatedString(
            text = text,
            linkColor = linkColor,
            onSlurlClick = onSlurlClick,
            onWebLinkClick = onWebLinkClick,
        )
    }
    Text(
        text = annotated,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        modifier = modifier,
    )
}
