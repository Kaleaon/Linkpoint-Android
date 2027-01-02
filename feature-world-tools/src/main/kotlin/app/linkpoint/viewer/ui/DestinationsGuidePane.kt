package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens

/**
 * Shared embedded Destinations Guide pane used by both [PlacesDrawer] and [GridSearchScreen].
 *
 * Wraps [SlurlWebView] with a compact Back/Reload navigation toolbar so logged-in residents can
 * browse curated grid destinations and tap SLURLs to trigger Linkpoint's native teleport prompt.
 */
@Composable
fun ColumnScope.DestinationsGuidePane(
    host: ViewerHost,
    activeGrid: Grid,
    destinationsUrl: String,
    reloadKey: String,
    onSlurlSelected: (SlurlDestination) -> Unit,
    modifier: Modifier = Modifier,
    controller: SlurlWebViewController = rememberSlurlWebViewController(),
    onReload: (() -> Unit)? = null,
    paneTestTag: String = "destinations_guide_pane",
    backButtonTestTag: String = "destinations_guide_back",
    reloadButtonTestTag: String = "destinations_guide_reload",
    webViewTestTag: String = "destinations_guide_webview",
    reloadContentDescription: String? = null,
    webViewContentDescription: String? = null,
    headerContent: (@Composable ColumnScope.() -> Unit)? = null,
    footerContent: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val fontScale = currentEffectiveFontScale()

    BoxWithConstraints(
        modifier = modifier
            .then(if (unifiedScroll) Modifier else Modifier.weight(1f))
            .fillMaxWidth()
            .testTag(paneTestTag),
    ) {
        val useOwnVerticalScroll = shouldUseOwnDestinationsScroll(
            unifiedScroll = unifiedScroll,
            availableHeight = maxHeight,
            effectiveFontScale = fontScale,
        )
        val fixedWebViewHeight = unifiedScroll || useOwnVerticalScroll
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (useOwnVerticalScroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            if (headerContent != null) {
                headerContent()
                Spacer(Modifier.height(compactSpacing))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.Compass,
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_places_destinations_hint", "Tap any SLurl link to teleport in-world")),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val destinationsStateTokens = rememberThemedControlStateTokens()
                ThemedIconButton(
                    onClick = { controller.goBack() },
                    enabled = controller.canGoBack,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(backButtonTestTag),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.Back,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("shell_slurl_webview_back_cd", "Go back to previous page")),
                        tint = if (controller.canGoBack) {
                            cs.onSurfaceVariant
                        } else {
                            destinationsStateTokens.iconButtonDisabledContentColor
                        },
                        modifier = Modifier.size(18.dp),
                    )
                }
                ThemedIconButton(
                    onClick = {
                        if (onReload != null) {
                            onReload()
                        } else {
                            controller.reload()
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag(reloadButtonTestTag),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = reloadContentDescription
                            ?: stringResource(ViewerResourceBridge.stringResByName("world_places_destinations_reload_cd", "Reload destination guide")),
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            FeatureWorldToolsHostBridge.modals.SlurlWebView(
                url = destinationsUrl,
                reloadKey = reloadKey,
                gridCacheKey = GridCacheKey.fromGrid(activeGrid),
                webViewStorage = host.webViewStorage,
                audioFocusCoordinator = host.audioFocusCoordinator,
                controller = controller,
                contentDescription = webViewContentDescription ?: stringResource(
                    ViewerResourceBridge.stringResByName("shell_grid_destinations_webview_cd", "%1\$s destinations guide"),
                    activeGrid.label,
                ),
                appLanguageTag = host.appLanguageTag.collectAsStateWithLifecycle().value,
                onSlurlSelected = onSlurlSelected,
                modifier = (if (fixedWebViewHeight) Modifier.heightIn(min = 200.dp, max = 240.dp) else Modifier.weight(1f))
                    .fillMaxWidth()
                    .testTag(webViewTestTag),
            )
            if (footerContent != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shellOverlayBottomPadding(),
                ) {
                    CompositionLocalProvider(LocalShellOverlayInsets provides PaddingValues(0.dp)) {
                        footerContent()
                    }
                }
            }
        }
    }
}
