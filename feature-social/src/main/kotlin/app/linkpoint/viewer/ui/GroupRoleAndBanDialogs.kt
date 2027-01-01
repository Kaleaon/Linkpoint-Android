package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupRoleUpdateType
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDiscardChangesDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedExpandableRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/** Dialog for creating a new group role or editing an existing role's properties and powers. */
@Composable
fun RoleEditorDialog(
    host: ViewerHost,
    groupId: UUID,
    existingRole: GroupRoleData?,
    isOwnersRole: Boolean,
    effectivePowers: Long,
    onDismiss: () -> Unit,
) {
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
    val nameRequiredText = stringResource(FeatureSocialR.string.group_role_name_required)
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val saveFailedMsg = stringResource(FeatureSocialR.string.group_role_save_failed)
    val totalEnabledCount = remember(powers) { countEnabledAbilities(powers) }
    val trimmedQuery = abilitySearchQuery.trim()
    val hasActiveFilter = trimmedQuery.isNotEmpty() || showEnabledOnly

    ThemedDialog(
        title = stringResource(
            if (isCreate) FeatureSocialR.string.group_role_editor_create_title else FeatureSocialR.string.group_role_editor_edit_title,
        ),
        onDismissRequest = onDismiss,
        canDismiss = !hasUnsavedChanges,
        onDismissBlocked = { showDiscardConfirm = true },
        archetype = AdaptiveDialogArchetype.STANDARD,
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
                Text(stringResource(FeatureSocialR.string.group_role_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = { if (hasUnsavedChanges) showDiscardConfirm = true else onDismiss() },
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_role_editor_reconnecting_banner")
            }
            AdaptiveActionButtonGroup(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        nameError = null
                        submitError = null
                    },
                    enabled = canEditProperties,
                    label = { Text(stringResource(FeatureSocialR.string.group_role_name_label)) },
                    errorMessage = nameError,
                    singleLine = true,
                    modifier = itemModifier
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
                    label = { Text(stringResource(FeatureSocialR.string.group_role_title_label)) },
                    singleLine = true,
                    modifier = itemModifier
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
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("group_role_description_label", "Description"))) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_role_description_input"),
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedAdaptiveKeyValueRow(
                labelWeight = 0.55f,
                valueWeight = 0.45f,
                rowVerticalAlignment = Alignment.CenterVertically,
                stackWidthThreshold = 260.dp,
                label = { labelModifier ->
                    Text(
                        text = stringResource(FeatureSocialR.string.group_role_abilities_heading),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("group_role_abilities_count", "%1\$d of %2\$d enabled", "%1\$d of %2\$d enabled"),
                            totalEnabledCount,
                            totalEnabledCount,
                            EDITABLE_GROUP_ABILITIES.size,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = valueModifier.testTag("group_role_abilities_count"),
                    )
                },
            )
            if (isOwnersRole) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("group_role_owners_locked_hint", "Owners role abilities are managed by Second Life and cannot be removed.")),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            AdaptiveContentActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                content = {
                    ThemedSearchTextField(
                        value = abilitySearchQuery,
                        onValueChange = { abilitySearchQuery = it },
                        accessibilityLabel = stringResource(FeatureSocialR.string.group_role_abilities_search_label),
                        placeholder = {
                            Text(
                                text = pluralStringResource(
                                    ViewerResourceBridge.pluralResByName("group_role_abilities_search_placeholder", "Search %1\$d ability…", "Search %1\$d abilities…"),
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
                                        contentDescription = stringResource(FeatureSocialR.string.group_role_abilities_search_clear_cd),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("group_role_abilities_search_input"),
                    )
                },
                actions = {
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
                                text = stringResource(FeatureSocialR.string.group_role_abilities_enabled_only),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("group_role_abilities_enabled_only_chip"),
                    )
                },
            )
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
                        contentCs.opaqueContainerColors(ContainerTone.PRIMARY)
                    } else {
                        null
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = contentCs.surfaceContainerLow,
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
                                        tint = contentCs.onSurfaceVariant,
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
                                        shape = LocalLinkpointLook.current.tileShape,
                                        containerColor = badgeColors?.container ?: contentCs.surfaceContainerHigh,
                                        useDefaultBorder = false,
                                        allowBorderlessInBrutalist = false,
                                        modifier = Modifier.testTag("group_role_category_count_${category.id.key}"),
                                    ) {
                                        Text(
                                            text = stringResource(
                                                FeatureSocialR.string.group_role_category_count,
                                                enabledInCategory,
                                                category.abilities.size,
                                            ),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = badgeColors?.content ?: contentCs.onSurfaceVariant,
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
                                                    ViewerResourceBridge.stringResByName("group_role_abilities_clear", "Clear")
                                                } else {
                                                    ViewerResourceBridge.stringResByName("group_role_abilities_select_all", "Select all")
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
                                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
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
                    text = stringResource(FeatureSocialR.string.group_role_abilities_no_matches),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("group_role_abilities_no_matches"),
                )
            }
            if (submitError != null) {
                // Mirror c1177 / iOS s2108: role-editor validation
                // error migrates to ThemedInline banner -- error
                // assertive, no bottom action, explicit bodySmall
                // (footnote analog), group_role_editor_error
                // testTag kept.
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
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
fun DeleteRoleConfirmDialog(
    role: GroupRoleData,
    groupName: String,
    onConfirm: () -> String?,
    onDismiss: () -> Unit,
    isConnected: Boolean = true,
) {
    var submitError by remember(role.roleId) { mutableStateOf<String?>(null) }
    ThemedDialog(
        title = stringResource(FeatureSocialR.string.group_role_delete_confirm_title, role.name.ifBlank { "—" }),
        onDismissRequest = onDismiss,
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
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
                colors = ButtonDefaults.buttonColors(containerColor = contentCs.error, contentColor = contentCs.onError),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_role_delete_confirm_button"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_role_delete_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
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
            Text(stringResource(FeatureSocialR.string.group_role_delete_confirm_body, role.name.ifBlank { "—" }, groupName))
            if (submitError != null) {
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_role_delete_error"),
                )
            }
        }
    }
}

