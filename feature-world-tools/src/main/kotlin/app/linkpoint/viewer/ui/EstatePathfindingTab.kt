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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.NavMeshStatusState
import app.linkpoint.core.model.PathfindingCharacter
import app.linkpoint.core.model.PathfindingLinkset
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.model.PathfindingWalkability
import app.linkpoint.core.net.Caps
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveTileGrid
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.CapabilityTechnicalDetailsDisclosure
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

enum class PathfindingSubView(val testTag: String) {
    LINKSETS("pathfinding_subview_linksets"),
    CHARACTERS("pathfinding_subview_characters"),
}

data class WalkabilityFieldErrors(
    val aInvalid: Boolean = false,
    val bInvalid: Boolean = false,
    val cInvalid: Boolean = false,
    val dInvalid: Boolean = false,
) {
    val hasAnyError: Boolean
        get() = aInvalid || bInvalid || cInvalid || dInvalid
}

object EstatePathfindingLogic {
    const val UNKNOWN_VALUE = "—"

    fun filterLinksets(
        linksets: List<PathfindingLinkset>,
        query: String,
        useTypeLabelOf: (PathfindingLinksetUseType) -> String,
        locale: Locale = Locale.getDefault(),
    ): List<PathfindingLinkset> {
        val needle = query.trim().lowercase(locale)
        if (needle.isEmpty()) return linksets
        return linksets.filter { ls ->
            ls.name.lowercase(locale).contains(needle) ||
                useTypeLabelOf(ls.useType).lowercase(locale).contains(needle) ||
                ls.objectId.toString().lowercase(locale).contains(needle)
        }
    }

    fun sortCharactersByCpuDesc(characters: List<PathfindingCharacter>): List<PathfindingCharacter> = characters.sortedByDescending { it.cpuTimeUs }

    fun isValidWalkabilityValue(raw: String): Boolean {
        val value = raw.trim().toIntOrNull() ?: return false
        return value in 0..100
    }

    fun validateWalkabilityDraft(
        aRaw: String,
        bRaw: String,
        cRaw: String,
        dRaw: String,
    ): WalkabilityFieldErrors = WalkabilityFieldErrors(
        aInvalid = !isValidWalkabilityValue(aRaw),
        bInvalid = !isValidWalkabilityValue(bRaw),
        cInvalid = !isValidWalkabilityValue(cRaw),
        dInvalid = !isValidWalkabilityValue(dRaw),
    )

    fun parseWalkabilityDraft(
        aRaw: String,
        bRaw: String,
        cRaw: String,
        dRaw: String,
    ): PathfindingWalkability? {
        val a = aRaw.trim().toIntOrNull()?.takeIf { it in 0..100 } ?: return null
        val b = bRaw.trim().toIntOrNull()?.takeIf { it in 0..100 } ?: return null
        val c = cRaw.trim().toIntOrNull()?.takeIf { it in 0..100 } ?: return null
        val d = dRaw.trim().toIntOrNull()?.takeIf { it in 0..100 } ?: return null
        return PathfindingWalkability(a, b, c, d)
    }
}

