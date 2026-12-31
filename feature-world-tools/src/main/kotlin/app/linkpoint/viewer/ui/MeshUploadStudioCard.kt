package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.MeshLodLevelOption
import app.linkpoint.core.scene.MeshLodSourceMode
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshPhysicsDecompositionMode
import app.linkpoint.core.scene.MeshPhysicsShapeMode
import app.linkpoint.core.scene.MeshPhysicsSource
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.linkpointExpandableSemantics
import app.linkpoint.viewer.ui.components.linkpointFieldLabel
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlin.math.max
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Active tab inside the 3-tab mobile Mesh Upload Studio. */
enum class MeshUploadStudioTab {
    LOD,
    PHYSICS,
    OPTIONS,
}

/**
 * 3-tab mobile Mesh Upload Studio (`LOD` / `Physics` / `Options`) matching the approved Material 3
 * studio design and Firestorm / Second Life Viewer creator workflow.
 */
@Composable
fun MeshUploadStudioCard(
    isCollada: Boolean,
    rawByteSize: Int,
    stage: MeshConversionStage,
    colladaOptions: ColladaToGltfOptions,
    meshInspection: AssetInspection.Mesh?,
    meshUploadOptions: MeshUploadOptions,
    onColladaOptionsChanged: (ColladaToGltfOptions) -> Unit,
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit,
    onPickCustomLodFile: (MeshLodTier) -> Unit,
    onPickCustomPhysicsFile: () -> Unit,
    onRunConversion: () -> Unit,
    onExportGlb: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    var selectedTab by rememberSaveable { mutableStateOf(MeshUploadStudioTab.LOD) }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLowest,
        modifier = modifier
            .fillMaxWidth()
            .testTag("upload_mesh_lod_breakdown"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            // 3-Tab Segmented Control
            ThemedTabRow(
                selectedTabIndex = selectedTab.ordinal,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mesh_studio_tab_row"),
            ) {
                ThemedTab(
                    selected = selectedTab == MeshUploadStudioTab.LOD,
                    onClick = { selectedTab = MeshUploadStudioTab.LOD },
                    label = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_tab_lod),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_studio_tab_lod"),
                )
                ThemedTab(
                    selected = selectedTab == MeshUploadStudioTab.PHYSICS,
                    onClick = { selectedTab = MeshUploadStudioTab.PHYSICS },
                    label = stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_tab_physics", "Physics")),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_studio_tab_physics"),
                )
                ThemedTab(
                    selected = selectedTab == MeshUploadStudioTab.OPTIONS,
                    onClick = { selectedTab = MeshUploadStudioTab.OPTIONS },
                    label = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_tab_options),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mesh_studio_tab_options"),
                )
            }

            when (selectedTab) {
                MeshUploadStudioTab.LOD -> MeshLodTabContent(
                    meshInspection = meshInspection,
                    meshUploadOptions = meshUploadOptions,
                    onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                    onPickCustomLodFile = onPickCustomLodFile,
                )

                MeshUploadStudioTab.PHYSICS -> MeshPhysicsTabContent(
                    meshInspection = meshInspection,
                    meshUploadOptions = meshUploadOptions,
                    onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                    onPickCustomPhysicsFile = onPickCustomPhysicsFile,
                )

                MeshUploadStudioTab.OPTIONS -> MeshOptionsTabContent(
                    isCollada = isCollada,
                    rawByteSize = rawByteSize,
                    stage = stage,
                    colladaOptions = colladaOptions,
                    meshInspection = meshInspection,
                    meshUploadOptions = meshUploadOptions,
                    onColladaOptionsChanged = onColladaOptionsChanged,
                    onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                    onRunConversion = onRunConversion,
                    onExportGlb = onExportGlb,
                )
            }

            // Secondary Preview Strip (Summarizing Physics & Options)
            MeshStudioSummaryStrip(
                meshInspection = meshInspection,
                meshUploadOptions = meshUploadOptions,
            )
        }
    }
}

