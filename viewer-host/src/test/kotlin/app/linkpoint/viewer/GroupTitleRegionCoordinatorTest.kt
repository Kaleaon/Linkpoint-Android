package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.data.GroupTitleRegionRuleStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class GroupTitleRegionCoordinatorTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun makeRegion(name: String, handle: Long): RegionInfo = RegionInfo(
        name = name,
        access = 13,
        handle = handle,
    )

    @Test
    fun switchesToMappedRegionRuleAndFallsBackToDefaultOnUnmappedRegion() {
        val store = GroupTitleRegionRuleStore(tempFolder.newFolder("rules_switch"))
        val scope = "agni_${"a".repeat(64)}"
        val buildersGroup = UUID.randomUUID()
        val leadBuilderRole = UUID.randomUUID()
        val storeGroup = UUID.randomUUID()
        val managerRole = UUID.randomUUID()

        var activeGroupId: UUID? = null
        val titlesMap = mutableMapOf<UUID, List<GroupTitle>>()
        val activatedGroups = mutableListOf<UUID?>()
        val updatedTitles = mutableListOf<Pair<UUID, UUID>>()

        val coordinator = GroupTitleRegionCoordinator(
            store = store,
            canSetGroupProvider = { true },
            activeGroupIdProvider = { activeGroupId },
            groupTitlesProvider = { titlesMap },
            activateGroupAction = { groupId ->
                activatedGroups += groupId
                activeGroupId = groupId
                true
            },
            updateGroupTitleAction = { groupId, roleId ->
                updatedTitles += groupId to roleId
                titlesMap[groupId] = listOf(GroupTitle(roleId = roleId, title = "Applied", selected = true))
            },
        )
        coordinator.bindAccount(scope)
        coordinator.assignRegion("Ahern", buildersGroup, leadBuilderRole)
        coordinator.setDefaultAssignment(storeGroup, managerRole)

        val groups = listOf(
            GroupInfo(id = buildersGroup, name = "Linden Builders Guild", acceptNotices = true),
            GroupInfo(id = storeGroup, name = "Solstice Mesh Studio", acceptNotices = true),
        )

        val switchedAhern = coordinator.onSessionRegionOrGroupsChanged(
            connectionState = ConnectionState.CONNECTED,
            region = makeRegion("Ahern", handle = 1001L),
            groups = groups,
        )
        assertTrue(switchedAhern)
        assertEquals(listOf<UUID?>(buildersGroup), activatedGroups)
        assertEquals(listOf(buildersGroup to leadBuilderRole), updatedTitles)

        // Repeated emission in the same region does not re-trigger protocol traffic.
        val repeatedAhern = coordinator.onSessionRegionOrGroupsChanged(
            connectionState = ConnectionState.CONNECTED,
            region = makeRegion("Ahern", handle = 1001L),
            groups = groups,
        )
        assertFalse(repeatedAhern)
        assertEquals(1, activatedGroups.size)

        // Entering an unmapped region applies the Default fallback.
        val switchedMorris = coordinator.onSessionRegionOrGroupsChanged(
            connectionState = ConnectionState.CONNECTED,
            region = makeRegion("Morris", handle = 1002L),
            groups = groups,
        )
        assertTrue(switchedMorris)
        assertEquals(listOf<UUID?>(buildersGroup, storeGroup), activatedGroups)
        assertEquals(listOf(buildersGroup to leadBuilderRole, storeGroup to managerRole), updatedTitles)
    }

    @Test
    fun skipsSilentlyWhenRlvaLocksGroupChangesOrAutoSwitchDisabledOrGroupLeft() {
        val store = GroupTitleRegionRuleStore(tempFolder.newFolder("rules_guards"))
        val scope = "agni_${"b".repeat(64)}"
        val joinedGroup = UUID.randomUUID()
        val joinedRole = UUID.randomUUID()
        val leftGroup = UUID.randomUUID()
        val leftRole = UUID.randomUUID()

        var canSetGroup = false
        val activated = mutableListOf<UUID?>()
        val updated = mutableListOf<Pair<UUID, UUID>>()

        val coordinator = GroupTitleRegionCoordinator(
            store = store,
            canSetGroupProvider = { canSetGroup },
            activeGroupIdProvider = { null },
            groupTitlesProvider = { emptyMap() },
            activateGroupAction = {
                activated += it
                true
            },
            updateGroupTitleAction = { g, r -> updated += g to r },
        )
        coordinator.bindAccount(scope)
        coordinator.assignRegion("Ahern", joinedGroup, joinedRole)
        coordinator.assignRegion("StaleSim", leftGroup, leftRole)

        val groups = listOf(GroupInfo(id = joinedGroup, name = "Joined Group", acceptNotices = true))

        // RLVa @setgroup=n blocks switch silently while preserving saved rules.
        assertFalse(
            coordinator.onSessionRegionOrGroupsChanged(
                connectionState = ConnectionState.CONNECTED,
                region = makeRegion("Ahern", handle = 2001L),
                groups = groups,
            ),
        )
        assertTrue(activated.isEmpty())
        assertTrue(updated.isEmpty())
        assertEquals(2, coordinator.rules.value.regionRules.size)

        // Stale rule for a left group is ignored gracefully even when RLVa allows group changes.
        canSetGroup = true
        assertFalse(
            coordinator.onSessionRegionOrGroupsChanged(
                connectionState = ConnectionState.CONNECTED,
                region = makeRegion("StaleSim", handle = 2002L),
                groups = groups,
            ),
        )
        assertTrue(activated.isEmpty())

        // Disabled auto-switch skips all region transitions.
        coordinator.setAutoSwitchEnabled(false)
        assertFalse(
            coordinator.onSessionRegionOrGroupsChanged(
                connectionState = ConnectionState.CONNECTED,
                region = makeRegion("Ahern", handle = 2003L),
                groups = groups,
            ),
        )
        assertTrue(activated.isEmpty())
    }

    @Test
    fun reloadsPersistedRulesAcrossRestartForSameAccountAndGrid() {
        val dir = tempFolder.newFolder("rules_reload")
        val scope = "agni_${"c".repeat(64)}"
        val groupId = UUID.randomUUID()
        val roleId = UUID.randomUUID()

        val first = GroupTitleRegionCoordinator(
            store = GroupTitleRegionRuleStore(dir),
            canSetGroupProvider = { true },
            activeGroupIdProvider = { null },
            groupTitlesProvider = { emptyMap() },
            activateGroupAction = { true },
            updateGroupTitleAction = { _, _ -> },
        )
        first.bindAccount(scope)
        first.assignRegion("Ahern", groupId, roleId)
        first.toggleDefaultAssignment(groupId, roleId)

        val second = GroupTitleRegionCoordinator(
            store = GroupTitleRegionRuleStore(dir),
            canSetGroupProvider = { true },
            activeGroupIdProvider = { null },
            groupTitlesProvider = { emptyMap() },
            activateGroupAction = { true },
            updateGroupTitleAction = { _, _ -> },
        )
        second.bindAccount(scope)

        assertEquals(first.rules.value, second.rules.value)
        assertEquals(groupId, second.rules.value.defaultAssignment?.groupId)
        assertEquals(roleId, second.rules.value.regionRules["ahern"]?.roleId)
    }
}
