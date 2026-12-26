package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GppBad
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupBanEntry
import app.linkpoint.core.model.GroupBanListState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupInfoUpdate
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupRoleUpdateType
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedExpandableRow
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusText
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID

/** Canonical Second Life `role_actions.xml` ability categories (14 total). */
internal enum class GroupAbilityCategoryId(
    val key: String,
    val titleRes: Int,
) {
    MEMBERSHIP("membership", R.string.group_ability_category_membership),
    ROLES("roles", R.string.group_ability_category_roles),
    GROUP_IDENTITY("group_identity", R.string.group_ability_category_group_identity),
    PARCEL_MANAGEMENT("parcel_management", R.string.group_ability_category_parcel_management),
    PARCEL_IDENTITY("parcel_identity", R.string.group_ability_category_parcel_identity),
    PARCEL_SETTINGS("parcel_settings", R.string.group_ability_category_parcel_settings),
    PARCEL_POWERS("parcel_powers", R.string.group_ability_category_parcel_powers),
    PARCEL_ACCESS("parcel_access", R.string.group_ability_category_parcel_access),
    PARCEL_CONTENT("parcel_content", R.string.group_ability_category_parcel_content),
    OBJECT_MANAGEMENT("object_management", R.string.group_ability_category_object_management),
    ACCOUNTING("accounting", R.string.group_ability_category_accounting),
    NOTICES("notices", R.string.group_ability_category_notices),
    CHAT("chat", R.string.group_ability_category_chat),
    EXPERIENCES("experiences", R.string.group_ability_category_experiences),
}

/** Descriptor pairing a [GroupPowers] bit with its localized label resource and category. */
internal data class GroupAbilityDescriptor(
    val bit: Long,
    val labelRes: Int,
    val category: GroupAbilityCategoryId,
) {
    val bitPosition: Int get() = java.lang.Long.numberOfTrailingZeros(bit)
}

/** A standard group ability category paired with its ordered abilities. */
internal data class GroupAbilityCategory(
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
internal val GROUP_ABILITY_CATEGORIES: List<GroupAbilityCategory> = listOf(
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.MEMBERSHIP,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.MEMBER_INVITE, R.string.group_ability_invite, GroupAbilityCategoryId.MEMBERSHIP),
            GroupAbilityDescriptor(GroupPowers.MEMBER_EJECT, R.string.group_ability_eject, GroupAbilityCategoryId.MEMBERSHIP),
            GroupAbilityDescriptor(GroupPowers.MEMBER_OPTIONS, R.string.group_ability_member_options, GroupAbilityCategoryId.MEMBERSHIP),
            GroupAbilityDescriptor(GroupPowers.GROUP_BAN_ACCESS, R.string.group_ability_ban, GroupAbilityCategoryId.MEMBERSHIP),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.ROLES,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.ROLE_CREATE, R.string.group_ability_create_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_DELETE, R.string.group_ability_delete_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_PROPERTIES, R.string.group_ability_edit_role_props, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(
                GroupPowers.ROLE_ASSIGN_MEMBER_LIMITED,
                R.string.group_ability_assign_role_limited,
                GroupAbilityCategoryId.ROLES,
            ),
            GroupAbilityDescriptor(GroupPowers.ROLE_ASSIGN_MEMBER, R.string.group_ability_assign_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_REMOVE_MEMBER, R.string.group_ability_remove_role, GroupAbilityCategoryId.ROLES),
            GroupAbilityDescriptor(GroupPowers.ROLE_CHANGE_ACTIONS, R.string.group_ability_change_abilities, GroupAbilityCategoryId.ROLES),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.GROUP_IDENTITY,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GROUP_CHANGE_IDENTITY,
                R.string.group_ability_change_identity,
                GroupAbilityCategoryId.GROUP_IDENTITY,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_MANAGEMENT,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.GP_LAND_DEED, R.string.group_ability_land_deed, GroupAbilityCategoryId.PARCEL_MANAGEMENT),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RELEASE,
                R.string.group_ability_land_release,
                GroupAbilityCategoryId.PARCEL_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_SET_SALE_INFO,
                R.string.group_ability_land_set_sale_info,
                GroupAbilityCategoryId.PARCEL_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_DIVIDE_JOIN,
                R.string.group_ability_land_divide_join,
                GroupAbilityCategoryId.PARCEL_MANAGEMENT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_IDENTITY,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_FIND_PLACES,
                R.string.group_ability_land_find_places,
                GroupAbilityCategoryId.PARCEL_IDENTITY,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_CHANGE_IDENTITY,
                R.string.group_ability_land_change_identity,
                GroupAbilityCategoryId.PARCEL_IDENTITY,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_SET_LANDING_POINT,
                R.string.group_ability_land_set_landing_point,
                GroupAbilityCategoryId.PARCEL_IDENTITY,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_SETTINGS,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_CHANGE_MEDIA,
                R.string.group_ability_land_change_media,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
            GroupAbilityDescriptor(GroupPowers.GP_LAND_EDIT, R.string.group_ability_land_edit, GroupAbilityCategoryId.PARCEL_SETTINGS),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_OPTIONS,
                R.string.group_ability_land_options,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_HOLD_EVENT,
                R.string.group_ability_land_allow_hold_event,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_ENVIRONMENT,
                R.string.group_ability_land_allow_environment,
                GroupAbilityCategoryId.PARCEL_SETTINGS,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_POWERS,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_EDIT_LAND,
                R.string.group_ability_land_allow_edit_land,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_FLY,
                R.string.group_ability_land_allow_fly,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_CREATE,
                R.string.group_ability_land_allow_create,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_LANDMARK,
                R.string.group_ability_land_allow_landmark,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_ALLOW_SET_HOME,
                R.string.group_ability_land_allow_set_home,
                GroupAbilityCategoryId.PARCEL_POWERS,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_ACCESS,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_MANAGE_ALLOWED,
                R.string.group_ability_land_manage_allowed,
                GroupAbilityCategoryId.PARCEL_ACCESS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_MANAGE_BANNED,
                R.string.group_ability_land_manage_banned,
                GroupAbilityCategoryId.PARCEL_ACCESS,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_MANAGE_PASSES,
                R.string.group_ability_land_manage_passes,
                GroupAbilityCategoryId.PARCEL_ACCESS,
            ),
            GroupAbilityDescriptor(GroupPowers.GP_LAND_ADMIN, R.string.group_ability_land_admin, GroupAbilityCategoryId.PARCEL_ACCESS),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.PARCEL_CONTENT,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RETURN_GROUP_OWNED,
                R.string.group_ability_land_return_group_owned,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RETURN_GROUP_SET,
                R.string.group_ability_land_return_group_set,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_RETURN_NON_GROUP,
                R.string.group_ability_land_return_non_group,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_LAND_GARDENING,
                R.string.group_ability_land_gardening,
                GroupAbilityCategoryId.PARCEL_CONTENT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.OBJECT_MANAGEMENT,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_OBJECT_DEED,
                R.string.group_ability_object_deed,
                GroupAbilityCategoryId.OBJECT_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_OBJECT_MANIPULATE,
                R.string.group_ability_object_manipulate,
                GroupAbilityCategoryId.OBJECT_MANAGEMENT,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_OBJECT_SET_SALE,
                R.string.group_ability_object_set_sale,
                GroupAbilityCategoryId.OBJECT_MANAGEMENT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.ACCOUNTING,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_ACCOUNTING_ACCOUNTABLE,
                R.string.group_ability_accounting,
                GroupAbilityCategoryId.ACCOUNTING,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.NOTICES,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.NOTICES_SEND, R.string.group_ability_send_notices, GroupAbilityCategoryId.NOTICES),
            GroupAbilityDescriptor(GroupPowers.NOTICES_RECEIVE, R.string.group_ability_receive_notices, GroupAbilityCategoryId.NOTICES),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.CHAT,
        abilities = listOf(
            GroupAbilityDescriptor(GroupPowers.GP_SESSION_JOIN, R.string.group_ability_session_join, GroupAbilityCategoryId.CHAT),
            GroupAbilityDescriptor(GroupPowers.GP_SESSION_VOICE, R.string.group_ability_session_voice, GroupAbilityCategoryId.CHAT),
            GroupAbilityDescriptor(GroupPowers.SESSION_MODERATE, R.string.group_ability_session_moderate, GroupAbilityCategoryId.CHAT),
            GroupAbilityDescriptor(
                GroupPowers.GP_SESSION_POST_LINKS,
                R.string.group_ability_session_post_links,
                GroupAbilityCategoryId.CHAT,
            ),
        ),
    ),
    GroupAbilityCategory(
        id = GroupAbilityCategoryId.EXPERIENCES,
        abilities = listOf(
            GroupAbilityDescriptor(
                GroupPowers.GP_EXPERIENCE_ADMIN,
                R.string.group_ability_experience_admin,
                GroupAbilityCategoryId.EXPERIENCES,
            ),
            GroupAbilityDescriptor(
                GroupPowers.GP_EXPERIENCE_CREATOR,
                R.string.group_ability_experience_creator,
                GroupAbilityCategoryId.EXPERIENCES,
            ),
        ),
    ),
)

