package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.image.LocalTextureStore
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import java.util.UUID
import kotlin.math.roundToInt

/**
 * 3-segment channel selector (`Diffuse`, `Bumpiness`, `Shininess`) for the Legacy Blinn-Phong
 * face editor inside Build Studio's Texture tab.
 */
@Composable
fun LegacyMaterialChannelSelector(
    selectedChannel: LegacyMaterialChannel,
    onSelectChannel: (LegacyMaterialChannel) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().testTag("build_legacy_channel_selector"),
    ) {
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.microSpacing),
            horizontalSpacing = density.microSpacing,
            verticalSpacing = density.microSpacing,
        ) {
            for (channel in LegacyMaterialChannel.entries) {
                ThemedChip(
                    selected = selectedChannel == channel,
                    onClick = { onSelectChannel(channel) },
                    label = {
                        Text(
                            text = stringResource(channel.labelRes),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_legacy_channel_${channel.testTagSuffix}"),
                )
            }
        }
    }
}

/**
 * Non-blocking capability notice displayed when a live region does not advertise `RenderMaterials`.
 * Legacy `TextureEntry` edits remain enabled while Blinn-Phong material writes are disabled.
 */
@Composable
fun BuildStudioLegacyMaterialCapabilityBanner(
    modifier: Modifier = Modifier,
) {
    ThemedInlineStatusBanner(
        message = viewerStringResource("world_build_studio_legacy_material_cap_unavailable", "This region does not advertise RenderMaterials. Diffuse texture edits remain available, while Blinn-Phong normal, specular, and alpha mode writes are disabled."),
        tone = StatusBadgeTone.WARNING,
        icon = null,
        textStyle = MaterialTheme.typography.labelMedium,
        modifier = modifier.testTag("build_legacy_material_cap_banner"),
    )
}

/**
 * Diffuse channel Alpha Mode selector (`None`, `Alpha Blending`, `Alpha Masking`, `Emissive Mask`)
 * with conditional `Mask Cutoff` (`0..255`) slider when `Alpha Masking` is active.
 */
@Composable
fun BuildStudioLegacyDiffuseAlphaSection(
    alphaMode: LegacyAlphaMode,
    alphaMaskCutoff: Int,
    enabled: Boolean,
    onAlphaModeChange: (LegacyAlphaMode) -> Unit,
    onAlphaMaskCutoffChange: (Int) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(viewerStringResource("world_build_studio_alpha_mode", "Alpha Mode"))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        for (option in LegacyAlphaModeOption.entries) {
            ThemedChip(
                selected = alphaMode == option.mode,
                enabled = enabled,
                onClick = { onAlphaModeChange(option.mode) },
                label = { Text(stringResource(option.labelRes)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_legacy_alpha_mode_${option.testTagSuffix}"),
            )
        }
    }
    if (alphaMode == LegacyAlphaMode.MASK) {
        ThemedLabeledSlider(
            label = viewerStringResource("world_build_studio_alpha_mask_cutoff", "Mask Cutoff"),
            value = alphaMaskCutoff.coerceIn(0, 255).toFloat(),
            onValueChange = { onAlphaMaskCutoffChange(it.roundToInt().coerceIn(0, 255)) },
            valueRange = 0f..255f,
            enabled = enabled,
            valueFormatter = { LocaleFormatters.formatInteger(it.roundToInt()) },
            modifier = Modifier.testTag("build_legacy_alpha_mask_cutoff"),
        )
    }
}

/**
 * Reusable map slot card for Normal Map and Specular Map in the Legacy Blinn-Phong face editor.
 * Provides Browse (when inventory is supported), Clear, Manual UUID toggle/input, and inline error feedback.
 */
@Composable
fun BuildStudioLegacyMapCard(
    title: String,
    tagPrefix: String,
    worldInput: WorldInputController? = null,
    enabled: Boolean,
    supportsInventoryBrowse: Boolean,
    uuidStr: String,
    pickedAssetName: String?,
    assetDisplayNames: Map<UUID, String>,
    showManualUuid: Boolean,
    uuidError: String?,
    onToggleManualUuid: () -> Unit,
    onManualUuidChange: (String) -> Unit,
    onBrowseInventory: () -> Unit,
    onClear: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val parsedUuid = remember(uuidStr) { BuildStudioTextureLogic.parseRequiredUuid(uuidStr) }
    val resolvedName = remember(assetDisplayNames, parsedUuid, pickedAssetName) {
        pickedAssetName ?: BuildStudioTextureLogic.resolveAssetDisplayName(assetDisplayNames, parsedUuid)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        borderColor = if (uuidError != null) cs.error else null,
        modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_map_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
                leading = {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.Texture,
                        contentDescription = null,
                        tint = if (parsedUuid != null) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                },
                title = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                    Text(
                        text = resolvedName
                            ?: if (uuidStr.isBlank()) {
                                viewerStringResource("world_build_studio_no_asset_selected", "None selected")
                            } else {
                                viewerStringResource("world_build_studio_custom_uuid", "Custom UUID")
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("${tagPrefix}_map_name"),
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = onToggleManualUuid,
                        enabled = enabled,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_map_uuid_toggle"),
                    ) {
                        Text(
                            stringResource(
                                if (showManualUuid) {
                                    ViewerResourceBridge.stringResByName("world_build_studio_hide_uuid", "Hide UUID")
                                } else {
                                    ViewerResourceBridge.stringResByName("world_build_studio_manual_uuid", "Manual UUID")
                                },
                            ),
                        )
                    }
                },
            )

            AdaptiveActionButtonGroup(
                horizontalSpacing = density.listSpacing,
            ) { buttonModifier ->
                if (supportsInventoryBrowse) {
                    ThemedButton(
                        onClick = onBrowseInventory,
                        enabled = enabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = buttonModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_map_browse"),
                    ) {
                        Text(viewerStringResource("world_build_studio_browse", "Browse"))
                    }
                }
                ThemedButton(
                    onClick = onClear,
                    enabled = enabled && uuidStr.isNotBlank(),
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = buttonModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${tagPrefix}_map_clear"),
                ) {
                    Text(viewerStringResource("world_build_studio_legacy_map_clear", "Clear"))
                }
            }

            if (showManualUuid || uuidError != null) {
                ThemedTextField(
                    value = uuidStr,
                    onValueChange = onManualUuidChange,
                    enabled = enabled,
                    label = { Text(viewerStringResource("world_build_studio_texture_uuid", "Texture UUID")) },
                    isError = uuidError != null,
                    errorMessage = uuidError,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                        .testTag("${tagPrefix}_map_uuid"),
                )
            }
        }
    }
}

