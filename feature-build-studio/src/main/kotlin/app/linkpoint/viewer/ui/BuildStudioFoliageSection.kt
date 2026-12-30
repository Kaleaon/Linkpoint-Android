package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.FoliageCanopyStyle
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.PCode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedExposedDropdownMenuBox
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource

/**
 * Session-scoped selection state for the inline Linden Foliage rezzer in [BuildStudioCreateTab].
 * Remembers the active foliage mode (`Tree` vs `Grass`) and the last selected species for each
 * mode (`null` represents `Random`) across tab switches within a Build Studio session.
 */
@Stable
class FoliageRezzerSelectionState(
    initialIsGrassMode: Boolean = false,
    initialTreeSpeciesId: Int? = DEFAULT_SELECTED_TREE_SPECIES_ID,
    initialGrassSpeciesId: Int? = DEFAULT_SELECTED_GRASS_SPECIES_ID,
) {
    var isGrassMode: Boolean by mutableStateOf(initialIsGrassMode)
    var selectedTreeSpeciesId: Int? by mutableStateOf(initialTreeSpeciesId)
    var selectedGrassSpeciesId: Int? by mutableStateOf(initialGrassSpeciesId)

    val activePcode: Int
        get() = if (isGrassMode) PCode.GRASS else PCode.TREE

    val activeSpeciesId: Int?
        get() = if (isGrassMode) selectedGrassSpeciesId else selectedTreeSpeciesId

    fun selectSpecies(speciesId: Int?) {
        if (isGrassMode) {
            selectedGrassSpeciesId = speciesId
        } else {
            selectedTreeSpeciesId = speciesId
        }
    }

    companion object {
        /** Default to Oak (`1`) to match the approved Build Studio Create tab design. */
        const val DEFAULT_SELECTED_TREE_SPECIES_ID: Int = 1

        /** Default to Grass 0 (`0`). */
        const val DEFAULT_SELECTED_GRASS_SPECIES_ID: Int = FoliageMeshGenerator.DEFAULT_GRASS_SPECIES_ID
    }
}

@StringRes
fun FoliageCanopyStyle.labelRes(): Int = when (this) {
    FoliageCanopyStyle.CONIFER -> ViewerResourceBridge.stringResByName("world_build_studio_shape_foliage_canopy_conifer", "Conifer")
    FoliageCanopyStyle.DECIDUOUS -> ViewerResourceBridge.stringResByName("world_build_studio_shape_foliage_canopy_deciduous", "Deciduous")
    FoliageCanopyStyle.PALM -> ViewerResourceBridge.stringResByName("world_build_studio_shape_foliage_canopy_palm", "Palm")
    FoliageCanopyStyle.BUSH -> ViewerResourceBridge.stringResByName("world_build_studio_shape_foliage_canopy_bush", "Bush")
    FoliageCanopyStyle.AQUATIC -> ViewerResourceBridge.stringResByName("world_build_studio_shape_foliage_canopy_aquatic", "Aquatic")
}

@StringRes
fun foliageTreeSpeciesLabelRes(speciesId: Int): Int {
    val spec = FoliageMeshGenerator.treeSpecies(speciesId)
    return ViewerResourceBridge.stringResByName(
        name = "world_build_foliage_tree_species_${spec.speciesId}",
        fallbackText = spec.name,
    )
}

