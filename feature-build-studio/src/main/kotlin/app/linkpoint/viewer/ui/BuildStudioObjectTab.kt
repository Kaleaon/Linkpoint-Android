package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.BuildTransformClipboard
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveInputActionRow
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun BuildStudioObjectTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    liveSelectedObject: SimObject?,
    effectiveSelectedIds: List<Long>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    inspectInfo: ObjectInspectInfo?,
    gridSettings: BuildGridSettings,
    posSizeDecimals: Int,
    rotDecimals: Int,
    isChildPrim: Boolean,
    isObjectLocked: Boolean,
    transformFields: BuildStudioTransformFields,
    extendedFields: BuildStudioExtendedFields,
    onSelectTab: (BuildStudioTab) -> Unit,
    onRecordEditTransition: (
        BuildEditKind,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost? = null,
    rlvaAllowsEdit: Boolean = true,
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit = { transform ->
        host?.updateBuildGridSettings(transform)
    },
    onBufferedMetadataDirtyChange: (Boolean) -> Unit = {},
    transformClipboard: BuildTransformClipboard? = null,
    onTransformClipboardChange: ((BuildTransformClipboard) -> Unit)? = null,
    resetRevision: Int = 0,
    selectedReferenceLocalId: Long? = null,
    onSelectReferenceLocalId: ((Long) -> Unit)? = null,
    sectionState: BuildStudioSectionState = rememberBuildStudioSectionState(),
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val canMutate = backend.canMutate && rlvaAllowsEdit
    val inspectName = inspectInfo?.name
    val inspectDescription = inspectInfo?.description
    val defaultObjectName = viewerStringResource("world_object_fallback_name", "Object #%1\$d", selectedObject.localId)
    val baselineName = inspectName ?: defaultObjectName
    val baselineDesc = inspectDescription.orEmpty()
    var committedName by remember(selectedObject.localId, inspectName, defaultObjectName) {
        mutableStateOf(baselineName)
    }
    var committedDesc by remember(selectedObject.localId, inspectDescription) {
        mutableStateOf(baselineDesc)
    }
    var name by remember(selectedObject.localId, inspectName, defaultObjectName, resetRevision) {
        mutableStateOf(committedName)
    }
    var desc by remember(selectedObject.localId, inspectDescription, resetRevision) {
        mutableStateOf(committedDesc)
    }
    val hasBufferedMetadataEdits = name != committedName || desc != committedDesc
    androidx.compose.runtime.LaunchedEffect(hasBufferedMetadataEdits) {
        onBufferedMetadataDirtyChange(hasBufferedMetadataEdits)
    }
    androidx.compose.runtime.DisposableEffect(selectedObject.localId) {
        onDispose { onBufferedMetadataDirtyChange(false) }
    }
    val invalidNumberMsg = stringResource(BuildStudioR.string.world_build_studio_invalid_number_error)
    val fixInvalidNumbersStatus = stringResource(BuildStudioR.string.world_build_studio_fix_invalid_numbers_status)
    val gridOptionsSavedStatus = stringResource(BuildStudioR.string.world_build_studio_grid_options_saved_status)
    var localChosenReferenceLocalId by remember(effectiveSelectedIds) {
        mutableStateOf(effectiveSelectedIds.lastOrNull())
    }
    val activeReferenceLocalId = if (onSelectReferenceLocalId != null) {
        selectedReferenceLocalId
    } else {
        localChosenReferenceLocalId
    }
    val resolvedReferenceLocalId = activeReferenceLocalId?.takeIf { it in effectiveSelectedIds }
        ?: effectiveSelectedIds.lastOrNull()
    val referenceObject = remember(resolvedReferenceLocalId, backend.sceneVersion) {
        resolvedReferenceLocalId?.let { backend.getObject(it) }
    }
    var localClipboard by remember { mutableStateOf(BuildTransformClipboard()) }
    val activeTransformClipboard = when {
        transformClipboard != null -> transformClipboard
        host != null -> host.buildTransformClipboard.collectAsStateWithLifecycle().value
        else -> localClipboard
    }
    val updateClipboard: ((BuildTransformClipboard) -> BuildTransformClipboard) -> Unit = { update ->
        when {
            onTransformClipboardChange != null -> onTransformClipboardChange(update(activeTransformClipboard))
            host != null -> host.buildTransformClipboard.value = update(host.buildTransformClipboard.value)
            else -> localClipboard = update(localClipboard)
        }
    }
    val copiedPosStatus = stringResource(BuildStudioR.string.world_build_studio_position_copied)
    val pastedPosStatus = stringResource(BuildStudioR.string.world_build_studio_position_pasted)
    val copiedSizeStatus = stringResource(BuildStudioR.string.world_build_studio_size_copied)
    val pastedSizeStatus = stringResource(BuildStudioR.string.world_build_studio_size_pasted)
    val sizeRatioLockedStatus = stringResource(BuildStudioR.string.world_build_studio_size_ratio_locked_status)
    val sizeRatioUnlockedStatus = stringResource(BuildStudioR.string.world_build_studio_size_ratio_unlocked_status)
    val copiedRotStatus = stringResource(BuildStudioR.string.world_build_studio_rotation_copied)
    val pastedRotStatus = stringResource(BuildStudioR.string.world_build_studio_rotation_pasted)
    val lockedNoticeMsg = stringResource(BuildStudioR.string.world_build_studio_locked_notice)
    val lockedStatusMsg = stringResource(BuildStudioR.string.world_build_studio_locked_status)
    val unlockedStatusMsg = stringResource(BuildStudioR.string.world_build_studio_unlocked_status)

    val transformExpanded = sectionState.isExpanded(BuildStudioSectionIds.OBJECT_TRANSFORM)
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_object_transform),
        expanded = transformExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.OBJECT_TRANSFORM) },
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.OBJECT_TRANSFORM)),
    ) {
        BuildStudioGridFrameSection(
            backend = backend,
            gridSettings = gridSettings,
            effectiveSelectedIds = effectiveSelectedIds,
            propsMap = propsMap,
            selectedReferenceLocalId = resolvedReferenceLocalId,
            enabled = !isObjectLocked,
            gridOptionsSavedStatus = gridOptionsSavedStatus,
            onSelectReferenceLocalId = { localId ->
                if (onSelectReferenceLocalId != null) {
                    onSelectReferenceLocalId(localId)
                } else {
                    localChosenReferenceLocalId = localId
                }
            },
            onUpdateGridSettings = onUpdateGridSettings,
            onStatus = onStatus,
            host = host,
        )

        if (isObjectLocked) {
            Text(
                text = lockedNoticeMsg,
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
                modifier = Modifier
                    .linkpointAssertiveAlert()
                    .testTag("build_locked_notice"),
            )
        }

        val positionSectionTitle = when (gridSettings.frame) {
            BuildCoordinateFrame.WORLD -> stringResource(
                if (isChildPrim) {
                    BuildStudioR.string.world_build_studio_local_offset_section
                } else {
                    BuildStudioR.string.world_build_studio_region_pos_section
                },
            )

            BuildCoordinateFrame.LOCAL -> stringResource(BuildStudioR.string.world_build_studio_position_local_section)

            BuildCoordinateFrame.REFERENCE -> stringResource(BuildStudioR.string.world_build_studio_position_reference_section)
        }
        val snapLinearStepOption = if (gridSettings.snapEnabled) {
            val stepVal = gridSettings.effectiveLinearStepMeters
            AxisStepOption(
                step = stepVal,
                label = "${LocaleFormatters.formatTrimmedDecimal(stepVal.toDouble(), maxDecimals = 3)}m",
            )
        } else {
            null
        }
        val snapRotStepOption = if (gridSettings.snapEnabled) {
            val stepVal = gridSettings.rotationStepDegrees
            AxisStepOption(
                step = stepVal,
                label = "${LocaleFormatters.formatTrimmedDecimal(stepVal.toDouble(), maxDecimals = 2)}°",
            )
        } else {
            null
        }
        TransformSectionHeader(
            title = positionSectionTitle,
            copyContentDescription = stringResource(BuildStudioR.string.world_build_studio_copy_position_cd),
            pasteContentDescription = stringResource(BuildStudioR.string.world_build_studio_paste_position_cd),
            pasteEnabled = !isObjectLocked && activeTransformClipboard.position != null,
            copyTag = "build_copy_pos",
            pasteTag = "build_paste_pos",
            onCopy = {
                val parsedPx = LocaleFormatters.parseDecimalFloat(transformFields.px)
                val parsedPy = LocaleFormatters.parseDecimalFloat(transformFields.py)
                val parsedPz = LocaleFormatters.parseDecimalFloat(transformFields.pz)
                transformFields.errors = transformFields.errors.copy(
                    px = if (parsedPx == null) invalidNumberMsg else null,
                    py = if (parsedPy == null) invalidNumberMsg else null,
                    pz = if (parsedPz == null) invalidNumberMsg else null,
                )
                if (parsedPx == null || parsedPy == null || parsedPz == null) {
                    onStatus(fixInvalidNumbersStatus, true)
                } else {
                    updateClipboard { it.copy(position = Vec3(parsedPx, parsedPy, parsedPz)) }
                    onStatus(copiedPosStatus, false)
                }
            },
            onPaste = {
                val copied = activeTransformClipboard.position ?: return@TransformSectionHeader
                transformFields.px = LocaleFormatters.formatDecimal(copied.x, decimals = posSizeDecimals)
                transformFields.py = LocaleFormatters.formatDecimal(copied.y, decimals = posSizeDecimals)
                transformFields.pz = LocaleFormatters.formatDecimal(copied.z, decimals = posSizeDecimals)
                transformFields.errors = transformFields.errors.copy(px = null, py = null, pz = null)
                onStatus(pastedPosStatus, false)
            },
        )
        ResponsiveAxisTripleRow(
            firstValue = transformFields.px,
            onFirstChange = {
                transformFields.px = it
                if (transformFields.errors.px != null) transformFields.errors = transformFields.errors.copy(px = null)
            },
            firstLabel = "X",
            secondValue = transformFields.py,
            onSecondChange = {
                transformFields.py = it
                if (transformFields.errors.py != null) transformFields.errors = transformFields.errors.copy(py = null)
            },
            secondLabel = "Y",
            thirdValue = transformFields.pz,
            onThirdChange = {
                transformFields.pz = it
                if (transformFields.errors.pz != null) transformFields.errors = transformFields.errors.copy(pz = null)
            },
            thirdLabel = "Z",
            host = host,
            firstTag = "build_pos_x",
            secondTag = "build_pos_y",
            thirdTag = "build_pos_z",
            firstError = transformFields.errors.px,
            secondError = transformFields.errors.py,
            thirdError = transformFields.errors.pz,
            stepOptions = POSITION_SIZE_STEPS,
            overrideStepOption = snapLinearStepOption,
            decimals = posSizeDecimals,
            stepTagPrefix = "build_pos",
            enabled = !isObjectLocked,
            onCustomNudge = if (gridSettings.snapEnabled || gridSettings.frame != BuildCoordinateFrame.WORLD) {
                { axis, direction, step ->
                    val curObj = liveSelectedObject ?: selectedObject
                    val curPos = Vec3(
                        x = LocaleFormatters.parseDecimalFloat(transformFields.px) ?: curObj.position.x,
                        y = LocaleFormatters.parseDecimalFloat(transformFields.py) ?: curObj.position.y,
                        z = LocaleFormatters.parseDecimalFloat(transformFields.pz) ?: curObj.position.z,
                    )
                    val curRot = run {
                        val rx = LocaleFormatters.parseDecimalFloat(transformFields.rx)
                        val ry = LocaleFormatters.parseDecimalFloat(transformFields.ry)
                        val rz = LocaleFormatters.parseDecimalFloat(transformFields.rz)
                        if (rx != null && ry != null && rz != null) {
                            Quat.fromEulerDegrees(rx, ry, rz)
                        } else {
                            curObj.rotation
                        }
                    }
                    val refTransform = referenceObject?.let { backend.worldTransform(it) ?: (it.position to it.rotation) }
                    val basis = BuildTransformGridSolver.resolveFrameBasis(
                        frame = gridSettings.frame,
                        objectPosition = curPos,
                        objectRotation = curRot,
                        referencePosition = refTransform?.first,
                        referenceRotation = refTransform?.second,
                    )
                    val nextPos = BuildTransformGridSolver.nudgePositionAlongFrameAxis(
                        worldPosition = curPos,
                        axis = axis,
                        direction = direction,
                        basis = basis,
                        stepMeters = step,
                        settings = gridSettings,
                    )
                    transformFields.px = LocaleFormatters.formatDecimal(nextPos.x, decimals = posSizeDecimals)
                    transformFields.py = LocaleFormatters.formatDecimal(nextPos.y, decimals = posSizeDecimals)
                    transformFields.pz = LocaleFormatters.formatDecimal(nextPos.z, decimals = posSizeDecimals)
                    transformFields.errors = transformFields.errors.copy(px = null, py = null, pz = null)
                }
            } else {
                null
            },
        )
        BuildStudioSizeSection(
            host = host,
            transformFields = transformFields,
            gridSettings = gridSettings,
            decimals = posSizeDecimals,
            copiedSize = activeTransformClipboard.size,
            isObjectLocked = isObjectLocked,
            invalidNumberMsg = invalidNumberMsg,
            fixInvalidNumbersStatus = fixInvalidNumbersStatus,
            copiedSizeStatus = copiedSizeStatus,
            pastedSizeStatus = pastedSizeStatus,
            sizeRatioLockedStatus = sizeRatioLockedStatus,
            sizeRatioUnlockedStatus = sizeRatioUnlockedStatus,
            onCopySize = { size -> updateClipboard { it.copy(size = size) } },
            onUpdateGridSettings = onUpdateGridSettings,
            onStatus = onStatus,
        )
        TransformSectionHeader(
            title = stringResource(BuildStudioR.string.world_build_studio_rotation_section),
            copyContentDescription = stringResource(BuildStudioR.string.world_build_studio_copy_rotation_cd),
            pasteContentDescription = stringResource(BuildStudioR.string.world_build_studio_paste_rotation_cd),
            pasteEnabled = !isObjectLocked && activeTransformClipboard.rotationDegrees != null,
            copyTag = "build_copy_rot",
            pasteTag = "build_paste_rot",
            onCopy = {
                val parsedRx = LocaleFormatters.parseDecimalFloat(transformFields.rx)
                val parsedRy = LocaleFormatters.parseDecimalFloat(transformFields.ry)
                val parsedRz = LocaleFormatters.parseDecimalFloat(transformFields.rz)
                transformFields.errors = transformFields.errors.copy(
                    rx = if (parsedRx == null) invalidNumberMsg else null,
                    ry = if (parsedRy == null) invalidNumberMsg else null,
                    rz = if (parsedRz == null) invalidNumberMsg else null,
                )
                if (parsedRx == null || parsedRy == null || parsedRz == null) {
                    onStatus(fixInvalidNumbersStatus, true)
                } else {
                    updateClipboard { it.copy(rotationDegrees = Vec3(parsedRx, parsedRy, parsedRz)) }
                    onStatus(copiedRotStatus, false)
                }
            },
            onPaste = {
                val copied = activeTransformClipboard.rotationDegrees ?: return@TransformSectionHeader
                transformFields.rx = LocaleFormatters.formatDecimal(copied.x, decimals = rotDecimals)
                transformFields.ry = LocaleFormatters.formatDecimal(copied.y, decimals = rotDecimals)
                transformFields.rz = LocaleFormatters.formatDecimal(copied.z, decimals = rotDecimals)
                transformFields.errors = transformFields.errors.copy(rx = null, ry = null, rz = null)
                onStatus(pastedRotStatus, false)
            },
        )
        ResponsiveAxisTripleRow(
            firstValue = transformFields.rx,
            onFirstChange = {
                transformFields.rx = it
                if (transformFields.errors.rx != null) transformFields.errors = transformFields.errors.copy(rx = null)
            },
            firstLabel = viewerStringResource("world_build_studio_rot_x", "Rot X"),
            secondValue = transformFields.ry,
            onSecondChange = {
                transformFields.ry = it
                if (transformFields.errors.ry != null) transformFields.errors = transformFields.errors.copy(ry = null)
            },
            secondLabel = viewerStringResource("world_build_studio_rot_y", "Rot Y"),
            thirdValue = transformFields.rz,
            onThirdChange = {
                transformFields.rz = it
                if (transformFields.errors.rz != null) transformFields.errors = transformFields.errors.copy(rz = null)
            },
            thirdLabel = viewerStringResource("world_build_studio_rot_z", "Rot Z"),
            host = host,
            firstTag = "build_rot_x",
            secondTag = "build_rot_y",
            thirdTag = "build_rot_z",
            firstError = transformFields.errors.rx,
            secondError = transformFields.errors.ry,
            thirdError = transformFields.errors.rz,
            stepOptions = ROTATION_STEPS,
            overrideStepOption = snapRotStepOption,
            decimals = rotDecimals,
            stepTagPrefix = "build_rot",
            enabled = !isObjectLocked,
            onCustomNudge = if (gridSettings.snapEnabled) {
                { axis, direction, step ->
                    val raw = when (axis) {
                        TransformAxis.X -> transformFields.rx
                        TransformAxis.Y -> transformFields.ry
                        TransformAxis.Z -> transformFields.rz
                    }
                    val current = LocaleFormatters.parseDecimalFloat(raw) ?: 0f
                    val snapped = BuildTransformGridSolver.quantize(current + direction * step, step)
                    val formatted = LocaleFormatters.formatDecimal(snapped, decimals = rotDecimals)
                    when (axis) {
                        TransformAxis.X -> transformFields.rx = formatted
                        TransformAxis.Y -> transformFields.ry = formatted
                        TransformAxis.Z -> transformFields.rz = formatted
                    }
                }
            } else {
                null
            },
        )
        ThemedButton(
            enabled = canMutate && !isObjectLocked,
            onClick = {
                if (isObjectLocked) {
                    onStatus(lockedNoticeMsg, true)
                    return@ThemedButton
                }
                val parsedPx = LocaleFormatters.parseDecimalFloat(transformFields.px)
                val parsedPy = LocaleFormatters.parseDecimalFloat(transformFields.py)
                val parsedPz = LocaleFormatters.parseDecimalFloat(transformFields.pz)
                val parsedSx = LocaleFormatters.parseDecimalFloat(transformFields.sx)
                val parsedSy = LocaleFormatters.parseDecimalFloat(transformFields.sy)
                val parsedSz = LocaleFormatters.parseDecimalFloat(transformFields.sz)
                val parsedRx = LocaleFormatters.parseDecimalFloat(transformFields.rx)
                val parsedRy = LocaleFormatters.parseDecimalFloat(transformFields.ry)
                val parsedRz = LocaleFormatters.parseDecimalFloat(transformFields.rz)

                transformFields.errors = BuildTransformErrors(
                    px = if (parsedPx == null) invalidNumberMsg else null,
                    py = if (parsedPy == null) invalidNumberMsg else null,
                    pz = if (parsedPz == null) invalidNumberMsg else null,
                    sx = if (parsedSx == null) invalidNumberMsg else null,
                    sy = if (parsedSy == null) invalidNumberMsg else null,
                    sz = if (parsedSz == null) invalidNumberMsg else null,
                    rx = if (parsedRx == null) invalidNumberMsg else null,
                    ry = if (parsedRy == null) invalidNumberMsg else null,
                    rz = if (parsedRz == null) invalidNumberMsg else null,
                )

                if (parsedPx == null || parsedPy == null || parsedPz == null ||
                    parsedSx == null || parsedSy == null || parsedSz == null ||
                    parsedRx == null || parsedRy == null || parsedRz == null
                ) {
                    onStatus(fixInvalidNumbersStatus, true)
                    return@ThemedButton
                }

                val rawPos = Vec3(parsedPx, parsedPy, parsedPz)
                val rawEuler = Vec3(parsedRx, parsedRy, parsedRz)
                val rawScale = Vec3(
                    parsedSx.coerceIn(0.01f, 64f),
                    parsedSy.coerceIn(0.01f, 64f),
                    parsedSz.coerceIn(0.01f, 64f),
                )
                val snappedPos = if (gridSettings.snapEnabled && gridSettings.frame == BuildCoordinateFrame.WORLD) {
                    BuildTransformGridSolver.snapVec3(rawPos, gridSettings)
                } else {
                    rawPos
                }
                val snappedEuler = if (gridSettings.snapEnabled) {
                    BuildTransformGridSolver.snapRotationDegrees(rawEuler, gridSettings)
                } else {
                    rawEuler
                }
                val snappedScale = if (gridSettings.snapEnabled) {
                    BuildTransformGridSolver.snapSize(rawScale, gridSettings)
                } else {
                    rawScale
                }
                val targetQuat = Quat.fromEulerDegrees(
                    xDeg = snappedEuler.x,
                    yDeg = snappedEuler.y,
                    zDeg = snappedEuler.z,
                )
                val previousScale = extendedFields.lastAppliedSnapshot?.scale
                    ?: liveSelectedObject?.scale
                    ?: selectedObject.scale
                val refRot = referenceObject?.let {
                    (backend.worldTransform(it)?.second ?: it.rotation)
                }
                val stretchResult = BuildTransformGridSolver.computeStretchTransform(
                    currentPosition = snappedPos,
                    currentScale = previousScale,
                    targetScale = snappedScale,
                    objectRotation = targetQuat,
                    frame = gridSettings.frame,
                    referenceRotation = refRot,
                    stretchBothSides = gridSettings.stretchBothSides,
                )
                val targetPos = stretchResult.position
                val targetScale = stretchResult.scale

                val stretchedTe = if (gridSettings.stretchTextures && targetScale != previousScale) {
                    val baseTe = extendedFields.textureSnapshot.toTextureEntry()
                    val faceCount = (liveSelectedObject ?: selectedObject).resolvedFaceCount()
                    BuildTransformGridSolver.computeStretchedTextureEntry(
                        entry = baseTe,
                        previousScale = previousScale,
                        nextScale = targetScale,
                        faceCount = faceCount,
                    )
                } else {
                    null
                }
                val nextTexSnapshot = stretchedTe?.let { BuildTextureSnapshot.from(it) }

                val transformOk = backend.editObjectTransform(
                    localId = selectedObject.localId,
                    position = targetPos,
                    rotation = targetQuat,
                    scale = targetScale,
                ) { onStatus(it, true) }
                if (transformOk) {
                    // Offline edits commit synchronously and can clamp position to the sandbox bounds.
                    // Live edits remain optimistic until the simulator confirms their transform.
                    val appliedPosition = if (backend.isLiveSession) {
                        targetPos
                    } else {
                        backend.getObject(selectedObject.localId)?.position ?: targetPos
                    }
                    if (stretchedTe != null) {
                        val texOk = backend.updateObjectTextureEntry(selectedObject.localId, stretchedTe) {
                            onStatus(it, true)
                        }
                        if (!texOk) {
                            return@ThemedButton
                        }
                    }
                    transformFields.px = LocaleFormatters.formatDecimal(appliedPosition.x, decimals = posSizeDecimals)
                    transformFields.py = LocaleFormatters.formatDecimal(appliedPosition.y, decimals = posSizeDecimals)
                    transformFields.pz = LocaleFormatters.formatDecimal(appliedPosition.z, decimals = posSizeDecimals)
                    transformFields.sx = LocaleFormatters.formatDecimal(targetScale.x, decimals = posSizeDecimals)
                    transformFields.sy = LocaleFormatters.formatDecimal(targetScale.y, decimals = posSizeDecimals)
                    transformFields.sz = LocaleFormatters.formatDecimal(targetScale.z, decimals = posSizeDecimals)
                    transformFields.rx = LocaleFormatters.formatDecimal(snappedEuler.x, decimals = rotDecimals)
                    transformFields.ry = LocaleFormatters.formatDecimal(snappedEuler.y, decimals = rotDecimals)
                    transformFields.rz = LocaleFormatters.formatDecimal(snappedEuler.z, decimals = rotDecimals)
                    transformFields.reanchorScaleRatio(targetScale)
                    if (nextTexSnapshot != null) {
                        extendedFields.textureSnapshot = nextTexSnapshot
                    }
                    onRecordEditTransition(BuildEditKind.TRANSFORM, { it }) { base ->
                        base.copy(
                            position = appliedPosition,
                            rotationEulerDeg = snappedEuler,
                            scale = targetScale,
                            texture = nextTexSnapshot ?: base.texture,
                        )
                    }
                    onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_applied_transform), false)
                }
            },
            modifier =
            Modifier
                .fillMaxWidth()
                .defaultMinSize(
                    minHeight = 48.dp,
                ).testTag("build_apply_transform"),
        ) { Text(stringResource(BuildStudioR.string.world_build_studio_apply_transform)) }

        // Quick Permissions (Next Owner) matching approved Stitch mockup
        BuildStudioQuickPermissionsSection(
            backend = backend,
            selectedObject = selectedObject,
            inspectInfo = inspectInfo,
            onSelectTab = onSelectTab,
            onStatus = onStatus,
            host = host,
        )
    }

    val currentClickAction = liveSelectedObject?.clickAction ?: selectedObject.clickAction
    val metadataExpanded = sectionState.isExpanded(BuildStudioSectionIds.OBJECT_METADATA)
    val hasNonDefaultFlags = BuildStudioSectionBadges.hasNonDefaultObjectFlags(
        physics = extendedFields.physics,
        phantom = extendedFields.phantom,
        temporary = extendedFields.temporary,
        castShadows = extendedFields.castShadows,
        isObjectLocked = isObjectLocked,
        clickAction = currentClickAction,
        saleType = extendedFields.saleType,
    )
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_object_metadata),
        expanded = metadataExpanded,
        onToggle = { sectionState.toggle(BuildStudioSectionIds.OBJECT_METADATA) },
        hasActiveOverride = !metadataExpanded && hasNonDefaultFlags,
        activeBadgeTestTag = BuildStudioSectionTestTags.badge(BuildStudioSectionIds.OBJECT_METADATA),
        modifier = Modifier.testTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.OBJECT_METADATA)),
    ) {
        BuildStudioObjectNameDescSection(
            backend = backend,
            selectedObject = selectedObject,
            name = name,
            desc = desc,
            onNameChange = { name = it },
            onDescChange = { desc = it },
            onStatus = onStatus,
            onMetadataSaved = { savedName, savedDesc ->
                committedName = savedName
                committedDesc = savedDesc
            },
            host = host,
        )

        ThemedHorizontalDivider()
        BuildStudioPrimFlagsSection(
            backend = backend,
            selectedObject = selectedObject,
            inspectInfo = inspectInfo,
            extendedFields = extendedFields,
            isObjectLocked = isObjectLocked,
            rlvaAllowsEdit = rlvaAllowsEdit,
            lockedStatusMsg = lockedStatusMsg,
            unlockedStatusMsg = unlockedStatusMsg,
            onRecordEditTransition = onRecordEditTransition,
            onStatus = onStatus,
        )

        ThemedHorizontalDivider()
        BuildStudioClickActionSection(
            backend = backend,
            localId = selectedObject.localId,
            currentClickAction = currentClickAction,
            onStatus = onStatus,
        )

        BuildStudioObjectSaleSection(
            backend = backend,
            selectedObject = selectedObject,
            extendedFields = extendedFields,
            canMutate = canMutate,
            host = host,
            onRecordEditTransition = onRecordEditTransition,
            onStatus = onStatus,
        )
    }
}

