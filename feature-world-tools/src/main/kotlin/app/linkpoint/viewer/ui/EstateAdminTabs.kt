package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.EstateAccessDeltaFlags
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveTwoColumnGrid
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.launch
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

enum class EstateAdminTab(val testTag: String, val labelRes: Int) {
    ACCESS("estate_admin_tab_access", ViewerResourceBridge.stringResByName("settings_estate_admin_tab_access", "Access")),
    REGION("estate_admin_tab_region", FeatureWorldToolsR.string.settings_estate_admin_tab_region),
    TERRAIN("estate_admin_tab_terrain", ViewerResourceBridge.stringResByName("settings_estate_admin_tab_terrain", "Terrain")),
    DEBUG("estate_admin_tab_debug", FeatureWorldToolsR.string.settings_estate_admin_tab_debug),
    ESTATE("estate_admin_tab_estate", ViewerResourceBridge.stringResByName("settings_estate_admin_tab_estate", "Estate")),
    COVENANT("estate_admin_tab_covenant", FeatureWorldToolsR.string.settings_estate_admin_tab_covenant),
    EXPERIENCES("estate_admin_tab_experiences", FeatureWorldToolsR.string.settings_estate_admin_tab_experiences),
    PATHFINDING("estate_admin_tab_pathfinding", FeatureWorldToolsR.string.settings_estate_admin_tab_pathfinding),
    ENVIRONMENT("estate_admin_tab_environment", FeatureWorldToolsR.string.settings_estate_admin_tab_environment),
}

enum class EstateAccessListKind(
    val chipTag: String,
    val addFlag: Int,
    val removeFlag: Int,
    val isGroup: Boolean = false,
) {
    BANNED("estate_access_chip_banned", EstateAccessDeltaFlags.BANNED_AGENT_ADD, EstateAccessDeltaFlags.BANNED_AGENT_REMOVE),
    ALLOWED("estate_access_chip_allowed", EstateAccessDeltaFlags.ALLOWED_AGENT_ADD, EstateAccessDeltaFlags.ALLOWED_AGENT_REMOVE),
    GROUPS("estate_access_chip_groups", EstateAccessDeltaFlags.ALLOWED_GROUP_ADD, EstateAccessDeltaFlags.ALLOWED_GROUP_REMOVE, isGroup = true),
    MANAGERS("estate_access_chip_managers", EstateAccessDeltaFlags.MANAGER_ADD, EstateAccessDeltaFlags.MANAGER_REMOVE),
}

private enum class EstateResidentPickerMode {
    TELEPORT_HOME,
    KICK_FROM_ESTATE,
    OBJECT_RETURN,
}

private data class PendingObjectReturn(
    val targetId: UUID,
    val label: String,
    val scriptedOnly: Boolean,
    val othersLandOnly: Boolean,
    val allEstateRegions: Boolean,
)

private data class EstateRegionDraftDefaults(
    val regionFlagsKey: Long?,
    val maxAgentsKey: Int?,
    val objectBonusKey: Float?,
    val blockTerraform: Boolean,
    val blockFly: Boolean,
    val allowDamage: Boolean,
    val restrictPush: Boolean,
    val allowLandResell: Boolean,
    val allowParcelChanges: Boolean,
    val agentLimitText: String,
    val objectBonusText: String,
    val disableScripts: Boolean,
    val disableCollisions: Boolean,
    val disablePhysics: Boolean,
)

private fun resolveEstateRegionDraftDefaults(
    region: RegionInfo?,
    locale: Locale,
): EstateRegionDraftDefaults = EstateRegionDraftDefaults(
    regionFlagsKey = region?.effectiveRegionFlags,
    maxAgentsKey = region?.maxAgents,
    objectBonusKey = region?.objectBonusFactor,
    blockTerraform = region?.blockTerraform ?: false,
    blockFly = region?.blockFly ?: false,
    allowDamage = region?.allowDamage ?: false,
    restrictPush = region?.restrictPushObject ?: false,
    allowLandResell = region?.allowLandResell ?: true,
    allowParcelChanges = region?.allowParcelChanges ?: true,
    agentLimitText = (region?.maxAgents ?: 40).coerceAtLeast(1).toString(),
    objectBonusText = LocaleFormatters.formatTrimmedDecimal(
        value = (region?.objectBonusFactor ?: 1.0f).toDouble(),
        maxDecimals = 2,
        locale = locale,
    ),
    disableScripts = region?.disableScripts ?: false,
    disableCollisions = region?.disableCollisions ?: false,
    disablePhysics = region?.disablePhysics ?: false,
)

