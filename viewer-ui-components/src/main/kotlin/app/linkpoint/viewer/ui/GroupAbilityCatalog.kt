package app.linkpoint.viewer.ui

import app.linkpoint.core.model.GroupPowers
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
/** Canonical Second Life `role_actions.xml` ability categories (14 total). */
enum class GroupAbilityCategoryId(
    val key: String,
    val titleRes: Int,
) {
    MEMBERSHIP("membership", UiComponentsR.string.group_ability_category_membership),
    ROLES("roles", UiComponentsR.string.group_ability_category_roles),
    GROUP_IDENTITY("group_identity", UiComponentsR.string.group_ability_category_group_identity),
    PARCEL_MANAGEMENT("parcel_management", UiComponentsR.string.group_ability_category_parcel_management),
    PARCEL_IDENTITY("parcel_identity", UiComponentsR.string.group_ability_category_parcel_identity),
    PARCEL_SETTINGS("parcel_settings", UiComponentsR.string.group_ability_category_parcel_settings),
    PARCEL_POWERS("parcel_powers", UiComponentsR.string.group_ability_category_parcel_powers),
    PARCEL_ACCESS("parcel_access", UiComponentsR.string.group_ability_category_parcel_access),
    PARCEL_CONTENT("parcel_content", UiComponentsR.string.group_ability_category_parcel_content),
    OBJECT_MANAGEMENT("object_management", UiComponentsR.string.group_ability_category_object_management),
    ACCOUNTING("accounting", UiComponentsR.string.group_ability_category_accounting),
    NOTICES("notices", UiComponentsR.string.group_ability_category_notices),
    CHAT("chat", UiComponentsR.string.group_ability_category_chat),
    EXPERIENCES("experiences", UiComponentsR.string.group_ability_category_experiences),
}

/** Descriptor pairing a [GroupPowers] bit with its localized label resource and category. */
data class GroupAbilityDescriptor(
    val bit: Long,
    val labelRes: Int,
    val category: GroupAbilityCategoryId,
) {
    val bitPosition: Int get() = java.lang.Long.numberOfTrailingZeros(bit)
}

/** A standard group ability category paired with its ordered abilities. */
data class GroupAbilityCategory(
    val id: GroupAbilityCategoryId,
    val abilities: List<GroupAbilityDescriptor>,
) {
    val titleRes: Int get() = id.titleRes
    val categoryMask: Long = abilities.fold(0L) { acc, item -> acc or item.bit }
}

/**
 * Canonical 49 editable group role abilities grouped into the 14 standard `role_actions.xml`
 * categories (matching Firestorm Viewer and Official Second Life Viewer).
 *
 * Non-editable internal bits (such as `GP_MEMBER_VISIBLE_IN_DIR` at bit 47) are intentionally
 * excluded from this catalog.
 */
