package app.linkpoint.viewer.widgets

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.service.quicksettings.Tile
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SessionPresenceSnapshot
import app.linkpoint.viewer.SessionPresenceStore
import app.linkpoint.viewer.SessionPresenceThrottler
import app.linkpoint.viewer.ViewerService
import app.linkpoint.viewer.tiles.handleAwayTileClick
import app.linkpoint.viewer.tiles.handleVoiceMuteTileClick
import app.linkpoint.viewer.tiles.mapAwayTileState
import app.linkpoint.viewer.tiles.mapVoiceMuteTileState
import app.linkpoint.viewer.tiles.nextAwayToggleStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class PresenceWidgetAndTilesTest {
    private class StubContext : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this
    }

    private class FakeIntent(
        private val strings: MutableMap<String, String?> = mutableMapOf(),
    ) : Intent() {
        override fun getStringExtra(name: String?): String? = strings[name]

        override fun removeExtra(name: String?) {
            strings.remove(name)
        }
    }

    @Before
    fun setUp() {
        SessionPresenceStore.resetForTesting()
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @After
    fun tearDown() {
        SessionPresenceStore.resetForTesting()
        ViewerService.isRunning = false
        ViewerService.activeInstance = null
    }

    @Test
    fun `throttler deduplicates identical snapshots and rate-limits friend count churn`() {
        val throttler = SessionPresenceThrottler(minIntervalMs = 1_000L)
        val initial = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 3,
            unreadImCount = 0,
            voiceActive = false,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )

        // First snapshot always emits immediately.
        assertEquals(initial, throttler.submit(initial, nowMs = 10_000L))
        // Identical duplicate is suppressed.
        assertNull(throttler.submit(initial, nowMs = 10_100L))

        // Rapid friend-count churn within 1s window is throttled, retaining only latest pending.
        assertNull(throttler.submit(initial.copy(onlineFriendsCount = 4), nowMs = 10_200L))
        assertNull(throttler.submit(initial.copy(onlineFriendsCount = 7), nowMs = 10_500L))
        assertTrue(throttler.hasPending())
        assertNull(throttler.flushIfDue(nowMs = 10_999L))

        // Once minIntervalMs elapses, flush emits the latest coalesced count (7).
        val flushed = throttler.flushIfDue(nowMs = 11_000L)
        assertEquals(7, flushed?.onlineFriendsCount)
        assertFalse(throttler.hasPending())
    }

    @Test
    fun `throttler bypasses cooldown for region change, unread IM arrival, voice mute, away, and offline`() {
        val throttler = SessionPresenceThrottler(minIntervalMs = 5_000L)
        val base = SessionPresenceSnapshot(
            connected = true,
            regionName = "Ahern",
            onlineFriendsCount = 5,
            unreadImCount = 0,
            voiceActive = true,
            voiceMuted = false,
            presenceStatus = PresenceStatus.ONLINE,
        )
        assertNotNull(throttler.submit(base, nowMs = 1_000L))

        // Region change bypasses throttle immediately.
        val moved = base.copy(regionName = "Morris")
        assertEquals(moved, throttler.submit(moved, nowMs = 1_050L))

        // Unread IM arrival bypasses throttle immediately.
        val withIm = moved.copy(unreadImCount = 2)
        assertEquals(withIm, throttler.submit(withIm, nowMs = 1_100L))

        // Voice mute toggle bypasses throttle immediately.
        val muted = withIm.copy(voiceMuted = true)
        assertEquals(muted, throttler.submit(muted, nowMs = 1_150L))

        // Away toggle bypasses throttle immediately.
        val away = muted.copy(presenceStatus = PresenceStatus.AWAY)
        assertEquals(away, throttler.submit(away, nowMs = 1_200L))

        // Disconnect bypasses throttle and normalizes to OFFLINE.
        val offline = throttler.submit(away.copy(connected = false), nowMs = 1_250L)
        assertEquals(SessionPresenceSnapshot.OFFLINE, offline)
    }

    @Test
    fun `ViewerService publishPresenceSnapshot triggers widget and tile refresh on region change and unread IM`() {
        val context = StubContext()
        var now = 1_000L
        val widgetSnapshots = mutableListOf<SessionPresenceSnapshot>()
        val tileSnapshots = mutableListOf<SessionPresenceSnapshot>()

        SessionPresenceStore.clockMs = { now }
        SessionPresenceStore.widgetRefreshDispatcher = { _, snap -> widgetSnapshots += snap }
        SessionPresenceStore.tileRefreshDispatcher = { _, snap -> tileSnapshots += snap }

        ViewerService.isRunning = true

        // Initial connected state.
        assertTrue(
            ViewerService.publishPresenceSnapshot(
                context = context,
                connectionState = ConnectionState.CONNECTED,
                regionName = "Ahern",
                onlineFriendsCount = 4,
                unreadImCount = 0,
                voiceActive = false,
                voiceMuted = false,
                presenceStatus = PresenceStatus.ONLINE,
            ),
        )
        assertEquals(1, widgetSnapshots.size)
        assertEquals("Ahern", widgetSnapshots.last().regionName)

        // Region change triggers immediate widget & tile push refresh.
        now = 1_100L
        assertTrue(
            ViewerService.publishPresenceSnapshot(
                context = context,
                connectionState = ConnectionState.CONNECTED,
                regionName = "Sandbox Cordova",
                onlineFriendsCount = 4,
                unreadImCount = 0,
                voiceActive = false,
                voiceMuted = false,
                presenceStatus = PresenceStatus.ONLINE,
            ),
        )
        assertEquals(2, widgetSnapshots.size)
        assertEquals("Sandbox Cordova", widgetSnapshots.last().regionName)
        assertEquals(2, tileSnapshots.size)

        // Unread IM arrival triggers immediate widget & tile push refresh.
        now = 1_150L
        assertTrue(
            ViewerService.publishPresenceSnapshot(
                context = context,
                connectionState = ConnectionState.CONNECTED,
                regionName = "Sandbox Cordova",
                onlineFriendsCount = 4,
                unreadImCount = 3,
                voiceActive = false,
                voiceMuted = false,
                presenceStatus = PresenceStatus.ONLINE,
            ),
        )
        assertEquals(3, widgetSnapshots.size)
        assertEquals(3, widgetSnapshots.last().unreadImCount)

        // Disconnecting pushes OFFLINE immediately.
        now = 1_200L
        ViewerService.isRunning = false
        assertTrue(
            ViewerService.publishPresenceSnapshot(
                context = context,
                connectionState = ConnectionState.DISCONNECTED,
                regionName = "Sandbox Cordova",
                onlineFriendsCount = 4,
                unreadImCount = 3,
                voiceActive = true,
                voiceMuted = false,
                presenceStatus = PresenceStatus.AWAY,
            ),
        )
        assertEquals(SessionPresenceSnapshot.OFFLINE, widgetSnapshots.last())
        assertEquals(SessionPresenceSnapshot.OFFLINE, SessionPresenceStore.snapshot.value)
    }

    @Test
    fun `mapWidgetPresentation formats connected, unknown region, unread IM badge, and offline states`() {
        val offline = mapWidgetPresentation(SessionPresenceSnapshot.OFFLINE)
        assertFalse(offline.isConnected)
        assertEquals("Offline", offline.regionTitle)
        assertEquals("Offline", offline.statusBadge)
        assertEquals("—", offline.friendsSummary)
        assertNull(offline.unreadImBadge)

        val unknownRegion = mapWidgetPresentation(
            SessionPresenceSnapshot(
                connected = true,
                regionName = "   ",
                onlineFriendsCount = 1,
                unreadImCount = 0,
            ),
        )
        assertTrue(unknownRegion.isConnected)
        assertEquals("—", unknownRegion.regionTitle)
        assertEquals("Online", unknownRegion.statusBadge)
        assertEquals("1 friend online", unknownRegion.friendsSummary)
        assertNull(unknownRegion.unreadImBadge)

        val busyWithManyIms = mapWidgetPresentation(
            SessionPresenceSnapshot(
                connected = true,
                regionName = "Caledon",
                onlineFriendsCount = 12,
                unreadImCount = 142,
                presenceStatus = PresenceStatus.BUSY,
            ),
        )
        assertEquals("Caledon", busyWithManyIms.regionTitle)
        assertEquals("Busy", busyWithManyIms.statusBadge)
        assertTrue(busyWithManyIms.isAway)
        assertEquals("12 friends online", busyWithManyIms.friendsSummary)
        assertEquals("99+", busyWithManyIms.unreadImBadge)
    }

    @Test
    fun `PresenceWidgetDeepLink parses and clears World, Chat, and People destinations`() {
        for (dest in PresenceWidgetDestination.entries) {
            val intent = FakeIntent(
                mutableMapOf(PresenceWidgetDeepLink.EXTRA_WIDGET_DESTINATION to dest.wireValue),
            )
            assertEquals(dest, PresenceWidgetDeepLink.parseFromIntent(intent))
            PresenceWidgetDeepLink.clearFromIntent(intent)
            assertNull(PresenceWidgetDeepLink.parseFromIntent(intent))
        }
        assertNull(PresenceWidgetDeepLink.parseFromIntent(FakeIntent(mutableMapOf())))
    }

    @Test
    fun `mapVoiceMuteTileState maps offline, voice-off, live unmuted, and live muted states`() {
        val offline = mapVoiceMuteTileState(SessionPresenceSnapshot.OFFLINE)
        assertEquals(Tile.STATE_UNAVAILABLE, offline.state)
        assertEquals("Offline", offline.subtitle)
        assertEquals(R.drawable.ic_qs_voice_mic_off, offline.iconRes)

        val voiceOff = mapVoiceMuteTileState(
            SessionPresenceSnapshot(connected = true, regionName = "Ahern", voiceActive = false),
        )
        assertEquals(Tile.STATE_UNAVAILABLE, voiceOff.state)
        assertEquals("Voice off", voiceOff.subtitle)

        val liveUnmuted = mapVoiceMuteTileState(
            SessionPresenceSnapshot(connected = true, regionName = "Ahern", voiceActive = true, voiceMuted = false),
        )
        assertEquals(Tile.STATE_ACTIVE, liveUnmuted.state)
        assertEquals("Mic live", liveUnmuted.subtitle)
        assertEquals(R.drawable.ic_qs_voice_mic, liveUnmuted.iconRes)

        val liveMuted = mapVoiceMuteTileState(
            SessionPresenceSnapshot(connected = true, regionName = "Ahern", voiceActive = true, voiceMuted = true),
        )
        assertEquals(Tile.STATE_INACTIVE, liveMuted.state)
        assertEquals("Muted", liveMuted.subtitle)
        assertEquals(R.drawable.ic_qs_voice_mic_off, liveMuted.iconRes)
    }

    @Test
    fun `mapAwayTileState maps offline, online, away, and busy states`() {
        val offline = mapAwayTileState(SessionPresenceSnapshot.OFFLINE)
        assertEquals(Tile.STATE_UNAVAILABLE, offline.state)
        assertEquals("Offline", offline.subtitle)

        val online = mapAwayTileState(
            SessionPresenceSnapshot(connected = true, presenceStatus = PresenceStatus.ONLINE),
        )
        assertEquals(Tile.STATE_INACTIVE, online.state)
        assertEquals("Online", online.subtitle)
        assertEquals(R.drawable.ic_qs_presence_online, online.iconRes)

        val away = mapAwayTileState(
            SessionPresenceSnapshot(connected = true, presenceStatus = PresenceStatus.AWAY),
        )
        assertEquals(Tile.STATE_ACTIVE, away.state)
        assertEquals("Away", away.subtitle)
        assertEquals(R.drawable.ic_qs_presence_away, away.iconRes)

        val busy = mapAwayTileState(
            SessionPresenceSnapshot(connected = true, presenceStatus = PresenceStatus.BUSY),
        )
        assertEquals(Tile.STATE_ACTIVE, busy.state)
        assertEquals("Busy", busy.subtitle)
        assertEquals("Linkpoint Busy", busy.label)
    }

    @Test
    fun `Quick Settings click handlers toggle voice mute and away cleanly when connected and no-op when offline`() {
        var muteCalls = 0
        assertFalse(handleVoiceMuteTileClick(SessionPresenceSnapshot.OFFLINE) { muteCalls++ })
        assertFalse(
            handleVoiceMuteTileClick(
                SessionPresenceSnapshot(connected = true, voiceActive = false),
            ) { muteCalls++ },
        )
        assertEquals(0, muteCalls)

        assertTrue(
            handleVoiceMuteTileClick(
                SessionPresenceSnapshot(connected = true, voiceActive = true, voiceMuted = false),
            ) { muteCalls++ },
        )
        assertEquals(1, muteCalls)

        val setStatuses = mutableListOf<PresenceStatus>()
        assertNull(handleAwayTileClick(SessionPresenceSnapshot.OFFLINE) { setStatuses += it })
        assertTrue(setStatuses.isEmpty())

        assertEquals(
            PresenceStatus.AWAY,
            handleAwayTileClick(
                SessionPresenceSnapshot(connected = true, presenceStatus = PresenceStatus.ONLINE),
            ) { setStatuses += it },
        )
        assertEquals(
            PresenceStatus.ONLINE,
            handleAwayTileClick(
                SessionPresenceSnapshot(connected = true, presenceStatus = PresenceStatus.AWAY),
            ) { setStatuses += it },
        )
        assertEquals(PresenceStatus.ONLINE, nextAwayToggleStatus(PresenceStatus.BUSY))
        assertEquals(listOf(PresenceStatus.AWAY, PresenceStatus.ONLINE), setStatuses)
    }

    @Test
    fun `AndroidManifest registers Glance widget receiver, both QS tiles, and push-only widget metadata`() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.isFile)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)

        val receiverNames = mutableSetOf<String>()
        val receivers = doc.getElementsByTagName("receiver")
        for (i in 0 until receivers.length) {
            receivers.item(i).attributes?.getNamedItem("android:name")?.nodeValue?.let { receiverNames += it }
        }
        assertTrue(
            "Manifest must register PresenceGlanceWidgetReceiver",
            "app.linkpoint.viewer.widgets.PresenceGlanceWidgetReceiver" in receiverNames,
        )

        val tilePermissions = mutableMapOf<String, String>()
        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val attrs = services.item(i).attributes ?: continue
            val name = attrs.getNamedItem("android:name")?.nodeValue ?: continue
            val perm = attrs.getNamedItem("android:permission")?.nodeValue ?: ""
            tilePermissions[name] = perm
        }
        assertEquals(
            "android.permission.BIND_QUICK_SETTINGS_TILE",
            tilePermissions["app.linkpoint.viewer.tiles.LinkpointVoiceMuteTileService"],
        )
        assertEquals(
            "android.permission.BIND_QUICK_SETTINGS_TILE",
            tilePermissions["app.linkpoint.viewer.tiles.LinkpointAwayTileService"],
        )

        val widgetInfoFile = resolveAppFile("src/main/res/xml/presence_widget_info.xml")
        assertTrue("presence_widget_info.xml must exist", widgetInfoFile.isFile)
        val widgetInfoText = widgetInfoFile.readText()
        assertTrue(
            "Glance widget must be strictly push-driven (updatePeriodMillis=\"0\")",
            widgetInfoText.contains("""android:updatePeriodMillis="0""""),
        )
    }

    private fun resolveAppFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
        )
        return candidates.firstOrNull { it.exists() } ?: candidates.first()
    }
}