@Composable
fun EstateAdminTabs(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    updateEstateInfo: suspend (String, Long) -> Boolean = { estateName, flags ->
        host.session.updateEstateInfo(estateName, flags)
    },
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val region by host.session.region.collectAsStateWithLifecycle()
    val estateAccess by host.session.estateAccess.collectAsStateWithLifecycle()
    val estateSettings by host.session.estateSettings.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val knownGroupNames by host.session.knownGroupNames.collectAsStateWithLifecycle()
    val nearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
    val groups by host.session.groups.collectAsStateWithLifecycle()

    val canEdit = isConnected && canManageEstate
    var activeTab by remember { mutableStateOf(EstateAdminTab.ACCESS) }
    var activeListKind by remember { mutableStateOf(EstateAccessListKind.BANNED) }
    var searchQuery by remember { mutableStateOf("") }

    var pendingBanTarget by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var pendingKickTarget by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var confirmTpAllHome by remember { mutableStateOf(false) }
    var residentPickerMode by remember { mutableStateOf<EstateResidentPickerMode?>(null) }
    var pendingDebugApply by remember { mutableStateOf<Triple<Boolean, Boolean, Boolean>?>(null) }
    var returnTargetInput by remember { mutableStateOf("") }
    var selectedReturnTarget by remember { mutableStateOf<Pair<UUID, String>?>(null) }
    var returnScriptedOnly by remember { mutableStateOf(false) }
    var returnOthersLandOnly by remember { mutableStateOf(false) }
    var returnAllEstateRegions by remember { mutableStateOf(false) }
    var pendingObjectReturn by remember { mutableStateOf<PendingObjectReturn?>(null) }
    var showEstateMessageDialog by remember { mutableStateOf(false) }
    var showTelehubDialog by remember { mutableStateOf(false) }
    var showCombatSettingsDialog by remember { mutableStateOf(false) }
    var showRegionDebugConsoleSheet by remember { mutableStateOf(false) }
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val activeSimConsoleCap = remember(capabilities) { resolveActiveSimConsoleCapability(capabilities) }

    // Trigger non-blocking name/group-name resolution whenever estate lists update.
    LaunchedEffect(estateAccess, isConnected) {
        if (isConnected) {
            val avatarIds = estateAccess.bannedAgents + estateAccess.allowedAgents + estateAccess.managers
            if (avatarIds.isNotEmpty()) host.session.requestAvatarNames(avatarIds)
            if (estateAccess.allowedGroups.isNotEmpty()) host.session.requestGroupNamesForUi(estateAccess.allowedGroups)
        }
    }

    // Region tab draft state synced to live RegionInfo.
    val currentLocale = Locale.getDefault()
    val regionDraft = resolveEstateRegionDraftDefaults(region, currentLocale)
    val regionFlagsKey = regionDraft.regionFlagsKey
    var blockTerraform by remember(regionFlagsKey) { mutableStateOf(regionDraft.blockTerraform) }
    var blockFly by remember(regionFlagsKey) { mutableStateOf(regionDraft.blockFly) }
    var allowDamage by remember(regionFlagsKey) { mutableStateOf(regionDraft.allowDamage) }
    var restrictPush by remember(regionFlagsKey) { mutableStateOf(regionDraft.restrictPush) }
    var allowLandResell by remember(regionFlagsKey) { mutableStateOf(regionDraft.allowLandResell) }
    var allowParcelChanges by remember(regionFlagsKey) { mutableStateOf(regionDraft.allowParcelChanges) }
    var agentLimitText by remember(regionDraft.maxAgentsKey) { mutableStateOf(regionDraft.agentLimitText) }
    var objectBonusText by remember(regionDraft.objectBonusKey, currentLocale) {
        mutableStateOf(regionDraft.objectBonusText)
    }

    // Debug tab draft state synced to live RegionInfo.
    var disableScripts by remember(regionFlagsKey) { mutableStateOf(regionDraft.disableScripts) }
    var disableCollisions by remember(regionFlagsKey) { mutableStateOf(regionDraft.disableCollisions) }
    var disablePhysics by remember(regionFlagsKey) { mutableStateOf(regionDraft.disablePhysics) }

    // Estate tab draft state synced to live EstateSettingsState.
    var publicAccess by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.publicAccess) }
    var allowDirectTp by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.allowDirectTeleport) }
    var blockFlyOver by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.blockFlyOver) }
    var allowVoiceChat by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.allowVoiceChat) }
    var denyAnonymous by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.denyAnonymous) }
    var denyAgeUnverified by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.denyAgeUnverified) }
    var allowAccessOverride by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.allowAccessOverride) }
    var denyBots by remember(estateSettings.estateFlags) { mutableStateOf(estateSettings.denyBots) }

    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        if (!canManageEstate) {
            EstateAdminReadOnlyBanner()
        }

        ThemedTabRow(
            selectedTabIndex = activeTab.ordinal,
            scrollable = true,
        ) {
            EstateAdminTab.entries.forEach { tab ->
                ThemedTab(
                    selected = activeTab == tab,
                    onClick = { activeTab = tab },
                    label = stringResource(tab.labelRes),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(tab.testTag),
                )
            }
        }

        when (activeTab) {
            EstateAdminTab.ACCESS -> {
                ThemedFlowActionRow(
                    horizontalSpacing = 8.dp,
                    modifier = Modifier.selectableGroup(),
                ) {
                    val chips = listOf(
                        EstateAccessListKind.BANNED to stringResource(FeatureWorldToolsR.string.settings_estate_admin_list_banned, estateAccess.bannedAgents.size),
                        EstateAccessListKind.ALLOWED to stringResource(FeatureWorldToolsR.string.settings_estate_admin_list_allowed, estateAccess.allowedAgents.size),
                        EstateAccessListKind.GROUPS to stringResource(FeatureWorldToolsR.string.settings_estate_admin_list_groups, estateAccess.allowedGroups.size),
                        EstateAccessListKind.MANAGERS to stringResource(FeatureWorldToolsR.string.settings_estate_admin_list_managers, estateAccess.managers.size),
                    )
                    for ((kind, label) in chips) {
                        ThemedChip(
                            selected = activeListKind == kind,
                            onClick = { activeListKind = kind },
                            label = { Text(label) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(kind.chipTag),
                        )
                    }
                }

                val activeIds = when (activeListKind) {
                    EstateAccessListKind.BANNED -> estateAccess.bannedAgents
                    EstateAccessListKind.ALLOWED -> estateAccess.allowedAgents
                    EstateAccessListKind.GROUPS -> estateAccess.allowedGroups
                    EstateAccessListKind.MANAGERS -> estateAccess.managers
                }

                fun displayLabel(id: UUID): String = if (activeListKind.isGroup) {
                    knownGroupNames[id]
                        ?: groups.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
                        ?: host.session.knownGroupName(id)
                        ?: id.toString()
                } else {
                    knownNames[id] ?: host.session.knownName(id) ?: id.toString()
                }

                fun resolveInputTarget(raw: String): Pair<UUID, String>? {
                    val trimmed = raw.trim()
                    if (trimmed.isEmpty()) return null
                    parseUuidOrNull(trimmed)?.let { id -> return id to displayLabel(id) }
                    val lower = trimmed.lowercase(Locale.getDefault())
                    return if (activeListKind.isGroup) {
                        groups.firstOrNull { it.name.lowercase(Locale.getDefault()) == lower }
                            ?.let { it.id to it.name }
                            ?: knownGroupNames.entries.firstOrNull { it.value.lowercase(Locale.getDefault()) == lower }
                                ?.let { it.key to it.value }
                    } else {
                        nearbyAvatars.firstOrNull { it.name?.lowercase(Locale.getDefault()) == lower }
                            ?.let { it.id to (it.name ?: it.id.toString()) }
                            ?: knownNames.entries.firstOrNull { it.value.lowercase(Locale.getDefault()) == lower }
                                ?.let { it.key to it.value }
                    }
                }

                val resolvedTarget = remember(searchQuery, activeListKind, nearbyAvatars, knownNames, knownGroupNames, groups) {
                    resolveInputTarget(searchQuery)
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val searchPlaceholder = stringResource(
                        if (activeListKind.isGroup) {
                            FeatureWorldToolsR.string.settings_estate_admin_search_group_placeholder
                        } else {
                            FeatureWorldToolsR.string.settings_estate_admin_search_placeholder
                        },
                    )
                    ThemedSearchTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text(searchPlaceholder) },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("estate_access_search_input"),
                    )
                    ThemedButton(
                        onClick = {
                            val target = resolvedTarget ?: return@ThemedButton
                            if (activeListKind == EstateAccessListKind.BANNED) {
                                pendingBanTarget = target
                            } else if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                    host.session.updateEstateAccess(activeListKind.addFlag, target.first)
                                }
                            ) {
                                onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_updated_list, target.second))
                                searchQuery = ""
                            }
                        },
                        enabled = canEdit && resolvedTarget != null,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("estate_access_add_btn"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_add_btn))
                    }
                }

                val filteredIds = remember(activeIds, searchQuery, knownNames, knownGroupNames, groups) {
                    val q = searchQuery.trim().lowercase(Locale.getDefault())
                    if (q.isEmpty()) {
                        activeIds
                    } else {
                        activeIds.filter { id ->
                            displayLabel(id).lowercase(Locale.getDefault()).contains(q) ||
                                id.toString().lowercase(Locale.getDefault()).contains(q)
                        }
                    }
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("estate_access_list_card"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    if (filteredIds.isEmpty()) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.settings_estate_admin_empty_list),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                        )
                    } else {
                        Column {
                            filteredIds.forEachIndexed { idx, id ->
                                val label = displayLabel(id)
                                if (idx > 0) {
                                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .padding(start = LocalLinkpointDensity.current.sectionSpacing, end = LocalLinkpointDensity.current.microSpacing),
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    ThemedIconButton(
                                        onClick = {
                                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                                    host.session.updateEstateAccess(activeListKind.removeFlag, id)
                                                }
                                            ) {
                                                onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_removed_from_list, label))
                                            }
                                        },
                                        enabled = canEdit,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("estate_access_remove_$id"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.Close,
                                            contentDescription = stringResource(FeatureWorldToolsR.string.settings_estate_admin_remove_cd, label),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Quick Region Actions / Kick danger zone (collapsed by default per contract)
                var dangerActionsExpanded by rememberSaveable {
                    mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_DANGER_ACTIONS))
                }
                ThemedAccordionSection(
                    title = stringResource(ViewerResourceBridge.stringResByName("settings_estate_admin_quick_actions", "Quick Region Actions")),
                    expanded = dangerActionsExpanded,
                    onToggle = { dangerActionsExpanded = !dangerActionsExpanded },
                    count = 3,
                    isDanger = isParcelEstateDangerSection(ParcelEstateSectionIds.ESTATE_DANGER_ACTIONS),
                    modifier = Modifier.testTag("estate_danger_actions_accordion"),
                    containerModifier = Modifier
                        .fillMaxWidth()
                        .testTag("estate_quick_region_actions_card"),
                ) {
                    ThemedAccordionBodyContainer(
                        containerColor = cs.surfaceContainerLow,
                        boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                        modifier = Modifier.fillMaxWidth(),
                    ) { contentPadding ->
                        val frostedCs = MaterialTheme.colorScheme
                        Column(
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            modifier = Modifier.padding(contentPadding),
                        ) {
                            ThemedButton(
                                onClick = { residentPickerMode = EstateResidentPickerMode.TELEPORT_HOME },
                                enabled = canEdit,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_action_tp_home_resident_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_tp_home_resident))
                            }
                            ThemedButton(
                                onClick = { confirmTpAllHome = true },
                                enabled = canEdit,
                                variant = ThemedButtonVariant.OUTLINED,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = frostedCs.error),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_action_tp_home_all_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_tp_home_all))
                            }
                            ThemedButton(
                                onClick = { residentPickerMode = EstateResidentPickerMode.KICK_FROM_ESTATE },
                                enabled = canEdit,
                                variant = ThemedButtonVariant.OUTLINED,
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = frostedCs.error),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_action_kick_estate_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_kick_estate))
                            }
                        }
                    }
                }
            }

            EstateAdminTab.REGION -> {
                var regionFlagsExpanded by rememberSaveable {
                    mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_REGION_FLAGS))
                }
                val activeRegionFlags = listOf(
                    blockTerraform,
                    blockFly,
                    allowDamage,
                    restrictPush,
                    allowLandResell,
                    allowParcelChanges,
                ).count { it }
                ThemedAccordionSection(
                    title = stringResource(EstateAdminTab.REGION.labelRes),
                    expanded = regionFlagsExpanded,
                    onToggle = { regionFlagsExpanded = !regionFlagsExpanded },
                    count = 6,
                    activeCount = activeRegionFlags,
                    modifier = Modifier.testTag("estate_region_flags_accordion"),
                    containerModifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedAccordionBodyContainer(
                        containerColor = cs.surfaceContainerLow,
                        boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                        modifier = Modifier.fillMaxWidth(),
                    ) { contentPadding ->
                        Column(
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            modifier = Modifier.padding(contentPadding),
                        ) {
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_block_terraform),
                                checked = blockTerraform,
                                enabled = canEdit,
                                testTag = "estate_region_block_terraform",
                                onCheckedChange = { blockTerraform = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_block_fly),
                                checked = blockFly,
                                enabled = canEdit,
                                testTag = "estate_region_block_fly",
                                onCheckedChange = { blockFly = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_allow_damage),
                                checked = allowDamage,
                                enabled = canEdit,
                                testTag = "estate_region_allow_damage",
                                onCheckedChange = { allowDamage = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_restrict_push),
                                checked = restrictPush,
                                enabled = canEdit,
                                testTag = "estate_region_restrict_push",
                                onCheckedChange = { restrictPush = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_allow_resell),
                                checked = allowLandResell,
                                enabled = canEdit,
                                testTag = "estate_region_allow_resell",
                                onCheckedChange = { allowLandResell = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_allow_parcel_changes),
                                checked = allowParcelChanges,
                                enabled = canEdit,
                                testTag = "estate_region_allow_parcel_changes",
                                onCheckedChange = { allowParcelChanges = it },
                            )
                            val regionNumericFields = listOf(
                                RegionNumericFieldSpec(
                                    value = agentLimitText,
                                    onValueChange = { agentLimitText = it.filter(Char::isDigit).take(4) },
                                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_agent_limit),
                                    testTag = "estate_region_agent_limit_input",
                                ),
                                RegionNumericFieldSpec(
                                    value = objectBonusText,
                                    onValueChange = { objectBonusText = filterObjectBonusInput(it) },
                                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_object_bonus),
                                    testTag = "estate_region_object_bonus_input",
                                ),
                            )
                            AdaptiveTwoColumnGrid(
                                items = regionNumericFields,
                                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                            ) { field, itemModifier ->
                                ThemedTextField(
                                    value = field.value,
                                    onValueChange = field.onValueChange,
                                    label = { Text(field.label) },
                                    singleLine = true,
                                    enabled = canEdit,
                                    modifier = itemModifier
                                        .worldTextInputFocus(host.worldInput)
                                        .testTag(field.testTag),
                                )
                            }
                            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                            ThemedButton(
                                onClick = {
                                    val limit = agentLimitText.toIntOrNull()?.coerceIn(1, 200) ?: 40
                                    val bonus = LocaleFormatters.parseDecimalFloat(objectBonusText)?.coerceIn(0f, 10f) ?: 1.0f
                                    val access = region?.access ?: 13
                                    if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                            host.session.setRegionInfo(
                                                blockTerraform = blockTerraform,
                                                blockFly = blockFly,
                                                allowDamage = allowDamage,
                                                allowLandResell = allowLandResell,
                                                agentLimit = limit,
                                                objectBonus = bonus,
                                                simAccess = access,
                                                restrictPushObject = restrictPush,
                                                allowParcelChanges = allowParcelChanges,
                                            )
                                        }
                                    ) {
                                        onStatus(context.getString(ViewerResourceBridge.stringResByName("world_estate_status_applied_region_settings", "Applied region settings.")))
                                    }
                                },
                                enabled = canEdit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_region_apply_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_apply))
                            }
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            ThemedButton(
                                onClick = {
                                    if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                            host.session.requestTelehubInfo()
                                        }
                                    ) {
                                        showTelehubDialog = true
                                    }
                                },
                                variant = ThemedButtonVariant.OUTLINED,
                                enabled = isConnected,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_region_manage_telehub_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_region_manage_telehub))
                            }
                            ThemedButton(
                                onClick = { showCombatSettingsDialog = true },
                                variant = ThemedButtonVariant.OUTLINED,
                                enabled = isConnected,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_region_combat_settings_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.combat_settings_dialog_title))
                            }
                        }
                    }
                }
            }

            EstateAdminTab.TERRAIN -> FeatureWorldToolsHostBridge.modals.EstateTerrainTabContent(
                host = host,
                isConnected = isConnected,
                canEdit = canEdit,
                disconnectedMsg = disconnectedMsg,
                onStatus = onStatus,
            )

            EstateAdminTab.DEBUG -> EstateDebugTabContent(
                host = host,
                isConnected = isConnected,
                canManageEstate = canManageEstate,
                canEdit = canEdit,
                simConsoleCapability = activeSimConsoleCap,
                disconnectedMsg = disconnectedMsg,
                onStatus = onStatus,
                disableScripts = disableScripts,
                disableCollisions = disableCollisions,
                disablePhysics = disablePhysics,
                onDisableScriptsChange = { disableScripts = it },
                onDisableCollisionsChange = { disableCollisions = it },
                onDisablePhysicsChange = { disablePhysics = it },
                onRequestDebugConfirm = { pendingDebugApply = it },
                returnTargetInput = returnTargetInput,
                selectedReturnTarget = selectedReturnTarget,
                nearbyAvatars = nearbyAvatars,
                knownNames = knownNames,
                returnScriptedOnly = returnScriptedOnly,
                returnOthersLandOnly = returnOthersLandOnly,
                returnAllEstateRegions = returnAllEstateRegions,
                onReturnTargetInputChange = {
                    returnTargetInput = it
                    selectedReturnTarget = null
                },
                onChooseResident = { residentPickerMode = EstateResidentPickerMode.OBJECT_RETURN },
                onReturnScriptedOnlyChange = { returnScriptedOnly = it },
                onReturnOthersLandOnlyChange = { returnOthersLandOnly = it },
                onReturnAllEstateRegionsChange = { returnAllEstateRegions = it },
                onRequestObjectReturnConfirm = { pendingObjectReturn = it },
                onOpenRegionDebugConsole = { showRegionDebugConsoleSheet = true },
            )

            EstateAdminTab.ESTATE -> {
                var estateFlagsExpanded by rememberSaveable {
                    mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_FLAGS))
                }
                val activeEstateFlags = listOf(
                    publicAccess,
                    allowDirectTp,
                    blockFlyOver,
                    allowVoiceChat,
                    denyAnonymous,
                    denyAgeUnverified,
                    allowAccessOverride,
                    denyBots,
                ).count { it }
                ThemedAccordionSection(
                    title = stringResource(EstateAdminTab.ESTATE.labelRes),
                    expanded = estateFlagsExpanded,
                    onToggle = { estateFlagsExpanded = !estateFlagsExpanded },
                    count = 8,
                    activeCount = activeEstateFlags,
                    modifier = Modifier.testTag("estate_flags_accordion"),
                    containerModifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedAccordionBodyContainer(
                        containerColor = cs.surfaceContainerLow,
                        boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                        modifier = Modifier.fillMaxWidth(),
                    ) { contentPadding ->
                        Column(
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            modifier = Modifier.padding(contentPadding),
                        ) {
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_public_access),
                                checked = publicAccess,
                                enabled = canEdit,
                                testTag = "estate_setting_public_access",
                                onCheckedChange = { publicAccess = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_direct_tp),
                                checked = allowDirectTp,
                                enabled = canEdit,
                                testTag = "estate_setting_direct_tp",
                                onCheckedChange = { allowDirectTp = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_block_flyover),
                                checked = blockFlyOver,
                                enabled = canEdit,
                                testTag = "estate_setting_block_flyover",
                                onCheckedChange = { blockFlyOver = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_allow_voice),
                                checked = allowVoiceChat,
                                enabled = canEdit,
                                testTag = "estate_setting_allow_voice",
                                onCheckedChange = { allowVoiceChat = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_deny_anonymous),
                                checked = denyAnonymous,
                                enabled = canEdit,
                                testTag = "estate_setting_deny_anonymous",
                                onCheckedChange = { denyAnonymous = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_deny_age),
                                checked = denyAgeUnverified,
                                enabled = canEdit,
                                testTag = "estate_setting_deny_age",
                                onCheckedChange = { denyAgeUnverified = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_allow_access_override),
                                checked = allowAccessOverride,
                                enabled = canEdit,
                                testTag = "estate_setting_allow_access_override",
                                onCheckedChange = { allowAccessOverride = it },
                            )
                            EstateSwitchRow(
                                label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_limit_scripted_agents),
                                checked = denyBots,
                                enabled = canEdit,
                                testTag = "estate_setting_deny_bots",
                                onCheckedChange = { denyBots = it },
                            )
                            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                            ThemedButton(
                                onClick = {
                                    val nextFlags = buildEstateFlags(
                                        baseFlags = estateSettings.estateFlags,
                                        publicAccess = publicAccess,
                                        allowDirectTp = allowDirectTp,
                                        blockFlyOver = blockFlyOver,
                                        allowVoiceChat = allowVoiceChat,
                                        denyAnonymous = denyAnonymous,
                                        denyAgeUnverified = denyAgeUnverified,
                                        allowAccessOverride = allowAccessOverride,
                                        denyBots = denyBots,
                                    )
                                    val name = estateSettings.estateName.ifBlank { region?.name.orEmpty() }
                                    scope.launch {
                                        var updated = false
                                        val dispatched = runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = onStatus,
                                            onFailure = { failure ->
                                                onStatus(
                                                    failure.toUserFacingError(
                                                        context = context,
                                                        logTag = "EstateSettingsApply",
                                                    ),
                                                )
                                            },
                                        ) {
                                            updated = updateEstateInfo(name, nextFlags)
                                        }
                                        if (dispatched) {
                                            if (updated) {
                                                onStatus(
                                                    context.getString(
                                                        ViewerResourceBridge.stringResByName(
                                                            "world_estate_status_applied_estate_settings",
                                                            "Applied estate settings.",
                                                        ),
                                                    ),
                                                )
                                            } else {
                                                onStatus(
                                                    context.getString(
                                                        ViewerResourceBridge.stringResByName(
                                                            "core_error_generic",
                                                            "Something went wrong. Please try again.",
                                                        ),
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                },
                                enabled = canEdit,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_setting_apply_btn"),
                            ) {
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_apply))
                            }
                            ThemedButton(
                                onClick = { showEstateMessageDialog = true },
                                enabled = canEdit,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("estate_setting_message_estate_btn"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Comms.GroupNotice,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                                Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_estate_message_btn))
                            }
                        }
                    }
                }
            }

            EstateAdminTab.COVENANT -> EstateCovenantTabContent(
                host = host,
                isConnected = isConnected,
                canEdit = canEdit,
                disconnectedMsg = disconnectedMsg,
                onStatus = onStatus,
            )

            EstateAdminTab.EXPERIENCES -> EstateExperiencesTabContent(host, isConnected, canManageEstate)

            EstateAdminTab.PATHFINDING -> EstatePathfindingTabContent(
                host = host,
                isConnected = isConnected,
                disconnectedMsg = disconnectedMsg,
                onStatus = onStatus,
            )

            EstateAdminTab.ENVIRONMENT -> SharedEepAdminSection(
                host = host,
                scope = EepAdminScope.REGION,
                isConnected = isConnected,
                canManage = canManageEstate,
                region = region,
                onStatus = onStatus,
            )
        }

        ThemedButton(
            onClick = {
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.requestEstateInfo()
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_requested_info))
                }
            },
            enabled = isConnected,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("estate_refresh_info_btn"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_refresh_info))
        }
    }

    // Resident picker dialog for Teleport Home Resident / Kick from Estate / Object Return
    residentPickerMode?.let { mode ->
        EstateResidentPickerDialog(
            candidates = nearbyAvatars.filter { it.id != host.session.selfId },
            knownNames = knownNames,
            onDismiss = { residentPickerMode = null },
            onSelect = { avatar, label ->
                residentPickerMode = null
                when (mode) {
                    EstateResidentPickerMode.TELEPORT_HOME -> {
                        if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                host.session.teleportHomeUser(avatar.id)
                            }
                        ) {
                            onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_sent_home, label))
                        }
                    }

                    EstateResidentPickerMode.KICK_FROM_ESTATE -> {
                        pendingKickTarget = avatar.id to label
                    }

                    EstateResidentPickerMode.OBJECT_RETURN -> {
                        selectedReturnTarget = avatar.id to label
                        returnTargetInput = label
                    }
                }
            },
        )
    }

    pendingBanTarget?.let { (targetId, label) ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_ban_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_ban_message, label),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_ban_action),
            confirmTestTag = "estate_access_ban_confirm_btn",
            dismissTestTag = "estate_access_ban_dismiss_btn",
            onDismiss = { pendingBanTarget = null },
            onConfirm = {
                pendingBanTarget = null
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.updateEstateAccess(EstateAccessDeltaFlags.BANNED_AGENT_ADD, targetId)
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_banned, label))
                    searchQuery = ""
                }
            },
        )
    }

    pendingKickTarget?.let { (targetId, label) ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_kick_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_kick_message, label),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_kick_action),
            confirmTestTag = "estate_kick_confirm_btn",
            dismissTestTag = "estate_kick_dismiss_btn",
            onDismiss = { pendingKickTarget = null },
            onConfirm = {
                pendingKickTarget = null
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.kickEstateUser(targetId)
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_kicked, label))
                }
            },
        )
    }

    if (confirmTpAllHome) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_tp_all_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_tp_all_message),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_tp_all_action),
            confirmTestTag = "estate_tp_home_all_confirm_btn",
            dismissTestTag = "estate_tp_home_all_dismiss_btn",
            onDismiss = { confirmTpAllHome = false },
            onConfirm = {
                confirmTpAllHome = false
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.teleportHomeAllUsers()
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_teleported_all_home))
                }
            },
        )
    }

    pendingDebugApply?.let { (scripts, collisions, physics) ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_debug_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_debug_message),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_debug_action),
            confirmTestTag = "estate_debug_confirm_btn",
            dismissTestTag = "estate_debug_dismiss_btn",
            onDismiss = { pendingDebugApply = null },
            onConfirm = {
                pendingDebugApply = null
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.setRegionDebug(scripts, collisions, physics)
                    }
                ) {
                    onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_applied_debug_switches))
                }
            },
        )
    }

    pendingObjectReturn?.let { request ->
        EstateObjectReturnConfirmDialog(
            request = request,
            onDismiss = { pendingObjectReturn = null },
            onConfirm = {
                pendingObjectReturn = null
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.returnEstateObjects(
                            targetId = request.targetId,
                            scriptedOnly = request.scriptedOnly,
                            othersLandOnly = request.othersLandOnly,
                            allEstateRegions = request.allEstateRegions,
                        )
                    }
                ) {
                    val statusRes = if (request.allEstateRegions) {
                        FeatureWorldToolsR.string.settings_estate_admin_debug_return_status_estate
                    } else {
                        FeatureWorldToolsR.string.settings_estate_admin_debug_return_status_region
                    }
                    onStatus(context.getString(statusRes, request.label))
                }
            },
        )
    }

    if (showEstateMessageDialog) {
        EstateMessageDialog(
            host = host,
            canEdit = canEdit,
            disconnectedMsg = disconnectedMsg,
            onDismiss = { showEstateMessageDialog = false },
            onStatus = onStatus,
        )
    }

    if (showTelehubDialog) {
        EstateTelehubDialog(
            host = host,
            isConnected = isConnected,
            canManageEstate = canManageEstate,
            disconnectedMsg = disconnectedMsg,
            onDismiss = { showTelehubDialog = false },
            onStatus = onStatus,
        )
    }

    if (showCombatSettingsDialog) {
        CombatSettingsDialog(
            host = host,
            isConnected = isConnected,
            canManageEstate = canManageEstate,
            onDismiss = { showCombatSettingsDialog = false },
            onStatus = onStatus,
        )
    }

    if (showRegionDebugConsoleSheet) {
        RegionDebugConsoleHostSheet(
            host = host,
            onDismiss = { showRegionDebugConsoleSheet = false },
        )
    }
}

