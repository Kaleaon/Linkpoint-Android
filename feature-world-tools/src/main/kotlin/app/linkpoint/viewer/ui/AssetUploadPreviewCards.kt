package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.BvhEncodeOptions
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusCard
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTintedBadge
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberEffectiveLinkpointMotion
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedBorder
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/** Record of a completed upload in the current studio session. */
data class UploadedAssetReceipt(
    val kind: UploadAssetKind,
    val name: String,
    val assetId: UUID,
    val convertedFromCollada: Boolean,
)

/**
 * Interactive Collada (`.dae`) -> glTF 2.0 (`.glb`) -> Grid LLMesh conversion card.
 * Shows the 3-stage pipeline progress, conversion toggles, pre-flight 3D diagnostics,
 * glTF 2.0 JSON inspector, and local `.glb` export action.
 */
@Composable
fun ColladaToGltfPipelineCard(
    fileName: String,
    rawByteSize: Int,
    stage: MeshConversionStage,
    options: ColladaToGltfOptions,
    meshInspection: AssetInspection.Mesh?,
    onOptionsChanged: (ColladaToGltfOptions) -> Unit,
    onRunConversion: () -> Unit,
    onExportGlb: () -> Unit,
    modifier: Modifier = Modifier,
    meshUploadOptions: MeshUploadOptions = MeshUploadOptions(),
    onMeshUploadOptionsChanged: (MeshUploadOptions) -> Unit = {},
    onPickCustomLodFile: (MeshLodTier) -> Unit = {},
    onPickCustomPhysicsFile: () -> Unit = {},
    onPreviewInAr: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    var showGltfJson by remember(fileName) { mutableStateOf(false) }

    val isCollada = meshInspection?.isColladaSource
        ?: (
            stage == MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION ||
                stage == MeshConversionStage.CONVERTING_COLLADA_TO_GLTF ||
                fileName.lowercase().endsWith(".dae")
            )

    val accent = when (stage) {
        MeshConversionStage.GLTF_READY, MeshConversionStage.DIRECT_GLTF_READY -> lp.ok
        MeshConversionStage.CONVERSION_FAILED -> cs.error
        MeshConversionStage.CONVERTING_COLLADA_TO_GLTF -> cs.primary
        else -> cs.secondary
    }

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("collada_gltf_pipeline_card"),
        borderColor = MaterialTheme.colorScheme.themedBorderTint(accent, alpha = 0.55f),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(
                        imageVector = if (stage == MeshConversionStage.CONVERSION_FAILED) {
                            LinkpointIcons.Status.ErrorOutline
                        } else if (stage == MeshConversionStage.GLTF_READY || stage == MeshConversionStage.DIRECT_GLTF_READY) {
                            LinkpointIcons.Status.CheckCircle
                        } else {
                            LinkpointIcons.Action.Transform
                        },
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (isCollada) {
                            stringResource(FeatureWorldToolsR.string.commerce_upload_collada_to_gltf_pipeline)
                        } else {
                            stringResource(FeatureWorldToolsR.string.commerce_upload_gltf_mesh_pipeline)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PipelineStageBadge(stage = stage)
            }

            // 3-step visual pipeline indicator
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                PipelineStepPill(
                    stepNumber = "1",
                    label = stringResource(
                        if (isCollada) {
                            FeatureWorldToolsR.string.commerce_mesh_pipeline_step_collada
                        } else {
                            FeatureWorldToolsR.string.commerce_mesh_pipeline_step_gltf_source
                        },
                    ),
                    done = rawByteSize > 0,
                    active = stage == MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION,
                    modifier = Modifier.weight(1f),
                )
                PipelineStepPill(
                    stepNumber = "2",
                    label = stringResource(FeatureWorldToolsR.string.commerce_mesh_pipeline_step_gltf_glb),
                    done = stage == MeshConversionStage.GLTF_READY || stage == MeshConversionStage.DIRECT_GLTF_READY,
                    active = stage == MeshConversionStage.CONVERTING_COLLADA_TO_GLTF,
                    modifier = Modifier.weight(1f),
                )
                PipelineStepPill(
                    stepNumber = "3",
                    label = stringResource(FeatureWorldToolsR.string.commerce_mesh_pipeline_step_llmesh),
                    done = meshInspection?.llMeshBytes?.isNotEmpty() == true &&
                        (stage == MeshConversionStage.GLTF_READY || stage == MeshConversionStage.DIRECT_GLTF_READY),
                    active = false,
                    modifier = Modifier.weight(1f),
                )
            }

            if (stage == MeshConversionStage.CONVERTING_COLLADA_TO_GLTF) {
                val convertDesc = stringResource(FeatureWorldToolsR.string.commerce_asset_upload_preview_c_converting_collada_xml_geometries_normal)
                SkeletonDetail(
                    contentDescription = convertDesc,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("collada_conversion_progress"),
                )
                Text(
                    text = convertDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }

            if (isCollada && rawByteSize > 0 &&
                (
                    stage == MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION ||
                        stage == MeshConversionStage.CONVERSION_FAILED
                    )
            ) {
                ThemedButton(
                    onClick = onRunConversion,
                    enabled = stage != MeshConversionStage.CONVERTING_COLLADA_TO_GLTF,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("collada_convert_now_btn"),
                ) {
                    Icon(LinkpointIcons.Action.Transform, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.commerce_asset_upload_preview_c_convert_dae_gltf_2_0))
                }
            }

            if (meshInspection != null || (isCollada && rawByteSize > 0)) {
                MeshUploadStudioCard(
                    isCollada = isCollada,
                    rawByteSize = rawByteSize,
                    stage = stage,
                    colladaOptions = options,
                    meshInspection = meshInspection,
                    meshUploadOptions = meshUploadOptions,
                    onColladaOptionsChanged = onOptionsChanged,
                    onMeshUploadOptionsChanged = onMeshUploadOptionsChanged,
                    onPickCustomLodFile = onPickCustomLodFile,
                    onPickCustomPhysicsFile = onPickCustomPhysicsFile,
                    onRunConversion = onRunConversion,
                    onExportGlb = onExportGlb,
                )
            }

            meshInspection?.let { mesh ->
                val conv = mesh.conversionResult
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_upload_section_geometry_telemetry))

                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    if (conv != null) {
                        TelemetryStatRow(
                            stringResource(FeatureWorldToolsR.string.commerce_upload_stat_source_axis_unit),
                            "${conv.sourceUpAxis} · ${conv.unitMeterScale}m (${conv.authoringTool})",
                        )
                        val materialsText = pluralStringResource(
                            ViewerResourceBridge.pluralResByName("commerce_upload_materials_count", "%1\$d material", "%1\$d materials"),
                            conv.materials.size,
                            conv.materials.size,
                        )
                        TelemetryStatRow(
                            stringResource(FeatureWorldToolsR.string.commerce_upload_stat_gltf_binary),
                            "${AssetUploadLogic.formatByteSize(conv.glbBytes.size)} · $materialsText · ${conv.conversionMs} ms",
                        )
                    } else {
                        TelemetryStatRow(
                            stringResource(FeatureWorldToolsR.string.commerce_upload_stat_source_payload),
                            AssetUploadLogic.formatByteSize(rawByteSize),
                        )
                    }
                    val facesText = pluralStringResource(
                        ViewerResourceBridge.pluralResByName("commerce_upload_faces_count", "%1\$d face", "%1\$d faces"),
                        mesh.parsedModel.submeshes.size,
                        mesh.parsedModel.submeshes.size,
                    )
                    val vertsText = pluralStringResource(
                        FeatureWorldToolsR.plurals.commerce_upload_verts_count,
                        mesh.parsedModel.totalVertices,
                        mesh.parsedModel.totalVertices,
                    )
                    val trisText = pluralStringResource(
                        FeatureWorldToolsR.plurals.commerce_upload_tris_count,
                        mesh.parsedModel.totalTriangles,
                        mesh.parsedModel.totalTriangles,
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_geometry),
                        "$facesText · $vertsText · $trisText",
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_grid_llmesh_payload),
                        AssetUploadLogic.formatByteSize(mesh.llMeshBytes.size),
                    )
                }

                if (mesh.llMeshBytes.isNotEmpty() && onPreviewInAr != null) {
                    val previewArCd = stringResource(FeatureWorldToolsR.string.ar_inspector_launch_mesh_upload_cd)
                    ThemedButton(
                        onClick = onPreviewInAr,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = previewArCd }
                            .testTag("collada_preview_ar_btn"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Media.Camera,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.ar_inspector_launch_mesh_upload))
                    }
                }

                // Pre-flight 3D asset diagnostics summary (reversed normals / inverted UVs)
                val diag = mesh.diagnostics
                ThemedStatusCard(
                    tone = if (diag.isHealthy) StatusBadgeTone.POSITIVE else StatusBadgeTone.ERROR,
                    role = ThemedSurfaceRole.CARD,
                    blendFraction = 0.14f,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("upload_mesh_diagnostics_banner"),
                ) { colors ->
                    Row(
                        modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = if (diag.isHealthy) LinkpointIcons.Status.CheckCircle else LinkpointIcons.Status.WarningAmber,
                            contentDescription = null,
                            tint = colors.iconTint,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = if (diag.isHealthy) {
                                stringResource(FeatureWorldToolsR.string.commerce_upload_preflight_healthy)
                            } else {
                                stringResource(
                                    FeatureWorldToolsR.string.commerce_upload_preflight_warning,
                                    diag.anomalies.joinToString { it.label },
                                )
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.primaryTextColor,
                        )
                    }
                }

                if (conv != null) {
                    ThemedButton(
                        onClick = { showGltfJson = !showGltfJson },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_toggle_gltf_json_btn"),
                        variant = ThemedButtonVariant.TEXT,
                    ) {
                        Icon(LinkpointIcons.Action.CodeScript, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            if (showGltfJson) {
                                stringResource(FeatureWorldToolsR.string.commerce_upload_hide_gltf_json)
                            } else {
                                stringResource(FeatureWorldToolsR.string.commerce_upload_inspect_gltf_json)
                            },
                        )
                    }
                    val motion = rememberEffectiveLinkpointMotion()
                    AnimatedVisibility(
                        visible = showGltfJson,
                        enter = motion.expandEnterTransition(),
                        exit = motion.shrinkExitTransition(),
                    ) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = contentCs.surfaceContainerLowest,
                            shape = LocalLinkpointLook.current.tileShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                // guardrail-allow-fixed-panel-height: bounded glTF JSON inspection preview box inside upload pipeline card
                                .heightIn(max = 180.dp)
                                .testTag("collada_gltf_json_preview"),
                        ) {
                            Text(
                                text = conv.gltfJson,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                ),
                                color = contentCs.onSurface,
                                modifier = Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PipelineStageBadge(stage: MeshConversionStage) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val (labelRes, tint) = when (stage) {
        MeshConversionStage.NO_FILE -> ViewerResourceBridge.stringResByName("commerce_upload_stage_idle", "Idle") to cs.onSurfaceVariant
        MeshConversionStage.COLLADA_LOADED_PENDING_CONVERSION -> ViewerResourceBridge.stringResByName("commerce_upload_stage_needs_gltf_convert", "Needs glTF Convert") to lp.warn
        MeshConversionStage.CONVERTING_COLLADA_TO_GLTF -> ViewerResourceBridge.stringResByName("commerce_upload_stage_converting", "Converting…") to cs.primary
        MeshConversionStage.GLTF_READY -> ViewerResourceBridge.stringResByName("commerce_upload_stage_gltf_2_ready", "glTF 2.0 Ready") to lp.ok
        MeshConversionStage.DIRECT_GLTF_READY -> ViewerResourceBridge.stringResByName("commerce_upload_stage_gltf_ready", "glTF Ready") to lp.ok
        MeshConversionStage.CONVERSION_FAILED -> ViewerResourceBridge.stringResByName("commerce_upload_stage_error", "Error") to cs.error
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = lp.hudScrim,
        borderColor = tint,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = tint,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
        )
    }
}

