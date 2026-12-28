package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.core.image.J2kImage
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

@Composable
internal fun OfflineColladaExportDialog(
    allPrims: List<SimObject>,
    selectedLocalIds: List<Long>,
    isExporting: Boolean,
    meshBytesProvider: (UUID) -> ByteArray?,
    sculptBytesProvider: (UUID) -> ByteArray?,
    decodedMeshProvider: (UUID, String?) -> LlMesh.Decoded?,
    decodedSculptProvider: (UUID) -> J2kImage?,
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
    var isInspectingFaces by remember(targetPrims, exportFormat) { mutableStateOf(targetPrims.isNotEmpty()) }
    var faceLimitWarnings by remember(targetPrims, exportFormat) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(targetPrims, exportFormat, maxMeshInflatedBytes, maxSculptSourcePixels) {
        if (targetPrims.isEmpty()) {
            faceLimitWarnings = emptyList()
            isInspectingFaces = false
            return@LaunchedEffect
        }
        isInspectingFaces = true
        faceLimitWarnings = emptyList()
        val warnings = try {
            withContext(Dispatchers.IO) {
                OfflineColladaExportHelper.inspectFaceLimitWarnings(
                    prims = targetPrims,
                    meshBytesProvider = meshBytesProvider,
                    sculptBytesProvider = sculptBytesProvider,
                    decodedMeshProvider = decodedMeshProvider,
                    decodedSculptProvider = decodedSculptProvider,
                    baseMaterialProvider = baseMaterialProvider,
                    materialOverridesProvider = materialOverridesProvider,
                    format = exportFormat,
                    localTextureExists = localTextureExists,
                    maxMeshInflatedBytes = maxMeshInflatedBytes,
                    maxSculptSourcePixels = maxSculptSourcePixels,
                )
            }
        } finally {
            isInspectingFaces = false
        }
        faceLimitWarnings = warnings
    }

    ThemedDialog(
        title = stringResource(R.string.offline_build_collada_dialog_title),
        subtitle = stringResource(R.string.offline_build_collada_dialog_subtitle),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_collada_cancel"),
            ) {
                Text(stringResource(R.string.action_cancel))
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
                Text(stringResource(R.string.offline_build_collada_confirm_export))
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("offline_build_collada_dialog"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSectionTitle(stringResource(R.string.offline_build_collada_scope_title))
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = OfflineColladaExportScope.SELECTED,
                        label = stringResource(R.string.offline_build_collada_scope_selected, selectedPrimsCount),
                        enabled = selectedPrimsCount > 0,
                        testTag = "offline_build_collada_scope_selected",
                    ),
                    ThemedSegmentedOption(
                        value = OfflineColladaExportScope.ALL_SCENE,
                        label = stringResource(R.string.offline_build_collada_scope_all, allPrims.size),
                        testTag = "offline_build_collada_scope_all",
                    ),
                ),
                selectedValue = exportScope,
                onSelect = { exportScope = it },
                role = Role.RadioButton,
                scrollable = false,
                compact = true,
            )

            ThemedSectionTitle(stringResource(R.string.offline_build_collada_format_title))
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = OfflineColladaExportFormat.SINGLE_DAE,
                        label = stringResource(R.string.offline_build_collada_format_single_dae),
                        testTag = "offline_build_collada_format_dae",
                    ),
                    ThemedSegmentedOption(
                        value = OfflineColladaExportFormat.LOD_ZIP_PACKAGE,
                        label = stringResource(R.string.offline_build_collada_format_lod_zip),
                        testTag = "offline_build_collada_format_lod_zip",
                    ),
                ),
                selectedValue = exportFormat,
                onSelect = { exportFormat = it },
                role = Role.RadioButton,
                scrollable = false,
                compact = true,
            )

            ThemedSectionTitle(stringResource(R.string.offline_build_collada_face_policy_title))
            ThemedSegmentedSelector(
                options = listOf(
                    ThemedSegmentedOption(
                        value = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                        label = stringResource(R.string.offline_build_collada_policy_fail),
                        testTag = "offline_build_collada_policy_fail",
                    ),
                    ThemedSegmentedOption(
                        value = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                        label = stringResource(R.string.offline_build_collada_policy_split),
                        testTag = "offline_build_collada_policy_split",
                    ),
                    ThemedSegmentedOption(
                        value = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
                        label = stringResource(R.string.offline_build_collada_policy_remap),
                        testTag = "offline_build_collada_policy_remap",
                    ),
                ),
                selectedValue = faceLimitPolicy,
                onSelect = { faceLimitPolicy = it },
                role = Role.RadioButton,
                scrollable = false,
                compact = true,
            )

            if (isInspectingFaces) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_build_collada_face_inspecting"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.offline_build_collada_inspecting_faces),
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