/**
 * Reusable world-scale Repeats per meter row with decimal input, face-dimension helper text,
 * inline validation error, and an outlined Apply button.
 */
@Composable
fun BuildStudioRepeatsPerMeterRow(
    tagPrefix: String,
    value: String,
    onValueChange: (String) -> Unit,
    errorMessage: String?,
    enabled: Boolean,
    helperText: String?,
    onApply: () -> Unit,
    modifier: Modifier = Modifier,
    worldInput: WorldInputController? = null,
    focusKey: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainerLow,
        borderColor = if (errorMessage != null) cs.error else cs.themedBorderTint(cs.primaryContainer, alpha = 0.35f),
        modifier = modifier
            .fillMaxWidth()
            .testTag("${tagPrefix}_repeats_per_meter_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            AdaptiveContentActionRow(
                horizontalSpacing = density.listSpacing,
                content = {
                    ThemedTextField(
                        value = value,
                        onValueChange = onValueChange,
                        enabled = enabled,
                        label = {
                            Text(viewerStringResource("world_build_studio_repeats_per_meter", "Repeats per meter"))
                        },
                        supportingText = if (errorMessage == null && !helperText.isNullOrBlank()) {
                            {
                                Text(
                                    text = helperText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("${tagPrefix}_repeats_per_meter_dimensions"),
                                )
                            }
                        } else {
                            null
                        },
                        isError = errorMessage != null,
                        errorMessage = errorMessage,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .then(if (focusKey != null) Modifier.preserveBuildStudioFocus(focusKey = focusKey) else Modifier)
                            .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                            .testTag("${tagPrefix}_repeats_per_meter"),
                    )
                },
                actions = {
                    ThemedButton(
                        onClick = onApply,
                        enabled = enabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_repeats_per_meter_apply"),
                    ) {
                        Text(viewerStringResource("world_build_studio_repeats_per_meter_apply", "Apply"))
                    }
                },
            )
        }
    }
}

/**
 * Reusable UV transform card for Normal UV and Specular UV (`Repeat U/V`, `Offset U/V`, `Rotation`,
 * and `Sync with Diffuse UV`).
 */