@Composable
fun EstatePathfindingTabContent(
    host: ViewerHost,
    isConnected: Boolean,
    disconnectedMsg: String,
    onStatus: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens
    val pathfindingState by host.session.pathfindingState.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaLandEditBlockReason = remember(rlvaEnabled, rlvaRestrictions) {
        host.session.rlvaLandEditBlockReason(rlvaEnabled = rlvaEnabled)
    }

    val isAvailable = pathfindingState.isAvailable ||
        !capabilities[Caps.CAP_RETRIEVE_NAV_MESH_SRC].isNullOrBlank()
    val canModifyNavMesh = isConnected && isAvailable && pathfindingState.canModifyNavMesh
    val canModifyLandByRlva = rlvaLandEditBlockReason == null

    var activeSubView by remember { mutableStateOf(PathfindingSubView.LINKSETS) }
    var filterQuery by remember { mutableStateOf("") }
    var feedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var editingLinkset by remember { mutableStateOf<PathfindingLinkset?>(null) }
    var showTerrainWalkabilityDialog by remember { mutableStateOf(false) }
    var showRebakeConfirmDialog by remember { mutableStateOf(false) }
    var pendingCharacterAction by remember { mutableStateOf<PendingPathfindingCharacterAction?>(null) }

    LaunchedEffect(isConnected, isAvailable) {
        if (isConnected && isAvailable && !pathfindingState.loaded && !pathfindingState.loading) {
            val _ = host.session.refreshPathfinding()
        }
    }

    LaunchedEffect(pathfindingState.linksets, pathfindingState.characters, isConnected) {
        if (isConnected) {
            val ownerIds = buildList {
                pathfindingState.linksets.forEach { it.ownerId?.let(::add) }
                pathfindingState.characters.forEach { it.ownerId?.let(::add) }
            }.distinct()
            if (ownerIds.isNotEmpty()) {
                host.session.requestAvatarNames(ownerIds)
            }
        }
    }

    fun report(message: String, isError: Boolean = false) {
        feedback = if (isError) AsyncActionFeedback.Error(message) else AsyncActionFeedback.Success(message)
        onStatus(message)
    }

    fun resolveOwnerName(ownerId: UUID?): String = ownerId?.let { id -> knownNames[id] ?: host.session.knownName(id) ?: id.toString() }
        ?: EstatePathfindingLogic.UNKNOWN_VALUE

    Column(
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("estate_pathfinding_tab"),
    ) {
        if (!isAvailable) {
            PathfindingUnavailableCard()
            return@Column
        }

        // 1. Live Navmesh Status Banner + Rebake region CTA
        PathfindingNavMeshStatusBanner(
            state = pathfindingState.navMeshStatus.state,
            canRebake = canModifyNavMesh && canModifyLandByRlva && !pathfindingState.rebaking,
            rebaking = pathfindingState.rebaking,
            onRebake = {
                if (!isConnected) {
                    report(disconnectedMsg, isError = true)
                    return@PathfindingNavMeshStatusBanner
                }
                showRebakeConfirmDialog = true
            },
        )

        rlvaLandEditBlockReason?.let { reason ->
            ThemedInlineStatusBanner(
                message = reason.formatLocalized(context),
                tone = StatusBadgeTone.WARNING,
                modifier = Modifier.testTag("pathfinding_rlva_warning_banner"),
            )
        }

        LinkpointInlineStatusBanner(
            feedback = feedback,
            onDismiss = { feedback = AsyncActionFeedback.Idle },
            testTag = "pathfinding_status_banner",
        )

        // 2. Sub-view Toggle Chips (Linksets / Characters)
        ThemedFlowActionRow(
            horizontalSpacing = 8.dp,
            modifier = Modifier.selectableGroup(),
        ) {
            val linksetsSelected = activeSubView == PathfindingSubView.LINKSETS
            ThemedChip(
                selected = linksetsSelected,
                onClick = { activeSubView = PathfindingSubView.LINKSETS },
                leadingIcon = if (linksetsSelected) {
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
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_subview_linksets, pathfindingState.linksets.size))
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(PathfindingSubView.LINKSETS.testTag),
            )
            val charactersSelected = activeSubView == PathfindingSubView.CHARACTERS
            ThemedChip(
                selected = charactersSelected,
                onClick = { activeSubView = PathfindingSubView.CHARACTERS },
                leadingIcon = if (charactersSelected) {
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
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_subview_characters, pathfindingState.characters.size))
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(PathfindingSubView.CHARACTERS.testTag),
            )
        }

        // 3. Sub-view Content
        when (activeSubView) {
            PathfindingSubView.LINKSETS -> {
                val useTypeLabels = mapOf(
                    PathfindingLinksetUseType.WALKABLE to stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_type_walkable", "Walkable")),
                    PathfindingLinksetUseType.STATIC_OBSTACLE to stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_type_static_obstacle", "Static Obstacle")),
                    PathfindingLinksetUseType.DYNAMIC_OBSTACLE to stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_type_dynamic_obstacle", "Movable Obstacle")),
                    PathfindingLinksetUseType.MATERIAL_VOLUME to stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_type_material_volume", "Material Volume")),
                    PathfindingLinksetUseType.EXCLUSION_VOLUME to stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_type_exclusion_volume", "Exclusion Volume")),
                    PathfindingLinksetUseType.DYNAMIC_PHANTOM to stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_type_dynamic_phantom", "Movable Phantom")),
                    PathfindingLinksetUseType.UNKNOWN to EstatePathfindingLogic.UNKNOWN_VALUE,
                )
                val filteredLinksets = remember(pathfindingState.linksets, filterQuery, useTypeLabels) {
                    EstatePathfindingLogic.filterLinksets(
                        linksets = pathfindingState.linksets,
                        query = filterQuery,
                        useTypeLabelOf = { useTypeLabels[it] ?: EstatePathfindingLogic.UNKNOWN_VALUE },
                    )
                }

                ThemedSearchTextField(
                    value = filterQuery,
                    onValueChange = { filterQuery = it },
                    label = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_filter_placeholder)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("pathfinding_linksets_filter"),
                )

                if (filteredLinksets.isEmpty()) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointPoliteStatus()
                            .testTag("pathfinding_linksets_empty"),
                    ) {
                        val frostedCs = MaterialTheme.colorScheme
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_linksets_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                            modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                        )
                    }
                } else {
                    val allowedLinksetIds = remember(rlvaEnabled, rlvaRestrictions, filteredLinksets) {
                        if (!rlvaEnabled) {
                            null
                        } else {
                            filteredLinksets.mapNotNull { ls ->
                                ls.objectId.takeIf {
                                    host.session.rlvaLandEditBlockReason(objectId = it, rlvaEnabled = true) == null
                                }
                            }.toSet()
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
                        for (linkset in filteredLinksets) {
                            PathfindingLinksetCard(
                                linkset = linkset,
                                ownerName = resolveOwnerName(linkset.ownerId),
                                canEdit = canModifyNavMesh && (allowedLinksetIds == null || linkset.objectId in allowedLinksetIds),
                                onEditClick = { editingLinkset = linkset },
                            )
                        }
                    }
                }

                // 4. Terrain Walkability Footer Card (collapsed by default per contract)
                PathfindingTerrainWalkabilitySection(
                    terrainWalkability = pathfindingState.terrainWalkability,
                    canEdit = canModifyNavMesh && canModifyLandByRlva,
                    onEditClick = { showTerrainWalkabilityDialog = true },
                )
            }

            PathfindingSubView.CHARACTERS -> {
                val sortedCharacters = remember(pathfindingState.characters) {
                    EstatePathfindingLogic.sortCharactersByCpuDesc(pathfindingState.characters)
                }
                if (sortedCharacters.isEmpty()) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerLow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointPoliteStatus()
                            .testTag("pathfinding_characters_empty"),
                    ) {
                        val surfaceCs = MaterialTheme.colorScheme
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_characters_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = surfaceCs.onSurfaceVariant,
                            modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
                        )
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        modifier = Modifier.testTag("pathfinding_characters_list"),
                    ) {
                        for (character in sortedCharacters) {
                            val resolvedLocalId = character.localId
                                ?: host.session.scene.findByFullId(character.objectId)?.localId
                            PathfindingCharacterCard(
                                character = character,
                                ownerName = resolveOwnerName(character.ownerId),
                                isConnected = isConnected,
                                hasLocalId = resolvedLocalId != null,
                                onTeleportTo = {
                                    val loc = character.location ?: return@PathfindingCharacterCard
                                    if (runConnectedSessionAction(host.session, disconnectedMsg, { report(it, isError = true) }) {
                                            val _ = host.session.teleportLocal(loc.x, loc.y, loc.z)
                                        }
                                    ) {
                                        report(
                                            context.getString(
                                                FeatureWorldToolsR.string.settings_estate_pathfinding_character_teleported,
                                                character.name.ifBlank { EstatePathfindingLogic.UNKNOWN_VALUE },
                                            ),
                                        )
                                    }
                                },
                                onTake = {
                                    if (resolvedLocalId == null) return@PathfindingCharacterCard
                                    pendingCharacterAction = PendingPathfindingCharacterAction(
                                        character = character,
                                        action = PathfindingCharacterConfirmAction.TAKE,
                                    )
                                },
                                onReturn = {
                                    if (resolvedLocalId == null) return@PathfindingCharacterCard
                                    pendingCharacterAction = PendingPathfindingCharacterAction(
                                        character = character,
                                        action = PathfindingCharacterConfirmAction.RETURN,
                                    )
                                },
                            )
                        }
                    }
                }
            }
        }

        // Refresh button
        ThemedButton(
            onClick = {
                if (!isConnected) {
                    report(disconnectedMsg, isError = true)
                    return@ThemedButton
                }
                feedback = AsyncActionFeedback.Running(context.getString(FeatureWorldToolsR.string.settings_estate_pathfinding_refreshing))
                val _ = scope.launch {
                    val result = host.session.refreshPathfinding()
                    result.onSuccess {
                        report(context.getString(FeatureWorldToolsR.string.settings_estate_pathfinding_refreshed))
                    }.onFailure { err ->
                        report(
                            err.formatLocalizedPathfindingError(
                                context = context,
                                fallbackResId = ViewerResourceBridge.stringResByName("settings_estate_pathfinding_refresh_failed", "Could not refresh Pathfinding data."),
                            ),
                            isError = true,
                        )
                    }
                }
            },
            enabled = isConnected && !pathfindingState.loading,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("pathfinding_refresh_btn"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_refresh_btn))
        }
    }

    editingLinkset?.let { target ->
        PathfindingLinksetEditDialog(
            linkset = target,
            worldInput = host.worldInput,
            onDismiss = { editingLinkset = null },
            onSave = { nextType, nextWalkability ->
                editingLinkset = null
                val _ = scope.launch {
                    val result = host.session.updatePathfindingLinkset(
                        objectId = target.objectId,
                        useType = nextType,
                        walkability = nextWalkability,
                    )
                    result.onSuccess {
                        report(
                            context.getString(
                                FeatureWorldToolsR.string.settings_estate_pathfinding_linkset_updated,
                                target.name.ifBlank { target.objectId.toString() },
                            ),
                        )
                    }.onFailure { err ->
                        report(
                            err.formatLocalizedPathfindingError(
                                context = context,
                                fallbackResId = ViewerResourceBridge.stringResByName("settings_estate_pathfinding_linkset_update_failed", "Could not update Pathfinding linkset."),
                            ),
                            isError = true,
                        )
                    }
                }
            },
        )
    }

    if (showTerrainWalkabilityDialog) {
        PathfindingTerrainWalkabilityDialog(
            initial = pathfindingState.terrainWalkability,
            worldInput = host.worldInput,
            onDismiss = { showTerrainWalkabilityDialog = false },
            onSave = { nextWalkability ->
                showTerrainWalkabilityDialog = false
                val _ = scope.launch {
                    val result = host.session.updateTerrainWalkability(nextWalkability)
                    result.onSuccess {
                        report(context.getString(FeatureWorldToolsR.string.settings_estate_pathfinding_terrain_updated))
                    }.onFailure { err ->
                        report(
                            err.formatLocalizedPathfindingError(
                                context = context,
                                fallbackResId = FeatureWorldToolsR.string.settings_estate_pathfinding_terrain_update_failed,
                            ),
                            isError = true,
                        )
                    }
                }
            },
        )
    }

    if (showRebakeConfirmDialog) {
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_rebake_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_rebake_confirm_message),
            confirmLabel = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_rebake_confirm_btn),
            onConfirm = {
                showRebakeConfirmDialog = false
                if (!isConnected) {
                    report(disconnectedMsg, isError = true)
                    return@ConfirmDestructiveDialog
                }
                if (!canModifyNavMesh || pathfindingState.rebaking) {
                    return@ConfirmDestructiveDialog
                }
                feedback = AsyncActionFeedback.Running(context.getString(FeatureWorldToolsR.string.settings_estate_pathfinding_rebaking_status))
                val _ = scope.launch {
                    var reported = false
                    try {
                        val result = host.session.requestRebakeNavMesh()
                        result.onSuccess {
                            reported = true
                            report(context.getString(FeatureWorldToolsR.string.settings_estate_pathfinding_rebake_started))
                        }.onFailure { err ->
                            reported = true
                            report(
                                err.formatLocalizedPathfindingError(
                                    context = context,
                                    fallbackResId = FeatureWorldToolsR.string.settings_estate_pathfinding_rebake_failed,
                                ),
                                isError = true,
                            )
                        }
                    } finally {
                        if (!reported && feedback is AsyncActionFeedback.Running) {
                            feedback = AsyncActionFeedback.Idle
                        }
                    }
                }
            },
            onDismiss = { showRebakeConfirmDialog = false },
            confirmTestTag = "pathfinding_rebake_confirm_btn",
            dismissTestTag = "pathfinding_rebake_dismiss_btn",
        )
    }

    pendingCharacterAction?.let { pending ->
        val targetCharacter = pending.character
        val characterName = targetCharacter.name.ifBlank { EstatePathfindingLogic.UNKNOWN_VALUE }
        val ownerName = resolveOwnerName(targetCharacter.ownerId)
        val isTake = pending.action == PathfindingCharacterConfirmAction.TAKE
        ConfirmDestructiveDialog(
            title = stringResource(
                if (isTake) {
                    FeatureWorldToolsR.string.settings_estate_pathfinding_character_take_confirm_title
                } else {
                    FeatureWorldToolsR.string.settings_estate_pathfinding_character_return_confirm_title
                },
            ),
            message = stringResource(
                if (isTake) {
                    ViewerResourceBridge.stringResByName("settings_estate_pathfinding_character_take_confirm_message", "Take \\\"%1\$s\\\" owned by %2\$s into your inventory?")
                } else {
                    ViewerResourceBridge.stringResByName("settings_estate_pathfinding_character_return_confirm_message", "Return \\\"%1\$s\\\" owned by %2\$s to its owner\\'s inventory?")
                },
                characterName,
                ownerName,
            ),
            confirmLabel = stringResource(
                if (isTake) {
                    FeatureWorldToolsR.string.settings_estate_pathfinding_character_take_confirm_btn
                } else {
                    FeatureWorldToolsR.string.settings_estate_pathfinding_character_return_confirm_btn
                },
            ),
            onConfirm = {
                pendingCharacterAction = null
                if (!isConnected) {
                    report(disconnectedMsg, isError = true)
                    return@ConfirmDestructiveDialog
                }
                val currentCharacter = pathfindingState.characters.firstOrNull {
                    it.objectId == targetCharacter.objectId
                }
                val localId = currentCharacter?.localId
                    ?: host.session.scene.findByFullId(targetCharacter.objectId)?.localId
                    ?: return@ConfirmDestructiveDialog
                var dispatched = false
                if (runConnectedSessionAction(host.session, disconnectedMsg, { report(it, isError = true) }) {
                        dispatched = if (isTake) {
                            host.session.takeObject(localId)
                        } else {
                            host.session.returnObject(localId)
                        }
                    }
                ) {
                    if (dispatched) {
                        report(
                            context.getString(
                                if (isTake) {
                                    ViewerResourceBridge.stringResByName("settings_estate_pathfinding_character_taken", "Requested take for %1\$s")
                                } else {
                                    ViewerResourceBridge.stringResByName("settings_estate_pathfinding_character_returned", "Requested return for %1\$s")
                                },
                                characterName,
                            ),
                        )
                    } else {
                        report(context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_edit_restricted", "Editing objects is blocked by RLVa restrictions.")), isError = true)
                    }
                }
            },
            onDismiss = { pendingCharacterAction = null },
            confirmTestTag = if (isTake) {
                "pathfinding_character_take_confirm_btn"
            } else {
                "pathfinding_character_return_confirm_btn"
            },
            dismissTestTag = if (isTake) {
                "pathfinding_character_take_dismiss_btn"
            } else {
                "pathfinding_character_return_dismiss_btn"
            },
        )
    }
}

