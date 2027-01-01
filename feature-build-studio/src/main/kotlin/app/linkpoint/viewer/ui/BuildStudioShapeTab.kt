package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.FoliageMeshGenerator
import app.linkpoint.core.scene.LocalMeshRegistry
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.BuildShapeClipboard
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

enum class PrimHollowShape(
    val bits: Int,
    @param:StringRes val labelRes: Int,
    val testTag: String,
) {
    DEFAULT(0x00, BuildStudioR.string.world_build_studio_hollow_shape_default, "build_hollow_shape_default"),
    CIRCLE(0x10, BuildStudioR.string.world_build_studio_hollow_shape_circle, "build_hollow_shape_circle"),
    SQUARE(0x20, BuildStudioR.string.world_build_studio_hollow_shape_square, "build_hollow_shape_square"),
    TRIANGLE(0x30, ViewerResourceBridge.stringResByName("world_build_studio_hollow_shape_triangle", "Triangle"), "build_hollow_shape_triangle"),
}

enum class SculptStitchingType(
    val code: Int,
    @param:StringRes val labelRes: Int,
    val testTag: String,
) {
    SPHERE(1, BuildStudioR.string.world_build_studio_sculpt_stitching_sphere, "build_sculpt_stitching_sphere"),
    TORUS(2, ViewerResourceBridge.stringResByName("world_build_studio_sculpt_stitching_torus", "Torus"), "build_sculpt_stitching_torus"),
    PLANE(3, BuildStudioR.string.world_build_studio_sculpt_stitching_plane, "build_sculpt_stitching_plane"),
    CYLINDER(4, BuildStudioR.string.world_build_studio_sculpt_stitching_cylinder, "build_sculpt_stitching_cylinder"),
}

object BuildStudioShapeLogic {
    const val PROFILE_CURVE_MASK: Int = 0x0F
    const val HOLLOW_SHAPE_MASK: Int = 0xF0
    const val PATH_CURVE_CIRCLE: Int = 0x20
    const val PATH_CURVE_CIRCLE2: Int = 0x30
    const val PROFILE_HALF_CIRCLE: Int = 5

    const val SCULPT_TYPE_MASK: Int = 0x07
    const val LL_SCULPT_FLAG_INVERT: Int = 0x40
    const val LL_SCULPT_FLAG_MIRROR: Int = 0x80

    val HOLE_SIZE_X_RANGE: ClosedFloatingPointRange<Float> = 0.05f..1.0f
    val HOLE_SIZE_Y_RANGE: ClosedFloatingPointRange<Float> = 0.05f..0.5f
    val REVOLUTIONS_RANGE: ClosedFloatingPointRange<Float> = 1.0f..4.0f
    val RADIUS_OFFSET_RANGE: ClosedFloatingPointRange<Float> = -1.0f..1.0f
    val SKEW_RANGE: ClosedFloatingPointRange<Float> = -0.95f..0.95f

    /** Preserves the hollow-shape high nibble (`profileCurve and 0xF0`) while switching to [preset]. */
    fun applyPresetPreservingHollow(current: PrimParams, preset: PrimPreset): PrimParams = current.copy(
        pathCurve = preset.pathCurve,
        profileCurve = (current.profileCurve and HOLLOW_SHAPE_MASK) or (preset.profileCurve and PROFILE_CURVE_MASK),
        pathScaleX = (200 - preset.pathScaleX) * 0.01f,
        pathScaleY = (200 - preset.pathScaleY) * 0.01f,
    )

    /** Replaces only the hollow-shape high nibble while keeping the profile shape low nibble intact. */
    fun withHollowShape(current: PrimParams, hollowShape: PrimHollowShape): PrimParams = current.copy(
        profileCurve = (current.profileCurve and PROFILE_CURVE_MASK) or (hollowShape.bits and HOLLOW_SHAPE_MASK),
    )

    /** Returns true when [params] represent a circular-path prim (`Torus`, `Tube`, or `Ring`). */
    fun isCircularPathPrim(params: PrimParams): Boolean {
        val profileKind = params.profileCurve and PROFILE_CURVE_MASK
        val isCircularPath = params.pathCurve == PATH_CURVE_CIRCLE || params.pathCurve == PATH_CURVE_CIRCLE2
        return isCircularPath && profileKind != PROFILE_HALF_CIRCLE
    }