internal val EDITABLE_GROUP_ABILITIES: List<GroupAbilityDescriptor> =
    GROUP_ABILITY_CATEGORIES.flatMap { it.abilities }

/** Counts how many abilities in [abilities] are enabled in [powers]. */
internal fun countEnabledAbilities(
    powers: Long,
    abilities: List<GroupAbilityDescriptor> = EDITABLE_GROUP_ABILITIES,
): Int = abilities.count { GroupPowers.hasPower(powers, it.bit) }

/**
 * Sets or clears all ability bits belonging to [category] while preserving every other bit
 * in the 64-bit [powers] mask (including non-editable internal flags such as bit 47).
 */
internal fun applyCategoryPowers(
    powers: Long,
    category: GroupAbilityCategory,
    enableAll: Boolean,
): Long = if (enableAll) {
    powers or category.categoryMask
} else {
    powers and category.categoryMask.inv()
}

internal const val GROUP_INLINE_LOAD_TIMEOUT_MS: Long = 10_000L

internal enum class GroupInlineLoadStatus {
    LOADING,
    FAILED,
}

internal data class GroupInlineLoadState(
    val status: GroupInlineLoadStatus = GroupInlineLoadStatus.LOADING,
    val errorMessage: String? = null,
)

internal data class GroupInlineLoaderController(
    val state: GroupInlineLoadState,
    val retry: () -> Unit,
)

@Composable
internal fun rememberGroupInlineLoader(
    groupId: UUID?,
    hasData: Boolean,
    isConnected: Boolean,
    session: ViewerSession,
    disconnectedMessage: String,
    timeoutMessage: String,
    failureMessage: String,
    enabled: Boolean = true,
    timeoutMs: Long = GROUP_INLINE_LOAD_TIMEOUT_MS,
    request: (UUID) -> Unit,
): GroupInlineLoaderController {
    val context = LocalContext.current
    var retryNonce by remember(groupId) { mutableIntStateOf(0) }
    var loadState by remember(groupId) { mutableStateOf(GroupInlineLoadState()) }
    val currentHasData by rememberUpdatedState(hasData)
    val currentRequest by rememberUpdatedState(request)

    LaunchedEffect(groupId, isConnected, retryNonce, enabled) {
        if (!enabled || groupId == null) return@LaunchedEffect
        if (currentHasData) {
            if (isConnected) {
                val _ = runConnectedSessionAction(session) {
                    currentRequest(groupId)
                }
            }
            return@LaunchedEffect
        }
        loadState = GroupInlineLoadState(status = GroupInlineLoadStatus.LOADING)
        var errorMsg: String? = null
        val dispatched = try {
            runConnectedSessionAction(
                session = session,
                disconnectedMessage = disconnectedMessage,
                onDisconnected = { errorMsg = it },
            ) {
                currentRequest(groupId)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            errorMsg = e.toUserFacingError(
                context = context,
                fallbackMessage = failureMessage,
                logTag = "GroupAdminPanels",
            )
            false
        }
        if (!dispatched) {
            loadState = GroupInlineLoadState(
                status = GroupInlineLoadStatus.FAILED,
                errorMessage = errorMsg ?: failureMessage,
            )
            return@LaunchedEffect
        }
        delay(timeoutMs)
        if (!currentHasData) {
            loadState = GroupInlineLoadState(
                status = GroupInlineLoadStatus.FAILED,
                errorMessage = timeoutMessage,
            )
        }
    }

    return GroupInlineLoaderController(
        state = loadState,
        retry = { retryNonce++ },
    )
}

@Composable
internal fun GroupInlineLoaderStateView(
    state: GroupInlineLoadState,
    loadingText: String,
    onRetry: () -> Unit,
    loadingTestTag: String,
    errorTestTag: String,
    retryTestTag: String,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    if (state.status == GroupInlineLoadStatus.LOADING) {
        LinkpointLoadingState(
            layout = LinkpointLoadingLayout.Inline,
            size = 16.dp,
            label = loadingText,
            labelStyle = MaterialTheme.typography.bodySmall,
            labelColor = cs.onSurfaceVariant,
            contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: inline loading indicator inside parent section
            modifier = modifier
                .fillMaxWidth()
                .testTag(loadingTestTag),
        )
    } else {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .testTag(errorTestTag),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedInlineStatusText(
                text = state.errorMessage.orEmpty(),
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("${errorTestTag}_message"),
            )
            ThemedButton(
                onClick = onRetry,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(retryTestTag),
            ) {
                Text(stringResource(R.string.action_retry))
            }
        }
    }
}

/**
 * Populates the `Roles` tab inside [GroupsScreen]'s `LazyColumn`.
 * Gates creation, editing, and deletion on the resident's `effectivePowers`.
 */
