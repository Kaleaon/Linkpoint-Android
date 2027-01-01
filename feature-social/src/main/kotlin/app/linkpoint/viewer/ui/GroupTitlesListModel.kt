package app.linkpoint.viewer.ui

import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.data.GroupTitleAssignment
import app.linkpoint.viewer.data.GroupTitleRegionRuleReducer
import app.linkpoint.viewer.data.GroupTitleRegionRulesSnapshot
import java.util.Locale
import java.util.UUID

/** Filter chip selection for the unified cross-group Titles subview. */
enum class GroupTitleFilterMode {
    ALL,
    ASSIGNED,
    ACTIVE,
}

/** Flat UI model representing one selectable `(group, role title)` row across joined groups. */
data class GroupTitleRowItem(
    val groupId: UUID,
    val groupName: String,
    val roleId: UUID,
    val title: String,
    val isActiveGroup: Boolean,
    val isSelectedRoleInGroup: Boolean,
    val assignedRegions: List<String>,
    val isAssignedToCurrentRegion: Boolean,
    val isDefault: Boolean,
) {
    val isActiveTag: Boolean
        get() = isActiveGroup && isSelectedRoleInGroup

    val hasAnyAssignment: Boolean
        get() = assignedRegions.isNotEmpty() || isDefault
}

/** Output of [GroupTitlesListModel.build] for rendering the Titles subview. */
data class GroupTitlesListResult(
    val rows: List<GroupTitleRowItem>,
    val totalRowCount: Int,
    val assignedRowCount: Int,
    val hydratingGroupCount: Int,
)

/**
 * Pure flattening, search, filter, and sorting logic for [GroupsTitlesSubView].
 */
object GroupTitlesListModel {
    fun build(
        groups: List<GroupInfo>,
        titlesMap: Map<UUID, List<GroupTitle>>,
        profiles: Map<UUID, GroupProfile>,
        activeGroupId: UUID?,
        currentRegionName: String?,
        rules: GroupTitleRegionRulesSnapshot,
        query: String = "",
        filterMode: GroupTitleFilterMode = GroupTitleFilterMode.ALL,
        locale: Locale = Locale.getDefault(),
    ): GroupTitlesListResult {
        val normalizedCurrentRegion = currentRegionName
            ?.let(GroupTitleRegionRuleReducer::normalizeRegionName)
            ?.takeIf { it.isNotEmpty() }
        val regionsByAssignment = HashMap<GroupTitleAssignment, MutableList<String>>()
        for (rule in rules.regionRules.values) {
            val key = rule.toAssignment()
            val list = regionsByAssignment.getOrPut(key) { ArrayList() }
            list += rule.displayRegionName
        }

        val allRows = ArrayList<GroupTitleRowItem>()
        var hydratingGroupCount = 0
        for (group in groups) {
            val groupTitles = titlesMap[group.id]
            if (groupTitles.isNullOrEmpty()) {
                hydratingGroupCount++
                continue
            }
            val displayGroupName = group.name.trim().ifEmpty {
                profiles[group.id]?.name?.trim().orEmpty()
            }.ifEmpty { "—" }
            val isActiveGroup = group.id == activeGroupId
            for (roleTitle in groupTitles) {
                val assignment = GroupTitleAssignment(groupId = group.id, roleId = roleTitle.roleId)
                val assignedRegions = regionsByAssignment[assignment]
                    ?.sortedWith(LocaleCollation.stringComparator(locale))
                    ?: emptyList()
                val isAssignedToCurrentRegion = normalizedCurrentRegion != null &&
                    rules.regionRules[normalizedCurrentRegion]?.toAssignment() == assignment
                val isDefault = rules.defaultAssignment == assignment
                allRows += GroupTitleRowItem(
                    groupId = group.id,
                    groupName = displayGroupName,
                    roleId = roleTitle.roleId,
                    title = roleTitle.title.trim().ifEmpty { "—" },
                    isActiveGroup = isActiveGroup,
                    isSelectedRoleInGroup = roleTitle.selected,
                    assignedRegions = assignedRegions,
                    isAssignedToCurrentRegion = isAssignedToCurrentRegion,
                    isDefault = isDefault,
                )
            }
        }

        val assignedRowCount = allRows.count { it.hasAnyAssignment }
        val trimmedQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = allRows.filter { row ->
            val matchesFilter = when (filterMode) {
                GroupTitleFilterMode.ALL -> true
                GroupTitleFilterMode.ASSIGNED -> row.hasAnyAssignment
                GroupTitleFilterMode.ACTIVE -> row.isActiveTag
            }
            if (!matchesFilter) return@filter false
            if (trimmedQuery.isEmpty()) return@filter true
            row.title.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                row.groupName.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                row.assignedRegions.any { it.lowercase(Locale.ROOT).contains(trimmedQuery) } ||
                (row.isDefault && "default".contains(trimmedQuery))
        }

        val collator = LocaleCollation.stringComparator(locale)
        val sorted = filtered.sortedWith(
            compareByDescending<GroupTitleRowItem> { it.isActiveTag }
                .thenByDescending { it.isAssignedToCurrentRegion }
                .thenByDescending { it.isDefault }
                .thenByDescending { it.assignedRegions.isNotEmpty() }
                .thenBy(collator) { it.groupName }
                .thenBy(collator) { it.title }
                .thenBy { it.roleId.toString() },
        )

        return GroupTitlesListResult(
            rows = sorted,
            totalRowCount = allRows.size,
            assignedRowCount = assignedRowCount,
            hydratingGroupCount = hydratingGroupCount,
        )
    }
}
