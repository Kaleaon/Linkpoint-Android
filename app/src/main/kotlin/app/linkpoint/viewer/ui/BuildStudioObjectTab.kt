package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.BuildCoordinateFrame
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID

@Composable
internal fun BuildStudioObjectTab(
    host: ViewerHost,
    session: ViewerSession,
    selectedObject: SimObject,
    liveSelectedObject: SimObject?,
    effectiveSelectedIds: List<Long>,
    propsMap: Map<UUID, ObjectInspectInfo>,
    inspectInfo: ObjectInspectInfo?,
    gridSettings: BuildGridSettings,
    posSizeDecimals: Int,
    rotDecimals: Int,
    isConnected: Boolean,
    isChildPrim: Boolean,
    isObjectLocked: Boolean,
    disconnectedMsg: String,
    transformFields: BuildStudioTransformFields,
    extendedFields: BuildStudioExtendedFields,
    onSelectTab: (BuildStudioTab) -> Unit,
    onRecordEditTransition: (
        BuildEditKind,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
        (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val inspectName = inspectInfo?.name
    val inspectDescription = inspectInfo?.description
    val defaultObjectName = stringResource(R.string.world_object_fallback_name, selectedObject.localId)
    var name by remember(selectedObject.localId, inspectName, defaultObjectName) {
        mutableStateOf(inspectName ?: defaultObjectName)
    }
    var desc by remember(selectedObject.localId, inspectDescription) {
        mutableStateOf(inspectDescription.orEmpty())
    }
    val invalidNumberMsg = stringResource(R.string.world_build_studio_invalid_number_error)
    val fixInvalidNumbersStatus = stringResource(R.string.world_build_studio_fix_invalid_numbers_status)
    val gridOptionsSavedStatus = stringResource(R.string.world_build_studio_grid_options_saved_status)
    var chosenReferenceLocalId by remember(effectiveSelectedIds) {
        mutableStateOf(effectiveSelectedIds.lastOrNull())
    }
    val resolvedReferenceLocalId = chosenReferenceLocalId?.takeIf { it in effectiveSelectedIds }
        ?: effectiveSelectedIds.lastOrNull()
    val referenceObject = remember(resolvedReferenceLocalId) {
        resolvedReferenceLocalId?.let { session.scene.get(it) }
    }
    BuildStudioGridFrameSection(
        host = host,
        session = session,
        gridSettings = gridSettings,
        effectiveSelectedIds = effectiveSelectedIds,
        propsMap = propsMap,
        selectedReferenceLocalId = resolvedReferenceLocalId,
        enabled = !isObjectLocked,
        gridOptionsSavedStatus = gridOptionsSavedStatus,
        onSelectReferenceLocalId = { chosenReferenceLocalId = it },
        onStatus = onStatus,
    )

    BuildStudioObjectNameDescSection(
        host = host,
        session = session,
        selectedObject = selectedObject,
        name = name,
        desc = desc,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        onNameChange = { name = it },
        onDescChange = { desc = it },
        onStatus = onStatus,
    )

    val transformClipboard by host.buildTransformClipboard.collectAsStateWithLifecycle()
    val copiedPosStatus = stringResource(R.string.world_build_studio_position_copied)
    val pastedPosStatus = stringResource(R.string.world_build_studio_position_pasted)
    val copiedSizeStatus = stringResource(R.string.world_build_studio_size_copied)
    val pastedSizeStatus = stringResource(R.string.world_build_studio_size_pasted)
    val sizeRatioLockedStatus = stringResource(R.string.world_build_studio_size_ratio_locked_status)
    val sizeRatioUnlockedStatus = stringResource(R.string.world_build_studio_size_ratio_unlocked_status)
    val copiedRotStatus = stringResource(R.string.world_build_studio_rotation_copied)
    val pastedRotStatus = stringResource(R.string.world_build_studio_rotation_pasted)
    val lockedNoticeMsg = stringResource(R.string.world_build_studio_locked_notice)
    val lockedStatusMsg = stringResource(R.string.world_build_studio_locked_status)
    val unlockedStatusMsg = stringResource(R.string.world_build_studio_unlocked_status)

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
                R.string.world_build_studio_local_offset_section
            } else {
                R.string.world_build_studio_region_pos_section
            },
        )

        BuildCoordinateFrame.LOCAL -> stringResource(R.string.world_build_studio_position_local_section)

        BuildCoordinateFrame.REFERENCE -> stringResource(R.string.world_build_studio_position_reference_section)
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
        copyContentDescription = stringResource(R.string.world_build_studio_copy_position_cd),
        pasteContentDescription = stringResource(R.string.world_build_studio_paste_position_cd),
        pasteEnabled = !isObjectLocked && transformClipboard.position != null,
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
                host.buildTransformClipboard.value =
                    host.buildTransformClipboard.value.copy(
                        position = Vec3(parsedPx, parsedPy, parsedPz),
                    )
                onStatus(copiedPosStatus, false)
            }
        },
        onPaste = {
            val copied = transformClipboard.position ?: return@TransformSectionHeader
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
                val refTransform = referenceObject?.let { session.scene.worldTransform(it) ?: (it.position to it.rotation) }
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
        copiedSize = transformClipboard.size,
        isObjectLocked = isObjectLocked,
        invalidNumberMsg = invalidNumberMsg,
        fixInvalidNumbersStatus = fixInvalidNumbersStatus,
        copiedSizeStatus = copiedSizeStatus,
        pastedSizeStatus = pastedSizeStatus,
        sizeRatioLockedStatus = sizeRatioLockedStatus,
        sizeRatioUnlockedStatus = sizeRatioUnlockedStatus,
        onStatus = onStatus,
    )
    TransformSectionHeader(
        title = stringResource(R.string.world_build_studio_rotation_section),
        copyContentDescription = stringResource(R.string.world_build_studio_copy_rotation_cd),
        pasteContentDescription = stringResource(R.string.world_build_studio_paste_rotation_cd),
        pasteEnabled = !isObjectLocked && transformClipboard.rotationDegrees != null,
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
                host.buildTransformClipboard.value =
                    host.buildTransformClipboard.value.copy(
                        rotationDegrees = Vec3(parsedRx, parsedRy, parsedRz),
                    )
                onStatus(copiedRotStatus, false)
            }
        },
        onPaste = {
            val copied = transformClipboard.rotationDegrees ?: return@TransformSectionHeader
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
        firstLabel = stringResource(R.string.world_build_studio_rot_x),
        secondValue = transformFields.ry,
        onSecondChange = {
            transformFields.ry = it
            if (transformFields.errors.ry != null) transformFields.errors = transformFields.errors.copy(ry = null)
        },
        secondLabel = stringResource(R.string.world_build_studio_rot_y),
        thirdValue = transformFields.rz,
        onThirdChange = {
            transformFields.rz = it
            if (transformFields.errors.rz != null) transformFields.errors = transformFields.errors.copy(rz = null)
        },
        thirdLabel = stringResource(R.string.world_build_studio_rot_z),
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
        enabled = isConnected && !isObjectLocked,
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
                (session.scene.worldTransform(it)?.second ?: it.rotation)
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
            val targetRot = targetQuat.toPackedXyz()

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

            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    session.editObjectTransform(
                        selectedObject.localId,
                        position = targetPos,
                        rotationXyz = targetRot,
                        scale = targetScale,
                    )
                    if (stretchedTe != null) {
                        session.updateObjectTextureEntry(selectedObject.localId, stretchedTe)
                    }
                }
            ) {
                transformFields.px = LocaleFormatters.formatDecimal(targetPos.x, decimals = posSizeDecimals)
                transformFields.py = LocaleFormatters.formatDecimal(targetPos.y, decimals = posSizeDecimals)
                transformFields.pz = LocaleFormatters.formatDecimal(targetPos.z, decimals = posSizeDecimals)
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
                        position = targetPos,
                        rotationEulerDeg = snappedEuler,
                        scale = targetScale,
                        texture = nextTexSnapshot ?: base.texture,
                    )
                }
                onStatus(resources.getString(R.string.world_build_studio_status_applied_transform), false)
            }
        },
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(
                minHeight = 48.dp,
            ).testTag("build_apply_transform"),
    ) { Text(stringResource(R.string.world_build_studio_apply_transform)) }

    // Quick Permissions (Next Owner) matching approved Stitch mockup
    BuildStudioQuickPermissionsSection(
        host = host,
        session = session,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        onSelectTab = onSelectTab,
        onStatus = onStatus,
    )

    ThemedHorizontalDivider()
    BuildStudioPrimFlagsSection(
        session = session,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        extendedFields = extendedFields,
        isObjectLocked = isObjectLocked,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        lockedStatusMsg = lockedStatusMsg,
        unlockedStatusMsg = unlockedStatusMsg,
        onRecordEditTransition = onRecordEditTransition,
        onStatus = onStatus,
    )

    ThemedHorizontalDivider()
    BuildStudioClickActionSection(
        session = session,
        localId = selectedObject.localId,
        currentClickAction = liveSelectedObject?.clickAction ?: selectedObject.clickAction,
        isConnected = isConnected,
        disconnectedMsg = disconnectedMsg,
        onStatus = onStatus,
    )

    ThemedSectionTitle(stringResource(R.string.inventory_properties_for_sale))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        listOf(
            0 to R.string.inventory_properties_sale_none,
            1 to R.string.inventory_properties_sale_original,
            2 to R.string.inventory_properties_sale_copy,
            3 to R.string.inventory_properties_sale_contents,
        ).forEach { (code, labelRes) ->
            ThemedChip(
                selected = extendedFields.saleType == code,
                onClick = { extendedFields.saleType = code },
                label = { Text(stringResource(labelRes)) },
            )
        }
    }
    Row(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedTextField(
            value = extendedFields.salePrice,
            onValueChange = { extendedFields.salePrice = it.filter(Char::isDigit).take(7) },
            label = { Text(stringResource(R.string.world_build_studio_price_l)) },
            enabled = extendedFields.saleType > 0,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f).worldTextInputFocus(host.worldInput),
        )
        ThemedButton(
            enabled = isConnected,
            onClick = {
                val nextPrice = extendedFields.salePrice.toIntOrNull() ?: 0
                if (runConnectedSessionAction(
                        session = session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { onStatus(it, true) },
                    ) {
                        session.updateObjectSale(
                            selectedObject.localId,
                            extendedFields.saleType,
                            nextPrice,
                        )
                    }
                ) {
                    val nextSale = BuildSaleSnapshot(
                        saleType = extendedFields.saleType,
                        salePrice = nextPrice,
                    )
                    onRecordEditTransition(BuildEditKind.OBJECT_SALE, { it }) { base ->
                        base.copy(sale = nextSale)
                    }
                    onStatus(resources.getString(R.string.world_build_studio_status_updated_sale_settings), false)
                }
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_save_sale"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.world_build_studio_set_sale)) }
    }
}