@StringRes
fun foliageGrassSpeciesLabelRes(speciesId: Int): Int {
    val spec = FoliageMeshGenerator.grassSpecies(speciesId)
    return ViewerResourceBridge.stringResByName(
        name = "world_build_foliage_grass_species_${spec.speciesId}",
        fallbackText = spec.name,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildStudioFoliageSection(
    backend: BuildMutationBackend,
    canRez: Boolean,
    selection: FoliageRezzerSelectionState,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    val density = LocalLinkpointLook.current.densityTokens
    var speciesMenuExpanded by remember { mutableStateOf(false) }

    val isGrass = selection.isGrassMode
    val activeSpeciesId = selection.activeSpeciesId
    val randomLabel = viewerStringResource("world_build_foliage_species_random", "Random")
    val selectedSpeciesLabel = when {
        activeSpeciesId == null -> randomLabel
        isGrass -> stringResource(foliageGrassSpeciesLabelRes(activeSpeciesId))
        else -> stringResource(foliageTreeSpeciesLabelRes(activeSpeciesId))
    }
    val treeSpeciesList = remember {
        FoliageMeshGenerator.TREE_SPECIES_CATALOG.values.sortedBy { it.speciesId }
    }
    val grassSpeciesList = remember {
        FoliageMeshGenerator.GRASS_SPECIES_CATALOG.values.sortedBy { it.speciesId }
    }

    fun emitFoliageStatus(isGrassTarget: Boolean, speciesId: Int?) {
        val message = when {
            speciesId == null && isGrassTarget -> resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_rezzed_random_grass", "Rezzed random grass"))

            speciesId == null -> resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_status_rezzed_random_tree", "Rezzed random tree"))

            isGrassTarget -> resources.getString(
                ViewerResourceBridge.stringResByName("world_build_studio_status_rezzed_foliage", "Rezzed %1\$s"),
                resources.getString(foliageGrassSpeciesLabelRes(speciesId)),
            )

            else -> resources.getString(
                ViewerResourceBridge.stringResByName("world_build_studio_status_rezzed_foliage", "Rezzed %1\$s"),
                resources.getString(foliageTreeSpeciesLabelRes(speciesId)),
            )
        }
        onStatus(message, false)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_foliage_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSectionTitle(viewerStringResource("world_build_section_linden_foliage", "Linden Foliage (2m Ahead)"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                ThemedChip(
                    selected = !isGrass,
                    onClick = {
                        selection.isGrassMode = false
                        speciesMenuExpanded = false
                    },
                    label = { Text(viewerStringResource("world_build_foliage_tree", "Tree")) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_foliage_mode_tree"),
                )
                ThemedChip(
                    selected = isGrass,
                    onClick = {
                        selection.isGrassMode = true
                        speciesMenuExpanded = false
                    },
                    label = { Text(viewerStringResource("world_build_foliage_grass", "Grass")) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_foliage_mode_grass"),
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedExposedDropdownMenuBox(
                    expanded = speciesMenuExpanded,
                    onExpandedChange = { speciesMenuExpanded = it },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedTextField(
                        value = selectedSpeciesLabel,
                        onValueChange = {},
                        readOnly = true,
                        singleLine = true,
                        label = { Text(viewerStringResource("world_build_foliage_species_label", "Species")) },
                        accessibilityLabel = viewerStringResource("world_build_foliage_species_label", "Species"),
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = speciesMenuExpanded) },
                        modifier = Modifier
                            .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_foliage_species_dropdown"),
                    )
                    ThemedExposedDropdownMenu(
                        expanded = speciesMenuExpanded,
                        onDismissRequest = { speciesMenuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(randomLabel) },
                            onClick = {
                                selection.selectSpecies(null)
                                speciesMenuExpanded = false
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_foliage_species_option_random"),
                        )
                        if (isGrass) {
                            for (spec in grassSpeciesList) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(foliageGrassSpeciesLabelRes(spec.speciesId))) },
                                    onClick = {
                                        selection.selectSpecies(spec.speciesId)
                                        speciesMenuExpanded = false
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("build_foliage_species_option_${spec.speciesId}"),
                                )
                            }
                        } else {
                            for (spec in treeSpeciesList) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(foliageTreeSpeciesLabelRes(spec.speciesId))) },
                                    onClick = {
                                        selection.selectSpecies(spec.speciesId)
                                        speciesMenuExpanded = false
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("build_foliage_species_option_${spec.speciesId}"),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(
                        if (isGrass) {
                            ViewerResourceBridge.stringResByName("world_build_foliage_grass_catalog_hint", "6 grass species or Random")
                        } else {
                            ViewerResourceBridge.stringResByName("world_build_foliage_tree_catalog_hint", "21 tree species or Random")
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = density.compactSpacing)
                        .testTag("build_foliage_catalog_hint"),
                )
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                ThemedButton(
                    enabled = canRez,
                    variant = ThemedButtonVariant.TONAL,
                    onClick = {
                        if (
                            backend.rezFoliage(
                                pcode = selection.activePcode,
                                speciesId = activeSpeciesId,
                                onError = { onStatus(it, true) },
                            )
                        ) {
                            emitFoliageStatus(isGrassTarget = isGrass, speciesId = activeSpeciesId)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(if (isGrass) "build_rez_grass" else "build_rez_tree"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(
                            if (isGrass) {
                                ViewerResourceBridge.stringResByName("world_build_foliage_rez_grass", "Rez Grass (%1\$s)")
                            } else {
                                ViewerResourceBridge.stringResByName("world_build_foliage_rez_tree", "Rez Tree (%1\$s)")
                            },
                            selectedSpeciesLabel,
                        ),
                        modifier = Modifier.padding(start = density.compactSpacing),
                    )
                }
                ThemedButton(
                    enabled = canRez,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = {
                        if (
                            backend.rezFoliage(
                                pcode = selection.activePcode,
                                speciesId = null,
                                onError = { onStatus(it, true) },
                            )
                        ) {
                            emitFoliageStatus(isGrassTarget = isGrass, speciesId = null)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_rez_foliage_random"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = randomLabel,
                        modifier = Modifier.padding(start = density.compactSpacing),
                    )
                }
            }
        }
    }
}
