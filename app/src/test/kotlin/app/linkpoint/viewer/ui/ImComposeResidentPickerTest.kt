package app.linkpoint.viewer.ui

import app.linkpoint.core.model.DirPeopleResult
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ImComposeResidentPickerTest {

    @Test
    fun buildImComposeFriendsSortsOnlineFirstResolvesFallbacksAndExcludesSelf() {
        val selfId = UUID.randomUUID()
        val offlineId = UUID.randomUUID()
        val onlineB = UUID.randomUUID()
        val onlineA = UUID.randomUUID()
        val unnamedId = UUID.randomUUID()

        val friends = listOf(
            Friend(selfId, "Self Resident", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(Messages.NULL_UUID, "Null Resident", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(offlineId, "Aaron Offline", online = false, rightsGiven = 0, rightsHas = 0),
            Friend(onlineB, null, online = true, rightsGiven = 0, rightsHas = 0),
            Friend(onlineA, "Alice Online", online = true, rightsGiven = 0, rightsHas = 0),
            Friend(unnamedId, "", online = null, rightsGiven = 0, rightsHas = 0),
        )
        val knownNames = mapOf(onlineB to "Bella Online")

        val all = buildImComposeFriends(
            query = "",
            friends = friends,
            knownNames = knownNames,
            selfId = selfId,
        )

        assertEquals(listOf(onlineA, onlineB, offlineId, unnamedId), all.map { it.agentId })
        assertEquals("Bella Online", all[1].name)
        assertEquals("Loading resident...", all[3].name)
        assertFalse(all[3].name.contains(unnamedId.toString()))

        val filtered = buildImComposeFriends(
            query = "bella",
            friends = friends,
            knownNames = knownNames,
            selfId = selfId,
        )
        assertEquals(listOf(onlineB), filtered.map { it.agentId })
    }

    @Test
    fun buildImComposeNearbySortsByAscendingDistanceWithNullLastAndResolvesFriendMetadata() {
        val selfId = UUID.randomUUID()
        val farId = UUID.randomUUID()
        val closeId = UUID.randomUUID()
        val nullDistId = UUID.randomUUID()

        val nearby = listOf(
            NearbyAvatar(selfId, "Self", 128, 128, 25, 0.0),
            NearbyAvatar(Messages.NULL_UUID, "Null", 128, 128, 25, 1.0),
            NearbyAvatar(nullDistId, null, 128, 128, 25, null),
            NearbyAvatar(farId, "Far Resident", 150, 128, 25, 39.4),
            NearbyAvatar(closeId, null, 130, 128, 25, 8.2),
        )
        val friends = listOf(
            Friend(closeId, "Close Friend", online = true, rightsGiven = 0, rightsHas = 0),
        )
        val knownNames = mapOf(nullDistId to "Unknown Distance")

        val items = buildImComposeNearby(
            query = "",
            nearbyAvatars = nearby,
            friends = friends,
            knownNames = knownNames,
            selfId = selfId,
        )

        assertEquals(listOf(closeId, farId, nullDistId), items.map { it.agentId })
        assertEquals("Close Friend", items[0].name)
        assertTrue(items[0].isFriend)
        assertEquals(true, items[0].online)
        assertEquals("8m", formatImComposeDistancePill(items[0].distanceMeters))
        assertEquals("39m", formatImComposeDistancePill(items[1].distanceMeters))
        assertNull(formatImComposeDistancePill(items[2].distanceMeters))
    }

    @Test
    fun buildImComposeSearchResultsRequiresTwoCharsAndExcludesSelf() {
        val selfId = UUID.randomUUID()
        val friendId = UUID.randomUUID()
        val strangerId = UUID.randomUUID()

        val directory = listOf(
            DirPeopleResult(selfId, "Alex", "Self", online = true),
            DirPeopleResult(Messages.NULL_UUID, "Alex", "Null", online = true),
            DirPeopleResult(friendId, "Alex", "Friend", online = true),
            DirPeopleResult(strangerId, "Alexa", "Stranger", online = false),
        )
        val friends = listOf(
            Friend(friendId, "Alex Friend", online = true, rightsGiven = 0, rightsHas = 0),
        )

        assertTrue(buildImComposeSearchResults("A", directory, friends, selfId).isEmpty())

        val results = buildImComposeSearchResults("Al", directory, friends, selfId)
        assertEquals(listOf(friendId, strangerId), results.map { it.agentId })
        assertTrue(results[0].isFriend)
        assertFalse(results[1].isFriend)
    }

    @Test
    fun resolveImComposeFriendActionStateHandlesAllStates() {
        assertEquals(
            ImComposeFriendActionState.NONE,
            resolveImComposeFriendActionState(PeopleSearchRelationship.SELF, isSending = false),
        )
        assertEquals(
            ImComposeFriendActionState.FRIEND,
            resolveImComposeFriendActionState(PeopleSearchRelationship.FRIEND, isSending = false, showFriendBadge = true),
        )
        assertEquals(
            ImComposeFriendActionState.NONE,
            resolveImComposeFriendActionState(PeopleSearchRelationship.FRIEND, isSending = false, showFriendBadge = false),
        )
        assertEquals(
            ImComposeFriendActionState.PENDING,
            resolveImComposeFriendActionState(PeopleSearchRelationship.NONE, isSending = true),
        )
        assertEquals(
            ImComposeFriendActionState.OFFERED,
            resolveImComposeFriendActionState(PeopleSearchRelationship.OFFERED, isSending = false),
        )
        assertEquals(
            ImComposeFriendActionState.ADD,
            resolveImComposeFriendActionState(PeopleSearchRelationship.NONE, isSending = false),
        )
    }

    @Test
    fun formatImComposeDistancePillHandlesInvalidValues() {
        assertEquals("0m", formatImComposeDistancePill(0.0))
        assertEquals("17m", formatImComposeDistancePill(16.6))
        assertNull(formatImComposeDistancePill(null))
        assertNull(formatImComposeDistancePill(-1.0))
        assertNull(formatImComposeDistancePill(Double.NaN))
        assertNull(formatImComposeDistancePill(Double.POSITIVE_INFINITY))
    }
}