@Composable
private fun BuildStudioPrimFlagsSection(
    session: ViewerSession,
    selectedObject: SimObject,
    inspectInfo: ObjectInspectInfo?,
    extendedFields: BuildStudioExtendedFields,
    isObjectLocked: Boolean,
    isConnected: Boolean,
    disconnectedMsg: String,
    lockedStatusMsg: String,
    unlockedStatusMsg: String,
    onRecordEditTransition: (
        kind: BuildEditKind,
        beforeTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
        afterTransform: (BuildObjectSnapshot) -> BuildObjectSnapshot,
    ) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.world_build_section_prim_flags))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlagToggle(
            label = stringResource(R.string.world_build_studio_flag_physical),
            checked = extendedFields.physics,
            enabled = isConnected,
            modifier = Modifier.testTag("build_flag_physical"),
        ) { next ->
            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    session.updateObjectFlags(
                        selectedObject.localId,
                        next,
                        extendedFields.temporary,
                        extendedFields.phantom,
                        extendedFields.castShadows,
                    )
                }
            ) {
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
            label = stringResource(R.string.world_build_studio_flag_phantom),
            checked = extendedFields.phantom,
            enabled = isConnected,
            modifier = Modifier.testTag("build_flag_phantom"),
        ) { next ->
            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    session.updateObjectFlags(
                        selectedObject.localId,
                        extendedFields.physics,
                        extendedFields.temporary,
                        next,
                        extendedFields.castShadows,
                    )
                }
            ) {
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
            label = stringResource(R.string.world_build_studio_flag_temporary),
            checked = extendedFields.temporary,
            enabled = isConnected,
            modifier = Modifier.testTag("build_flag_temporary"),
        ) { next ->
            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    session.updateObjectFlags(
                        selectedObject.localId,
                        extendedFields.physics,
                        next,
                        extendedFields.phantom,
                        extendedFields.castShadows,
                    )
                }
            ) {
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
            label = stringResource(R.string.world_build_studio_flag_shadows),
            checked = extendedFields.castShadows,
            enabled = isConnected,
            modifier = Modifier.testTag("build_flag_shadows"),
        ) { next ->
            if (runConnectedSessionAction(
                    session = session,
                    disconnectedMessage = disconnectedMsg,
                    onDisconnected = { onStatus(it, true) },
                ) {
                    session.updateObjectFlags(
                        selectedObject.localId,
                        extendedFields.physics,
                        extendedFields.temporary,
                        extendedFields.phantom,
                        next,
                    )
                }
            ) {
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
            session = session,
            localId = selectedObject.localId,
            inspectInfo = inspectInfo,
            isObjectLocked = isObjectLocked,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            lockedStatusMsg = lockedStatusMsg,
            unlockedStatusMsg = unlockedStatusMsg,
            onStatus = onStatus,
        )
    }
}