@Composable
private fun PipelineStepPill(
    stepNumber: String,
    label: String,
    done: Boolean,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val statusColors = when {
        done -> AccessibleControlsDefaults.resolveStatusCardColors(
            tone = StatusBadgeTone.POSITIVE,
            parentSurface = cs.surfaceContainerHigh,
            surfaceVariant = cs.surfaceVariant,
            onSurface = cs.onSurface,
            onSurfaceVariant = cs.onSurfaceVariant,
            primary = cs.primary,
            error = cs.error,
            ok = lp.ok,
            warn = lp.warn,
            outlineVariant = cs.outlineVariant,
            blendFraction = 0.14f,
            brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
            highContrast = look.highContrast,
        )

        active -> AccessibleControlsDefaults.resolveStatusCardColors(
            tone = StatusBadgeTone.PRIMARY,
            parentSurface = cs.surfaceContainerHigh,
            surfaceVariant = cs.surfaceVariant,
            onSurface = cs.onSurface,
            onSurfaceVariant = cs.onSurfaceVariant,
            primary = cs.primary,
            error = cs.error,
            ok = lp.ok,
            warn = lp.warn,
            outlineVariant = cs.outlineVariant,
            blendFraction = 0.14f,
            brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
            highContrast = look.highContrast,
        )

        else -> null
    }
    val border = statusColors?.borderColor ?: look.controlBorder
    val bg = statusColors?.containerColor ?: cs.surfaceContainerLowest
    val glyphColor = statusColors?.titleAccentColor ?: cs.onSurfaceVariant
    val labelColor = statusColors?.primaryTextColor ?: cs.onSurface
    val milestoneState = stringResource(
        when {
            done -> FeatureWorldToolsR.string.upload_pipeline_state_completed
            active -> FeatureWorldToolsR.string.upload_pipeline_state_in_progress
            else -> FeatureWorldToolsR.string.upload_pipeline_state_pending
        },
    )
    val stepGlyph = when {
        done -> "✓"
        active -> "▶"
        else -> stepNumber
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = modifier.semantics(
            mergeDescendants = true,
            properties = AccessibleControlsDefaults.buildMilestoneSemantics(
                label = label,
                state = milestoneState,
                description = stringResource(ViewerResourceBridge.stringResByName("world_slider_milestone_cd", "Milestone %1\$s"), label),
            ),
        ),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = bg,
        border = look.borderStroke(
            color = border,
            width = if (active) look.emphasisBorderWidth(1.5.dp) else 1.dp,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = stepGlyph,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                color = glyphColor,
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                ),
                color = labelColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Pre-flight inspection card for Image, Animation, Sound, Material, and Text/LSL assets. */
@Composable
fun NonMeshAssetInspectionCard(
    inspection: AssetInspection,
    imagePreviewBitmap: Bitmap?,
    modifier: Modifier = Modifier,
    bvhOptions: BvhEncodeOptions = BvhEncodeOptions(),
    onBvhOptionsChanged: ((BvhEncodeOptions) -> Unit)? = null,
) {
    val lp = LocalLinkpoint.current

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("asset_inspection_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            when (inspection) {
                is AssetInspection.Image -> {
                    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_upload_section_image_preflight))
                    if (imagePreviewBitmap != null && !imagePreviewBitmap.isRecycled) {
                        Image(
                            bitmap = imagePreviewBitmap.asImageBitmap(),
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_upload_selected_image_preview_cd),
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 160.dp, max = 200.dp)
                                .clip(LocalLinkpointLook.current.tileShape)
                                .background(contentCs.surfaceContainerLowest)
                                .themedBorder(shape = LocalLinkpointLook.current.tileShape),
                        )
                    }
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_source_format),
                        inspection.formatLabel,
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_source_dimensions),
                        if (inspection.widthPx > 0 && inspection.heightPx > 0) {
                            "${inspection.widthPx} × ${inspection.heightPx} px"
                        } else {
                            AssetUploadLogic.UNKNOWN_PLACEHOLDER
                        },
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_encoded_j2c_output),
                        if (inspection.encodedJ2cBytes != null) {
                            val alphaTag = if (inspection.hasAlpha) {
                                " · ${stringResource(FeatureWorldToolsR.string.commerce_upload_j2c_lossless_alpha)}"
                            } else {
                                ""
                            }
                            val resizeTag = if (inspection.wasResizedForPot) {
                                stringResource(FeatureWorldToolsR.string.commerce_upload_j2c_resized_pot)
                            } else {
                                stringResource(FeatureWorldToolsR.string.commerce_upload_j2c_pot)
                            }
                            "${inspection.encodedWidthPx} × ${inspection.encodedHeightPx} ($resizeTag)$alphaTag"
                        } else {
                            stringResource(FeatureWorldToolsR.string.commerce_upload_encoding)
                        },
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_encoded_payload),
                        inspection.encodedJ2cBytes?.let { AssetUploadLogic.formatByteSize(it.size) }
                            ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER,
                    )
                }

                is AssetInspection.Animation -> {
                    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_upload_section_animation_encoder))
                    TelemetryStatRow(
                        stringResource(ViewerResourceBridge.stringResByName("commerce_upload_stat_format", "Format")),
                        inspection.formatDescriptor.formatLocalized(),
                    )
                    inspection.jointCount?.let {
                        TelemetryStatRow(stringResource(ViewerResourceBridge.stringResByName("commerce_upload_stat_skeleton_joints", "Skeleton Joints")), "$it")
                    }
                    inspection.frameCount?.let {
                        TelemetryStatRow(stringResource(ViewerResourceBridge.stringResByName("commerce_upload_stat_frames", "Frames")), "$it")
                    }
                    inspection.priority?.let {
                        TelemetryStatRow(stringResource(FeatureWorldToolsR.string.commerce_upload_stat_priority), "$it")
                    }
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_duration),
                        AssetUploadLogic.formatDuration(inspection.durationSec),
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_encoded_anim_size),
                        inspection.encodedAnimBytes?.let { AssetUploadLogic.formatByteSize(it.size) }
                            ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER,
                    )
                    if (inspection.isBvhSource && onBvhOptionsChanged != null) {
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.commerce_upload_animation_priority_range),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                        ThemedFlowActionRow(
                            modifier = Modifier.selectableGroup(),
                            horizontalSpacing = 4.dp,
                        ) {
                            for (p in 0..6) {
                                ThemedChip(
                                    label = "$p",
                                    selected = bvhOptions.priority == p,
                                    role = Role.RadioButton,
                                    onClick = { onBvhOptionsChanged(bvhOptions.copy(priority = p)) },
                                    modifier = Modifier.testTag("upload_anim_priority_$p"),
                                )
                            }
                        }
                        ThemedSwitchRow(
                            title = stringResource(FeatureWorldToolsR.string.world_upload_loop_animation_title),
                            summary = stringResource(FeatureWorldToolsR.string.world_upload_loop_animation_summary),
                            checked = bvhOptions.loop,
                            onCheckedChange = { checked ->
                                onBvhOptionsChanged(bvhOptions.copy(loop = checked))
                            },
                            modifier = Modifier.testTag("upload_anim_loop_switch"),
                        )
                    }
                    (inspection.warningIssue?.formatLocalized() ?: inspection.warning)?.let { warn ->
                        InlineWarningBanner(warn)
                    }
                }

                is AssetInspection.Sound -> {
                    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_upload_section_sound_transcoder))
                    TelemetryStatRow(
                        stringResource(ViewerResourceBridge.stringResByName("commerce_upload_stat_format", "Format")),
                        inspection.formatDescriptor.formatLocalized(),
                    )
                    inspection.channels?.let { ch ->
                        TelemetryStatRow(
                            stringResource(ViewerResourceBridge.stringResByName("commerce_upload_stat_source_channels", "Source Channels")),
                            when (ch) {
                                1 -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_audio_channels_mono", "Mono (1)"))
                                2 -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_audio_channels_stereo", "Stereo (2)"))
                                else -> "$ch"
                            },
                        )
                    }
                    inspection.sampleRateHz?.let {
                        TelemetryStatRow(stringResource(FeatureWorldToolsR.string.commerce_upload_stat_source_sample_rate), "$it Hz")
                    }
                    inspection.bitsPerSample?.let {
                        TelemetryStatRow(
                            stringResource(FeatureWorldToolsR.string.commerce_upload_stat_bit_depth),
                            stringResource(FeatureWorldToolsR.string.commerce_upload_audio_bit_depth_value, it),
                        )
                    }
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_duration),
                        AssetUploadLogic.formatDuration(inspection.durationSec),
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_ogg_vorbis_output),
                        inspection.encodedVorbisBytes?.let {
                            val formattedSize = AssetUploadLogic.formatByteSize(it.size)
                            if (inspection.wasTranscoded) {
                                stringResource(ViewerResourceBridge.stringResByName("commerce_upload_ogg_transcoded_output", "44.1 kHz Mono · %1\$s"), formattedSize)
                            } else {
                                formattedSize
                            }
                        } ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER,
                    )
                    (inspection.warningIssue?.formatLocalized() ?: inspection.warning)?.let { warn ->
                        InlineWarningBanner(warn)
                    }
                }

                is AssetInspection.Material -> {
                    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_upload_section_pbr_preflight))
                    val bc = inspection.parsed.baseColor
                    val swatchColor = Color(
                        red = bc.getOrElse(0) { 1f }.coerceIn(0f, 1f),
                        green = bc.getOrElse(1) { 1f }.coerceIn(0f, 1f),
                        blue = bc.getOrElse(2) { 1f }.coerceIn(0f, 1f),
                        alpha = bc.getOrElse(3) { 1f }.coerceIn(0f, 1f),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        val swatchShape = LocalLinkpointLook.current.swatchShape
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(swatchShape)
                                .background(swatchColor)
                                .themedBorder(
                                    color = contentCs.outline,
                                    shape = swatchShape,
                                    allowOnTonal = true,
                                ),
                        )
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.commerce_upload_base_color_rgba,
                                LocaleFormatters.formatDecimal(bc.getOrElse(0) { 1f }, decimals = 2),
                                LocaleFormatters.formatDecimal(bc.getOrElse(1) { 1f }, decimals = 2),
                                LocaleFormatters.formatDecimal(bc.getOrElse(2) { 1f }, decimals = 2),
                                LocaleFormatters.formatDecimal(bc.getOrElse(3) { 1f }, decimals = 2),
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        )
                    }
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_metallic_roughness),
                        LocaleFormatters.format("%.2f / %.2f", inspection.parsed.metallicFactor, inspection.parsed.roughnessFactor),
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_alpha_mode),
                        inspection.parsed.alphaMode.name,
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_payload_size),
                        AssetUploadLogic.formatByteSize(inspection.byteSize),
                    )
                }

                is AssetInspection.Text -> {
                    val preflightTitle = when {
                        inspection.isSluaScript -> stringResource(FeatureWorldToolsR.string.commerce_upload_slua_preflight_title)
                        inspection.isLslScript -> stringResource(FeatureWorldToolsR.string.commerce_upload_lsl_preflight_title)
                        else -> stringResource(FeatureWorldToolsR.string.commerce_upload_notecard_preflight_title)
                    }
                    val detectedType = when {
                        inspection.isSluaScript -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_detected_type_slua", "SLua Script (.luau / .slua)"))
                        inspection.isLslScript -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_detected_type_lsl", "LSL Script (.lsl)"))
                        else -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_detected_type_notecard", "Notecard (.txt)"))
                    }
                    ThemedSectionTitle(preflightTitle)
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_detected_type),
                        detectedType,
                    )
                    val linesText = pluralStringResource(
                        FeatureWorldToolsR.plurals.commerce_upload_lines_count,
                        inspection.lineCount,
                        inspection.lineCount,
                    )
                    val charsText = pluralStringResource(
                        FeatureWorldToolsR.plurals.commerce_upload_chars_count,
                        inspection.charCount,
                        inspection.charCount,
                    )
                    TelemetryStatRow(
                        stringResource(ViewerResourceBridge.stringResByName("commerce_upload_stat_lines_characters", "Lines / Characters")),
                        "$linesText · $charsText",
                    )
                    TelemetryStatRow(
                        stringResource(FeatureWorldToolsR.string.commerce_upload_stat_payload_size),
                        AssetUploadLogic.formatByteSize(inspection.byteSize),
                    )
                    if (inspection.previewSnippet.isNotBlank()) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.CARD,
                            containerColor = contentCs.surfaceContainerLowest,
                            shape = LocalLinkpointLook.current.tileShape,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = inspection.previewSnippet,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                ),
                                color = contentCs.onSurface,
                                maxLines = 6,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
                            )
                        }
                    }
                }

                is AssetInspection.Mesh -> {
                    // Rendered by ColladaToGltfPipelineCard
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.commerce_asset_upload_preview_c_mesh_ready_tris, inspection.parsedModel.totalTriangles),
                        style = MaterialTheme.typography.bodySmall,
                        color = lp.ok,
                    )
                }
            }
        }
    }
}