@Composable
private fun PathfindingUnavailableCard() {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("pathfinding_unavailable_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            modifier = Modifier.padding(LocalLinkpointDensity.current.sectionSpacing),
        ) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_unavailable_title", "Pathfinding unavailable")),
                style = MaterialTheme.typography.titleSmall,
                color = contentCs.onSurface,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_unavailable_body),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            CapabilityTechnicalDetailsDisclosure(
                missingCapability = "RetrieveNavMeshSrc",
                testTagPrefix = "pathfinding_capability_details",
            )
        }
    }
}

@Composable
private fun PathfindingTerrainWalkabilitySection(
    terrainWalkability: PathfindingWalkability,
    canEdit: Boolean,
    onEditClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    var terrainWalkabilityExpanded by rememberSaveable {
        mutableStateOf(
            isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.PATHFINDING_TERRAIN_WALKABILITY),
        )
    }
    val walkabilitySummary = stringResource(
        FeatureWorldToolsR.string.settings_estate_pathfinding_walkability_summary,
        terrainWalkability.a,
        terrainWalkability.b,
        terrainWalkability.c,
        terrainWalkability.d,
    )
    ThemedAccordionSection(
        title = stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_terrain_walkability", "Terrain Walkability")),
        summary = walkabilitySummary,
        expanded = terrainWalkabilityExpanded,
        onToggle = { terrainWalkabilityExpanded = !terrainWalkabilityExpanded },
        count = 4,
        modifier = Modifier.testTag("pathfinding_terrain_walkability_accordion"),
        containerModifier = Modifier
            .fillMaxWidth()
            .testTag("pathfinding_terrain_walkability_bar"),
    ) {
        ThemedAccordionBodyContainer(
            containerColor = cs.surfaceContainer,
            boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            modifier = Modifier.fillMaxWidth(),
        ) { contentPadding ->
            val innerCs = MaterialTheme.colorScheme
            AdaptiveCompactEntityHeader(
                horizontalSpacing = density.itemSpacing,
                modifier = Modifier.padding(contentPadding),
                title = {
                    Text(
                        text = walkabilitySummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = innerCs.onSurfaceVariant,
                        modifier = Modifier.testTag("pathfinding_terrain_walkability_values"),
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = onEditClick,
                        enabled = canEdit,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("pathfinding_terrain_walkability_edit_btn"),
                        // ui-audio-quiet: opens terrain walkability dialog which emits DRAWER_OPEN
                        playInteractionSound = false,
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_terrain_edit))
                    }
                },
            )
        }
    }
}