@Composable
private fun EstateResidentPickerDialog(
    candidates: List<app.linkpoint.core.model.NearbyAvatar>,
    knownNames: Map<UUID, String>,
    onDismiss: () -> Unit,
    onSelect: (app.linkpoint.core.model.NearbyAvatar, String) -> Unit,
) {
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_pick_resident_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (candidates.isEmpty()) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_estate_admin_no_nearby_residents),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing)) {
                for (avatar in candidates) {
                    val label = avatar.name ?: knownNames[avatar.id] ?: avatar.id.toString()
                    ThemedButton(
                        onClick = { onSelect(avatar, label) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("estate_pick_resident_${avatar.id}"),
                    ) {
                        Text(label)
                    }
                }
            }
        }
    }
}

@Composable
private fun EstateDebugTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
    canEdit: Boolean,
    simConsoleCapability: app.linkpoint.core.model.RegionDebugConsoleCapability,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
    disableScripts: Boolean,
    disableCollisions: Boolean,
    disablePhysics: Boolean,
    onDisableScriptsChange: (Boolean) -> Unit,
    onDisableCollisionsChange: (Boolean) -> Unit,
    onDisablePhysicsChange: (Boolean) -> Unit,
    onRequestDebugConfirm: (Triple<Boolean, Boolean, Boolean>) -> Unit,
    returnTargetInput: String,
    selectedReturnTarget: Pair<UUID, String>?,
    nearbyAvatars: List<app.linkpoint.core.model.NearbyAvatar>,
    knownNames: Map<UUID, String>,
    returnScriptedOnly: Boolean,
    returnOthersLandOnly: Boolean,
    returnAllEstateRegions: Boolean,
    onReturnTargetInputChange: (String) -> Unit,
    onChooseResident: () -> Unit,
    onReturnScriptedOnlyChange: (Boolean) -> Unit,
    onReturnOthersLandOnlyChange: (Boolean) -> Unit,
    onReturnAllEstateRegionsChange: (Boolean) -> Unit,
    onRequestObjectReturnConfirm: (PendingObjectReturn) -> Unit,
    onOpenRegionDebugConsole: () -> Unit,
) {
    val context = LocalContext.current
    val resolvedReturnTarget = remember(
        returnTargetInput,
        selectedReturnTarget,
        nearbyAvatars,
        knownNames,
    ) {
        resolveResidentTarget(
            raw = returnTargetInput,
            selected = selectedReturnTarget,
            nearbyAvatars = nearbyAvatars,
            knownNames = knownNames,
            lookupKnownName = host.session::knownName,
        )
    }
    EstateDebugSwitchesCard(
        disableScripts = disableScripts,
        disableCollisions = disableCollisions,
        disablePhysics = disablePhysics,
        canEdit = canEdit,
        onDisableScriptsChange = onDisableScriptsChange,
        onDisableCollisionsChange = onDisableCollisionsChange,
        onDisablePhysicsChange = onDisablePhysicsChange,
        onApply = {
            if (disableScripts || disablePhysics) {
                onRequestDebugConfirm(Triple(disableScripts, disableCollisions, disablePhysics))
            } else if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                    host.session.setRegionDebug(disableScripts, disableCollisions, disablePhysics)
                }
            ) {
                onStatus(context.getString(FeatureWorldToolsR.string.world_estate_status_applied_debug_switches))
            }
        },
    )
    EstateObjectReturnCard(
        targetInput = returnTargetInput,
        scriptedOnly = returnScriptedOnly,
        othersLandOnly = returnOthersLandOnly,
        allEstateRegions = returnAllEstateRegions,
        canEdit = canEdit,
        hasResolvedTarget = resolvedReturnTarget != null,
        worldInput = host.worldInput,
        onTargetInputChange = onReturnTargetInputChange,
        onChooseResident = onChooseResident,
        onScriptedOnlyChange = onReturnScriptedOnlyChange,
        onOthersLandOnlyChange = onReturnOthersLandOnlyChange,
        onAllEstateRegionsChange = onReturnAllEstateRegionsChange,
        onReturnClick = {
            val target = resolvedReturnTarget ?: return@EstateObjectReturnCard
            onRequestObjectReturnConfirm(
                PendingObjectReturn(
                    targetId = target.first,
                    label = target.second,
                    scriptedOnly = returnScriptedOnly,
                    othersLandOnly = returnOthersLandOnly,
                    allEstateRegions = returnAllEstateRegions,
                ),
            )
        },
    )
    EstateRegionDebugConsoleCard(
        isConnected = isConnected,
        canManageEstate = canManageEstate,
        simConsoleCapability = simConsoleCapability,
        onOpenConsole = onOpenRegionDebugConsole,
    )
}