@Composable
fun UploadReceiptsCard(
    receipts: List<UploadedAssetReceipt>,
    onCopyUuid: (UUID) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (receipts.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val pack = LocalLinkpointLayout.current
    val rawHeaderAccent = when (pack.navChrome) {
        NavChrome.LCARS_SPLIT_FRAME -> cs.secondary

        NavChrome.BOTTOM_DOCK,
        NavChrome.BOTTOM_TERMINAL,
        NavChrome.TOP_PIVOT,
        NavChrome.LEFT_RAIL,
        NavChrome.BOTTOM_EDITORIAL,
        NavChrome.ORBITAL_HUD,
        NavChrome.COMPACT_DOCK,
        NavChrome.PIP_BOY,
        NavChrome.STARGATE_COMMAND,
        NavChrome.LIQUID_GLASS,
        NavChrome.M3_EXPRESSIVE,
        NavChrome.WINAMP_CLASSIC,
        NavChrome.WIN95_CLASSIC,
        NavChrome.FRUTIGER_AERO,
        NavChrome.PSP_XMB,
        NavChrome.MAC_AQUA,
        NavChrome.SWISS_GRID,
        NavChrome.BRUTALIST,
        NavChrome.SKEUOMORPH,
        NavChrome.CYBERPUNK,
        -> cs.primary
    }
    ThemedStatusCard(
        tone = StatusBadgeTone.POSITIVE,
        role = ThemedSurfaceRole.CARD,
        blendFraction = 0.12f,
        rawTitleAccent = rawHeaderAccent,
        modifier = modifier
            .fillMaxWidth()
            .testTag("upload_receipts_card"),
    ) { colors ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            ThemedSectionTitle(
                title = stringResource(FeatureWorldToolsR.string.world_upload_section_uploaded_inventory, receipts.size),
                colorOverride = colors.titleAccentColor,
            )
            for (r in receipts) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (r.convertedFromCollada) {
                                stringResource(
                                    ViewerResourceBridge.stringResByName("commerce_upload_receipt_converted_label", "%1\$s (%2\$s · .dae→glTF)"),
                                    r.name,
                                    r.kind.shortLabelLocalized(),
                                )
                            } else {
                                stringResource(
                                    ViewerResourceBridge.stringResByName("commerce_upload_receipt_label", "%1\$s (%2\$s)"),
                                    r.name,
                                    r.kind.shortLabelLocalized(),
                                )
                            },
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.primaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = r.assetId.toString(),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                fontFeatureSettings = "tnum",
                            ),
                            color = colors.secondaryTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.Copy,
                        actionLabel = stringResource(ViewerResourceBridge.stringResByName("commerce_upload_copy_uuid", "Copy UUID")),
                        entityName = r.name,
                        onClick = { onCopyUuid(r.assetId) },
                        iconSize = 18.dp,
                        modifier = Modifier.testTag("upload_copy_uuid_${r.assetId}"),
                    )
                }
            }
        }
    }
}