@Composable
private fun PathfindingNavMeshStatusBanner(
    state: NavMeshStatusState,
    canRebake: Boolean,
    rebaking: Boolean,
    onRebake: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val isDirty = state.isDirty
    val borderColor = when {
        isDirty -> cs.tertiary
        state == NavMeshStatusState.BUILDING || rebaking -> cs.primary
        else -> cs.outlineVariant
    }
    val titleColor = when {
        isDirty -> cs.tertiary
        state == NavMeshStatusState.BUILDING || rebaking -> cs.primary
        else -> cs.onSurface
    }
    val headline = when {
        rebaking || state == NavMeshStatusState.BUILDING -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_building)
        isDirty -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_pending)
        state == NavMeshStatusState.COMPLETE -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_complete)
        else -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_unknown)
    }
    val subtitle = when {
        rebaking || state == NavMeshStatusState.BUILDING -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_building_sub)
        isDirty -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_pending_sub)
        state == NavMeshStatusState.COMPLETE -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_complete_sub)
        else -> stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_status_unknown_sub)
    }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        borderColor = borderColor,
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus(mergeDescendants = false)
            .testTag("pathfinding_navmesh_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        AdaptiveCompactEntityHeader(
            horizontalSpacing = density.itemSpacing,
            modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            title = {
                Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        if (isDirty) {
                            Icon(
                                imageVector = LinkpointIcons.Status.Warning,
                                contentDescription = null,
                                tint = contentCs.tertiary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = headline,
                            style = MaterialTheme.typography.titleSmall,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("pathfinding_navmesh_status_text"),
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            },
            trailing = {
                ThemedButton(
                    onClick = onRebake,
                    enabled = canRebake,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pathfinding_rebake_btn"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_rebake_btn))
                }
            },
        )
    }
}