@Composable
private fun BuildStudioObjectSaleSection(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    extendedFields: BuildStudioExtendedFields,
    canMutate: Boolean,
    host: ViewerHost?,
    onRecordEditTransition: (BuildEditKind, (BuildObjectSnapshot) -> BuildObjectSnapshot, (BuildObjectSnapshot) -> BuildObjectSnapshot) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val resources = LocalContext.current.resources
    ThemedSectionTitle(viewerStringResource("inventory_properties_for_sale", "For Sale"))
    ThemedRadioChipGroup(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) {
        listOf(
            0 to viewerStringResource("inventory_properties_sale_none", "Not for sale"),
            1 to viewerStringResource("inventory_properties_sale_original", "Original"),
            2 to viewerStringResource("inventory_properties_sale_copy", "Copy"),
            3 to viewerStringResource("inventory_properties_sale_contents", "Contents"),
        ).forEach { (code, label) ->
            RadioChip(
                selected = extendedFields.saleType == code,
                onClick = { extendedFields.saleType = code },
                label = { Text(label) },
            )
        }
    }
    AdaptiveInputActionRow(
        input = { fieldModifier ->
            ThemedTextField(
                value = extendedFields.salePrice,
                onValueChange = { extendedFields.salePrice = it.filter(Char::isDigit).take(7) },
                label = { Text(viewerStringResource("world_build_studio_price_l", "Price (L\$)")) },
                enabled = extendedFields.saleType > 0,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = fieldModifier
                    .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier),
            )
        },
        action = { buttonModifier ->
            ThemedButton(
                enabled = canMutate,
                onClick = {
                    val nextPrice = extendedFields.salePrice.toIntOrNull() ?: 0
                    val ok = backend.updateObjectSale(
                        selectedObject.localId,
                        extendedFields.saleType,
                        nextPrice,
                    ) { onStatus(it, true) }
                    if (ok) {
                        val nextSale = BuildSaleSnapshot(
                            saleType = extendedFields.saleType,
                            salePrice = nextPrice,
                        )
                        onRecordEditTransition(BuildEditKind.OBJECT_SALE, { it }) { base ->
                            base.copy(sale = nextSale)
                        }
                        onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_updated_sale_settings), false)
                    }
                },
                modifier = buttonModifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_sale"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(BuildStudioR.string.world_build_studio_set_sale)) }
        },
    )
}

