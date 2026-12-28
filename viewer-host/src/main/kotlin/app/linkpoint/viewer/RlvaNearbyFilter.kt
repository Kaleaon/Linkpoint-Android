package app.linkpoint.viewer

import app.linkpoint.core.model.NearbyAvatar
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Centralized RLVa `@shownearby=n` policy filter for user-facing, search, and companion surfaces.
 *
 * Raw [app.linkpoint.core.ViewerSession.nearby] stays untouched for protocol sync, avatar
 * rendering, and internal name resolution, while UI, search, MCP, and Wear OS surfaces observe
 * [canShowNearby] and [visibleNearby].
 */
class RlvaNearbyFilter(
    private val rawNearby: StateFlow<List<NearbyAvatar>>,
    private val rlvaEnabled: StateFlow<Boolean>,
    private val rlvaRestrictions: StateFlow<*>,
    private val canShowNearbyProvider: () -> Boolean,
) {
    private fun evaluateCanShowNearby(): Boolean = !rlvaEnabled.value || canShowNearbyProvider()

    private fun evaluateVisibleNearby(): List<NearbyAvatar> = if (evaluateCanShowNearby()) rawNearby.value else emptyList()

    /**
     * `true` when nearby avatars may be shown (either RLVa is disabled or `@shownearby=n` is not
     * active).
     */
    val canShowNearby: StateFlow<Boolean> = DerivedStateFlow(
        getValue = ::evaluateCanShowNearby,
        upstream = combine(rlvaEnabled, rlvaRestrictions) { enabled, _ ->
            !enabled || canShowNearbyProvider()
        }.distinctUntilChanged(),
    )

    /**
     * Policy-filtered nearby avatar list: mirrors [rawNearby] when [canShowNearby] is `true`, and
     * emits an empty list while `@shownearby=n` is enforced.
     */
    val visibleNearby: StateFlow<List<NearbyAvatar>> = DerivedStateFlow(
        getValue = ::evaluateVisibleNearby,
        upstream = combine(rawNearby, rlvaEnabled, rlvaRestrictions) { nearby, enabled, _ ->
            if (!enabled || canShowNearbyProvider()) nearby else emptyList()
        }.distinctUntilChanged(),
    )
}

@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class DerivedStateFlow<T>(
    private val getValue: () -> T,
    private val upstream: Flow<T>,
) : StateFlow<T> {
    override val value: T
        get() = getValue()

    override val replayCache: List<T>
        get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<T>): Nothing {
        upstream.collect(collector)
        awaitCancellation()
    }
}