@Composable
private fun PathfindingLinksetCard(
    linkset: PathfindingLinkset,
    ownerName: String,
    canEdit: Boolean,
    onEditClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val title = linkset.name.ifBlank { EstatePathfindingLogic.UNKNOWN_VALUE }
    val typeLabel = pathfindingUseTypeLabel(linkset.useType)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pathfinding_linkset_card_${linkset.objectId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
        ) {
            AdaptiveCompactEntityHeader(
                horizontalSpacing = density.itemSpacing,
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.settings_estate_pathfinding_linkset_meta,
                                linkset.landImpact,
                                ownerName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                trailing = {
                    ThemedButton(
                        onClick = onEditClick,
                        enabled = canEdit,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("pathfinding_linkset_edit_${linkset.objectId}"),
                    ) {
                        Text(typeLabel)
                        Spacer(Modifier.width(density.microSpacing))
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronDown,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
            if (linkset.useType.supportsWalkability) {
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.settings_estate_pathfinding_walkability_summary,
                        linkset.walkability.a,
                        linkset.walkability.b,
                        linkset.walkability.c,
                        linkset.walkability.d,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PathfindingCharacterCard(
    character: PathfindingCharacter,
    ownerName: String,
    isConnected: Boolean,
    hasLocalId: Boolean,
    onTeleportTo: () -> Unit,
    onTake: () -> Unit,
    onReturn: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val title = character.name.ifBlank { EstatePathfindingLogic.UNKNOWN_VALUE }
    val cpuFormatted = LocaleFormatters.formatDecimal(character.cpuTimeMs.toFloat(), decimals = 2)
    val orientation = stringResource(
        if (character.isHorizontal) {
            FeatureWorldToolsR.string.settings_estate_pathfinding_capsule_horizontal
        } else {
            FeatureWorldToolsR.string.settings_estate_pathfinding_capsule_vertical
        },
    )
    val lengthFormatted = LocaleFormatters.formatDecimal(character.length, decimals = 2)
    val radiusFormatted = LocaleFormatters.formatDecimal(character.radius, decimals = 2)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pathfinding_character_card_${character.objectId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(density.itemSpacing))
                Text(
                    text = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_character_cpu, cpuFormatted),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.primary,
                    modifier = Modifier.testTag("pathfinding_character_cpu_${character.objectId}"),
                )
            }
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_character_owner, ownerName),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.settings_estate_pathfinding_character_capsule,
                    orientation,
                    lengthFormatted,
                    radiusFormatted,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("pathfinding_character_capsule_${character.objectId}"),
            )
            ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                ThemedButton(
                    onClick = onTeleportTo,
                    enabled = isConnected && character.location != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pathfinding_character_tp_${character.objectId}"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_character_tp))
                }
                ThemedButton(
                    onClick = onTake,
                    enabled = isConnected && hasLocalId,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = contentCs.error,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pathfinding_character_take_${character.objectId}"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_character_take))
                }
                ThemedButton(
                    onClick = onReturn,
                    enabled = isConnected && hasLocalId,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = contentCs.error,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pathfinding_character_return_${character.objectId}"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_character_return))
                }
            }
        }
    }
}