@Composable
fun TelemetryStatRow(label: String, value: String) {
    val cs = MaterialTheme.colorScheme
    val fontScale = currentEffectiveFontScale()
    val valueStyle = MaterialTheme.typography.labelSmall.copy(
        fontFamily = LocalLinkpointLook.current.monoFontFamily,
        fontFeatureSettings = "tnum",
        fontWeight = FontWeight.Medium,
    )
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stackVertically = shouldUseSingleColumnLayout(
            containerWidth = maxWidth,
            effectiveFontScale = fontScale,
            minTwoColumnWidth = NARROW_CARD_STACK_MIN_WIDTH,
        )
        if (stackVertically) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = value,
                    style = valueStyle,
                    color = cs.onSurface,
                )
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(
                    text = value,
                    style = valueStyle,
                    color = cs.onSurface,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
        }
    }
}

@Composable
private fun InlineWarningBanner(message: String) {
    ThemedStatusCard(
        tone = StatusBadgeTone.WARNING,
        role = ThemedSurfaceRole.CARD,
        blendFraction = 0.14f,
        modifier = Modifier.fillMaxWidth(),
    ) { colors ->
        Row(
            modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Status.WarningAmber,
                contentDescription = null,
                tint = colors.iconTint,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = colors.primaryTextColor,
            )
        }
    }
}