@Composable
private fun EstateRegionDebugConsoleCard(
    isConnected: Boolean,
    canManageEstate: Boolean,
    simConsoleCapability: app.linkpoint.core.model.RegionDebugConsoleCapability,
    onOpenConsole: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val unavailableReason: String? = when {
        !isConnected -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_disconnected)

        !canManageEstate -> stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_permissions)

        simConsoleCapability == app.linkpoint.core.model.RegionDebugConsoleCapability.NONE ->
            stringResource(FeatureWorldToolsR.string.region_debug_console_unavailable_capability)

        else -> null
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_debug_console_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
        ) {
            ThemedButton(
                onClick = onOpenConsole,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("estate_debug_open_console_btn"),
            ) {
                Icon(
                    imageVector = app.linkpoint.viewer.theme.LinkpointIcons.System.DebugConsole,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("region_debug_console_open_btn", "Region Debug Console")))
            }
            if (unavailableReason != null) {
                Text(
                    text = unavailableReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("estate_debug_console_unavailable_reason"),
                )
            }
        }
    }
}

@Composable
private fun EstateDebugSwitchesCard(
    disableScripts: Boolean,
    disableCollisions: Boolean,
    disablePhysics: Boolean,
    canEdit: Boolean,
    onDisableScriptsChange: (Boolean) -> Unit,
    onDisableCollisionsChange: (Boolean) -> Unit,
    onDisablePhysicsChange: (Boolean) -> Unit,
    onApply: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_DEBUG_SWITCHES))
    }
    val activeDebugCount = listOf(disableScripts, disableCollisions, disablePhysics).count { it }
    ThemedAccordionSection(
        title = stringResource(EstateAdminTab.DEBUG.labelRes),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = 3,
        activeCount = activeDebugCount,
        isDanger = isParcelEstateDangerSection(ParcelEstateSectionIds.ESTATE_DEBUG_SWITCHES),
        modifier = Modifier.testTag("estate_debug_switches_accordion"),
        containerModifier = Modifier.fillMaxWidth(),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                modifier = Modifier.padding(contentPadding),
            ) {
                EstateSwitchRow(
                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_disable_scripts),
                    checked = disableScripts,
                    enabled = canEdit,
                    testTag = "estate_debug_disable_scripts",
                    onCheckedChange = onDisableScriptsChange,
                )
                EstateSwitchRow(
                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_disable_collisions),
                    checked = disableCollisions,
                    enabled = canEdit,
                    testTag = "estate_debug_disable_collisions",
                    onCheckedChange = onDisableCollisionsChange,
                )
                EstateSwitchRow(
                    label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_disable_physics),
                    checked = disablePhysics,
                    enabled = canEdit,
                    testTag = "estate_debug_disable_physics",
                    onCheckedChange = onDisablePhysicsChange,
                )
                Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
                ThemedButton(
                    onClick = onApply,
                    enabled = canEdit,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_debug_apply_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_apply))
                }
            }
        }
    }
}