@Composable
private fun MeshLodTabContent(
    meshInspection: AssetInspection.Mesh?,
    meshUploadOptions: MeshUploadOptions,
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit,
    onPickCustomLodFile: (MeshLodTier) -> Unit,
) {
    val pkg = meshInspection?.lodPackage
    val highTris = pkg?.highTriangles ?: 0
    val tiers = listOf(
        MeshLodTier.HIGH to Triple(
            stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_high", "High")),
            pkg?.highTriangles ?: 0,
            pkg?.highVertices ?: 0,
        ),
        MeshLodTier.MEDIUM to Triple(
            stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_medium", "Medium")),
            pkg?.mediumTriangles ?: 0,
            pkg?.mediumVertices ?: 0,
        ),
        MeshLodTier.LOW to Triple(
            stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_low", "Low")),
            pkg?.lowTriangles ?: 0,
            pkg?.lowVertices ?: 0,
        ),
        MeshLodTier.LOWEST to Triple(
            stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_lowest", "Lowest")),
            pkg?.lowestTriangles ?: 0,
            pkg?.lowestVertices ?: 0,
        ),
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mesh_studio_panel_lod"),
    ) {
        tiers.forEachIndexed { idx, (tier, info) ->
            if (idx > 0) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }
            val (label, triCount, vertCount) = info
            val opt = meshUploadOptions.lodOption(tier)
            MeshLodTierRow(
                tier = tier,
                label = label,
                option = opt,
                currentTriangles = triCount,
                currentVertices = vertCount,
                maxTriangles = max(1, highTris),
                onOptionChanged = { updated ->
                    onMeshUploadOptionsChanged(meshUploadOptions.withLodOption(tier, updated))
                },
                onPickFile = { onPickCustomLodFile(tier) },
            )
        }
    }
}

@Composable
private fun MeshLodTierRow(
    tier: MeshLodTier,
    label: String,
    option: MeshLodLevelOption,
    currentTriangles: Int,
    currentVertices: Int,
    maxTriangles: Int,
    onOptionChanged: (MeshLodLevelOption) -> Unit,
    onPickFile: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    var menuExpanded by remember(tier) { mutableStateOf(false) }
    val tierTag = tier.name.lowercase()
    val availableModes = if (tier == MeshLodTier.HIGH) {
        listOf(MeshLodSourceMode.AUTO_GENERATE, MeshLodSourceMode.LOAD_FROM_FILE)
    } else {
        listOf(MeshLodSourceMode.AUTO_GENERATE, MeshLodSourceMode.USE_LOD_ABOVE, MeshLodSourceMode.LOAD_FROM_FILE)
    }

    val modeLabel = when (option.mode) {
        MeshLodSourceMode.AUTO_GENERATE -> if (tier == MeshLodTier.HIGH) {
            stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_source_file)
        } else {
            stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_auto_generate)
        }

        MeshLodSourceMode.USE_LOD_ABOVE -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_use_above)

        MeshLodSourceMode.LOAD_FROM_FILE -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_load_file)
    }

    val fontScale = currentEffectiveFontScale()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = density.compactSpacing)
            .testTag("mesh_lod_row_$tierTag"),
        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useCompactStack = !shouldUseExpandedInlineRow(maxWidth, fontScale)
            if (useCompactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    MeshLodTierHeader(
                        label = label,
                        currentVertices = currentVertices,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MeshLodSourceDropdown(
                        tier = tier,
                        tierTag = tierTag,
                        label = label,
                        modeLabel = modeLabel,
                        option = option,
                        availableModes = availableModes,
                        menuExpanded = menuExpanded,
                        onMenuExpandedChange = { menuExpanded = it },
                        onOptionChanged = onOptionChanged,
                        onPickFile = onPickFile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    MeshLodTrailingControl(
                        tier = tier,
                        tierTag = tierTag,
                        label = label,
                        option = option,
                        currentTriangles = currentTriangles,
                        maxTriangles = maxTriangles,
                        onOptionChanged = onOptionChanged,
                        onPickFile = onPickFile,
                        textAlign = TextAlign.Start,
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    MeshLodTierHeader(
                        label = label,
                        currentVertices = currentVertices,
                        modifier = Modifier.widthIn(min = 60.dp),
                    )
                    MeshLodSourceDropdown(
                        tier = tier,
                        tierTag = tierTag,
                        label = label,
                        modeLabel = modeLabel,
                        option = option,
                        availableModes = availableModes,
                        menuExpanded = menuExpanded,
                        onMenuExpandedChange = { menuExpanded = it },
                        onOptionChanged = onOptionChanged,
                        onPickFile = onPickFile,
                        modifier = Modifier.weight(1f),
                    )
                    MeshLodTrailingControl(
                        tier = tier,
                        tierTag = tierTag,
                        label = label,
                        option = option,
                        currentTriangles = currentTriangles,
                        maxTriangles = maxTriangles,
                        onOptionChanged = onOptionChanged,
                        onPickFile = onPickFile,
                        textAlign = TextAlign.End,
                    )
                }
            }
        }
    }
}

