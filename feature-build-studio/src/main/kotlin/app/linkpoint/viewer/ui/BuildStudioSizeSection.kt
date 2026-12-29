package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.BuildTransformGridSolver
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedIconButton
import kotlin.math.abs
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
internal fun BuildStudioSizeSection(
    host: ViewerHost? = null,
    transformFields: BuildStudioTransformFields,
    gridSettings: BuildGridSettings,
    decimals: Int,
    copiedSize: Vec3?,
    isObjectLocked: Boolean,
    invalidNumberMsg: String,
    fixInvalidNumbersStatus: String,
    copiedSizeStatus: String,
    pastedSizeStatus: String,
    sizeRatioLockedStatus: String,
    sizeRatioUnlockedStatus: String,
    onCopySize: (Vec3) -> Unit = { size ->
        host?.buildTransformClipboard?.let { clipboard ->
            clipboard.value = clipboard.value.copy(size = size)
        }
    },
    onUpdateGridSettings: ((BuildGridSettings) -> BuildGridSettings) -> Unit = { transform ->
        host?.updateBuildGridSettings(transform)
    },
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val onSizeAxisChange: (ScaleAxis, String) -> Unit = { axis, raw ->
        if (!transformFields.lockSizeAspectRatio) {
            when (axis) {
                ScaleAxis.X -> {
                    transformFields.sx = raw
                    if (transformFields.errors.sx != null) transformFields.errors = transformFields.errors.copy(sx = null)
                }

                ScaleAxis.Y -> {
                    transformFields.sy = raw
                    if (transformFields.errors.sy != null) transformFields.errors = transformFields.errors.copy(sy = null)
                }

                ScaleAxis.Z -> {
                    transformFields.sz = raw
                    if (transformFields.errors.sz != null) transformFields.errors = transformFields.errors.copy(sz = null)
                }
            }
        } else {
            val parsed = if (hasTrailingDecimalSeparator(raw)) null else LocaleFormatters.parseDecimalFloat(raw)
            if (parsed == null || parsed <= 0f) {
                when (axis) {
                    ScaleAxis.X -> {
                        transformFields.sx = raw
                        if (transformFields.errors.sx != null) transformFields.errors = transformFields.errors.copy(sx = null)
                    }

                    ScaleAxis.Y -> {
                        transformFields.sy = raw
                        if (transformFields.errors.sy != null) transformFields.errors = transformFields.errors.copy(sy = null)
                    }

                    ScaleAxis.Z -> {
                        transformFields.sz = raw
                        if (transformFields.errors.sz != null) transformFields.errors = transformFields.errors.copy(sz = null)
                    }
                }
            } else {
                val scaled = computeProportionalScale(
                    editedAxis = axis,
                    newValue = parsed,
                    anchor = transformFields.scaleRatioAnchor,
                    range = BUILD_SIZE_RANGE,
                )
                val scaledEdited = when (axis) {
                    ScaleAxis.X -> scaled.x
                    ScaleAxis.Y -> scaled.y
                    ScaleAxis.Z -> scaled.z
                }
                val wasClamped = abs(scaledEdited - parsed) > 1e-4f
                val editedText = if (wasClamped) LocaleFormatters.formatDecimal(scaledEdited, decimals = decimals) else raw
                transformFields.sx = if (axis == ScaleAxis.X) editedText else LocaleFormatters.formatDecimal(scaled.x, decimals = decimals)
                transformFields.sy = if (axis == ScaleAxis.Y) editedText else LocaleFormatters.formatDecimal(scaled.y, decimals = decimals)
                transformFields.sz = if (axis == ScaleAxis.Z) editedText else LocaleFormatters.formatDecimal(scaled.z, decimals = decimals)
                if (transformFields.errors.sx != null || transformFields.errors.sy != null || transformFields.errors.sz != null) {
                    transformFields.errors = transformFields.errors.copy(sx = null, sy = null, sz = null)
                }
            }
        }
    }
    TransformSectionHeader(
        title = viewerStringResource("world_build_studio_size_section", "Size (m)"),
        copyContentDescription = viewerStringResource("world_build_studio_copy_size_cd", "Copy size"),
        pasteContentDescription = viewerStringResource("world_build_studio_paste_size_cd", "Paste size"),
        pasteEnabled = !isObjectLocked && copiedSize != null,
        copyTag = "build_copy_size",
        pasteTag = "build_paste_size",
        leadingActions = {
            ThemedIconButton(
                onClick = {
                    val nextLocked = !transformFields.lockSizeAspectRatio
                    if (nextLocked) {
                        val parsedSx = LocaleFormatters.parseDecimalFloat(transformFields.sx)
                        val parsedSy = LocaleFormatters.parseDecimalFloat(transformFields.sy)
                        val parsedSz = LocaleFormatters.parseDecimalFloat(transformFields.sz)
                        if (parsedSx != null && parsedSx > 0f &&
                            parsedSy != null && parsedSy > 0f &&
                            parsedSz != null && parsedSz > 0f
                        ) {
                            transformFields.reanchorScaleRatio(Vec3(parsedSx, parsedSy, parsedSz))
                        }
                    }
                    transformFields.lockSizeAspectRatio = nextLocked
                    onStatus(
                        if (nextLocked) sizeRatioLockedStatus else sizeRatioUnlockedStatus,
                        false,
                    )
                },
                enabled = !isObjectLocked,
                checked = transformFields.lockSizeAspectRatio,
                stateDescription = stringResource(
                    if (transformFields.lockSizeAspectRatio) {
                        ViewerResourceBridge.stringResByName("world_build_studio_size_lock_ratio_state_on", "Locked")
                    } else {
                        ViewerResourceBridge.stringResByName("world_build_studio_size_lock_ratio_state_off", "Unlocked")
                    },
                ),
                modifier = Modifier.testTag("build_size_lock_ratio"),
            ) {
                Icon(
                    imageVector = if (transformFields.lockSizeAspectRatio) {
                        LinkpointIcons.Action.LinkSlurl
                    } else {
                        LinkpointIcons.Action.Unlink
                    },
                    contentDescription = stringResource(
                        if (transformFields.lockSizeAspectRatio) {
                            ViewerResourceBridge.stringResByName("world_build_studio_size_unlock_ratio_cd", "Unlock size aspect ratio")
                        } else {
                            ViewerResourceBridge.stringResByName("world_build_studio_size_lock_ratio_cd", "Lock size aspect ratio")
                        },
                    ),
                    modifier = Modifier.size(18.dp),
                )
            }
        },
        onCopy = {
            val parsedSx = LocaleFormatters.parseDecimalFloat(transformFields.sx)
            val parsedSy = LocaleFormatters.parseDecimalFloat(transformFields.sy)
            val parsedSz = LocaleFormatters.parseDecimalFloat(transformFields.sz)
            transformFields.errors = transformFields.errors.copy(
                sx = if (parsedSx == null) invalidNumberMsg else null,
                sy = if (parsedSy == null) invalidNumberMsg else null,
                sz = if (parsedSz == null) invalidNumberMsg else null,
            )
            if (parsedSx == null || parsedSy == null || parsedSz == null) {
                onStatus(fixInvalidNumbersStatus, true)
            } else {
                onCopySize(Vec3(parsedSx, parsedSy, parsedSz))
                onStatus(copiedSizeStatus, false)
            }
        },
        onPaste = {
            val copied = copiedSize ?: return@TransformSectionHeader
            transformFields.sx = LocaleFormatters.formatDecimal(copied.x, decimals = decimals)
            transformFields.sy = LocaleFormatters.formatDecimal(copied.y, decimals = decimals)
            transformFields.sz = LocaleFormatters.formatDecimal(copied.z, decimals = decimals)
            transformFields.reanchorScaleRatio(copied)
            transformFields.errors = transformFields.errors.copy(sx = null, sy = null, sz = null)
            onStatus(pastedSizeStatus, false)
        },
    )
    BuildStudioSizeStretchToggles(
        stretchBothSides = gridSettings.stretchBothSides,
        stretchTextures = gridSettings.stretchTextures,
        enabled = !isObjectLocked,
        onToggleBothSides = { enabled ->
            onUpdateGridSettings { it.copy(stretchBothSides = enabled) }
        },
        onToggleStretchTextures = { enabled ->
            onUpdateGridSettings { it.copy(stretchTextures = enabled) }
        },
    )
    val snapStepOption = if (gridSettings.snapEnabled) {
        val stepVal = gridSettings.effectiveLinearStepMeters
        AxisStepOption(
            step = stepVal,
            label = "${LocaleFormatters.formatTrimmedDecimal(stepVal.toDouble(), maxDecimals = 3)}m",
        )
    } else {
        null
    }
    ResponsiveAxisTripleRow(
        firstValue = transformFields.sx,
        onFirstChange = { onSizeAxisChange(ScaleAxis.X, it) },
        firstLabel = viewerStringResource("world_build_studio_size_x", "Size X"),
        secondValue = transformFields.sy,
        onSecondChange = { onSizeAxisChange(ScaleAxis.Y, it) },
        secondLabel = viewerStringResource("world_build_studio_size_y", "Size Y"),
        thirdValue = transformFields.sz,
        onThirdChange = { onSizeAxisChange(ScaleAxis.Z, it) },
        thirdLabel = viewerStringResource("world_build_studio_size_z", "Size Z"),
        host = host,
        firstTag = "build_size_x",
        secondTag = "build_size_y",
        thirdTag = "build_size_z",
        firstError = transformFields.errors.sx,
        secondError = transformFields.errors.sy,
        thirdError = transformFields.errors.sz,
        stepOptions = POSITION_SIZE_STEPS,
        overrideStepOption = snapStepOption,
        decimals = decimals,
        valueRange = BUILD_SIZE_RANGE,
        stepTagPrefix = "build_size",
        enabled = !isObjectLocked,
        onCustomNudge = if (gridSettings.snapEnabled) {
            { axis, direction, step ->
                val raw = when (axis) {
                    TransformAxis.X -> transformFields.sx
                    TransformAxis.Y -> transformFields.sy
                    TransformAxis.Z -> transformFields.sz
                }
                val current = LocaleFormatters.parseDecimalFloat(raw) ?: BUILD_SIZE_RANGE.start
                val snapped = BuildTransformGridSolver.quantize(current + direction * step, step)
                    .coerceIn(BUILD_SIZE_RANGE.start, BUILD_SIZE_RANGE.endInclusive)
                val formatted = LocaleFormatters.formatDecimal(snapped, decimals = decimals)
                val scaleAxis = when (axis) {
                    TransformAxis.X -> ScaleAxis.X
                    TransformAxis.Y -> ScaleAxis.Y
                    TransformAxis.Z -> ScaleAxis.Z
                }
                onSizeAxisChange(scaleAxis, formatted)
            }
        } else {
            null
        },
    )
    if (transformFields.lockSizeAspectRatio) {
        Text(
            text = viewerStringResource("world_build_studio_size_ratio_locked_hint", "Proportional scaling locked"),
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("build_size_lock_ratio_hint"),
        )
    }
}
