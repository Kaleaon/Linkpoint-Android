package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WorldActionResultDispatcherRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDown() {
        createdHosts.forEach { it.close() }
        createdHosts.clear()
    }

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        return ViewerHost(app, Prefs(sp)).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val (owner, field) = try {
            session to session.javaClass.getDeclaredField(fieldName)
        } catch (_: NoSuchFieldException) {
            session.javaClass.declaredFields.filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session) ?: return@firstNotNullOf null
                    try {
                        delegate to delegate.javaClass.getDeclaredField(fieldName)
                    } catch (_: NoSuchFieldException) {
                        null
                    }
                }
        }
        field.isAccessible = true
        val flow = field.get(owner) as MutableStateFlow<T>
        flow.value = value
    }

    @Test
    fun dispatchActionPropagatesCancellationExceptionWithoutSwallowing() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testScope = TestScope(UnconfinedTestDispatcher())
        val reported = mutableListOf<String>()
        val dispatcher = WorldActionResultDispatcher.create(
            context = app,
            scope = testScope,
            onFeedback = { reported += it },
        )

        try {
            dispatcher.dispatchAction {
                throw CancellationException("caller cancelled")
            }
            fail("CancellationException must propagate cleanly")
        } catch (_: CancellationException) {
            // expected
        }
        assertTrue("Cancellation must not emit user-facing error feedback", reported.isEmpty())
    }

    @Test
    fun dispatchActionMapsExceptionsToLocalizedMessageWithoutRawLeakage() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testScope = TestScope(UnconfinedTestDispatcher())
        val snackbar = SnackbarHostState()
        val inlineErrors = mutableListOf<String>()
        val dispatcher = WorldActionResultDispatcher.create(
            context = app,
            scope = testScope,
            snackbarHostState = snackbar,
        )

        var successCalled = false
        dispatcher.dispatchAction(
            onSuccess = { successCalled = true },
            onError = { inlineErrors += it },
            showSnackbarOnError = true,
        ) {
            throw IOException("HTTP 503 AgentPreferences cap 11111111-2222-3333-4444-555555555555")
        }
        testScope.advanceUntilIdle()

        assertFalse(successCalled)
        assertEquals(1, inlineErrors.size)
        val message = inlineErrors.single()
        assertFalse("Must not leak raw HTTP status code", message.contains("503"))
        assertFalse("Must not leak raw capability name", message.contains("AgentPreferences"))
        assertFalse("Must not leak raw UUID", message.contains("11111111-2222"))
        assertEquals(message, snackbar.currentSnackbarData?.visuals?.message)
    }

    @Test
    fun handleOutfitActionResultSuppressesDuplicateWhenNoticeAlreadyEmitted() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val testScope = TestScope(UnconfinedTestDispatcher())
        val reported = mutableListOf<String>()
        val dispatcher = WorldActionResultDispatcher.create(
            context = app,
            scope = testScope,
            onFeedback = { reported += it },
        )

        dispatcher.handleOutfitActionResult(OutfitActionResult.NotConnected)
        assertTrue(
            "NotConnected has noticeAlreadyEmitted=true and must not duplicate feedback",
            reported.isEmpty(),
        )

        dispatcher.handleOutfitActionResult(OutfitActionResult.Failed("Missing outfit asset"))
        assertEquals(listOf("Missing outfit asset"), reported)
    }

    @Test
    fun dispatchSitOrStandReportsDisconnectedAndRlvaBlockedOutcomes() {
        val host = createHost("dispatcher_sit_stand_outcomes")
        val testScope = TestScope(UnconfinedTestDispatcher())
        val reported = mutableListOf<String>()
        val dispatcher = WorldActionResultDispatcher.create(
            context = host.app,
            scope = testScope,
            onFeedback = { reported += it },
        )

        var standInvoked = false
        var sitInvoked = false
        dispatcher.dispatchSitOrStand(
            session = host.session,
            standUpAction = {
                standInvoked = true
                true
            },
            sitOnGroundAction = {
                sitInvoked = true
                true
            },
        )
        assertFalse(standInvoked)
        assertFalse(sitInvoked)
        assertEquals(1, reported.size)

        reported.clear()
        setSessionFlow(host.session, "_state", ConnectionState.CONNECTED)
        setSessionFlow(host.session, "_isSeated", true)
        dispatcher.dispatchSitOrStand(
            session = host.session,
            standUpAction = { false },
        )
        assertEquals(1, reported.size)
        assertTrue(reported.single().contains("Stand", ignoreCase = true))

        reported.clear()
        setSessionFlow(host.session, "_isSeated", false)
        setSessionFlow(host.session, "_isGroundSitting", false)
        dispatcher.dispatchSitOrStand(
            session = host.session,
            sitOnGroundAction = { false },
        )
        assertEquals(1, reported.size)
        assertTrue(reported.single().contains("Sit", ignoreCase = true))

        reported.clear()
        dispatcher.dispatchSitOrStand(
            session = host.session,
            sitOnGroundAction = { true },
        )
        assertTrue("Successful sit must not emit error feedback", reported.isEmpty())
    }

    @Test
    fun dispatchPlayGestureRecordsUsageOnlyOnSuccessAndReportsErrorOnFailure() {
        val host = createHost("dispatcher_play_gesture_usage_gate")
        val accountScope = host.activeAccountKey()
        val gesture = ActiveGesture(
            itemId = UUID.randomUUID(),
            assetId = UUID.randomUUID(),
            name = "Wave",
            trigger = "/wave",
            steps = listOf(GestureStep.Chat("Hello!")),
            loaded = true,
        )
        val testScope = TestScope(UnconfinedTestDispatcher())
        val snackbarHostState = SnackbarHostState()
        val dispatcher = WorldActionResultDispatcher.create(
            context = host.app,
            scope = testScope,
            snackbarHostState = snackbarHostState,
        )

        var successCallbackCalls = 0
        dispatcher.dispatchPlayGesture(
            host = host,
            gesture = gesture,
            accountScope = accountScope,
            playAction = { throw IllegalStateException("Not connected") },
            onSuccess = { successCallbackCalls++ },
        )
        testScope.advanceUntilIdle()

        assertEquals(0, successCallbackCalls)
        val failedState = runBlocking { host.gestureSoundboardStore.load(accountScope) }
        assertNull(
            "Failed gesture playback must not record usage in gestureSoundboardStore",
            failedState.recentUsedAtMs[gesture.itemId],
        )
        assertNotNull(
            "Failed gesture playback must show localized snackbar feedback",
            snackbarHostState.currentSnackbarData?.visuals?.message,
        )

        snackbarHostState.currentSnackbarData?.dismiss()
        val revisionBeforeSuccess = host.gestureSoundboardStore.revision.value
        dispatcher.dispatchPlayGesture(
            host = host,
            gesture = gesture,
            accountScope = accountScope,
            playAction = { /* succeeds */ },
            onSuccess = { successCallbackCalls++ },
        )
        testScope.advanceUntilIdle()

        assertEquals(1, successCallbackCalls)
        val _ = runBlocking {
            withTimeout(2_000L) {
                host.gestureSoundboardStore.revision.first { it > revisionBeforeSuccess }
            }
        }
        val recordedAt = runBlocking { host.gestureSoundboardStore.load(accountScope).recentUsedAtMs[gesture.itemId] }
        assertNotNull(
            "Successful gesture playback must record usage in gestureSoundboardStore",
            recordedAt,
        )
    }
}
