package app.linkpoint.viewer.wear

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerService
import com.google.android.gms.wearable.DataMap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WearDataLayerBridgeTest {
    private class InMemorySharedPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(values)

        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = values[key] as? MutableSet<String> ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = EditorImpl()

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toMutableSet()
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }

            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) values.clear()
                for ((k, v) in pending) {
                    if (v == null) values.remove(k) else values[k] = v
                }
            }
        }
    }

    private class StubContext(
        val prefs: SharedPreferences = InMemorySharedPreferences(),
    ) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    private lateinit var context: StubContext

    @Before
    fun setUp() {
        context = StubContext()
        SessionPresenceStore.resetForTesting()
        SessionPresenceStore.widgetRefreshDispatcher = { _, _ -> }
        SessionPresenceStore.tileRefreshDispatcher = { _, _ -> }
        SessionPresenceStore.wearSyncDispatcher = { _, _ -> }
        WearPresencePublisher.resetForTesting()
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @After
    fun tearDown() {
        SessionPresenceStore.resetForTesting()
        WearPresencePublisher.resetForTesting()
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @Test
    fun `codec round-trips connected snapshot through DataMap`() {
        val original = SessionPresenceSnapshot(
            connected = true,
            regionName = "  Morris  ",
            onlineFriendsCount = 9,
            unreadImCount = 4,
            voiceActive = true,
            voiceMuted = true,
            presenceStatus = PresenceStatus.AWAY,
        )

        val dataMap = SessionPresenceDataMapCodec.toDataMap(original, updatedAtMs = 99_000L)
        assertEquals(99_000L, dataMap.getLong(WearPresenceKeys.UPDATED_AT_MS))

        val decoded = SessionPresenceDataMapCodec.fromDataMap(dataMap)
        assertTrue(decoded.connected)
        assertEquals("Morris", decoded.regionName)
        assertEquals(9, decoded.onlineFriendsCount)
        assertEquals(4, decoded.unreadImCount)
        assertTrue(decoded.voiceActive)
        assertTrue(decoded.voiceMuted)
        assertEquals(PresenceStatus.AWAY, decoded.presenceStatus)
    }

    @Test
    fun `codec normalizes offline DataMap payload`() {
        val dataMap = DataMap().apply {
            putBoolean(WearPresenceKeys.CONNECTED, false)
            putString(WearPresenceKeys.REGION_NAME, "ShouldBeIgnored")
            putInt(WearPresenceKeys.ONLINE_FRIENDS_COUNT, 7)
            putInt(WearPresenceKeys.UNREAD_IM_COUNT, 2)
            putBoolean(WearPresenceKeys.VOICE_ACTIVE, true)
            putBoolean(WearPresenceKeys.VOICE_MUTED, true)
            putString(WearPresenceKeys.PRESENCE_STATUS, PresenceStatus.BUSY.name)
        }

        val decoded = SessionPresenceDataMapCodec.fromDataMap(dataMap)
        assertEquals(SessionPresenceSnapshot.OFFLINE, decoded)
        assertNull(decoded.regionName)
    }

    @Test
    fun `publisher degrades cleanly when Play Services Wearable is unavailable`() {
        val published = mutableListOf<Pair<String, DataMap>>()
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { false }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            published += path to map
        }

        val snapshot = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 2)
        assertFalse(WearPresencePublisher.publish(context, snapshot))
        assertTrue(published.isEmpty())
    }

    @Test
    fun `publisher throttles rapid friend-count churn but immediately emits priority changes`() {
        var now = 10_000L
        val published = mutableListOf<SessionPresenceSnapshot>()
        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map)
        }

        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 0,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        assertTrue(WearPresencePublisher.publish(context, initial))
        assertEquals(1, published.size)

        // Rapid friend-count churn within 1.5s throttle window is deferred.
        now += 400L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(onlineFriendsCount = 4)))
        assertEquals(1, published.size)

        // Voice mute toggle is a priority change and emits immediately.
        now += 200L
        val muted = initial.copy(onlineFriendsCount = 4, voiceMuted = true)
        assertTrue(WearPresencePublisher.publish(context, muted))
        assertEquals(2, published.size)
        assertTrue(published.last().voiceMuted)

        // Friend-count churn after window elapses flushes cleanly.
        now += 500L
        assertFalse(WearPresencePublisher.publish(context, muted.copy(onlineFriendsCount = 5)))
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        assertTrue(WearPresencePublisher.flushPending(context))
        assertEquals(3, published.size)
        assertEquals(5, published.last().onlineFriendsCount)
    }

    @Test
    fun `publisher schedules trailing flush so deferred non-priority updates are eventually delivered`() {
        var now = 20_000L
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()
        val scheduledTasks = mutableListOf<Pair<Long, () -> Unit>>()
        var cancelledCount = 0

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduledTasks += delayMs to task
            { cancelledCount++ }
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 2,
        )
        assertTrue(WearPresencePublisher.publish(context, initial))
        assertEquals(1, published.size)
        assertTrue(published.last().second) // initial publish is urgent
        assertTrue(scheduledTasks.isEmpty())

        // Non-priority friend-count and read-IM update within 1.5s throttle window schedules a trailing flush.
        now += 400L
        val deferred = initial.copy(onlineFriendsCount = 6, unreadImCount = 0)
        assertFalse(WearPresencePublisher.publish(context, deferred))
        assertEquals(1, published.size)
        assertEquals(1, scheduledTasks.size)
        assertEquals(WearPresencePublisher.WEAR_MIN_INTERVAL_MS - 400L, scheduledTasks.single().first)

        // Advance clock past throttle window and run scheduled trailing flush task.
        now += scheduledTasks.single().first
        scheduledTasks.single().second.invoke()

        assertEquals(2, published.size)
        assertEquals(deferred, published.last().first)
        assertFalse(published.last().second) // trailing flush is non-urgent
        assertEquals(1, cancelledCount)
    }

    @Test
    fun `publisher forceImmediate bypasses deduplication for identical snapshots and computes urgent flag`() {
        var now = 30_000L
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        val snapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Morris",
            onlineFriendsCount = 5,
            unreadImCount = 1,
        )
        assertTrue(WearPresencePublisher.publish(context, snapshot))
        assertEquals(1, published.size)
        assertTrue(published.last().second) // initial publish is urgent

        // Identical snapshot without forceImmediate is deduplicated.
        now += 100L
        assertFalse(WearPresencePublisher.publish(context, snapshot, forceImmediate = false))
        assertEquals(1, published.size)

        // Identical snapshot WITH forceImmediate (e.g., WearCommand.RequestSync) is re-dispatched as urgent.
        now += 100L
        assertTrue(WearPresencePublisher.publish(context, snapshot, forceImmediate = true))
        assertEquals(2, published.size)
        assertEquals(snapshot, published.last().first)
        assertTrue(published.last().second)

        // Non-priority update after throttle window elapses is emitted with urgent = false.
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        val friendsChanged = snapshot.copy(onlineFriendsCount = 6)
        assertTrue(WearPresencePublisher.publish(context, friendsChanged, forceImmediate = false))
        assertEquals(3, published.size)
        assertEquals(friendsChanged, published.last().first)
        assertFalse(published.last().second)

        // Priority update (region change) is emitted immediately with urgent = true.
        now += 100L
        val regionChanged = friendsChanged.copy(regionName = "Ahern")
        assertTrue(WearPresencePublisher.publish(context, regionChanged, forceImmediate = false))
        assertEquals(4, published.size)
        assertEquals(regionChanged, published.last().first)
        assertTrue(published.last().second)
    }

    @Test
    fun `command coordinator dispatches voice mute, away, set presence, and teleport home`() {
        val syncedSnapshots = mutableListOf<SessionPresenceSnapshot>()
        SessionPresenceStore.wearSyncDispatcher = { _, snap -> syncedSnapshots += snap }

        val connectedVoice = SessionPresenceSnapshot(
            connected = true,
            regionName = "Help Island",
            onlineFriendsCount = 6,
            unreadImCount = 1,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        ViewerService.isRunning = true
        val _ = SessionPresenceStore.publish(context, connectedVoice, forceImmediate = true)
        syncedSnapshots.clear()

        var muted = false
        var currentPresence = PresenceStatus.ONLINE
        var teleportHomeCount = 0

        val muteResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.ToggleVoiceMute,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = { muted = !muted },
            readMutedAfterToggle = { muted },
            onSetPresenceStatus = { currentPresence = it },
            onTeleportHome = {
                teleportHomeCount++
                true
            },
            onForceWearSync = { _, snap -> syncedSnapshots += snap },
        )
        assertTrue(muteResult.executed)
        assertTrue(muted)
        assertTrue(muteResult.publishedSnapshot.voiceMuted)
        assertTrue(syncedSnapshots.last().voiceMuted)

        val awayResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.ToggleAway,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = { muted = !muted },
            readMutedAfterToggle = { muted },
            onSetPresenceStatus = { currentPresence = it },
            onTeleportHome = {
                teleportHomeCount++
                true
            },
            onForceWearSync = { _, snap -> syncedSnapshots += snap },
        )
        assertTrue(awayResult.executed)
        assertEquals(PresenceStatus.AWAY, currentPresence)
        assertEquals(PresenceStatus.AWAY, awayResult.publishedSnapshot.presenceStatus)

        val busyResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.SetPresence(PresenceStatus.BUSY),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = { muted = !muted },
            readMutedAfterToggle = { muted },
            onSetPresenceStatus = { currentPresence = it },
            onTeleportHome = {
                teleportHomeCount++
                true
            },
            onForceWearSync = { _, snap -> syncedSnapshots += snap },
        )
        assertTrue(busyResult.executed)
        assertEquals(PresenceStatus.BUSY, currentPresence)
        assertEquals(PresenceStatus.BUSY, busyResult.publishedSnapshot.presenceStatus)

        val tpResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.TeleportHome,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = { muted = !muted },
            readMutedAfterToggle = { muted },
            onSetPresenceStatus = { currentPresence = it },
            onTeleportHome = {
                teleportHomeCount++
                true
            },
            onForceWearSync = { _, snap -> syncedSnapshots += snap },
        )
        assertTrue(tpResult.executed)
        assertEquals(1, teleportHomeCount)
    }

    @Test
    fun `command coordinator blocks actions and syncs offline when disconnected`() {
        val forcedSyncs = mutableListOf<SessionPresenceSnapshot>()
        var teleportHomeCount = 0

        val result = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.TeleportHome,
            isServiceRunning = false,
            hostAvailable = false,
            isSessionConnected = false,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = {
                teleportHomeCount++
                true
            },
            onForceWearSync = { _, snap -> forcedSyncs += snap },
        )
        assertFalse(result.executed)
        assertEquals(0, teleportHomeCount)
        assertEquals(SessionPresenceSnapshot.OFFLINE, result.publishedSnapshot)
        assertEquals(listOf(SessionPresenceSnapshot.OFFLINE), forcedSyncs)
    }

    @Test
    fun `command coordinator handles TOCTOU disconnect exception during teleportHome gracefully`() {
        val forcedSyncs = mutableListOf<SessionPresenceSnapshot>()
        ViewerService.isRunning = true
        val connected = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 2)
        val _ = SessionPresenceStore.publish(context, connected, forceImmediate = true)

        val result = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.TeleportHome,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { throw IllegalStateException("Session disconnected") },
            onForceWearSync = { _, snap -> forcedSyncs += snap },
        )
        assertFalse(result.executed)
        assertEquals(SessionPresenceSnapshot.OFFLINE, result.publishedSnapshot)
        assertEquals(listOf(SessionPresenceSnapshot.OFFLINE), forcedSyncs)
        assertEquals(SessionPresenceSnapshot.OFFLINE, SessionPresenceStore.read(context))
    }

    @Test
    fun `publisher suppresses DataClient IPCs and trailing flushes when no watch is connected`() {
        var now = 40_000L
        var probeCount = 0
        var scheduledFlushCount = 0
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.peerNodeProbe = WearablePeerNodeProbe { _, onResult ->
            probeCount++
            onResult(false)
        }
        WearPresencePublisher.trailingFlushScheduler = { _, _ ->
            scheduledFlushCount++
            {}
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, map, urgent ->
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        val initial = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 3)
        assertFalse(WearPresencePublisher.publish(context, initial))
        now += 400L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(onlineFriendsCount = 4)))
        assertFalse(WearPresencePublisher.flushPending(context, force = true))

        assertEquals(1, probeCount)
        assertEquals(0, scheduledFlushCount)
        assertTrue(published.isEmpty())
    }

    @Test
    fun `publisher caches negative probe results until TTL expires`() {
        var now = 50_000L
        var probeCount = 0
        val pendingProbeCallbacks = mutableListOf<(Boolean) -> Unit>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.peerNodeProbe = WearablePeerNodeProbe { _, onResult ->
            probeCount++
            pendingProbeCallbacks += onResult
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, _, _ -> }

        val snapshot = SessionPresenceSnapshot(connected = true, regionName = "Morris", onlineFriendsCount = 2)

        // First publish launches a single async probe; repeated publishes while in-flight do not re-probe.
        assertFalse(WearPresencePublisher.publish(context, snapshot))
        assertFalse(WearPresencePublisher.publish(context, snapshot.copy(onlineFriendsCount = 3)))
        assertEquals(1, probeCount)

        // Probe completes negatively and populates the 5-minute negative cache.
        pendingProbeCallbacks.removeAt(0).invoke(false)

        // Repeated publishes before TTL expiry reuse the negative cache without probing GMS again.
        now += WearPresencePublisher.NEGATIVE_PROBE_CACHE_TTL_MS - 1L
        assertFalse(WearPresencePublisher.publish(context, snapshot.copy(onlineFriendsCount = 4)))
        assertEquals(1, probeCount)

        // Advancing past the TTL allows a fresh probe.
        now += 1L
        assertFalse(WearPresencePublisher.publish(context, snapshot.copy(onlineFriendsCount = 5)))
        assertEquals(2, probeCount)
    }

    @Test
    fun `async probe finding a connected watch immediately publishes effective snapshot`() {
        var now = 60_000L
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()
        val pendingProbeCallbacks = mutableListOf<(Boolean) -> Unit>()

        ViewerService.isRunning = true
        val effective = SessionPresenceSnapshot(
            connected = true,
            regionName = "Help Island",
            onlineFriendsCount = 7,
            unreadImCount = 2,
        )
        val _ = SessionPresenceStore.publish(context, effective, forceImmediate = true)

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.peerNodeProbe = WearablePeerNodeProbe { _, onResult ->
            pendingProbeCallbacks += onResult
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // Initial publish starts async probe and does not emit yet.
        assertFalse(WearPresencePublisher.publish(context, effective))
        assertTrue(published.isEmpty())
        assertEquals(1, pendingProbeCallbacks.size)

        // Probe completes with a connected watch -> immediately publishes SessionPresenceStore.readEffective.
        now += 50L
        pendingProbeCallbacks.removeAt(0).invoke(true)
        assertEquals(1, published.size)
        assertEquals(effective, published.single().first)
        assertTrue(published.single().second)

        // Subsequent updates publish directly without re-probing.
        now += 100L
        val regionChanged = effective.copy(regionName = "Ahern")
        assertTrue(WearPresencePublisher.publish(context, regionChanged))
        assertEquals(2, published.size)
        assertEquals(regionChanged, published.last().first)
        assertTrue(pendingProbeCallbacks.isEmpty())
    }

    @Test
    fun `watch connect forces sync and disconnect cancels pending flush and resets throttler`() {
        var now = 70_000L
        var cancelledCount = 0
        val scheduledTasks = mutableListOf<Pair<Long, () -> Unit>>()
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        ViewerService.isRunning = true
        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Morris",
            onlineFriendsCount = 3,
        )
        val _ = SessionPresenceStore.publish(context, initial, forceImmediate = true)

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.peerNodeProbe = WearablePeerNodeProbe { _, onResult -> onResult(false) }
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduledTasks += delayMs to task
            { cancelledCount++ }
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, map, urgent ->
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // Watch connects -> immediately forces sync of effective snapshot.
        WearPresencePublisher.onWatchConnectivityChanged(context, connected = true)
        assertEquals(1, published.size)
        assertEquals(initial, published.last().first)
        assertTrue(published.last().second)

        // Schedule a trailing flush for a non-priority friend-count update.
        now += 300L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(onlineFriendsCount = 4)))
        assertEquals(1, scheduledTasks.size)

        // Watch disconnects -> cancels scheduled flush, resets throttler, and blocks subsequent flushes.
        WearPresencePublisher.onWatchConnectivityChanged(context, connected = false)
        assertEquals(1, cancelledCount)

        // Even if the previously scheduled flush task executes late, it does not emit.
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        scheduledTasks.single().second.invoke()
        assertEquals(1, published.size)

        // Subsequent publish while disconnected is suppressed.
        assertFalse(WearPresencePublisher.publish(context, initial.copy(regionName = "Ahern")))
        assertEquals(1, published.size)

        // Reconnecting with the same snapshot forces a fresh sync because throttler was reset.
        WearPresencePublisher.onWatchConnectivityChanged(context, connected = true)
        assertEquals(2, published.size)
        assertEquals(initial, published.last().first)
    }

    @Test
    fun `request sync command wakes closed publisher and dispatches urgent snapshot`() {
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()
        ViewerService.isRunning = true
        val current = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 1,
        )
        val _ = SessionPresenceStore.publish(context, current, forceImmediate = true)

        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.peerNodeProbe = WearablePeerNodeProbe { _, onResult -> onResult(false) }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // Default closed state suppresses regular publish calls.
        assertFalse(WearPresencePublisher.publish(context, current))
        assertTrue(published.isEmpty())

        // Incoming WearCommand.RequestSync marks watch connected and pushes urgent snapshot.
        val result = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.RequestSync,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { false },
        )

        assertTrue(result.executed)
        assertEquals(current, result.publishedSnapshot)
        assertEquals(1, published.size)
        assertEquals(current, published.single().first)
        assertTrue(published.single().second)
    }

    @Test
    fun `constrained or battery saver policy widens throttle window and suppresses non-forced urgent flags`() {
        var now = 80_000L
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()
        val scheduledTasks = mutableListOf<Pair<Long, () -> Unit>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.deliveryPolicyProvider = WearableDeliveryPolicyProvider {
            WearableDeliveryPolicy(
                minIntervalMs = WearPresencePublisher.WEAR_CONSTRAINED_MIN_INTERVAL_MS,
                suppressUrgentForNonForced = true,
            )
        }
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduledTasks += delayMs to task
            {}
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
        )
        // Initial non-forced publish is emitted with urgent = false while constrained.
        assertTrue(WearPresencePublisher.publish(context, initial, forceImmediate = false))
        assertEquals(1, published.size)
        assertFalse(published.last().second)

        // Priority change (region change) is emitted immediately but still non-urgent while constrained.
        now += 200L
        val regionChanged = initial.copy(regionName = "Morris")
        assertTrue(WearPresencePublisher.publish(context, regionChanged, forceImmediate = false))
        assertEquals(2, published.size)
        assertFalse(published.last().second)

        // Non-priority friend-count update within 5s (even past 1.5s) is deferred for 5s - elapsed.
        now += 2_000L
        val friendsChanged = regionChanged.copy(onlineFriendsCount = 4)
        assertFalse(WearPresencePublisher.publish(context, friendsChanged, forceImmediate = false))
        assertEquals(2, published.size)
        assertEquals(1, scheduledTasks.size)
        assertEquals(
            WearPresencePublisher.WEAR_CONSTRAINED_MIN_INTERVAL_MS - 2_000L,
            scheduledTasks.single().first,
        )

        // Flushing before the 5s window elapses does not emit.
        now += 1_000L
        assertFalse(WearPresencePublisher.flushPending(context, force = false))
        assertEquals(2, published.size)

        // Flushing once the full 5s window has elapsed emits non-urgently.
        now += 2_000L
        assertTrue(WearPresencePublisher.flushPending(context, force = false))
        assertEquals(3, published.size)
        assertEquals(friendsChanged, published.last().first)
        assertFalse(published.last().second)

        // Explicit forceImmediate (e.g., watch command response) remains urgent even while constrained.
        now += 100L
        assertTrue(WearPresencePublisher.publish(context, friendsChanged, forceImmediate = true))
        assertEquals(4, published.size)
        assertTrue(published.last().second)
    }
}
