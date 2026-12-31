package app.linkpoint.viewer.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AgentExperienceAction
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ExperienceSummary
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * State model for the inline Experience binding strip in [LslScriptEditorDialog].
 * Only active for in-world task scripts (`objectId != null`) on grids advertising both
 * `GetCreatorExperiences` and `GetMetadata`.
 */
data class LslScriptExperienceState(
    val capabilitiesAvailable: Boolean = false,
    val loading: Boolean = false,
    val metadataLoaded: Boolean = false,
    val metadataError: String? = null,
    val creatorExperiences: List<ExperienceSummary> = emptyList(),
    val initialExperienceId: UUID? = null,
    val useExperience: Boolean = false,
    val selectedExperienceId: UUID? = null,
    val stripExpanded: Boolean = false,
    val retryNonce: Int = 0,
) {
    val authorizedIds: Set<UUID>
        get() = creatorExperiences.mapTo(HashSet(creatorExperiences.size)) { it.experienceId }

    val effectiveExperienceId: UUID?
        get() = if (useExperience) selectedExperienceId else null

    val isUnauthorized: Boolean
        get() = useExperience && selectedExperienceId != null && selectedExperienceId !in authorizedIds

    val isDirty: Boolean
        get() = capabilitiesAvailable && metadataLoaded && effectiveExperienceId != initialExperienceId

    /**
     * Blocks saving when Experience metadata could not be verified (to prevent silently stripping
     * an existing Experience binding) or while `Use Experience` remains checked for an
     * unauthorized Experience.
     */
    val blocksSave: Boolean
        get() = capabilitiesAvailable && (
            loading ||
                metadataError != null ||
                isUnauthorized ||
                (useExperience && selectedExperienceId == null)
            )

    fun resolveDisplayName(
        experienceId: UUID,
        cachedSummaries: Map<UUID, ExperienceSummary>,
    ): String {
        val fromCreator = creatorExperiences.firstOrNull { it.experienceId == experienceId }?.name?.takeIf { it.isNotBlank() }
        if (fromCreator != null) return fromCreator
        val fromCache = cachedSummaries[experienceId]?.name?.takeIf { it.isNotBlank() }
        if (fromCache != null) return fromCache
        return experienceId.toString().take(8)
    }

    fun resolveSummary(
        experienceId: UUID,
        cachedSummaries: Map<UUID, ExperienceSummary>,
    ): ExperienceSummary? = cachedSummaries[experienceId]
        ?: creatorExperiences.firstOrNull { it.experienceId == experienceId }
}

fun hasScriptExperienceCapabilities(capabilities: Map<String, String>): Boolean = !capabilities["GetCreatorExperiences"].isNullOrBlank() &&
    !capabilities["GetMetadata"].isNullOrBlank()

/**
 * Loads creator Experiences and the current task script's Experience binding when editing an
 * in-world script on a grid advertising `GetCreatorExperiences` and `GetMetadata`.
 */