    fun encodeSculptType(stitchingCode: Int, mirror: Boolean, invert: Boolean): Int {
        val base = stitchingCode.coerceIn(1, 4) and SCULPT_TYPE_MASK
        val mirrorBit = if (mirror) LL_SCULPT_FLAG_MIRROR else 0
        val invertBit = if (invert) LL_SCULPT_FLAG_INVERT else 0
        return base or mirrorBit or invertBit
    }

    fun decodeStitchingCode(sculpt: SculptInfo?): Int {
        val raw = (sculpt?.type ?: SculptStitchingType.SPHERE.code) and SCULPT_TYPE_MASK
        return if (raw in 1..4) raw else SculptStitchingType.SPHERE.code
    }

    fun decodeMirrorFlag(sculpt: SculptInfo?): Boolean = sculpt != null && (sculpt.type and LL_SCULPT_FLAG_MIRROR) != 0

    fun decodeInvertFlag(sculpt: SculptInfo?): Boolean = sculpt != null && (sculpt.type and LL_SCULPT_FLAG_INVERT) != 0

    fun isNilUuid(uuid: UUID?): Boolean = uuid == null || (uuid.mostSignificantBits == 0L && uuid.leastSignificantBits == 0L)

    fun isValidSculptInfo(sculpt: SculptInfo?): Boolean = sculpt != null && sculpt.kind == SculptKind.SCULPT && !isNilUuid(sculpt.assetId)

    sealed interface CopyShapeResult {
        data class Copied(val clipboard: BuildShapeClipboard) : CopyShapeResult

        data object MeshUnsupported : CopyShapeResult

        data object InvalidSculptMap : CopyShapeResult
    }

    data class PasteShapePlan(
        val params: PrimParams,
        val targetSculpt: SculptInfo?,
        val shouldUpdateSculpt: Boolean,
    )

    fun copyShape(
        shapeParams: PrimParams,
        isSculptMode: Boolean,
        sculptInfo: SculptInfo?,
        sculptUuidInput: String,
        sculptStitching: Int,
        sculptMirror: Boolean,
        sculptInvert: Boolean,
        isMeshObject: Boolean,
    ): CopyShapeResult {
        if (isMeshObject || sculptInfo?.kind == SculptKind.MESH) {
            return CopyShapeResult.MeshUnsupported
        }
        if (!isSculptMode) {
            return CopyShapeResult.Copied(BuildShapeClipboard(params = shapeParams, sculpt = null))
        }
        val parsedId = BuildStudioTextureLogic.parseRequiredUuid(sculptUuidInput)
        val resolvedSculpt = if (!isNilUuid(parsedId)) {
            SculptInfo(
                assetId = parsedId!!,
                type = encodeSculptType(
                    stitchingCode = sculptStitching,
                    mirror = sculptMirror,
                    invert = sculptInvert,
                ),
            )
        } else {
            sculptInfo?.takeIf(::isValidSculptInfo)
        } ?: return CopyShapeResult.InvalidSculptMap
        return CopyShapeResult.Copied(BuildShapeClipboard(params = shapeParams, sculpt = resolvedSculpt))
    }

    fun planPasteShape(
        clipboard: BuildShapeClipboard,
        currentSculpt: SculptInfo?,
    ): PasteShapePlan? {
        val params = clipboard.params ?: return null
        val targetSculpt = clipboard.sculpt?.takeIf(::isValidSculptInfo)
        val shouldUpdateSculpt = targetSculpt != null || currentSculpt?.kind == SculptKind.SCULPT
        return PasteShapePlan(
            params = params,
            targetSculpt = targetSculpt,
            shouldUpdateSculpt = shouldUpdateSculpt,
        )
    }
}

