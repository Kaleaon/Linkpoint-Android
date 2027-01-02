package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle

val LocalRecompositionObserver = staticCompositionLocalOf<((String) -> Unit)?> { null }

@Composable
fun resolveKeywordAlertStyle(
    style: KeywordHighlightStyle,
    baseSurface: Color = MaterialTheme.colorScheme.surfaceContainer,
): ResolvedKeywordAlertStyle {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    return remember(style, cs, lp, baseSurface, highContrast) {
        KeywordAlertStyleResolver.resolve(
            style = style,
            colorScheme = cs,
            linkpointColors = lp,
            baseSurface = baseSurface,
            highContrast = highContrast,
        )
    }
}

@Composable
fun resolveKeywordHighlightColor(style: KeywordHighlightStyle): Color = resolveKeywordAlertStyle(style).chipAccent