@Composable
fun rememberTaskScriptExperienceController(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    isConnected: Boolean,
): TaskScriptExperienceController {
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val agentExperiences by host.session.agentExperiences.collectAsStateWithLifecycle()
    val capsAvailable = objectId != null && hasScriptExperienceCapabilities(capabilities)
    var state by remember(objectId, itemId) { mutableStateOf(LslScriptExperienceState()) }
    var profileExperienceId by remember(objectId, itemId) { mutableStateOf<UUID?>(null) }
    // Localized fallback for metadata failures; raw exception text must
    // not reach the UI (UiErrorMapping guardrail).
    val metadataErrorFallback = stringResource(ViewerResourceBridge.stringResByName("core_error_generic", "Something went wrong. Please try again."))

    LaunchedEffect(capsAvailable) {
        if (!capsAvailable) {
            state = LslScriptExperienceState(capabilitiesAvailable = false)
            profileExperienceId = null
        } else if (!state.capabilitiesAvailable) {
            state = state.copy(capabilitiesAvailable = true)
        }
    }

    LaunchedEffect(objectId, itemId, capsAvailable, isConnected, state.retryNonce) {
        if (objectId == null || !capsAvailable || !isConnected) return@LaunchedEffect
        state = state.copy(
            capabilitiesAvailable = true,
            loading = true,
            metadataError = null,
        )
        val creatorResult = host.session.fetchCreatorExperiences()
        val creatorList = creatorResult.getOrDefault(emptyList())
        val authorizedSet = creatorList.mapTo(HashSet(creatorList.size)) { it.experienceId }

        val metadataResult = host.session.fetchTaskScriptExperience(objectId, itemId)
        val metadataErr = metadataResult.exceptionOrNull()
        if (metadataErr != null) {
            val detail = metadataErrorFallback
            state = state.copy(
                capabilitiesAvailable = true,
                loading = false,
                metadataLoaded = false,
                metadataError = detail,
                creatorExperiences = creatorList,
                stripExpanded = true,
            )
            return@LaunchedEffect
        }

        val boundId = metadataResult.getOrNull()
        val isBoundUnauthorized = boundId != null && boundId !in authorizedSet
        state = state.copy(
            capabilitiesAvailable = true,
            loading = false,
            metadataLoaded = true,
            metadataError = null,
            creatorExperiences = creatorList,
            initialExperienceId = boundId,
            useExperience = boundId != null,
            selectedExperienceId = boundId ?: creatorList.firstOrNull()?.experienceId,
            stripExpanded = state.stripExpanded || isBoundUnauthorized,
        )
    }

    return remember(state, profileExperienceId, agentExperiences.summaries) {
        TaskScriptExperienceController(
            state = state,
            cachedSummaries = agentExperiences.summaries,
            profileExperienceId = profileExperienceId,
            onToggleStrip = { state = state.copy(stripExpanded = !state.stripExpanded) },
            onToggleUseExperience = { enabled ->
                val nextSelected = if (enabled) {
                    state.selectedExperienceId ?: state.creatorExperiences.firstOrNull()?.experienceId
                } else {
                    state.selectedExperienceId
                }
                state = state.copy(
                    useExperience = enabled,
                    selectedExperienceId = nextSelected,
                )
            },
            onSelectExperience = { expId ->
                state = state.copy(
                    useExperience = true,
                    selectedExperienceId = expId,
                )
            },
            onRetryMetadata = {
                state = state.copy(retryNonce = state.retryNonce + 1)
            },
            onMarkSaved = { savedExperienceId ->
                state = state.copy(
                    initialExperienceId = savedExperienceId,
                    useExperience = savedExperienceId != null,
                    selectedExperienceId = savedExperienceId ?: state.creatorExperiences.firstOrNull()?.experienceId,
                )
            },
            onOpenProfile = { expId -> profileExperienceId = expId },
            onDismissProfile = { profileExperienceId = null },
        )
    }
}

class TaskScriptExperienceController(
    val state: LslScriptExperienceState,
    val cachedSummaries: Map<UUID, ExperienceSummary>,
    val profileExperienceId: UUID?,
    val onToggleStrip: () -> Unit,
    val onToggleUseExperience: (Boolean) -> Unit,
    val onSelectExperience: (UUID) -> Unit,
    val onRetryMetadata: () -> Unit,
    val onMarkSaved: (UUID?) -> Unit,
    val onOpenProfile: (UUID) -> Unit,
    val onDismissProfile: () -> Unit,
)

/**
 * Compact header chip placed alongside the Running toggle and target selector in
 * [LslScriptEditorDialog]. Displays `XP: <Name>` when bound and toggles the inline Experience strip.
 */
