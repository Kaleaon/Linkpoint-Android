package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupProfile
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedScreenHeader
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@Composable
fun GroupsRolesSubView(
    host: ViewerHost,
    groups: List<GroupInfo>,
    activeGroupId: UUID?,
    current: GroupInfo?,
    rolesGroupId: UUID?,
    titlesMap: Map<UUID, List<GroupTitle>>,
    rolesMap: Map<UUID, List<GroupRoleData>>,
    profiles: Map<UUID, GroupProfile>,
    isConnected: Boolean,
    disconnectedMsg: String,
    titleUpdateFailedMsg: String,
    roleTitleLoadFailedMsg: String,
    roleTitleLoadTimeoutMsg: String,
    rolesLoadFailedMsg: String,
    rolesLoadTimeoutMsg: String,
    runGroupInlineSessionAction: (String, () -> Unit) -> Unit,
    onSelectRolesGroupId: (UUID) -> Unit,
    onBackToGroups: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val canSetGroup = rememberRlvaCanSetGroup(host)
    val roleGroup = groups.firstOrNull { it.id == rolesGroupId }
        ?: current
        ?: groups.firstOrNull { it.id == activeGroupId }
        ?: groups.firstOrNull()
    val rolesLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val rolesDefaultLocale = Locale.getDefault()
    val rolesPickerGroups = remember(groups, activeGroupId, rolesLocaleTags, rolesDefaultLocale) {
        GroupListSortFilter.filterAndSort(
            groups = groups,
            sortMode = GroupListSortMode.ALPHABETICAL,
            activeGroupId = activeGroupId,
            pinActiveGroup = true,
            locale = rolesDefaultLocale,
        )
    }
    val roleTitlesForSelected = roleGroup?.let { titlesMap[it.id].orEmpty() }.orEmpty()
    val roleListForSelected = roleGroup?.let { rolesMap[it.id].orEmpty() }.orEmpty()
    val roleTitlesLoader = rememberGroupInlineLoader(
        groupId = roleGroup?.id,
        hasData = roleTitlesForSelected.isNotEmpty(),
        isConnected = isConnected,
        session = host.session,
        disconnectedMessage = disconnectedMsg,
        timeoutMessage = roleTitleLoadTimeoutMsg,
        failureMessage = roleTitleLoadFailedMsg,
        request = { targetId -> host.session.requestGroupTitles(targetId) },
    )
    val roleListLoader = rememberGroupInlineLoader(
        groupId = roleGroup?.id,
        hasData = roleListForSelected.isNotEmpty(),
        isConnected = isConnected,
        session = host.session,
        disconnectedMessage = disconnectedMsg,
        timeoutMessage = rolesLoadTimeoutMsg,
        failureMessage = rolesLoadFailedMsg,
        request = { targetId -> host.session.requestGroupRoles(targetId) },
    )
    val shellHeaderController = LocalShellSubscreenHeaderController.current
    val rolesHeaderTitle = roleGroup?.name?.ifBlank { null }
        ?: stringResource(ViewerResourceBridge.stringResByName("social_group_tab_roles", "Roles"))
    val rolesBackCd = stringResource(FeatureSocialR.string.social_info_back_to_groups)
    val currentOnBackToGroups by rememberUpdatedState(onBackToGroups)
    DisposableEffect(shellHeaderController, rolesHeaderTitle, rolesBackCd) {
        shellHeaderController?.set(
            "groups_roles",
            ShellSubscreenHeader(
                title = rolesHeaderTitle,
                onBack = { currentOnBackToGroups() },
                backContentDescription = rolesBackCd,
                backButtonTestTag = "groups_roles_back_button",
            ),
        )
        onDispose {
            shellHeaderController?.set("groups_roles", null)
        }
    }
    ResponsiveLazyColumn(
        modifier = Modifier.fillMaxSize(),
        listModifier = Modifier.testTag("groups_roles_view"),
        maxWidth = 760.dp,
        applyShellOverlayBottomPadding = true,
    ) {
        if (shellHeaderController == null) {
            item(key = "roles_back_header") {
                val look = LocalLinkpointLook.current
                val selectedGroupTitle = roleGroup?.let { group ->
                    group.name.ifBlank {
                        stringResource(ViewerResourceBridge.stringResByName("notif_fallback_group", "Group"))
                    }
                }.orEmpty()
                ThemedScreenHeader(
                    title = selectedGroupTitle,
                    modifier = if (look.cardStackSpacing == 0.dp) {
                        Modifier.padding(bottom = look.listSpacing)
                    } else {
                        Modifier
                    },
                    leadingContent = {
                        ThemedButton(
                            onClick = onBackToGroups,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("groups_roles_back_button"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.Back,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                            Text(rolesBackCd)
                        }
                        if (roleGroup != null) {
                            Spacer(Modifier.width(look.densityTokens.listSpacing))
                        }
                    },
                    titleTestTag = if (roleGroup != null) "groups_roles_selected_group_title" else null,
                    contentPadding = PaddingValues(),
                    applyDefaultContentPadding = false,
                    minHeight = 48.dp,
                    compactOnNarrowOrLargeFont = false,
                )
            }
        }
        if (rolesPickerGroups.size > 1) {
            item(key = "roles_group_picker") {
                val look = LocalLinkpointLook.current
                ThemedFlowActionRow(
                    modifier = Modifier
                        .selectableGroup()
                        .then(
                            if (look.cardStackSpacing == 0.dp) {
                                Modifier.padding(bottom = look.listSpacing)
                            } else {
                                Modifier
                            },
                        )
                        .testTag("roles_group_picker"),
                    horizontalSpacing = 6.dp,
                ) {
                    rolesPickerGroups.forEach { g ->
                        ThemedChip(
                            selected = roleGroup?.id == g.id,
                            onClick = { onSelectRolesGroupId(g.id) },
                            label = { Text(g.name.ifBlank { "—" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTagForGroupId("roles_group_chip", g.id),
                        )
                    }
                }
            }
        }
        if (roleGroup == null) {
            item(key = "roles_empty") {
                Text(
                    text = stringResource(FeatureSocialR.string.group_roles_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        } else {
            val roleTitles = titlesMap[roleGroup.id].orEmpty()
            val roleList = rolesMap[roleGroup.id].orEmpty()
            val roleProfile = profiles[roleGroup.id]
            item(key = "roles_titles_panel") {
                val activeTitle = roleTitles.firstOrNull { it.selected }?.title?.ifBlank { null }
                    ?: roleProfile?.memberTitle?.ifBlank { null }
                    ?: stringResource(ViewerResourceBridge.stringResByName("group_membership_default_title", "Group Membership"))
                ThemedToolPanel(
                    title = stringResource(
                        FeatureSocialR.string.social_info_group_active_title_header,
                        LocaleFormatters.isolateBidi(roleGroup.name.ifBlank { stringResource(ViewerResourceBridge.stringResByName("notif_fallback_group", "Group")) }),
                    ),
                    subtitle = activeTitle,
                ) {
                    if (roleTitles.isEmpty()) {
                        GroupInlineLoaderStateView(
                            state = roleTitlesLoader.state,
                            loadingText = stringResource(ViewerResourceBridge.stringResByName("group_role_title_loading", "Loading available role titles…")),
                            onRetry = roleTitlesLoader.retry,
                            loadingTestTag = "group_roles_titles_loading",
                            errorTestTag = "group_roles_titles_error",
                            retryTestTag = "group_roles_titles_retry",
                            skeletonCount = 1,
                            skeletonMinHeight = 0.dp,
                        )
                    } else {
                        if (!canSetGroup) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("group_roles_titles_rlva_lock"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.System.Locked,
                                    contentDescription = null,
                                    tint = cs.tertiary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(ViewerResourceBridge.stringResByName("social_rlva_group_locked_notice", "Active group and title are locked by RLVa")),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.tertiary,
                                )
                            }
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            roleTitles.forEach { roleTitle ->
                                ThemedChip(
                                    label = roleTitle.title.ifBlank { "—" },
                                    icon = if (canSetGroup) LinkpointIcons.Avatar.Badge else LinkpointIcons.System.Locked,
                                    selected = roleTitle.selected,
                                    enabled = canSetGroup,
                                    stateDescription = if (!canSetGroup) stringResource(ViewerResourceBridge.stringResByName("social_rlva_flag_setgroup_locked", "Group locked")) else null,
                                    onClick = {
                                        runGroupInlineSessionAction(titleUpdateFailedMsg) {
                                            host.session.updateGroupTitle(roleGroup.id, roleTitle.roleId)
                                        }
                                    },
                                    modifier = Modifier.testTagForRoleId("group_roles_title", roleTitle.roleId),
                                )
                            }
                        }
                    }
                }
            }
            item(key = "roles_list_header") {
                ThemedSectionTitle(stringResource(FeatureSocialR.string.social_info_group_roles_count, roleList.size))
            }
            if (roleList.isEmpty()) {
                item(key = "roles_loading") {
                    val fallbackGroupName = stringResource(FeatureSocialR.string.group_roles_this_group)
                    GroupInlineLoaderStateView(
                        state = roleListLoader.state,
                        loadingText = stringResource(
                            FeatureSocialR.string.group_roles_loading_hint,
                            LocaleFormatters.isolateBidi(roleGroup.name.ifBlank { fallbackGroupName }),
                        ),
                        onRetry = roleListLoader.retry,
                        loadingTestTag = "group_roles_list_loading",
                        errorTestTag = "group_roles_list_error",
                        retryTestTag = "group_roles_list_retry",
                    )
                }
            } else {
                items(roleList, key = { "role_${it.roleId}" }) { role ->
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        shape = LocalLinkpointLook.current.tileShape,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().testTagForRoleId("group_role_row", role.roleId),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(
                                horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                    look = LocalLinkpointLook.current,
                                    defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                ),
                                vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                            ),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            ThemedFlowActionRow(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = role.name.ifBlank { "—" },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = pluralStringResource(
                                        FeatureSocialR.plurals.group_role_member_count,
                                        role.memberCount,
                                        role.memberCount,
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                            if (role.title.isNotBlank()) {
                                Text(
                                    text = stringResource(FeatureSocialR.string.group_role_title_prefix, LocaleFormatters.isolateBidi(role.title)),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.primary,
                                )
                            }
                            if (role.description.isNotBlank()) {
                                Text(
                                    text = role.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                            GroupRoleAbilityChips(
                                powers = role.powers,
                                modifier = Modifier
                                    .padding(top = LocalLinkpointDensity.current.microSpacing)
                                    .testTagForRoleId("group_role_powers", role.roleId),
                            )
                        }
                    }
                }
            }
        }
    }
}
