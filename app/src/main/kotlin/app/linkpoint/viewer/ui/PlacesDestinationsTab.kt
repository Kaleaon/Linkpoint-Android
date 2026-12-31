package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointHeading

@Composable
internal fun ColumnScope.PlacesDestinationsTabContent(
    host: ViewerHost,
    activeGrid: Grid,
    destinationsUrl: String,
    destinationsExpanded: Boolean,
    onToggleDestinationsExpanded: () -> Unit,
    destinationsReloadNonce: Int,
    onReloadDestinations: () -> Unit,
    slurlFocusRequester: FocusRequester,
    onDismiss: () -> Unit,
    isCompactHeight: Boolean,
    headerContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    if (destinationsUrl.isBlank()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this, fill = true)
                .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                .testTag("places_destinations_empty_state"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            headerContent()
            Text(
                text = stringResource(R.string.dest_guide_empty_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = stringResource(R.string.dest_guide_empty_body, activeGrid.label),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.dest_guide_open_grid_search),
                        onClick = {
                            onDismiss()
                            host.requestAppNavigation(
                                tab = "MORE",
                                moreScreen = "GRID_SEARCH",
                            )
                        },
                        icon = LinkpointIcons.Action.Search,
                        testTag = "places_destinations_empty_open_search",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.dest_guide_open_teleport),
                        onClick = {
                            val _ = runCatching { slurlFocusRequester.requestFocus() }
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        icon = LinkpointIcons.World.Compass,
                        testTag = "places_destinations_empty_focus_slurl",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )
        }
    } else {
        val unifiedScroll = app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll.current
        val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
        val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_DESTINATIONS] ?: "featured"
        val resolvedDestinationsUrl = PlacesUiLogic.destinationsUrlForSubView(
            baseUrl = destinationsUrl,
            subViewId = activeSubView,
        )
        val hostedInShell = LocalShellHostedSubViewKey.current == ScreenSubViewRegistry.SCREEN_DESTINATIONS
        if (!hostedInShell) {
            SubViewBarHost(
                host = host,
                screenKey = ScreenSubViewRegistry.SCREEN_DESTINATIONS,
                hideOnLcars = false,
                compact = true,
            )
            Spacer(Modifier.height(LocalLinkpointLook.current.densityTokens.compactSpacing))
        }
        DestinationsGuidePane(
            host = host,
            activeGrid = activeGrid,
            destinationsUrl = resolvedDestinationsUrl,
            reloadKey = "places-destinations-${activeGrid.key}-$activeSubView-$destinationsReloadNonce",
            onReload = onReloadDestinations,
            onSlurlSelected = { dest ->
                host.pendingTeleportPrompt.value = dest
                onDismiss()
            },
            paneTestTag = "places_destinations_pane",
            backButtonTestTag = "places_destinations_back_icon",
            reloadButtonTestTag = "places_destinations_reload_icon",
            webViewTestTag = "places_destinations_webview",
            headerContent = if (!isCompactHeight || unifiedScroll) {
                { headerContent() }
            } else {
                null
            },
            footerContent = {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
                AdaptiveCardActionBar(
                    actions = listOf(
                        AdaptiveCardButtonAction(
                            label = stringResource(
                                if (destinationsExpanded) {
                                    R.string.world_places_destinations_collapse
                                } else {
                                    R.string.world_places_destinations_expand
                                },
                            ),
                            onClick = onToggleDestinationsExpanded,
                            variant = ThemedButtonVariant.OUTLINED,
                            icon = if (destinationsExpanded) {
                                LinkpointIcons.Layout.CloseFullscreen
                            } else {
                                LinkpointIcons.Layout.OpenInFull
                            },
                            testTag = "places_destinations_open_fullscreen",
                        ),
                        AdaptiveCardButtonAction(
                            label = stringResource(R.string.world_places_destinations_reload),
                            onClick = onReloadDestinations,
                            variant = ThemedButtonVariant.TEXT,
                            icon = LinkpointIcons.Action.Refresh,
                            weight = null,
                            testTag = "places_destinations_reload",
                        ),
                    ),
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                )
            },
        )
    }
}