@Composable
private fun EstateObjectReturnCard(
    targetInput: String,
    scriptedOnly: Boolean,
    othersLandOnly: Boolean,
    allEstateRegions: Boolean,
    canEdit: Boolean,
    hasResolvedTarget: Boolean,
    worldInput: WorldInputController,
    onTargetInputChange: (String) -> Unit,
    onChooseResident: () -> Unit,
    onScriptedOnlyChange: (Boolean) -> Unit,
    onOthersLandOnlyChange: (Boolean) -> Unit,
    onAllEstateRegionsChange: (Boolean) -> Unit,
    onReturnClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var expanded by rememberSaveable {
        mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_OBJECT_RETURN))
    }
    val activeReturnOptions = listOf(scriptedOnly, othersLandOnly, allEstateRegions).count { it }
    ThemedAccordionSection(
        title = stringResource(ViewerResourceBridge.stringResByName("settings_estate_admin_debug_return_title", "Object Return")),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        count = 3,
        activeCount = activeReturnOptions,
        hasActiveOverride = hasResolvedTarget,
        isDanger = isParcelEstateDangerSection(ParcelEstateSectionIds.ESTATE_OBJECT_RETURN),
        modifier = Modifier.testTag("estate_object_return_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("estate_debug_object_return_card"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainerLow,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val contentCs = MaterialTheme.colorScheme
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                modifier = Modifier.padding(contentPadding),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedTextField(
                        value = targetInput,
                        onValueChange = onTargetInputChange,
                        label = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_target_label)) },
                        singleLine = true,
                        enabled = canEdit,
                        modifier = Modifier
                            .weight(1f)
                            .worldTextInputFocus(worldInput)
                            .testTag("estate_debug_return_target_input"),
                    )
                    ThemedButton(
                        onClick = onChooseResident,
                        enabled = canEdit,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("estate_debug_return_choose_btn"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_choose))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    EstateSwitchRow(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_scripts_only),
                        checked = scriptedOnly,
                        enabled = canEdit,
                        testTag = "estate_debug_return_scripts_only",
                        onCheckedChange = onScriptedOnlyChange,
                    )
                    EstateSwitchRow(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_others_land),
                        checked = othersLandOnly,
                        enabled = canEdit,
                        testTag = "estate_debug_return_others_land",
                        onCheckedChange = onOthersLandOnlyChange,
                    )
                    EstateSwitchRow(
                        label = stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_all_estate),
                        checked = allEstateRegions,
                        enabled = canEdit,
                        testTag = "estate_debug_return_all_estate",
                        onCheckedChange = onAllEstateRegionsChange,
                    )
                }
                ThemedButton(
                    onClick = onReturnClick,
                    enabled = canEdit && hasResolvedTarget,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("estate_debug_return_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_admin_debug_return_btn))
                }
            }
        }
    }
}