@Composable
private fun MeshLodTierHeader(
    label: String,
    currentVertices: Int,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurface,
            modifier = Modifier.linkpointHeading(),
        )
        if (currentVertices > 0) {
            Text(
                text = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_verts_count,
                    currentVertices,
                    currentVertices,
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MeshLodSourceDropdown(
    tier: MeshLodTier,
    tierTag: String,
    label: String,
    modeLabel: String,
    option: MeshLodLevelOption,
    availableModes: List<MeshLodSourceMode>,
    menuExpanded: Boolean,
    onMenuExpandedChange: (Boolean) -> Unit,
    onOptionChanged: (MeshLodLevelOption) -> Unit,
    onPickFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    Box(modifier = modifier) {
        ThemedClickableSurface(
            onClick = { onMenuExpandedChange(true) },
            role = ThemedSurfaceRole.TILE,
            color = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .linkpointFieldLabel("$label: $modeLabel")
                .linkpointExpandableSemantics(
                    expanded = menuExpanded,
                    role = Role.DropdownList,
                    mergeDescendants = true,
                )
                .testTag("mesh_lod_source_$tierTag"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.compactSpacing, vertical = density.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = modeLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronDown,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        ThemedDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { onMenuExpandedChange(false) },
        ) {
            availableModes.forEach { candidateMode ->
                val itemText = when (candidateMode) {
                    MeshLodSourceMode.AUTO_GENERATE -> if (tier == MeshLodTier.HIGH) {
                        stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_source_file)
                    } else {
                        stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_auto_generate)
                    }

                    MeshLodSourceMode.USE_LOD_ABOVE -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_use_above)

                    MeshLodSourceMode.LOAD_FROM_FILE -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_lod_load_file)
                }
                ThemedDropdownMenuItem(
                    text = { Text(itemText) },
                    selected = option.mode == candidateMode,
                    onClick = {
                        onMenuExpandedChange(false)
                        onOptionChanged(option.copy(mode = candidateMode))
                        if (candidateMode == MeshLodSourceMode.LOAD_FROM_FILE && option.customModel == null) {
                            onPickFile()
                        }
                    },
                    modifier = Modifier.testTag("mesh_lod_mode_${tierTag}_${candidateMode.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun MeshLodTrailingControl(
    tier: MeshLodTier,
    tierTag: String,
    label: String,
    option: MeshLodLevelOption,
    currentTriangles: Int,
    maxTriangles: Int,
    onOptionChanged: (MeshLodLevelOption) -> Unit,
    onPickFile: () -> Unit,
    textAlign: TextAlign,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    when {
        option.mode == MeshLodSourceMode.LOAD_FROM_FILE -> {
            val fileLabel = if (!option.customFileName.isNullOrBlank()) {
                val trisLabel = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_tris_count,
                    currentTriangles,
                    currentTriangles,
                )
                "${option.customFileName} · $trisLabel"
            } else {
                stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_pick_file)
            }
            ThemedClickableSurface(
                onClick = onPickFile,
                role = ThemedSurfaceRole.TILE,
                color = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                borderColor = cs.primary,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mesh_lod_file_$tierTag"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Row(
                    modifier = Modifier.padding(horizontal = density.compactSpacing, vertical = density.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.FolderOpen,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = fileLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = contentCs.primary,
                    )
                }
            }
        }

        option.mode == MeshLodSourceMode.AUTO_GENERATE && tier != MeshLodTier.HIGH -> {
            val effectiveTris = option.triangleLimit ?: currentTriangles.coerceAtLeast(1)
            val step = max(1, (maxTriangles / 10).coerceAtLeast(1))
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainerLow,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ThemedIconButton(
                        onClick = {
                            val nextLimit = (effectiveTris - step).coerceAtLeast(1)
                            onOptionChanged(option.copy(triangleLimit = nextLimit))
                        },
                        enabled = effectiveTris > 1,
                        modifier = Modifier.testTag("mesh_lod_dec_$tierTag"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Decrease,
                            contentDescription = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_decrease_tris, label),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = pluralStringResource(
                            FeatureWorldToolsR.plurals.commerce_upload_tris_count,
                            currentTriangles,
                            currentTriangles,
                        ),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = look.monoFontFamily,
                            fontFeatureSettings = "tnum",
                        ),
                        color = frostedCs.onSurface,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .widthIn(min = 64.dp)
                            .linkpointPoliteStatus()
                            .testTag("mesh_lod_tris_$tierTag"),
                    )
                    ThemedIconButton(
                        onClick = {
                            val nextLimit = (effectiveTris + step).coerceAtMost(maxTriangles)
                            onOptionChanged(option.copy(triangleLimit = nextLimit))
                        },
                        enabled = effectiveTris < maxTriangles,
                        modifier = Modifier.testTag("mesh_lod_inc_$tierTag"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_increase_tris, label),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }

        else -> {
            Text(
                text = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_tris_count,
                    currentTriangles,
                    currentTriangles,
                ),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = look.monoFontFamily,
                    fontFeatureSettings = "tnum",
                ),
                color = cs.onSurface,
                textAlign = textAlign,
                modifier = Modifier
                    .widthIn(min = 72.dp)
                    .linkpointPoliteStatus()
                    .testTag("mesh_lod_tris_$tierTag"),
            )
        }
    }
}

