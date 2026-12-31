package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.EditableStudioMesh
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun OfflineColladaExportDialog(
    allPrims: List<SimObject>,
    selectedLocalIds: List<Long>,
    isExporting: Boolean,
    meshBytesProvider: (UUID) -> ByteArray?,
    sculptBytesProvider: (UUID) -> ByteArray?,
    decodedMeshProvider: (UUID, String?) -> LlMesh.Decoded?,
    decodedSculptProvider: (UUID) -> J2kImage?,
    editableMeshProvider: (Long) -> EditableStudioMesh? = { null },
    baseMaterialProvider: (UUID) -> GltfMaterial?,
    materialOverridesProvider: (Long) -> Map<Int, MaterialOverride>?,
    localTextureExists: (UUID) -> Boolean,
    maxMeshInflatedBytes: Int,
    maxSculptSourcePixels: Long,
    onDismiss: () -> Unit,
    onConfirmExport: (
        targetPrims: List<SimObject>,
        format: OfflineColladaExportFormat,
        policy: PrimToColladaExporter.FaceLimitPolicy,
    ) -> Unit,
) {
    val selectedSet = remember(selectedLocalIds) { selectedLocalIds.toHashSet() }
    val selectedPrimsCount = remember(allPrims, selectedSet) {
        allPrims.count { it.localId in selectedSet }
    }
    var exportScope by rememberSaveable(selectedPrimsCount > 0) {
        mutableStateOf(
            if (selectedPrimsCount > 0) {
                OfflineColladaExportScope.SELECTED
            } else {
                OfflineColladaExportScope.ALL_SCENE
            },
        )
    }
    var exportFormat by rememberSaveable {
        mutableStateOf(OfflineColladaExportFormat.SINGLE_DAE)
    }
    var faceLimitPolicy by rememberSaveable {
        mutableStateOf(PrimToColladaExporter.FaceLimitPolicy.FAIL)
    }

    val targetPrims = remember(allPrims, selectedLocalIds, exportScope) {
        OfflineColladaExportHelper.resolveExportPrims(
            allPrims = allPrims,
            selectedLocalIds = selectedLocalIds,
            scope = exportScope,
        )
    }
    var isInspectingFaces by remember(targetPrims) { mutableStateOf(targetPrims.isNotEmpty()) }
    var preflightInspection by remember(targetPrims) {
        mutableStateOf(OfflineColladaPreflightInspection(emptyList(), null))
    }
    LaunchedEffect(targetPrims, maxMeshInflatedBytes, maxSculptSourcePixels) {
        if (targetPrims.isEmpty()) {
            preflightInspection = OfflineColladaPreflightInspection(emptyList(), null)
            isInspectingFaces = false
            return@LaunchedEffect
        }
        isInspectingFaces = true
        preflightInspection = OfflineColladaPreflightInspection(emptyList(), null)
        val inspection = try {
            withContext(Dispatchers.IO) {
                OfflineColladaExportHelper.inspectPreflightWarnings(
                    prims = targetPrims,
                    meshBytesProvider = meshBytesProvider,
                    sculptBytesProvider = sculptBytesProvider,
                    decodedMeshProvider = decodedMeshProvider,
                    decodedSculptProvider = decodedSculptProvider,
                    editableMeshProvider = editableMeshProvider,
                    baseMaterialProvider = baseMaterialProvider,
                    materialOverridesProvider = materialOverridesProvider,
                    localTextureExists = localTextureExists,
                    maxMeshInflatedBytes = maxMeshInflatedBytes,
                    maxSculptSourcePixels = maxSculptSourcePixels,
                )
            }
        } finally {
            isInspectingFaces = false
        }
        preflightInspection = inspection
    }
    val faceLimitWarnings = remember(preflightInspection, exportFormat) {
        preflightInspection.warningsFor(exportFormat)
    }

    ThemedDialog(
        title = stringResource(BuildStudioR.string.offline_build_collada_dialog_title),
        subtitle = stringResource(BuildStudioR.string.offline_build_collada_dialog_subtitle),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_collada_cancel"),
            ) {
                Text(viewerStringResource("action_cancel", "Cancel"))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = { onConfirmExport(targetPrims, exportFormat, faceLimitPolicy) },
                enabled = targetPrims.isNotEmpty() && !isExporting,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_collada_confirm"),
            ) {
                Text(stringResource(BuildStudioR.string.offline_build_collada_confirm_export))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_collada_dialog"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(BuildStudioR.string.offline_build_collada_scope_title))
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = exportScope == OfflineColladaExportScope.SELECTED,
                    enabled = selectedPrimsCount > 0,
                    onClick = { exportScope = OfflineColladaExportScope.SELECTED },
                    label = {
                        Text(viewerStringResource("offline_build_collada_scope_selected", "Selected (%1\$d)", selectedPrimsCount))
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_scope_selected"),
                )
                ThemedChip(
                    selected = exportScope == OfflineColladaExportScope.ALL_SCENE,
                    onClick = { exportScope = OfflineColladaExportScope.ALL_SCENE },
                    label = {
                        Text(viewerStringResource("offline_build_collada_scope_all", "Entire scene (%1\$d)", allPrims.size))
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_scope_all"),
                )
            }

            ThemedSectionTitle(viewerStringResource("offline_build_collada_format_title", "Format"))
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = exportFormat == OfflineColladaExportFormat.SINGLE_DAE,
                    onClick = { exportFormat = OfflineColladaExportFormat.SINGLE_DAE },
                    label = { Text(stringResource(BuildStudioR.string.offline_build_collada_format_single_dae)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_format_dae"),
                )
                ThemedChip(
                    selected = exportFormat == OfflineColladaExportFormat.LOD_ZIP_PACKAGE,
                    onClick = { exportFormat = OfflineColladaExportFormat.LOD_ZIP_PACKAGE },
                    label = { Text(viewerStringResource("offline_build_collada_format_lod_zip", "4-LOD + Physics .zip")) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_format_lod_zip"),
                )
            }

            ThemedSectionTitle(stringResource(BuildStudioR.string.offline_build_collada_face_policy_title))
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalSpacing = 6.dp,
            ) {
                ThemedChip(
                    selected = faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.FAIL,
                    onClick = { faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL },
                    label = { Text(viewerStringResource("offline_build_collada_policy_fail", "Fail (>8 faces)")) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_policy_fail"),
                )
                ThemedChip(
                    selected = faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                    onClick = { faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES },
                    label = { Text(viewerStringResource("offline_build_collada_policy_split", "Split meshes")) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_policy_split"),
                )
                ThemedChip(
                    selected = faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
                    onClick = { faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES },
                    label = { Text(viewerStringResource("offline_build_collada_policy_remap", "Remap excess")) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_build_collada_policy_remap"),
                )
            }

            if (isInspectingFaces) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_collada_face_inspecting"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.offline_build_collada_inspecting_faces),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    ThemedLinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else if (faceLimitWarnings.isNotEmpty()) {
                ThemedInlineStatusBanner(
                    message = faceLimitWarnings.joinToString("\n"),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_collada_face_warning"),
                )
            }
        }
    }
}