@Composable
private fun EstateObjectReturnConfirmDialog(
    request: PendingObjectReturn,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val messageRes = if (request.allEstateRegions) {
        FeatureWorldToolsR.string.settings_estate_admin_confirm_return_estate_message
    } else {
        FeatureWorldToolsR.string.settings_estate_admin_confirm_return_region_message
    }
    ConfirmDestructiveDialog(
        title = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_return_title),
        message = stringResource(messageRes, request.label),
        confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_admin_confirm_return_action),
        confirmTestTag = "estate_debug_return_confirm_btn",
        dismissTestTag = "estate_debug_return_dismiss_btn",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

private fun resolveResidentTarget(
    raw: String,
    selected: Pair<UUID, String>?,
    nearbyAvatars: List<app.linkpoint.core.model.NearbyAvatar>,
    knownNames: Map<UUID, String>,
    lookupKnownName: (UUID) -> String?,
): Pair<UUID, String>? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (selected != null && selected.second == trimmed) return selected
    parseUuidOrNull(trimmed)?.let { id ->
        val label = knownNames[id] ?: lookupKnownName(id) ?: id.toString()
        return id to label
    }
    val lower = trimmed.lowercase(Locale.getDefault())
    return nearbyAvatars.firstOrNull { it.name?.lowercase(Locale.getDefault()) == lower }
        ?.let { it.id to (it.name ?: it.id.toString()) }
        ?: knownNames.entries.firstOrNull { it.value.lowercase(Locale.getDefault()) == lower }
            ?.let { it.key to it.value }
}

