package app.linkpoint.viewer

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.viewer.wear.WearCompanionPrivacyPolicy
import app.linkpoint.viewer.wear.WearCompanionSnapshotMapper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RlvaNearbyFilterTest {

    private val alice = NearbyAvatar(
        id = UUID(0L, 1001L),
        name = "Alice Resident",
        x = 132,
        y = 128,
        z = 25,
        distance = 4.0,
    )

    private val bob = NearbyAvatar(
        id = UUID(0L, 1002L),
        name = "Bob Resident",
        x = 140,
        y = 128,
        z = 25,
        distance = 12.0,
    )

    @Test
    fun hidesVisibleNearbyWhenShowNearbyRestrictedAndRestoresOnLiftWithoutMutatingRaw() = runTest {
        val rlva = RlvaEngine(enabled = true)
        val rawNearby = MutableStateFlow(listOf(alice, bob))
        val rlvaEnabled = MutableStateFlow(true)
        val rlvaRestrictions = MutableStateFlow(rlva.activeRestrictions())
        val filter = RlvaNearbyFilter(
            rawNearby = rawNearby,
            rlvaEnabled = rlvaEnabled,
            rlvaRestrictions = rlvaRestrictions,
            canShowNearbyProvider = { rlva.canShowNearby() },
        )

        assertTrue(filter.canShowNearby.value)
        assertEquals(listOf(alice, bob), filter.visibleNearby.value)
        assertTrue(filter.canShowNearby.first())
        assertEquals(listOf(alice, bob), filter.visibleNearby.first())

        val collarId = UUID.randomUUID()
        val _ = rlva.processCommand(collarId, "Collar", "@shownearby=n")
        rlvaRestrictions.value = rlva.activeRestrictions()

        assertFalse(filter.canShowNearby.value)
        assertTrue(filter.visibleNearby.value.isEmpty())
        assertFalse(filter.canShowNearby.first())
        assertTrue(filter.visibleNearby.first().isEmpty())
        // Raw nearby flow must remain untouched for protocol/render/name resolution.
        assertEquals(listOf(alice, bob), rawNearby.value)

        // Disabling RLVa bypasses active locks immediately.
        rlvaEnabled.value = false
        assertTrue(filter.canShowNearby.value)
        assertEquals(listOf(alice, bob), filter.visibleNearby.value)

        // Re-enabling RLVa re-applies @shownearby=n.
        rlvaEnabled.value = true
        assertFalse(filter.canShowNearby.value)
        assertTrue(filter.visibleNearby.value.isEmpty())

        // Lifting @shownearby=y restores live nearby avatars.
        val _ = rlva.processCommand(collarId, "Collar", "@shownearby=y")
        rlvaRestrictions.value = rlva.activeRestrictions()
        assertTrue(filter.canShowNearby.value)
        assertEquals(listOf(alice, bob), filter.visibleNearby.value)
        assertTrue(filter.canShowNearby.first())
        assertEquals(listOf(alice, bob), filter.visibleNearby.first())
    }

    @Test
    fun wearCompanionPrivacyPolicyAndRadarMapperRedactWhenShowNearbyBlocked() {
        val restrictedPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = true,
            canShowLocation = true,
            canShowNearby = false,
        )
        assertTrue(restrictedPolicy.hideNearby)
        assertFalse(restrictedPolicy.hideNames)
        assertFalse(restrictedPolicy.hideLocation)

        val restrictedSnapshot = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = listOf(alice, bob),
            privacyPolicy = restrictedPolicy,
        )
        assertTrue(restrictedSnapshot.connected)
        assertTrue(restrictedSnapshot.avatars.isEmpty())
        assertEquals(0, restrictedSnapshot.totalCount)

        val restoredPolicy = WearCompanionPrivacyPolicy.resolve(
            privacyShieldActive = false,
            canShowNames = true,
            canShowLocation = true,
            canShowNearby = true,
        )
        assertFalse(restoredPolicy.hideNearby)

        val restoredSnapshot = WearCompanionSnapshotMapper.mapNearbyRadar(
            connectionState = ConnectionState.CONNECTED,
            nearby = listOf(alice, bob),
            privacyPolicy = restoredPolicy,
        )
        assertTrue(restoredSnapshot.connected)
        assertEquals(2, restoredSnapshot.totalCount)
        assertEquals(2, restoredSnapshot.avatars.size)
    }
}
