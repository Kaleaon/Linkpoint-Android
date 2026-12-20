package app.linkpoint.viewer.ui.components

import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CancellationException

/**
 * Synchronizes an embedded [WebView] canvas with the active theme surface so initial
 * page loads, reloads, and runtime theme switches paint with [surfaceColor] instead of
 * flashing pure white. When the runtime WebView supports [WebViewFeature.ALGORITHMIC_DARKENING],
 * toggles algorithmic darkening to match [isDark].
 */
fun applyThemedWebViewSurface(
    webView: WebView,
    surfaceColor: Color,
    isDark: Boolean,
) = applyThemedWebViewSurfaceInternal(
    webView = webView,
    surfaceColor = surfaceColor,
    isDark = isDark,
)

internal fun applyThemedWebViewSurfaceInternal(
    webView: WebView,
    surfaceColor: Color,
    isDark: Boolean,
    isAlgorithmicDarkeningSupported: () -> Boolean = {
        WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)
    },
    setAlgorithmicDarkeningAllowed: (WebSettings, Boolean) -> Unit = { settings, allowed ->
        WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, allowed)
    },
) {
    webView.setBackgroundColor(surfaceColor.toArgb())
    val _ = runCatching {
        if (isAlgorithmicDarkeningSupported()) {
            setAlgorithmicDarkeningAllowed(webView.settings, isDark)
        }
    }.onFailure { throwable ->
        if (throwable is CancellationException) throw throwable
    }
}
