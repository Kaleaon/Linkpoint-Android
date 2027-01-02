package app.linkpoint.core

import app.linkpoint.core.scene.AssetBlacklistStore
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.GriefGuardAnomalyKind
import app.linkpoint.core.scene.GriefGuardCoordinator
import app.linkpoint.core.scene.GriefGuardIncident
import app.linkpoint.core.scene.GriefGuardIncidentDetail
import app.linkpoint.core.scene.SafetyWatchlistCodec
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistStore
import app.linkpoint.core.scene.SafetyWatchlistTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class SafetyWatchlistStoreTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun codecRoundTripsEntriesAndFiltersInvalidOrDuplicateUuids() {
        val alice = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val bob = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val entries = listOf(
            SafetyWatchlistEntry(
                avatarId = alice,
                displayName = "Vex Crasher",
                tier = SafetyWatchlistTier.HOSTILE,
                anomalyTags = setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD, GriefGuardAnomalyKind.SOUND_SPAM),
                note = "Repeated club raid",
                createdAtMs = 1_000L,
                expiresAtMs = 9_000L,
            ),
            SafetyWatchlistEntry(
                avatarId = bob,
                displayName = "Nyx Spammer",
                tier = SafetyWatchlistTier.BAN_ON_SIGHT,
                anomalyTags = setOf(GriefGuardAnomalyKind.AVATAR_CRASHER_ARC),
                note = "",
                createdAtMs = 2_000L,
                expiresAtMs = null,
            ),
        )

        val encoded = SafetyWatchlistCodec.encode(entries)
        val decoded = SafetyWatchlistCodec.decode(encoded)
        assertEquals(2, decoded.size)
        assertEquals(entries[0], decoded[0])
        assertEquals(entries[1], decoded[1])

        val malformed = """
            [
              {"avatarId":"00000000-0000-0000-0000-000000000000","displayName":"Zero"},
              {"avatarId":"not-a-uuid","displayName":"Bad"},
              {"avatarId":"$alice","displayName":"First","tier":"ban_on_sight","anomalyTags":["PARTICLE_FLOOD","UNKNOWN_TAG"]},
              {"avatarId":"$alice","displayName":"Duplicate","tier":"watch"}
            ]
        """.trimIndent()
        val filtered = SafetyWatchlistCodec.decode(malformed)
        assertEquals(1, filtered.size)
        assertEquals("First", filtered[0].displayName)
        assertEquals(SafetyWatchlistTier.BAN_ON_SIGHT, filtered[0].tier)
        assertEquals(setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD), filtered[0].anomalyTags)
    }

    @Test
    fun storeRejectsSelfAvatarAndZeroUuidAcrossAllMutations() {
        val selfId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val otherId = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
        val store = SafetyWatchlistStore(clock = { 5_000L })

        assertFalse(
            store.upsert(
                SafetyWatchlistEntry(avatarId = selfId, displayName = "Me", createdAtMs = 1_000L),
                selfAvatarId = selfId,
            ),
        )
        assertFalse(
            store.upsert(
                SafetyWatchlistEntry(avatarId = SafetyWatchlistStore.ZERO_UUID, displayName = "Zero", createdAtMs = 1_000L),
                selfAvatarId = selfId,
            ),
        )
        assertTrue(store.state.value.isEmpty)

        store.load(
            newEntries = listOf(
                SafetyWatchlistEntry(avatarId = selfId, displayName = "Me", createdAtMs = 1_000L),
                SafetyWatchlistEntry(avatarId = otherId, displayName = "Griefer", createdAtMs = 1_000L),
            ),
            selfAvatarId = selfId,
        )
        assertEquals(setOf(otherId), store.state.value.avatarIds)
        assertFalse(store.isWatchlisted(selfId))
        assertTrue(store.isWatchlisted(otherId))
    }

    @Test
    fun storePromotesGriefGuardIncidentAndMergesAnomalyTags() {
        val selfId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
        val offenderId = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
        val objectId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
        var nowMs = 10_000L
        val store = SafetyWatchlistStore(clock = { nowMs })

        val particleIncident = GriefGuardIncident(
            id = 1L,
            targetId = objectId,
            targetType = AssetBlacklistType.OBJECT,
            offenderId = offenderId,
            offenderName = "Vex Crasher",
            objectId = objectId,
            objectName = "Particle Bomb",
            reason = GriefGuardAnomalyKind.PARTICLE_FLOOD,
            detail = GriefGuardIncidentDetail.ParticleFlood(spriteCount = 400, budgetSharePercent = 90),
            timestampMs = nowMs,
            regionName = "Club Neon",
        )
        val promoted = store.promoteFromIncident(
            incident = particleIncident,
            selfAvatarId = selfId,
        )
        assertNotNull(promoted)
        assertEquals(offenderId, promoted!!.avatarId)
        assertEquals("Vex Crasher", promoted.displayName)
        assertEquals(SafetyWatchlistTier.HOSTILE, promoted.tier)
        assertEquals(setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD), promoted.anomalyTags)

        nowMs = 20_000L
        val chatIncident = particleIncident.copy(
            id = 2L,
            reason = GriefGuardAnomalyKind.CHAT_FLOOD,
        )
        val merged = store.promoteFromIncident(
            incident = chatIncident,
            selfAvatarId = selfId,
        )
        assertNotNull(merged)
        assertEquals(SafetyWatchlistTier.HOSTILE, merged!!.tier)
        assertEquals(
            setOf(GriefGuardAnomalyKind.PARTICLE_FLOOD, GriefGuardAnomalyKind.CHAT_FLOOD),
            merged.anomalyTags,
        )

        val selfIncident = particleIncident.copy(offenderId = selfId)
        assertNull(store.promoteFromIncident(incident = selfIncident, selfAvatarId = selfId))
    }

    @Test
    fun storePrunesExpiredEntriesAndMarksGriefGuardIncidentPromoted() {
        var nowMs = 1_000L
        val offenderId = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee")
        val objectId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff")
        val blacklist = AssetBlacklistStore()
        val griefGuard = GriefGuardCoordinator(
            blacklistStore = blacklist,
            clock = { nowMs },
            nameResolver = { if (it == offenderId) "Repeat Spammer" else null },
        )
        val incident = griefGuard.recordParticleEmission(
            objectId = objectId,
            ownerId = offenderId,
            spriteCount = 400,
            maxParticles = 400,
            objectName = "Spammer Emitter",
        )
        assertNotNull(incident)
        assertFalse(griefGuard.state.value.incidents.first().promotedWatchlist)

        val store = SafetyWatchlistStore(clock = { nowMs })
        val entry = store.promoteFromIncident(
            incident = incident!!,
            expiresAtMs = 5_000L,
        )
        assertNotNull(entry)
        griefGuard.markPromotedWatchlist(targetId = incident.targetId, offenderId = offenderId)
        assertTrue(griefGuard.state.value.incidents.first().promotedWatchlist)

        assertTrue(store.isWatchlisted(offenderId, nowMs = 4_999L))
        assertFalse(store.isWatchlisted(offenderId, nowMs = 5_000L))
        assertEquals(1, store.pruneExpired(nowMs = 5_000L))
        assertTrue(store.state.value.isEmpty)
    }
}