@Composable
fun LslExperienceHeaderChip(
    state: LslScriptExperienceState,
    cachedSummaries: Map<UUID, ExperienceSummary>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.capabilitiesAvailable) return
    val activeId = state.effectiveExperienceId
    val chipLabel = when {
        state.loading -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_chip_loading)

        state.metadataError != null -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_chip_error)

        activeId != null -> stringResource(
            FeatureWorldToolsR.string.world_lsl_script_editor_experience_chip_bound,
            state.resolveDisplayName(activeId, cachedSummaries),
        )

        else -> stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_chip_none)
    }
    val chipCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_chip_cd, chipLabel)
    val icon = if (state.metadataError != null || state.isUnauthorized) {
        LinkpointIcons.Status.Warning
    } else {
        LinkpointIcons.System.EffectsSparkle
    }
    ThemedChip(
        selected = state.stripExpanded || activeId != null,
        onClick = onClick,
        leadingIcon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        label = {
            Text(
                text = chipLabel,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { contentDescription = chipCd }
            .testTag("lsl_experience_chip"),
    )
}

/**
 * Collapsible inline Experience binding strip rendered below the editor toolbar for in-world
 * task scripts on grids supporting `GetCreatorExperiences` and `GetMetadata`.
 */
@Composable
fun LslExperienceBindingStrip(
    state: LslScriptExperienceState,
    cachedSummaries: Map<UUID, ExperienceSummary>,
    readOnly: Boolean,
    isConnected: Boolean,
    onToggleUseExperience: (Boolean) -> Unit,
    onSelectExperience: (UUID) -> Unit,
    onOpenProfile: (UUID) -> Unit,
    onRetryMetadata: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    var dropdownExpanded by remember { mutableStateOf(false) }

    val motion = rememberEffectiveLinkpointMotion()
    AnimatedVisibility(
        visible = state.capabilitiesAvailable && state.stripExpanded,
        enter = motion.expandEnterTransition(),
        exit = motion.shrinkExitTransition(),
    ) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .background(cs.surfaceContainerLow)
                .testTag("lsl_experience_binding_strip"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.screenPadding, vertical = densityTokens.rowVerticalPadding),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (state.metadataError != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lsl_experience_error_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = cs.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.world_lsl_script_editor_experience_metadata_error,
                                state.metadataError,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedButton(
                            onClick = onRetryMetadata,
                            enabled = isConnected && !state.loading,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lsl_experience_retry_button"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_retry))
                        }
                    }
                }

                val useExperienceCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_use_cd)
                val canToggleSwitch = !readOnly &&
                    isConnected &&
                    !state.loading &&
                    state.metadataError == null &&
                    (state.useExperience || state.creatorExperiences.isNotEmpty())
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_use_label),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedSwitch(
                        checked = state.useExperience,
                        onCheckedChange = onToggleUseExperience,
                        enabled = canToggleSwitch,
                        modifier = Modifier
                            .semantics { contentDescription = useExperienceCd }
                            .testTag("lsl_experience_use_switch"),
                    )
                }

                if (state.isUnauthorized && state.selectedExperienceId != null) {
                    val unauthorizedName = state.resolveDisplayName(state.selectedExperienceId, cachedSummaries)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("lsl_experience_unauthorized_banner"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = cs.error,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.world_lsl_script_editor_experience_unauthorized_warning,
                                unauthorizedName,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                val selectedId = state.selectedExperienceId
                val selectedLabel = if (selectedId != null) {
                    state.resolveDisplayName(selectedId, cachedSummaries)
                } else {
                    stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_select_placeholder)
                }
                val selectorCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_select_cd, selectedLabel)
                val profileCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_profile_cd, selectedLabel)
                val dropdownEnabled = !readOnly &&
                    isConnected &&
                    state.useExperience &&
                    state.metadataError == null &&
                    state.creatorExperiences.isNotEmpty()
                val profileEnabled = selectedId != null && state.useExperience

                val stackSelectorAndProfile = currentEffectiveFontScale() >= 1.5f
                if (stackSelectorAndProfile) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ExperienceDropdownSelector(
                            selectedId = selectedId,
                            selectedLabel = selectedLabel,
                            selectorCd = selectorCd,
                            dropdownEnabled = dropdownEnabled,
                            dropdownExpanded = dropdownExpanded,
                            onExpandedChange = { dropdownExpanded = it },
                            creatorExperiences = state.creatorExperiences,
                            cachedSummaries = cachedSummaries,
                            onSelectExperience = onSelectExperience,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ExperienceProfileButton(
                            profileCd = profileCd,
                            enabled = profileEnabled,
                            onClick = { if (selectedId != null) onOpenProfile(selectedId) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    ) {
                        ExperienceDropdownSelector(
                            selectedId = selectedId,
                            selectedLabel = selectedLabel,
                            selectorCd = selectorCd,
                            dropdownEnabled = dropdownEnabled,
                            dropdownExpanded = dropdownExpanded,
                            onExpandedChange = { dropdownExpanded = it },
                            creatorExperiences = state.creatorExperiences,
                            cachedSummaries = cachedSummaries,
                            onSelectExperience = onSelectExperience,
                            modifier = Modifier.weight(1f),
                        )
                        ExperienceProfileButton(
                            profileCd = profileCd,
                            enabled = profileEnabled,
                            onClick = { if (selectedId != null) onOpenProfile(selectedId) },
                        )
                    }
                }

                if (state.metadataLoaded && state.metadataError == null && state.creatorExperiences.isEmpty() && !state.useExperience) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_none_available),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("lsl_experience_none_available"),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }
    }
}