@Composable
fun PathfindingLinksetEditDialog(
    linkset: PathfindingLinkset,
    worldInput: app.linkpoint.viewer.input.WorldInputController,
    onDismiss: () -> Unit,
    onSave: (PathfindingLinksetUseType, PathfindingWalkability?) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var selectedType by remember(linkset.objectId) {
        mutableStateOf(
            if (linkset.useType == PathfindingLinksetUseType.UNKNOWN) {
                PathfindingLinksetUseType.WALKABLE
            } else {
                linkset.useType
            },
        )
    }
    var aText by remember(linkset.objectId) { mutableStateOf(linkset.walkability.a.toString()) }
    var bText by remember(linkset.objectId) { mutableStateOf(linkset.walkability.b.toString()) }
    var cText by remember(linkset.objectId) { mutableStateOf(linkset.walkability.c.toString()) }
    var dText by remember(linkset.objectId) { mutableStateOf(linkset.walkability.d.toString()) }
    var fieldErrors by remember(linkset.objectId) { mutableStateOf(WalkabilityFieldErrors()) }

    ThemedDialog(
        title = linkset.name.ifBlank { stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_edit_linkset_title) },
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val walkability = if (selectedType.supportsWalkability) {
                        val errors = EstatePathfindingLogic.validateWalkabilityDraft(aText, bText, cText, dText)
                        val parsed = EstatePathfindingLogic.parseWalkabilityDraft(aText, bText, cText, dText)
                        if (parsed == null || errors.hasAnyError) {
                            fieldErrors = errors
                            return@ThemedButton
                        }
                        parsed
                    } else {
                        null
                    }
                    onSave(selectedType, walkability)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pathfinding_linkset_dialog_save"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_save_btn))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pathfinding_linkset_dialog_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                modifier = Modifier.selectableGroup(),
            ) {
                for (useType in PathfindingLinksetUseType.EDITABLE_ENTRIES) {
                    val isSelected = selectedType == useType
                    ThemedChip(
                        selected = isSelected,
                        onClick = { selectedType = useType },
                        label = { Text(pathfindingUseTypeLabel(useType)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("pathfinding_dialog_type_${useType.name.lowercase()}"),
                    )
                }
            }
            if (selectedType.supportsWalkability) {
                WalkabilityFieldsGrid(
                    aText = aText,
                    bText = bText,
                    cText = cText,
                    dText = dText,
                    fieldErrors = fieldErrors,
                    onAChange = {
                        aText = it
                        fieldErrors = fieldErrors.copy(aInvalid = false)
                    },
                    onBChange = {
                        bText = it
                        fieldErrors = fieldErrors.copy(bInvalid = false)
                    },
                    onCChange = {
                        cText = it
                        fieldErrors = fieldErrors.copy(cInvalid = false)
                    },
                    onDChange = {
                        dText = it
                        fieldErrors = fieldErrors.copy(dInvalid = false)
                    },
                    worldInput = worldInput,
                    tagPrefix = "pathfinding_linkset_walk",
                )
                if (fieldErrors.hasAnyError) {
                    ThemedInlineStatusBanner(
                        message = stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_invalid_walkability", "Enter whole percentages between 0 and 100.")),
                        tone = StatusBadgeTone.ERROR,
                        modifier = Modifier.testTag("pathfinding_linkset_walkability_error_banner"),
                    )
                }
            }
        }
    }
}