@Composable
internal fun BuildStudioAddItemDialog(
    host: ViewerHost,
    session: ViewerSession,
    selectedObject: SimObject,
    inventoryState: InventoryState,
    isCrawling: Boolean,
    canMutateContents: Boolean,
    canModifyObject: Boolean,
    readOnlyObjectMsg: String,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onRequestNoCopyMove: (InventoryItem) -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val resources = context.resources
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    var filter by remember { mutableStateOf("") }
    val noCopyBadge = stringResource(R.string.world_build_studio_no_copy_badge)
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    var candidates by remember { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasLoadedCandidates by remember { mutableStateOf(false) }
    var lastCandidatesQuery by remember { mutableStateOf(filter) }
    LaunchedEffect(inventoryState, filter, activeLocaleTags, defaultLocale, rlvaInventoryLocked) {
        if (rlvaInventoryLocked) {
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
        )
        hasLoadedCandidates = true
    }
    ThemedDialog(
        title = stringResource(R.string.world_build_studio_add_item_title),
        onDismissRequest = onDismiss,
        scrollableBody = false,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(R.string.world_build_studio_close))
            }
        },
    ) {
        if (rlvaInventoryLocked) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                RlvaLockedModalPlaceholder(
                    title = stringResource(R.string.more_inventory_label),
                    message = stringResource(R.string.world_rlva_inventory_locked_message),
                    onEmergencyClear = { session.clearRlvaRestrictions() },
                    onDisableRlva = { host.setRlvaEnabled(false) },
                    modifier = Modifier.testTag("contents_add_item_rlva_locked"),
                )
            }
            return@ThemedDialog
        }
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text(stringResource(R.string.world_build_studio_add_item_search)) },
                singleLine = true,
                modifier =
                Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("contents_add_item_filter"),
            )
            if (candidates.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_build_studio_add_item_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    for (invItem in candidates) {
                        val typeLabel = InventoryActionLogic.assetTypeLabel(invItem.assetType, context)
                        val subtitle = if (invItem.canOwnerCopy) typeLabel else "$typeLabel · $noCopyBadge"
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = cs.surfaceContainerLow,
                            shape = MaterialTheme.shapes.small,
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .themedEnabledState(canMutateContents)
                                .audioClickable(enabled = canMutateContents, role = Role.Button) {
                                    if (!canModifyObject) {
                                        onStatus(readOnlyObjectMsg, true)
                                        onDismiss()
                                    } else if (!invItem.canOwnerCopy) {
                                        onRequestNoCopyMove(invItem)
                                    } else {
                                        try {
                                            if (runConnectedSessionAction(
                                                    session = session,
                                                    disconnectedMessage = disconnectedMsg,
                                                    onDisconnected = { onStatus(it, true) },
                                                ) {
                                                    session.copyInventoryToTask(selectedObject.localId, invItem)
                                                }
                                            ) {
                                                onStatus(resources.getString(R.string.world_build_studio_status_added_item, invItem.name), false)
                                            }
                                        } catch (e: IllegalArgumentException) {
                                            onStatus(e.message ?: readOnlyObjectMsg, true)
                                        }
                                        onDismiss()
                                    }
                                },
                        ) {
                            Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                Text(
                                    invItem.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (invItem.canOwnerCopy) cs.onSurfaceVariant else cs.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