/** Explicit confirmation dialog before banning a resident from a group. */
@Composable
fun BanConfirmDialog(
    targetName: String,
    groupName: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureSocialR.string.group_ban_confirm_title, targetName),
        onDismissRequest = onDismiss,
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            ThemedButton(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = contentCs.error, contentColor = contentCs.onError),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("group_ban_confirm_button"),
            ) {
                Text(stringResource(FeatureSocialR.string.group_ban_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Text(stringResource(FeatureSocialR.string.group_ban_confirm_body, targetName, groupName))
    }
}

/** Dialog to select a resident by UUID or known name to ban from the group. */
@Composable
fun BanResidentDialog(
    host: ViewerHost,
    knownNames: Map<UUID, String>,
    protectedIds: Set<UUID>,
    onSelectResident: (UUID, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var inputError by remember { mutableStateOf<String?>(null) }
    val invalidMsg = stringResource(FeatureSocialR.string.group_ban_add_invalid)
    val protectedMsg = stringResource(FeatureSocialR.string.group_ban_add_self_or_owner)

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
        title = stringResource(FeatureSocialR.string.group_ban_add_title),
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
                Text(stringResource(ViewerResourceBridge.stringResByName("group_action_ban", "Ban")))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSearchTextField(
                value = query,
                onValueChange = {
                    query = it
                    inputError = null
                },
                label = { Text(stringResource(FeatureSocialR.string.group_ban_add_input_label)) },
                placeholder = { Text(stringResource(FeatureSocialR.string.group_ban_add_input_hint)) },
                errorMessage = inputError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("group_ban_resident_input"),
            )
            if (candidates.isNotEmpty()) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_ban_known_residents_label),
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
fun AssignMemberRolesDialog(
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
    val canAssign = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_ASSIGN_MEMBER)
    val canRemove = GroupPowers.hasPower(effectivePowers, GroupPowers.ROLE_REMOVE_MEMBER)
    val protectOwnerRole = ownerRoleId != Messages.NULL_UUID && (member.isOwner || member.agentId == selfId)

    var selectedRoles by remember(member.agentId, initialAssignedRoleIds) {
        mutableStateOf(initialAssignedRoleIds + Messages.NULL_UUID)
    }
    var submitError by remember(member.agentId) { mutableStateOf<String?>(null) }

    ThemedDialog(
        title = stringResource(FeatureSocialR.string.group_assign_roles_title, memberName),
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
                Text(stringResource(FeatureSocialR.string.group_assign_roles_save))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(testTag = "group_assign_roles_reconnecting_banner")
            }
            Text(
                text = stringResource(FeatureSocialR.string.group_assign_roles_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            if (roles.isEmpty()) {
                Text(
                    text = stringResource(FeatureSocialR.string.group_assign_roles_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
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
                        isEveryone -> stringResource(FeatureSocialR.string.group_assign_roles_locked_everyone)
                        isOwners && protectOwnerRole -> stringResource(FeatureSocialR.string.group_assign_roles_locked_owner)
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
                ThemedInlineStatusBanner(
                    message = submitError.orEmpty(),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("group_assign_roles_error"),
                )
            }
        }
    }
}
