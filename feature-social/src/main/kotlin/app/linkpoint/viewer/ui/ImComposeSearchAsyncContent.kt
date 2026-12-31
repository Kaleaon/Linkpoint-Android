package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.resolveGridSearchLoadState
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Resolves the [AsyncLoadState] for the `SEARCH` tab in [ImComposeResidentSheet] when a valid
 * non-UUID query of at least two characters is active.
 *
 * Only a `PEOPLE` search whose stored query equals the typed [query] may claim loaded, empty, or
 * timed-out: during the input debounce (or offline, where no search fires) the previous query's
 * rows/timeout must not render for the edited text, and an unsearched query must not flash a false
 * no-results claim. A not-yet-searched query is [AsyncLoadState.Loading] while connected (the
 * debounced search is pending) and [AsyncLoadState.Empty] carrying [unavailableMessage] while
 * offline. Timeout retry is therefore only reachable when the typed query is the timed-out query.
 */
fun resolveImComposeSearchLoadState(
    gridSearch: GridSearchState,
    rows: List<ImComposeResidentItem>,
    query: String,
    isConnected: Boolean,
    unavailableMessage: String? = null,
): AsyncLoadState<List<ImComposeResidentItem>> {
    val isCurrentPeopleSearch =
        gridSearch.tab == GridSearchTab.PEOPLE && gridSearch.query == query.trim()
    if (!isCurrentPeopleSearch) {
        return if (isConnected) {
            AsyncLoadState.Loading()
        } else {
            AsyncLoadState.Empty(unavailableMessage)
        }
    }
    return when (
        val state = resolveGridSearchLoadState(gridSearch, GridSearchTab.PEOPLE, rows)
    ) {
        is AsyncLoadState.Idle -> if (isConnected) {
            AsyncLoadState.Loading()
        } else {
            AsyncLoadState.Empty(unavailableMessage)
        }

        else -> state
    }
}

/**
 * Renders the async state container for [ImComposeTab.SEARCH] in [ImComposeResidentSheet] once the
 * resident enters at least two non-UUID characters, showing [SkeletonCardList] while loading, a
 * timeout recovery card with retry on timeout, and [loadedContent] when matching residents exist.
 */
@Composable
fun ImComposeSearchAsyncResults(
    gridSearch: GridSearchState,
    rows: List<ImComposeResidentItem>,
    query: String,
    isConnected: Boolean,
    unavailableMessage: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    loadedContent: @Composable (List<ImComposeResidentItem>) -> Unit,
) {
    val searchState = resolveImComposeSearchLoadState(
        gridSearch = gridSearch,
        rows = rows,
        query = query,
        isConnected = isConnected,
        unavailableMessage = unavailableMessage,
    )
    LinkpointAsyncStateContainer(
        state = searchState,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = LocalLinkpointDensity.current.cardPadding),
        loadingLabel = stringResource(FeatureSocialR.string.chat_im_compose_searching),
        loadingLayout = LinkpointLoadingLayout.Block,
        loadingContent = { label -> SkeletonCardList(contentDescription = label) },
        emptyMessage = stringResource(FeatureSocialR.string.chat_im_compose_empty_search_no_results),
        timeoutMessage = stringResource(ViewerResourceBridge.stringResByName("grid_search_timed_out", "Search timed out waiting for the grid. Try again.")),
        onRetry = onRetry,
        testTagPrefix = "im_compose_search",
        content = loadedContent,
    )
}
