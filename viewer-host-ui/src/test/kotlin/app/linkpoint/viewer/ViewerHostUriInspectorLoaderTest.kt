package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID
import app.linkpoint.viewer.host.R as ViewerHostR

/**
 * Behavioral unit tests for [ViewerHost.launchUriInspectorLoad] and all five `open*Inspector`
 * methods, verifying sanitized `toUserFacingError` messages and clean retry execution.
 */
@RunWith(RobolectricTestRunner::class)
class ViewerHostUriInspectorLoaderTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("uri_inspector_loader_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp, DeviceTierDefaults.STANDARD)).also { createdHosts += it }
    }

    private fun assertSanitizedErrorMessage(
        message: String,
        forbiddenFragments: List<String> = emptyList(),
    ) {
        assertTrue("Expected non-blank localized error message", message.isNotBlank())
        assertFalse("Error message must not equal raw 'Not connected': $message", message.trim() == "Not connected")
        assertFalse("Error message must not leak HTTP status codes: $message", message.contains("503"))
        assertFalse("Error message must not leak capability URLs: $message", message.contains("https://"))
        for (fragment in forbiddenFragments) {
            assertFalse("Error message must not leak '$fragment': $message", message.contains(fragment, ignoreCase = true))
        }
    }

    @Test
    fun allFiveOpenInspectorMethodsSanitizeFailuresAndRetryCleanly() = runBlocking {
        val host = createHost("all_five")
        val groupId = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val parcelId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val experienceId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val classifiedId = UUID.fromString("44444444-5555-6666-7777-888888888888")
        val eventId = 987654L

        repeat(2) {
            host.openGroupInspector(groupId)
            val groupError = withTimeout(5_000) {
                host.groupInspectorState.first { it is UriGroupInspectorState.Error }
            } as UriGroupInspectorState.Error
            assertEquals(groupId, groupError.groupId)
            assertSanitizedErrorMessage(groupError.message, listOf(groupId.toString()))

            host.openParcelInspector(parcelId)
            val parcelError = withTimeout(5_000) {
                host.parcelInspectorState.first { it is UriParcelInspectorState.Error }
            } as UriParcelInspectorState.Error
            assertEquals(parcelId, parcelError.parcelId)
            assertSanitizedErrorMessage(parcelError.message, listOf(parcelId.toString()))

            host.openExperienceInspector(experienceId)
            val experienceError = withTimeout(5_000) {
                host.experienceInspectorState.first { it is UriExperienceInspectorState.Error }
            } as UriExperienceInspectorState.Error
            assertEquals(experienceId, experienceError.experienceId)
            assertSanitizedErrorMessage(experienceError.message, listOf(experienceId.toString()))

            host.openClassifiedInspector(classifiedId)
            val classifiedError = withTimeout(5_000) {
                host.classifiedInspectorState.first { it is UriClassifiedInspectorState.Error }
            } as UriClassifiedInspectorState.Error
            assertEquals(classifiedId, classifiedError.classifiedId)
            assertSanitizedErrorMessage(classifiedError.message, listOf(classifiedId.toString()))

            host.openEventInspector(eventId)
            val eventError = withTimeout(5_000) {
                host.eventInspectorState.first { it is UriEventInspectorState.Error }
            } as UriEventInspectorState.Error
            assertEquals(eventId, eventError.eventId)
            assertSanitizedErrorMessage(eventError.message, listOf(eventId.toString()))
        }
    }

    @Test
    fun launchUriInspectorLoadSanitizesTechnicalExceptionsAndCancelsPriorJobOnRetry() = runBlocking {
        val host = createHost("sanitize_and_retry")
        val id = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val stateFlow = MutableStateFlow<String?>(null)

        // First load throws a raw technical exception with HTTP code, capability URL, and UUID.
        val firstJob = host.launchUriInspectorLoad(
            priorJob = null,
            stateFlow = stateFlow,
            loadingState = "LOADING",
            fallbackErrorResId = ViewerHostR.string.uri_group_inspector_unavailable,
            logTag = "TestInspector",
            load = {
                throw IOException("HTTP 503 https://sim.example/cap/GroupProfile/$id internal failure")
            },
            onLoaded = { value: String -> "LOADED:$value" },
            onError = { message -> "ERROR:$message" },
        )
        firstJob.join()

        val errorState = stateFlow.value
        assertNotNull(errorState)
        assertTrue("Expected ERROR state, got $errorState", errorState!!.startsWith("ERROR:"))
        val errorMessage = errorState.removePrefix("ERROR:")
        assertSanitizedErrorMessage(
            message = errorMessage,
            forbiddenFragments = listOf("GroupProfile", "internal failure", id.toString()),
        )

        // Start a slow second load, then immediately supersede it with a retry that succeeds.
        val slowGate = CompletableDeferred<String?>()
        val slowJob = host.launchUriInspectorLoad(
            priorJob = firstJob,
            stateFlow = stateFlow,
            loadingState = "LOADING",
            fallbackErrorResId = ViewerHostR.string.uri_group_inspector_unavailable,
            logTag = "TestInspector",
            load = { slowGate.await() },
            onLoaded = { value: String -> "LOADED:$value" },
            onError = { message -> "ERROR:$message" },
        )
        assertEquals("LOADING", stateFlow.value)

        val retryJob = host.launchUriInspectorLoad(
            priorJob = slowJob,
            stateFlow = stateFlow,
            loadingState = "LOADING",
            fallbackErrorResId = ViewerHostR.string.uri_group_inspector_unavailable,
            logTag = "TestInspector",
            load = { "Aurora Builders" },
            onLoaded = { value: String -> "LOADED:$value" },
            onError = { message -> "ERROR:$message" },
        )
        retryJob.join()

        assertTrue("Expected prior in-flight job to be cancelled on retry", slowJob.isCancelled)
        assertEquals("LOADED:Aurora Builders", stateFlow.value)
    }
}