@Composable
fun PathfindingTerrainWalkabilityDialog(
    initial: PathfindingWalkability,
    worldInput: app.linkpoint.viewer.input.WorldInputController,
    onDismiss: () -> Unit,
    onSave: (PathfindingWalkability) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var aText by remember(initial) { mutableStateOf(initial.a.toString()) }
    var bText by remember(initial) { mutableStateOf(initial.b.toString()) }
    var cText by remember(initial) { mutableStateOf(initial.c.toString()) }
    var dText by remember(initial) { mutableStateOf(initial.d.toString()) }
    var fieldErrors by remember(initial) { mutableStateOf(WalkabilityFieldErrors()) }

    ThemedDialog(
        title = stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_terrain_walkability", "Terrain Walkability")),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val errors = EstatePathfindingLogic.validateWalkabilityDraft(aText, bText, cText, dText)
                    val parsed = EstatePathfindingLogic.parseWalkabilityDraft(aText, bText, cText, dText)
                    if (parsed == null || errors.hasAnyError) {
                        fieldErrors = errors
                        return@ThemedButton
                    }
                    onSave(parsed)
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pathfinding_terrain_dialog_save"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_save_btn))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("pathfinding_terrain_dialog_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel")))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            WalkabilityFieldsGrid(
                aText = aText,
                bText = bText,
                cText = cText,
                dText = dText,
                fieldErrors = fieldErrors,
                onAChange = {
                    aText = it
                    fieldErrors = fieldErrors.copy(aInvalid = false)
                },
                onBChange = {
                    bText = it
                    fieldErrors = fieldErrors.copy(bInvalid = false)
                },
                onCChange = {
                    cText = it
                    fieldErrors = fieldErrors.copy(cInvalid = false)
                },
                onDChange = {
                    dText = it
                    fieldErrors = fieldErrors.copy(dInvalid = false)
                },
                worldInput = worldInput,
                tagPrefix = "pathfinding_terrain_walk",
            )
            if (fieldErrors.hasAnyError) {
                ThemedInlineStatusBanner(
                    message = stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_invalid_walkability", "Enter whole percentages between 0 and 100.")),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("pathfinding_terrain_walkability_error_banner"),
                )
            }
        }
    }
}