@Composable
fun BuildStudioLegacyUvCard(
    title: String,
    tagPrefix: String,
    worldInput: WorldInputController? = null,
    enabled: Boolean,
    repU: String,
    repV: String,
    repUError: String?,
    repVError: String?,
    offU: Float,
    offV: Float,
    rotDeg: Float,
    onRepUChange: (String) -> Unit,
    onRepVChange: (String) -> Unit,
    onOffUChange: (Float) -> Unit,
    onOffVChange: (Float) -> Unit,
    onRotDegChange: (Float) -> Unit,
    onSyncWithDiffuse: () -> Unit,
    textureId: UUID? = null,
    materialEnv: BuildMaterialEnvironment = BuildMaterialEnvironment.Offline(),
    initialRepeatsPerMeter: Float = BuildStudioTextureLogic.DEFAULT_UV_REPEAT,
    faceDimensions: Pair<Float, Float>? = null,
    onApplyRepeatsPerMeter: ((Float) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    var numericExpanded by remember(tagPrefix) { mutableStateOf(true) }
    var rpmInput by remember(tagPrefix, initialRepeatsPerMeter) {
        mutableStateOf(LocaleFormatters.formatDecimal(initialRepeatsPerMeter, decimals = 2))
    }
    var rpmError by remember(tagPrefix, initialRepeatsPerMeter) { mutableStateOf<String?>(null) }
    val invalidRpmMsg = viewerStringResource(
        "world_build_studio_repeats_per_meter_invalid_error",
        "Enter a value between 0.01 and 100",
    )
    val dimensionsText = faceDimensions?.let { (dimU, dimV) ->
        if (dimU.isFinite() && dimU > 0f && dimV.isFinite() && dimV > 0f) {
            viewerStringResource(
                "world_build_studio_repeats_per_meter_face_dimensions",
                "%1\$sm × %2\$sm face",
                LocaleFormatters.formatDecimal(dimU, decimals = 2),
                LocaleFormatters.formatDecimal(dimV, decimals = 2),
            )
        } else {
            null
        }
    }
    val parsedRepU = remember(repU) { LocaleFormatters.parseDecimalFloat(repU) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT }
    val parsedRepV = remember(repV) { LocaleFormatters.parseDecimalFloat(repV) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT }
    val uvState = remember(parsedRepU, parsedRepV, offU, offV, rotDeg) {
        UvTransformState(
            repeatU = BuildStudioTextureLogic.clampUvRepeat(parsedRepU),
            repeatV = BuildStudioTextureLogic.clampUvRepeat(parsedRepV),
            offsetU = BuildStudioTextureLogic.clampUvOffset(offU),
            offsetV = BuildStudioTextureLogic.clampUvOffset(offV),
            rotationDeg = BuildStudioTextureLogic.normalizeUvRotationDeg(rotDeg),
        )
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        modifier = Modifier.fillMaxWidth().testTag("${tagPrefix}_uv_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            AdaptiveCompactEntityHeader(
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
                title = {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                    )
                },
                trailing = {
                    ThemedButton(
                        onClick = onSyncWithDiffuse,
                        enabled = enabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${tagPrefix}_sync_uv"),
                    ) {
                        Text(viewerStringResource("world_build_studio_sync_with_diffuse_uv", "Sync with Diffuse UV"))
                    }
                },
            )

            BuildStudioUvCanvasCard(
                tagPrefix = tagPrefix,
                textureId = textureId,
                uvTransform = uvState,
                enabled = enabled,
                materialEnv = materialEnv,
                onTransformChange = { next ->
                    onRepUChange(LocaleFormatters.formatDecimal(next.repeatU, decimals = 2))
                    onRepVChange(LocaleFormatters.formatDecimal(next.repeatV, decimals = 2))
                    onOffUChange(next.offsetU)
                    onOffVChange(next.offsetV)
                    onRotDegChange(next.rotationDeg)
                },
            )

            BuildStudioPreciseNumericControlsSection(
                tagPrefix = tagPrefix,
                expanded = numericExpanded || repUError != null || repVError != null || rpmError != null,
                onToggleExpanded = { numericExpanded = !numericExpanded },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    ThemedTextField(
                        value = repU,
                        onValueChange = onRepUChange,
                        enabled = enabled,
                        label = { Text(viewerStringResource("world_build_studio_repeat_u", "Repeat U")) },
                        isError = repUError != null,
                        errorMessage = repUError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                            .testTag("${tagPrefix}_repeat_u"),
                    )
                    Spacer(Modifier.width(density.listSpacing))
                    ThemedTextField(
                        value = repV,
                        onValueChange = onRepVChange,
                        enabled = enabled,
                        label = { Text(viewerStringResource("world_build_studio_repeat_v", "Repeat V")) },
                        isError = repVError != null,
                        errorMessage = repVError,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .then(if (worldInput != null) Modifier.worldTextInputFocus(worldInput) else Modifier)
                            .testTag("${tagPrefix}_repeat_v"),
                    )
                }

                BuildStudioUvFlipToggleRow(
                    tagPrefix = tagPrefix,
                    isFlippedH = uvState.repeatU < 0f,
                    isFlippedV = uvState.repeatV < 0f,
                    enabled = enabled,
                    onFlipH = {
                        val current = LocaleFormatters.parseDecimalFloat(repU) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                        val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                        onRepUChange(LocaleFormatters.formatDecimal(flipped, decimals = 2))
                    },
                    onFlipV = {
                        val current = LocaleFormatters.parseDecimalFloat(repV) ?: BuildStudioTextureLogic.DEFAULT_UV_REPEAT
                        val flipped = BuildStudioTextureLogic.flipUvRepeat(current)
                        onRepVChange(LocaleFormatters.formatDecimal(flipped, decimals = 2))
                    },
                )

                if (onApplyRepeatsPerMeter != null) {
                    BuildStudioRepeatsPerMeterRow(
                        tagPrefix = tagPrefix,
                        value = rpmInput,
                        onValueChange = {
                            rpmInput = it
                            rpmError = null
                        },
                        errorMessage = rpmError,
                        enabled = enabled,
                        helperText = dimensionsText,
                        worldInput = worldInput,
                        onApply = {
                            val parsed = BuildStudioTextureLogic.parseRepeatsPerMeter(rpmInput)
                            if (parsed == null) {
                                rpmError = invalidRpmMsg
                            } else {
                                rpmError = null
                                onApplyRepeatsPerMeter(parsed)
                            }
                        },
                    )
                }

                ThemedLabeledSlider(
                    label = viewerStringResource("world_build_studio_offset_u", "Offset U"),
                    value = offU.coerceIn(-1f, 1f),
                    onValueChange = onOffUChange,
                    valueRange = -1f..1f,
                    enabled = enabled,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("${tagPrefix}_offset_u"),
                )
                ThemedLabeledSlider(
                    label = viewerStringResource("world_build_studio_offset_v", "Offset V"),
                    value = offV.coerceIn(-1f, 1f),
                    onValueChange = onOffVChange,
                    valueRange = -1f..1f,
                    enabled = enabled,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("${tagPrefix}_offset_v"),
                )
                ThemedLabeledSlider(
                    label = viewerStringResource("world_build_studio_rotation", "Rotation"),
                    value = rotDeg.coerceIn(-180f, 180f),
                    onValueChange = onRotDegChange,
                    valueRange = -180f..180f,
                    enabled = enabled,
                    unit = SliderValueUnit.DEGREES,
                    modifier = Modifier.testTag("${tagPrefix}_rotation"),
                )
            }
        }
    }
}