@Composable
private fun ExperienceDropdownSelector(
    selectedId: UUID?,
    selectedLabel: String,
    selectorCd: String,
    dropdownEnabled: Boolean,
    dropdownExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    creatorExperiences: List<ExperienceSummary>,
    cachedSummaries: Map<UUID, ExperienceSummary>,
    onSelectExperience: (UUID) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        ThemedButton(
            onClick = { onExpandedChange(true) },
            enabled = dropdownEnabled,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = selectorCd }
                .testTag("lsl_experience_selector"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = selectedLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = LinkpointIcons.Nav.ExpandMore,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        ThemedDropdownMenu(
            expanded = dropdownExpanded,
            onDismissRequest = { onExpandedChange(false) },
            modifier = Modifier.testTag("lsl_experience_menu"),
        ) {
            creatorExperiences.forEach { exp ->
                val label = exp.name.takeIf { it.isNotBlank() }
                    ?: cachedSummaries[exp.experienceId]?.name?.takeIf { it.isNotBlank() }
                    ?: exp.experienceId.toString().take(8)
                ThemedDropdownMenuItem(
                    text = {
                        Text(
                            text = label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    selected = exp.experienceId == selectedId,
                    onClick = {
                        onExpandedChange(false)
                        onSelectExperience(exp.experienceId)
                    },
                    modifier = Modifier.testTag("lsl_experience_option_${exp.experienceId}"),
                )
            }
        }
    }
}

@Composable
private fun ExperienceProfileButton(
    profileCd: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedButton(
        onClick = onClick,
        enabled = enabled,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { contentDescription = profileCd }
            .testTag("lsl_experience_profile_button"),
    ) {
        Icon(
            imageVector = LinkpointIcons.Action.OpenExternal,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.size(densityTokens.microSpacing))
        Text(
            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_experience_profile),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Modal bottom sheet presenting the existing [ExperienceDetailSheetContent] for a bound or
 * selected Experience opened from the LSL script editor's View Profile button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LslExperienceProfileSheet(
    host: ViewerHost,
    experienceId: UUID?,
    state: LslScriptExperienceState,
    onDismiss: () -> Unit,
) {
    if (experienceId == null) return
    val expState by host.session.agentExperiences.collectAsStateWithLifecycle()
    val connState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connState == ConnectionState.CONNECTED
    val coroutineScope = rememberCoroutineScope()
    var actionPending by remember(experienceId) { mutableStateOf(false) }

    LaunchedEffect(experienceId, isConnected) {
        if (isConnected && expState.summaries[experienceId] == null) {
            val _ = host.session.requestExperienceSummary(experienceId)
        }
    }

    val detailItem = remember(experienceId, expState.allowedIds, expState.summaries, state.creatorExperiences) {
        ExperienceDisplayItem(
            experienceId = experienceId,
            summary = state.resolveSummary(experienceId, expState.summaries),
            isAllowed = experienceId in expState.allowedIds,
        )
    }

    fun submitAction(action: AgentExperienceAction) {
        if (!isConnected || !expState.canManage || actionPending) return
        actionPending = true
        val _ = coroutineScope.launch {
            try {
                val res = host.session.updateAgentExperience(experienceId, action)
                if (res.isSuccess && action == AgentExperienceAction.FORGET) {
                    onDismiss()
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                actionPending = false
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(ViewerResourceBridge.stringResByName("experiences_detail_title", "Experience Details")),
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "experience_detail_close",
        closeContentDescription = stringResource(FeatureWorldToolsR.string.experiences_detail_close_cd),
        compactHeightScrollAdaptive = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        ExperienceDetailSheetContent(
            item = detailItem,
            actionsEnabled = isConnected && expState.canManage && !actionPending,
            onForget = { submitAction(AgentExperienceAction.FORGET) },
            onBlock = { submitAction(AgentExperienceAction.BLOCK) },
            onAllow = { submitAction(AgentExperienceAction.ALLOW) },
        )
    }
}

@Composable
fun ScriptTargetSelectorChip(
    scriptTarget: ScriptTarget,
    vmLabel: String,
    supportsSlua: Boolean,
    onSelectTarget: (ScriptTarget) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val targetSelectorCd = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_target_selector_cd, vmLabel)
    Box {
        ThemedChip(
            selected = scriptTarget == ScriptTarget.SLUA || scriptTarget == ScriptTarget.MONO,
            onClick = { expanded = true },
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(vmLabel)
                    Icon(
                        imageVector = LinkpointIcons.Nav.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            },
            modifier = Modifier
                .semantics { contentDescription = targetSelectorCd }
                .testTag("lsl_target_selector"),
        )
        ThemedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.testTag("lsl_target_menu"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_target_mono", "LSL (Mono)"))) },
                onClick = {
                    expanded = false
                    onSelectTarget(ScriptTarget.MONO)
                },
                selected = scriptTarget == ScriptTarget.MONO,
                modifier = Modifier.testTag("lsl_target_mono"),
            )
            ThemedDropdownMenuItem(
                text = { Text(stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_target_lsl2", "LSL (LSL2)"))) },
                onClick = {
                    expanded = false
                    onSelectTarget(ScriptTarget.LSL2)
                },
                selected = scriptTarget == ScriptTarget.LSL2,
                modifier = Modifier.testTag("lsl_target_lsl2"),
            )
            ThemedDropdownMenuItem(
                text = {
                    Column {
                        Text(stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_target_slua", "SLua (Luau)")))
                        if (!supportsSlua) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_slua_unavailable),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier.testTag("lsl_target_slua_unavailable"),
                            )
                        }
                    }
                },
                enabled = supportsSlua,
                selected = scriptTarget == ScriptTarget.SLUA,
                onClick = {
                    expanded = false
                    onSelectTarget(ScriptTarget.SLUA)
                },
                modifier = Modifier.testTag("lsl_target_slua"),
            )
        }
    }
}
