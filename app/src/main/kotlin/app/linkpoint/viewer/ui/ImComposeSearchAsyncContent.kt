package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.GridSearchState
import app.linkpoint.core.model.GridSearchTab
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.AsyncLoadState
import app.linkpoint.viewer.ui.components.LinkpointAsyncStateContainer
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.resolveGridSearchLoadState

/**
 * Resolves the [AsyncLoadState] for the `SEARCH` tab in [ImComposeResidentSheet] when a valid
 * non-UUID query of at least two characters is active.
 *
 * Maps [AsyncLoadState.Idle] to [AsyncLoadState.Empty] so the sheet does not flash the short-query
 * prompt during input debounce or offline filtering, while preserving `PEOPLE`-scoped loading,
 * loaded, and timeout states from [resolveGridSearchLoadState].
 */
internal fun resolveImComposeSearchLoadState(
    gridSearch: GridSearchState,
    rows: List<ImComposeResidentItem>,
): AsyncLoadState<List<ImComposeResidentItem>> = when (
    val state = resolveGridSearchLoadState(gridSearch, GridSearchTab.PEOPLE, rows)
) {
    is AsyncLoadState.Idle -> AsyncLoadState.Empty()
    else -> state
}

/**
 * Renders the async state container for [ImComposeTab.SEARCH] in [ImComposeResidentSheet] once the
 * resident enters at least two non-UUID characters, showing [SkeletonCardList] while loading, a
 * timeout recovery card with retry on timeout, and [loadedContent] when matching residents exist.
 */
@Composable
internal fun ImComposeSearchAsyncResults(
    gridSearch: GridSearchState,
    rows: List<ImComposeResidentItem>,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    loadedContent: @Composable (List<ImComposeResidentItem>) -> Unit,
) {
    val searchState = resolveImComposeSearchLoadState(gridSearch, rows)
    LinkpointAsyncStateContainer(
        state = searchState,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = LocalLinkpointDensity.current.cardPadding),
        loadingLabel = stringResource(R.string.chat_im_compose_searching),
        loadingLayout = LinkpointLoadingLayout.Block,
        loadingContent = { label -> SkeletonCardList(contentDescription = label) },
        emptyMessage = stringResource(R.string.chat_im_compose_empty_search_no_results),
        timeoutMessage = stringResource(R.string.grid_search_timed_out),
        onRetry = onRetry,
        testTagPrefix = "im_compose_search",
        content = loadedContent,
    )
}
