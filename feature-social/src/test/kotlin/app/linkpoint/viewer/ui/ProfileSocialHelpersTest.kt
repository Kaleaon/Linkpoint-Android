package app.linkpoint.viewer.ui

import app.linkpoint.core.model.AvatarGroupEntry
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class ProfileSocialHelpersTest {

    private val sharedGroupA = UUID.fromString("10000000-0000-4000-8000-000000000001")
    private val sharedGroupB = UUID.fromString("20000000-0000-4000-8000-000000000002")
    private val otherGroup1 = UUID.fromString("30000000-0000-4000-8000-000000000003")
    private val otherGroup2 = UUID.fromString("40000000-0000-4000-8000-000000000004")

    private val myGroups = listOf(
        GroupInfo(id = sharedGroupA, name = "Builders Guild", acceptNotices = true, listInProfile = true),
        GroupInfo(id = sharedGroupB, name = "Jazz Lovers", acceptNotices = true, listInProfile = false),
    )

    private val residentGroups = listOf(
        AvatarGroupEntry(groupId = otherGroup1, groupName = "Alpha Pilots"),
        AvatarGroupEntry(groupId = sharedGroupB, groupName = "Jazz Lovers"),
        AvatarGroupEntry(groupId = otherGroup2, groupName = "Beta Racers"),
        AvatarGroupEntry(groupId = sharedGroupA, groupName = "Builders Guild"),
        AvatarGroupEntry(groupId = Messages.NULL_UUID, groupName = "Ignored Null"),
        AvatarGroupEntry(groupId = UUID.randomUUID(), groupName = "   "),
    )

    @Test
    fun buildProfileGroupItemsPinsSharedGroupsFirstPreservingServerOrder() {
        val items = buildProfileGroupItems(
            isOwnProfile = false,
            sessionGroups = myGroups,
            residentGroups = residentGroups,
        )

        assertEquals(
            listOf("Jazz Lovers", "Builders Guild", "Alpha Pilots", "Beta Racers", "Ignored Null"),
            items.map { it.groupName },
        )
        assertTrue(items[0].isShared)
        assertTrue(items[1].isShared)
        assertFalse(items[2].isShared)
        assertFalse(items[3].isShared)
        assertFalse(items[4].isShared)
    }

    @Test
    fun buildProfileGroupItemsForOwnProfileShowsListedGroupsWithoutSharedFlag() {
        val items = buildProfileGroupItems(
            isOwnProfile = true,
            sessionGroups = myGroups,
            residentGroups = residentGroups,
        )

        assertEquals(listOf("Builders Guild"), items.map { it.groupName })
        assertFalse(items.single().isShared)
    }

    @Test
    fun sortAvatarGroupsWithSharedFirstPinsMutualGroupsForGroupsTabContent() {
        val sorted = sortAvatarGroupsWithSharedFirst(
            isOwnProfile = false,
            sessionGroups = myGroups,
            publicGroups = residentGroups.take(4),
        )

        assertEquals(
            listOf(
                sharedGroupB to true,
                sharedGroupA to true,
                otherGroup1 to false,
                otherGroup2 to false,
            ),
            sorted.map { it.first.groupId to it.second },
        )
    }

    @Test
    fun sortAvatarGroupsWithSharedFirstLeavesOwnProfileUnchanged() {
        val input = residentGroups.take(4)
        val sorted = sortAvatarGroupsWithSharedFirst(
            isOwnProfile = true,
            sessionGroups = myGroups,
            publicGroups = input,
        )

        assertEquals(input.map { it.groupId to false }, sorted.map { it.first.groupId to it.second })
    }
}