@Composable
fun BuildStudioShapeTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    shapeParams: PrimParams,
    onShapeParamsChange: (PrimParams) -> Unit,
    sculptInfo: SculptInfo? = selectedObject.sculpt,
    onSculptInfoChange: (SculptInfo?) -> Unit = {},
    shapeClipboard: BuildShapeClipboard? = null,
    onShapeClipboardChange: ((BuildShapeClipboard) -> Unit)? = null,
    isConnected: Boolean = backend.canMutate,
    canModifyObject: Boolean = true,
    readOnlyMsg: String = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object."),
    assetDisplayNames: Map<UUID, String> = emptyMap(),
    historyRevision: Int = 0,
    host: ViewerHost? = null,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID, String) -> Unit) -> Unit = { _, _, _ -> },
    onRecordShapeEdit: ((PrimParams, SculptInfo?) -> Unit)? = null,
    onStatus: (String, Boolean) -> Unit,
    onBufferedEditsDirtyChange: (Boolean) -> Unit = {},
    resetRevision: Int = 0,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val resources = LocalContext.current.resources
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    var localShapeClipboard by remember { mutableStateOf(BuildShapeClipboard()) }
    val effectiveShapeClipboard = shapeClipboard
        ?: if (host != null) {
            host.buildShapeClipboard.collectAsStateWithLifecycle().value
        } else {
            localShapeClipboard
        }
    val updateShapeClipboard: (BuildShapeClipboard) -> Unit = { next ->
        when {
            onShapeClipboardChange != null -> onShapeClipboardChange(next)
            host != null -> host.buildShapeClipboard.value = next
            else -> localShapeClipboard = next
        }
    }

    val isMeshObject = selectedObject.sculpt?.kind == SculptKind.MESH || sculptInfo?.kind == SculptKind.MESH
    val isFoliageObject = PCode.isFoliage(selectedObject.pcode)
    val canEdit = isConnected && canModifyObject && !isMeshObject && !isFoliageObject

    if (isFoliageObject) {
        val isGrass = PCode.isGrass(selectedObject.pcode)
        val kindLabel = stringResource(
            if (isGrass) {
                BuildStudioR.string.world_build_studio_shape_foliage_kind_grass
            } else {
                BuildStudioR.string.world_build_studio_shape_foliage_kind_tree
            },
        )
        val speciesName = if (isGrass) {
            FoliageMeshGenerator.grassSpecies(selectedObject.treeSpecies).name
        } else {
            FoliageMeshGenerator.treeSpecies(selectedObject.treeSpecies).name
        }
        val canopyStyleLabel = if (isGrass) {
            stringResource(BuildStudioR.string.world_build_studio_shape_foliage_canopy_ground_cover)
        } else {
            stringResource(FoliageMeshGenerator.treeSpecies(selectedObject.treeSpecies).canopyStyle.labelRes())
        }
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_shape_foliage_info_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_shape_foliage_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_shape_foliage_read_only),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.4f,
                    valueWeight = 0.6f,
                    stackWidthThreshold = 260.dp,
                    label = { labelModifier ->
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_shape_foliage_kind_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = kindLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                            modifier = valueModifier.testTag("build_shape_foliage_kind"),
                        )
                    },
                )
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.4f,
                    valueWeight = 0.6f,
                    stackWidthThreshold = 260.dp,
                    label = { labelModifier ->
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_foliage_species_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = speciesName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                            modifier = valueModifier.testTag("build_shape_foliage_species"),
                        )
                    },
                )
                ThemedAdaptiveKeyValueRow(
                    labelWeight = 0.4f,
                    valueWeight = 0.6f,
                    stackWidthThreshold = 260.dp,
                    label = { labelModifier ->
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_shape_foliage_canopy_label),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                            modifier = labelModifier,
                        )
                    },
                    value = { valueModifier ->
                        Text(
                            text = canopyStyleLabel,
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurface,
                            modifier = valueModifier.testTag("build_shape_foliage_canopy"),
                        )
                    },
                )
            }
        }
        return
    }

    val initialIsSculpt = !isMeshObject && sculptInfo?.kind == SculptKind.SCULPT
    var isSculptMode by remember(selectedObject.localId, initialIsSculpt, historyRevision, resetRevision) {
        mutableStateOf(initialIsSculpt)
    }

    var sculptUuid by remember(selectedObject.localId, sculptInfo, historyRevision, resetRevision) {
        mutableStateOf(
            sculptInfo?.takeIf { it.kind == SculptKind.SCULPT }?.assetId?.toString().orEmpty(),
        )
    }
    var pickedSculptName by remember(selectedObject.localId, sculptInfo, historyRevision, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var sculptUuidError by remember(selectedObject.localId, sculptInfo, historyRevision, resetRevision) {
        mutableStateOf<String?>(null)
    }
    var sculptStitching by remember(selectedObject.localId, sculptInfo, historyRevision, resetRevision) {
        mutableIntStateOf(BuildStudioShapeLogic.decodeStitchingCode(sculptInfo))
    }
    var sculptMirror by remember(selectedObject.localId, sculptInfo, historyRevision, resetRevision) {
        mutableStateOf(BuildStudioShapeLogic.decodeMirrorFlag(sculptInfo))
    }
    var sculptInvert by remember(selectedObject.localId, sculptInfo, historyRevision, resetRevision) {
        mutableStateOf(BuildStudioShapeLogic.decodeInvertFlag(sculptInfo))
    }

    val hasShapeDraftEdits = hasBufferedShapeEdits(
        draftParams = shapeParams,
        baselineParams = selectedObject.params,
        draftSculpt = sculptInfo,
        baselineSculpt = selectedObject.sculpt,
        isMeshObject = isMeshObject,
        isSculptMode = isSculptMode,
        sculptUuid = sculptUuid,
        sculptStitching = sculptStitching,
        sculptMirror = sculptMirror,
        sculptInvert = sculptInvert,
    )
    LaunchedEffect(hasShapeDraftEdits) {
        onBufferedEditsDirtyChange(hasShapeDraftEdits)
    }
    DisposableEffect(selectedObject.localId) {
        onDispose { onBufferedEditsDirtyChange(false) }
    }

    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_uuid_error)
    val sculptPickerTitle = stringResource(BuildStudioR.string.world_build_studio_sculpt_map_picker_title)
    val sculptUpdatedMsg = stringResource(BuildStudioR.string.world_build_studio_sculpt_status_updated)
    val shapeCopiedStatus = stringResource(BuildStudioR.string.world_build_studio_shape_copied_status)
    val shapePastedStatus = stringResource(BuildStudioR.string.world_build_studio_shape_pasted_status)
    val shapeCopyMeshUnsupportedMsg = stringResource(BuildStudioR.string.world_build_studio_shape_copy_mesh_unsupported)
    val shapeCopyInvalidSculptMsg = stringResource(BuildStudioR.string.world_build_studio_shape_copy_invalid_sculpt)
    var showLocalMeshManager by rememberSaveable(selectedObject.localId) { mutableStateOf(false) }
    val hasLocalMeshOverride = (selectedObject.sculpt?.assetId ?: sculptInfo?.assetId)?.let(
        LocalMeshRegistry::isLocalMeshId,
    ) == true

    if (host != null) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_shape_local_mesh_card"),
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_local_mesh_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = frostedCs.onSurface,
                )
                Text(
                    text = if (hasLocalMeshOverride) {
                        stringResource(BuildStudioR.string.world_local_mesh_override_active_hint)
                    } else {
                        stringResource(BuildStudioR.string.world_local_mesh_entry_hint)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = frostedCs.onSurfaceVariant,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                ) {
                    ThemedButton(
                        onClick = { showLocalMeshManager = true },
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_shape_open_local_mesh_button"),
                    ) {
                        Text(text = viewerStringResource("world_local_mesh_open_action", "Local Mesh (L\$0)"))
                    }
                    if (hasLocalMeshOverride) {
                        ThemedButton(
                            onClick = {
                                if (host.localMeshController.clearLocalMeshOverride(selectedObject.localId)) {
                                    onStatus(
                                        resources.getString(BuildStudioR.string.world_local_mesh_cleared_status),
                                        false,
                                    )
                                }
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("build_shape_clear_local_mesh_button"),
                        ) {
                            Text(text = stringResource(BuildStudioR.string.world_local_mesh_clear_action))
                        }
                    }
                }
            }
        }
    }

    if (showLocalMeshManager && host != null) {
        LocalMeshManagerSheet(
            host = host,
            onDismiss = { showLocalMeshManager = false },
            initialTargetMode = LocalMeshTargetMode.SELECTED_PRIM,
            initialTargetLocalId = selectedObject.localId,
        )
    }

    if (isMeshObject) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_shape_mesh_readonly_notice"),
        ) {
            val innerCs = MaterialTheme.colorScheme
            Text(
                text = stringResource(BuildStudioR.string.world_build_studio_shape_mesh_read_only),
                style = MaterialTheme.typography.bodyMedium,
                color = innerCs.onSurfaceVariant,
            )
        }
    } else if (!canModifyObject) {
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("build_shape_readonly_notice"),
        ) {
            val surfaceCs = MaterialTheme.colorScheme
            Text(
                text = readOnlyMsg,
                style = MaterialTheme.typography.bodyMedium,
                color = surfaceCs.onSurfaceVariant,
            )
        }
    }

    val coreExpanded = sectionState.isExpanded(BuildStudioSectionIds.SHAPE_CORE)
    val hollowActiveCount = BuildStudioSectionBadges.nonDefaultHollowCount(shapeParams)
    ThemedAccordionSection(
        title = viewerStringResource("world_build_section_shape_core", "Core Shape"),
        expanded = coreExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.SHAPE_CORE) },
        activeCount = if (!coreExpanded) hollowActiveCount else 0,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_CORE),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_CORE)),
    ) {
        AdaptiveActionButtonGroup(
            horizontalSpacing = density.listSpacing,
        ) { buttonModifier ->
            ThemedButton(
                enabled = !isMeshObject,
                onClick = {
                    when (
                        val result = BuildStudioShapeLogic.copyShape(
                            shapeParams = shapeParams,
                            isSculptMode = isSculptMode,
                            sculptInfo = sculptInfo,
                            sculptUuidInput = sculptUuid,
                            sculptStitching = sculptStitching,
                            sculptMirror = sculptMirror,
                            sculptInvert = sculptInvert,
                            isMeshObject = isMeshObject,
                        )
                    ) {
                        is BuildStudioShapeLogic.CopyShapeResult.Copied -> {
                            updateShapeClipboard(result.clipboard)
                            onStatus(shapeCopiedStatus, false)
                        }

                        BuildStudioShapeLogic.CopyShapeResult.MeshUnsupported -> {
                            onStatus(shapeCopyMeshUnsupportedMsg, true)
                        }

                        BuildStudioShapeLogic.CopyShapeResult.InvalidSculptMap -> {
                            sculptUuidError = invalidUuidMsg
                            onStatus(shapeCopyInvalidSculptMsg, true)
                        }
                    }
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_copy_shape"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_copy_shape),
                    modifier = Modifier.padding(start = density.compactSpacing),
                )
            }
            ThemedButton(
                enabled = canEdit && effectiveShapeClipboard.hasShape,
                onClick = {
                    val plan = BuildStudioShapeLogic.planPasteShape(
                        clipboard = effectiveShapeClipboard,
                        currentSculpt = sculptInfo,
                    ) ?: return@ThemedButton
                    val shouldUpdateShape = !plan.shouldUpdateSculpt ||
                        plan.params != selectedObject.params ||
                        plan.params != shapeParams
                    val shapeOk = if (shouldUpdateShape) {
                        backend.updateObjectShape(
                            selectedObject.localId,
                            plan.params,
                            onError = { onStatus(it, true) },
                        )
                    } else {
                        true
                    }
                    if (shapeOk) {
                        val sculptOk = if (plan.shouldUpdateSculpt) {
                            backend.updateObjectSculpt(
                                selectedObject.localId,
                                plan.targetSculpt,
                                onError = { onStatus(it, true) },
                            )
                        } else {
                            true
                        }
                        if (sculptOk) {
                            isSculptMode = plan.targetSculpt != null
                            sculptUuid = plan.targetSculpt?.assetId?.toString().orEmpty()
                            pickedSculptName = null
                            sculptUuidError = null
                            sculptStitching = BuildStudioShapeLogic.decodeStitchingCode(plan.targetSculpt)
                            sculptMirror = BuildStudioShapeLogic.decodeMirrorFlag(plan.targetSculpt)
                            sculptInvert = BuildStudioShapeLogic.decodeInvertFlag(plan.targetSculpt)
                            if (plan.shouldUpdateSculpt) {
                                onSculptInfoChange(plan.targetSculpt)
                            }
                            onRecordShapeEdit?.invoke(
                                plan.params,
                                if (plan.shouldUpdateSculpt) plan.targetSculpt else sculptInfo,
                            )
                            onShapeParamsChange(plan.params)
                            onStatus(shapePastedStatus, false)
                        }
                    }
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_paste_shape"),
            ) {
                Icon(
                    imageVector = BuildStudioPasteIcon,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_paste_shape),
                    modifier = Modifier.padding(start = density.compactSpacing),
                )
            }
        }

        ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_section_prim_type_preset))
        ThemedRadioChipGroup(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
        ) {
            for (preset in PrimPreset.entries) {
                RadioChip(
                    selected = !isSculptMode &&
                        shapeParams.pathCurve == preset.pathCurve &&
                        (shapeParams.profileCurve and BuildStudioShapeLogic.PROFILE_CURVE_MASK) == preset.profileCurve,
                    enabled = canEdit,
                    onClick = {
                        val nextParams = BuildStudioShapeLogic.applyPresetPreservingHollow(shapeParams, preset)
                        val clearingSculpt = sculptInfo?.kind == SculptKind.SCULPT
                        val shapeOk = backend.updateObjectShape(
                            selectedObject.localId,
                            nextParams,
                            onError = { onStatus(it, true) },
                        )
                        if (shapeOk) {
                            val sculptOk = if (clearingSculpt) {
                                backend.updateObjectSculpt(
                                    selectedObject.localId,
                                    null,
                                    onError = { onStatus(it, true) },
                                )
                            } else {
                                true
                            }
                            if (sculptOk) {
                                isSculptMode = false
                                if (clearingSculpt) {
                                    onSculptInfoChange(null)
                                }
                                onRecordShapeEdit?.invoke(nextParams, if (clearingSculpt) null else sculptInfo)
                                onShapeParamsChange(nextParams)
                                onStatus(
                                    resources.getString(
                                        ViewerResourceBridge.stringResByName("world_build_studio_status_changed_shape", "Changed shape to %1\$s"),
                                        resources.getString(preset.labelRes()),
                                    ),
                                    false,
                                )
                            }
                        }
                    },
                    label = { Text(stringResource(preset.labelRes())) },
                    modifier = Modifier.testTag("build_prim_preset_${preset.name.lowercase()}"),
                )
            }
            RadioChip(
                selected = isSculptMode,
                enabled = canEdit,
                onClick = { isSculptMode = true },
                label = { Text(stringResource(BuildStudioR.string.world_build_studio_prim_type_sculpted)) },
                modifier = Modifier.testTag("build_prim_preset_sculpted"),
            )
        }

        if (isSculptMode && !isMeshObject) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("build_sculpt_controls"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sculpt_map_label))
                val resolvedSculptName = remember(assetDisplayNames, sculptUuid, pickedSculptName) {
                    pickedSculptName ?: BuildStudioTextureLogic.resolveAssetDisplayName(
                        assetDisplayNames,
                        BuildStudioTextureLogic.parseRequiredUuid(sculptUuid),
                    )
                }
                if (!resolvedSculptName.isNullOrBlank()) {
                    Text(
                        text = resolvedSculptName,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.primary,
                        modifier = Modifier.testTag("build_sculpt_map_name"),
                    )
                }
                ThemedTextField(
                    value = sculptUuid,
                    onValueChange = {
                        sculptUuid = it
                        pickedSculptName = null
                        sculptUuidError = null
                    },
                    label = { Text(stringResource(BuildStudioR.string.world_build_studio_sculpt_map_label)) },
                    singleLine = true,
                    enabled = canEdit,
                    isError = sculptUuidError != null,
                    errorMessage = sculptUuidError,
                    supportingText = sculptUuidError?.let { err -> { Text(err) } },
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                        .testTag("build_sculpt_map_uuid"),
                )
                ThemedButton(
                    enabled = canEdit,
                    variant = ThemedButtonVariant.OUTLINED,
                    onClick = {
                        onOpenAssetPicker(InventoryActionLogic.ASSET_TEXTURE, sculptPickerTitle) { pickedId, pickedName ->
                            sculptUuid = pickedId.toString()
                            pickedSculptName = pickedName
                            sculptUuidError = null
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_sculpt_pick_texture"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_sculpt_map_pick))
                }

                ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sculpt_stitching))
                ThemedRadioChipGroup(
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.listSpacing,
                ) {
                    for (stitching in SculptStitchingType.entries) {
                        RadioChip(
                            selected = sculptStitching == stitching.code,
                            enabled = canEdit,
                            onClick = { sculptStitching = stitching.code },
                            label = { Text(stringResource(stitching.labelRes)) },
                            modifier = Modifier.testTag(stitching.testTag),
                        )
                    }
                }

                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_sculpt_mirror),
                    checked = sculptMirror,
                    enabled = canEdit,
                    onCheckedChange = { sculptMirror = it },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_sculpt_mirror"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_sculpt_invert),
                    checked = sculptInvert,
                    enabled = canEdit,
                    onCheckedChange = { sculptInvert = it },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_sculpt_invert"),
                )

                ThemedButton(
                    enabled = canEdit,
                    onClick = {
                        val parsedId = BuildStudioTextureLogic.parseRequiredUuid(sculptUuid)
                        val isNil = parsedId == null || (parsedId.mostSignificantBits == 0L && parsedId.leastSignificantBits == 0L)
                        if (isNil) {
                            sculptUuidError = invalidUuidMsg
                            onStatus(invalidUuidMsg, true)
                            return@ThemedButton
                        }
                        sculptUuidError = null
                        val nextSculpt = SculptInfo(
                            assetId = parsedId,
                            type = BuildStudioShapeLogic.encodeSculptType(
                                stitchingCode = sculptStitching,
                                mirror = sculptMirror,
                                invert = sculptInvert,
                            ),
                        )
                        if (backend.updateObjectSculpt(selectedObject.localId, nextSculpt, onError = { onStatus(it, true) })) {
                            onSculptInfoChange(nextSculpt)
                            onRecordShapeEdit?.invoke(shapeParams, nextSculpt)
                            onStatus(sculptUpdatedMsg, false)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_apply_sculpt"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_sculpt_apply))
                }
            }
        } else {
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_hollow),
                value = shapeParams.profileHollow,
                range = 0f..0.95f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
                modifier = Modifier.testTag("build_shape_slider_hollow"),
            ) {
                onShapeParamsChange(shapeParams.copy(profileHollow = it))
            }

            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_hollow_shape))
            ThemedRadioChipGroup(
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            ) {
                val activeHollowBits = shapeParams.profileCurve and BuildStudioShapeLogic.HOLLOW_SHAPE_MASK
                for (hollowShape in PrimHollowShape.entries) {
                    RadioChip(
                        selected = activeHollowBits == hollowShape.bits,
                        enabled = canEdit,
                        onClick = {
                            onShapeParamsChange(BuildStudioShapeLogic.withHollowShape(shapeParams, hollowShape))
                        },
                        label = { Text(stringResource(hollowShape.labelRes)) },
                        modifier = Modifier.testTag(hollowShape.testTag),
                    )
                }
            }
        }
    }

    if (!isSculptMode) {
        if (BuildStudioShapeLogic.isCircularPathPrim(shapeParams)) {
            val circularExpanded = sectionState.isExpanded(BuildStudioSectionIds.SHAPE_CIRCULAR_PATH)
            val circularActiveCount = BuildStudioSectionBadges.nonDefaultCircularPathSliderCount(shapeParams)
            ThemedAccordionSection(
                title = viewerStringResource("world_build_section_shape_circular_path", "Circular Path"),
                expanded = circularExpanded,
                onToggle = { sectionState.toggle(BuildStudioSectionIds.SHAPE_CIRCULAR_PATH) },
                activeCount = if (!circularExpanded) circularActiveCount else 0,
                activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_CIRCULAR_PATH),
                modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_CIRCULAR_PATH)),
            ) {
                ShapeSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_hole_size_x),
                    value = shapeParams.pathScaleX,
                    range = BuildStudioShapeLogic.HOLE_SIZE_X_RANGE,
                    defaultValue = 1.0f,
                    host = host,
                    enabled = canEdit,
                    modifier = Modifier.testTag("build_shape_slider_hole_size_x"),
                ) {
                    onShapeParamsChange(shapeParams.copy(pathScaleX = it))
                }
                ShapeSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_hole_size_y),
                    value = shapeParams.pathScaleY,
                    range = BuildStudioShapeLogic.HOLE_SIZE_Y_RANGE,
                    defaultValue = 0.25f,
                    host = host,
                    enabled = canEdit,
                    modifier = Modifier.testTag("build_shape_slider_hole_size_y"),
                ) {
                    onShapeParamsChange(shapeParams.copy(pathScaleY = it))
                }
                ShapeSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_revolutions),
                    value = shapeParams.revolutions,
                    range = BuildStudioShapeLogic.REVOLUTIONS_RANGE,
                    defaultValue = 1.0f,
                    host = host,
                    enabled = canEdit,
                    modifier = Modifier.testTag("build_shape_slider_revolutions"),
                ) {
                    onShapeParamsChange(shapeParams.copy(revolutions = it))
                }
                ShapeSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_radius_offset),
                    value = shapeParams.radiusOffset,
                    range = BuildStudioShapeLogic.RADIUS_OFFSET_RANGE,
                    defaultValue = 0.0f,
                    host = host,
                    enabled = canEdit,
                    modifier = Modifier.testTag("build_shape_slider_radius_offset"),
                ) {
                    onShapeParamsChange(shapeParams.copy(radiusOffset = it))
                }
                ShapeSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_skew),
                    value = shapeParams.skew,
                    range = BuildStudioShapeLogic.SKEW_RANGE,
                    defaultValue = 0.0f,
                    host = host,
                    enabled = canEdit,
                    modifier = Modifier.testTag("build_shape_slider_skew"),
                ) {
                    onShapeParamsChange(shapeParams.copy(skew = it))
                }
            }
        }

        val pathCutExpanded = sectionState.isExpanded(BuildStudioSectionIds.SHAPE_PATH_CUT)
        val pathCutActiveCount = BuildStudioSectionBadges.nonDefaultCutSliderCount(shapeParams)
        ThemedAccordionSection(
            title = viewerStringResource("world_build_section_shape_path_cut", "Path Cut"),
            expanded = pathCutExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.SHAPE_PATH_CUT) },
            activeCount = if (!pathCutExpanded) pathCutActiveCount else 0,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_PATH_CUT),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_PATH_CUT)),
        ) {
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_path_cut_begin),
                value = shapeParams.pathBegin,
                range = 0f..0.95f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(pathBegin = minOf(it, shapeParams.pathEnd - 0.02f)))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_path_cut_end),
                value = shapeParams.pathEnd,
                range = 0.05f..1f,
                defaultValue = 1f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(pathEnd = maxOf(it, shapeParams.pathBegin + 0.02f)))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_profile_cut_begin),
                value = shapeParams.profileBegin,
                range = 0f..0.95f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(profileBegin = minOf(it, shapeParams.profileEnd - 0.02f)))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_profile_cut_end),
                value = shapeParams.profileEnd,
                range = 0.05f..1f,
                defaultValue = 1f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(profileEnd = maxOf(it, shapeParams.profileBegin + 0.02f)))
            }
        }

        val twistTaperExpanded = sectionState.isExpanded(BuildStudioSectionIds.SHAPE_TWIST_TAPER)
        val twistTaperActiveCount = BuildStudioSectionBadges.nonDefaultTwistTaperSliderCount(shapeParams)
        ThemedAccordionSection(
            title = viewerStringResource("world_build_section_shape_twist_taper", "Twist & Taper"),
            expanded = twistTaperExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.SHAPE_TWIST_TAPER) },
            activeCount = if (!twistTaperExpanded) twistTaperActiveCount else 0,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_TWIST_TAPER),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_TWIST_TAPER)),
        ) {
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_twist),
                value = shapeParams.twist,
                range = -1f..1f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(twist = it))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_twist_begin),
                value = shapeParams.twistBegin,
                range = -1f..1f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(twistBegin = it))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_taper_x),
                value = shapeParams.taperX,
                range = -1f..1f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(taperX = it))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_taper_y),
                value = shapeParams.taperY,
                range = -1f..1f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(taperY = it))
            }
        }

        val shearExpanded = sectionState.isExpanded(BuildStudioSectionIds.SHAPE_SHEAR)
        val shearActiveCount = BuildStudioSectionBadges.nonDefaultShearSliderCount(shapeParams)
        ThemedAccordionSection(
            title = viewerStringResource("world_build_section_shape_shear", "Shear"),
            expanded = shearExpanded,
            onToggle = { sectionState.toggle(BuildStudioSectionIds.SHAPE_SHEAR) },
            activeCount = if (!shearExpanded) shearActiveCount else 0,
            activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.SHAPE_SHEAR),
            modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.SHAPE_SHEAR)),
        ) {
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_top_shear_x),
                value = shapeParams.shearX,
                range = -0.5f..0.5f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(shearX = it))
            }
            ShapeSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_top_shear_y),
                value = shapeParams.shearY,
                range = -0.5f..0.5f,
                defaultValue = 0f,
                host = host,
                enabled = canEdit,
            ) {
                onShapeParamsChange(shapeParams.copy(shearY = it))
            }
        }

        ThemedButton(
            enabled = canEdit,
            onClick = {
                if (backend.updateObjectShape(selectedObject.localId, shapeParams, onError = { onStatus(it, true) })) {
                    onBufferedEditsDirtyChange(false)
                    onRecordShapeEdit?.invoke(shapeParams, sculptInfo)
                    onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_sent_shape_update), false)
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("build_apply_shape"),
        ) { Text(stringResource(BuildStudioR.string.world_build_studio_apply_shape_parameters)) }
    }
}