internal fun LazyListScope.groupRolesTabContent(
    roles: List<GroupRoleData>,
    ownerRoleId: UUID,
    effectivePowers: Long,
    onCreateRole: () -> Unit,
    onEditRole: (GroupRoleData) -> Unit,
    onDeleteRole: (GroupRoleData) -> Unit,
    rolesLoadState: GroupInlineLoadState? = null,
    onRetryRoles: (() -> Unit)? = null,
) {
    val canCreate = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_CREATE)
    val canEdit = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_PROPERTIES) ||
        GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_CHANGE_ACTIONS)
    val canDelete = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_DELETE)

    item(key = "grp_roles_header") {
        ThemedToolPanel(
            title = stringResource(R.string.group_roles_panel_title),
            subtitle = stringResource(R.string.group_roles_panel_subtitle),
        ) {
            if (canCreate) {
                ThemedButton(
                    onClick = onCreateRole,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_new_role_button"),
                ) {
                    Icon(Icons.Filled.AddCircleOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(R.string.group_action_new_role))
                }
            }
        }
    }

    if (roles.isEmpty()) {
        item(key = "grp_roles_empty") {
            if (rolesLoadState != null && onRetryRoles != null) {
                GroupInlineLoaderStateView(
                    state = rolesLoadState,
                    loadingText = stringResource(R.string.group_roles_empty),
                    onRetry = onRetryRoles,
                    loadingTestTag = "group_detail_roles_loading",
                    errorTestTag = "group_detail_roles_error",
                    retryTestTag = "group_detail_roles_retry",
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            } else {
                Text(
                    text = stringResource(R.string.group_roles_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                )
            }
        }
    } else {
        items(roles, key = { "role_${it.roleId}" }) { role ->
            val isEveryone = role.roleId == Messages.NULL_UUID
            val isOwners = ownerRoleId != Messages.NULL_UUID && role.roleId == ownerRoleId
            val allowDelete = canDelete && !isEveryone && !isOwners
            GroupRoleCard(
                role = role,
                canEdit = canEdit,
                canDelete = allowDelete,
                onEdit = { onEditRole(role) },
                onDelete = { onDeleteRole(role) },
            )
        }
    }
}

@Composable
internal fun GroupRoleAbilityChips(
    powers: Long,
    modifier: Modifier = Modifier,
    maxChips: Int? = null,
) {
    val activeAbilityLabels = remember(powers) {
        EDITABLE_GROUP_ABILITIES.filter { GroupPowers.hasPower(powers, it.bit) }
    }
    if (activeAbilityLabels.isEmpty()) return
    val visibleAbilities = if (maxChips != null) {
        activeAbilityLabels.take(maxChips)
    } else {
        activeAbilityLabels
    }
    val overflowCount = (activeAbilityLabels.size - visibleAbilities.size).coerceAtLeast(0)
    val cs = MaterialTheme.colorScheme
    val chipColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        visibleAbilities.forEach { desc ->
            ThemedSurface(
                shape = MaterialTheme.shapes.small,
                containerColor = chipColors.container,
            ) {
                Text(
                    text = stringResource(desc.labelRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = chipColors.content,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                )
            }
        }
        if (overflowCount > 0) {
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = MaterialTheme.shapes.small,
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.outlineVariant,
                modifier = Modifier.testTag("group_role_abilities_overflow_chip"),
            ) {
                Text(
                    text = pluralStringResource(R.plurals.group_role_abilities_overflow_chip, overflowCount, overflowCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun GroupRoleCard(
    role: GroupRoleData,
    canEdit: Boolean,
    canDelete: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTagForRoleId("group_role_card", role.roleId),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = role.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = role.title.ifBlank { "—" },
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedSurface(
                    shape = MaterialTheme.shapes.small,
                    containerColor = cs.surfaceContainerHigh,
                    border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
                ) {
                    Text(
                        text = pluralStringResource(R.plurals.group_member_count, role.memberCount, role.memberCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                    )
                }
            }

            if (role.description.isNotBlank()) {
                Text(
                    text = role.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }

            GroupRoleAbilityChips(
                powers = role.powers,
                maxChips = 4,
            )

            if (canEdit || canDelete) {
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) {
                    if (canEdit) {
                        ThemedButton(
                            onClick = onEdit,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForRoleId("group_role_edit", role.roleId),
                        ) {
                            Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.group_role_action_edit))
                        }
                    }
                    if (canDelete) {
                        ThemedButton(
                            onClick = onDelete,
                            variant = ThemedButtonVariant.TEXT,
                            colors = ButtonDefaults.textButtonColors(contentColor = cs.error),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForRoleId("group_role_delete", role.roleId),
                        ) {
                            Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.group_role_action_delete))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Populates the `Bans` tab inside [GroupsScreen]'s `LazyColumn`.
 * Gracefully shows unavailable state when `GroupBanList` capability is omitted by the region,
 * or permission notice when the resident lacks `GROUP_BAN_ACCESS`.
 */
internal fun LazyListScope.groupBansTabContent(
    banListState: GroupBanListState,
    canBanAccess: Boolean,
    knownNames: Map<UUID, String>,
    actionError: String?,
    onRefresh: () -> Unit,
    onAddBan: () -> Unit,
    onUnban: (GroupBanEntry) -> Unit,
) {
    if (!canBanAccess) {
        item(key = "grp_bans_no_perm") {
            ThemedToolPanel(
                title = stringResource(R.string.group_bans_panel_title),
                subtitle = stringResource(R.string.group_bans_no_permission),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(LinkpointIcons.System.PermissionsShield, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = stringResource(R.string.group_bans_no_permission),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    if (!banListState.capAvailable) {
        item(key = "grp_bans_unavailable") {
            ThemedToolPanel(
                title = stringResource(R.string.group_bans_cap_unavailable_title),
                modifier = Modifier.testTag("group_bans_cap_unavailable"),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(Icons.Filled.GppBad, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = stringResource(R.string.group_bans_cap_unavailable_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    item(key = "grp_bans_header") {
        ThemedToolPanel(
            title = stringResource(R.string.group_bans_panel_title),
            subtitle = stringResource(R.string.group_bans_panel_subtitle),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onAddBan,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_ban_resident_button"),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.group_action_ban_resident), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ThemedHudChip(
                    label = stringResource(R.string.group_action_refresh_bans),
                    icon = LinkpointIcons.Action.Refresh,
                    onClick = onRefresh,
                    modifier = Modifier.testTag("group_bans_refresh_button"),
                )
            }
        }
    }

    val combinedError = actionError ?: banListState.error
    if (combinedError != null) {
        item(key = "grp_bans_error") {
            ThemedInlineStatusText(
                text = combinedError,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("group_bans_error"),
            )
        }
    }

    if (banListState.loading && banListState.entries.isEmpty()) {
        item(key = "grp_bans_loading") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing),
                horizontalArrangement = Arrangement.Center,
            ) {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 20.dp,
                    label = stringResource(R.string.group_bans_loading),
                )
            }
        }
    } else if (banListState.entries.isEmpty()) {
        item(key = "grp_bans_empty") {
            Text(
                text = stringResource(R.string.group_bans_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            )
        }
    } else {
        items(banListState.entries, key = { "ban_${it.agentId}" }) { entry ->
            val resolvedName = knownNames[entry.agentId]?.ifBlank { null } ?: "—"
            val dateDisplay = entry.banDateIso.ifBlank { "—" }
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("group_ban_row_${entry.agentId}"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                        Text(
                            text = resolvedName,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(R.string.group_ban_date_label, dateDisplay),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = entry.agentId.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = { onUnban(entry) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_unban_${entry.agentId}"),
                    ) {
                        Text(stringResource(R.string.group_action_unban))
                    }
                }
            }
        }
    }
}

/** Dialog for creating a new group role or editing an existing role's properties and powers. */
@Composable
internal fun RoleEditorDialog(
    host: ViewerHost,
    groupId: UUID,
    existingRole: GroupRoleData?,
    isOwnersRole: Boolean,
    effectivePowers: Long,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val isCreate = existingRole == null
    val canEditProperties = isCreate || GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_PROPERTIES)
    val canEditAbilities = (isCreate || GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_CHANGE_ACTIONS)) && !isOwnersRole

    val baselineName = existingRole?.name.orEmpty()
    val baselineTitle = existingRole?.title.orEmpty()
    val baselineDescription = existingRole?.description.orEmpty()
    val baselinePowers = existingRole?.powers ?: 0L
    val roleKey = "$groupId:${existingRole?.roleId}"

    var name by rememberSaveable(roleKey) { mutableStateOf(baselineName) }
    var title by rememberSaveable(roleKey) { mutableStateOf(baselineTitle) }
    var description by rememberSaveable(roleKey) { mutableStateOf(baselineDescription) }
    var powers by rememberSaveable(roleKey) { mutableLongStateOf(baselinePowers) }
    var abilitySearchQuery by rememberSaveable(roleKey) { mutableStateOf("") }
    var showEnabledOnly by rememberSaveable(roleKey) { mutableStateOf(false) }
    var expandedCategoryKeys by rememberSaveable(roleKey) { mutableStateOf(emptyList<String>()) }
    var nameError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by remember(roleKey) { mutableStateOf(false) }
    val hasUnsavedChanges = name != baselineName ||
        title != baselineTitle ||
        description != baselineDescription ||
        powers != baselinePowers
    val context = LocalContext.current
    val nameRequiredText = stringResource(R.string.group_role_name_required)
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val saveFailedMsg = stringResource(R.string.group_role_save_failed)
    val totalEnabledCount = remember(powers) { countEnabledAbilities(powers) }
    val trimmedQuery = abilitySearchQuery.trim()
    val hasActiveFilter = trimmedQuery.isNotEmpty() || showEnabledOnly

    ThemedDialog(
        title = stringResource(
            if (isCreate) R.string.group_role_editor_create_title else R.string.group_role_editor_edit_title,
        ),
        onDismissRequest = onDismiss,
        canDismiss = !hasUnsavedChanges,
        onDismissBlocked = { showDiscardConfirm = true },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmedName = name.trim()
                    if (trimmedName.isEmpty()) {
                        nameError = nameRequiredText
                        return@ThemedButton
                    }
                    submitError = null
                    val succeeded = try {
                        runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { submitError = it },
                        ) {
                            if (isCreate) {
                                val _ = host.session.createGroupRole(
                                    groupId = groupId,
                                    name = trimmedName,
                                    title = title.trim(),
                                    description = description.trim(),
                                    powers = powers,
                                )
                            } else {
                                val updateType = when {
                                    canEditProperties && canEditAbilities -> GroupRoleUpdateType.UPDATE_ALL
                                    canEditAbilities -> GroupRoleUpdateType.UPDATE_POWERS
                                    else -> GroupRoleUpdateType.UPDATE_PROPERTIES
                                }
                                host.session.updateGroupRole(
                                    groupId = groupId,
                                    roleId = existingRole.roleId,
                                    name = trimmedName,
                                    title = title.trim(),
                                    description = description.trim(),
                                    powers = powers,
                                    updateType = updateType,
                                )
                            }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        submitError = e.toUserFacingError(
                            context = context,
                            fallbackMessage = saveFailedMsg,
                            logTag = "GroupAdminPanels",
                        )
                        false
                    }
                    if (succeeded) {
                        onDismiss()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_role_save_button"),
            ) {
                Text(stringResource(R.string.group_role_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { if (hasUnsavedChanges) showDiscardConfirm = true else onDismiss() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_role_editor_reconnecting_banner")
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                        submitError = null
                    },
                    enabled = canEditProperties,
                    label = { Text(stringResource(R.string.group_role_name_label)) },
                    errorMessage = nameError,
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("group_role_name_input"),
                )
                ThemedTextField(
                    value = title,
                    onValueChange = {
                        title = it
                        submitError = null
                    },
                    enabled = canEditProperties,
                    label = { Text(stringResource(R.string.group_role_title_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("group_role_title_input"),
                )
            }
            ThemedTextField(
                value = description,
                onValueChange = {
                    description = it
                    submitError = null
                },
                enabled = canEditProperties,
                label = { Text(stringResource(R.string.group_role_description_label)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_role_description_input"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.group_role_abilities_heading),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = pluralStringResource(
                        R.plurals.group_role_abilities_count,
                        totalEnabledCount,
                        totalEnabledCount,
                        EDITABLE_GROUP_ABILITIES.size,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("group_role_abilities_count"),
                )
            }
            if (isOwnersRole) {
                Text(
                    text = stringResource(R.string.group_role_owners_locked_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedTextField(
                    value = abilitySearchQuery,
                    onValueChange = { abilitySearchQuery = it },
                    placeholder = {
                        Text(
                            text = pluralStringResource(
                                R.plurals.group_role_abilities_search_placeholder,
                                EDITABLE_GROUP_ABILITIES.size,
                                EDITABLE_GROUP_ABILITIES.size,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = if (abilitySearchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { abilitySearchQuery = "" },
                                modifier = Modifier.testTag("group_role_abilities_search_clear"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(R.string.group_role_abilities_search_clear_cd),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .worldTextInputFocus(host.worldInput)
                        .testTag("group_role_abilities_search_input"),
                )
                ThemedChip(
                    onClick = { showEnabledOnly = !showEnabledOnly },
                    selected = showEnabledOnly,
                    leadingIcon = if (showEnabledOnly) {
                        {
                            Icon(
                                imageVector = LinkpointIcons.Status.Confirm,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                    label = {
                        Text(
                            text = stringResource(R.string.group_role_abilities_enabled_only),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_role_abilities_enabled_only_chip"),
                )
            }
            var visibleCategoryCount = 0
            GROUP_ABILITY_CATEGORIES.forEach { category ->
                val categoryTitle = stringResource(category.titleRes)
                val categoryMatchesQuery = trimmedQuery.isNotEmpty() &&
                    categoryTitle.contains(trimmedQuery, ignoreCase = true)
                val filteredAbilities = category.abilities.filter { ability ->
                    val abilityLabel = stringResource(ability.labelRes)
                    val matchesSearch = trimmedQuery.isEmpty() ||
                        categoryMatchesQuery ||
                        abilityLabel.contains(trimmedQuery, ignoreCase = true)
                    val matchesEnabled = !showEnabledOnly || GroupPowers.hasPower(powers, ability.bit)
                    matchesSearch && matchesEnabled
                }
                if (filteredAbilities.isNotEmpty()) {
                    visibleCategoryCount++
                    val enabledInCategory = countEnabledAbilities(powers, category.abilities)
                    val allEnabledInCategory = enabledInCategory == category.abilities.size
                    val isExpanded = hasActiveFilter || category.id.key in expandedCategoryKeys
                    val badgeColors = if (enabledInCategory > 0) {
                        cs.opaqueContainerColors(ContainerTone.PRIMARY)
                    } else {
                        null
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        borderColor = cs.outlineVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("group_role_category_card_${category.id.key}"),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedExpandableRow(
                                    expanded = isExpanded,
                                    onClick = {
                                        expandedCategoryKeys = if (category.id.key in expandedCategoryKeys) {
                                            expandedCategoryKeys - category.id.key
                                        } else {
                                            expandedCategoryKeys + category.id.key
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("group_role_category_header_${category.id.key}"),
                                ) {
                                    Icon(
                                        imageVector = if (isExpanded) {
                                            LinkpointIcons.Nav.ChevronUp
                                        } else {
                                            LinkpointIcons.Nav.ChevronDown
                                        },
                                        contentDescription = null,
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Text(
                                        text = categoryTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.CARD,
                                        shape = MaterialTheme.shapes.small,
                                        containerColor = badgeColors?.container ?: cs.surfaceContainerHigh,
                                        useDefaultBorder = false,
                                        modifier = Modifier.testTag("group_role_category_count_${category.id.key}"),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                R.string.group_role_category_count,
                                                enabledInCategory,
                                                category.abilities.size,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeColors?.content ?: cs.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                                        )
                                    }
                                }
                                if (isExpanded && canEditAbilities) {
                                    ThemedButton(
                                        onClick = {
                                            powers = applyCategoryPowers(
                                                powers = powers,
                                                category = category,
                                                enableAll = !allEnabledInCategory,
                                            )
                                            submitError = null
                                        },
                                        variant = ThemedButtonVariant.TEXT,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("group_role_category_bulk_${category.id.key}"),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                if (allEnabledInCategory) {
                                                    R.string.group_role_abilities_clear
                                                } else {
                                                    R.string.group_role_abilities_select_all
                                                },
                                            ),
                                        )
                                    }
                                }
                            }
                            if (isExpanded) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
                                ) {
                                    filteredAbilities.forEachIndexed { index, ability ->
                                        if (index > 0) {
                                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                        }
                                        val checked = GroupPowers.hasPower(powers, ability.bit)
                                        GroupAdminSwitchRow(
                                            label = stringResource(ability.labelRes),
                                            checked = checked,
                                            enabled = canEditAbilities,
                                            onCheckedChange = { enabled ->
                                                powers = if (enabled) {
                                                    powers or ability.bit
                                                } else {
                                                    powers and ability.bit.inv()
                                                }
                                                submitError = null
                                            },
                                            modifier = Modifier.testTag("group_role_ability_bit_${ability.bitPosition}"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (visibleCategoryCount == 0) {
                Text(
                    text = stringResource(R.string.group_role_abilities_no_matches),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("group_role_abilities_no_matches"),
                )
            }
            if (submitError != null) {
                ThemedInlineStatusText(
                    text = submitError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_role_editor_error"),
                )
            }
        }
    }

    if (showDiscardConfirm) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_role_discard_confirm",
            keepEditingTestTag = "group_role_discard_keep_editing",
        )
    }
}

/** Explicit confirmation dialog before deleting a non-default group role. */
@Composable
internal fun DeleteRoleConfirmDialog(
    role: GroupRoleData,
    groupName: String,
    onConfirm: () -> String?,
    onDismiss: () -> Unit,
    isConnected: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    var submitError by remember(role.roleId) { mutableStateOf<String?>(null) }
    ThemedDialog(
        title = stringResource(R.string.group_role_delete_confirm_title, role.name.ifBlank { "—" }),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    submitError = null
                    val error = onConfirm()
                    if (error == null) {
                        onDismiss()
                    } else {
                        submitError = error
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_role_delete_confirm_button"),
            ) {
                Text(stringResource(R.string.group_role_delete_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_role_delete_reconnecting_banner")
            }
            Text(stringResource(R.string.group_role_delete_confirm_body, role.name.ifBlank { "—" }, groupName))
            if (submitError != null) {
                ThemedInlineStatusText(
                    text = submitError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_role_delete_error"),
                )
            }
        }
    }
}

/** Explicit confirmation dialog before banning a resident from a group. */
@Composable
internal fun BanConfirmDialog(
    targetName: String,
    groupName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedDialog(
        title = stringResource(R.string.group_ban_confirm_title, targetName),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = cs.error, contentColor = cs.onError),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_ban_confirm_button"),
            ) {
                Text(stringResource(R.string.group_ban_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Text(stringResource(R.string.group_ban_confirm_body, targetName, groupName))
    }
}

/** Dialog to select a resident by UUID or known name to ban from the group. */
@Composable
internal fun BanResidentDialog(
    host: ViewerHost,
    knownNames: Map<UUID, String>,
    protectedIds: Set<UUID>,
    onSelectResident: (UUID, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    val invalidMsg = stringResource(R.string.group_ban_add_invalid)
    val protectedMsg = stringResource(R.string.group_ban_add_self_or_owner)

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val candidates = remember(query, knownNames, protectedIds, activeLocaleTags, defaultLocale) {
        val q = query.trim().lowercase()
        val nameComparator = LocaleFormatters.stringComparator(locale = defaultLocale)
        knownNames.entries
            .asSequence()
            .filter { (id, name) ->
                id != Messages.NULL_UUID &&
                    id !in protectedIds &&
                    name.isNotBlank() &&
                    (q.isEmpty() || name.lowercase().contains(q) || id.toString().lowercase().contains(q))
            }
            .sortedWith(
                compareBy<Map.Entry<UUID, String>, String>(nameComparator) { it.value }
                    .thenBy { it.key },
            )
            .take(8)
            .toList()
    }

    ThemedDialog(
        title = stringResource(R.string.group_ban_add_title),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmed = query.trim()
                    val parsedUuid = runCatching { UUID.fromString(trimmed) }.getOrNull()
                    val matchedByName = if (parsedUuid == null && trimmed.isNotEmpty()) {
                        knownNames.entries.firstOrNull { it.value.equals(trimmed, ignoreCase = true) }?.key
                    } else {
                        null
                    }
                    val resolvedId = parsedUuid ?: matchedByName
                    when {
                        resolvedId == null || resolvedId == Messages.NULL_UUID -> inputError = invalidMsg
                        resolvedId in protectedIds -> inputError = protectedMsg
                        else -> onSelectResident(resolvedId, knownNames[resolvedId] ?: resolvedId.toString().take(8))
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.group_action_ban))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = query,
                onValueChange = {
                    query = it
                    inputError = null
                },
                label = { Text(stringResource(R.string.group_ban_add_input_label)) },
                placeholder = { Text(stringResource(R.string.group_ban_add_input_hint)) },
                errorMessage = inputError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_ban_resident_input"),
            )
            if (candidates.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.group_ban_known_residents_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                candidates.forEach { (id, name) ->
                    ThemedButton(
                        onClick = { onSelectResident(id, name) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Dialog for assigning or removing roles on a group member. */
@Composable
internal fun AssignMemberRolesDialog(
    member: GroupMember,
    memberName: String,
    roles: List<GroupRoleData>,
    initialAssignedRoleIds: Set<UUID>,
    ownerRoleId: UUID,
    selfId: UUID,
    effectivePowers: Long,
    onSave: (addRoleIds: Set<UUID>, removeRoleIds: Set<UUID>) -> String?,
    onDismiss: () -> Unit,
    isConnected: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val canAssign = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_ASSIGN_MEMBER)
    val canRemove = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_REMOVE_MEMBER)
    val protectOwnerRole = ownerRoleId != Messages.NULL_UUID && (member.isOwner || member.agentId == selfId)

    var selectedRoles by remember(member.agentId, initialAssignedRoleIds) {
        mutableStateOf(initialAssignedRoleIds + Messages.NULL_UUID)
    }
    var submitError by remember(member.agentId) { mutableStateOf<String?>(null) }

    ThemedDialog(
        title = stringResource(R.string.group_assign_roles_title, memberName),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    submitError = null
                    val addIds = (selectedRoles - initialAssignedRoleIds) - Messages.NULL_UUID
                    val removeIds = (initialAssignedRoleIds - selectedRoles) - Messages.NULL_UUID
                    val error = onSave(addIds, removeIds)
                    if (error == null) {
                        onDismiss()
                    } else {
                        submitError = error
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_assign_roles_save_button"),
            ) {
                Text(stringResource(R.string.group_assign_roles_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_assign_roles_reconnecting_banner")
            }
            Text(
                text = stringResource(R.string.group_assign_roles_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            if (roles.isEmpty()) {
                Text(
                    text = stringResource(R.string.group_assign_roles_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                roles.forEach { role ->
                    val isEveryone = role.roleId == Messages.NULL_UUID
                    val isOwners = ownerRoleId != Messages.NULL_UUID && role.roleId == ownerRoleId
                    val checked = isEveryone || role.roleId in selectedRoles
                    val canToggleOn = !checked && canAssign && !isEveryone
                    val canToggleOff = checked && canRemove && !isEveryone && !(isOwners && protectOwnerRole)
                    val enabled = canToggleOn || canToggleOff
                    val hint = when {
                        isEveryone -> stringResource(R.string.group_assign_roles_locked_everyone)
                        isOwners && protectOwnerRole -> stringResource(R.string.group_assign_roles_locked_owner)
                        else -> role.title.ifBlank { null }
                    }
                    GroupAdminSwitchRow(
                        label = role.name.ifBlank { "—" },
                        description = hint,
                        checked = checked,
                        enabled = enabled,
                        onCheckedChange = { next ->
                            selectedRoles = if (next) selectedRoles + role.roleId else selectedRoles - role.roleId
                            submitError = null
                        },
                        modifier = Modifier.testTagForRoleId("group_assign_role_switch", role.roleId),
                    )
                }
            }
            if (submitError != null) {
                ThemedInlineStatusText(
                    text = submitError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_assign_roles_error"),
                )
            }
        }
    }
}

private data class EditGroupInfoDefaults(
    val charterKey: String?,
    val charter: String,
    val insigniaKey: UUID?,
    val insigniaText: String,
    val feeKey: Int?,
    val feeText: String,
    val openEnrollmentKey: Boolean?,
    val openEnrollment: Boolean,
    val showInListKey: Boolean?,
    val showInList: Boolean,
    val maturePublishKey: Boolean?,
    val maturePublish: Boolean,
)

private fun resolveEditGroupInfoDefaults(profile: GroupProfile?): EditGroupInfoDefaults = EditGroupInfoDefaults(
    charterKey = profile?.charter,
    charter = profile?.charter.orEmpty(),
    insigniaKey = profile?.insigniaId,
    insigniaText = profile?.insigniaId?.takeIf { it != Messages.NULL_UUID }?.toString().orEmpty(),
    feeKey = profile?.membershipFee,
    feeText = (profile?.membershipFee ?: 0).toString(),
    openEnrollmentKey = profile?.openEnrollment,
    openEnrollment = profile?.openEnrollment ?: false,
    showInListKey = profile?.showInList,
    showInList = profile?.showInList ?: true,
    maturePublishKey = profile?.maturePublish,
    maturePublish = profile?.maturePublish ?: false,
)

/** Dialog for updating group charter, insignia UUID, membership fee, and enrollment flags. */
@Composable
internal fun EditGroupInfoDialog(
    host: ViewerHost,
    group: GroupInfo,
    profile: GroupProfile?,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val defaults = resolveEditGroupInfoDefaults(profile)
    var charter by rememberSaveable(group.id, defaults.charterKey) { mutableStateOf(defaults.charter) }
    var insigniaText by rememberSaveable(group.id, defaults.insigniaKey) { mutableStateOf(defaults.insigniaText) }
    var feeText by rememberSaveable(group.id, defaults.feeKey) { mutableStateOf(defaults.feeText) }
    var openEnrollment by rememberSaveable(group.id, defaults.openEnrollmentKey) { mutableStateOf(defaults.openEnrollment) }
    var showInList by rememberSaveable(group.id, defaults.showInListKey) { mutableStateOf(defaults.showInList) }
    var maturePublish by rememberSaveable(group.id, defaults.maturePublishKey) { mutableStateOf(defaults.maturePublish) }
    var insigniaError by remember { mutableStateOf<String?>(null) }
    var feeError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var showInsigniaPicker by remember(group.id) { mutableStateOf(false) }
    var showDiscardConfirm by remember(group.id) { mutableStateOf(false) }
    val hasUnsavedChanges = charter != defaults.charter ||
        insigniaText != defaults.insigniaText ||
        feeText != defaults.feeText ||
        openEnrollment != defaults.openEnrollment ||
        showInList != defaults.showInList ||
        maturePublish != defaults.maturePublish
    val context = LocalContext.current
    val invalidInsigniaMsg = stringResource(R.string.group_create_invalid_insignia)
    val invalidFeeMsg = stringResource(R.string.group_create_invalid_fee)
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val saveFailedMsg = stringResource(R.string.group_edit_info_save_failed)

    ThemedDialog(
        title = stringResource(R.string.group_edit_info_title, group.name.ifBlank { "—" }),
        onDismissRequest = onDismiss,
        canDismiss = !hasUnsavedChanges,
        onDismissBlocked = { showDiscardConfirm = true },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val trimmedInsignia = insigniaText.trim()
                    val insigniaUuid = if (trimmedInsignia.isEmpty()) {
                        Messages.NULL_UUID
                    } else {
                        runCatching { UUID.fromString(trimmedInsignia) }.getOrNull()
                    }
                    if (insigniaUuid == null) {
                        insigniaError = invalidInsigniaMsg
                        return@ThemedButton
                    }
                    val parsedFee = feeText.trim().ifEmpty { "0" }.toIntOrNull()
                    if (parsedFee == null || parsedFee < 0) {
                        feeError = invalidFeeMsg
                        return@ThemedButton
                    }
                    submitError = null
                    val succeeded = try {
                        runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { submitError = it },
                        ) {
                            host.session.updateGroupInfo(
                                GroupInfoUpdate(
                                    groupId = group.id,
                                    charter = charter,
                                    showInList = showInList,
                                    insigniaId = insigniaUuid,
                                    membershipFee = parsedFee,
                                    openEnrollment = openEnrollment,
                                    allowPublish = profile?.allowPublish ?: true,
                                    maturePublish = maturePublish,
                                ),
                            )
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        submitError = e.toUserFacingError(
                            context = context,
                            fallbackMessage = saveFailedMsg,
                            logTag = "GroupAdminPanels",
                        )
                        false
                    }
                    if (succeeded) {
                        onDismiss()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_edit_info_save_button"),
            ) {
                Text(stringResource(R.string.group_edit_info_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { if (hasUnsavedChanges) showDiscardConfirm = true else onDismiss() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_edit_info_reconnecting_banner")
            }
            ThemedTextField(
                value = charter,
                onValueChange = {
                    charter = it
                    submitError = null
                },
                label = { Text(stringResource(R.string.group_create_charter_label)) },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_edit_charter_input"),
            )
            GroupInsigniaEditCard(
                host = host,
                insigniaText = insigniaText,
                insigniaError = insigniaError,
                onInsigniaTextChange = {
                    insigniaText = it
                    insigniaError = null
                    submitError = null
                },
                onPick = { showInsigniaPicker = true },
                onClear = {
                    insigniaText = ""
                    insigniaError = null
                    submitError = null
                },
                previewTag = "group_edit_insignia_preview",
                pickTag = "group_edit_insignia_choose",
                clearTag = "group_edit_insignia_clear",
                manualToggleTag = "group_edit_insignia_manual_toggle",
                inputTag = "group_edit_insignia_input",
            )
            ThemedTextField(
                value = feeText,
                onValueChange = {
                    feeText = it
                    feeError = null
                    submitError = null
                },
                label = { Text(stringResource(R.string.group_create_fee_label)) },
                errorMessage = feeError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_edit_fee_input"),
            )
            GroupAdminSwitchRow(
                label = stringResource(R.string.group_create_open_enrollment),
                description = stringResource(R.string.group_create_open_enrollment_desc),
                checked = openEnrollment,
                onCheckedChange = {
                    openEnrollment = it
                    submitError = null
                },
            )
            GroupAdminSwitchRow(
                label = stringResource(R.string.group_create_show_in_search),
                description = stringResource(R.string.group_create_show_in_search_desc),
                checked = showInList,
                onCheckedChange = {
                    showInList = it
                    submitError = null
                },
            )
            GroupAdminSwitchRow(
                label = stringResource(R.string.group_create_mature),
                description = stringResource(R.string.group_create_mature_desc),
                checked = maturePublish,
                onCheckedChange = {
                    maturePublish = it
                    submitError = null
                },
            )
            if (submitError != null) {
                ThemedInlineStatusText(
                    text = submitError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_edit_info_error"),
                )
            }
        }
    }

    if (showInsigniaPicker) {
        InventoryTexturePickerDialog(
            host = host,
            slot = ProfilePortraitSlot.SECOND_LIFE,
            titleOverride = stringResource(R.string.group_insignia_picker_title),
            onSelectTexture = { selectedUuid ->
                insigniaText = selectedUuid?.toString().orEmpty()
                insigniaError = null
                submitError = null
                showInsigniaPicker = false
            },
            onDismiss = { showInsigniaPicker = false },
        )
    }

    if (showDiscardConfirm) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_edit_info_discard_confirm",
            keepEditingTestTag = "group_edit_info_discard_keep_editing",
        )
    }
}

/**
 * Dialog for founding a new Second Life group with an explicit L$100 creation fee warning
 * and confirmation step before sending `CreateGroupRequest`.
 */
@Composable
internal fun CreateGroupDialog(
    host: ViewerHost,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()

    var name by rememberSaveable { mutableStateOf("") }
    var charter by rememberSaveable { mutableStateOf("") }
    var insigniaText by rememberSaveable { mutableStateOf("") }
    var feeText by rememberSaveable { mutableStateOf("0") }
    var openEnrollment by rememberSaveable { mutableStateOf(true) }
    var showInList by rememberSaveable { mutableStateOf(true) }
    var maturePublish by rememberSaveable { mutableStateOf(false) }

    var nameError by remember { mutableStateOf<String?>(null) }
    var insigniaError by remember { mutableStateOf<String?>(null) }
    var feeError by remember { mutableStateOf<String?>(null) }
    var submitError by remember { mutableStateOf<String?>(null) }
    var submitting by remember { mutableStateOf(false) }
    var showInsigniaPicker by remember { mutableStateOf(false) }
    var showFeeConfirm by remember { mutableStateOf(false) }
    var showDiscardConfirm by remember { mutableStateOf(false) }
    val hasUnsavedChanges = name.isNotEmpty() ||
        charter.isNotEmpty() ||
        insigniaText.isNotEmpty() ||
        feeText != "0" ||
        !openEnrollment ||
        !showInList ||
        maturePublish

    val context = LocalContext.current
    val nameRequiredMsg = stringResource(R.string.group_create_name_required)
    val invalidInsigniaMsg = stringResource(R.string.group_create_invalid_insignia)
    val invalidFeeMsg = stringResource(R.string.group_create_invalid_fee)
    val genericFailMsg = stringResource(R.string.group_create_failed)

    ThemedDialog(
        title = stringResource(R.string.group_create_title),
        onDismissRequest = { if (!submitting) onDismiss() },
        canDismiss = !submitting && !hasUnsavedChanges,
        onDismissBlocked = {
            if (!submitting && hasUnsavedChanges) {
                showDiscardConfirm = true
            }
        },
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                enabled = !submitting,
                onClick = {
                    if (name.trim().isEmpty()) {
                        nameError = nameRequiredMsg
                        return@ThemedButton
                    }
                    val trimmedInsignia = insigniaText.trim()
                    if (trimmedInsignia.isNotEmpty() && runCatching { UUID.fromString(trimmedInsignia) }.isFailure) {
                        insigniaError = invalidInsigniaMsg
                        return@ThemedButton
                    }
                    val parsedFee = feeText.trim().ifEmpty { "0" }.toIntOrNull()
                    if (parsedFee == null || parsedFee < 0) {
                        feeError = invalidFeeMsg
                        return@ThemedButton
                    }
                    showFeeConfirm = true
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_create_submit_button"),
            ) {
                Text(stringResource(R.string.group_create_submit))
            }
        },
        dismissButton = {
            ThemedButton(
                enabled = !submitting,
                onClick = {
                    if (!submitting) {
                        if (hasUnsavedChanges) showDiscardConfirm = true else onDismiss()
                    }
                },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            val feeNoticeColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
            ThemedSurface(
                shape = MaterialTheme.shapes.small,
                containerColor = feeNoticeColors.container,
                border = LocalLinkpointLook.current.borderStroke(color = cs.outlineVariant),
            ) {
                Text(
                    text = stringResource(R.string.group_create_fee_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = feeNoticeColors.content,
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                )
            }
            ThemedTextField(
                value = name,
                onValueChange = {
                    name = it
                    nameError = null
                    submitError = null
                },
                enabled = !submitting,
                label = { Text(stringResource(R.string.group_create_name_label)) },
                errorMessage = nameError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_create_name_input"),
            )
            ThemedTextField(
                value = charter,
                onValueChange = { charter = it },
                enabled = !submitting,
                label = { Text(stringResource(R.string.group_create_charter_label)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput),
            )
            GroupInsigniaEditCard(
                host = host,
                insigniaText = insigniaText,
                insigniaError = insigniaError,
                onInsigniaTextChange = {
                    insigniaText = it
                    insigniaError = null
                    submitError = null
                },
                onPick = { showInsigniaPicker = true },
                onClear = {
                    insigniaText = ""
                    insigniaError = null
                    submitError = null
                },
                previewTag = "group_create_insignia_preview",
                pickTag = "group_create_insignia_choose",
                clearTag = "group_create_insignia_clear",
                manualToggleTag = "group_create_insignia_manual_toggle",
                inputTag = "group_create_insignia_input",
                enabled = !submitting,
            )
            ThemedTextField(
                value = feeText,
                onValueChange = {
                    feeText = it
                    feeError = null
                },
                enabled = !submitting,
                label = { Text(stringResource(R.string.group_create_fee_label)) },
                errorMessage = feeError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput),
            )
            GroupAdminSwitchRow(
                label = stringResource(R.string.group_create_open_enrollment),
                description = stringResource(R.string.group_create_open_enrollment_desc),
                checked = openEnrollment,
                enabled = !submitting,
                onCheckedChange = { openEnrollment = it },
            )
            GroupAdminSwitchRow(
                label = stringResource(R.string.group_create_show_in_search),
                description = stringResource(R.string.group_create_show_in_search_desc),
                checked = showInList,
                enabled = !submitting,
                onCheckedChange = { showInList = it },
            )
            GroupAdminSwitchRow(
                label = stringResource(R.string.group_create_mature),
                description = stringResource(R.string.group_create_mature_desc),
                checked = maturePublish,
                enabled = !submitting,
                onCheckedChange = { maturePublish = it },
            )
            if (submitError != null) {
                ThemedInlineStatusText(
                    text = submitError.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.error,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_create_error"),
                )
            }
        }
    }

    if (showInsigniaPicker && !submitting) {
        InventoryTexturePickerDialog(
            host = host,
            slot = ProfilePortraitSlot.SECOND_LIFE,
            titleOverride = stringResource(R.string.group_insignia_picker_title),
            onSelectTexture = { selectedUuid ->
                insigniaText = selectedUuid?.toString().orEmpty()
                insigniaError = null
                submitError = null
                showInsigniaPicker = false
            },
            onDismiss = { showInsigniaPicker = false },
        )
    }

    if (showFeeConfirm) {
        ThemedDialog(
            title = stringResource(R.string.group_create_confirm_title, name.trim()),
            onDismissRequest = { showFeeConfirm = false },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        showFeeConfirm = false
                        submitting = true
                        submitError = null
                        val insigniaUuid = insigniaText.trim().takeIf { it.isNotEmpty() }
                            ?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                            ?: Messages.NULL_UUID
                        val parsedFee = feeText.trim().ifEmpty { "0" }.toIntOrNull()?.coerceAtLeast(0) ?: 0
                        val _ = scope.launch {
                            try {
                                val res = host.session.createGroup(
                                    name = name.trim(),
                                    charter = charter,
                                    showInList = showInList,
                                    insigniaId = insigniaUuid,
                                    membershipFee = parsedFee,
                                    openEnrollment = openEnrollment,
                                    allowPublish = true,
                                    maturePublish = maturePublish,
                                )
                                submitting = false
                                if (res.success) {
                                    onDismiss()
                                } else {
                                    submitError = res.message.ifBlank { genericFailMsg }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                submitting = false
                                submitError = e.toUserFacingError(
                                    context = context,
                                    fallbackMessage = genericFailMsg,
                                    logTag = "GroupAdminPanels",
                                )
                            }
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("group_create_confirm_button"),
                ) {
                    Text(stringResource(R.string.group_create_confirm_action))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { showFeeConfirm = false },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        ) {
            Text(stringResource(R.string.group_create_confirm_body, name.trim()))
        }
    }

    if (showDiscardConfirm && !submitting) {
        ConfirmDiscardChangesDialog(
            onDiscard = {
                showDiscardConfirm = false
                onDismiss()
            },
            onKeepEditing = { showDiscardConfirm = false },
            discardTestTag = "group_create_discard_confirm",
            keepEditingTestTag = "group_create_discard_keep_editing",
        )
    }
}

@Composable
private fun GroupInsigniaEditCard(
    host: ViewerHost,
    insigniaText: String,
    insigniaError: String?,
    onInsigniaTextChange: (String) -> Unit,
    onPick: () -> Unit,
    onClear: () -> Unit,
    previewTag: String,
    pickTag: String,
    clearTag: String,
    manualToggleTag: String,
    inputTag: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val inventory by host.session.inventory.collectAsStateWithLifecycle()
    val previewTextureId = remember(insigniaText) { parseOptionalUuid(insigniaText).getOrNull() }
    val resolvedTextureName = remember(inventory, previewTextureId) {
        BuildStudioTextureLogic.resolveAssetDisplayName(inventory, previewTextureId)
    }
    var showManualUuid by rememberSaveable(inputTag) { mutableStateOf(false) }
    val isManualUuidVisible = showManualUuid || insigniaError != null
    val title = stringResource(R.string.group_insignia_title)
    val subtitle = resolvedTextureName
        ?: previewTextureId?.toString()?.take(8)?.plus("…")
        ?: stringResource(R.string.group_insignia_not_set)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerLow,
            borderColor = cs.outlineVariant,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(densityTokens.cardPadding),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ProfileTexturePreview(
                    host = host,
                    textureId = previewTextureId,
                    contentDescription = title,
                    isAvatarPortrait = false,
                    previewSize = 64.dp,
                    modifier = Modifier
                        .size(64.dp)
                        .audioClickable(enabled = enabled, role = Role.Button, onClick = onPick)
                        .testTag(previewTag),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ThemedButton(
                            onClick = onPick,
                            enabled = enabled,
                            variant = ThemedButtonVariant.TONAL,
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(pickTag),
                        ) {
                            Text(
                                text = stringResource(R.string.group_insignia_choose),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (insigniaText.isNotBlank()) {
                            ThemedButton(
                                onClick = onClear,
                                enabled = enabled,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag(clearTag),
                            ) {
                                Text(
                                    text = stringResource(R.string.group_insignia_clear),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
        ThemedButton(
            onClick = { showManualUuid = !isManualUuidVisible },
            enabled = enabled,
            variant = ThemedButtonVariant.TEXT,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag(manualToggleTag),
        ) {
            Text(
                stringResource(
                    if (isManualUuidVisible) {
                        R.string.group_insignia_manual_uuid_hide
                    } else {
                        R.string.group_insignia_manual_uuid_show
                    },
                ),
            )
        }
        if (isManualUuidVisible) {
            ThemedTextField(
                value = insigniaText,
                onValueChange = onInsigniaTextChange,
                enabled = enabled,
                label = { Text(stringResource(R.string.group_create_insignia_label)) },
                errorMessage = insigniaError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag(inputTag),
            )
        }
    }
}

@Composable
private fun GroupAdminSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    enabled: Boolean = true,
) {
    ThemedSwitchRow(
        title = label,
        summary = description,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}