@Composable
private fun BuildStudioPrimFlagsSection(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    extendedFields: BuildStudioExtendedFields,
    isObjectLocked: Boolean,
    rlvaAllowsEdit: Boolean = true,
    lockedStatusMsg: String,
    unlockedStatusMsg: String,
    onRecordEditTransition: (
        kind: BuildEditKind,
        beforeTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
        afterTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val canMutate = backend.canMutate && rlvaAllowsEdit
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_section_prim_flags))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        FlagToggle(
            label = viewerStringResource("world_build_studio_flag_physical", "Physical"),
            checked = extendedFields.physics,
            enabled = canMutate,
            modifier = Modifier.testTag("build_flag_physical"),
        ) { next ->
            val ok = backend.updateObjectFlags(
                selectedObject.localId,
                next,
                extendedFields.temporary,
                extendedFields.phantom,
                extendedFields.castShadows,
            ) { onStatus(it, true) }
            if (ok) {
                val prevFlags = extendedFields.currentFlags()
                extendedFields.physics = next
                val nextFlags = prevFlags.copy(physics = next)
                onRecordEditTransition(
                    BuildEditKind.OBJECT_FLAGS,
                    { it.copy(flags = prevFlags) },
                    { it.copy(flags = nextFlags) },
                )
            }
        }
        FlagToggle(
            label = viewerStringResource("world_build_studio_flag_phantom", "Phantom"),
            checked = extendedFields.phantom,
            enabled = canMutate,
            modifier = Modifier.testTag("build_flag_phantom"),
        ) { next ->
            val ok = backend.updateObjectFlags(
                selectedObject.localId,
                extendedFields.physics,
                extendedFields.temporary,
                next,
                extendedFields.castShadows,
            ) { onStatus(it, true) }
            if (ok) {
                val prevFlags = extendedFields.currentFlags()
                extendedFields.phantom = next
                val nextFlags = prevFlags.copy(phantom = next)
                onRecordEditTransition(
                    BuildEditKind.OBJECT_FLAGS,
                    { it.copy(flags = prevFlags) },
                    { it.copy(flags = nextFlags) },
                )
            }
        }
        FlagToggle(
            label = viewerStringResource("world_build_studio_flag_temporary", "Temporary"),
            checked = extendedFields.temporary,
            enabled = canMutate,
            modifier = Modifier.testTag("build_flag_temporary"),
        ) { next ->
            val ok = backend.updateObjectFlags(
                selectedObject.localId,
                extendedFields.physics,
                next,
                extendedFields.phantom,
                extendedFields.castShadows,
            ) { onStatus(it, true) }
            if (ok) {
                val prevFlags = extendedFields.currentFlags()
                extendedFields.temporary = next
                val nextFlags = prevFlags.copy(temporary = next)
                onRecordEditTransition(
                    BuildEditKind.OBJECT_FLAGS,
                    { it.copy(flags = prevFlags) },
                    { it.copy(flags = nextFlags) },
                )
            }
        }
        FlagToggle(
            label = stringResource(BuildStudioR.string.world_build_studio_flag_shadows),
            checked = extendedFields.castShadows,
            enabled = canMutate,
            modifier = Modifier.testTag("build_flag_shadows"),
        ) { next ->
            val ok = backend.updateObjectFlags(
                selectedObject.localId,
                extendedFields.physics,
                extendedFields.temporary,
                extendedFields.phantom,
                next,
            ) { onStatus(it, true) }
            if (ok) {
                val prevFlags = extendedFields.currentFlags()
                extendedFields.castShadows = next
                val nextFlags = prevFlags.copy(castShadows = next)
                onRecordEditTransition(
                    BuildEditKind.OBJECT_FLAGS,
                    { it.copy(flags = prevFlags) },
                    { it.copy(flags = nextFlags) },
                )
            }
        }
        BuildStudioLockedFlagToggle(
            backend = backend,
            localId = selectedObject.localId,
            inspectInfo = inspectInfo,
            isObjectLocked = isObjectLocked,
            lockedStatusMsg = lockedStatusMsg,
            unlockedStatusMsg = unlockedStatusMsg,
            onStatus = onStatus,
        )
    }
}

