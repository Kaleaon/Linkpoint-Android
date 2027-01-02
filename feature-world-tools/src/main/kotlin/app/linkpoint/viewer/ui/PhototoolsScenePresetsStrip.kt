package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.viewer.UnifiedPresetApplyResult
import app.linkpoint.viewer.UnifiedPresetClampReason
import app.linkpoint.viewer.UnifiedPresetDomain
import app.linkpoint.viewer.UnifiedPresetSkipReason
import app.linkpoint.viewer.UnifiedVisualPreset
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSelectionActionBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Compact pinned Scene Presets strip rendered directly under the four-tab bar in
 * [PhototoolsDrawer], visible from Capture, Sky, Look, and Camera tabs.
 *
 * Provides one-tap full preset recall, an inline Save Scene composer with per-domain toggles
 * (Sky, Look, Quality, Camera), and an overflow menu for selective apply, overwrite, rename,
 * and delete.
 */
@Composable
fun PhototoolsScenePresetsStrip(
    host: ViewerHost,
    cameraRig: CameraRig?,
    onSyncCameraSliders: () -> Unit,
    onCameraChanged: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val presets by host.unifiedVisualPresets.collectAsStateWithLifecycle()
    val activePresetId by host.activeUnifiedPresetId.collectAsStateWithLifecycle()
    val lastApplyResult by host.lastUnifiedPresetApplyResult.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val scope = rememberCoroutineScope()

    var composerOpen by rememberSaveable { mutableStateOf(false) }
    var presetNameInput by rememberSaveable { mutableStateOf("") }
    var includeSky by rememberSaveable { mutableStateOf(true) }
    var includeLook by rememberSaveable { mutableStateOf(true) }
    var includeQuality by rememberSaveable { mutableStateOf(true) }
    var includeCamera by rememberSaveable(cameraRig != null) { mutableStateOf(cameraRig != null) }

    var menuPresetId by remember { mutableStateOf<String?>(null) }
    var selectiveApplyPreset by remember { mutableStateOf<UnifiedVisualPreset?>(null) }
    var selectiveSky by remember { mutableStateOf(true) }
    var selectiveLook by remember { mutableStateOf(true) }
    var selectiveQuality by remember { mutableStateOf(true) }
    var selectiveCamera by remember { mutableStateOf(false) }

    var renamingPreset by remember { mutableStateOf<UnifiedVisualPreset?>(null) }
    var renameInput by remember { mutableStateOf("") }

    fun launchApply(
        preset: UnifiedVisualPreset,
        domains: Set<UnifiedPresetDomain>,
    ) {
        scope.launch {
            val result = host.applyUnifiedVisualPreset(
                preset = preset,
                domains = domains,
                cameraRig = cameraRig,
                onCameraChanged = onCameraChanged,
            )
            if (UnifiedPresetDomain.CAMERA in result.appliedDomains) {
                onSyncCameraSliders()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("phototools_scene_presets_strip"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        // Row 1: Horizontal preset chips + trailing "+ Save" button
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            if (presets.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_empty),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("phototools_scene_presets_empty"),
                )
            } else {
                LazyRow(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("phototools_scene_presets_list"),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    contentPadding = PaddingValues(end = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(presets, key = { it.id }) { preset ->
                        val isActive = preset.id == activePresetId
                        Box {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            ) {
                                ThemedChip(
                                    label = preset.name,
                                    selected = isActive,
                                    accent = cs.secondary,
                                    onClick = {
                                        selectiveApplyPreset = null
                                        renamingPreset = null
                                        launchApply(preset, preset.includedDomains)
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("phototools_scene_preset_chip_${preset.id}"),
                                )
                                ThemedEntityIconButton(
                                    actionLabel = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_menu_cd, preset.name),
                                    entityName = preset.name,
                                    icon = LinkpointIcons.Action.MoreVertical,
                                    iconSize = 18.dp,
                                    onClick = { menuPresetId = preset.id },
                                    modifier = Modifier.testTag("phototools_scene_preset_menu_${preset.id}"),
                                )
                            }
                            ThemedDropdownMenu(
                                expanded = menuPresetId == preset.id,
                                onDismissRequest = { menuPresetId = null },
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_selective_apply)) },
                                    onClick = {
                                        menuPresetId = null
                                        composerOpen = false
                                        renamingPreset = null
                                        selectiveApplyPreset = preset
                                        selectiveSky = preset.sky != null
                                        selectiveLook = preset.look != null
                                        selectiveQuality = preset.quality != null
                                        selectiveCamera = preset.camera != null && cameraRig != null
                                    },
                                    modifier = Modifier.testTag("phototools_scene_preset_action_selective_${preset.id}"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_overwrite)) },
                                    onClick = {
                                        menuPresetId = null
                                        val domainsToSave = preset.includedDomains.filterTo(LinkedHashSet()) { domain ->
                                            domain != UnifiedPresetDomain.CAMERA || cameraRig != null
                                        }.ifEmpty {
                                            setOf(
                                                UnifiedPresetDomain.SKY,
                                                UnifiedPresetDomain.LOOK,
                                                UnifiedPresetDomain.QUALITY,
                                            )
                                        }
                                        val _ = host.overwriteUnifiedVisualPreset(
                                            id = preset.id,
                                            includeDomains = domainsToSave,
                                            cameraRig = cameraRig,
                                        )
                                    },
                                    modifier = Modifier.testTag("phototools_scene_preset_action_overwrite_${preset.id}"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_rename)) },
                                    onClick = {
                                        menuPresetId = null
                                        composerOpen = false
                                        selectiveApplyPreset = null
                                        renamingPreset = preset
                                        renameInput = preset.name
                                    },
                                    modifier = Modifier.testTag("phototools_scene_preset_action_rename_${preset.id}"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_delete)) },
                                    onClick = {
                                        menuPresetId = null
                                        if (selectiveApplyPreset?.id == preset.id) selectiveApplyPreset = null
                                        if (renamingPreset?.id == preset.id) renamingPreset = null
                                        host.deleteUnifiedVisualPreset(preset.id)
                                    },
                                    modifier = Modifier.testTag("phototools_scene_preset_action_delete_${preset.id}"),
                                )
                            }
                        }
                    }
                }
            }

            ThemedChip(
                label = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_save_button),
                selected = composerOpen,
                accent = cs.primary,
                onClick = {
                    composerOpen = !composerOpen
                    if (composerOpen) {
                        selectiveApplyPreset = null
                        renamingPreset = null
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("phototools_scene_preset_save_toggle"),
            )
        }

        // Inline Save Scene composer card (matches approved Stitch design)
        if (composerOpen) {
            val selectedDomains = buildSet {
                if (includeSky) add(UnifiedPresetDomain.SKY)
                if (includeLook) add(UnifiedPresetDomain.LOOK)
                if (includeQuality) add(UnifiedPresetDomain.QUALITY)
                if (includeCamera && cameraRig != null) add(UnifiedPresetDomain.CAMERA)
            }
            val canSave = UnifiedVisualPreset.sanitizeName(presetNameInput).isNotEmpty() && selectedDomains.isNotEmpty()
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("phototools_scene_preset_composer"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        ThemedTextField(
                            value = presetNameInput,
                            onValueChange = { presetNameInput = it.take(UnifiedVisualPreset.MAX_NAME_LENGTH) },
                            accessibilityLabel = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_name_placeholder),
                            placeholder = { Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_name_placeholder)) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .worldTextInputFocus(host.worldInput)
                                .testTag("phototools_scene_preset_name_input"),
                        )
                        ThemedButton(
                            onClick = {
                                val saved = host.saveUnifiedVisualPreset(
                                    name = presetNameInput,
                                    includeDomains = selectedDomains,
                                    cameraRig = cameraRig,
                                )
                                if (saved != null) {
                                    presetNameInput = ""
                                    composerOpen = false
                                }
                            },
                            enabled = canSave,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("phototools_scene_preset_save_confirm"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_save))
                        }
                    }
                    SceneDomainToggleRow(
                        skyChecked = includeSky,
                        onSkyToggle = { includeSky = !includeSky },
                        lookChecked = includeLook,
                        onLookToggle = { includeLook = !includeLook },
                        qualityChecked = includeQuality,
                        onQualityToggle = { includeQuality = !includeQuality },
                        cameraChecked = includeCamera && cameraRig != null,
                        cameraEnabled = cameraRig != null,
                        onCameraToggle = { includeCamera = !includeCamera },
                        tagPrefix = "phototools_scene_include",
                    )
                }
            }
        }

        // Inline Selective Apply card
        selectiveApplyPreset?.let { target ->
            val chosen = buildSet {
                if (selectiveSky && target.sky != null) add(UnifiedPresetDomain.SKY)
                if (selectiveLook && target.look != null) add(UnifiedPresetDomain.LOOK)
                if (selectiveQuality && target.quality != null) add(UnifiedPresetDomain.QUALITY)
                if (selectiveCamera && target.camera != null && cameraRig != null) add(UnifiedPresetDomain.CAMERA)
            }
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("phototools_scene_selective_apply_card"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(density.cardPadding),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = target.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    SceneDomainToggleRow(
                        skyChecked = selectiveSky && target.sky != null,
                        skyEnabled = target.sky != null,
                        onSkyToggle = { selectiveSky = !selectiveSky },
                        lookChecked = selectiveLook && target.look != null,
                        lookEnabled = target.look != null,
                        onLookToggle = { selectiveLook = !selectiveLook },
                        qualityChecked = selectiveQuality && target.quality != null,
                        qualityEnabled = target.quality != null,
                        onQualityToggle = { selectiveQuality = !selectiveQuality },
                        cameraChecked = selectiveCamera && target.camera != null && cameraRig != null,
                        cameraEnabled = target.camera != null && cameraRig != null,
                        onCameraToggle = { selectiveCamera = !selectiveCamera },
                        tagPrefix = "phototools_scene_selective",
                    )
                    ThemedFlowActionRow(
                        horizontalSpacing = look.densityTokens.compactSpacing,
                        verticalSpacing = look.densityTokens.compactSpacing,
                    ) {
                        ThemedButton(
                            onClick = { selectiveApplyPreset = null },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_cancel))
                        }
                        ThemedButton(
                            onClick = {
                                launchApply(target, chosen)
                                selectiveApplyPreset = null
                            },
                            enabled = chosen.isNotEmpty(),
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("phototools_scene_selective_apply_confirm"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_apply_selected))
                        }
                    }
                }
            }
        }

        // Inline Rename card
        renamingPreset?.let { target ->
            ThemedSelectionActionBar(
                role = ThemedSurfaceRole.CARD,
                singleRowMinWidth = 420.dp,
                contentPadding = PaddingValues(density.cardPadding),
                horizontalSpacing = look.densityTokens.compactSpacing,
                verticalSpacing = look.densityTokens.compactSpacing,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("phototools_scene_rename_card"),
                summary = {
                    ThemedTextField(
                        value = renameInput,
                        onValueChange = { renameInput = it.take(UnifiedVisualPreset.MAX_NAME_LENGTH) },
                        accessibilityLabel = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_name_placeholder),
                        placeholder = { Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_name_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("phototools_scene_rename_input"),
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = {
                            if (host.renameUnifiedVisualPreset(target.id, renameInput)) {
                                renamingPreset = null
                            }
                        },
                        enabled = UnifiedVisualPreset.sanitizeName(renameInput).isNotEmpty(),
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("phototools_scene_rename_confirm"),
                    ) {
                        Text(stringResource(FeatureWorldToolsR.string.phototools_scene_preset_rename_save))
                    }
                    ThemedIconButton(
                        onClick = { renamingPreset = null },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_cancel),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                },
            )
        }

        // Inline notice when any domain was clamped or skipped (constrained tier, battery saver, thermal, RLVa, etc.)
        lastApplyResult?.takeIf { it.hasNotices }?.let { result ->
            val noticeText = formatUnifiedPresetNotice(result)
            ThemedInlineStatusBanner(
                message = noticeText,
                tone = StatusBadgeTone.NEUTRAL,
                icon = LinkpointIcons.Status.Info,
                textStyle = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag("phototools_scene_preset_notice"),
                trailingAction = {
                    ThemedIconButton(
                        onClick = { host.clearUnifiedPresetNotice() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("phototools_scene_preset_notice_dismiss"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_dismiss_notice_cd),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun SceneDomainToggleRow(
    skyChecked: Boolean,
    onSkyToggle: () -> Unit,
    lookChecked: Boolean,
    onLookToggle: () -> Unit,
    qualityChecked: Boolean,
    onQualityToggle: () -> Unit,
    cameraChecked: Boolean,
    onCameraToggle: () -> Unit,
    tagPrefix: String,
    skyEnabled: Boolean = true,
    lookEnabled: Boolean = true,
    qualityEnabled: Boolean = true,
    cameraEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val compactSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    ThemedFlowActionRow(
        horizontalSpacing = compactSpacing,
        verticalSpacing = compactSpacing,
    ) {
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_sky),
            selected = skyChecked,
            enabled = skyEnabled,
            accent = cs.primary,
            onClick = onSkyToggle,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("${tagPrefix}_sky"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_look),
            selected = lookChecked,
            enabled = lookEnabled,
            accent = cs.primary,
            onClick = onLookToggle,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("${tagPrefix}_look"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_quality),
            selected = qualityChecked,
            enabled = qualityEnabled,
            accent = cs.primary,
            onClick = onQualityToggle,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("${tagPrefix}_quality"),
        )
        ThemedChip(
            label = stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_camera),
            selected = cameraChecked,
            enabled = cameraEnabled,
            accent = cs.primary,
            onClick = onCameraToggle,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("${tagPrefix}_camera"),
        )
    }
}

@Composable
private fun unifiedPresetDomainLabel(domain: UnifiedPresetDomain): String = when (domain) {
    UnifiedPresetDomain.SKY -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_sky)
    UnifiedPresetDomain.LOOK -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_look)
    UnifiedPresetDomain.QUALITY -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_quality)
    UnifiedPresetDomain.CAMERA -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_domain_camera)
}