/**
 * Pinned sticky bottom tray displaying the live server fee quote, Land Impact weights (for meshes),
 * remaining L$ balance, insufficient-funds shortfall + balance refresh, and two-step actions
 * (`Request Fee Quote` / `Recalculate` + `Confirm & Pay L$ X`).
 */
@Composable
fun ServerFeeQuoteTray(
    quoteState: UploadQuoteState,
    balanceLinden: Int?,
    payloadReadyForQuote: Boolean,
    canConfirmUpload: Boolean,
    hasUploadCap: Boolean,
    uploading: Boolean,
    onRequestQuote: () -> Unit,
    onConfirmUpload: () -> Unit,
    onRefreshBalance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current

    val quote: AssetUploadQuote? = when (quoteState) {
        is UploadQuoteState.Quoted -> quoteState.quote
        is UploadQuoteState.Confirming -> quoteState.quote
        is UploadQuoteState.Uploading -> quoteState.quote
        else -> null
    }
    val quoting = quoteState is UploadQuoteState.Quoting
    val shortfall = AssetUploadLogic.balanceShortfall(balanceLinden, quote)
    val remaining = AssetUploadLogic.remainingBalance(balanceLinden, quote)
    val needsBalanceForPaidQuote = quote != null && quote.uploadPrice > 0 && balanceLinden == null

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("server_fee_quote_tray"),
        containerColor = cs.surfaceContainerHigh,
        borderColor = when {
            shortfall > 0 || quoteState is UploadQuoteState.Failed || quoteState is UploadQuoteState.Expired -> cs.error
            quote != null -> lp.ok
            else -> null
        },
        contentPadding = PaddingValues(
            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                look = LocalLinkpointLook.current,
                defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
            ),
            vertical = LocalLinkpointDensity.current.rowVerticalPadding,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("commerce_upload_server_fee_quote", "SERVER FEE QUOTE")),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                    ),
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                val (badgeLabel, badgeTint) = when (quoteState) {
                    UploadQuoteState.Idle -> stringResource(FeatureWorldToolsR.string.upload_quote_badge_unquoted) to contentCs.onSurfaceVariant

                    UploadQuoteState.Quoting -> stringResource(FeatureWorldToolsR.string.upload_quote_badge_quoting) to contentCs.primary

                    is UploadQuoteState.Quoted -> if (quoteState.quote.uploadPrice == 0) {
                        stringResource(FeatureWorldToolsR.string.upload_quote_badge_free) to lp.ok
                    } else {
                        stringResource(FeatureWorldToolsR.string.upload_quote_badge_quoted) to lp.ok
                    }

                    is UploadQuoteState.Confirming -> stringResource(FeatureWorldToolsR.string.upload_quote_badge_confirming) to contentCs.primary

                    is UploadQuoteState.Uploading -> stringResource(ViewerResourceBridge.stringResByName("upload_quote_badge_uploading", "Uploading…")) to contentCs.primary

                    is UploadQuoteState.Expired -> stringResource(FeatureWorldToolsR.string.upload_quote_badge_expired) to contentCs.error

                    is UploadQuoteState.Failed -> stringResource(FeatureWorldToolsR.string.upload_quote_badge_failed) to contentCs.error
                }
                ThemedTintedBadge(
                    text = badgeLabel,
                    tintColor = badgeTint,
                    tintAlpha = 0.14f,
                    showBorder = true,
                    fontWeight = FontWeight.SemiBold,
                    softWrap = false,
                )
            }

            if (quoting) {
                SkeletonDetail(
                    contentDescription = stringResource(ViewerResourceBridge.stringResByName("loading_state_default", "Loading…")),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (quote != null && quote.landImpact != null) {
                val li = quote.landImpact
                val dl = quote.downloadCost?.let { LocaleFormatters.formatDecimal(it, decimals = 1) }
                    ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER
                val ph = quote.physicsCost?.let { LocaleFormatters.formatDecimal(it, decimals = 1) }
                    ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER
                val sv = quote.serverCost?.let { LocaleFormatters.formatDecimal(it, decimals = 1) }
                    ?: AssetUploadLogic.UNKNOWN_PLACEHOLDER
                Text(
                    text = stringResource(FeatureWorldToolsR.string.commerce_upload_land_impact_breakdown, li.toString(), dl, ph, sv),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        fontFeatureSettings = "tnum",
                    ),
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("quote_land_impact_row"),
                )
            }

            // Quoted Fee -> Remaining Balance row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val feeText = AssetUploadLogic.formatLindenOrPlaceholder(quote?.uploadPrice)
                val remText = AssetUploadLogic.formatLindenOrPlaceholder(remaining)
                Text(
                    text = stringResource(FeatureWorldToolsR.string.commerce_upload_quoted_fee_remaining, feeText, remText),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = if (shortfall > 0) contentCs.error else contentCs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("quote_fee_summary"),
                )
            }

            if (quoteState is UploadQuoteState.Failed) {
                Text(
                    text = quoteState.reason.formatLocalized(),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("quote_error_text"),
                )
            } else if (quoteState is UploadQuoteState.Expired) {
                Text(
                    text = quoteState.reason.formatLocalized(),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointPoliteStatus()
                        .testTag("quote_error_text"),
                )
            }

            if (shortfall > 0 || needsBalanceForPaidQuote) {
                val shortfallMessage = if (shortfall > 0) {
                    stringResource(
                        FeatureWorldToolsR.string.upload_quote_insufficient_balance,
                        AssetUploadLogic.formatLindenOrPlaceholder(shortfall),
                    )
                } else {
                    stringResource(FeatureWorldToolsR.string.upload_quote_balance_unavailable)
                }
                ThemedInlineStatusBanner(
                    message = shortfallMessage,
                    icon = null,
                    textStyle = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.testTag("quote_insufficient_balance_banner"),
                    trailingAction = {
                        ThemedButton(
                            onClick = onRefreshBalance,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("quote_refresh_balance_btn"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(stringResource(FeatureWorldToolsR.string.commerce_upload_refresh_balance))
                        }
                    },
                )
            }

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onRequestQuote,
                    enabled = payloadReadyForQuote && hasUploadCap && !quoting && !uploading,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("upload_request_quote_btn"),
                ) {
                    Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(
                        if (quote != null) {
                            stringResource(FeatureWorldToolsR.string.commerce_upload_recalculate_quote)
                        } else {
                            stringResource(FeatureWorldToolsR.string.commerce_upload_request_quote)
                        },
                    )
                }

                val confirmLabel = when {
                    uploading -> stringResource(ViewerResourceBridge.stringResByName("upload_quote_badge_uploading", "Uploading…"))

                    quote == null -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_cta_get_fee_quote_first", "Get Fee Quote First"))

                    quote.uploadPrice == 0 -> stringResource(ViewerResourceBridge.stringResByName("commerce_upload_cta_confirm_free", "Confirm Free Upload"))

                    else -> stringResource(
                        ViewerResourceBridge.stringResByName("commerce_upload_cta_confirm_and_pay", "Confirm & Pay %1\$s"),
                        AssetUploadLogic.formatLindenOrPlaceholder(quote.uploadPrice),
                    )
                }
                ThemedButton(
                    onClick = onConfirmUpload,
                    enabled = canConfirmUpload && hasUploadCap && !quoting && !uploading,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("upload_submit_btn"),
                ) {
                    Icon(LinkpointIcons.System.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(text = confirmLabel)
                }
            }
        }
    }
}
