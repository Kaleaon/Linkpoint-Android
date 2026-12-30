package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Unit tests for [shouldAutoRequestTaskInventory], verifying that the Contents tab
 * auto-fetch guard avoids duplicate fetches on load completion or failure while still
 * handling initial loads, cache eviction, offline backends, and selection changes.
 */
class BuildStudioContentsTabFetchGuardTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun initialLoadRequestsTaskInventoryWhenConnectedAndLive() {
        assertTrue(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = true,
                alreadyLoading = false,
                hasRequestedForSelection = false,
            ),
        )
    }

    @Test
    fun alreadyLoadingSuppressesDuplicateRequest() {
        assertFalse(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = true,
                alreadyLoading = true,
                hasRequestedForSelection = false,
            ),
        )
        assertFalse(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = false,
                alreadyLoading = true,
                hasRequestedForSelection = true,
            ),
        )
    }

    @Test
    fun completionTransitionDoesNotRefetchAfterInitialRequest() {
        assertFalse(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = false,
                alreadyLoading = false,
                hasRequestedForSelection = true,
            ),
        )
    }

    @Test
    fun failedLoadDoesNotRefetchAutomatically() {
        // When a load fails, taskInventoryStates[objId] is TaskInventoryLoadState.Failed,
        // so selectedTaskInventoryMissing is false and alreadyLoading is false.
        assertFalse(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = false,
                alreadyLoading = false,
                hasRequestedForSelection = true,
            ),
        )
    }

    @Test
    fun cacheEvictionTriggersRefetchForSameSelection() {
        assertTrue(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = true,
                alreadyLoading = false,
                hasRequestedForSelection = true,
            ),
        )
    }

    @Test
    fun offlineBackendNeverAutoRequestsTaskInventory() {
        assertFalse(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = false,
                selectedTaskInventoryMissing = true,
                alreadyLoading = false,
                hasRequestedForSelection = false,
            ),
        )
    }

    @Test
    fun disconnectedSessionNeverAutoRequestsTaskInventory() {
        assertFalse(
            shouldAutoRequestTaskInventory(
                isConnected = false,
                isLiveSession = true,
                selectedTaskInventoryMissing = true,
                alreadyLoading = false,
                hasRequestedForSelection = false,
            ),
        )
    }

    @Test
    fun objectChangeResetsHasRequestedAndTriggersFreshFetchEvenWhenCached() {
        assertTrue(
            shouldAutoRequestTaskInventory(
                isConnected = true,
                isLiveSession = true,
                selectedTaskInventoryMissing = false,
                alreadyLoading = false,
                hasRequestedForSelection = false,
            ),
        )
    }
}
