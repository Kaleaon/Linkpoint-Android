package app.linkpoint.viewer

import android.app.NotificationManager
import android.media.AudioManager
import android.os.Build
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.audio.SystemAudioPolicyGate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

@OptIn(ExperimentalCoroutinesApi::class)
class DndPresenceSyncControllerTest {

    private class FakeObserverHandle : SystemAudioPolicyGate.AndroidPolicyBridge.ObserverHandle {
        private var onPolicyChanged: (() -> Unit)? = null

        override fun register(
            onPolicyChanged: () -> Unit,
            onAudioModeChanged: (Int) -> Unit,
        ) {
            this.onPolicyChanged = onPolicyChanged
        }

        override fun unregister() {
            onPolicyChanged = null
        }

        fun firePolicyChanged() {
            onPolicyChanged?.invoke()
        }
    }

    @Test
    fun systemAudioPolicyGateExposesReactiveDoNotDisturbStateFlow() {
        var filter = NotificationManager.INTERRUPTION_FILTER_ALL
        val observerHandle = FakeObserverHandle()
        val directExecutor = Executor { runnable -> runnable.run() }
        val bridge = SystemAudioPolicyGate.AndroidPolicyBridge(
            audioModeProvider = { AudioManager.MODE_NORMAL },
            ringerModeProvider = { AudioManager.RINGER_MODE_NORMAL },
            interruptionFilterProvider = { filter },
            soundEffectsEnabledProvider = { true },
            clockMs = { 1_000L },
            refreshExecutor = directExecutor,
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            observerHandle = observerHandle,
            testMarker = Unit,
        )
        val gate = SystemAudioPolicyGate(bridge)

        assertFalse(gate.isDoNotDisturbActive.value)

        gate.startObserving()
        gate.warmUpAsync()
        assertFalse(gate.isDoNotDisturbActive.value)

        filter = NotificationManager.INTERRUPTION_FILTER_PRIORITY
        observerHandle.firePolicyChanged()
        assertTrue(gate.isDoNotDisturbActive.value)

        filter = NotificationManager.INTERRUPTION_FILTER_NONE
        observerHandle.firePolicyChanged()
        assertTrue(gate.isDoNotDisturbActive.value)

        filter = NotificationManager.INTERRUPTION_FILTER_ALARMS
        observerHandle.firePolicyChanged()
        assertTrue(gate.isDoNotDisturbActive.value)

        filter = NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        observerHandle.firePolicyChanged()
        assertFalse(gate.isDoNotDisturbActive.value)

        filter = NotificationManager.INTERRUPTION_FILTER_ALL
        observerHandle.firePolicyChanged()
        assertFalse(gate.isDoNotDisturbActive.value)

        gate.stopObserving()
    }