@Composable
fun BuildStudioAddItemDialog(
    host: ViewerHost,
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inventoryState: InventoryState,
    isCrawling: Boolean,
    canMutateContents: Boolean,
    canModifyObject: Boolean,
    readOnlyObjectMsg: String,
    onDismiss: () -> Unit,
    onRequestNoCopyMove: (InventoryItem) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    inspectInfo: ObjectInspectInfo? = backend.inspectInfoFor(selectedObject.localId),
) {
    val session = host.session
    val context = LocalContext.current
    val resources = context.resources
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val dropTarget = remember(inspectInfo, selectedObject.ownerId, backend.selfId) {
        ObjectPermissionsLogic.classifyTaskDropTarget(
            objectProperties = inspectInfo,
            objectOwnerId = selectedObject.ownerId,
            agentId = backend.selfId,
        )
    }
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    val rlvaDropEligibility = remember(rlvaEnabled, rlvaRestrictions, dropTarget) {
        if (!rlvaEnabled) {
            ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE
        } else {
            ObjectPermissionsLogic.evaluateTaskDropRlvaEligibility(
                target = dropTarget,
                rlvaAllowsRez = session.rlva.canRez(),
                rlvaAllowsShare = session.rlva.canShare(dropTarget.recipientOwnerId),
            )
        }
    }
    val rlvaLocked = rlvaInventoryLocked || rlvaDropEligibility != ObjectPermissionsLogic.TaskDropEligibility.ELIGIBLE
    val requireTransferable = dropTarget.requiresTransferPermission
    var filter by remember { mutableStateOf("") }
    val noCopyBadge = stringResource(BuildStudioR.string.world_build_studio_no_copy_badge)
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var candidates by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedCandidates by remember { mutableStateOf(false) }
    var lastCandidatesQuery by remember { mutableStateOf(filter) }
    LaunchedEffect(inventoryState, filter, activeLocaleTags, defaultLocale, rlvaLocked, requireTransferable) {
        if (rlvaLocked) {
            candidates = emptyList()
            hasLoadedCandidates = false
            return@LaunchedEffect
        }
        val queryChanged = filter != lastCandidatesQuery
        lastCandidatesQuery = filter
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = isCrawling,
            hasPreviousResult = hasLoadedCandidates,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        candidates = filterAddToTaskInventoryCandidatesOffMainThread(
            inventoryState = inventoryState,
            query = filter,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
            requireTransferable = requireTransferable,
        )
        hasLoadedCandidates = true
    }
    ThemedDialog(
        title = stringResource(BuildStudioR.string.world_build_studio_add_item_title),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(viewerStringResource("world_build_studio_close", "Close"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (rlvaLocked) {
            val lockTitle = if (rlvaInventoryLocked) {
                viewerStringResource("more_inventory_label", "Inventory")
            } else {
                stringResource(BuildStudioR.string.world_build_studio_add_item_title)
            }
            val lockMessage = when {
                rlvaInventoryLocked -> viewerStringResource(ViewerHostStringKey.WORLD_RLVA_INVENTORY_LOCKED_MESSAGE)

                rlvaDropEligibility == ObjectPermissionsLogic.TaskDropEligibility.RLVA_REZ_RESTRICTED ->
                    viewerStringResource(ViewerHostStringKey.CORE_NOTICE_RLVA_REZ_RESTRICTED)

                else -> viewerStringResource(ViewerHostStringKey.CORE_NOTICE_RLVA_SHARE_RESTRICTED)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .compactChromeAdaptiveVerticalScroll(columnScope = this),
            ) {
                RlvaLockedModalPlaceholder(
                    title = lockTitle,
                    message = lockMessage,
                    onEmergencyClear = { session.clearRlvaRestrictions() },
                    onDisableRlva = { host.setRlvaEnabled(false) },
                    modifier = Modifier.testTag("contents_add_item_rlva_locked"),
                )
            }
            return@ThemedDialog
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .adaptiveDialogListHeight(columnScope = this, boundHeightInUnifiedScroll = false),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (requireTransferable) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_add_item_transferable_only_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("contents_add_item_transferable_only_hint"),
                )
            }
            ThemedSearchTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text(stringResource(BuildStudioR.string.world_build_studio_add_item_search)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("contents_add_item_filter"),
            )
            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(
                        if (requireTransferable) {
                            BuildStudioR.string.world_build_studio_add_item_empty_transferable
                        } else {
                            BuildStudioR.string.world_build_studio_add_item_empty
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().compactChromeAdaptiveVerticalScroll(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    for (invItem in candidates) {
                        val typeLabel = InventoryActionLogic.assetTypeLabel(invItem.assetType, context)
                        val subtitle = if (invItem.canOwnerCopy) typeLabel else "$typeLabel · $noCopyBadge"
                        ThemedSurface(
                            onClick = {
                                if (!canModifyObject) {
                                    onStatus(readOnlyObjectMsg, true)
                                    onDismiss()
                                } else if (!invItem.canOwnerCopy) {
                                    onRequestNoCopyMove(invItem)
                                } else {
                                    if (backend.copyInventoryToTask(selectedObject.localId, invItem) {
                                            onStatus(it, true)
                                        }
                                    ) {
                                        onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_added_item, invItem.name), false)
                                    }
                                    onDismiss()
                                }
                            },
                            enabled = canMutateContents,
                            role = ThemedSurfaceRole.TILE,
                            containerColor = contentCs.surfaceContainerLow,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(canMutateContents)
                                .semantics { role = Role.Button },
                        ) {
                            Column(Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)) {
                                Text(
                                    invItem.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (invItem.canOwnerCopy) contentCs.onSurfaceVariant else contentCs.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