@Composable
private fun EstateSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        ThemedSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            modifier = Modifier
                .semantics { contentDescription = label }
                .testTag(testTag),
        )
    }
}

private fun parseUuidOrNull(raw: String): UUID? = try {
    UUID.fromString(raw)
} catch (_: IllegalArgumentException) {
    null
}

fun buildEstateFlags(
    baseFlags: Long,
    publicAccess: Boolean,
    allowDirectTp: Boolean,
    blockFlyOver: Boolean,
    allowVoiceChat: Boolean,
    denyAnonymous: Boolean,
    denyAgeUnverified: Boolean,
    allowAccessOverride: Boolean = (baseFlags and RegionFlags.ALLOW_ACCESS_OVERRIDE) != 0L,
    denyBots: Boolean = (baseFlags and RegionFlags.DENY_BOTS) != 0L,
): Long {
    var flags = baseFlags
    fun setBit(bit: Long, on: Boolean) {
        flags = if (on) flags or bit else flags and bit.inv()
    }
    setBit(RegionFlags.EXTERNALLY_VISIBLE, publicAccess)
    setBit(RegionFlags.ALLOW_DIRECT_TELEPORT, allowDirectTp)
    setBit(RegionFlags.BLOCK_FLYOVER, blockFlyOver)
    setBit(RegionFlags.ALLOW_VOICE, allowVoiceChat)
    setBit(RegionFlags.DENY_ANONYMOUS, denyAnonymous)
    setBit(RegionFlags.DENY_AGEUNVERIFIED, denyAgeUnverified)
    setBit(RegionFlags.ALLOW_ACCESS_OVERRIDE, allowAccessOverride)
    setBit(RegionFlags.DENY_BOTS, denyBots)
    return flags
}

