package app.linkpoint.viewer.wear

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.SessionActionResult
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.tools.ActiveGesture
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCameraCaptureState
import app.linkpoint.core.wear.WearCameraStatusSnapshot
import app.linkpoint.core.wear.WearColorVisionMode
import app.linkpoint.core.wear.WearCommand
import app.linkpoint.core.wear.WearDataLayerPaths
import app.linkpoint.core.wear.WearGestureItem
import app.linkpoint.core.wear.WearGesturesSnapshot
import app.linkpoint.core.wear.WearImPreview
import app.linkpoint.core.wear.WearImUnreadSnapshot
import app.linkpoint.core.wear.WearLocalChatMessage
import app.linkpoint.core.wear.WearLocalChatSnapshot
import app.linkpoint.core.wear.WearLocalChatType
import app.linkpoint.core.wear.WearNearbyAvatar
import app.linkpoint.core.wear.WearOfferKind
import app.linkpoint.core.wear.WearOffersSnapshot
import app.linkpoint.core.wear.WearOpaquePeerToken
import app.linkpoint.core.wear.WearOutfitSwitchState
import app.linkpoint.core.wear.WearOutfitsSnapshot
import app.linkpoint.core.wear.WearPendingOfferItem
import app.linkpoint.core.wear.WearPresenceKeys
import app.linkpoint.core.wear.WearQuickRoutineItem
import app.linkpoint.core.wear.WearRadarSnapshot
import app.linkpoint.core.wear.WearRoutineRunState
import app.linkpoint.core.wear.WearRoutinesSnapshot
import app.linkpoint.core.wear.WearSavedOutfitItem
import app.linkpoint.viewer.LocaleRefreshCoordinator
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.isWearConnectionTransition
import app.linkpoint.viewer.locale.AppLocaleController
import com.google.android.gms.wearable.DataMap
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.UUID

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
    fun `codec and publisher propagate highContrast and colorVisionMode into DataMap`() {
        val snapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
        )
        val encoded = SessionPresenceDataMapCodec.toDataMap(
            snapshot = snapshot,
            updatedAtMs = 12_345L,
            paletteKey = "amber",
            highContrast = true,
            colorVisionMode = WearColorVisionMode.PROTANOPIA,
        )
        assertTrue(encoded.getBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST))
        assertEquals(
            WearColorVisionMode.PROTANOPIA.storageKey,
            encoded.getString(WearPresenceKeys.KEY_COLOR_VISION_MODE),
        )

        val published = mutableListOf<DataMap>()
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.highContrastProvider = { true }
        WearPresencePublisher.colorVisionModeProvider = { WearColorVisionMode.TRITANOPIA }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            if (path == WearDataLayerPaths.PRESENCE_DATA_PATH) {
                published += map
            }
        }

        assertTrue(WearPresencePublisher.publish(context, snapshot))
        assertEquals(1, published.size)
        assertTrue(published.single().getBoolean(WearPresenceKeys.KEY_HIGH_CONTRAST))
        assertEquals(
            WearColorVisionMode.TRITANOPIA.storageKey,
            published.single().getString(WearPresenceKeys.KEY_COLOR_VISION_MODE),
        )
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
                SessionActionResult.Executed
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
                SessionActionResult.Executed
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
                SessionActionResult.Executed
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
                SessionActionResult.Executed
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
                SessionActionResult.Executed
            },
            onForceWearSync = { _, snap -> forcedSyncs += snap },
        )
        assertFalse(result.executed)
        assertEquals(0, teleportHomeCount)
        assertEquals(SessionPresenceSnapshot.OFFLINE, result.publishedSnapshot)
        assertEquals(listOf(SessionPresenceSnapshot.OFFLINE), forcedSyncs)
    }

    @Test
    fun `command coordinator preserves live presence when RLVa blocks teleportHome`() {
        val forcedSyncs = mutableListOf<SessionPresenceSnapshot>()
        ViewerService.isRunning = true
        val connected = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 2,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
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
            onTeleportHome = {
                SessionActionResult.BlockedByRlva(
                    reason = "Teleporting home is restricted by RLVa",
                    typedReason = SessionNoticeReason.RlvaTeleportHomeRestricted,
                )
            },
            onForceWearSync = { _, snap -> forcedSyncs += snap },
        )
        assertFalse(result.executed)
        assertEquals(connected, result.publishedSnapshot)
        assertEquals(listOf(connected), forcedSyncs)
        assertEquals(connected, SessionPresenceStore.read(context))
    }

    @Test
    fun `command coordinator preserves live presence when connected teleportHome is skipped`() {
        val forcedSyncs = mutableListOf<SessionPresenceSnapshot>()
        ViewerService.isRunning = true
        val connected = SessionPresenceSnapshot(connected = true, regionName = "Morris", onlineFriendsCount = 3)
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
            onTeleportHome = { SessionActionResult.Skipped("Teleport already in progress") },
            onForceWearSync = { _, snap -> forcedSyncs += snap },
        )
        assertFalse(result.executed)
        assertEquals(connected, result.publishedSnapshot)
        assertEquals(listOf(connected), forcedSyncs)
        assertEquals(connected, SessionPresenceStore.read(context))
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
    fun `publisher suppresses DataClient IPCs and trailing flushes when no watch is connected and reuses negative cache`() {
        var now = 100_000L
        var probeCount = 0
        var scheduledFlushCount = 0
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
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
        assertEquals(1, probeCount)
        assertTrue(published.isEmpty())
        assertEquals(0, scheduledFlushCount)

        // Repeated publishes (including priority and forced updates) reuse the negative cache without re-probing.
        now += 60_000L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(regionName = "Morris")))
        now += WearPresencePublisher.NEGATIVE_NODE_PROBE_TTL_MS - 61_000L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(voiceMuted = true), forceImmediate = true))
        assertEquals(1, probeCount)
        assertTrue(published.isEmpty())
        assertEquals(0, scheduledFlushCount)

        // Once the negative-cache TTL elapses, a fresh probe is issued.
        now += 1_000L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(onlineFriendsCount = 4)))
        assertEquals(2, probeCount)
        assertTrue(published.isEmpty())
        assertEquals(0, scheduledFlushCount)
    }

    @Test
    fun `publisher async node probe discovering connected watch immediately publishes latest effective snapshot`() {
        var now = 200_000L
        val probeCallbacks = mutableListOf<(Boolean) -> Unit>()
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        val activeSnapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 4,
            unreadImCount = 1,
        )
        ViewerService.isRunning = true
        val _ = SessionPresenceStore.publish(context, activeSnapshot, forceImmediate = true)

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            probeCallbacks += onResult
        }
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // First publish triggers an async probe and does not emit yet.
        assertFalse(WearPresencePublisher.publish(context, activeSnapshot))
        assertEquals(1, probeCallbacks.size)
        assertTrue(published.isEmpty())

        // Concurrent publish while probe is in flight does not fire a duplicate probe.
        now += 200L
        assertFalse(WearPresencePublisher.publish(context, activeSnapshot.copy(onlineFriendsCount = 5)))
        assertEquals(1, probeCallbacks.size)
        assertTrue(published.isEmpty())

        // Async probe discovers a watch -> immediately publishes latest effective snapshot.
        probeCallbacks.single().invoke(true)
        assertEquals(1, published.size)
        assertEquals(activeSnapshot, published.single().first)
        assertTrue(published.single().second)

        // Subsequent priority update publishes directly without re-probing.
        now += 300L
        val regionChanged = activeSnapshot.copy(regionName = "Morris")
        assertTrue(WearPresencePublisher.publish(context, regionChanged))
        assertEquals(1, probeCallbacks.size)
        assertEquals(2, published.size)
        assertEquals(regionChanged, published.last().first)
    }

    @Test
    fun `watch connect and disconnect capability transitions sync immediately and cancel trailing flushes`() {
        var now = 300_000L
        var probeCount = 0
        var cancelledCount = 0
        val scheduledTasks = mutableListOf<Pair<Long, () -> Unit>>()
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        val activeSnapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Help Island",
            onlineFriendsCount = 2,
        )
        ViewerService.isRunning = true
        val _ = SessionPresenceStore.publish(context, activeSnapshot, forceImmediate = true)

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            probeCount++
            onResult(false)
        }
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduledTasks += delayMs to task
            { cancelledCount++ }
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, map, urgent ->
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // Unrelated capability name is ignored.
        WearCommandCoordinator.onCompanionCapabilityChanged(
            context = context,
            capabilityName = "unrelated_capability",
            hasConnectedWatch = true,
        )
        assertTrue(published.isEmpty())

        // Companion capability connect triggers an immediate forced urgent sync.
        WearCommandCoordinator.onCompanionCapabilityChanged(
            context = context,
            capabilityName = WearPresencePublisher.WEAR_COMPANION_CAPABILITY,
            hasConnectedWatch = true,
        )
        assertEquals(1, published.size)
        assertEquals(activeSnapshot, published.last().first)
        assertTrue(published.last().second)

        // Schedule a trailing flush for a non-priority friend-count update.
        now += 300L
        assertFalse(WearPresencePublisher.publish(context, activeSnapshot.copy(onlineFriendsCount = 3)))
        assertEquals(1, scheduledTasks.size)
        assertEquals(0, cancelledCount)

        // Companion capability disconnect cancels pending flush, resets throttler, and suppresses further publishes.
        now += 100L
        WearCommandCoordinator.onCompanionCapabilityChanged(
            context = context,
            capabilityName = WearPresencePublisher.WEAR_COMPANION_CAPABILITY,
            hasConnectedWatch = false,
        )
        assertEquals(1, cancelledCount)

        // Running the stale trailing flush callback or publishing while disconnected is a no-op with zero probes.
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        scheduledTasks.single().second.invoke()
        assertFalse(WearPresencePublisher.publish(context, activeSnapshot.copy(regionName = "Morris")))
        assertEquals(1, published.size)
        assertEquals(0, probeCount)

        // Reconnecting immediately syncs again (throttler was reset on disconnect).
        WearCommandCoordinator.onCompanionCapabilityChanged(
            context = context,
            capabilityName = WearPresencePublisher.WEAR_COMPANION_CAPABILITY,
            hasConnectedWatch = true,
        )
        assertEquals(2, published.size)
        assertEquals(activeSnapshot, published.last().first)
        assertTrue(published.last().second)
    }

    @Test
    fun `WearCommand RequestSync wakes closed negative-cached publisher and dispatches urgent reply`() {
        var now = 400_000L
        var probeCount = 0
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()

        val activeSnapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Sandboxes",
            onlineFriendsCount = 7,
            unreadImCount = 2,
        )
        ViewerService.isRunning = true
        val _ = SessionPresenceStore.publish(context, activeSnapshot, forceImmediate = true)

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            probeCount++
            onResult(false)
        }
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, map, urgent ->
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // Populate the negative probe cache.
        assertFalse(WearPresencePublisher.publish(context, activeSnapshot))
        assertEquals(1, probeCount)
        assertTrue(published.isEmpty())

        // Incoming RequestSync from an older watch build wakes the publisher and replies immediately as urgent.
        now += 5_000L
        val result = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.RequestSync,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
        )
        assertTrue(result.executed)
        assertEquals(activeSnapshot, result.publishedSnapshot)
        assertEquals(1, published.size)
        assertEquals(activeSnapshot, published.single().first)
        assertTrue(published.single().second)
    }

    @Test
    fun `publisher suppresses urgent flag and widens throttle to 5s when constrained or in Battery Saver`() {
        var now = 500_000L
        val published = mutableListOf<Pair<SessionPresenceSnapshot, Boolean>>()
        val scheduledTasks = mutableListOf<Pair<Long, () -> Unit>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.powerPolicy = WearablePowerPolicy { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduledTasks += delayMs to task
            {}
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, map, urgent ->
            published += SessionPresenceDataMapCodec.fromDataMap(map) to urgent
        }

        // Initial non-forced publish succeeds but suppresses setUrgent().
        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
        )
        assertTrue(WearPresencePublisher.publish(context, initial, forceImmediate = false))
        assertEquals(1, published.size)
        assertFalse(published.last().second)

        // Priority change (region change) still emits immediately, but without setUrgent().
        now += 500L
        val regionChanged = initial.copy(regionName = "Morris")
        assertTrue(WearPresencePublisher.publish(context, regionChanged, forceImmediate = false))
        assertEquals(2, published.size)
        assertEquals(regionChanged, published.last().first)
        assertFalse(published.last().second)

        // Non-priority update after 1.5s (normal window) is still throttled under the 5s constrained window.
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        val friendUpdate = regionChanged.copy(onlineFriendsCount = 4)
        assertFalse(WearPresencePublisher.publish(context, friendUpdate, forceImmediate = false))
        assertEquals(2, published.size)
        assertEquals(1, scheduledTasks.size)
        assertEquals(
            WearPresencePublisher.CONSTRAINED_WEAR_MIN_INTERVAL_MS - WearPresencePublisher.WEAR_MIN_INTERVAL_MS,
            scheduledTasks.single().first,
        )

        // Still not due just before 5s elapses.
        now += scheduledTasks.single().first - 1L
        assertFalse(WearPresencePublisher.flushPending(context))
        assertEquals(2, published.size)

        // Flushes at 5s with urgent = false.
        now += 1L
        assertTrue(WearPresencePublisher.flushPending(context))
        assertEquals(3, published.size)
        assertEquals(friendUpdate, published.last().first)
        assertFalse(published.last().second)

        // Explicit forceImmediate = true stays urgent even while constrained / in Battery Saver.
        now += 100L
        assertTrue(WearPresencePublisher.publish(context, friendUpdate, forceImmediate = true))
        assertEquals(4, published.size)
        assertEquals(friendUpdate, published.last().first)
        assertTrue(published.last().second)
    }

    @Test
    fun `companion publisher gates on watch connection, deduplicates unchanged payloads, and widens constrained intervals`() {
        var now = 10_000L
        var constrained = false
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult -> onResult(false) }
        WearPresencePublisher.powerPolicy = WearablePowerPolicy { constrained }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        val imSnap = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "11111111-2222-3333-4444-555555555555",
                    peerName = "Alice",
                    lastMessagePreview = "Meet at Ahern?",
                    unreadCount = 2,
                    timestampMs = 1_000L,
                ),
            ),
        )
        val radarSnap = WearRadarSnapshot(
            connected = true,
            avatars = listOf(WearNearbyAvatar("av-1", "Bob", 12.5)),
            totalCount = 1,
        )

        // No watch connected -> no DataItems dispatched.
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, imSnap))
        assertFalse(WearCompanionPublisher.publishNearbyRadar(context, radarSnap))
        assertTrue(dispatched.isEmpty())

        // Mark watch connected -> publishes each path once with urgent = false for background lists.
        WearPresencePublisher.markWatchConnected()
        assertTrue(WearCompanionPublisher.publishUnreadIms(context, imSnap))
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, radarSnap))
        assertEquals(2, dispatched.size)
        assertEquals(WearDataLayerPaths.IM_UNREAD_DATA_PATH, dispatched[0].first)
        assertFalse(dispatched[0].third)
        assertEquals(WearDataLayerPaths.RADAR_NEARBY_DATA_PATH, dispatched[1].first)
        assertFalse(dispatched[1].third)

        // Unchanged payload is skipped even after throttle window elapses.
        now += 30_000L
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, imSnap.copy(updatedAtMs = now)))
        assertFalse(WearCompanionPublisher.publishNearbyRadar(context, radarSnap.copy(updatedAtMs = now)))
        assertEquals(2, dispatched.size)

        // Constrained / Battery Saver widens radar throttle from 4s to 12s.
        constrained = true
        val radarSnap2 = radarSnap.copy(avatars = listOf(WearNearbyAvatar("av-1", "Bob", 8.0)))
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, radarSnap2))
        assertEquals(3, dispatched.size)

        now += WearCompanionPublisher.RADAR_MIN_INTERVAL_MS
        val radarSnap3 = radarSnap.copy(avatars = listOf(WearNearbyAvatar("av-1", "Bob", 4.0)))
        assertFalse(WearCompanionPublisher.publishNearbyRadar(context, radarSnap3))

        now += WearCompanionPublisher.CONSTRAINED_RADAR_MIN_INTERVAL_MS
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, radarSnap3))
        assertEquals(4, dispatched.size)
        assertFalse(dispatched.last().third)

        // Camera status publishes immediately without throttle.
        val camSnap = WearCameraStatusSnapshot(state = WearCameraCaptureState.SAVED, fileName = "shot.jpg")
        assertTrue(WearCompanionPublisher.publishCameraStatus(context, camSnap))
        assertEquals(WearDataLayerPaths.CAMERA_STATUS_DATA_PATH, dispatched.last().first)
        assertEquals(
            camSnap.copy(updatedAtMs = now),
            WearCompanionDataMapCodec.cameraStatusFromDataMap(dispatched.last().second),
        )
    }

    @Test
    fun `command coordinator routes interactive commands when connected and rejects them when offline`() {
        val peerId = "11111111-2222-3333-4444-555555555555"
        val offlineSyncs = mutableListOf<SessionPresenceSnapshot>()
        var imReplies = 0
        var routinesStarted = 0
        var routinesStopped = 0
        var snapshotsCaptured = 0

        val interactiveCommands = listOf(
            WearCommand.SendImReply(peerId = peerId, message = "On my way", peerName = "Alice"),
            WearCommand.RunQuickRoutine("photo_studio"),
            WearCommand.StopQuickRoutine,
            WearCommand.CaptureSnapshot(countdownSeconds = 3),
        )

        // Disconnected: every interactive command is rejected with an offline sync.
        for (cmd in interactiveCommands) {
            val res = WearCommandCoordinator.execute(
                context = context,
                command = cmd,
                isServiceRunning = false,
                hostAvailable = false,
                isSessionConnected = false,
                onToggleVoiceMute = {},
                readMutedAfterToggle = { false },
                onSetPresenceStatus = {},
                onTeleportHome = { SessionActionResult.Skipped("unused") },
                onSendImReply = { _, _, _ ->
                    imReplies++
                    true
                },
                onRunQuickRoutine = {
                    routinesStarted++
                    true
                },
                onStopQuickRoutine = {
                    routinesStopped++
                    true
                },
                onCaptureSnapshot = {
                    snapshotsCaptured++
                    true
                },
                onForceWearSync = { _, snap -> offlineSyncs += snap },
                onForceCompanionSync = {},
            )
            assertFalse(res.executed)
            assertEquals(SessionPresenceSnapshot.OFFLINE, res.publishedSnapshot)
        }
        assertEquals(0, imReplies)
        assertEquals(0, routinesStarted)
        assertEquals(0, routinesStopped)
        assertEquals(0, snapshotsCaptured)
        assertEquals(interactiveCommands.size, offlineSyncs.size)

        // Connected: each interactive command invokes its phone handler.
        ViewerService.isRunning = true
        val connected = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 3)
        val _ = SessionPresenceStore.publish(context, connected, forceImmediate = true)

        var lastCountdown = -1
        var lastRoutineId: String? = null
        var lastImMessage: String? = null

        for (cmd in interactiveCommands) {
            val res = WearCommandCoordinator.execute(
                context = context,
                command = cmd,
                isServiceRunning = true,
                hostAvailable = true,
                isSessionConnected = true,
                onToggleVoiceMute = {},
                readMutedAfterToggle = { false },
                onSetPresenceStatus = {},
                onTeleportHome = { SessionActionResult.Executed },
                onSendImReply = { _, message, _ ->
                    imReplies++
                    lastImMessage = message
                    true
                },
                onRunQuickRoutine = { id ->
                    routinesStarted++
                    lastRoutineId = id
                    true
                },
                onStopQuickRoutine = {
                    routinesStopped++
                    true
                },
                onCaptureSnapshot = { seconds ->
                    snapshotsCaptured++
                    lastCountdown = seconds
                    true
                },
                onForceWearSync = { _, _ -> },
                onForceCompanionSync = {},
            )
            assertTrue(res.executed)
        }
        assertEquals(1, imReplies)
        assertEquals("On my way", lastImMessage)
        assertEquals(1, routinesStarted)
        assertEquals("photo_studio", lastRoutineId)
        assertEquals(1, routinesStopped)
        assertEquals(1, snapshotsCaptured)
        assertEquals(3, lastCountdown)
    }

    @Test
    fun `companion snapshot mapper builds bounded IM, radar, and routine snapshots`() {
        val peer = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val sessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = peer,
                fromName = "Alice",
                text = "Hey there!",
                sessionId = sessionId,
                outgoing = false,
                timestampMs = 5_000L,
                peerName = "Alice",
            ),
        )
        val ims = WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = chat,
            unreadImCounts = mapOf(sessionId to 2),
        )
        assertTrue(ims.connected)
        assertEquals(1, ims.threads.size)
        assertEquals("Alice", ims.threads.single().peerName)
        assertEquals(2, ims.threads.single().unreadCount)

        val radar = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = listOf(
                NearbyAvatar(peer, "Far", 10, 10, 20, 42.0),
                NearbyAvatar(sessionId, "Close", 10, 10, 20, 5.0),
            ),
        )
        assertEquals("Close", radar.avatars.first().displayName)
        assertEquals(2, radar.totalCount)

        val routines = WearCompanionSnapshotMapper.mapRoutines(
            connectionState = ConnectionState.CONNECTED,
            routines = BuiltInRoutines.ALL,
            status = QuickRoutineStatus.Running(
                routineId = "photo_studio",
                routineName = "Photo Studio",
                stepIndex = 1,
                totalSteps = 4,
                stepLabel = "Portrait Look",
                stepToolName = "set_cinematic_look",
            ),
        )
        assertEquals(WearRoutineRunState.RUNNING, routines.runState)
        assertEquals(2, routines.stepIndex)
        assertEquals(4, routines.totalSteps)
        assertEquals("Portrait Look", routines.statusMessage)
    }

    @Test
    fun `publisher includes stored AppLocaleController language tag in publish and flushPending DataMaps`() {
        var now = 600_000L
        val publishedMaps = mutableListOf<DataMap>()

        val _ = AppLocaleController.writeStoredTag(context, "ja")
        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            publishedMaps += map
        }

        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
        )
        assertTrue(WearPresencePublisher.publish(context, initial))
        assertEquals(1, publishedMaps.size)
        assertEquals("ja", publishedMaps.last().getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))

        // Defer a non-priority update, change stored tag before flushPending, and verify flushPending includes latest tag.
        now += 200L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(onlineFriendsCount = 4)))
        val _ = AppLocaleController.writeStoredTag(context, "de")
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        assertTrue(WearPresencePublisher.flushPending(context))
        assertEquals(2, publishedMaps.size)
        assertEquals("de", publishedMaps.last().getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))
    }

    @Test
    fun `LocaleRefreshCoordinator refresh immediately pushes updated and cleared language tags to Wear`() {
        var now = 700_000L
        val published = mutableListOf<Pair<DataMap, Boolean>>()

        ViewerService.isRunning = true
        val activeSnapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Morris",
            onlineFriendsCount = 2,
        )
        val _ = SessionPresenceStore.publish(context, activeSnapshot, forceImmediate = true)

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += map to urgent
        }

        val _ = AppLocaleController.writeStoredTag(context, "fr")
        LocaleRefreshCoordinator.refresh(context)
        assertEquals(1, published.size)
        assertEquals("fr", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))
        assertTrue(published.last().second)

        // Switching back to System default ("") must immediately push an empty tag to clear watch override.
        now += 100L
        val _ = AppLocaleController.writeStoredTag(context, "")
        LocaleRefreshCoordinator.refresh(context)
        assertEquals(2, published.size)
        assertEquals("", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))
        assertTrue(published.last().second)
    }

    @Test
    fun `resetForTesting restores active language tag lookup across publish flushPending and refresh`() {
        var now = 750_000L
        val published = mutableListOf<Pair<DataMap, Boolean>>()

        // Override languageTagProvider, then resetForTesting() to verify production default is restored.
        WearPresencePublisher.languageTagProvider = { "stale-override" }
        WearPresencePublisher.resetForTesting()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { _, _ -> {} }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            published += map to urgent
        }

        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 1,
        )
        val _ = AppLocaleController.writeStoredTag(context, "ja")
        assertTrue(WearPresencePublisher.publish(context, initial))
        assertEquals(1, published.size)
        assertEquals("ja", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))

        // Defer a non-priority update, clear locale to System default (""), and verify flushPending emits "".
        now += 200L
        assertFalse(WearPresencePublisher.publish(context, initial.copy(onlineFriendsCount = 2)))
        val _ = AppLocaleController.writeStoredTag(context, "")
        now += WearPresencePublisher.WEAR_MIN_INTERVAL_MS
        assertTrue(WearPresencePublisher.flushPending(context))
        assertEquals(2, published.size)
        assertEquals("", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))

        // Verify LocaleRefreshCoordinator.refresh emits active and cleared tags urgently after resetForTesting.
        ViewerService.isRunning = true
        val _ = SessionPresenceStore.publish(context, initial.copy(onlineFriendsCount = 2), forceImmediate = true)
        now += 100L
        val _ = AppLocaleController.writeStoredTag(context, "de")
        LocaleRefreshCoordinator.refresh(context)
        assertEquals(3, published.size)
        assertEquals("de", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))
        assertTrue(published.last().second)

        now += 100L
        val _ = AppLocaleController.writeStoredTag(context, "")
        LocaleRefreshCoordinator.refresh(context)
        assertEquals(4, published.size)
        assertEquals("", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))
        assertTrue(published.last().second)

        // Restricted/throwing context must fall back cleanly to "" without failing publish.
        val throwingContext = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this

            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = throw IllegalStateException("prefs unavailable")
        }
        now += 100L
        assertTrue(WearPresencePublisher.publish(throwingContext, initial, forceImmediate = true))
        assertEquals(5, published.size)
        assertEquals("", published.last().first.getString(WearPresenceKeys.KEY_APP_LANGUAGE_TAG))
    }

    @Test
    fun `snapshot mapper maps all PendingOffer variants and saved outfits accurately`() {
        val lureId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val invId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val groupOfferId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val senderId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val groupId = UUID.fromString("55555555-5555-5555-5555-555555555555")

        val offers = listOf(
            PendingOffer.Lure(id = lureId, fromName = "Alice", text = "Join me at Ahern!"),
            PendingOffer.InventoryOffer(
                id = invId,
                fromName = "Vendor Bot",
                text = "Gift Box",
                fromId = senderId,
                assetType = 6,
                isTaskOffer = true,
            ),
            PendingOffer.GroupInvitation(
                id = groupOfferId,
                fromName = "Bob",
                text = "Join Builders VIP",
                groupId = groupId,
                groupName = "Builders VIP",
                membershipFee = 150,
            ),
        )

        val mappedOffers = WearCompanionSnapshotMapper.mapPendingOffers(ConnectionState.CONNECTED, offers)
        assertTrue(mappedOffers.connected)
        assertEquals(3, mappedOffers.totalCount)
        assertEquals(WearOfferKind.LURE, mappedOffers.offers[0].kind)
        assertTrue(mappedOffers.offers[0].requiresAcceptConfirmation)
        assertEquals(WearOfferKind.INVENTORY, mappedOffers.offers[1].kind)
        assertEquals("Object", mappedOffers.offers[1].detailLabel)
        assertEquals(WearOfferKind.GROUP_INVITE, mappedOffers.offers[2].kind)
        assertEquals("Builders VIP", mappedOffers.offers[2].fromName)
        assertEquals(150, mappedOffers.offers[2].membershipFee)
        assertTrue(mappedOffers.offers[2].requiresAcceptConfirmation)

        assertEquals(
            WearOffersSnapshot.EMPTY,
            WearCompanionSnapshotMapper.mapPendingOffers(ConnectionState.DISCONNECTED, offers),
        )

        val folder1 = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val folder2 = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val parentId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val outfitsSnap = OutfitsInventorySnapshot(
            activeBaseOutfitId = folder1,
            activeOutfitTitle = "Casual Denim",
            savedOutfitFolders = listOf(
                InventoryFolder(id = folder1, parentId = parentId, name = "Casual Denim", typeDefault = 47, version = 1),
                InventoryFolder(id = folder2, parentId = parentId, name = "Formal Suit", typeDefault = 47, version = 1),
            ),
        )
        val mappedOutfits = WearCompanionSnapshotMapper.mapSavedOutfits(ConnectionState.CONNECTED, outfitsSnap)
        assertTrue(mappedOutfits.connected)
        assertEquals(folder1.toString(), mappedOutfits.activeOutfitId)
        assertEquals("Casual Denim", mappedOutfits.activeOutfitTitle)
        assertEquals(2, mappedOutfits.outfits.size)
        assertEquals("Formal Suit", mappedOutfits.outfits[1].name)

        assertEquals(
            WearOutfitsSnapshot.EMPTY,
            WearCompanionSnapshotMapper.mapSavedOutfits(ConnectionState.DISCONNECTED, outfitsSnap),
        )
    }

    @Test
    fun `companion publisher delivers new offers urgently and throttles outfits normally`() {
        var now = 20_000L
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, urgent ->
            dispatched += Triple(path, map, urgent)
        }

        val offer1 = WearPendingOfferItem(
            id = "11111111-1111-1111-1111-111111111111",
            kind = WearOfferKind.LURE,
            fromName = "Alice",
            messagePreview = "Come visit!",
        )
        val offer2 = WearPendingOfferItem(
            id = "22222222-2222-2222-2222-222222222222",
            kind = WearOfferKind.FRIEND,
            fromName = "Bob",
            messagePreview = "Be friends?",
        )

        // First offer publishes immediately as urgent.
        assertTrue(
            WearCompanionPublisher.publishPendingOffers(
                context,
                WearOffersSnapshot(connected = true, offers = listOf(offer1), totalCount = 1),
            ),
        )
        assertEquals(1, dispatched.size)
        assertEquals(WearDataLayerPaths.OFFERS_PENDING_DATA_PATH, dispatched.last().first)
        assertTrue(dispatched.last().third)

        // New offer arriving within the throttle interval bypasses throttling and is urgent.
        now += 200L
        assertTrue(
            WearCompanionPublisher.publishPendingOffers(
                context,
                WearOffersSnapshot(connected = true, offers = listOf(offer1, offer2), totalCount = 2),
            ),
        )
        assertEquals(2, dispatched.size)
        assertTrue(dispatched.last().third)

        // Removing an offer within throttle interval (no new offer) is throttled unless forced.
        now += 200L
        assertFalse(
            WearCompanionPublisher.publishPendingOffers(
                context,
                WearOffersSnapshot(connected = true, offers = listOf(offer2), totalCount = 1),
            ),
        )
        assertTrue(
            WearCompanionPublisher.publishPendingOffers(
                context,
                WearOffersSnapshot(connected = true, offers = listOf(offer2), totalCount = 1),
                forceImmediate = true,
            ),
        )
        assertEquals(3, dispatched.size)

        // Saved outfits use standard interval throttling (not urgent unless forced).
        val outfit1 = WearSavedOutfitItem("33333333-3333-3333-3333-333333333333", "Casual")
        val outfit2 = WearSavedOutfitItem("44444444-4444-4444-4444-444444444444", "Formal")
        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(connected = true, activeOutfitId = outfit1.folderId, activeOutfitTitle = "Casual", outfits = listOf(outfit1, outfit2)),
            ),
        )
        assertEquals(4, dispatched.size)
        assertEquals(WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH, dispatched.last().first)
        assertFalse(dispatched.last().third)

        // Rapid outfit update within OUTFITS_MIN_INTERVAL_MS is throttled.
        now += 500L
        assertFalse(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(connected = true, activeOutfitId = outfit2.folderId, activeOutfitTitle = "Formal", outfits = listOf(outfit1, outfit2)),
            ),
        )

        // After interval elapses, outfit update publishes cleanly.
        now += WearCompanionPublisher.OUTFITS_MIN_INTERVAL_MS
        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(connected = true, activeOutfitId = outfit2.folderId, activeOutfitTitle = "Formal", outfits = listOf(outfit1, outfit2)),
            ),
        )
        assertEquals(5, dispatched.size)
        assertEquals(
            outfit2.folderId,
            WearCompanionDataMapCodec.outfitsFromDataMap(dispatched.last().second).activeOutfitId,
        )

        // Transitioning switchState (IDLE -> SWITCHING -> FAILED) bypasses throttling and sets urgent.
        now += 100L
        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(
                    connected = true,
                    activeOutfitId = outfit2.folderId,
                    activeOutfitTitle = "Formal",
                    outfits = listOf(outfit1, outfit2),
                    switchState = WearOutfitSwitchState.SWITCHING,
                    pendingOutfitId = outfit1.folderId,
                ),
            ),
        )
        assertEquals(6, dispatched.size)
        assertTrue(dispatched.last().third)
        assertEquals(
            WearOutfitSwitchState.SWITCHING,
            WearCompanionDataMapCodec.outfitsFromDataMap(dispatched.last().second).switchState,
        )

        now += 100L
        assertTrue(
            WearCompanionPublisher.publishSavedOutfits(
                context,
                WearOutfitsSnapshot(
                    connected = true,
                    activeOutfitId = outfit2.folderId,
                    activeOutfitTitle = "Formal",
                    outfits = listOf(outfit1, outfit2),
                    switchState = WearOutfitSwitchState.FAILED,
                    pendingOutfitId = outfit1.folderId,
                    statusMessage = "Blocked by RLVa",
                ),
            ),
        )
        assertEquals(7, dispatched.size)
        assertTrue(dispatched.last().third)
        val failedDecoded = WearCompanionDataMapCodec.outfitsFromDataMap(dispatched.last().second)
        assertEquals(WearOutfitSwitchState.FAILED, failedDecoded.switchState)
        assertEquals("Blocked by RLVa", failedDecoded.statusMessage)
    }

    @Test
    fun `command coordinator dispatches RespondToOffer with companion sync and WearSavedOutfit without premature sync`() {
        ViewerService.isRunning = true
        val active = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 3)
        val _ = SessionPresenceStore.publish(context, active, forceImmediate = true)

        val offerId = "11111111-1111-1111-1111-111111111111"
        val folderId = "22222222-2222-2222-2222-222222222222"
        val handledOffers = mutableListOf<Pair<String, Boolean>>()
        val handledOutfits = mutableListOf<Pair<String, Boolean>>()
        var companionSyncCount = 0

        val acceptResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.RespondToOffer(offerId = offerId, accept = true),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onRespondToOffer = { id, accept ->
                handledOffers += id to accept
                true
            },
            onForceWearSync = { _, _ -> },
            onForceCompanionSync = { companionSyncCount++ },
        )
        assertTrue(acceptResult.executed)
        assertEquals(listOf(offerId to true), handledOffers)
        assertEquals(1, companionSyncCount)

        val declineResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.RespondToOffer(offerId = offerId, accept = false),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onRespondToOffer = { id, accept ->
                handledOffers += id to accept
                true
            },
            onForceWearSync = { _, _ -> },
            onForceCompanionSync = { companionSyncCount++ },
        )
        assertTrue(declineResult.executed)
        assertEquals(listOf(offerId to true, offerId to false), handledOffers)
        assertEquals(2, companionSyncCount)

        val outfitResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.WearSavedOutfit(folderId = folderId, replace = true),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onWearSavedOutfit = { id, replace ->
                handledOutfits += id to replace
                true
            },
            onForceWearSync = { _, _ -> },
            onForceCompanionSync = { companionSyncCount++ },
        )
        assertTrue(outfitResult.executed)
        assertEquals(listOf(folderId to true), handledOutfits)
        assertEquals(2, companionSyncCount)
    }

    @Test
    fun `mapSavedOutfits embeds switching and error states and clears them under privacy shield or disconnect`() {
        val outfitId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val pendingId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val inventorySnapshot = OutfitsInventorySnapshot(
            activeBaseOutfitId = outfitId,
            activeOutfitTitle = "Casual",
            savedOutfitFolders = listOf(
                InventoryFolder(id = outfitId, parentId = UUID.randomUUID(), name = "Casual", typeDefault = 47, version = 1),
                InventoryFolder(id = pendingId, parentId = UUID.randomUUID(), name = "Formal", typeDefault = 47, version = 1),
            ),
        )

        val busyMapped = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = inventorySnapshot,
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = pendingId,
            switchStatus = WearOutfitSwitchStatus(
                switchState = WearOutfitSwitchState.FAILED,
                pendingOutfitId = outfitId.toString(),
                statusMessage = "Stale error",
            ),
        )
        assertEquals(WearOutfitSwitchState.SWITCHING, busyMapped.switchState)
        assertEquals(pendingId.toString(), busyMapped.pendingOutfitId)
        assertNull(busyMapped.statusMessage)

        val failedStatus = WearOutfitSwitchStatus(
            switchState = WearOutfitSwitchState.FAILED,
            pendingOutfitId = pendingId.toString(),
            statusMessage = "RLVa blocked",
        )
        val failedMapped = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = inventorySnapshot,
            switchStatus = failedStatus,
        )
        assertEquals(WearOutfitSwitchState.FAILED, failedMapped.switchState)
        assertEquals(pendingId.toString(), failedMapped.pendingOutfitId)
        assertEquals("RLVa blocked", failedMapped.statusMessage)

        val shielded = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = inventorySnapshot,
            privacyPolicy = WearCompanionPrivacyPolicy(privacyShieldActive = true),
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = pendingId,
            switchStatus = failedStatus,
        )
        assertEquals(WearOutfitSwitchState.IDLE, shielded.switchState)
        assertNull(shielded.pendingOutfitId)
        assertNull(shielded.statusMessage)
        assertTrue(shielded.outfits.isEmpty())

        val disconnected = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.DISCONNECTED,
            snapshot = inventorySnapshot,
            isOutfitMutationBusy = true,
            activeOutfitOperationFolderId = pendingId,
            switchStatus = failedStatus,
        )
        assertEquals(WearOutfitsSnapshot.EMPTY, disconnected)
    }

    @Test
    fun `snapshot mapper redacts unread IMs and nearby radar under Privacy Shield and RLVa shownames`() {
        val peer1 = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val peer2 = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val sessionId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val chat = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.IM,
                fromId = peer1,
                fromName = "Alice Resident",
                text = "Secret meeting at Ahern",
                sessionId = sessionId,
                outgoing = false,
                timestampMs = 5_000L,
                peerName = "Alice Resident",
            ),
        )
        val nearby = listOf(
            NearbyAvatar(peer1, "Alice Resident", 10, 10, 20, 8.0),
            NearbyAvatar(peer2, null, 12, 12, 20, 15.0),
        )

        val shieldPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = true,
            canShowNames = true,
            canShowLocation = true,
        )
        val shieldIms = WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = chat,
            unreadImCounts = mapOf(sessionId to 3),
            privacyPolicy = shieldPolicy,
        )
        assertTrue(shieldIms.connected)
        assertTrue(shieldIms.threads.isEmpty())

        val shieldRadar = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            knownNameLookup = { id -> if (id == peer2) "Bob Resident" else null },
            privacyPolicy = shieldPolicy,
        )
        assertTrue(shieldRadar.connected)
        assertTrue(shieldRadar.avatars.isEmpty())
        assertEquals(0, shieldRadar.totalCount)

        val rlvaHideNamesPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = false,
            canShowLocation = true,
        )
        val rlvaIms = WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = chat,
            unreadImCounts = mapOf(sessionId to 3),
            privacyPolicy = rlvaHideNamesPolicy,
        )
        assertTrue(rlvaIms.connected)
        assertEquals(1, rlvaIms.threads.size)
        assertEquals(WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL, rlvaIms.threads.single().peerName)
        assertNotEquals(peer1.toString(), rlvaIms.threads.single().peerId)
        assertTrue(WearOpaquePeerToken.isValidToken(rlvaIms.threads.single().peerId))
        assertEquals(peer1, WearOpaqueImTokenStore.resolvePeerUuid(rlvaIms.threads.single().peerId))
        assertEquals("Secret meeting at Ahern", rlvaIms.threads.single().lastMessagePreview)
        assertEquals(3, rlvaIms.threads.single().unreadCount)

        val rlvaHideLocPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = false,
            canShowLocation = false,
        )
        val rlvaLocIms = WearCompanionSnapshotMapper.mapUnreadIms(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = listOf(
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peer1,
                    fromName = "Alice Resident",
                    text = "Meet at Ahern Secret Plaza secondlife://Ahern/128/128/25",
                    sessionId = sessionId,
                    outgoing = false,
                    timestampMs = 6_000L,
                    peerName = "Alice Resident",
                ),
            ),
            unreadImCounts = mapOf(sessionId to 1),
            privacyPolicy = rlvaHideLocPolicy,
            regionName = "Ahern",
            parcelName = "Secret Plaza",
        )
        val locImJson = rlvaLocIms.toJsonString()
        assertFalse(locImJson.contains(peer1.toString()))
        assertFalse(locImJson.contains("Ahern"))
        assertFalse(locImJson.contains("Secret Plaza"))
        assertFalse(locImJson.contains("secondlife://"))

        val rlvaRadar = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            knownNameLookup = { id -> if (id == peer2) "Bob Resident" else null },
            privacyPolicy = rlvaHideNamesPolicy,
        )
        assertTrue(rlvaRadar.connected)
        assertEquals(2, rlvaRadar.totalCount)
        assertEquals(2, rlvaRadar.avatars.size)
        assertEquals(
            listOf(
                WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL,
                WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL,
            ),
            rlvaRadar.avatars.map { it.displayName },
        )
        assertEquals(2, rlvaRadar.avatars.map { it.id }.toSet().size)
        assertFalse(rlvaRadar.toJsonString().contains(peer1.toString()))
        assertFalse(rlvaRadar.toJsonString().contains(peer2.toString()))
        assertEquals(listOf(8.0, 15.0), rlvaRadar.avatars.map { it.distanceMeters })

        val rlvaLocRadar = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = nearby,
            knownNameLookup = { id -> if (id == peer2) "Bob Resident" else null },
            privacyPolicy = rlvaHideLocPolicy,
        )
        assertEquals(2, rlvaLocRadar.avatars.size)
        assertEquals(listOf<Double?>(null, null), rlvaLocRadar.avatars.map { it.distanceMeters })
        assertFalse(rlvaLocRadar.toJsonString().contains(peer1.toString()))
        assertFalse(rlvaLocRadar.toJsonString().contains(peer2.toString()))
    }

    @Test
    fun `snapshot mapper redacts all six PendingOffer variants under Privacy Shield, RLVa shownames, and RLVa showloc`() {
        val lureId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val friendId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val invId = UUID.fromString("33333333-3333-3333-3333-333333333333")
        val groupOfferId = UUID.fromString("44444444-4444-4444-4444-444444444444")
        val tpReqId = UUID.fromString("55555555-5555-5555-5555-555555555555")
        val confId = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val senderId = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val groupId = UUID.fromString("88888888-8888-8888-8888-888888888888")

        val allOffers = listOf(
            PendingOffer.Lure(id = lureId, fromName = "Alice", text = "Join me at Secret Island (128, 128, 25)"),
            PendingOffer.Friend(id = friendId, fromName = "Bob", text = "Be friends?"),
            PendingOffer.InventoryOffer(
                id = invId,
                fromName = "Carol",
                text = "Gift Box",
                fromId = senderId,
                assetType = 6,
                isTaskOffer = false,
            ),
            PendingOffer.GroupInvitation(
                id = groupOfferId,
                fromName = "Dave",
                text = "Join Builders VIP",
                groupId = groupId,
                groupName = "Builders VIP",
                membershipFee = 150,
            ),
            PendingOffer.TeleportRequest(
                id = tpReqId,
                fromName = "Eve",
                text = "Teleport me to Morris (42, 99, 22)",
                fromId = senderId,
            ),
            PendingOffer.ConferenceInvitation(
                id = confId,
                fromName = "Frank",
                text = "Join squad conference",
                sessionId = confId,
                sessionName = "Squad Chat",
            ),
        )

        // Privacy Shield suppresses all offers while keeping connected = true.
        val shieldSnap = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = ConnectionState.CONNECTED,
            offers = allOffers,
            privacyPolicy = WearCompanionPrivacyPolicy.resolve(privacyShieldActive = true),
        )
        assertTrue(shieldSnap.connected)
        assertTrue(shieldSnap.offers.isEmpty())
        assertEquals(0, shieldSnap.totalCount)

        // RLVa @shownames redacts resident names in fromName and detailLabel without leaking sender names.
        val hideNamesSnap = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = ConnectionState.CONNECTED,
            offers = allOffers,
            privacyPolicy = WearCompanionPrivacyPolicy.resolve(
                privacyShieldActive = false,
                canShowNames = false,
                canShowLocation = true,
            ),
        )
        assertTrue(hideNamesSnap.connected)
        assertEquals(6, hideNamesSnap.totalCount)
        assertEquals("Resident", hideNamesSnap.offers[0].fromName)
        assertEquals("Join me at Secret Island (128, 128, 25)", hideNamesSnap.offers[0].messagePreview)
        assertEquals("Resident", hideNamesSnap.offers[1].fromName)
        assertEquals("Be friends?", hideNamesSnap.offers[1].messagePreview)
        assertEquals("Resident", hideNamesSnap.offers[2].fromName)
        assertEquals("Object", hideNamesSnap.offers[2].detailLabel)
        assertEquals("Builders VIP", hideNamesSnap.offers[3].fromName)
        assertEquals("Resident", hideNamesSnap.offers[3].detailLabel)
        assertEquals("Resident", hideNamesSnap.offers[4].fromName)
        assertEquals("Teleport me to Morris (42, 99, 22)", hideNamesSnap.offers[4].messagePreview)
        assertEquals("Conference", hideNamesSnap.offers[5].fromName)
        assertEquals("Resident", hideNamesSnap.offers[5].detailLabel)

        // RLVa @showloc redacts offer message previews across all offer types.
        val hideLocSnap = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = ConnectionState.CONNECTED,
            offers = allOffers,
            privacyPolicy = WearCompanionPrivacyPolicy.resolve(
                privacyShieldActive = false,
                canShowNames = true,
                canShowLocation = false,
            ),
        )
        assertEquals("Alice", hideLocSnap.offers[0].fromName)
        assertEquals("", hideLocSnap.offers[0].messagePreview)
        assertEquals("Bob", hideLocSnap.offers[1].fromName)
        assertEquals("", hideLocSnap.offers[1].messagePreview)
        assertEquals("", hideLocSnap.offers[2].messagePreview)
        assertEquals("", hideLocSnap.offers[3].messagePreview)
        assertEquals("Eve", hideLocSnap.offers[4].fromName)
        assertEquals("", hideLocSnap.offers[4].messagePreview)
        assertEquals("Frank", hideLocSnap.offers[5].detailLabel)
        assertEquals("", hideLocSnap.offers[5].messagePreview)

        // Both @shownames and @showloc active (Privacy Shield off) keeps offers but redacts names and locations.
        val bothRlvaSnap = WearCompanionSnapshotMapper.mapPendingOffers(
            connectionState = ConnectionState.CONNECTED,
            offers = allOffers,
            privacyPolicy = WearCompanionPrivacyPolicy.resolve(
                privacyShieldActive = false,
                canShowNames = false,
                canShowLocation = false,
            ),
        )
        assertEquals(6, bothRlvaSnap.totalCount)
        assertEquals("Resident", bothRlvaSnap.offers[0].fromName)
        assertEquals("", bothRlvaSnap.offers[0].messagePreview)
        assertEquals("Resident", bothRlvaSnap.offers[4].fromName)
        assertEquals("", bothRlvaSnap.offers[4].messagePreview)
        val serializedJson = bothRlvaSnap.toJsonString()
        for (secret in listOf("Alice", "Bob", "Carol", "Dave", "Eve", "Frank", "Secret Island", "Morris")) {
            assertFalse("Redacted offers JSON must not contain $secret", serializedJson.contains(secret))
        }
    }

    @Test
    fun `companion publisher forceImmediate replaces cached snapshots and publishAllLatest replays redacted payloads`() {
        var now = 40_000L
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        val plaintextIms = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "11111111-2222-3333-4444-555555555555",
                    peerName = "Alice",
                    lastMessagePreview = "Top secret IM",
                    unreadCount = 1,
                    timestampMs = 1_000L,
                ),
            ),
        )
        val plaintextRadar = WearRadarSnapshot(
            connected = true,
            avatars = listOf(WearNearbyAvatar("av-1", "Bob", 5.0)),
            totalCount = 1,
        )
        val plaintextOffers = WearOffersSnapshot(
            connected = true,
            offers = listOf(
                WearPendingOfferItem(
                    id = "22222222-2222-2222-2222-222222222222",
                    kind = WearOfferKind.LURE,
                    fromName = "Carol",
                    messagePreview = "Come to Secret Island",
                ),
            ),
            totalCount = 1,
        )

        assertTrue(WearCompanionPublisher.publishUnreadIms(context, plaintextIms))
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, plaintextRadar))
        assertTrue(WearCompanionPublisher.publishPendingOffers(context, plaintextOffers))
        dispatched.clear()

        // Within all throttle windows (+100ms), privacy transition with forceImmediate = true publishes immediately as urgent.
        now += 100L
        val redactedIms = WearImUnreadSnapshot(connected = true, threads = emptyList())
        val redactedRadar = WearRadarSnapshot(connected = true, avatars = emptyList(), totalCount = 0)
        val redactedOffers = WearOffersSnapshot(connected = true, offers = emptyList(), totalCount = 0)

        assertTrue(WearCompanionPublisher.publishUnreadIms(context, redactedIms, forceImmediate = true))
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, redactedRadar, forceImmediate = true))
        assertTrue(WearCompanionPublisher.publishPendingOffers(context, redactedOffers, forceImmediate = true))
        assertEquals(3, dispatched.size)
        assertTrue(dispatched.all { it.third })

        // Replaying via publishAllLatest emits only the redacted cached snapshots.
        dispatched.clear()
        now += 100L
        WearCompanionPublisher.publishAllLatest(context, forceImmediate = true)
        assertEquals(3, dispatched.size)
        val replayedIms = WearCompanionDataMapCodec.unreadImsFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.IM_UNREAD_DATA_PATH }.second,
        )
        val replayedRadar = WearCompanionDataMapCodec.radarFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.RADAR_NEARBY_DATA_PATH }.second,
        )
        val replayedOffers = WearCompanionDataMapCodec.offersFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.OFFERS_PENDING_DATA_PATH }.second,
        )
        assertTrue(replayedIms.connected && replayedIms.threads.isEmpty())
        assertTrue(replayedRadar.connected && replayedRadar.avatars.isEmpty() && replayedRadar.totalCount == 0)
        assertTrue(replayedOffers.connected && replayedOffers.offers.isEmpty() && replayedOffers.totalCount == 0)
    }

    @Test
    fun `companion replay cannot overwrite radar and offer redaction interleaved with earlier replay channel`() {
        WearPresencePublisher.clockMs = { 60_000L }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        val dispatched = mutableListOf<Pair<String, DataMap>>()
        var redactDuringReplay = false
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, data, _ ->
            dispatched += path to data
            if (redactDuringReplay && path == WearDataLayerPaths.IM_UNREAD_DATA_PATH) {
                redactDuringReplay = false
                val _ = WearCompanionPublisher.publishNearbyRadar(
                    context,
                    WearRadarSnapshot(connected = true, avatars = emptyList(), totalCount = 0),
                    forceImmediate = true,
                )
                val _ = WearCompanionPublisher.publishPendingOffers(
                    context,
                    WearOffersSnapshot(connected = true, offers = emptyList(), totalCount = 0),
                    forceImmediate = true,
                )
            }
        }
        assertTrue(WearCompanionPublisher.publishUnreadIms(context, WearImUnreadSnapshot(connected = true, threads = emptyList())))
        assertTrue(
            WearCompanionPublisher.publishNearbyRadar(
                context,
                WearRadarSnapshot(connected = true, avatars = listOf(WearNearbyAvatar("fixture-avatar", "Fixture", 5.0)), totalCount = 1),
            ),
        )
        assertTrue(
            WearCompanionPublisher.publishPendingOffers(
                context,
                WearOffersSnapshot(
                    connected = true,
                    offers = listOf(
                        WearPendingOfferItem(
                            id = "fixture-offer",
                            kind = WearOfferKind.LURE,
                            fromName = "Fixture",
                            messagePreview = "Fixture location",
                        ),
                    ),
                    totalCount = 1,
                ),
            ),
        )
        dispatched.clear()
        redactDuringReplay = true
        WearCompanionPublisher.publishAllLatest(context, forceImmediate = true)
        assertFalse(redactDuringReplay)

        // The first replay's later paths must use the newly redacted values.
        val radarUpdates = dispatched.filter { it.first == WearDataLayerPaths.RADAR_NEARBY_DATA_PATH }
        val offerUpdates = dispatched.filter { it.first == WearDataLayerPaths.OFFERS_PENDING_DATA_PATH }
        assertTrue(radarUpdates.isNotEmpty() && offerUpdates.isNotEmpty())
        assertTrue(radarUpdates.all { WearCompanionDataMapCodec.radarFromDataMap(it.second).avatars.isEmpty() })
        assertTrue(offerUpdates.all { WearCompanionDataMapCodec.offersFromDataMap(it.second).offers.isEmpty() })

        dispatched.clear()
        WearCompanionPublisher.publishAllLatest(context, forceImmediate = true)
        assertTrue(
            WearCompanionDataMapCodec.radarFromDataMap(
                dispatched.single { it.first == WearDataLayerPaths.RADAR_NEARBY_DATA_PATH }.second,
            ).avatars.isEmpty(),
        )
        assertTrue(
            WearCompanionDataMapCodec.offersFromDataMap(
                dispatched.single { it.first == WearDataLayerPaths.OFFERS_PENDING_DATA_PATH }.second,
            ).offers.isEmpty(),
        )
    }

    @Test
    fun `snapshot mapper redacts routines across all run states and saved outfits under Privacy Shield`() {
        val shieldPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = true,
            canShowNames = true,
            canShowLocation = true,
        )
        val secretRoutine = QuickRoutine(
            id = "custom_secret_routine",
            name = "Secret VIP Routine",
            summary = "Visit private skybox",
            icon = QuickRoutineIcon.AUTO_AWESOME,
            steps = emptyList(),
            isBuiltIn = false,
        )
        val statuses = listOf(
            QuickRoutineStatus.Idle,
            QuickRoutineStatus.Running(
                routineId = secretRoutine.id,
                routineName = secretRoutine.name,
                stepIndex = 0,
                totalSteps = 2,
                stepLabel = "Teleporting to private skybox",
                stepToolName = "teleport_to_landmark",
            ),
            QuickRoutineStatus.Completed(
                routineId = secretRoutine.id,
                routineName = secretRoutine.name,
                stepsExecuted = 2,
                summary = "Arrived at private skybox",
            ),
            QuickRoutineStatus.Cancelled(
                routineId = secretRoutine.id,
                routineName = secretRoutine.name,
                completedSteps = 1,
                totalSteps = 2,
                reason = "Cancelled at private skybox",
            ),
            QuickRoutineStatus.Failed(
                routineId = secretRoutine.id,
                routineName = secretRoutine.name,
                failedStepIndex = 1,
                totalSteps = 2,
                failedStepLabel = "Teleporting to private skybox",
                failedToolName = "teleport_to_landmark",
                errorMessage = "Failed at private skybox",
            ),
        )

        for (status in statuses) {
            val redactedRoutines = WearCompanionSnapshotMapper.mapRoutines(
                connectionState = ConnectionState.CONNECTED,
                routines = listOf(secretRoutine) + BuiltInRoutines.ALL,
                status = status,
                privacyPolicy = shieldPolicy,
            )
            assertTrue(redactedRoutines.connected)
            assertTrue(redactedRoutines.routines.isEmpty())
            assertEquals(WearRoutineRunState.IDLE, redactedRoutines.runState)
            assertNull(redactedRoutines.activeRoutineId)
            assertNull(redactedRoutines.activeRoutineName)
            assertNull(redactedRoutines.statusMessage)
            val json = redactedRoutines.toJsonString()
            for (secret in listOf("Secret VIP Routine", "private skybox", "Photo Studio", "custom_secret_routine")) {
                assertFalse("Redacted routines JSON must not contain $secret", json.contains(secret))
            }
        }

        assertEquals(
            WearRoutinesSnapshot.EMPTY,
            WearCompanionSnapshotMapper.mapRoutines(
                connectionState = ConnectionState.DISCONNECTED,
                routines = listOf(secretRoutine),
                status = QuickRoutineStatus.Idle,
                privacyPolicy = shieldPolicy,
            ),
        )

        val folder1 = UUID.fromString("66666666-6666-6666-6666-666666666666")
        val folder2 = UUID.fromString("77777777-7777-7777-7777-777777777777")
        val parentId = UUID.fromString("88888888-8888-8888-8888-888888888888")
        val outfitsSnap = OutfitsInventorySnapshot(
            activeBaseOutfitId = folder1,
            activeOutfitTitle = "Private Gala Gown",
            savedOutfitFolders = listOf(
                InventoryFolder(id = folder1, parentId = parentId, name = "Private Gala Gown", typeDefault = 47, version = 1),
                InventoryFolder(id = folder2, parentId = parentId, name = "Secret Costume", typeDefault = 47, version = 1),
            ),
        )
        val redactedOutfits = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = outfitsSnap,
            privacyPolicy = shieldPolicy,
        )
        assertTrue(redactedOutfits.connected)
        assertNull(redactedOutfits.activeOutfitId)
        assertNull(redactedOutfits.activeOutfitTitle)
        assertTrue(redactedOutfits.outfits.isEmpty())
        val outfitsJson = redactedOutfits.toJsonString()
        for (secret in listOf("Private Gala Gown", "Secret Costume", folder1.toString(), folder2.toString())) {
            assertFalse("Redacted outfits JSON must not contain $secret", outfitsJson.contains(secret))
        }

        assertEquals(
            WearOutfitsSnapshot.EMPTY,
            WearCompanionSnapshotMapper.mapSavedOutfits(
                connectionState = ConnectionState.DISCONNECTED,
                snapshot = outfitsSnap,
                privacyPolicy = shieldPolicy,
            ),
        )
    }

    @Test
    fun `companion publisher forceImmediate and interleaved replay protect routines and outfits under Privacy Shield`() {
        var now = 50_000L
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        val plaintextRoutines = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(
                WearQuickRoutineItem(
                    id = "vip_routine",
                    name = "Secret VIP Routine",
                    summary = "Private summary",
                    iconKey = "SPARKLES",
                    stepCount = 2,
                    isBuiltIn = false,
                ),
            ),
            runState = WearRoutineRunState.RUNNING,
            activeRoutineId = "vip_routine",
            activeRoutineName = "Secret VIP Routine",
            stepIndex = 1,
            totalSteps = 2,
            statusMessage = "Running private step",
        )
        val plaintextOutfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = "outfit-1",
            activeOutfitTitle = "Private Gala Gown",
            outfits = listOf(WearSavedOutfitItem(folderId = "outfit-1", name = "Private Gala Gown")),
        )

        assertTrue(WearCompanionPublisher.publishRoutinesState(context, plaintextRoutines))
        assertTrue(WearCompanionPublisher.publishSavedOutfits(context, plaintextOutfits))
        dispatched.clear()

        // Within throttle windows (+100ms), Privacy Shield forceImmediate = true publishes immediately as urgent.
        now += 100L
        val redactedRoutines = WearRoutinesSnapshot(
            connected = true,
            routines = emptyList(),
            runState = WearRoutineRunState.IDLE,
        )
        val redactedOutfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = null,
            activeOutfitTitle = null,
            outfits = emptyList(),
        )
        assertTrue(WearCompanionPublisher.publishRoutinesState(context, redactedRoutines, forceImmediate = true))
        assertTrue(WearCompanionPublisher.publishSavedOutfits(context, redactedOutfits, forceImmediate = true))
        assertEquals(2, dispatched.size)
        assertTrue(dispatched.all { it.third })

        // Replaying via publishAllLatest emits only the redacted cached snapshots.
        dispatched.clear()
        now += 100L
        WearCompanionPublisher.publishAllLatest(context, forceImmediate = true)
        assertEquals(2, dispatched.size)
        val replayedRoutines = WearCompanionDataMapCodec.routinesFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.ROUTINES_STATE_DATA_PATH }.second,
        )
        val replayedOutfits = WearCompanionDataMapCodec.outfitsFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }.second,
        )
        assertTrue(replayedRoutines.connected && replayedRoutines.routines.isEmpty() && replayedRoutines.runState == WearRoutineRunState.IDLE)
        assertTrue(replayedOutfits.connected && replayedOutfits.outfits.isEmpty() && replayedOutfits.activeOutfitTitle == null)

        // Interleaved redaction during an earlier replay channel must not be overwritten by stale plaintext.
        dispatched.clear()
        now += 10_000L
        assertTrue(WearCompanionPublisher.publishUnreadIms(context, WearImUnreadSnapshot(connected = true, threads = emptyList())))
        assertTrue(WearCompanionPublisher.publishRoutinesState(context, plaintextRoutines, forceImmediate = true))
        assertTrue(WearCompanionPublisher.publishSavedOutfits(context, plaintextOutfits, forceImmediate = true))
        dispatched.clear()

        var redactDuringReplay = true
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
            if (redactDuringReplay && path == WearDataLayerPaths.IM_UNREAD_DATA_PATH) {
                redactDuringReplay = false
                val _ = WearCompanionPublisher.publishRoutinesState(context, redactedRoutines, forceImmediate = true)
                val _ = WearCompanionPublisher.publishSavedOutfits(context, redactedOutfits, forceImmediate = true)
            }
        }
        WearCompanionPublisher.publishAllLatest(context, forceImmediate = true)
        assertFalse(redactDuringReplay)

        val routineUpdates = dispatched.filter { it.first == WearDataLayerPaths.ROUTINES_STATE_DATA_PATH }
        val outfitUpdates = dispatched.filter { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
        assertTrue(routineUpdates.isNotEmpty() && outfitUpdates.isNotEmpty())
        assertTrue(routineUpdates.all { WearCompanionDataMapCodec.routinesFromDataMap(it.second).routines.isEmpty() })
        assertTrue(outfitUpdates.all { WearCompanionDataMapCodec.outfitsFromDataMap(it.second).outfits.isEmpty() })
    }

    @Test
    fun `superseded plaintext routines and outfits cannot publish after redacted snapshot installs during probe`() {
        var now = 70_000L
        val dispatched = mutableListOf<Pair<String, DataMap>>()
        var probeIntercept: (() -> Unit)? = null

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
            dispatched += path to dataMap
        }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            probeIntercept?.invoke()
            onResult(true)
        }

        val plaintextRoutines = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(WearQuickRoutineItem("vip", "Secret Routine", "Summary", "SPARKLES", 1, false)),
            runState = WearRoutineRunState.IDLE,
        )
        val redactedRoutines = WearRoutinesSnapshot(
            connected = true,
            routines = emptyList(),
            runState = WearRoutineRunState.IDLE,
        )
        probeIntercept = {
            probeIntercept = null
            val _ = WearCompanionPublisher.publishRoutinesState(context, redactedRoutines, forceImmediate = true)
        }
        assertFalse(WearCompanionPublisher.publishRoutinesState(context, plaintextRoutines, forceImmediate = true))
        val routineDispatches = dispatched.filter { it.first == WearDataLayerPaths.ROUTINES_STATE_DATA_PATH }
        assertTrue(routineDispatches.isNotEmpty())
        assertTrue(routineDispatches.all { WearCompanionDataMapCodec.routinesFromDataMap(it.second).routines.isEmpty() })

        // Repeat for saved outfits with a fresh probe state.
        WearPresencePublisher.resetForTesting()
        WearCompanionPublisher.resetForTesting()
        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
            dispatched += path to dataMap
        }
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            probeIntercept?.invoke()
            onResult(true)
        }
        dispatched.clear()
        val plaintextOutfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = "outfit-1",
            activeOutfitTitle = "Secret Outfit",
            outfits = listOf(WearSavedOutfitItem("outfit-1", "Secret Outfit")),
        )
        val redactedOutfits = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = null,
            activeOutfitTitle = null,
            outfits = emptyList(),
        )
        probeIntercept = {
            probeIntercept = null
            val _ = WearCompanionPublisher.publishSavedOutfits(context, redactedOutfits, forceImmediate = true)
        }
        assertFalse(WearCompanionPublisher.publishSavedOutfits(context, plaintextOutfits, forceImmediate = true))
        val outfitDispatches = dispatched.filter { it.first == WearDataLayerPaths.OUTFITS_SAVED_DATA_PATH }
        assertTrue(outfitDispatches.isNotEmpty())
        assertTrue(outfitDispatches.all { WearCompanionDataMapCodec.outfitsFromDataMap(it.second).outfits.isEmpty() })
    }

    @Test
    fun `canSendWearImReply blocks replies under Privacy Shield or RLVa sendim restriction`() {
        assertTrue(canSendWearImReply(privacyShieldActive = false, rlvaEnabled = false, canSendIm = true))
        assertTrue(canSendWearImReply(privacyShieldActive = false, rlvaEnabled = false, canSendIm = false))
        assertTrue(canSendWearImReply(privacyShieldActive = false, rlvaEnabled = true, canSendIm = true))
        assertFalse(canSendWearImReply(privacyShieldActive = false, rlvaEnabled = true, canSendIm = false))
        assertFalse(canSendWearImReply(privacyShieldActive = true, rlvaEnabled = false, canSendIm = true))
        assertFalse(canSendWearImReply(privacyShieldActive = true, rlvaEnabled = true, canSendIm = true))
    }

    @Test
    fun `codec and publisher propagate phone UI sound and haptic preference flags`() {
        val snapshot = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 2,
        )
        val map = SessionPresenceDataMapCodec.toDataMap(
            snapshot = snapshot,
            updatedAtMs = 50_000L,
            uiSoundsEnabled = false,
            hapticFeedbackEnabled = false,
        )
        assertFalse(map.getBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, true))
        assertFalse(map.getBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, true))

        val publishedMaps = mutableListOf<Pair<DataMap, Boolean>>()
        var uiSoundsOn = true
        var hapticsOn = true
        WearPresencePublisher.clockMs = { 60_000L }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.uiSoundsEnabledProvider = { uiSoundsOn }
        WearPresencePublisher.hapticFeedbackEnabledProvider = { hapticsOn }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
            publishedMaps += dataMap to urgent
        }

        ViewerService.isRunning = true
        val _ = SessionPresenceStore.publish(context, snapshot, forceImmediate = true)
        assertTrue(WearPresencePublisher.publish(context, snapshot))
        assertEquals(1, publishedMaps.size)
        assertTrue(publishedMaps.last().first.getBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, false))
        assertTrue(publishedMaps.last().first.getBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, false))

        // Flip phone audio & haptic preferences and trigger immediate publish.
        uiSoundsOn = false
        hapticsOn = false
        assertTrue(WearPresencePublisher.publishAudioPreferencesUpdate(context))
        assertEquals(2, publishedMaps.size)
        assertFalse(publishedMaps.last().first.getBoolean(WearPresenceKeys.KEY_UI_SOUNDS_ENABLED, true))
        assertFalse(publishedMaps.last().first.getBoolean(WearPresenceKeys.KEY_HAPTIC_FEEDBACK_ENABLED, true))
        assertTrue(publishedMaps.last().second)
    }

    @Test
    fun `remote snapshot capture plays SNAPSHOT_SHUTTER on capture success and skips when viewport is inactive`() = runTest {
        val playedSounds = mutableListOf<Pair<UiSoundEffect, Boolean>>()
        val statuses = mutableListOf<WearCameraStatusSnapshot>()

        executeRemoteSnapshotCapture(
            countdownSeconds = 0,
            viewportInactiveError = "Viewport inactive",
            snapshotSaveFailedError = "Save failed",
            hasActiveWorldViewport = { true },
            captureJpegBytes = { byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()) },
            onPlayUiSound = { effect, respectDnd -> playedSounds += effect to respectDnd },
            saveJpegBytes = { "Linkpoint_01.jpg" },
            publishCameraStatus = { statuses += it },
        )

        assertEquals(listOf(UiSoundEffect.SNAPSHOT_SHUTTER to false), playedSounds)
        assertEquals(
            listOf(
                WearCameraCaptureState.CAPTURING,
                WearCameraCaptureState.SAVED,
            ),
            statuses.map { it.state },
        )
        assertEquals("Linkpoint_01.jpg", statuses.last().fileName)

        // Inactive viewport initially skips capture and shutter sound.
        playedSounds.clear()
        statuses.clear()
        var captureCalled = false
        executeRemoteSnapshotCapture(
            countdownSeconds = 0,
            viewportInactiveError = "Viewport inactive",
            snapshotSaveFailedError = "Save failed",
            hasActiveWorldViewport = { false },
            captureJpegBytes = {
                captureCalled = true
                byteArrayOf(1, 2, 3)
            },
            onPlayUiSound = { effect, respectDnd -> playedSounds += effect to respectDnd },
            saveJpegBytes = { "unused.jpg" },
            publishCameraStatus = { statuses += it },
        )

        assertFalse(captureCalled)
        assertTrue(playedSounds.isEmpty())
        assertEquals(listOf(WearCameraCaptureState.ERROR), statuses.map { it.state })
        assertEquals("Viewport inactive", statuses.single().errorMessage)

        // Viewport becoming inactive after countdown skips capture and shutter sound.
        playedSounds.clear()
        statuses.clear()
        var viewportChecks = 0
        executeRemoteSnapshotCapture(
            countdownSeconds = 3,
            viewportInactiveError = "Viewport inactive",
            snapshotSaveFailedError = "Save failed",
            hasActiveWorldViewport = { ++viewportChecks == 1 },
            captureJpegBytes = {
                captureCalled = true
                byteArrayOf(1, 2, 3)
            },
            onPlayUiSound = { effect, respectDnd -> playedSounds += effect to respectDnd },
            saveJpegBytes = { "unused.jpg" },
            publishCameraStatus = { statuses += it },
        )

        assertFalse(captureCalled)
        assertTrue(playedSounds.isEmpty())
        assertEquals(
            listOf(WearCameraCaptureState.CAPTURING, WearCameraCaptureState.ERROR),
            statuses.map { it.state },
        )

        // Empty JPEG bytes skips shutter sound and publishes ERROR.
        playedSounds.clear()
        statuses.clear()
        executeRemoteSnapshotCapture(
            countdownSeconds = 0,
            viewportInactiveError = "Viewport inactive",
            snapshotSaveFailedError = "Save failed",
            hasActiveWorldViewport = { true },
            captureJpegBytes = { ByteArray(0) },
            onPlayUiSound = { effect, respectDnd -> playedSounds += effect to respectDnd },
            saveJpegBytes = { "unused.jpg" },
            publishCameraStatus = { statuses += it },
        )

        assertTrue(playedSounds.isEmpty())
        assertEquals(
            listOf(WearCameraCaptureState.CAPTURING, WearCameraCaptureState.ERROR),
            statuses.map { it.state },
        )
    }

    @Test
    fun `watchConnected StateFlow stays synchronized across connect, disconnect, probe, and resetForTesting`() {
        assertFalse(WearPresencePublisher.watchConnected.value)

        WearPresencePublisher.markWatchConnected()
        assertTrue(WearPresencePublisher.watchConnected.value)

        WearPresencePublisher.markWatchDisconnected()
        assertFalse(WearPresencePublisher.watchConnected.value)

        // Positive node probe transitions watchConnected to true.
        WearPresencePublisher.resetForTesting()
        assertFalse(WearPresencePublisher.watchConnected.value)
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, _, _, _ -> }
        var probeCallback: ((Boolean) -> Unit)? = null
        WearPresencePublisher.nodeProbe = WearableNodeProbe { _, onResult ->
            probeCallback = onResult
        }
        assertFalse(WearPresencePublisher.ensureWatchConnectedOrProbe(context))
        assertFalse(WearPresencePublisher.watchConnected.value)
        probeCallback!!.invoke(true)
        assertTrue(WearPresencePublisher.watchConnected.value)

        // resetForTesting restores watchConnected to false.
        WearPresencePublisher.resetForTesting()
        assertFalse(WearPresencePublisher.watchConnected.value)
    }

    @Test
    fun `publishAllLatest pulls fresh snapshots from registered providers and skips redundant normalization`() {
        var now = 80_000L
        val dispatched = mutableListOf<Pair<String, DataMap>>()
        var imProviderCalls = 0
        var radarProviderCalls = 0

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
            dispatched += path to dataMap
        }

        val freshIm = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(
                WearImPreview(
                    peerId = "11111111-2222-3333-4444-555555555555",
                    peerName = "Resident",
                    lastMessagePreview = "Fresh IM",
                    unreadCount = 1,
                    timestampMs = 2_000L,
                ),
            ),
        ).normalized()
        val freshRadar = WearRadarSnapshot(
            connected = true,
            avatars = listOf(WearNearbyAvatar("av-1", "Resident", 3.5)),
            totalCount = 1,
        ).normalized()

        WearCompanionPublisher.unreadImsProvider = {
            imProviderCalls++
            freshIm
        }
        WearCompanionPublisher.nearbyRadarProvider = {
            radarProviderCalls++
            freshRadar
        }

        WearCompanionPublisher.publishAllLatest(context, forceImmediate = true)
        assertEquals(1, imProviderCalls)
        assertEquals(1, radarProviderCalls)
        assertEquals(2, dispatched.size)
        val publishedIm = WearCompanionDataMapCodec.unreadImsFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.IM_UNREAD_DATA_PATH }.second,
        )
        val publishedRadar = WearCompanionDataMapCodec.radarFromDataMap(
            dispatched.first { it.first == WearDataLayerPaths.RADAR_NEARBY_DATA_PATH }.second,
        )
        assertEquals("Resident", publishedIm.threads.single().peerName)
        assertEquals("Resident", publishedRadar.avatars.single().displayName)

        // resetForTesting clears providers so no stale callbacks leak between tests.
        WearCompanionPublisher.resetForTesting()
        assertNull(WearCompanionPublisher.unreadImsProvider)
        assertNull(WearCompanionPublisher.nearbyRadarProvider)
        assertNull(WearCompanionPublisher.routinesProvider)
        assertNull(WearCompanionPublisher.pendingOffersProvider)
        assertNull(WearCompanionPublisher.savedOutfitsProvider)
    }

    @Test
    fun `publishPaletteUpdate immediately dispatches active paletteKey to connected watch`() {
        val dispatched = mutableListOf<Pair<String, DataMap>>()

        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.latestSnapshotProvider = {
            SessionPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 2,
            )
        }
        WearPresencePublisher.paletteKeyProvider = { "dracula" }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
            dispatched += path to dataMap
        }
        WearPresencePublisher.markWatchConnected()

        assertTrue(WearPresencePublisher.publishPaletteUpdate(context))
        assertEquals(1, dispatched.size)
        val (path, dataMap) = dispatched.single()
        assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
        assertEquals("dracula", dataMap.getString(WearPresenceKeys.KEY_PALETTE_KEY))
    }

    @Test
    fun `publishLayoutPackUpdate and SessionPresenceDataMapCodec serialize layoutPackKey to connected watch`() {
        val dispatched = mutableListOf<Pair<String, DataMap>>()

        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.latestSnapshotProvider = {
            SessionPresenceSnapshot(
                connected = true,
                regionName = "Ahern",
                onlineFriendsCount = 3,
            )
        }
        WearPresencePublisher.paletteKeyProvider = { "deco" }
        WearPresencePublisher.layoutPackKeyProvider = { "rule_rail" }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, _ ->
            dispatched += path to dataMap
        }
        WearPresencePublisher.markWatchConnected()

        assertTrue(WearPresencePublisher.publishLayoutPackUpdate(context))
        assertEquals(1, dispatched.size)
        val (path, dataMap) = dispatched.single()
        assertEquals(WearDataLayerPaths.PRESENCE_DATA_PATH, path)
        assertEquals("deco", dataMap.getString(WearPresenceKeys.KEY_PALETTE_KEY))
        assertEquals("rule_rail", dataMap.getString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY))

        val codecDataMap = SessionPresenceDataMapCodec.toDataMap(
            snapshot = SessionPresenceSnapshot(connected = true, regionName = "Ahern"),
            paletteKey = "deco",
            layoutPackKey = "  rule_rail  ",
        )
        assertEquals("rule_rail", codecDataMap.getString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY))

        val defaultDataMap = SessionPresenceDataMapCodec.toDataMap(
            snapshot = SessionPresenceSnapshot(connected = true, regionName = "Ahern"),
        )
        assertEquals("", defaultDataMap.getString(WearPresenceKeys.KEY_LAYOUT_PACK_KEY))
    }

    @Test
    fun `privacy policy and outfit mapper redact saved outfits when canOpenInventory is false`() {
        val unrestrictedPolicy = WearCompanionPrivacyPolicy.resolve(privacyShieldActive = false)
        assertFalse(unrestrictedPolicy.hideInventory)

        val shieldPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = true,
            canOpenInventory = true,
        )
        assertTrue(shieldPolicy.hideInventory)

        val showInvPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = true,
            canShowLocation = true,
            canShowNearby = true,
            canOpenInventory = false,
        )
        assertTrue(showInvPolicy.hideInventory)
        assertFalse(showInvPolicy.privacyShieldActive)
        assertFalse(showInvPolicy.hideNames)
        assertFalse(showInvPolicy.hideLocation)
        assertFalse(showInvPolicy.hideNearby)

        val folder1 = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val parentId = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")
        val outfitsSnap = OutfitsInventorySnapshot(
            activeBaseOutfitId = folder1,
            activeOutfitTitle = "Restricted Outfit",
            savedOutfitFolders = listOf(
                InventoryFolder(id = folder1, parentId = parentId, name = "Restricted Outfit", typeDefault = 47, version = 1),
            ),
        )
        val redacted = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = outfitsSnap,
            privacyPolicy = showInvPolicy,
        )
        assertTrue(redacted.connected)
        assertNull(redacted.activeOutfitId)
        assertNull(redacted.activeOutfitTitle)
        assertTrue(redacted.outfits.isEmpty())
        val json = redacted.toJsonString()
        assertFalse(json.contains("Restricted Outfit"))
        assertFalse(json.contains(folder1.toString()))

        val visible = WearCompanionSnapshotMapper.mapSavedOutfits(
            connectionState = ConnectionState.CONNECTED,
            snapshot = outfitsSnap,
            privacyPolicy = unrestrictedPolicy,
        )
        assertTrue(visible.connected)
        assertEquals(folder1.toString(), visible.activeOutfitId)
        assertEquals("Restricted Outfit", visible.activeOutfitTitle)
        assertEquals(1, visible.outfits.size)
    }

    @Test
    fun `mapLocalChat filters ChatKind LOCAL and enforces Privacy Shield, recvchat, and shownames`() {
        val senderId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val entries = listOf(
            ChatEntry(
                id = 1L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Alice Resident",
                text = "Hello nearby!",
                timestampMs = 1_000L,
                chatType = 1,
            ),
            ChatEntry(
                id = 2L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Bob Whisperer",
                text = "psst secret",
                timestampMs = 2_000L,
                chatType = 0,
            ),
            ChatEntry(
                id = 3L,
                kind = ChatKind.IM,
                fromId = senderId,
                fromName = "Private Sender",
                text = "Do not leak IM into local chat",
                timestampMs = 3_000L,
            ),
        )

        val unrestricted = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        )
        assertTrue(unrestricted.connected)
        assertEquals(2, unrestricted.messages.size)
        assertEquals(2L, unrestricted.messages.first().id)
        assertEquals(WearLocalChatType.WHISPER, unrestricted.messages.first().chatType)
        assertEquals(1L, unrestricted.messages[1].id)
        assertEquals(WearLocalChatType.SAY, unrestricted.messages[1].chatType)

        // @shownames=n redacts sender names while preserving chat text.
        val hideNamesPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = false,
        )
        val redactedNames = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = hideNamesPolicy,
        )
        assertEquals(2, redactedNames.messages.size)
        assertTrue(redactedNames.messages.all { it.senderName == WearCompanionSnapshotMapper.DEFAULT_REDACTED_RESIDENT_LABEL })
        assertFalse(redactedNames.toJsonString().contains("Alice Resident"))

        // @recvchat=n suppresses local chat entirely.
        val noRecvChatPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canReceiveChat = false,
        )
        assertTrue(noRecvChatPolicy.hideLocalChat)
        val suppressedByRlva = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = noRecvChatPolicy,
        )
        assertTrue(suppressedByRlva.connected)
        assertTrue(suppressedByRlva.messages.isEmpty())

        // Privacy Shield suppresses local chat entirely.
        val shieldPolicy = WearCompanionPrivacyPolicy.resolve(privacyShieldActive = true)
        val suppressedByShield = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = shieldPolicy,
        )
        assertTrue(suppressedByShield.connected)
        assertTrue(suppressedByShield.messages.isEmpty())

        // Disconnected returns EMPTY.
        assertEquals(
            WearLocalChatSnapshot.EMPTY,
            WearCompanionSnapshotMapper.mapLocalChat(ConnectionState.DISCONNECTED, entries),
        )
    }

    @Test
    fun `mapLocalChat redacts SLURLs, region names, and parcel names when hideLocation is true`() {
        val senderId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val entries = listOf(
            ChatEntry(
                id = 10L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Alice Resident",
                text = "Meet at SecretRegion / HiddenGarden via secondlife://SecretRegion/128/128/25",
                timestampMs = 1_000L,
                chatType = 1,
            ),
            ChatEntry(
                id = 11L,
                kind = ChatKind.LOCAL,
                fromId = senderId,
                fromName = "Bob Resident",
                text = "Map link: http://maps.secondlife.com/secondlife/SecretRegion/64/64/22 near hiddengarden",
                timestampMs = 2_000L,
                chatType = 1,
            ),
        )

        val hideLocationPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowLocation = false,
        )
        assertTrue(hideLocationPolicy.hideLocation)

        val redacted = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = hideLocationPolicy,
            regionName = "SecretRegion",
            parcelName = "HiddenGarden",
        )
        assertTrue(redacted.connected)
        assertEquals(2, redacted.messages.size)
        val mapMsg = redacted.messages.first { it.id == 11L }
        val slurlMsg = redacted.messages.first { it.id == 10L }
        assertTrue(slurlMsg.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        assertTrue(mapMsg.text.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))
        val serialized = redacted.toJsonString()
        assertFalse(serialized.contains("SecretRegion", ignoreCase = true))
        assertFalse(serialized.contains("HiddenGarden", ignoreCase = true))
        assertFalse(serialized.contains("secondlife://", ignoreCase = true))
        assertFalse(serialized.contains("maps.secondlife.com", ignoreCase = true))

        // Without regionName/parcelName metadata, SLURLs are still stripped under hideLocation.
        val redactedSlurlsOnly = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = hideLocationPolicy,
        )
        val slurlsOnlyJson = redactedSlurlsOnly.toJsonString()
        assertFalse(slurlsOnlyJson.contains("secondlife://", ignoreCase = true))
        assertFalse(slurlsOnlyJson.contains("maps.secondlife.com", ignoreCase = true))
        assertTrue(slurlsOnlyJson.contains(RlvaPrivacyRedactor.REDACTED_LOCATION))

        // Unrestricted policy preserves location details.
        val unrestricted = WearCompanionSnapshotMapper.mapLocalChat(
            connectionState = ConnectionState.CONNECTED,
            chatEntries = entries,
            privacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
            regionName = "SecretRegion",
            parcelName = "HiddenGarden",
        )
        val unrestrictedJson = unrestricted.toJsonString()
        assertTrue(unrestrictedJson.contains("SecretRegion"))
        assertTrue(unrestrictedJson.contains("HiddenGarden"))
        assertTrue(unrestrictedJson.contains("secondlife://SecretRegion/128/128/25"))
        assertTrue(unrestrictedJson.contains("maps.secondlife.com"))
    }

    @Test
    fun `mapActiveGestures filters loaded gestures and enforces Privacy Shield and showinv`() {
        val loadedId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
        val unloadedId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000002")
        val assetId = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000001")
        val gestures = listOf(
            ActiveGesture(itemId = loadedId, assetId = assetId, name = "Wave Hello", trigger = "/wave", loaded = true),
            ActiveGesture(itemId = unloadedId, assetId = assetId, name = "Not Ready", trigger = "/nope", loaded = false),
        )

        val visible = WearCompanionSnapshotMapper.mapActiveGestures(
            connectionState = ConnectionState.CONNECTED,
            activeGestures = gestures,
            privacyPolicy = WearCompanionPrivacyPolicy.UNRESTRICTED,
        )
        assertTrue(visible.connected)
        assertEquals(1, visible.gestures.size)
        assertEquals(loadedId.toString(), visible.gestures.single().itemId)
        assertEquals("Wave Hello", visible.gestures.single().name)

        // @showinv=n suppresses active gestures.
        val hideInvPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canOpenInventory = false,
        )
        val hiddenByRlva = WearCompanionSnapshotMapper.mapActiveGestures(
            connectionState = ConnectionState.CONNECTED,
            activeGestures = gestures,
            privacyPolicy = hideInvPolicy,
        )
        assertTrue(hiddenByRlva.connected)
        assertTrue(hiddenByRlva.gestures.isEmpty())

        // Privacy Shield suppresses active gestures.
        val hiddenByShield = WearCompanionSnapshotMapper.mapActiveGestures(
            connectionState = ConnectionState.CONNECTED,
            activeGestures = gestures,
            privacyPolicy = WearCompanionPrivacyPolicy.resolve(privacyShieldActive = true),
        )
        assertTrue(hiddenByShield.connected)
        assertTrue(hiddenByShield.gestures.isEmpty())

        assertEquals(
            WearGesturesSnapshot.EMPTY,
            WearCompanionSnapshotMapper.mapActiveGestures(ConnectionState.DISCONNECTED, gestures),
        )
    }

    @Test
    fun `publisher throttles local chat and active gestures using normal and constrained intervals`() {
        var now = 50_000L
        var constrained = false
        val published = mutableListOf<Pair<String, DataMap>>()

        WearCompanionPublisher.resetForTesting()
        try {
            WearPresencePublisher.clockMs = { now }
            WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
            WearPresencePublisher.powerPolicy = WearablePowerPolicy { constrained }
            WearPresencePublisher.markWatchConnected()
            WearPresencePublisher.dataGateway = WearableDataGateway { _, path, map, _ ->
                published += path to map
            }

            val chat1 = WearLocalChatSnapshot(
                connected = true,
                messages = listOf(WearLocalChatMessage(1L, "Alice", "Hi", 1_000L)),
            )
            val chat2 = WearLocalChatSnapshot(
                connected = true,
                messages = listOf(WearLocalChatMessage(2L, "Alice", "Second", 2_000L)),
            )
            assertTrue(WearCompanionPublisher.publishLocalChat(context, chat1))
            assertEquals(1, published.size)
            assertEquals(WearDataLayerPaths.LOCAL_CHAT_DATA_PATH, published.last().first)

            // Within 2s throttle window, second publish is deferred.
            now += 500L
            assertFalse(WearCompanionPublisher.publishLocalChat(context, chat2))
            assertEquals(1, published.size)

            // Past 2s window, publish succeeds.
            now += WearCompanionPublisher.LOCAL_CHAT_MIN_INTERVAL_MS
            assertTrue(WearCompanionPublisher.publishLocalChat(context, chat2))
            assertEquals(2, published.size)

            // Under constrained mode (8s interval), 3s later is still throttled.
            constrained = true
            now += 3_000L
            val chat3 = WearLocalChatSnapshot(
                connected = true,
                messages = listOf(WearLocalChatMessage(3L, "Bob", "Third", 3_000L)),
            )
            assertFalse(WearCompanionPublisher.publishLocalChat(context, chat3))
            now += WearCompanionPublisher.CONSTRAINED_LOCAL_CHAT_MIN_INTERVAL_MS
            assertTrue(WearCompanionPublisher.publishLocalChat(context, chat3))
            assertEquals(3, published.size)

            // Active gestures publish and throttle at 4s normal interval.
            constrained = false
            val gestures1 = WearGesturesSnapshot(
                connected = true,
                gestures = listOf(WearGestureItem("11111111-1111-1111-1111-111111111111", "Wave", "/wave")),
            )
            val gestures2 = WearGesturesSnapshot(
                connected = true,
                gestures = listOf(WearGestureItem("22222222-2222-2222-2222-222222222222", "Dance", "/dance")),
            )
            assertTrue(WearCompanionPublisher.publishActiveGestures(context, gestures1))
            assertEquals(WearDataLayerPaths.GESTURES_ACTIVE_DATA_PATH, published.last().first)
            now += 1_000L
            assertFalse(WearCompanionPublisher.publishActiveGestures(context, gestures2))
            now += WearCompanionPublisher.GESTURES_MIN_INTERVAL_MS
            assertTrue(WearCompanionPublisher.publishActiveGestures(context, gestures2))
        } finally {
            WearCompanionPublisher.resetForTesting()
        }
    }

    @Test
    fun `command coordinator routes SendLocalChat and TriggerGesture and honors RLVa helpers`() {
        assertTrue(canSendWearLocalChat(privacyShieldActive = false, rlvaEnabled = true, canSendChat = true))
        assertTrue(canSendWearLocalChat(privacyShieldActive = false, rlvaEnabled = false, canSendChat = false))
        assertFalse(canSendWearLocalChat(privacyShieldActive = true, rlvaEnabled = false, canSendChat = true))
        assertFalse(canSendWearLocalChat(privacyShieldActive = false, rlvaEnabled = true, canSendChat = false))

        assertTrue(
            canTriggerWearGesture(
                privacyShieldActive = false,
                hideInventory = false,
                rlvaEnabled = true,
                canSendGesture = true,
            ),
        )
        assertFalse(
            canTriggerWearGesture(
                privacyShieldActive = true,
                hideInventory = false,
                rlvaEnabled = false,
                canSendGesture = true,
            ),
        )
        assertFalse(
            canTriggerWearGesture(
                privacyShieldActive = false,
                hideInventory = true,
                rlvaEnabled = false,
                canSendGesture = true,
            ),
        )
        assertFalse(
            canTriggerWearGesture(
                privacyShieldActive = false,
                hideInventory = false,
                rlvaEnabled = true,
                canSendGesture = false,
            ),
        )

        ViewerService.isRunning = true
        val connected = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 2)
        val _ = SessionPresenceStore.publish(context, connected, forceImmediate = true)

        val sentChat = mutableListOf<WearCommand.SendLocalChat>()
        val chatResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.SendLocalChat(message = "Hello!", chatType = WearLocalChatType.WHISPER),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onSendLocalChat = { message, chatType ->
                sentChat += WearCommand.SendLocalChat(message, chatType)
                true
            },
            onForceWearSync = { _, _ -> },
        )
        assertTrue(chatResult.executed)
        assertEquals(listOf(WearCommand.SendLocalChat("Hello!", WearLocalChatType.WHISPER)), sentChat)

        val triggeredGestures = mutableListOf<String>()
        val gestureId = "12345678-1234-1234-1234-1234567890ab"
        val gestureResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.TriggerGesture(itemId = gestureId),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onTriggerGesture = { itemId ->
                triggeredGestures += itemId
                true
            },
            onForceWearSync = { _, _ -> },
        )
        assertTrue(gestureResult.executed)
        assertEquals(listOf(gestureId), triggeredGestures)
    }

    @Test
    fun `command coordinator dispatches OfferTeleport, CycleCameraPreset, and MarkThreadRead with privacy and preset guards`() = runTest {
        assertTrue(
            canOfferWearTeleport(
                privacyShieldActive = false,
                hideNames = false,
                hideNearby = false,
            ),
        )
        assertFalse(
            canOfferWearTeleport(
                privacyShieldActive = true,
                hideNames = false,
                hideNearby = false,
            ),
        )
        assertFalse(
            canOfferWearTeleport(
                privacyShieldActive = false,
                hideNames = true,
                hideNearby = false,
            ),
        )
        assertFalse(
            canOfferWearTeleport(
                privacyShieldActive = false,
                hideNames = false,
                hideNearby = true,
            ),
        )

        ViewerService.isRunning = true
        val connected = SessionPresenceSnapshot(connected = true, regionName = "Ahern", onlineFriendsCount = 2)
        val _ = SessionPresenceStore.publish(context, connected, forceImmediate = true)

        val peerUuid = "11111111-2222-3333-4444-555555555555"
        val offeredPeers = mutableListOf<Pair<String, String?>>()
        var presetCycles = 0
        val markedReadPeers = mutableListOf<String>()
        var wearSyncCount = 0
        var companionSyncCount = 0

        val offerResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.OfferTeleport(peerId = peerUuid, peerName = "Alice Resident"),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onOfferTeleport = { id, name ->
                offeredPeers += id to name
                true
            },
            onForceWearSync = { _, _ -> wearSyncCount++ },
            onForceCompanionSync = { companionSyncCount++ },
        )
        assertTrue(offerResult.executed)
        assertEquals(listOf(peerUuid to "Alice Resident"), offeredPeers)

        val presetResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.CycleCameraPreset,
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onCycleCameraPreset = {
                presetCycles++
                true
            },
            onForceWearSync = { _, _ -> wearSyncCount++ },
            onForceCompanionSync = { companionSyncCount++ },
        )
        assertTrue(presetResult.executed)
        assertEquals(1, presetCycles)

        val markReadResult = WearCommandCoordinator.execute(
            context = context,
            command = WearCommand.MarkThreadRead(peerId = peerUuid),
            isServiceRunning = true,
            hostAvailable = true,
            isSessionConnected = true,
            onToggleVoiceMute = {},
            readMutedAfterToggle = { false },
            onSetPresenceStatus = {},
            onTeleportHome = { SessionActionResult.Skipped("unused") },
            onMarkThreadRead = { id ->
                markedReadPeers += id
                true
            },
            onForceWearSync = { _, _ -> wearSyncCount++ },
            onForceCompanionSync = { companionSyncCount++ },
        )
        assertTrue(markReadResult.executed)
        assertEquals(listOf(peerUuid), markedReadPeers)
        assertEquals(1, wearSyncCount)
        assertEquals(1, companionSyncCount)

        // executeRemoteSnapshotCapture preserves activePreset across CAPTURING and SAVED states.
        val publishedStatuses = mutableListOf<WearCameraStatusSnapshot>()
        executeRemoteSnapshotCapture(
            countdownSeconds = 0,
            viewportInactiveError = "Viewport inactive",
            snapshotSaveFailedError = "Save failed",
            hasActiveWorldViewport = { true },
            captureJpegBytes = { byteArrayOf(1, 2, 3) },
            onPlayUiSound = { _, _ -> },
            saveJpegBytes = { "shot_01.jpg" },
            publishCameraStatus = { publishedStatuses += it },
            activePreset = "front",
        )
        assertEquals(2, publishedStatuses.size)
        assertEquals("front", publishedStatuses[0].activePreset)
        assertEquals(WearCameraCaptureState.SAVED, publishedStatuses[1].state)
        assertEquals("front", publishedStatuses[1].activePreset)
    }

    @Test
    fun `companion publisher schedules trailing flush and coalesces bursts across all seven channels`() {
        var now = 100_000L
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        var cancelledCount = 0

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.powerPolicy = WearablePowerPolicy { false }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduled += delayMs to task
            { cancelledCount++ }
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        // 1. Unread IMs: 3 snapshots within 2s cooldown -> 1st immediate, 2nd & 3rd coalesced into single flush of 3rd.
        val im1 = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(WearImPreview("11111111-1111-1111-1111-111111111111", "Alice", "First", 1, 1_000L)),
        )
        val im2 = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(WearImPreview("11111111-1111-1111-1111-111111111111", "Alice", "Second", 2, 2_000L)),
        )
        val im3 = WearImUnreadSnapshot(connected = true, threads = emptyList())
        assertTrue(WearCompanionPublisher.publishUnreadIms(context, im1))
        now += 400L
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, im2))
        now += 400L
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, im3))
        assertEquals(1, dispatched.size)
        assertEquals(1, scheduled.size)
        assertEquals(WearCompanionPublisher.IM_MIN_INTERVAL_MS - 400L, scheduled.single().first)

        now += WearCompanionPublisher.IM_MIN_INTERVAL_MS - 800L
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertEquals(WearDataLayerPaths.IM_UNREAD_DATA_PATH, dispatched.last().first)
        assertFalse(dispatched.last().third)
        assertTrue(WearCompanionDataMapCodec.unreadImsFromDataMap(dispatched.last().second).threads.isEmpty())

        // 2. Nearby radar (4s cooldown)
        dispatched.clear()
        scheduled.clear()
        val radar1 = WearRadarSnapshot(connected = true, avatars = listOf(WearNearbyAvatar("av-1", "Bob", 10.0)), totalCount = 1)
        val radar2 = WearRadarSnapshot(connected = true, avatars = listOf(WearNearbyAvatar("av-1", "Bob", 5.0)), totalCount = 1)
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, radar1))
        now += 1_000L
        assertFalse(WearCompanionPublisher.publishNearbyRadar(context, radar2))
        assertEquals(WearCompanionPublisher.RADAR_MIN_INTERVAL_MS - 1_000L, scheduled.single().first)
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertEquals(5.0, WearCompanionDataMapCodec.radarFromDataMap(dispatched.last().second).avatars.single().distanceMeters ?: -1.0, 0.01)

        // 3. Routines (1.5s cooldown for list updates without runState change)
        dispatched.clear()
        scheduled.clear()
        val routine1 = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(WearQuickRoutineItem("r1", "Morning", "1 step", "SUN", 1, false)),
            runState = WearRoutineRunState.IDLE,
        )
        val routine2 = WearRoutinesSnapshot(
            connected = true,
            routines = listOf(WearQuickRoutineItem("r2", "Evening", "2 steps", "MOON", 2, false)),
            runState = WearRoutineRunState.IDLE,
        )
        assertTrue(WearCompanionPublisher.publishRoutinesState(context, routine1))
        now += 300L
        assertFalse(WearCompanionPublisher.publishRoutinesState(context, routine2))
        assertEquals(WearCompanionPublisher.ROUTINES_MIN_INTERVAL_MS - 300L, scheduled.single().first)
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertEquals("r2", WearCompanionDataMapCodec.routinesFromDataMap(dispatched.last().second).routines.single().id)

        // 4. Pending offers (1.5s cooldown when dismissing an offer)
        dispatched.clear()
        scheduled.clear()
        val offerItem = WearPendingOfferItem("offer-1", WearOfferKind.LURE, "Alice", "Visit")
        val offer1 = WearOffersSnapshot(connected = true, offers = listOf(offerItem), totalCount = 1)
        val offerCleared = WearOffersSnapshot(connected = true, offers = emptyList(), totalCount = 0)
        assertTrue(WearCompanionPublisher.publishPendingOffers(context, offer1))
        now += 250L
        assertFalse(WearCompanionPublisher.publishPendingOffers(context, offerCleared))
        assertEquals(WearCompanionPublisher.OFFERS_MIN_INTERVAL_MS - 250L, scheduled.single().first)
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertTrue(WearCompanionDataMapCodec.offersFromDataMap(dispatched.last().second).offers.isEmpty())

        // 5. Saved outfits (4s cooldown)
        dispatched.clear()
        scheduled.clear()
        val outfit1 = WearOutfitsSnapshot(
            connected = true,
            activeOutfitId = "o1",
            activeOutfitTitle = "Casual",
            outfits = listOf(WearSavedOutfitItem("o1", "Casual"), WearSavedOutfitItem("o2", "Formal")),
        )
        val outfit2 = outfit1.copy(activeOutfitId = "o2", activeOutfitTitle = "Formal")
        assertTrue(WearCompanionPublisher.publishSavedOutfits(context, outfit1))
        now += 500L
        assertFalse(WearCompanionPublisher.publishSavedOutfits(context, outfit2))
        assertEquals(WearCompanionPublisher.OUTFITS_MIN_INTERVAL_MS - 500L, scheduled.single().first)
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertEquals("o2", WearCompanionDataMapCodec.outfitsFromDataMap(dispatched.last().second).activeOutfitId)

        // 6. Local chat (2s cooldown)
        dispatched.clear()
        scheduled.clear()
        val chat1 = WearLocalChatSnapshot(connected = true, messages = listOf(WearLocalChatMessage(1L, "Alice", "Hi", 1_000L)))
        val chat2 = WearLocalChatSnapshot(connected = true, messages = listOf(WearLocalChatMessage(2L, "Bob", "Yo", 2_000L)))
        assertTrue(WearCompanionPublisher.publishLocalChat(context, chat1))
        now += 500L
        assertFalse(WearCompanionPublisher.publishLocalChat(context, chat2))
        assertEquals(WearCompanionPublisher.LOCAL_CHAT_MIN_INTERVAL_MS - 500L, scheduled.single().first)
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertEquals("Yo", WearCompanionDataMapCodec.localChatFromDataMap(dispatched.last().second).messages.single().text)

        // 7. Active gestures (4s cooldown)
        dispatched.clear()
        scheduled.clear()
        val gest1 = WearGesturesSnapshot(connected = true, gestures = listOf(WearGestureItem("g1", "Wave", "/wave")))
        val gest2 = WearGesturesSnapshot(connected = true, gestures = listOf(WearGestureItem("g2", "Dance", "/dance")))
        assertTrue(WearCompanionPublisher.publishActiveGestures(context, gest1))
        now += 1_000L
        assertFalse(WearCompanionPublisher.publishActiveGestures(context, gest2))
        assertEquals(WearCompanionPublisher.GESTURES_MIN_INTERVAL_MS - 1_000L, scheduled.single().first)
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)
        assertEquals("g2", WearCompanionDataMapCodec.gesturesFromDataMap(dispatched.last().second).gestures.single().itemId)
        assertTrue(cancelledCount >= 7)
    }

    @Test
    fun `companion publisher widens trailing flush under Battery Saver and reschedules if enabled mid-cooldown`() {
        var now = 200_000L
        var constrained = false
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.powerPolicy = WearablePowerPolicy { constrained }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduled += delayMs to task
            {}
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        val chat1 = WearLocalChatSnapshot(connected = true, messages = listOf(WearLocalChatMessage(1L, "Alice", "One", 1_000L)))
        val chat2 = WearLocalChatSnapshot(connected = true, messages = listOf(WearLocalChatMessage(2L, "Alice", "Two", 2_000L)))
        assertTrue(WearCompanionPublisher.publishLocalChat(context, chat1))

        // Defer during normal 2s window -> scheduled for 1.5s remaining.
        now += 500L
        assertFalse(WearCompanionPublisher.publishLocalChat(context, chat2))
        assertEquals(1, scheduled.size)
        assertEquals(WearCompanionPublisher.LOCAL_CHAT_MIN_INTERVAL_MS - 500L, scheduled.single().first)

        // Battery Saver turns on before the 2s timer fires -> firing at 2s reschedules for the remaining 6s of the 8s window.
        constrained = true
        now += scheduled.single().first
        scheduled.single().second.invoke()
        assertEquals(1, dispatched.size)
        assertEquals(2, scheduled.size)
        assertEquals(
            WearCompanionPublisher.CONSTRAINED_LOCAL_CHAT_MIN_INTERVAL_MS - WearCompanionPublisher.LOCAL_CHAT_MIN_INTERVAL_MS,
            scheduled.last().first,
        )

        // Once the full 8s constrained cooldown elapses, trailing flush delivers chat2 with urgent = false.
        now += scheduled.last().first
        scheduled.last().second.invoke()
        assertEquals(2, dispatched.size)
        assertFalse(dispatched.last().third)
        assertEquals("Two", WearCompanionDataMapCodec.localChatFromDataMap(dispatched.last().second).messages.single().text)
    }

    @Test
    fun `companion publisher forceImmediate redaction and disconnect cancel pending flushes and block stale plaintext`() {
        var now = 300_000L
        val dispatched = mutableListOf<Triple<String, DataMap, Boolean>>()
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        var cancelledCount = 0

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.powerPolicy = WearablePowerPolicy { false }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduled += delayMs to task
            { cancelledCount++ }
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, dataMap, urgent ->
            dispatched += Triple(path, dataMap, urgent)
        }

        val im1 = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(WearImPreview("11111111-1111-1111-1111-111111111111", "Alice", "Initial", 1, 1_000L)),
        )
        val im2Plaintext = WearImUnreadSnapshot(
            connected = true,
            threads = listOf(WearImPreview("11111111-1111-1111-1111-111111111111", "Alice", "Secret IM", 2, 2_000L)),
        )
        val imRedacted = WearImUnreadSnapshot(connected = true, threads = emptyList())

        assertTrue(WearCompanionPublisher.publishUnreadIms(context, im1))
        now += 300L
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, im2Plaintext))
        assertEquals(1, scheduled.size)
        assertEquals(0, cancelledCount)

        // Privacy Shield redaction with forceImmediate = true cancels the pending flush and publishes immediately.
        now += 100L
        assertTrue(WearCompanionPublisher.publishUnreadIms(context, imRedacted, forceImmediate = true))
        assertEquals(1, cancelledCount)
        assertEquals(2, dispatched.size)
        assertTrue(dispatched.last().third)
        assertTrue(WearCompanionDataMapCodec.unreadImsFromDataMap(dispatched.last().second).threads.isEmpty())

        // Even if the stale timer callback runs after cooldown, it must NOT emit im2Plaintext.
        now += WearCompanionPublisher.IM_MIN_INTERVAL_MS
        scheduled.single().second.invoke()
        assertEquals(2, dispatched.size)

        // Reverting to the last-published snapshot within cooldown cancels the scheduled trailing flush.
        scheduled.clear()
        cancelledCount = 0
        assertTrue(WearCompanionPublisher.publishUnreadIms(context, imRedacted, forceImmediate = true))
        val dispatchedBeforeRevert = dispatched.size
        now += 200L
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, im1))
        assertEquals(1, scheduled.size)
        now += 100L
        assertFalse(WearCompanionPublisher.publishUnreadIms(context, imRedacted))
        assertEquals(1, cancelledCount)
        now += WearCompanionPublisher.IM_MIN_INTERVAL_MS
        scheduled.single().second.invoke()
        assertEquals(dispatchedBeforeRevert, dispatched.size)
    }

    @Test
    fun `companion publisher onWatchDisconnected and resetForTesting cancel all pending flush timers`() {
        var now = 400_000L
        val dispatched = mutableListOf<String>()
        val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
        var cancelledCount = 0

        WearPresencePublisher.clockMs = { now }
        WearPresencePublisher.availabilityChecker = WearableAvailabilityChecker { true }
        WearPresencePublisher.powerPolicy = WearablePowerPolicy { false }
        WearPresencePublisher.markWatchConnected()
        WearPresencePublisher.trailingFlushScheduler = { delayMs, task ->
            scheduled += delayMs to task
            { cancelledCount++ }
        }
        WearPresencePublisher.dataGateway = WearableDataGateway { _, path, _, _ ->
            dispatched += path
        }

        val chat1 = WearLocalChatSnapshot(connected = true, messages = listOf(WearLocalChatMessage(1L, "Alice", "A", 1_000L)))
        val chat2 = WearLocalChatSnapshot(connected = true, messages = listOf(WearLocalChatMessage(2L, "Alice", "B", 2_000L)))
        val radar1 = WearRadarSnapshot(connected = true, avatars = listOf(WearNearbyAvatar("av-1", "Bob", 10.0)), totalCount = 1)
        val radar2 = WearRadarSnapshot(connected = true, avatars = listOf(WearNearbyAvatar("av-1", "Bob", 4.0)), totalCount = 1)

        assertTrue(WearCompanionPublisher.publishLocalChat(context, chat1))
        assertTrue(WearCompanionPublisher.publishNearbyRadar(context, radar1))
        now += 200L
        assertFalse(WearCompanionPublisher.publishLocalChat(context, chat2))
        assertFalse(WearCompanionPublisher.publishNearbyRadar(context, radar2))
        assertEquals(2, scheduled.size)
        assertEquals(0, cancelledCount)

        // Watch disconnect cancels all pending companion flush timers and suppresses stale callbacks.
        WearPresencePublisher.markWatchDisconnected()
        assertEquals(2, cancelledCount)
        now += 20_000L
        scheduled.forEach { it.second.invoke() }
        assertEquals(2, dispatched.size)

        // Reconnect, schedule another pending flush, and verify resetForTesting cancels it.
        scheduled.clear()
        cancelledCount = 0
        WearPresencePublisher.markWatchConnected()
        assertTrue(WearCompanionPublisher.publishLocalChat(context, chat1))
        now += 200L
        assertFalse(WearCompanionPublisher.publishLocalChat(context, chat2))
        assertEquals(1, scheduled.size)
        WearCompanionPublisher.resetForTesting()
        assertEquals(1, cancelledCount)
    }

    @Test
    fun `isWearConnectionTransition detects transitions into and out of ConnectionState CONNECTED`() {
        assertFalse(isWearConnectionTransition(previousConnected = null, currentState = ConnectionState.DISCONNECTED))
        assertFalse(isWearConnectionTransition(previousConnected = null, currentState = ConnectionState.CONNECTED))
        assertFalse(isWearConnectionTransition(previousConnected = true, currentState = ConnectionState.CONNECTED))
        assertFalse(isWearConnectionTransition(previousConnected = false, currentState = ConnectionState.DISCONNECTED))
        assertFalse(isWearConnectionTransition(previousConnected = false, currentState = ConnectionState.CONNECTING))
        assertTrue(isWearConnectionTransition(previousConnected = true, currentState = ConnectionState.DISCONNECTED))
        assertTrue(isWearConnectionTransition(previousConnected = true, currentState = ConnectionState.CONNECTING))
        assertTrue(isWearConnectionTransition(previousConnected = false, currentState = ConnectionState.CONNECTED))
    }
}
