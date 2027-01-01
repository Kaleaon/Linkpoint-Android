package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.KeywordHighlightStyle
import app.linkpoint.viewer.theme.KeywordAlertStyleResolver
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.ResolvedKeywordAlertStyle

const val SETTINGS_KEYWORD_ALERTS_PANEL_KEY = "settings_keyword_alerts_panel"
const val SETTINGS_NOTIFICATIONS_PANEL_KEY = "settings_notifications_panel"
const val SETTINGS_CONNECTION_PANEL_KEY = "settings_connection_panel"
const val SETTINGS_CELLULAR_DATA_SAVER_PANEL_KEY = "settings_cellular_data_saver_panel"
const val SETTINGS_PROXY_HANDOFF_PANEL_KEY = "settings_proxy_handoff_panel"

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
