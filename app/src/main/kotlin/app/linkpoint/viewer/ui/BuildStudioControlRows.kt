package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.TransformAxis
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID

@Composable
internal fun PermissionSwitchRow(
    label: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    ThemedSwitchRow(
        title = label,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        modifier = Modifier.testTag(testTag),
    )
}

@Composable
internal fun ResponsiveAxisTripleRow(
    firstValue: String,
    onFirstChange: (String) -> Unit,
    firstLabel: String,
    secondValue: String,
    onSecondChange: (String) -> Unit,
    secondLabel: String,
    thirdValue: String,
    onThirdChange: (String) -> Unit,
    thirdLabel: String,
    host: ViewerHost? = null,
    firstTag: String? = null,
    secondTag: String? = null,
    thirdTag: String? = null,
    firstError: String? = null,
    secondError: String? = null,
    thirdError: String? = null,
    stepOptions: List<AxisStepOption> = POSITION_SIZE_STEPS,
    overrideStepOption: AxisStepOption? = null,
    decimals: Int = 3,
    valueRange: ClosedFloatingPointRange<Float>? = null,
    stepTagPrefix: String? = null,
    enabled: Boolean = true,
    onCustomNudge: ((axis: TransformAxis, direction: Int, step: Float) -> Unit)? = null,
) {
    val performHaptic = rememberHapticPerformer()
    var selectedStepIndex by remember(stepOptions) { mutableIntStateOf(0) }
    val activeStep = overrideStepOption ?: stepOptions.getOrElse(selectedStepIndex) { stepOptions.first() }
    val stepGroupLabel = stringResource(R.string.world_build_axis_step_group_cd)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier.selectableGroup(),
            horizontalSpacing = 6.dp,
        ) {
            Text(
                text = stepGroupLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            stepOptions.forEachIndexed { index, option ->
                ThemedChip(
                    selected = selectedStepIndex == index,
                    enabled = enabled,
                    onClick = {
                        selectedStepIndex = index
                        performHaptic(HapticEffect.SELECTION_TICK)
                    },
                    label = { Text(option.label) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .then(
                            if (stepTagPrefix != null) {
                                Modifier.testTag("${stepTagPrefix}_step_${option.label}")
                            } else {
                                Modifier
                            },
                        ),
                )
            }
        }
        val currentFirstValue by rememberUpdatedState(firstValue)
        val currentOnFirstChange by rememberUpdatedState(onFirstChange)
        val currentFirstLabel by rememberUpdatedState(firstLabel)
        val currentFirstError by rememberUpdatedState(firstError)
        val currentFirstTag by rememberUpdatedState(firstTag)
        val currentSecondValue by rememberUpdatedState(secondValue)
        val currentOnSecondChange by rememberUpdatedState(onSecondChange)
        val currentSecondLabel by rememberUpdatedState(secondLabel)
        val currentSecondError by rememberUpdatedState(secondError)
        val currentSecondTag by rememberUpdatedState(secondTag)
        val currentThirdValue by rememberUpdatedState(thirdValue)
        val currentOnThirdChange by rememberUpdatedState(onThirdChange)
        val currentThirdLabel by rememberUpdatedState(thirdLabel)
        val currentThirdError by rememberUpdatedState(thirdError)
        val currentThirdTag by rememberUpdatedState(thirdTag)
        val currentEnabled by rememberUpdatedState(enabled)

        val firstAxisField = remember {
            movableContentOf<Modifier> { fieldModifier ->
                ThemedTextField(
                    value = currentFirstValue,
                    onValueChange = currentOnFirstChange,
                    label = { Text(currentFirstLabel) },
                    enabled = currentEnabled,
                    isError = currentFirstError != null,
                    errorMessage = currentFirstError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = fieldModifier
                        .preserveBuildStudioFocus()
                        .then(if (currentFirstTag != null) Modifier.testTag(currentFirstTag!!) else Modifier),
                )
            }
        }
        val secondAxisField = remember {
            movableContentOf<Modifier> { fieldModifier ->
                ThemedTextField(
                    value = currentSecondValue,
                    onValueChange = currentOnSecondChange,
                    label = { Text(currentSecondLabel) },
                    enabled = currentEnabled,
                    isError = currentSecondError != null,
                    errorMessage = currentSecondError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = fieldModifier
                        .preserveBuildStudioFocus()
                        .then(if (currentSecondTag != null) Modifier.testTag(currentSecondTag!!) else Modifier),
                )
            }
        }
        val thirdAxisField = remember {
            movableContentOf<Modifier> { fieldModifier ->
                ThemedTextField(
                    value = currentThirdValue,
                    onValueChange = currentOnThirdChange,
                    label = { Text(currentThirdLabel) },
                    enabled = currentEnabled,
                    isError = currentThirdError != null,
                    errorMessage = currentThirdError,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = fieldModifier
                        .preserveBuildStudioFocus()
                        .then(if (currentThirdTag != null) Modifier.testTag(currentThirdTag!!) else Modifier),
                )
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            if (rememberShouldUseExpandedInlineRow(maxWidth)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    AxisNudgeRowChrome(
                        value = firstValue,
                        onValueChange = onFirstChange,
                        label = firstLabel,
                        stepOption = activeStep,
                        decimals = decimals,
                        valueRange = valueRange,
                        nudgeTagPrefix = stepTagPrefix?.let { "${it}_x" },
                        enabled = enabled,
                        onNudgeDirection = onCustomNudge?.let { handler -> { dir -> handler(TransformAxis.X, dir, activeStep.step) } },
                    ) { fieldModifier ->
                        firstAxisField(
                            fieldModifier.then(
                                if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier,
                            ),
                        )
                    }
                    AxisNudgeRowChrome(
                        value = secondValue,
                        onValueChange = onSecondChange,
                        label = secondLabel,
                        stepOption = activeStep,
                        decimals = decimals,
                        valueRange = valueRange,
                        nudgeTagPrefix = stepTagPrefix?.let { "${it}_y" },
                        enabled = enabled,
                        onNudgeDirection = onCustomNudge?.let { handler -> { dir -> handler(TransformAxis.Y, dir, activeStep.step) } },
                    ) { fieldModifier ->
                        secondAxisField(
                            fieldModifier.then(
                                if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier,
                            ),
                        )
                    }
                    AxisNudgeRowChrome(
                        value = thirdValue,
                        onValueChange = onThirdChange,
                        label = thirdLabel,
                        stepOption = activeStep,
                        decimals = decimals,
                        valueRange = valueRange,
                        nudgeTagPrefix = stepTagPrefix?.let { "${it}_z" },
                        enabled = enabled,
                        onNudgeDirection = onCustomNudge?.let { handler -> { dir -> handler(TransformAxis.Z, dir, activeStep.step) } },
                    ) { fieldModifier ->
                        thirdAxisField(
                            fieldModifier.then(
                                if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier,
                            ),
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    AxisNudgeStackedChrome(
                        value = firstValue,
                        onValueChange = onFirstChange,
                        label = firstLabel,
                        stepOption = activeStep,
                        decimals = decimals,
                        valueRange = valueRange,
                        nudgeTagPrefix = stepTagPrefix?.let { "${it}_x" },
                        enabled = enabled,
                        onNudgeDirection = onCustomNudge?.let { handler -> { dir -> handler(TransformAxis.X, dir, activeStep.step) } },
                    ) {
                        firstAxisField(
                            Modifier.fillMaxWidth().then(
                                if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier,
                            ),
                        )
                    }
                    AxisNudgeStackedChrome(
                        value = secondValue,
                        onValueChange = onSecondChange,
                        label = secondLabel,
                        stepOption = activeStep,
                        decimals = decimals,
                        valueRange = valueRange,
                        nudgeTagPrefix = stepTagPrefix?.let { "${it}_y" },
                        enabled = enabled,
                        onNudgeDirection = onCustomNudge?.let { handler -> { dir -> handler(TransformAxis.Y, dir, activeStep.step) } },
                    ) {
                        secondAxisField(
                            Modifier.fillMaxWidth().then(
                                if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier,
                            ),
                        )
                    }
                    AxisNudgeStackedChrome(
                        value = thirdValue,
                        onValueChange = onThirdChange,
                        label = thirdLabel,
                        stepOption = activeStep,
                        decimals = decimals,
                        valueRange = valueRange,
                        nudgeTagPrefix = stepTagPrefix?.let { "${it}_z" },
                        enabled = enabled,
                        onNudgeDirection = onCustomNudge?.let { handler -> { dir -> handler(TransformAxis.Z, dir, activeStep.step) } },
                    ) {
                        thirdAxisField(
                            Modifier.fillMaxWidth().then(
                                if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier,
                            ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AxisNudgeRowChrome(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    stepOption: AxisStepOption,
    decimals: Int,
    valueRange: ClosedFloatingPointRange<Float>?,
    nudgeTagPrefix: String?,
    enabled: Boolean = true,
    onNudgeDirection: ((Int) -> Unit)? = null,
    fieldContent: @Composable (Modifier) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    val decCd = stringResource(R.string.world_build_axis_decrease_cd, label, stepOption.label)
    val incCd = stringResource(R.string.world_build_axis_increase_cd, label, stepOption.label)
    val decTagModifier = if (nudgeTagPrefix != null) Modifier.testTag("${nudgeTagPrefix}_dec") else Modifier
    val incTagModifier = if (nudgeTagPrefix != null) Modifier.testTag("${nudgeTagPrefix}_inc") else Modifier

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            shape = MaterialTheme.shapes.medium,
            containerColor = cs.surfaceContainer,
            borderColor = cs.outlineVariant,
        ) {
            ThemedIconButton(
                enabled = enabled,
                onClick = {
                    performHaptic(HapticEffect.SLIDER_STEP)
                    if (onNudgeDirection != null) {
                        onNudgeDirection(-1)
                    } else {
                        onValueChange(nudgeAxisDecimal(value, -stepOption.step, decimals, valueRange))
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(decTagModifier),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Decrease,
                    contentDescription = decCd,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        fieldContent(Modifier.weight(1f))
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            shape = MaterialTheme.shapes.medium,
            containerColor = cs.surfaceContainer,
            borderColor = cs.outlineVariant,
        ) {
            ThemedIconButton(
                enabled = enabled,
                onClick = {
                    performHaptic(HapticEffect.SLIDER_STEP)
                    if (onNudgeDirection != null) {
                        onNudgeDirection(1)
                    } else {
                        onValueChange(nudgeAxisDecimal(value, stepOption.step, decimals, valueRange))
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .then(incTagModifier),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = incCd,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun AxisNudgeStackedChrome(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    stepOption: AxisStepOption,
    decimals: Int,
    valueRange: ClosedFloatingPointRange<Float>?,
    nudgeTagPrefix: String?,
    enabled: Boolean = true,
    onNudgeDirection: ((Int) -> Unit)? = null,
    fieldContent: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    val decCd = stringResource(R.string.world_build_axis_decrease_cd, label, stepOption.label)
    val incCd = stringResource(R.string.world_build_axis_increase_cd, label, stepOption.label)
    val decTagModifier = if (nudgeTagPrefix != null) Modifier.testTag("${nudgeTagPrefix}_dec") else Modifier
    val incTagModifier = if (nudgeTagPrefix != null) Modifier.testTag("${nudgeTagPrefix}_inc") else Modifier

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        fieldContent()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = MaterialTheme.shapes.medium,
                containerColor = cs.surfaceContainer,
                borderColor = cs.outlineVariant,
                modifier = Modifier.weight(1f),
            ) {
                ThemedIconButton(
                    enabled = enabled,
                    onClick = {
                        performHaptic(HapticEffect.SLIDER_STEP)
                        if (onNudgeDirection != null) {
                            onNudgeDirection(-1)
                        } else {
                            onValueChange(nudgeAxisDecimal(value, -stepOption.step, decimals, valueRange))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .then(decTagModifier),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Decrease,
                        contentDescription = decCd,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                shape = MaterialTheme.shapes.medium,
                containerColor = cs.surfaceContainer,
                borderColor = cs.outlineVariant,
                modifier = Modifier.weight(1f),
            ) {
                ThemedIconButton(
                    enabled = enabled,
                    onClick = {
                        performHaptic(HapticEffect.SLIDER_STEP)
                        if (onNudgeDirection != null) {
                            onNudgeDirection(1)
                        } else {
                            onValueChange(nudgeAxisDecimal(value, stepOption.step, decimals, valueRange))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .then(incTagModifier),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Add,
                        contentDescription = incCd,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FlagToggle(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
) {
    ThemedSwitchRow(
        title = label,
        checked = checked,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    )
}

@Composable
internal fun ShapeSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    defaultValue: Float = 0f,
    host: ViewerHost? = null,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
) {
    ThemedLabeledSlider(
        label = label,
        value = value.coerceIn(range.start, range.endInclusive),
        onValueChange = onValueChange,
        modifier = modifier,
        valueRange = range,
        enabled = enabled,
        valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
        precisionStep = 0.01f,
        defaultValue = defaultValue.coerceIn(range.start, range.endInclusive),
        allowDirectInput = true,
        worldInput = host?.worldInput,
    )
}

@Composable
internal fun TextureModeToggle(
    mode: TextureEditMode,
    onModeChange: (TextureEditMode) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
        borderColor = cs.outlineVariant,
        modifier = Modifier.fillMaxWidth().testTag("build_texture_mode_toggle"),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val modes =
                listOf(
                    Triple(TextureEditMode.LEGACY, R.string.world_build_studio_mode_legacy, "build_texture_mode_legacy"),
                    Triple(TextureEditMode.PBR, R.string.world_build_studio_mode_pbr, "build_texture_mode_pbr"),
                    Triple(TextureEditMode.MEDIA, R.string.world_build_studio_mode_media, "build_texture_mode_media"),
                )
            modes.forEach { (entry, labelRes, tag) ->
                val active = mode == entry
                val shape = MaterialTheme.shapes.small
                Box(
                    contentAlignment = Alignment.Center,
                    modifier =
                    Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(shape)
                        .background(if (active) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else Color.Transparent)
                        .then(
                            if (active) {
                                Modifier.themedBorder(color = cs.primaryContainer.copy(alpha = 0.65f), shape = shape)
                            } else {
                                Modifier
                            },
                        ).semantics { selected = active }
                        .audioClickable(
                            role = Role.Tab,
                            sound = if (active) null else UiInteractionSound.TAB_SWITCH,
                        ) { onModeChange(entry) }
                        .testTag(tag),
                ) {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) cs.primary else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

internal data class AssetPickerRequest(
    val assetType: Int,
    val title: String,
    val onPicked: (assetId: UUID, itemName: String) -> Unit,
)

internal data class BuildStudioStatusBannerColors(
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color,
)

internal fun resolveBuildStudioStatusBannerColors(
    isError: Boolean,
    cs: androidx.compose.material3.ColorScheme,
): BuildStudioStatusBannerColors = BuildStudioStatusBannerColors(
    containerColor = if (isError) cs.errorContainer else cs.primaryContainer,
    contentColor = if (isError) cs.onErrorContainer else cs.onPrimaryContainer,
    borderColor = if (isError) cs.error else cs.primary,
)

@Composable
internal fun BuildStudioStatusBanner(
    status: BuildStudioStatus,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val (containerColor, contentColor, borderColor) = resolveBuildStudioStatusBannerColors(
        isError = status.isError,
        cs = cs,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        shape = MaterialTheme.shapes.medium,
        borderColor = borderColor,
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(if (status.isError) "build_status_error" else "build_status_success"),
    ) {
        Row(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointLook.current.densityTokens.cardContentPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Icon(
                imageVector = if (status.isError) Icons.Filled.ErrorOutline else Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = contentColor,
            )
            Text(
                text = status.message,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                modifier =
                Modifier
                    .weight(1f)
                    .linkpointPoliteStatus(),
            )
        }
    }
}