@Composable
fun WalkabilityFieldsGrid(
    aText: String,
    bText: String,
    cText: String,
    dText: String,
    fieldErrors: WalkabilityFieldErrors,
    onAChange: (String) -> Unit,
    onBChange: (String) -> Unit,
    onCChange: (String) -> Unit,
    onDChange: (String) -> Unit,
    worldInput: app.linkpoint.viewer.input.WorldInputController,
    tagPrefix: String,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val numberOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
    val invalidMessage = stringResource(ViewerResourceBridge.stringResByName("settings_estate_pathfinding_invalid_walkability", "Enter whole percentages between 0 and 100."))
    val fields = listOf(
        WalkabilityFieldSpec(
            value = aText,
            onValueChange = onAChange,
            label = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_walkability_a),
            testTag = "${tagPrefix}_a",
            isError = fieldErrors.aInvalid,
        ),
        WalkabilityFieldSpec(
            value = bText,
            onValueChange = onBChange,
            label = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_walkability_b),
            testTag = "${tagPrefix}_b",
            isError = fieldErrors.bInvalid,
        ),
        WalkabilityFieldSpec(
            value = cText,
            onValueChange = onCChange,
            label = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_walkability_c),
            testTag = "${tagPrefix}_c",
            isError = fieldErrors.cInvalid,
        ),
        WalkabilityFieldSpec(
            value = dText,
            onValueChange = onDChange,
            label = stringResource(FeatureWorldToolsR.string.settings_estate_pathfinding_walkability_d),
            testTag = "${tagPrefix}_d",
            isError = fieldErrors.dInvalid,
        ),
    )
    AdaptiveTileGrid(
        items = fields,
        minColumnWidth = 160.dp,
        maxColumns = 4,
        horizontalSpacing = density.compactSpacing,
        verticalSpacing = density.compactSpacing,
    ) { field, itemModifier ->
        ThemedTextField(
            value = field.value,
            onValueChange = field.onValueChange,
            label = { Text(field.label) },
            isError = field.isError,
            errorMessage = if (field.isError) invalidMessage else null,
            singleLine = true,
            keyboardOptions = numberOptions,
            modifier = itemModifier
                .worldTextInputFocus(worldInput)
                .testTag(field.testTag),
        )
    }
}

private enum class PathfindingCharacterConfirmAction {
    TAKE,
    RETURN,
}

private data class PendingPathfindingCharacterAction(
    val character: PathfindingCharacter,
    val action: PathfindingCharacterConfirmAction,
)

private data class WalkabilityFieldSpec(
    val value: String,
    val onValueChange: (String) -> Unit,
    val label: String,
    val testTag: String,
    val isError: Boolean,
)