    @Test
    fun dndSyncDisabledNeverChangesPresence() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(false)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
        )
        controller.start()
        runCurrent()

        osDnd.value = true
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(PresenceStatus.ONLINE, status)
        assertTrue(transitions.isEmpty())
        assertFalse(controller.busySetByOsDndSync.value)
    }

    @Test
    fun dndSyncEnabledDebounces500MsAndRestoresOnlineOnClear() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()
        assertTrue(transitions.isEmpty())

        // Turn OS DND on: must wait full 500 ms before applying Busy
        osDnd.value = true
        advanceTimeBy(499L)
        runCurrent()
        assertEquals(PresenceStatus.ONLINE, status)
        assertTrue(transitions.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)
        assertTrue(controller.busySetByOsDndSync.value)

        // Turn OS DND off: must wait full 500 ms before restoring Online
        osDnd.value = false
        advanceTimeBy(499L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(PresenceStatus.ONLINE, status)
        assertEquals(listOf(PresenceStatus.BUSY, PresenceStatus.ONLINE), transitions)
        assertFalse(controller.busySetByOsDndSync.value)
    }

    @Test
    fun rapidDndTogglesWithinDebounceWindowEmitZeroTransitions() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()

        // Rapid flicker: false -> true -> false -> true -> false within 400 ms
        osDnd.value = true
        advanceTimeBy(100L)
        runCurrent()
        osDnd.value = false
        advanceTimeBy(100L)
        runCurrent()
        osDnd.value = true
        advanceTimeBy(100L)
        runCurrent()
        osDnd.value = false
        advanceTimeBy(1_000L)
        runCurrent()

        assertEquals(PresenceStatus.ONLINE, status)
        assertTrue(transitions.isEmpty())
    }

    @Test
    fun manualBusyBeforeDndIsPreservedWhenDndEnds() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        var status = PresenceStatus.BUSY
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()

        osDnd.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertFalse(controller.busySetByOsDndSync.value)
        assertTrue(transitions.isEmpty())

        osDnd.value = false
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertTrue(transitions.isEmpty())
    }

    @Test
    fun manualAwayBeforeDndIsNeitherOverwrittenNorResetWhenDndEnds() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        var status = PresenceStatus.AWAY
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            isAutoAwayActive = { false },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()

        osDnd.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.AWAY, status)
        assertFalse(controller.busySetByOsDndSync.value)

        osDnd.value = false
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.AWAY, status)
        assertTrue(transitions.isEmpty())
    }

    @Test
    fun manualBusyOrAwayDuringDndOverridesSyncAndIsPreservedOnDndClear() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()

        // OS DND sets Busy
        osDnd.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertTrue(controller.busySetByOsDndSync.value)

        // User explicitly selects Busy manually during DND
        controller.onManualPresenceSelected(PresenceStatus.BUSY)
        assertFalse(controller.busySetByOsDndSync.value)

        // OS DND ends: manual Busy must remain intact
        osDnd.value = false
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)

        // Reset to Online, enter OS DND Busy again, then manually select Away during DND
        status = PresenceStatus.ONLINE
        osDnd.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertTrue(controller.busySetByOsDndSync.value)

        status = PresenceStatus.AWAY
        controller.onManualPresenceSelected(PresenceStatus.AWAY)
        assertFalse(controller.busySetByOsDndSync.value)

        osDnd.value = false
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.AWAY, status)
    }

    @Test
    fun autoAwayTransitionsToBusyOnDndAndRestoresOnlineWhenSyncDisabled() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        var status = PresenceStatus.AWAY
        var autoAway = true
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            isAutoAwayActive = { autoAway },
            onApplyOsDndPresence = { next ->
                status = next
                autoAway = false
                transitions += next
            },
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()

        osDnd.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertTrue(controller.busySetByOsDndSync.value)

        // Disabling sync while Busy was set by OS DND restores Online
        syncEnabled.value = false
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.ONLINE, status)
        assertFalse(controller.busySetByOsDndSync.value)
        assertEquals(listOf(PresenceStatus.BUSY, PresenceStatus.ONLINE), transitions)
    }

    @Test
    fun loginWithActiveOsDndSkipsOfflineUpdateAndAppliesBusyOnceConnected() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(true)
        val syncEnabled = MutableStateFlow(true)
        val connected = MutableStateFlow(false)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
            isSessionConnected = connected,
        )
        controller.start()
        advanceTimeBy(1_000L)
        runCurrent()

        // While disconnected, no presence transition is applied and ownership is not claimed.
        assertEquals(PresenceStatus.ONLINE, status)
        assertTrue(transitions.isEmpty())
        assertFalse(controller.busySetByOsDndSync.value)

        // Login succeeds -> session becomes connected, debounces 500 ms, then applies Busy.
        connected.value = true
        advanceTimeBy(499L)
        runCurrent()
        assertEquals(PresenceStatus.ONLINE, status)
        assertTrue(transitions.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)
        assertTrue(controller.busySetByOsDndSync.value)
    }

    @Test
    fun logoutAndReLoginWhileOsDndRemainsActiveReappliesBusy() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(true)
        val syncEnabled = MutableStateFlow(true)
        val connected = MutableStateFlow(true)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
            isSessionConnected = connected,
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)
        assertTrue(controller.busySetByOsDndSync.value)

        // Explicit logout resets session presence to ONLINE and disconnects.
        connected.value = false
        status = PresenceStatus.ONLINE
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.ONLINE, status)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)

        // Fresh re-login with OS DND still active reconciles back to BUSY.
        connected.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertEquals(listOf(PresenceStatus.BUSY, PresenceStatus.BUSY), transitions)
        assertTrue(controller.busySetByOsDndSync.value)
    }

    @Test
    fun reconnectRestoresOnlineWhenOsDndEndedOfflineAndAvoidsDuplicateBusyWhenStillActive() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(true)
        val syncEnabled = MutableStateFlow(true)
        val connected = MutableStateFlow(true)
        var status = PresenceStatus.ONLINE
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
            isSessionConnected = connected,
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertTrue(controller.busySetByOsDndSync.value)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)

        // 1. Transient disconnect while OS DND stays ON; reconnect restores BUSY snapshot.
        connected.value = false
        status = PresenceStatus.ONLINE
        advanceTimeBy(600L)
        runCurrent()
        assertTrue(controller.busySetByOsDndSync.value)

        status = PresenceStatus.BUSY // restored from reconnect snapshot before CONNECTED
        connected.value = true
        advanceTimeBy(600L)
        runCurrent()
        // No duplicate BUSY transition emitted, and OS DND ownership stays intact.
        assertEquals(PresenceStatus.BUSY, status)
        assertTrue(controller.busySetByOsDndSync.value)
        assertEquals(listOf(PresenceStatus.BUSY), transitions)

        // 2. Transient disconnect; OS DND turns OFF while offline; reconnect restores BUSY snapshot.
        connected.value = false
        status = PresenceStatus.ONLINE
        advanceTimeBy(200L)
        runCurrent()
        osDnd.value = false
        advanceTimeBy(600L)
        runCurrent()
        assertTrue(controller.busySetByOsDndSync.value)

        status = PresenceStatus.BUSY // restored from reconnect snapshot before CONNECTED
        connected.value = true
        advanceTimeBy(600L)
        runCurrent()
        // Reconciles to ONLINE because OS DND turned off while disconnected.
        assertEquals(PresenceStatus.ONLINE, status)
        assertFalse(controller.busySetByOsDndSync.value)
        assertEquals(listOf(PresenceStatus.BUSY, PresenceStatus.ONLINE), transitions)
    }

    @Test
    fun reconnectPreservesManualBusySnapshotWhenOsDndTogglesOffline() = runTest(StandardTestDispatcher()) {
        val osDnd = MutableStateFlow(false)
        val syncEnabled = MutableStateFlow(true)
        val connected = MutableStateFlow(true)
        var status = PresenceStatus.BUSY
        val transitions = mutableListOf<PresenceStatus>()

        val controller = DndPresenceSyncController(
            scope = backgroundScope,
            osDndActive = osDnd,
            syncEnabled = syncEnabled,
            currentStatus = { status },
            onApplyOsDndPresence = { next ->
                status = next
                transitions += next
            },
            isSessionConnected = connected,
        )
        controller.start()
        advanceTimeBy(600L)
        runCurrent()
        assertFalse(controller.busySetByOsDndSync.value)

        // Transient disconnect while manual BUSY is active; OS DND turns ON then OFF offline.
        connected.value = false
        status = PresenceStatus.ONLINE
        advanceTimeBy(200L)
        runCurrent()
        osDnd.value = true
        advanceTimeBy(600L)
        runCurrent()
        osDnd.value = false
        advanceTimeBy(600L)
        runCurrent()

        // Reconnect restores manual BUSY snapshot.
        status = PresenceStatus.BUSY
        connected.value = true
        advanceTimeBy(600L)
        runCurrent()
        assertEquals(PresenceStatus.BUSY, status)
        assertFalse(controller.busySetByOsDndSync.value)
        assertTrue(transitions.isEmpty())
    }
}