val GROUP_ABILITY_CATEGORIES: List<GroupAbilityCategory> = listOf(
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.MEMBERSHIP,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.MEMBER_INVITE, ViewerResourceBridge.stringResByName("group_ability_invite", "Invite residents"), GroupAbilityCategoryId.MEMBERSHIP),
            GroupAbilityDescriptor(GroupPowers.MEMBER_EJECT, UiComponentsR.string.group_ability_eject, GroupAbilityCategoryId.MEMBERSHIP),
            GroupAbilityDescriptor(GroupPowers.MEMBER_OPTIONS, UiComponentsR.string.group_ability_member_options, GroupAbilityCategoryId.MEMBERSHIP),
            GroupAbilityDescriptor(GroupPowers.GROUP_BAN_ACCESS, UiComponentsR.string.group_ability_ban, GroupAbilityCategoryId.MEMBERSHIP),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.ROLES,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.ROLE_CREATE, UiComponentsR.string.group_ability_create_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_DELETE, UiComponentsR.string.group_ability_delete_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_PROPERTIES, UiComponentsR.string.group_ability_edit_role_props, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(
                GroupPowers.ROLE_ASSIGN_MEMBER_LIMITED,
                UiComponentsR.string.group_ability_assign_role_limited,
                GroupAbilityCategoryId.ROLES,
            ),
            GroupAbilityDescriptor(GroupPowers.ROLE_ASSIGN_MEMBER, UiComponentsR.string.group_ability_assign_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_REMOVE_MEMBER, UiComponentsR.string.group_ability_remove_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_CHANGE_ACTIONS, UiComponentsR.string.group_ability_change_abilities, GroupAbilityCategoryId.ROLES),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.GROUP_IDENTITY,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GROUP_CHANGE_IDENTITY,
                UiComponentsR.string.group_ability_change_identity,
                GroupAbilityCategoryId.GROUP_IDENTITY,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_MANAGEMENT,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.GP_LAND_DEED, ViewerResourceBridge.stringResByName("group_ability_land_deed", "Buy and deed land for group"), GroupAbilityCategoryId.PARCEL_MANAGEMENT),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RELEASE,
                UiComponentsR.string.group_ability_land_release,
                GroupAbilityCategoryId.PARCEL_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_SET_SALE_INFO,
                UiComponentsR.string.group_ability_land_set_sale_info,
                GroupAbilityCategoryId.PARCEL_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_DIVIDE_JOIN,
                UiComponentsR.string.group_ability_land_divide_join,
                GroupAbilityCategoryId.PARCEL_MANAGEMENT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_IDENTITY,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_FIND_PLACES,
                UiComponentsR.string.group_ability_land_find_places,
                GroupAbilityCategoryId.PARCEL_IDENTITY,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_CHANGE_IDENTITY,
                UiComponentsR.string.group_ability_land_change_identity,
                GroupAbilityCategoryId.PARCEL_IDENTITY,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_SET_LANDING_POINT,
                UiComponentsR.string.group_ability_land_set_landing_point,
                GroupAbilityCategoryId.PARCEL_IDENTITY,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_SETTINGS,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_CHANGE_MEDIA,
                UiComponentsR.string.group_ability_land_change_media,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
            GroupAbilityDescriptor(GroupPowers.GP_LAND_EDIT, UiComponentsR.string.group_ability_land_edit, GroupAbilityCategoryId.PARCEL_SETTINGS),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_OPTIONS,
                UiComponentsR.string.group_ability_land_options,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_HOLD_EVENT,
                UiComponentsR.string.group_ability_land_allow_hold_event,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_ENVIRONMENT,
                UiComponentsR.string.group_ability_land_allow_environment,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_POWERS,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_EDIT_LAND,
                UiComponentsR.string.group_ability_land_allow_edit_land,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_FLY,
                UiComponentsR.string.group_ability_land_allow_fly,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_CREATE,
                UiComponentsR.string.group_ability_land_allow_create,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_LANDMARK,
                UiComponentsR.string.group_ability_land_allow_landmark,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_SET_HOME,
                UiComponentsR.string.group_ability_land_allow_set_home,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_ACCESS,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_MANAGE_ALLOWED,
                UiComponentsR.string.group_ability_land_manage_allowed,
                GroupAbilityCategoryId.PARCEL_ACCESS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_MANAGE_BANNED,
                UiComponentsR.string.group_ability_land_manage_banned,
                GroupAbilityCategoryId.PARCEL_ACCESS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_MANAGE_PASSES,
                UiComponentsR.string.group_ability_land_manage_passes,
                GroupAbilityCategoryId.PARCEL_ACCESS,
            ),
            GroupAbilityDescriptor(GroupPowers.GP_LAND_ADMIN, UiComponentsR.string.group_ability_land_admin, GroupAbilityCategoryId.PARCEL_ACCESS),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_CONTENT,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RETURN_GROUP_OWNED,
                UiComponentsR.string.group_ability_land_return_group_owned,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RETURN_GROUP_SET,
                UiComponentsR.string.group_ability_land_return_group_set,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RETURN_NON_GROUP,
                UiComponentsR.string.group_ability_land_return_non_group,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_GARDENING,
                UiComponentsR.string.group_ability_land_gardening,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.OBJECT_MANAGEMENT,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_OBJECT_DEED,
                UiComponentsR.string.group_ability_object_deed,
                GroupAbilityCategoryId.OBJECT_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_OBJECT_MANIPULATE,
                ViewerResourceBridge.stringResByName("group_ability_object_manipulate", "Manipulate group-owned objects"),
                GroupAbilityCategoryId.OBJECT_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_OBJECT_SET_SALE,
                UiComponentsR.string.group_ability_object_set_sale,
                GroupAbilityCategoryId.OBJECT_MANAGEMENT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.ACCOUNTING,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_ACCOUNTING_ACCOUNTABLE,
                ViewerResourceBridge.stringResByName("group_ability_accounting", "Pay group liabilities & receive dividends"),
                GroupAbilityCategoryId.ACCOUNTING,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.NOTICES,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.NOTICES_SEND, ViewerResourceBridge.stringResByName("group_ability_send_notices", "Send notices"), GroupAbilityCategoryId.NOTICES),
            GroupAbilityDescriptor(GroupPowers.NOTICES_RECEIVE, UiComponentsR.string.group_ability_receive_notices, GroupAbilityCategoryId.NOTICES),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.CHAT,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.GP_SESSION_JOIN, UiComponentsR.string.group_ability_session_join, GroupAbilityCategoryId.CHAT),
            GroupAbilityDescriptor(GroupPowers.GP_SESSION_VOICE, UiComponentsR.string.group_ability_session_voice, GroupAbilityCategoryId.CHAT),
            GroupAbilityDescriptor(GroupPowers.SESSION_MODERATE, UiComponentsR.string.group_ability_session_moderate, GroupAbilityCategoryId.CHAT),
            GroupAbilityDescriptor(
                GroupPowers.GP_SESSION_POST_LINKS,
                ViewerResourceBridge.stringResByName("group_ability_session_post_links", "Post links in group chat"),
                GroupAbilityCategoryId.CHAT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.EXPERIENCES,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_EXPERIENCE_ADMIN,
                UiComponentsR.string.group_ability_experience_admin,
                GroupAbilityCategoryId.EXPERIENCES,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_EXPERIENCE_CREATOR,
                UiComponentsR.string.group_ability_experience_creator,
                GroupAbilityCategoryId.EXPERIENCES,
            ),
        ),
    ),
)

val EDITABLE_GROUP_ABILITIES: List<GroupAbilityDescriptor> =
    GROUP_ABILITY_CATEGORIES.flatMap { it.abilities }

/** Counts how many abilities in [abilities] are enabled in [powers]. */
fun countEnabledAbilities(
    powers: Long,
    abilities: List<GroupAbilityDescriptor> = EDITABLE_GROUP_ABILITIES,
): Int = abilities.count { GroupPowers.hasPower(powers, it.bit) }

/**
 * Sets or clears all ability bits belonging to [category] while preserving every other bit
 * in the 64-bit [powers] mask (including non-editable internal flags such as bit 47).
 */
fun applyCategoryPowers(
    powers: Long,
    category: GroupAbilityCategory,
    enableAll: Boolean,
): Long = if (enableAll) {
    powers or category.categoryMask
} else {
    powers and category.categoryMask.inv()
}