@Composable
private fun MeshPhysicsTabContent(
    meshInspection: AssetInspection.Mesh?,
    meshUploadOptions: MeshUploadOptions,
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit,
    onPickCustomPhysicsFile: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val fontScale = currentEffectiveFontScale()
    var sourceExpanded by remember { mutableStateOf(false) }

    val physicsSourceFieldLabel = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_source_label)
    val sourceLabel = physicsSourceLabel(meshUploadOptions.physicsSource)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mesh_studio_panel_physics"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        // Physics Source row
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useCompactStack = !shouldUseExpandedInlineRow(maxWidth, fontScale)
            if (useCompactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = physicsSourceFieldLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                        modifier = Modifier.linkpointHeading(),
                    )
                    MeshPhysicsSourceDropdown(
                        fieldLabel = physicsSourceFieldLabel,
                        sourceLabel = sourceLabel,
                        meshUploadOptions = meshUploadOptions,
                        sourceExpanded = sourceExpanded,
                        onSourceExpandedChange = { sourceExpanded = it },
                        onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                        onPickCustomPhysicsFile = onPickCustomPhysicsFile,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    Text(
                        text = physicsSourceFieldLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading(),
                    )
                    MeshPhysicsSourceDropdown(
                        fieldLabel = physicsSourceFieldLabel,
                        sourceLabel = sourceLabel,
                        meshUploadOptions = meshUploadOptions,
                        sourceExpanded = sourceExpanded,
                        onSourceExpandedChange = { sourceExpanded = it },
                        onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                        onPickCustomPhysicsFile = onPickCustomPhysicsFile,
                        modifier = Modifier.weight(1.2f),
                    )
                }
            }
        }

        if (meshUploadOptions.physicsSource == MeshPhysicsSource.CUSTOM_FILE) {
            ThemedButton(
                onClick = onPickCustomPhysicsFile,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("mesh_physics_file_btn"),
            ) {
                Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(
                    text = meshUploadOptions.customPhysicsFileName?.takeIf { it.isNotBlank() }
                        ?: stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_pick_file),
                )
            }
        }

        // Shape Mode selector
        Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_mode_label),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.linkpointHeading(),
            )
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
            ) {
                ThemedChip(
                    selected = meshUploadOptions.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH,
                    onClick = {
                        onMeshUploadOptionsChanged(
                            meshUploadOptions.copy(physicsShapeMode = MeshPhysicsShapeMode.TRIANGLE_MESH),
                        )
                    },
                    label = { Text(stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_mode_triangle)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { role = Role.RadioButton }
                        .testTag("mesh_physics_mode_triangle"),
                )
                ThemedChip(
                    selected = meshUploadOptions.physicsShapeMode == MeshPhysicsShapeMode.CONVEX_HULL,
                    onClick = {
                        onMeshUploadOptionsChanged(
                            meshUploadOptions.copy(physicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL),
                        )
                    },
                    label = { Text(stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_mode_convex)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { role = Role.RadioButton }
                        .testTag("mesh_physics_mode_convex"),
                )
            }
        }

        // Analyze / Simplify presets (for Convex Hull mode)
        if (meshUploadOptions.physicsShapeMode == MeshPhysicsShapeMode.CONVEX_HULL) {
            Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_decompose_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.linkpointHeading(),
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.compactSpacing,
                ) {
                    ThemedChip(
                        selected = meshUploadOptions.physicsDecompositionMode == MeshPhysicsDecompositionMode.SINGLE_HULL,
                        onClick = {
                            onMeshUploadOptionsChanged(
                                meshUploadOptions.copy(physicsDecompositionMode = MeshPhysicsDecompositionMode.SINGLE_HULL),
                            )
                        },
                        label = { Text(stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_single_hull)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { role = Role.RadioButton }
                            .testTag("mesh_physics_decomp_single"),
                    )
                    ThemedChip(
                        selected = meshUploadOptions.physicsDecompositionMode == MeshPhysicsDecompositionMode.BOUNDING_BOX,
                        onClick = {
                            onMeshUploadOptionsChanged(
                                meshUploadOptions.copy(physicsDecompositionMode = MeshPhysicsDecompositionMode.BOUNDING_BOX),
                            )
                        },
                        label = { Text(stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_bounding_box)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { role = Role.RadioButton }
                            .testTag("mesh_physics_decomp_bbox"),
                    )
                    ThemedChip(
                        selected = meshUploadOptions.physicsDecompositionMode == MeshPhysicsDecompositionMode.MULTI_HULL,
                        onClick = {
                            onMeshUploadOptionsChanged(
                                meshUploadOptions.copy(physicsDecompositionMode = MeshPhysicsDecompositionMode.MULTI_HULL),
                            )
                        },
                        label = { Text(stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_multi_hull)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { role = Role.RadioButton }
                            .testTag("mesh_physics_decomp_multi"),
                    )
                }
            }
        }

        // Live physics telemetry
        meshInspection?.lodPackage?.let { pkg ->
            val physicsTelemetryValue = if (pkg.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH) {
                val trisText = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_tris_count,
                    pkg.physicsTriangles,
                    pkg.physicsTriangles,
                )
                val vertsText = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_verts_count,
                    pkg.physicsHullVertices,
                    pkg.physicsHullVertices,
                )
                "$trisText · $vertsText"
            } else {
                val vertsText = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_verts_count,
                    pkg.physicsHullVertices,
                    pkg.physicsHullVertices,
                )
                val hullsText = pluralStringResource(
                    FeatureWorldToolsR.plurals.commerce_upload_convex_hulls_count,
                    pkg.physicsHullCount,
                    pkg.physicsHullCount,
                )
                "$vertsText · $hullsText"
            }
            Box(
                modifier = Modifier
                    .linkpointPoliteStatus(mergeDescendants = true)
                    .testTag("mesh_physics_telemetry_row"),
            ) {
                TelemetryStatRow(
                    label = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_telemetry_label),
                    value = physicsTelemetryValue,
                )
            }
        }
    }
}

