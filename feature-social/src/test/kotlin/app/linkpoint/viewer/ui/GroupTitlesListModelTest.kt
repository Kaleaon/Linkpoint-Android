package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.viewer.data.GroupTitleAssignment
import app.linkpoint.viewer.data.GroupTitleRegionRuleReducer
import app.linkpoint.viewer.data.GroupTitleRegionRulesSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Locale
import java.util.UUID

class GroupTitlesListModelTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun flattensSortsAndFiltersByQueryAndChipMode() {
        val buildersId = UUID.randomUUID()
        val studioId = UUID.randomUUID()
        val clubId = UUID.randomUUID()
        val pendingGroupId = UUID.randomUUID()

        val leadRole = UUID.randomUUID()
        val memberRole = UUID.randomUUID()
        val managerRole = UUID.randomUUID()
        val vipRole = UUID.randomUUID()

        val groups = listOf(
            GroupInfo(id = buildersId, name = "Linden Builders Guild", acceptNotices = true),
            GroupInfo(id = studioId, name = "Solstice Mesh Studio", acceptNotices = true),
            GroupInfo(id = clubId, name = "Neon Arcade Club", acceptNotices = true),
            GroupInfo(id = pendingGroupId, name = "Loading Group", acceptNotices = true),
        )
        val titlesMap = mapOf(
            buildersId to listOf(
                GroupTitle(roleId = leadRole, title = "Lead Builder", selected = true),
                GroupTitle(roleId = memberRole, title = "Guild Member", selected = false),
            ),
            studioId to listOf(
                GroupTitle(roleId = managerRole, title = "Store Manager", selected = true),
            ),
            clubId to listOf(
                GroupTitle(roleId = vipRole, title = "VIP Member", selected = false),
            ),
        )
        var rules = GroupTitleRegionRulesSnapshot(autoSwitchEnabled = true)
        rules = GroupTitleRegionRuleReducer.assignRegion(rules, "Ahern", buildersId, leadRole)
        rules = GroupTitleRegionRuleReducer.setDefault(rules, GroupTitleAssignment(studioId, managerRole))
        rules = GroupTitleRegionRuleReducer.assignRegion(rules, "Music Plaza", clubId, vipRole)

        val allResult = GroupTitlesListModel.build(
            groups = groups,
            titlesMap = titlesMap,
            profiles = emptyMap(),
            activeGroupId = buildersId,
            currentRegionName = "Ahern",
            rules = rules,
            locale = Locale.US,
        )
        assertEquals(4, allResult.totalRowCount)
        assertEquals(3, allResult.assignedRowCount)
        assertEquals(1, allResult.hydratingGroupCount)
        assertEquals("Lead Builder", allResult.rows.first().title)
        assertTrue(allResult.rows.first().isActiveTag)
        assertTrue(allResult.rows.first().isAssignedToCurrentRegion)
        assertEquals("Store Manager", allResult.rows[1].title)
        assertTrue(allResult.rows[1].isDefault)

        // Filter by Assigned
        val assigned = GroupTitlesListModel.build(
            groups = groups,
            titlesMap = titlesMap,
            profiles = emptyMap(),
            activeGroupId = buildersId,
            currentRegionName = "Ahern",
            rules = rules,
            filterMode = GroupTitleFilterMode.ASSIGNED,
            locale = Locale.US,
        )
        assertEquals(3, assigned.rows.size)
        assertTrue(assigned.rows.none { it.title == "Guild Member" })

        // Filter by Active
        val active = GroupTitlesListModel.build(
            groups = groups,
            titlesMap = titlesMap,
            profiles = emptyMap(),
            activeGroupId = buildersId,
            currentRegionName = "Ahern",
            rules = rules,
            filterMode = GroupTitleFilterMode.ACTIVE,
            locale = Locale.US,
        )
        assertEquals(listOf("Lead Builder"), active.rows.map { it.title })

        // Search by assigned region name
        val byRegion = GroupTitlesListModel.build(
            groups = groups,
            titlesMap = titlesMap,
            profiles = emptyMap(),
            activeGroupId = buildersId,
            currentRegionName = "Ahern",
            rules = rules,
            query = "music plaza",
            locale = Locale.US,
        )
        assertEquals(listOf("VIP Member"), byRegion.rows.map { it.title })

        // Search by group name
        val byGroup = GroupTitlesListModel.build(
            groups = groups,
            titlesMap = titlesMap,
            profiles = emptyMap(),
            activeGroupId = buildersId,
            currentRegionName = "Ahern",
            rules = rules,
            query = "solstice",
            locale = Locale.US,
        )
        assertEquals(listOf("Store Manager"), byGroup.rows.map { it.title })
    }
}