/**
 * Surface Reflectance card inside the Shininess channel: Glossiness (`0..255`), Environment
 * (`0..255`), and Specular Color (`PbrColorCard`).
 */
@Composable
fun BuildStudioLegacyReflectanceCard(
    glossiness: Int,
    environmentIntensity: Int,
    specR: Float,
    specG: Float,
    specB: Float,
    enabled: Boolean,
    colorSampler: BuildStudioColorSamplerState?,
    onGlossinessChange: (Int) -> Unit,
    onEnvironmentChange: (Int) -> Unit,
    onSpecRChange: (Float) -> Unit,
    onSpecGChange: (Float) -> Unit,
    onSpecBChange: (Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        shape = LocalLinkpointLook.current.tileShape,
        modifier = Modifier.fillMaxWidth().testTag("build_legacy_reflectance_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerStringResource("world_build_studio_surface_reflectance", "Surface Reflectance"),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
            )
            ThemedLabeledSlider(
                label = viewerStringResource("world_build_studio_glossiness", "Glossiness"),
                value = glossiness.coerceIn(0, 255).toFloat(),
                onValueChange = { onGlossinessChange(it.roundToInt().coerceIn(0, 255)) },
                valueRange = 0f..255f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatInteger(it.roundToInt()) },
                modifier = Modifier.testTag("build_legacy_glossiness"),
            )
            ThemedLabeledSlider(
                label = viewerStringResource("world_build_studio_environment", "Environment"),
                value = environmentIntensity.coerceIn(0, 255).toFloat(),
                onValueChange = { onEnvironmentChange(it.roundToInt().coerceIn(0, 255)) },
                valueRange = 0f..255f,
                enabled = enabled,
                valueFormatter = { LocaleFormatters.formatInteger(it.roundToInt()) },
                modifier = Modifier.testTag("build_legacy_environment"),
            )
            PbrColorCard(
                title = viewerStringResource("world_build_studio_specular_color", "Specular Color"),
                r = specR,
                g = specG,
                b = specB,
                enabled = enabled,
                onRChange = onSpecRChange,
                onGChange = onSpecGChange,
                onBChange = onSpecBChange,
                onCommit = {},
                testTagPrefix = "build_legacy_specular_color",
                colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
                colorSampler = colorSampler,
                onApplySampledColor = { rgb ->
                    onSpecRChange(rgb[0])
                    onSpecGChange(rgb[1])
                    onSpecBChange(rgb[2])
                },
            )
        }
    }
}