@Composable
private fun formatUnifiedPresetNotice(result: UnifiedPresetApplyResult): String {
    val clampedSummary = result.clampedDomains.entries.map { (domain, reason) ->
        val domainLabel = unifiedPresetDomainLabel(domain)
        val reasonLabel = when (reason) {
            UnifiedPresetClampReason.BATTERY_SAVER -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_battery)
            UnifiedPresetClampReason.THERMAL_THROTTLING -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_thermal)
            UnifiedPresetClampReason.THERMAL_PRE_THROTTLE -> stringResource(ViewerResourceBridge.stringResByName("phototools_scene_preset_skip_thermal_pre_throttle"))
            UnifiedPresetClampReason.CONSTRAINED_TIER -> stringResource(ViewerResourceBridge.stringResByName("phototools_scene_preset_skip_constrained_tier"))
            UnifiedPresetClampReason.GLES_UNSUPPORTED -> stringResource(ViewerResourceBridge.stringResByName("phototools_scene_preset_skip_gles"))
        }
        "$domainLabel ($reasonLabel)"
    }.joinToString(", ")
    val skippedSummary = result.skippedDomains.entries.map { (domain, reason) ->
        val domainLabel = unifiedPresetDomainLabel(domain)
        val reasonLabel = when (reason) {
            UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_rlva)
            UnifiedPresetSkipReason.INVENTORY_ASSET_UNAVAILABLE -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_inventory)
            UnifiedPresetSkipReason.CAMERA_RIG_UNAVAILABLE -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_camera_unavailable)
            UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_battery)
            UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_thermal)
            UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE -> stringResource(ViewerResourceBridge.stringResByName("phototools_scene_preset_skip_thermal_pre_throttle"))
            UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER -> stringResource(ViewerResourceBridge.stringResByName("phototools_scene_preset_skip_constrained_tier"))
            UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_gles2)
            UnifiedPresetSkipReason.POSTFX_GOVERNOR_CONSERVE -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_governor_conserve)
            UnifiedPresetSkipReason.DOMAIN_NOT_IN_PRESET -> stringResource(FeatureWorldToolsR.string.phototools_scene_preset_skip_not_saved)
        }
        "$domainLabel ($reasonLabel)"
    }.joinToString(", ")
    return when {
        clampedSummary.isNotEmpty() && skippedSummary.isNotEmpty() -> stringResource(
            ViewerResourceBridge.stringResByName("phototools_scene_preset_notice_applied_with_clamps_and_skips"),
            result.presetName,
            clampedSummary,
            skippedSummary,
        )

        clampedSummary.isNotEmpty() -> stringResource(
            ViewerResourceBridge.stringResByName("phototools_scene_preset_notice_applied_with_clamps"),
            result.presetName,
            clampedSummary,
        )

        result.appliedDomains.isEmpty() -> stringResource(
            FeatureWorldToolsR.string.phototools_scene_preset_notice_only_skips,
            result.presetName,
            skippedSummary,
        )

        else -> stringResource(
            FeatureWorldToolsR.string.phototools_scene_preset_notice_applied_with_skips,
            result.presetName,
            skippedSummary,
        )
    }
}
