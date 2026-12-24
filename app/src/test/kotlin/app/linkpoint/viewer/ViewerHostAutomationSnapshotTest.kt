package app.linkpoint.viewer

import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.RegionRatingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ViewerHostAutomationSnapshotTest {

    @Test
    fun `buildAutomationContextSnapshot maps maturity, crowd, friends, contact sets, and local clock`() {
        val vipId = UUID.fromString("11111111-1111-1111-1111-111111111111")
        val onlineFriendId = UUID.fromString("22222222-2222-2222-2222-222222222222")
        val strangerId = UUID.fromString("33333333-3333-3333-3333-333333333333")

        val friends = listOf(
            Friend(id = vipId, name = "Aria Vance", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(id = onlineFriendId, name = "Kai Sol", online = true, rightsGiven = 0, rightsHas = 0),
        )
        val nearby = listOf(
            NearbyAvatar(id = vipId, name = "Aria Vance", x = 128, y = 128, z = 25, distance = 8.0),
            NearbyAvatar(id = strangerId, name = "Visitor", x = 140, y = 128, z = 25, distance = 15.0),
        )
        val contactSets = ContactSetState(
            sets = listOf(
                ContactSet(
                    id = "close_friends",
                    name = "Close Friends",
                    memberIds = listOf(vipId.toString()),
                ),
                ContactSet(
                    id = "builders",
                    name = "Builders",
                    memberIds = listOf(onlineFriendId.toString()),
                ),
            ),
        )

        val snapshot = buildAutomationContextSnapshot(
            regionName = "Neon Club",
            regionHandle = 42L,
            regionAccess = 42, // Adult
            parcelLocalId = 7,
            parcelName = "Main Floor",
            appInForeground = true,
            gridScope = "agni",
            nearbyAvatars = nearby,
            friends = friends,
            contactSetState = contactSets,
            localMinuteOfDay = 21 * 60 + 30,
            localDayOfWeek = 5,
        )

        assertEquals(RegionRatingKind.ADULT, snapshot.regionMaturity)
        assertEquals(2, snapshot.nearbyAvatarCount)
        assertEquals(setOf(vipId.toString()), snapshot.nearbyFriendIds)
        assertEquals(setOf("Aria Vance"), snapshot.nearbyFriendNames)
        assertEquals(setOf(vipId.toString(), onlineFriendId.toString()), snapshot.onlineFriendIds)
        assertEquals(setOf("Aria Vance", "Kai Sol"), snapshot.onlineFriendNames)
        assertEquals(setOf("close_friends"), snapshot.nearbyContactSetIds)
        assertEquals(setOf("close_friends", "builders"), snapshot.onlineContactSetIds)
        assertEquals(
            mapOf("close_friends" to setOf(vipId.toString())),
            snapshot.nearbyContactSetMemberIds,
        )
        assertEquals(
            mapOf(
                "close_friends" to setOf(vipId.toString()),
                "builders" to setOf(onlineFriendId.toString()),
            ),
            snapshot.onlineContactSetMemberIds,
        )
        assertEquals(21 * 60 + 30, snapshot.localMinuteOfDay)
        assertEquals(5, snapshot.localDayOfWeek)
    }

    @Test
    fun `buildAutomationContextSnapshot defaults to UNKNOWN maturity and empty social sets`() {
        val snapshot = buildAutomationContextSnapshot(regionName = "Home", regionHandle = 1L)
        assertEquals(RegionRatingKind.UNKNOWN, snapshot.regionMaturity)
        assertEquals(0, snapshot.nearbyAvatarCount)
        assertTrue(snapshot.nearbyFriendIds.isEmpty())
        assertTrue(snapshot.onlineFriendIds.isEmpty())
        assertTrue(snapshot.nearbyContactSetIds.isEmpty())
        assertTrue(snapshot.onlineContactSetIds.isEmpty())
        assertTrue(snapshot.nearbyContactSetMemberIds.isEmpty())
        assertTrue(snapshot.onlineContactSetMemberIds.isEmpty())
    }
}
