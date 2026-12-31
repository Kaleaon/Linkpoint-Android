package app.linkpoint.viewer.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.inventory.InventoryFetchException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
class InventoryPickerFetchStateTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val context: Application
        get() = ApplicationProvider.getApplicationContext()

    @Test
    fun runFetchTracksLoadingAndClearsErrorOnSuccess() = runBlocking {
        val state = InventoryPickerFetchState()
        val gate = CompletableDeferred<Unit>()

        val job = async {
            state.runFetch(context = context) {
                gate.await()
            }
        }
        // Let coroutine enter runFetch until suspension.
        kotlinx.coroutines.yield()
        assertTrue(state.isLoading)
        assertNull(state.errorMessage)

        val _ = gate.complete(Unit)
        assertTrue(job.await())
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
    }

    @Test
    fun runFetchMapsExceptionsThroughToUserFacingErrorWithoutLeakingRawDetails() = runBlocking {
        val state = InventoryPickerFetchState()
        val capabilityUnavailableCopy = context.getString(UiComponentsR.string.core_error_capability_unavailable)
        val serverCopy = context.getString(UiComponentsR.string.core_error_server_request_failed)
        val offlineCopy = context.getString(UiComponentsR.string.core_error_offline)

        val rawSecret = "https://cap.example/FetchInventoryDescendents2/11111111-2222-3333-4444-555555555555"

        assertFalse(
            state.runFetch(context = context) {
                throw IllegalStateException("internal failure $rawSecret")
            },
        )
        assertFalse(state.isLoading)
        assertEquals(capabilityUnavailableCopy, state.errorMessage)
        assertFalse(state.errorMessage.orEmpty().contains(rawSecret))

        assertFalse(
            state.runFetch(context = context) {
                throw InventoryFetchException("HTTP 503 $rawSecret", statusCode = 503, retryable = true)
            },
        )
        assertFalse(state.isLoading)
        assertEquals(serverCopy, state.errorMessage)
        assertFalse(state.errorMessage.orEmpty().contains("503"))
        assertFalse(state.errorMessage.orEmpty().contains(rawSecret))

        assertFalse(
            state.runFetch(context = context) {
                throw IOException("Unable to resolve host sim.example")
            },
        )
        assertFalse(state.isLoading)
        assertEquals(offlineCopy, state.errorMessage)
        assertFalse(state.errorMessage.orEmpty().contains("sim.example"))
    }

    @Test
    fun runFetchRethrowsCancellationExceptionAndResetsLoading() = runBlocking {
        val state = InventoryPickerFetchState()
        var caughtCancellation = false
        try {
            val _ = state.runFetch(context = context) {
                throw CancellationException("scope cancelled")
            }
        } catch (_: CancellationException) {
            caughtCancellation = true
        }
        assertTrue(caughtCancellation)
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
    }

    @Test
    fun retryAndConsumeManualRefreshAndClearHelpersUpdateState() = runBlocking {
        val state = InventoryPickerFetchState()
        assertFalse(state.consumeManualRefresh())

        assertFalse(
            state.runFetch(context = context) {
                throw IOException("boom")
            },
        )
        assertNotNull(state.errorMessage)

        state.retry()
        assertNull(state.errorMessage)
        assertEquals(1, state.retryNonce)
        assertTrue(state.consumeManualRefresh())
        assertFalse(state.consumeManualRefresh())

        assertFalse(
            state.runFetch(context = context) {
                throw IllegalStateException("boom again")
            },
        )
        assertNotNull(state.errorMessage)
        state.clearError()
        assertNull(state.errorMessage)

        assertFalse(
            state.runFetch(context = context) {
                throw IllegalStateException("boom third")
            },
        )
        state.clearAll()
        assertFalse(state.isLoading)
        assertNull(state.errorMessage)
    }
}