@Composable
fun BuildStudioLegacyShininessChips(
    shininess: Int,
    enabled: Boolean = true,
    onShininessChange: (Int) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(viewerStringResource("world_build_studio_shininess", "Shininess"))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        for (option in LegacyShininessOption.entries) {
            ThemedChip(
                selected = (shininess and FaceAppearance.TEM_SHINY_MASK) == option.wireValue,
                enabled = enabled,
                onClick = { onShininessChange(option.wireValue) },
                label = { Text(stringResource(option.labelRes)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_legacy_shininess_${option.testTagSuffix}"),
            )
        }
    }
}

@Composable
fun BuildStudioLegacyBumpinessDropdown(
    faceIdx: Int,
    objectLocalId: Long,
    historyRevision: Int,
    bumpiness: Int,
    enabled: Boolean = true,
    onBumpinessChange: (Int) -> Unit,
) {
    var bumpinessMenuExpanded by remember(faceIdx, objectLocalId, historyRevision) { mutableStateOf(false) }
    ThemedSectionTitle(viewerStringResource("world_build_studio_bumpiness", "Bumpiness"))
    Box(modifier = Modifier.fillMaxWidth()) {
        val selectedBumpOption = LegacyBumpinessOption.fromWireValue(bumpiness)
        val bumpLabel = if (selectedBumpOption != null) {
            stringResource(selectedBumpOption.labelRes)
        } else {
            viewerStringResource(
                "world_build_studio_bumpiness_custom",
                "Custom (%1\$d)",
                bumpiness and FaceAppearance.TEM_BUMP_MASK,
            )
        }
        ThemedButton(
            enabled = enabled,
            onClick = { bumpinessMenuExpanded = true },
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("build_legacy_bumpiness_selector"),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(text = bumpLabel)
                Icon(
                    imageVector = LinkpointIcons.Nav.ArrowDropDown,
                    contentDescription = null,
                )
            }
        }
        ThemedDropdownMenu(
            expanded = bumpinessMenuExpanded,
            onDismissRequest = { bumpinessMenuExpanded = false },
        ) {
            for (option in LegacyBumpinessOption.entries) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(option.labelRes)) },
                    onClick = {
                        onBumpinessChange(option.wireValue)
                        bumpinessMenuExpanded = false
                    },
                    modifier = Modifier.testTag("build_legacy_bumpiness_${option.testTagSuffix}"),
                )
            }
        }
    }
}

@Composable
fun BuildStudioLocalTexturePickerHost(
    dependencies: LocalTexturePickerDependencies,
    textureStore: LocalTextureStore,
    liveObjectLocalId: Long,
    faceIdx: Int,
    onApplyLocalTextureOverride: (Long, Int, UUID) -> Boolean,
    onApplied: (app.linkpoint.core.image.LocalTextureEntry) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    onPromoteToUpload: ((UUID) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val resources = LocalContext.current.resources
    LocalTexturePickerSheet(
        textureStore = textureStore,
        onApplyLocalTexture = { entry ->
            val applied = onApplyLocalTextureOverride(liveObjectLocalId, faceIdx, entry.id)
            if (applied) {
                onApplied(entry)
                onStatus(
                    resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_local_texture_applied_status", "Applied Local Texture \"%1\$s\" client-side (L\$0). Remote viewers are unaffected."), entry.displayName),
                    false,
                )
            } else {
                onStatus(
                    resources.getString(ViewerResourceBridge.stringResByName("world_build_studio_local_texture_apply_failed", "Could not apply Local Texture to this prim face.")),
                    true,
                )
            }
            applied
        },
        onPromoteToUpload = onPromoteToUpload,
        onDismiss = onDismiss,
        onRemoveLocalTexture = dependencies.onRemoveLocalTexture ?: { id -> val _ = textureStore.removeTexture(id) },
        onEvictLocalTextureIds = dependencies.onEvictLocalTextureIds,
        dependencies = dependencies,
    )
}
