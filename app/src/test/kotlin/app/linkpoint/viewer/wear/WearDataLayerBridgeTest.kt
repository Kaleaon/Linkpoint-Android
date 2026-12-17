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
            onTeleportHome = { teleportHomeCount++ },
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
            onTeleportHome = { teleportHomeCount++ },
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
            onTeleportHome = { teleportHomeCount++ },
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
            onTeleportHome = { teleportHomeCount++ },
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
            onTeleportHome = { teleportHomeCount++ },
            onForceWearSync = { _, snap -> forcedSyncs += snap },
        )
        assertFalse(result.executed)
        assertEquals(0, teleportHomeCount)
        assertEquals(SessionPresenceSnapshot.OFFLINE, result.publishedSnapshot)
        assertEquals(listOf(SessionPresenceSnapshot.OFFLINE), forcedSyncs)
    }
}