@Composable
private fun MeshPhysicsSourceDropdown(
    fieldLabel: String,
    sourceLabel: String,
    meshUploadOptions: MeshUploadOptions,
    sourceExpanded: Boolean,
    onSourceExpandedChange: (Boolean) -> Unit,
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit,
    onPickCustomPhysicsFile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    Box(modifier = modifier) {
        ThemedClickableSurface(
            onClick = { onSourceExpandedChange(true) },
            role = ThemedSurfaceRole.TILE,
            color = cs.surfaceContainerLow,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .linkpointFieldLabel("$fieldLabel: $sourceLabel")
                .linkpointExpandableSemantics(
                    expanded = sourceExpanded,
                    role = Role.DropdownList,
                    mergeDescendants = true,
                )
                .testTag("mesh_physics_source_dropdown"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.compactSpacing, vertical = density.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = sourceLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronDown,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        ThemedDropdownMenu(
            expanded = sourceExpanded,
            onDismissRequest = { onSourceExpandedChange(false) },
        ) {
            MeshPhysicsSource.entries.forEach { src ->
                ThemedDropdownMenuItem(
                    text = { Text(physicsSourceLabel(src)) },
                    selected = meshUploadOptions.physicsSource == src,
                    onClick = {
                        onSourceExpandedChange(false)
                        onMeshUploadOptionsChanged(meshUploadOptions.copy(physicsSource = src))
                        if (src == MeshPhysicsSource.CUSTOM_FILE && meshUploadOptions.customPhysicsModel == null) {
                            onPickCustomPhysicsFile()
                        }
                    },
                    modifier = Modifier.testTag("mesh_physics_source_${src.name.lowercase()}"),
                )
            }
        }
    }
}

@Composable
private fun MeshOptionsTabContent(
    isCollada: Boolean,
    rawByteSize: Int,
    stage: MeshConversionStage,
    colladaOptions: ColladaToGltfOptions,
    meshInspection: AssetInspection.Mesh?,
    meshUploadOptions: MeshUploadOptions,
    onColladaOptionsChanged: (ColladaToGltfOptions) -> Unit,
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit,
    onRunConversion: () -> Unit,
    onExportGlb: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val fontScale = currentEffectiveFontScale()
    val scaleText = "${LocaleFormatters.formatDecimal(meshUploadOptions.scaleMultiplier.toDouble(), decimals = 2)}x"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mesh_studio_panel_options"),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        // Scale multiplier stepper
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val useCompactStack = !shouldUseExpandedInlineRow(maxWidth, fontScale)
            if (useCompactStack) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_scale_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                        modifier = Modifier.linkpointHeading(),
                    )
                    MeshScaleStepperControl(
                        scaleText = scaleText,
                        meshUploadOptions = meshUploadOptions,
                        onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_scale_title),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .linkpointHeading(),
                    )
                    MeshScaleStepperControl(
                        scaleText = scaleText,
                        meshUploadOptions = meshUploadOptions,
                        onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                    )
                }
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_include_textures_title),
            summary = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_include_textures_summary),
            checked = meshUploadOptions.includeTextures,
            onCheckedChange = { checked ->
                onMeshUploadOptionsChanged(meshUploadOptions.copy(includeTextures = checked))
            },
            modifier = Modifier.testTag("mesh_opt_include_textures_switch"),
        )

        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_include_skin_title),
            summary = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_include_skin_summary),
            checked = meshUploadOptions.includeSkinWeights,
            onCheckedChange = { checked ->
                onMeshUploadOptionsChanged(
                    meshUploadOptions.copy(
                        includeSkinWeights = checked,
                        includeJointPositions = if (checked) meshUploadOptions.includeJointPositions else false,
                    ),
                )
            },
            modifier = Modifier.testTag("mesh_opt_include_skin_weights_switch"),
        )

        ThemedSwitchRow(
            title = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_include_joints_title),
            summary = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_include_joints_summary),
            checked = meshUploadOptions.includeJointPositions,
            onCheckedChange = { checked ->
                onMeshUploadOptionsChanged(
                    meshUploadOptions.copy(
                        includeSkinWeights = if (checked) true else meshUploadOptions.includeSkinWeights,
                        includeJointPositions = checked,
                    ),
                )
            },
            modifier = Modifier.testTag("mesh_opt_include_joint_positions_switch"),
        )

        if (isCollada && rawByteSize > 0) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_upload_convert_z_up_title),
                summary = stringResource(FeatureWorldToolsR.string.world_upload_convert_z_up_summary),
                checked = colladaOptions.convertToYUp,
                onCheckedChange = { checked ->
                    onColladaOptionsChanged(colladaOptions.copy(convertToYUp = checked))
                },
                modifier = Modifier.testTag("collada_convert_yup_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.world_upload_normalize_unit_title),
                summary = stringResource(FeatureWorldToolsR.string.world_upload_normalize_unit_summary),
                checked = colladaOptions.applyUnitScale,
                onCheckedChange = { checked ->
                    onColladaOptionsChanged(colladaOptions.copy(applyUnitScale = checked))
                },
                modifier = Modifier.testTag("collada_unit_scale_switch"),
            )

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.compactSpacing,
                verticalSpacing = density.compactSpacing,
            ) {
                if (stage != MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION &&
                    stage != MeshConversionStage.CONVERSION_FAILED
                ) {
                    ThemedButton(
                        onClick = onRunConversion,
                        enabled = stage != MeshConversionStage.CONVERTING_COLLADA_TO_GLTF,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_reconvert_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.commerce_asset_upload_preview_c_re_convert_to_gltf))
                    }
                }
                if (meshInspection?.glbBytes != null) {
                    ThemedButton(
                        onClick = onExportGlb,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_save_glb_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.commerce_asset_upload_preview_c_save_glb))
                    }
                }
            }
        }
    }
}

