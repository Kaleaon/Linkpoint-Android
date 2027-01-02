package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.VoiceActionResult
import app.linkpoint.core.voice.VoiceFailure
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class VoiceActionCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun rapidDuplicateTapsInSameGroupIssueSingleAction() = runTest {
        val coordinator = VoiceActionCoordinator()
        val gate = CompletableDeferred<VoiceActionResult>()
        val invocations = AtomicInteger(0)

        val firstJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = "Connecting call…",
            scopeKey = "im:1",
            formatFailure = { "failed" },
        ) {
            invocations.incrementAndGet()
            gate.await()
        }
        assertNotNull(firstJob)
        assertTrue(coordinator.isBusy(VoiceActionGroup.CALL_SIGNALING))
        assertEquals(
            AsyncActionFeedback.Running("Connecting call…"),
            coordinator.callState.value.feedback,
        )

        val duplicateJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = "Connecting call…",
            scopeKey = "im:1",
            formatFailure = { "failed" },
        ) {
            invocations.incrementAndGet()
            VoiceActionResult.Success
        }
        assertNull(duplicateJob)

        gate.complete(VoiceActionResult.Success)
        firstJob?.join()

        assertEquals(1, invocations.get())
        assertFalse(coordinator.isBusy(VoiceActionGroup.CALL_SIGNALING))
        assertEquals(AsyncActionFeedback.Idle, coordinator.callState.value.feedback)
    }

    @Test
    fun independentGroupsCanRunConcurrently() = runTest {
        val coordinator = VoiceActionCoordinator()
        val callGate = CompletableDeferred<VoiceActionResult>()
        val modGate = CompletableDeferred<VoiceActionResult>()

        val callJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = "Calling…",
            formatFailure = { "call failed" },
        ) { callGate.await() }

        val modJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.MODERATION,
            runningLabel = "Updating…",
            formatFailure = { "mod failed" },
        ) { modGate.await() }

        assertNotNull(callJob)
        assertNotNull(modJob)
        assertTrue(coordinator.isBusy(VoiceActionGroup.CALL_SIGNALING))
        assertTrue(coordinator.isBusy(VoiceActionGroup.MODERATION))
        assertFalse(coordinator.isBusy(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN))

        callGate.complete(VoiceActionResult.Success)
        modGate.complete(VoiceActionResult.Failure(VoiceFailure.SignalingError(httpCode = 503)))
        callJob?.join()
        modJob?.join()

        assertEquals(AsyncActionFeedback.Idle, coordinator.callState.value.feedback)
        assertEquals(AsyncActionFeedback.Error("mod failed"), coordinator.moderationState.value.feedback)
        assertEquals(
            VoiceFailure.SignalingError(httpCode = 503),
            coordinator.moderationState.value.lastFailure,
        )
    }

    @Test
    fun scopedFeedbackIsolatesCallErrorsPerThreadAndSupportsDismiss() = runTest {
        val coordinator = VoiceActionCoordinator()
        val result = coordinator.runAction(
            group = VoiceActionGroup.CALL_SIGNALING,
            scopeKey = "im:alice",
            formatFailure = { "Alice call failed" },
        ) {
            VoiceActionResult.Failure(VoiceFailure.MissingCapability("ChatSessionRequest"))
        }

        assertTrue(result is VoiceActionResult.Failure)
        assertEquals(
            AsyncActionFeedback.Error("Alice call failed"),
            coordinator.callState.value.feedbackForScope("im:alice"),
        )
        assertEquals(
            AsyncActionFeedback.Idle,
            coordinator.callState.value.feedbackForScope("im:bob"),
        )

        // Dismissing a different scope key must not clear alice's banner.
        coordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, "im:bob")
        assertEquals(
            AsyncActionFeedback.Error("Alice call failed"),
            coordinator.callState.value.feedbackForScope("im:alice"),
        )

        // Dismissing alice's scope key clears it.
        coordinator.dismiss(VoiceActionGroup.CALL_SIGNALING, "im:alice")
        assertEquals(AsyncActionFeedback.Idle, coordinator.callState.value.feedback)
    }

    @Test
    fun cancellationExceptionRethrowsAndReleasesBusyLock() = runTest {
        val coordinator = VoiceActionCoordinator()
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<VoiceActionResult>()

        val job = launch {
            coordinator.runAction(
                group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
                runningLabel = "Switching…",
                formatFailure = { "should not surface error" },
            ) {
                started.complete(Unit)
                gate.await()
            }
        }
        started.await()
        assertTrue(coordinator.isBusy(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN))

        job.cancel(CancellationException("user navigated away"))
        job.join()

        assertFalse(coordinator.isBusy(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN))
        assertEquals(AsyncActionFeedback.Idle, coordinator.channelState.value.feedback)
    }

    @Test
    fun runActionReturnsNullWhileGroupIsBusy() = runTest {
        val coordinator = VoiceActionCoordinator()
        val gate = CompletableDeferred<VoiceActionResult>()
        val first = async {
            coordinator.runAction(
                group = VoiceActionGroup.MODERATION,
                formatFailure = { "err" },
            ) { gate.await() }
        }
        testScheduler.runCurrent()

        val second = coordinator.runAction(
            group = VoiceActionGroup.MODERATION,
            formatFailure = { "err" },
        ) { VoiceActionResult.Success }

        assertNull(second)
        gate.complete(VoiceActionResult.Success)
        assertEquals(VoiceActionResult.Success, first.await())
    }

    @Test
    fun resetClearsErrorBannersScopeKeysLastFailureAndInFlightGroups() = runTest {
        val coordinator = VoiceActionCoordinator()
        val channelGate = CompletableDeferred<VoiceActionResult>()

        val callResult = coordinator.runAction(
            group = VoiceActionGroup.CALL_SIGNALING,
            scopeKey = "im:alice",
            formatFailure = { "Call failed" },
        ) {
            VoiceActionResult.Failure(VoiceFailure.MissingCapability("ChatSessionRequest"))
        }
        assertTrue(callResult is VoiceActionResult.Failure)

        val modResult = coordinator.runAction(
            group = VoiceActionGroup.MODERATION,
            scopeKey = "parcel:1",
            formatFailure = { "Moderation failed" },
        ) {
            VoiceActionResult.Failure(VoiceFailure.SignalingError(httpCode = 503))
        }
        assertTrue(modResult is VoiceActionResult.Failure)

        val channelJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
            runningLabel = "Switching…",
            scopeKey = "channel:spatial",
            formatFailure = { "Switch failed" },
        ) { channelGate.await() }
        assertNotNull(channelJob)
        assertTrue(coordinator.isBusy(VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN))

        coordinator.reset()

        for (group in VoiceActionGroup.entries) {
            assertFalse("group $group should not be busy after reset", coordinator.isBusy(group))
            assertEquals(
                "group $group state should be reset to default",
                VoiceActionGroupState(),
                coordinator.stateFor(group).value,
            )
        }

        channelGate.complete(VoiceActionResult.Success)
        channelJob?.join()
        assertEquals(VoiceActionGroupState(), coordinator.channelState.value)
    }

    @Test
    fun resetDropsStaleInFlightCompletionsFailuresExceptionsAndCancellations() = runTest {
        val coordinator = VoiceActionCoordinator()
        val staleCallGate = CompletableDeferred<VoiceActionResult>()
        val staleModGate = CompletableDeferred<VoiceActionResult>()
        val staleChannelGate = CompletableDeferred<VoiceActionResult>()
        val newCallGate = CompletableDeferred<VoiceActionResult>()

        val staleCallJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = "Old call…",
            scopeKey = "im:old",
            formatFailure = { "Old call failed" },
        ) { staleCallGate.await() }
        val staleModJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.MODERATION,
            runningLabel = "Old mod…",
            scopeKey = "mod:old",
            formatFailure = { "Old mod failed" },
        ) { staleModGate.await() }
        val staleChannelJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CHANNEL_SWITCH_OR_REJOIN,
            runningLabel = "Old switch…",
            scopeKey = "chan:old",
            formatFailure = { "Old switch failed" },
        ) {
            val _ = staleChannelGate.await()
            error("stale boom")
        }
        assertNotNull(staleCallJob)
        assertNotNull(staleModJob)
        assertNotNull(staleChannelJob)

        coordinator.reset()

        // Launch a new call action in the post-reset generation.
        val newCallJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.CALL_SIGNALING,
            runningLabel = "New call…",
            scopeKey = "im:new",
            formatFailure = { "New call failed" },
        ) { newCallGate.await() }
        assertNotNull(newCallJob)

        // Settle all stale pre-reset actions (failure, success, exception).
        staleCallGate.complete(VoiceActionResult.Failure(VoiceFailure.SignalingError(httpCode = 500)))
        staleModGate.complete(VoiceActionResult.Success)
        staleChannelGate.complete(VoiceActionResult.Success)
        staleCallJob?.join()
        staleModJob?.join()
        staleChannelJob?.join()

        // Stale call failure must not overwrite the active post-reset call state or release its lock.
        assertTrue(coordinator.isBusy(VoiceActionGroup.CALL_SIGNALING))
        assertEquals(
            VoiceActionGroupState(
                feedback = AsyncActionFeedback.Running("New call…"),
                scopeKey = "im:new",
            ),
            coordinator.callState.value,
        )
        // Stale moderation success and stale channel exception must not write to cleared groups.
        assertEquals(VoiceActionGroupState(), coordinator.moderationState.value)
        assertEquals(VoiceActionGroupState(), coordinator.channelState.value)

        // Also verify a stale CancellationException does not clobber a post-reset action.
        val cancelStarted = CompletableDeferred<Unit>()
        val cancelGate = CompletableDeferred<VoiceActionResult>()
        val staleCancelJob = launch {
            val _ = coordinator.runAction(
                group = VoiceActionGroup.MODERATION,
                runningLabel = "Old cancel…",
                scopeKey = "mod:cancel",
                formatFailure = { "err" },
            ) {
                val _ = cancelStarted.complete(Unit)
                cancelGate.await()
            }
        }
        cancelStarted.await()
        coordinator.reset()
        val newModGate = CompletableDeferred<VoiceActionResult>()
        val newModJob = coordinator.tryLaunch(
            scope = this,
            group = VoiceActionGroup.MODERATION,
            runningLabel = "New mod…",
            scopeKey = "mod:new",
            formatFailure = { "err" },
        ) { newModGate.await() }
        assertNotNull(newModJob)

        staleCancelJob.cancel(CancellationException("stale cancel"))
        staleCancelJob.join()

        assertTrue(coordinator.isBusy(VoiceActionGroup.MODERATION))
        assertEquals(
            VoiceActionGroupState(
                feedback = AsyncActionFeedback.Running("New mod…"),
                scopeKey = "mod:new",
            ),
            coordinator.moderationState.value,
        )

        newCallGate.complete(VoiceActionResult.Success)
        newModGate.complete(VoiceActionResult.Success)
        newCallJob?.join()
        newModJob?.join()
        assertFalse(coordinator.isBusy(VoiceActionGroup.MODERATION))
        assertEquals(
            VoiceActionGroupState(feedback = AsyncActionFeedback.Idle, scopeKey = "mod:new"),
            coordinator.moderationState.value,
        )
    }

    @Test
    fun formatVoiceFailureProducesLocalizedActionableMessages() {
        val ctx = RuntimeEnvironment.getApplication()
        val fallback = "Fallback failure"

        assertEquals(
            ctx.getString(R.string.voice_error_missing_call_capability),
            formatVoiceFailure(ctx, VoiceFailure.MissingCapability("ChatSessionRequest"), fallback, isCallAction = true),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_missing_moderation_capability),
            formatVoiceFailure(ctx, VoiceFailure.MissingCapability("SpatialVoiceModerationRequest"), fallback),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_missing_voice_capability),
            formatVoiceFailure(ctx, VoiceFailure.MissingCapability("ProvisionVoiceAccountRequest"), fallback),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_signaling_http, 502),
            formatVoiceFailure(ctx, VoiceFailure.SignalingError(httpCode = 502), fallback),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_signaling_network),
            formatVoiceFailure(ctx, VoiceFailure.SignalingError(detail = "timeout"), fallback),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_no_active_call),
            formatVoiceFailure(ctx, VoiceFailure.NoActiveSession(), fallback, isCallAction = true),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_no_active_session),
            formatVoiceFailure(ctx, VoiceFailure.NoActiveSession(), fallback, isCallAction = false),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_missing_engine),
            formatVoiceFailure(ctx, VoiceFailure.MissingVoiceEngine(), fallback),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_listen_only_fallback),
            formatVoiceFailure(ctx, VoiceFailure.ListenOnlyFallback(), fallback),
        )
        assertEquals(
            ctx.getString(R.string.voice_error_rlva_restricted),
            formatVoiceFailure(ctx, VoiceFailure.RlvaRestricted(), fallback, isCallAction = true),
        )
    }
}