fun filterObjectBonusInput(
    raw: String,
    locale: Locale = Locale.getDefault(),
): String {
    val localeDecimalSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    var seenSeparator = false
    return buildString(raw.length.coerceAtMost(6)) {
        for (ch in raw) {
            if (length >= 6) break
            if (LocaleFormatters.isDirectionalMark(ch)) continue
            when {
                Character.digit(ch, 10) >= 0 -> append(ch)

                ch == '.' || ch == ',' || ch == '\u066B' || ch == localeDecimalSeparator -> {
                    if (!seenSeparator) {
                        seenSeparator = true
                        append(ch)
                    }
                }
            }
        }
    }
}

private data class RegionNumericFieldSpec(
    val value: String,
    val onValueChange: (String) -> Unit,
    val label: String,
    val testTag: String,
)

@Composable
private fun EstateAdminReadOnlyBanner() {
    ThemedInlineStatusBanner(
        message = stringResource(FeatureWorldToolsR.string.settings_estate_admin_read_only_notice),
        tone = StatusBadgeTone.NEUTRAL,
        icon = LinkpointIcons.Status.Info,
        modifier = Modifier.testTag("estate_admin_read_only_banner"),
    )
}

@Composable
private fun EstateExperiencesTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
) {
    val scope = rememberCoroutineScope()
    val regionExperiences by host.session.regionExperiences.collectAsStateWithLifecycle()
    LaunchedEffect(isConnected, regionExperiences.capabilitiesAvailable) {
        if (
            isConnected &&
            regionExperiences.capabilitiesAvailable &&
            !regionExperiences.loaded &&
            !regionExperiences.loading
        ) {
            val _ = host.session.refreshRegionExperiences(force = false)
        }
    }
    LandExperiencesPanel(
        scopeTag = "estate",
        categories = listOf(
            LandExperienceListKind.KEY,
            LandExperienceListKind.ALLOWED,
            LandExperienceListKind.BLOCKED,
        ),
        listsByCategory = mapOf(
            LandExperienceListKind.KEY to regionExperiences.keyIds,
            LandExperienceListKind.ALLOWED to regionExperiences.allowedIds,
            LandExperienceListKind.BLOCKED to regionExperiences.blockedIds,
        ),
        summaries = regionExperiences.summaries,
        isConnected = isConnected,
        capabilitiesAvailable = regionExperiences.capabilitiesAvailable,
        findByNameAvailable = regionExperiences.findByNameAvailable,
        canEdit = canManageEstate,
        loading = regionExperiences.loading,
        error = regionExperiences.error,
        helperTextFor = { category ->
            when (category) {
                LandExperienceListKind.KEY -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_estate_helper_key,
                )

                LandExperienceListKind.ALLOWED -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_estate_helper_allowed,
                )

                LandExperienceListKind.BLOCKED -> stringResource(
                    FeatureWorldToolsR.string.settings_land_experiences_estate_helper_blocked,
                )
            }
        },
        onAddExperience = { category, expId ->
            val nextKey = when (category) {
                LandExperienceListKind.KEY -> regionExperiences.keyIds.filterNot { it == expId } + expId
                else -> regionExperiences.keyIds.filterNot { it == expId }
            }
            val nextAllowed = when (category) {
                LandExperienceListKind.ALLOWED -> regionExperiences.allowedIds.filterNot { it == expId } + expId
                else -> regionExperiences.allowedIds.filterNot { it == expId }
            }
            val nextBlocked = when (category) {
                LandExperienceListKind.BLOCKED -> regionExperiences.blockedIds.filterNot { it == expId } + expId
                else -> regionExperiences.blockedIds.filterNot { it == expId }
            }
            host.session.updateRegionExperiences(
                keyIds = nextKey,
                allowedIds = nextAllowed,
                blockedIds = nextBlocked,
            )
        },
        onRemoveExperience = { category, expId ->
            val nextKey = if (category == LandExperienceListKind.KEY) {
                regionExperiences.keyIds.filterNot { it == expId }
            } else {
                regionExperiences.keyIds
            }
            val nextAllowed = if (category == LandExperienceListKind.ALLOWED) {
                regionExperiences.allowedIds.filterNot { it == expId }
            } else {
                regionExperiences.allowedIds
            }
            val nextBlocked = if (category == LandExperienceListKind.BLOCKED) {
                regionExperiences.blockedIds.filterNot { it == expId }
            } else {
                regionExperiences.blockedIds
            }
            host.session.updateRegionExperiences(
                keyIds = nextKey,
                allowedIds = nextAllowed,
                blockedIds = nextBlocked,
            )
        },
        onRefresh = {
            val _ = scope.launch {
                val _ = host.session.refreshRegionExperiences(force = true)
            }
        },
        onSearchByName = { query ->
            host.session.findExperiencesByName(query)
        },
        worldInput = host.worldInput,
    )
}
