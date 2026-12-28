package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PathfindingLinksetUseType
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus

@Composable
internal fun BuildStudioPathfindingLinksetCard(
    hasPathfindingCaps: Boolean,
    isConnected: Boolean,
    isRootObject: Boolean,
    canModifyObject: Boolean,
    canModifyNavMesh: Boolean,
    canEdit: Boolean,
    currentType: PathfindingLinksetUseType,
    onSelectType: (PathfindingLinksetUseType) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val currentLabel = pathfindingUseTypeLabel(currentType)

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("features_pathfinding_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_pathfinding))
            if (!hasPathfindingCaps) {
                Text(
                    text = stringResource(R.string.world_build_studio_features_pathfinding_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_pathfinding_unavailable_note"),
                )
            } else {
                Text(
                    text = stringResource(R.string.world_build_studio_features_pathfinding_current, currentLabel),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_pathfinding_current_type"),
                )
                if (!isRootObject) {
                    Text(
                        text = stringResource(R.string.world_build_studio_features_pathfinding_child_disabled),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("features_pathfinding_readonly_note"),
                    )
                } else if (!isConnected || !canModifyObject || !canModifyNavMesh) {
                    Text(
                        text = stringResource(R.string.world_build_studio_features_pathfinding_readonly),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("features_pathfinding_readonly_note"),
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                ) {
                    for (useType in PathfindingLinksetUseType.EDITABLE_ENTRIES) {
                        val isSelected = currentType == useType
                        ThemedChip(
                            selected = isSelected,
                            enabled = canEdit,
                            onClick = { onSelectType(useType) },
                            leadingIcon = if (isSelected) {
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
                            label = { Text(pathfindingUseTypeLabel(useType)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("features_pathfinding_type_${useType.name.lowercase()}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BuildStudioPhysicalMaterialSection(
    selectedMaterial: Int,
    canEdit: Boolean,
    onSelectMaterial: (Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val stoneLabel = stringResource(R.string.world_build_studio_features_physics_material_stone)
    val metalLabel = stringResource(R.string.world_build_studio_features_physics_material_metal)
    val glassLabel = stringResource(R.string.world_build_studio_features_physics_material_glass)
    val woodLabel = stringResource(R.string.world_build_studio_features_physics_material_wood)
    val fleshLabel = stringResource(R.string.world_build_studio_features_physics_material_flesh)
    val plasticLabel = stringResource(R.string.world_build_studio_features_physics_material_plastic)
    val rubberLabel = stringResource(R.string.world_build_studio_features_physics_material_rubber)
    val currentMaterialLabel = when (selectedMaterial) {
        PhysicalMaterial.STONE -> stoneLabel
        PhysicalMaterial.METAL -> metalLabel
        PhysicalMaterial.GLASS -> glassLabel
        PhysicalMaterial.WOOD -> woodLabel
        PhysicalMaterial.FLESH -> fleshLabel
        PhysicalMaterial.PLASTIC -> plasticLabel
        PhysicalMaterial.RUBBER -> rubberLabel
        else -> BuildStudioFeaturesLogic.UNKNOWN_VALUE
    }
    Text(
        text = stringResource(R.string.world_build_studio_features_physics_material),
        style = MaterialTheme.typography.labelMedium,
        color = cs.onSurface,
    )
    Text(
        text = stringResource(R.string.world_build_studio_features_physics_material_current, currentMaterialLabel),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier.testTag("features_physics_current_material"),
    )
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
    ) {
        val materials = listOf(
            Triple(PhysicalMaterial.STONE, stoneLabel, "features_physics_material_stone"),
            Triple(PhysicalMaterial.METAL, metalLabel, "features_physics_material_metal"),
            Triple(PhysicalMaterial.GLASS, glassLabel, "features_physics_material_glass"),
            Triple(PhysicalMaterial.WOOD, woodLabel, "features_physics_material_wood"),
            Triple(PhysicalMaterial.FLESH, fleshLabel, "features_physics_material_flesh"),
            Triple(PhysicalMaterial.PLASTIC, plasticLabel, "features_physics_material_plastic"),
            Triple(PhysicalMaterial.RUBBER, rubberLabel, "features_physics_material_rubber"),
        )
        for ((materialCode, label, tag) in materials) {
            val isSelected = selectedMaterial == materialCode
            ThemedChip(
                selected = isSelected,
                enabled = canEdit,
                onClick = { onSelectMaterial(materialCode) },
                leadingIcon = if (isSelected) {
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
                label = { Text(label) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag(tag),
            )
        }
    }
}

@Composable
internal fun BuildStudioReflectionProbeCard(
    probeEnabled: Boolean,
    probeIsBox: Boolean,
    probeUpdateMode: BuildStudioFeaturesLogic.ReflectionProbeUpdateMode,
    probeAmbiance: Float,
    probeNearClipText: String,
    probeClipError: Boolean,
    invalidNumberMsg: String,
    canEditProbe: Boolean,
    isMeshObject: Boolean,
    host: ViewerHost?,
    onToggleEnabled: (Boolean) -> Unit,
    onSelectBox: (Boolean) -> Unit,
    onSelectUpdateMode: (BuildStudioFeaturesLogic.ReflectionProbeUpdateMode) -> Unit,
    onAmbianceChange: (Float) -> Unit,
    onAmbianceCommit: () -> Unit,
    onNearClipChange: (String) -> Unit,
    onApplyNearClip: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("features_reflection_probe_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.world_build_studio_features_section_reflection_probe))
            ThemedSwitchRow(
                title = stringResource(R.string.world_build_studio_features_probe_enable),
                checked = probeEnabled,
                enabled = canEditProbe,
                onCheckedChange = onToggleEnabled,
                modifier = Modifier.testTag("features_reflection_probe_toggle"),
            )
            if (isMeshObject) {
                Text(
                    text = stringResource(R.string.world_build_studio_features_probe_mesh_disabled),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("features_reflection_probe_mesh_note"),
                )
            }
            if (probeEnabled) {
                Text(
                    text = stringResource(R.string.world_build_studio_features_probe_volume_type),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    val sphereLabel = stringResource(R.string.world_build_studio_features_probe_volume_sphere)
                    val boxLabel = stringResource(R.string.world_build_studio_features_probe_volume_box)
                    ThemedChip(
                        selected = !probeIsBox,
                        enabled = canEditProbe,
                        onClick = { onSelectBox(false) },
                        label = { Text(sphereLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_reflection_probe_volume_sphere"),
                    )
                    ThemedChip(
                        selected = probeIsBox,
                        enabled = canEditProbe,
                        onClick = { onSelectBox(true) },
                        label = { Text(boxLabel) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("features_reflection_probe_volume_box"),
                    )
                }

                Text(
                    text = stringResource(R.string.world_build_studio_features_probe_update_type),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    val updateModes = listOf(
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.STATIC,
                            stringResource(R.string.world_build_studio_features_probe_update_static),
                            "features_reflection_probe_update_static",
                        ),
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.DYNAMIC,
                            stringResource(R.string.world_build_studio_features_probe_update_dynamic),
                            "features_reflection_probe_update_dynamic",
                        ),
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.MIRROR,
                            stringResource(R.string.world_build_studio_features_probe_update_mirror),
                            "features_reflection_probe_update_mirror",
                        ),
                        Triple(
                            BuildStudioFeaturesLogic.ReflectionProbeUpdateMode.DYNAMIC_MIRROR,
                            stringResource(R.string.world_build_studio_features_probe_update_dynamic_mirror),
                            "features_reflection_probe_update_dynamic_mirror",
                        ),
                    )
                    for ((mode, label, tag) in updateModes) {
                        ThemedChip(
                            selected = probeUpdateMode == mode,
                            enabled = canEditProbe,
                            onClick = { onSelectUpdateMode(mode) },
                            label = { Text(label) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(tag),
                        )
                    }
                }

                ThemedLabeledSlider(
                    label = stringResource(R.string.world_build_studio_features_probe_ambiance),
                    value = probeAmbiance.coerceIn(
                        BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MIN_AMBIANCE,
                        BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MAX_AMBIANCE,
                    ),
                    onValueChange = onAmbianceChange,
                    valueRange = BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MIN_AMBIANCE..BuildStudioFeaturesLogic.REFLECTION_PROBE_UI_MAX_AMBIANCE,
                    enabled = canEditProbe,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    onValueChangeFinished = onAmbianceCommit,
                    modifier = Modifier.testTag("features_reflection_probe_ambiance"),
                )

                val nearClipLabel = stringResource(R.string.world_build_studio_features_probe_near_clip)
                val applyLabel = stringResource(R.string.world_build_studio_features_probe_apply)
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    if (rememberShouldUseExpandedInlineRow(containerWidth = maxWidth, minInlineWidth = 320.dp)) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ThemedTextField(
                                value = probeNearClipText,
                                onValueChange = onNearClipChange,
                                label = { Text(nearClipLabel) },
                                singleLine = true,
                                enabled = canEditProbe,
                                isError = probeClipError,
                                errorMessage = if (probeClipError) invalidNumberMsg else null,
                                supportingText = if (probeClipError) {
                                    { Text(invalidNumberMsg) }
                                } else {
                                    null
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                                    .testTag("features_reflection_probe_near_clip"),
                            )
                            ThemedButton(
                                enabled = canEditProbe,
                                onClick = onApplyNearClip,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("features_reflection_probe_apply"),
                            ) {
                                Text(
                                    text = applyLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ThemedTextField(
                                value = probeNearClipText,
                                onValueChange = onNearClipChange,
                                label = { Text(nearClipLabel) },
                                singleLine = true,
                                enabled = canEditProbe,
                                isError = probeClipError,
                                errorMessage = if (probeClipError) invalidNumberMsg else null,
                                supportingText = if (probeClipError) {
                                    { Text(invalidNumberMsg) }
                                } else {
                                    null
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                                    .testTag("features_reflection_probe_near_clip"),
                            )
                            ThemedButton(
                                enabled = canEditProbe,
                                onClick = onApplyNearClip,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("features_reflection_probe_apply"),
                            ) {
                                Text(
                                    text = applyLabel,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun BuildStudioPhysicsParamsSection(
    densityText: String,
    onDensityChange: (String) -> Unit,
    frictionText: String,
    onFrictionChange: (String) -> Unit,
    restitutionText: String,
    onRestitutionChange: (String) -> Unit,
    gravityMultText: String,
    onGravityMultChange: (String) -> Unit,
    canEdit: Boolean,
    physicsNumberError: Boolean,
    invalidNumberMsg: String,
    host: ViewerHost?,
    onCommitPhysics: () -> Unit,
) {
    FeaturesNumericFieldsRow(
        fields = listOf(
            FeaturesNumericFieldSpec(
                value = densityText,
                onValueChange = onDensityChange,
                label = stringResource(R.string.world_build_studio_features_physics_density),
                testTag = "features_physics_density",
            ),
            FeaturesNumericFieldSpec(
                value = frictionText,
                onValueChange = onFrictionChange,
                label = stringResource(R.string.world_build_studio_features_physics_friction),
                testTag = "features_physics_friction",
            ),
        ),
        wideBreakpoint = 320.dp,
        wideSpacing = 8.dp,
        enabled = canEdit,
        isError = physicsNumberError,
        errorMessage = if (physicsNumberError) invalidNumberMsg else null,
        host = host,
    )
    FeaturesNumericFieldsRow(
        fields = listOf(
            FeaturesNumericFieldSpec(
                value = restitutionText,
                onValueChange = onRestitutionChange,
                label = stringResource(R.string.world_build_studio_features_physics_restitution),
                testTag = "features_physics_restitution",
            ),
            FeaturesNumericFieldSpec(
                value = gravityMultText,
                onValueChange = onGravityMultChange,
                label = stringResource(R.string.world_build_studio_features_physics_gravity),
                testTag = "features_physics_gravity",
            ),
        ),
        wideBreakpoint = 320.dp,
        wideSpacing = 8.dp,
        enabled = canEdit,
        isError = physicsNumberError,
        errorMessage = if (physicsNumberError) invalidNumberMsg else null,
        host = host,
    )
    ThemedButton(
        enabled = canEdit,
        onClick = onCommitPhysics,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("features_physics_apply"),
    ) {
        Text(stringResource(R.string.world_build_studio_features_physics_apply))
    }
}

internal data class FeaturesNumericFieldSpec(
    val value: String,
    val onValueChange: (String) -> Unit,
    val label: String,
    val testTag: String,
)

@Composable
internal fun FeaturesNumericFieldsRow(
    fields: List<FeaturesNumericFieldSpec>,
    wideBreakpoint: Dp,
    wideSpacing: Dp,
    enabled: Boolean,
    isError: Boolean,
    errorMessage: String?,
    host: ViewerHost?,
) {
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        if (rememberShouldUseExpandedInlineRow(containerWidth = maxWidth, minInlineWidth = wideBreakpoint)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(wideSpacing),
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (field in fields) {
                    FeaturesNumericField(
                        field = field,
                        enabled = enabled,
                        isError = isError,
                        errorMessage = errorMessage,
                        host = host,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                modifier = Modifier.fillMaxWidth(),
            ) {
                for (field in fields) {
                    FeaturesNumericField(
                        field = field,
                        enabled = enabled,
                        isError = isError,
                        errorMessage = errorMessage,
                        host = host,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FeaturesNumericField(
    field: FeaturesNumericFieldSpec,
    enabled: Boolean,
    isError: Boolean,
    errorMessage: String?,
    host: ViewerHost?,
    modifier: Modifier = Modifier,
) {
    ThemedTextField(
        value = field.value,
        onValueChange = field.onValueChange,
        label = { Text(field.label) },
        singleLine = true,
        enabled = enabled,
        isError = isError,
        errorMessage = errorMessage,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier
            .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
            .testTag(field.testTag),
    )
}