@Composable
private fun MeshStudioSummaryStrip(
    meshInspection: AssetInspection.Mesh?,
    meshUploadOptions: MeshUploadOptions,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    val physicsModeText = if (meshUploadOptions.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH) {
        stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_mode_triangle)
    } else {
        when (meshUploadOptions.physicsDecompositionMode) {
            MeshPhysicsDecompositionMode.SINGLE_HULL -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_single_hull)
            MeshPhysicsDecompositionMode.BOUNDING_BOX -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_bounding_box)
            MeshPhysicsDecompositionMode.MULTI_HULL -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_multi_hull)
        }
    }
    val physicsSourceDetail = if (meshUploadOptions.physicsSource == MeshPhysicsSource.CUSTOM_FILE &&
        !meshUploadOptions.customPhysicsFileName.isNullOrBlank()
    ) {
        "$physicsModeText (${meshUploadOptions.customPhysicsFileName})"
    } else {
        val pkg = meshInspection?.lodPackage
        if (pkg != null && pkg.physicsShapeMode == MeshPhysicsShapeMode.TRIANGLE_MESH) {
            val tris = pluralStringResource(FeatureWorldToolsR.plurals.commerce_upload_tris_count, pkg.physicsTriangles, pkg.physicsTriangles)
            "$physicsModeText ($tris)"
        } else if (pkg != null) {
            val hulls = pluralStringResource(
                FeatureWorldToolsR.plurals.commerce_upload_convex_hulls_count,
                pkg.physicsHullCount,
                pkg.physicsHullCount,
            )
            "$physicsModeText ($hulls)"
        } else {
            physicsModeText
        }
    }

    val scaleStr = LocaleFormatters.formatDecimal(meshUploadOptions.scaleMultiplier.toDouble(), decimals = 1)
    val texturesStr = stringResource(
        if (meshUploadOptions.includeTextures) {
            FeatureWorldToolsR.string.commerce_upload_mesh_summary_textures_on
        } else {
            FeatureWorldToolsR.string.commerce_upload_mesh_summary_textures_off
        },
    )
    val rigStr = stringResource(
        if (meshUploadOptions.includeSkinWeights) {
            FeatureWorldToolsR.string.commerce_upload_mesh_summary_rigged
        } else {
            FeatureWorldToolsR.string.commerce_upload_mesh_summary_static
        },
    )

    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus(mergeDescendants = true)
            .testTag("mesh_studio_summary_strip"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.listSpacing, vertical = density.compactSpacing),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.Object,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_summary_physics, physicsSourceDetail),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = contentCs.onSurfaceVariant,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.SlidersHorizontal,
                    contentDescription = null,
                    tint = contentCs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_summary_options, scaleStr, texturesStr, rigStr),
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun MeshScaleStepperControl(
    scaleText: String,
    meshUploadOptions: MeshUploadOptions,
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(verticalAlignment = Alignment.CenterVertically) {
            ThemedIconButton(
                onClick = {
                    val next = (((meshUploadOptions.scaleMultiplier - 0.25f) * 4f).roundToInt() / 4f)
                        .coerceIn(0.25f, 10.0f)
                    onMeshUploadOptionsChanged(meshUploadOptions.copy(scaleMultiplier = next))
                },
                enabled = meshUploadOptions.scaleMultiplier > 0.25f,
                modifier = Modifier.testTag("mesh_opt_scale_dec"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Decrease,
                    contentDescription = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_scale_decrease),
                    modifier = Modifier.size(18.dp),
                )
            }
            Text(
                text = scaleText,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = look.monoFontFamily,
                    fontFeatureSettings = "tnum",
                ),
                color = contentCs.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .widthIn(min = 56.dp)
                    .linkpointPoliteStatus()
                    .testTag("mesh_opt_scale_value"),
            )
            ThemedIconButton(
                onClick = {
                    val next = (((meshUploadOptions.scaleMultiplier + 0.25f) * 4f).roundToInt() / 4f)
                        .coerceIn(0.25f, 10.0f)
                    onMeshUploadOptionsChanged(meshUploadOptions.copy(scaleMultiplier = next))
                },
                enabled = meshUploadOptions.scaleMultiplier < 10.0f,
                modifier = Modifier.testTag("mesh_opt_scale_inc"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_scale_increase),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun physicsSourceLabel(source: MeshPhysicsSource): String = when (source) {
    MeshPhysicsSource.HIGH -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_high", "High"))
    MeshPhysicsSource.MEDIUM -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_medium", "Medium"))
    MeshPhysicsSource.LOW -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_low", "Low"))
    MeshPhysicsSource.LOWEST -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_mesh_lod_lowest", "Lowest"))
    MeshPhysicsSource.CUSTOM_FILE -> stringResource(FeatureWorldToolsR.string.commerce_upload_mesh_physics_source_custom)
}
