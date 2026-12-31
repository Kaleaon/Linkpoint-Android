package app.linkpoint.viewer.voice

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.voice.IceServerConfig
import app.linkpoint.core.voice.VoiceDataChannel
import app.linkpoint.core.voice.VoicePeerListener
import app.linkpoint.core.voice.VoiceProcessingSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class AndroidWebRtcVoiceEngineLifecycleTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
    }

    private class RecordingIdleScheduler : VoiceIdleScheduler {
        data class ScheduledTask(
            val delayMs: Long,
            val task: Runnable,
            val cancelled: AtomicBoolean = AtomicBoolean(false),
        )

        val scheduledTasks = CopyOnWriteArrayList<ScheduledTask>()

        override fun schedule(delayMs: Long, task: Runnable): VoiceIdleTaskHandle {
            val entry = ScheduledTask(delayMs = delayMs, task = task)
            scheduledTasks.add(entry)
            return VoiceIdleTaskHandle { entry.cancelled.set(true) }
        }

        fun fireLast() {
            val entry = scheduledTasks.last()
            if (!entry.cancelled.get()) {
                entry.task.run()
            }
        }

        fun fireUnchecked(index: Int) {
            scheduledTasks[index].task.run()
        }
    }

    private class FakeNativePeer(
        val id: Int,
        val processingProvider: () -> VoiceProcessingSettings,
        val remoteAudioTapEnabledProvider: () -> Boolean,
        val remoteAudioSinkProvider: () -> VoiceRemoteAudioSink?,
        private val events: MutableList<String>,
        private val onDuringPcDispose: () -> Unit,
        private val onClosed: () -> Unit,
    ) : NativeVoicePeerHandle {
        override var listener: VoicePeerListener? = null
        override val isEffectivelyUnmuted: Boolean
            get() = !closed.get()

        val closed = AtomicBoolean(false)
        val updatedSettings = mutableListOf<VoiceProcessingSettings>()

        override fun updateVoiceProcessing(settings: VoiceProcessingSettings) {
            updatedSettings += settings
        }

        override fun createDataChannel(label: String): VoiceDataChannel = throw UnsupportedOperationException("Not used in lifecycle test")

        override fun addMicrophoneTrack(): Boolean = true

        override fun updateIceServers(iceServers: List<IceServerConfig>) = Unit

        override suspend fun createOffer(iceRestart: Boolean): String = "v=0"

        override suspend fun setLocalDescription(sdp: String) = Unit

        override suspend fun setRemoteDescription(sdp: String) = Unit

        override fun setMicrophoneEnabled(enabled: Boolean) = Unit

        override fun resumeAudioFocus(): Boolean = true

        override fun restartIce() = Unit

        override fun isIceConnected(): Boolean = !closed.get()

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            try {
                events += "peer$id.pc.dispose:start"
                onDuringPcDispose()
                events += "peer$id.pc.dispose:end"
            } finally {
                onClosed()
            }
        }
    }

    private class FakeNativeStack(
        val id: Int,
        val initialProcessing: VoiceProcessingSettings,
        val initialSpeakerMuted: Boolean,
        private val events: MutableList<String>,
        private val onDuringPcDispose: () -> Unit,
    ) : NativeVoiceStackHandle {
        val speakerMuteCalls = mutableListOf<Boolean>()
        val appliedSettings = mutableListOf<VoiceProcessingSettings>()
        val peers = mutableListOf<FakeNativePeer>()
        var disposed = false
            private set

        override fun applyVoiceProcessing(settings: VoiceProcessingSettings): Boolean {
            appliedSettings += settings
            return true
        }

        override fun setSpeakerMute(muted: Boolean) {
            speakerMuteCalls += muted
        }

        override fun createPeerConnection(
            iceServers: List<IceServerConfig>,
            processingProvider: () -> VoiceProcessingSettings,
            audioLeaseManager: VoiceAudioLeaseManager,
            remoteAudioTapEnabledProvider: () -> Boolean,
            remoteAudioSinkProvider: () -> VoiceRemoteAudioSink?,
            onClosed: () -> Unit,
        ): NativeVoicePeerHandle {
            val peer = FakeNativePeer(
                id = peers.size + 1,
                processingProvider = processingProvider,
                remoteAudioTapEnabledProvider = remoteAudioTapEnabledProvider,
                remoteAudioSinkProvider = remoteAudioSinkProvider,
                events = events,
                onDuringPcDispose = onDuringPcDispose,
                onClosed = onClosed,
            )
            peers += peer
            return peer
        }

        override fun dispose() {
            disposed = true
            events += "stack$id.apm.release"
            events += "stack$id.factory.dispose"
            events += "stack$id.adm.release"
        }
    }

    private class FakeNativeStackProvider(
        private val events: MutableList<String> = mutableListOf(),
        var onDuringPcDispose: () -> Unit = {},
    ) : NativeVoiceStackProvider {
        val initializeCount = AtomicInteger(0)
        val createdStacks = mutableListOf<FakeNativeStack>()

        override fun initializeProcessOnce(appContext: Context) {
            val _ = initializeCount.incrementAndGet()
            events += "webrtc.initialize"
        }

        override fun createStack(
            appContext: Context,
            initialProcessing: VoiceProcessingSettings,
            initialSpeakerMuted: Boolean,
            onMicrophonePcm16Le: (ByteArray, Boolean) -> Unit,
        ): NativeVoiceStackHandle {
            val stack = FakeNativeStack(
                id = createdStacks.size + 1,
                initialProcessing = initialProcessing,
                initialSpeakerMuted = initialSpeakerMuted,
                events = events,
                onDuringPcDispose = { onDuringPcDispose() },
            )
            createdStacks += stack
            events += "stack${stack.id}.create"
            return stack
        }
    }

    private class FakeStandaloneMicCapture : StandaloneMicCheckCapture {
        var started = false
        var stopped = false

        override fun start(): Boolean {
            started = true
            return true
        }

        override fun stop() {
            stopped = true
        }
    }

    @Test
    fun peerCloseCompletesPcDisposeBeforeIdleTeardownOrDeferredTrimCanRun() {
        val events = mutableListOf<String>()
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider(events = events)
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )
        var idleDisposeResultDuringPcDispose: Boolean? = null
        provider.onDuringPcDispose = {
            // While pc.dispose() is in flight, idle disposal must be refused and trimMemory must defer.
            idleDisposeResultDuringPcDispose = engine.disposeIdleNativeStack()
            engine.trimMemory(MemoryTrimTier.AGGRESSIVE)
            assertTrue("Native stack must stay allocated during pc.dispose()", engine.hasAllocatedNativeStack)
            assertTrue("Deferred trim must be armed during pc.dispose()", engine.isDeferredTrimPending)
        }

        val peer = engine.createPeerConnection(emptyList())
        assertTrue(engine.hasAllocatedNativeStack)

        peer.close()

        assertEquals(false, idleDisposeResultDuringPcDispose)
        assertFalse(engine.hasAllocatedNativeStack)
        assertFalse(engine.isDeferredTrimPending)
        assertTrue(provider.createdStacks.single().disposed)
        val pcDisposeEndIndex = events.indexOf("peer1.pc.dispose:end")
        val stackApmReleaseIndex = events.indexOf("stack1.apm.release")
        assertTrue(
            "Expected stack disposal strictly after pc.dispose() finishes, got $events",
            pcDisposeEndIndex in 0 until stackApmReleaseIndex,
        )
    }

    @Test
    fun idleGraceTimerDisposesNativeStackAndUsesShorterWindowOnConstrainedDevices() {
        var currentTier = DeviceTier.STANDARD
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider()
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            deviceTierProvider = { currentTier },
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )

        // Standard tier schedules DEFAULT_IDLE_GRACE_MS.
        val peer1 = engine.createPeerConnection(emptyList())
        assertEquals(1, provider.createdStacks.size)
        peer1.close()
        assertTrue(engine.hasAllocatedNativeStack)
        assertTrue(engine.hasPendingIdleDisposal)
        assertEquals(1, scheduler.scheduledTasks.size)
        assertEquals(AndroidWebRtcVoiceEngine.DEFAULT_IDLE_GRACE_MS, scheduler.scheduledTasks[0].delayMs)

        scheduler.fireLast()
        assertFalse(engine.hasAllocatedNativeStack)
        assertFalse(engine.hasPendingIdleDisposal)
        assertTrue(provider.createdStacks[0].disposed)

        // Constrained tier schedules shorter CONSTRAINED_IDLE_GRACE_MS.
        currentTier = DeviceTier.CONSTRAINED
        val peer2 = engine.createPeerConnection(emptyList())
        assertEquals(2, provider.createdStacks.size)
        peer2.close()
        assertEquals(2, scheduler.scheduledTasks.size)
        assertEquals(AndroidWebRtcVoiceEngine.CONSTRAINED_IDLE_GRACE_MS, scheduler.scheduledTasks[1].delayMs)
        assertTrue(
            "Constrained grace window must be strictly shorter than standard",
            scheduler.scheduledTasks[1].delayMs < scheduler.scheduledTasks[0].delayMs,
        )

        scheduler.fireLast()
        assertFalse(engine.hasAllocatedNativeStack)
        assertTrue(provider.createdStacks[1].disposed)
    }

    @Test
    fun creatingNewPeerBeforeGraceTimerExpiresCancelsTimerAndReusesWarmFactory() {
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider()
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )

        val peer1 = engine.createPeerConnection(emptyList())
        peer1.close()
        assertEquals(1, scheduler.scheduledTasks.size)
        assertFalse(scheduler.scheduledTasks[0].cancelled.get())

        // Reconnect before grace timer expires: cancels timer and reuses existing stack.
        val peer2 = engine.createPeerConnection(emptyList())
        assertTrue(scheduler.scheduledTasks[0].cancelled.get())
        assertFalse(engine.hasPendingIdleDisposal)
        assertEquals(1, provider.createdStacks.size)
        assertFalse(provider.createdStacks[0].disposed)

        // Even if the stale timer callback runs after cancellation, it must be a no-op.
        scheduler.fireUnchecked(0)
        assertTrue(engine.hasAllocatedNativeStack)
        assertFalse(provider.createdStacks[0].disposed)

        peer2.close()
        assertEquals(2, scheduler.scheduledTasks.size)
    }

    @Test
    fun trimMemoryIgnoresModerateAndDisposesImmediatelyOnNormalAndAggressiveWhenIdle() {
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider()
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )

        // Leave voice -> grace timer scheduled.
        val peer1 = engine.createPeerConnection(emptyList())
        peer1.close()
        assertTrue(engine.hasAllocatedNativeStack)
        assertTrue(engine.hasPendingIdleDisposal)

        // MODERATE is ignored.
        engine.trimMemory(MemoryTrimTier.MODERATE)
        assertEquals(0L, engine.appliedTrimCount)
        assertTrue(engine.hasAllocatedNativeStack)
        assertTrue(engine.hasPendingIdleDisposal)
        assertFalse(scheduler.scheduledTasks[0].cancelled.get())

        // NORMAL cancels pending timer and disposes immediately.
        engine.trimMemory(MemoryTrimTier.NORMAL)
        assertEquals(1L, engine.appliedTrimCount)
        assertFalse(engine.hasAllocatedNativeStack)
        assertFalse(engine.hasPendingIdleDisposal)
        assertTrue(scheduler.scheduledTasks[0].cancelled.get())
        assertTrue(provider.createdStacks[0].disposed)

        // Rejoin, leave voice, then AGGRESSIVE cancels pending timer and disposes immediately.
        val peer2 = engine.createPeerConnection(emptyList())
        peer2.close()
        assertTrue(engine.hasAllocatedNativeStack)
        assertEquals(2, scheduler.scheduledTasks.size)

        engine.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertEquals(2L, engine.appliedTrimCount)
        assertFalse(engine.hasAllocatedNativeStack)
        assertFalse(engine.hasPendingIdleDisposal)
        assertTrue(scheduler.scheduledTasks[1].cancelled.get())
        assertTrue(provider.createdStacks[1].disposed)
    }

    @Test
    fun trimMemoryDuringActiveCallDefersDisposalUntilLastPeerCloses() {
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider()
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )

        val peer1 = engine.createPeerConnection(emptyList()) as FakeNativePeer
        val peer2 = engine.createPeerConnection(emptyList()) as FakeNativePeer
        assertEquals(1, provider.createdStacks.size)

        engine.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertTrue(engine.isDeferredTrimPending)
        assertTrue(engine.hasAllocatedNativeStack)
        assertFalse(peer1.closed.get())
        assertFalse(peer2.closed.get())
        assertFalse(provider.createdStacks[0].disposed)

        // Closing peer 1 while peer 2 is still active keeps stack warm and deferred flag armed.
        peer1.close()
        assertTrue(engine.hasAllocatedNativeStack)
        assertTrue(engine.isDeferredTrimPending)
        assertFalse(provider.createdStacks[0].disposed)
        assertTrue(scheduler.scheduledTasks.isEmpty())

        // Closing the last peer immediately disposes the stack without scheduling a grace timer.
        peer2.close()
        assertFalse(engine.hasAllocatedNativeStack)
        assertFalse(engine.isDeferredTrimPending)
        assertFalse(engine.hasPendingIdleDisposal)
        assertTrue(provider.createdStacks[0].disposed)
        assertTrue(scheduler.scheduledTasks.isEmpty())
    }

    @Test
    fun rejoinAfterTrimRebuildsStackOnceInitializedAndReappliesProcessingSpeakerMuteAndRemoteTap() {
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider()
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )
        val customSettings = VoiceProcessingSettings(
            echoCancellation = false,
            automaticGainControl = false,
            noiseSuppressionLevel = VoiceProcessingSettings.NS_VERY_HIGH,
            micGain = 1.5f,
        )
        val remoteSink = VoiceRemoteAudioSink { _, _, _, _, _, _ -> }
        engine.applyVoiceProcessing(customSettings)
        engine.setSpeakerMute(true)
        engine.setRemoteAudioTap(true, remoteSink)

        val peer1 = engine.createPeerConnection(emptyList()) as FakeNativePeer
        assertEquals(1, provider.initializeCount.get())
        assertEquals(1, provider.createdStacks.size)
        assertEquals(customSettings, provider.createdStacks[0].initialProcessing)
        assertTrue(provider.createdStacks[0].initialSpeakerMuted)
        assertTrue(peer1.remoteAudioTapEnabledProvider())
        assertSame(remoteSink, peer1.remoteAudioSinkProvider())

        peer1.close()
        engine.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertFalse(engine.hasAllocatedNativeStack)

        // Rejoin after trim: rebuilds stack without re-initializing WebRTC globally.
        val peer2 = engine.createPeerConnection(emptyList()) as FakeNativePeer
        assertEquals(1, provider.initializeCount.get())
        assertEquals(2, provider.createdStacks.size)
        assertEquals(customSettings, provider.createdStacks[1].initialProcessing)
        assertTrue(provider.createdStacks[1].initialSpeakerMuted)
        assertEquals(listOf(true), provider.createdStacks[1].speakerMuteCalls)
        assertTrue(peer2.remoteAudioTapEnabledProvider())
        assertSame(remoteSink, peer2.remoteAudioSinkProvider())

        peer2.close()
    }

    @Test
    fun standaloneMicCheckRemainsIndependentOfWebRtcFactoryAndSurvivesTrimMemory() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider()
        val captures = mutableListOf<FakeStandaloneMicCapture>()
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
            standaloneMicCaptureFactory = { FakeStandaloneMicCapture().also { captures += it } },
        )

        assertTrue(engine.startMicCheck())
        assertEquals(1, captures.size)
        assertTrue(captures[0].started)
        assertFalse(captures[0].stopped)
        assertEquals(0, provider.createdStacks.size)
        assertFalse(engine.hasAllocatedNativeStack)

        engine.trimMemory(MemoryTrimTier.AGGRESSIVE)
        assertFalse(
            "trimMemory must not stop standalone Mic Check capture",
            captures[0].stopped,
        )

        engine.stopMicCheck()
        assertTrue(captures[0].stopped)
    }

    @Test
    fun releaseClosesActivePeersCancelsTimerDisposesStackAndClearsRemoteTap() {
        val events = mutableListOf<String>()
        val scheduler = RecordingIdleScheduler()
        val provider = FakeNativeStackProvider(events = events)
        val engine = AndroidWebRtcVoiceEngine(
            context = app,
            idleScheduler = scheduler,
            nativeStackProvider = provider,
        )
        val sink = VoiceRemoteAudioSink { _, _, _, _, _, _ -> }
        engine.setRemoteAudioTap(true, sink)

        val peer = engine.createPeerConnection(emptyList()) as FakeNativePeer
        assertFalse(engine.isReleased)

        engine.release()

        assertTrue(engine.isReleased)
        assertTrue(peer.closed.get())
        assertFalse(engine.hasAllocatedNativeStack)
        assertFalse(engine.hasPendingIdleDisposal)
        assertTrue(provider.createdStacks.single().disposed)
        assertFalse(peer.remoteAudioTapEnabledProvider())
        assertEquals(null, peer.remoteAudioSinkProvider())
        assertTrue(
            "Expected peer disposal before stack disposal in release(), got $events",
            events.indexOf("peer1.pc.dispose:end") in 0 until events.indexOf("stack1.apm.release"),
        )
    }
}
