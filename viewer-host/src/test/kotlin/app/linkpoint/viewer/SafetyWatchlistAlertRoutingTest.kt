package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.viewer.audio.SpokenAlertEvent
import app.linkpoint.viewer.audio.UiSoundCooldownBucket
import app.linkpoint.viewer.audio.UiSoundEffect
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class SafetyWatchlistAlertRoutingTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun classifyRadarPresenceWithWatchlistUsesDedicatedWatchlistSoundAndCooldown() {
        val offenderId = UUID.randomUUID()
        val entry = SafetyWatchlistEntry(
            avatarId = offenderId,
            displayName = "Griefer Prime",
            tier = SafetyWatchlistTier.BAN_ON_SIGHT,
            anomalyTags = setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD),
            createdAtMs = 1_000L,
        )
        val event = RadarPresenceEvent(
            avatarId = offenderId,
            displayName = "Griefer Prime",
            zone = RadarPresenceZone.REGION,
            transition = RadarPresenceTransition.ENTER,
            distanceMeters = 42.0,
            timestampMs = 1_000L,
        )

        val classification = AlertEventClassifier.classifyRadarPresence(event, watchlistEntry = entry)

        assertEquals(UiSoundEffect.RADAR_WATCHLIST_ALERT, classification.soundEffect)
        assertEquals(UiSoundCooldownBucket.RADAR_WATCHLIST_ALERT, classification.cooldownBucket)
        assertEquals(AlertBackgroundChannel.RADAR_ALERTS, classification.backgroundChannel)
        assertEquals(offenderId, classification.senderId)
        assertTrue(classification.respectDoNotDisturb)
        assertEquals(AlertPriority.HIGH, classification.priority)
    }

    @Test
    fun watchlistEntryOverridesDisabledGenericRegionEntryAlertsAndRespectsRlvaAndPrivacyShield() {
        val offenderId = UUID.randomUUID()
        val entry = SafetyWatchlistEntry(
            avatarId = offenderId,
            displayName = "Kaelen Voss",
            tier = SafetyWatchlistTier.HOSTILE,
            createdAtMs = 1_000L,
        )
        val enterEvent = RadarPresenceEvent(
            avatarId = offenderId,
            displayName = "Kaelen Voss",
            zone = RadarPresenceZone.REGION,
            transition = RadarPresenceTransition.ENTER,
            distanceMeters = 30.0,
            timestampMs = 2_000L,
        )
        val leaveEvent = enterEvent.copy(transition = RadarPresenceTransition.LEAVE)

        assertFalse(
            RadarAlertFormatter.shouldSuppress(
                event = enterEvent,
                mutedIds = setOf(offenderId),
                chatRangeEnabled = false,
                drawDistanceEnabled = false,
                regionEnabled = false,
                watchlistEntry = entry,
                nowMs = 2_000L,
            ),
        )
        assertTrue(
            RadarAlertFormatter.shouldSuppress(
                event = leaveEvent,
                mutedIds = emptySet(),
                chatRangeEnabled = false,
                drawDistanceEnabled = false,
                regionEnabled = false,
                watchlistEntry = entry,
                nowMs = 2_000L,
            ),
        )

        val chatRangeEnterEvent = enterEvent.copy(
            zone = RadarPresenceZone.CHAT_RANGE,
            distanceMeters = 12.0,
        )
        val fullMsg = RadarAlertFormatter.formatWatchlistMessage(
            event = chatRangeEnterEvent,
            tier = entry.tier,
            canShowNames = true,
            canShowLocation = true,
        )
        assertTrue(fullMsg.contains("Kaelen Voss"))
        assertTrue(fullMsg.contains("Hostile"))
        assertTrue(fullMsg.contains("12m"))

        val rlvaHiddenMsg = RadarAlertFormatter.formatWatchlistMessage(
            event = chatRangeEnterEvent,
            tier = entry.tier,
            canShowNames = false,
            canShowLocation = false,
        )
        assertFalse(rlvaHiddenMsg.contains("Kaelen Voss"))
        assertFalse(rlvaHiddenMsg.contains(offenderId.toString()))
        assertFalse(rlvaHiddenMsg.contains("12m"))
    }

    @Test
    fun foregroundAlertRouterEmitsDedicatedWatchlistAudioAndSpokenAlert() = runTest {
        val offenderId = UUID.randomUUID()
        val entry = SafetyWatchlistEntry(
            avatarId = offenderId,
            displayName = "Vex Disruptor",
            tier = SafetyWatchlistTier.BAN_ON_SIGHT,
            createdAtMs = 1_000L,
        )
        val radarEvents = MutableSharedFlow<RadarPresenceEvent>(extraBufferCapacity = 4)
        val playedEffects = mutableListOf<UiSoundEffect>()
        val spokenEvents = mutableListOf<SpokenAlertEvent>()

        val router = ForegroundAlertRouter(
            scope = backgroundScope,
            chat = MutableStateFlow(emptyList()),
            groupChat = MutableStateFlow(emptyMap()),
            conferenceChat = MutableStateFlow(emptyMap()),
            offers = MutableStateFlow(emptyList()),
            dialogs = MutableStateFlow(emptyList()),
            scriptPermissions = MutableStateFlow(emptyList()),
            paymentNotices = MutableStateFlow(emptyList()),
            groupNotices = MutableStateFlow(emptyList()),
            playSound = { effect, _, _, _, _, _ -> playedEffects += effect },
            radarPresenceEvents = radarEvents,
            shouldPlayRadarPresenceSound = { event ->
                !RadarAlertFormatter.shouldSuppress(
                    event = event,
                    mutedIds = emptySet(),
                    chatRangeEnabled = false,
                    drawDistanceEnabled = false,
                    regionEnabled = false,
                    watchlistEntry = if (event.avatarId == offenderId) entry else null,
                    nowMs = 2_000L,
                )
            },
            onSpokenAlert = { spokenEvents += it },
            resolveWatchlistEntry = { id -> if (id == offenderId) entry else null },
        )
        router.start()
        runCurrent()

        radarEvents.emit(
            RadarPresenceEvent(
                avatarId = offenderId,
                displayName = "Vex Disruptor",
                zone = RadarPresenceZone.REGION,
                transition = RadarPresenceTransition.ENTER,
                distanceMeters = 45.0,
                timestampMs = 2_000L,
            ),
        )
        runCurrent()

        assertEquals(listOf(UiSoundEffect.RADAR_WATCHLIST_ALERT), playedEffects)
        assertEquals(1, spokenEvents.size)
        val spoken = spokenEvents.single() as SpokenAlertEvent.RadarPresence
        assertEquals(SafetyWatchlistTier.BAN_ON_SIGHT, spoken.watchlistTier)
    }
}
