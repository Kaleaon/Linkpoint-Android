package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioLight
import app.linkpoint.core.scene.StudioLightGelSwatch
import app.linkpoint.core.scene.StudioLightPreset
import app.linkpoint.core.scene.StudioLightSlot
import app.linkpoint.core.scene.StudioLightSlotState
import app.linkpoint.core.scene.StudioLightState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.resolveThemedCanvasStrokeWidth
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SliderValueUnit
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.audioCustomAccessibilityAction
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.linkpointFocusRing
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedEnabledState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Full 3-point studio lighting rig controls for the Phototools Look tab:
 * master switch, one-tap portrait presets, Key/Fill/Rim slot selector,
 * 2D touch-drag azimuth/elevation orbit dome, RGB color gel swatches + hue/blend sliders,
 * and per-slot intensity, distance, and Kelvin sliders.
 */
@Composable
fun PhototoolsStudioLightRigSection(
    studioLight: StudioLightState,
    thermalCapActive: Boolean,
    enabled: Boolean = true,
    onStudioLightChange: (StudioLightState) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val spacing = density.listSpacing
    var selectedSlot by rememberSaveable { mutableStateOf(StudioLightSlot.KEY) }
    val activeSlotState = studioLight.slot(selectedSlot)

    ThemedSwitchRow(
        title = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_title),
        summary = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_summary),
        checked = studioLight.enabled,
        enabled = enabled,
        onCheckedChange = { nextEnabled ->
            if (enabled) {
                onStudioLightChange(studioLight.copy(enabled = nextEnabled))
            }
        },
        modifier = Modifier.testTag("phototools_studio_light"),
    )

    if (!studioLight.enabled) return

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .themedEnabledState(enabled)
            .testTag("phototools_studio_rig_controls"),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        // 1. One-tap portrait lighting preset chips
        ThemedFlowActionRow(
            modifier = Modifier
                .selectableGroup()
                .testTag("phototools_studio_presets_row"),
            horizontalSpacing = spacing,
            verticalSpacing = spacing,
        ) {
            for (preset in StudioLightPreset.entries) {
                ThemedChip(
                    selected = studioLight.activePresetId == preset.id,
                    enabled = enabled,
                    onClick = {
                        if (enabled) {
                            onStudioLightChange(StudioLightState.fromPreset(preset, enabled = true))
                        }
                    },
                    label = { Text(stringResource(studioLightPresetLabelRes(preset))) },
                    modifier = Modifier.testTag("phototools_studio_preset_${preset.id}"),
                )
            }
        }

        // 2. 3-segment slot selector: Key, Fill, Rim
        val slotOptions = StudioLightSlot.entries.map { slot ->
            val slotConfig = studioLight.slot(slot)
            val indicatorColor = slotIndicatorColor(slotConfig)
            val indicatorActive = slotConfig.enabled && slotConfig.intensityCandela > 0f
            ThemedSegmentedOption(
                value = slot,
                label = stringResource(studioLightSlotLabelRes(slot)),
                testTag = "phototools_studio_slot_${slot.name.lowercase()}",
                leadingContent = {
                    val contentCs = MaterialTheme.colorScheme
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(look.hudStatusIndicatorShape)
                            .background(
                                if (indicatorActive) {
                                    indicatorColor
                                } else {
                                    contentCs.surfaceVariant
                                },
                            ),
                    )
                },
            )
        }
        ThemedSegmentedSelector(
            options = slotOptions,
            selectedValue = selectedSlot,
            onSelect = { selectedSlot = it },
            containerTestTag = "phototools_studio_slot_selector",
        )

        // 3. Per-slot enable toggle
        ThemedSwitchRow(
            title = stringResource(
                FeatureWorldToolsR.string.world_phototools_studio_light_slot_enabled,
                stringResource(studioLightSlotLabelRes(selectedSlot)),
            ),
            checked = activeSlotState.enabled,
            enabled = enabled,
            onCheckedChange = { slotEnabled ->
                if (enabled) {
                    onStudioLightChange(
                        studioLight.withSlot(selectedSlot, activeSlotState.copy(enabled = slotEnabled)),
                    )
                }
            },
            modifier = Modifier.testTag("phototools_studio_slot_enabled"),
        )

        // 4. Centered Circular 2D Touch-Drag Light Orbit Dome Pad
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            StudioLightOrbitPad(
                studioLight = studioLight,
                selectedSlot = selectedSlot,
                enabled = enabled,
                onOrbitChange = { azimuth, elevation ->
                    if (enabled) {
                        onStudioLightChange(
                            studioLight.withSlot(
                                selectedSlot,
                                activeSlotState.copy(
                                    enabled = true,
                                    azimuthDegrees = azimuth,
                                    elevationDegrees = elevation,
                                ),
                            ),
                        )
                    }
                },
            )
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.world_phototools_studio_light_orbit_readout,
                    activeSlotState.azimuthDegrees.roundToInt(),
                    activeSlotState.elevationDegrees.roundToInt(),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("phototools_studio_orbit_readout"),
            )
        }

        // 5. Color Gel Accordion: Swatches + Hue & Tint Strength sliders
        var gelExpanded by rememberSaveable {
            mutableStateOf(
                isPhototoolsSubPanelSectionDefaultExpanded(PhototoolsSubPanelSectionIds.STUDIO_RIG_COLOR_GEL),
            )
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_gel_label),
            expanded = gelExpanded,
            onToggle = { gelExpanded = !gelExpanded },
            modifier = Modifier.testTag("phototools_studio_gel_accordion_header"),
            containerModifier = Modifier.testTag("phototools_studio_gel_accordion"),
            hasActiveOverride = activeSlotState.gelBlend > 0.01f,
            activeBadgeTestTag = "phototools_studio_gel_accordion_override_badge",
        ) {
            ThemedFlowActionRow(
                modifier = Modifier.testTag("phototools_studio_gel_swatches"),
                horizontalSpacing = density.listSpacing / 2,
                verticalSpacing = density.listSpacing / 2,
            ) {
                for (swatch in StudioLightGelSwatch.entries) {
                    val isSwatchSelected = isGelSwatchActive(activeSlotState, swatch)
                    val swatchLabel = stringResource(studioLightGelSwatchLabelRes(swatch))
                    val interactionSource = remember(swatch) { MutableInteractionSource() }
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .linkpointFocusRing(
                                interactionSource = interactionSource,
                                shape = look.badgeShape,
                            )
                            .clip(look.badgeShape)
                            .semantics {
                                contentDescription = swatchLabel
                                selected = isSwatchSelected
                            }
                            .themedAudioClickable(
                                enabled = enabled,
                                interactionSource = interactionSource,
                                indication = LocalIndication.current,
                                role = Role.Button,
                                shape = look.badgeShape,
                            ) {
                                if (enabled) {
                                    onStudioLightChange(
                                        studioLight.withSlot(
                                            selectedSlot,
                                            activeSlotState.copy(
                                                gelR = swatch.r,
                                                gelG = swatch.g,
                                                gelB = swatch.b,
                                                gelBlend = swatch.blend,
                                            ),
                                        ),
                                    )
                                }
                            }
                            .testTag("phototools_studio_gel_${swatch.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedSurface(
                            modifier = Modifier.size(if (isSwatchSelected) 30.dp else 26.dp),
                            role = ThemedSurfaceRole.TILE,
                            shape = look.badgeShape,
                            containerColor = Color(swatch.r, swatch.g, swatch.b),
                            borderColor = if (isSwatchSelected) cs.onSurface else null,
                            enabled = enabled,
                        ) {}
                    }
                }
            }

            val (currentHue, _, _) = remember(activeSlotState.gelR, activeSlotState.gelG, activeSlotState.gelB) {
                StudioLight.rgbToHsv(activeSlotState.gelR, activeSlotState.gelG, activeSlotState.gelB)
            }
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_gel_hue),
                value = currentHue,
                enabled = enabled,
                onValueChange = { hue ->
                    if (!enabled) return@ThemedLabeledSlider
                    val (r, g, b) = StudioLight.hsvToRgb(hue, saturation = 0.88f, value = 1f)
                    val nextBlend = if (activeSlotState.gelBlend < 0.05f) 0.75f else activeSlotState.gelBlend
                    onStudioLightChange(
                        studioLight.withSlot(
                            selectedSlot,
                            activeSlotState.copy(
                                gelR = r,
                                gelG = g,
                                gelB = b,
                                gelBlend = nextBlend,
                            ),
                        ),
                    )
                },
                valueRange = 0f..360f,
                unit = SliderValueUnit.DEGREES,
                sliderModifier = Modifier.testTag("phototools_studio_gel_hue"),
            )
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_gel_blend),
                value = activeSlotState.gelBlend * 100f,
                enabled = enabled,
                onValueChange = { pct ->
                    if (!enabled) return@ThemedLabeledSlider
                    onStudioLightChange(
                        studioLight.withSlot(
                            selectedSlot,
                            activeSlotState.copy(gelBlend = (pct / 100f).coerceIn(0f, 1f)),
                        ),
                    )
                },
                valueRange = 0f..100f,
                unit = SliderValueUnit.PERCENT,
                sliderModifier = Modifier.testTag("phototools_studio_gel_blend"),
            )
        }

        // 6. Per-slot Intensity, Thermal Notice, Distance, and Color Temperature Accordion
        var slotTuningExpanded by rememberSaveable {
            mutableStateOf(
                isPhototoolsSubPanelSectionDefaultExpanded(PhototoolsSubPanelSectionIds.STUDIO_RIG_SLOT_TUNING),
            )
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_intensity),
            expanded = slotTuningExpanded,
            onToggle = { slotTuningExpanded = !slotTuningExpanded },
            modifier = Modifier.testTag("phototools_studio_slot_tuning_accordion_header"),
            containerModifier = Modifier.testTag("phototools_studio_slot_tuning_accordion"),
            hasActiveOverride = thermalCapActive || studioLight.activePresetId == null,
            activeBadgeTestTag = "phototools_studio_slot_tuning_accordion_override_badge",
        ) {
            val candelaUnitTemplate = stringResource(FeatureWorldToolsR.string.world_phototools_unit_candela)
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_intensity),
                value = activeSlotState.intensityCandela,
                enabled = enabled,
                onValueChange = { candela ->
                    if (!enabled) return@ThemedLabeledSlider
                    onStudioLightChange(
                        studioLight.withSlot(
                            selectedSlot,
                            activeSlotState.copy(intensityCandela = candela),
                        ),
                    )
                },
                valueRange = 0f..StudioLightState.MAX_INTENSITY_CANDELA,
                valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 0, template = candelaUnitTemplate) },
                sliderModifier = Modifier.testTag("phototools_studio_light_intensity"),
            )
            if (
                shouldShowStudioLightThermalCapNotice(
                    studioLightEnabled = studioLight.enabled,
                    thermalCapActive = thermalCapActive,
                )
            ) {
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.world_phototools_studio_light_thermal_cap,
                        StudioLightState.THERMAL_CAP_CANDELA.toInt(),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("phototools_studio_light_thermal_cap"),
                )
            }
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_distance),
                value = activeSlotState.distanceMeters,
                enabled = enabled,
                onValueChange = { distance ->
                    if (!enabled) return@ThemedLabeledSlider
                    onStudioLightChange(
                        studioLight.withSlot(
                            selectedSlot,
                            activeSlotState.copy(distanceMeters = distance),
                        ),
                    )
                },
                valueRange = StudioLightState.MIN_DISTANCE_METERS..StudioLightState.MAX_DISTANCE_METERS,
                unit = SliderValueUnit.METERS,
                sliderModifier = Modifier.testTag("phototools_studio_light_distance"),
            )
            val kelvinUnitTemplate = stringResource(FeatureWorldToolsR.string.world_phototools_unit_kelvin)
            ThemedLabeledSlider(
                label = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_color_temperature),
                value = activeSlotState.colorTemperatureKelvin,
                enabled = enabled,
                onValueChange = { kelvin ->
                    if (!enabled) return@ThemedLabeledSlider
                    onStudioLightChange(
                        studioLight.withSlot(
                            selectedSlot,
                            activeSlotState.copy(colorTemperatureKelvin = kelvin),
                        ),
                    )
                },
                valueRange = StudioLightState.MIN_COLOR_TEMPERATURE_KELVIN..StudioLightState.MAX_COLOR_TEMPERATURE_KELVIN,
                valueFormatter = { v -> LocaleFormatters.formatDecimal(v, decimals = 0, template = kelvinUnitTemplate) },
                sliderModifier = Modifier.testTag("phototools_studio_light_temperature"),
            )
        }
    }
}

private const val ORBIT_PAD_AZIMUTH_STEP_DEGREES = 15f
private const val ORBIT_PAD_ELEVATION_STEP_DEGREES = 10f

@Composable
private fun StudioLightOrbitPad(
    studioLight: StudioLightState,
    selectedSlot: StudioLightSlot,
    enabled: Boolean = true,
    onOrbitChange: (azimuthDegrees: Float, elevationDegrees: Float) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val activeSlotState = studioLight.slot(selectedSlot)
    val orbitPadCd = stringResource(FeatureWorldToolsR.string.world_phototools_studio_light_orbit_pad_cd)
    val orbitReadout = stringResource(
        FeatureWorldToolsR.string.world_phototools_studio_light_orbit_readout,
        activeSlotState.azimuthDegrees.roundToInt(),
        activeSlotState.elevationDegrees.roundToInt(),
    )
    val orbitLeftLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_left)
    val orbitRightLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_right)
    val orbitUpLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_up)
    val orbitDownLabel = stringResource(FeatureWorldToolsR.string.world_touch_cockpit_orbit_down)
    val performUiAudio = rememberUiAudioPerformer()
    val latestSlotState by rememberUpdatedState(activeSlotState)
    val latestOnOrbitChange by rememberUpdatedState(onOrbitChange)
    val latestEnabled by rememberUpdatedState(enabled)
    val stepOrbit: (Float, Float) -> Unit = { deltaAzimuth, deltaElevation ->
        if (latestEnabled) {
            val nextAzimuth = (latestSlotState.azimuthDegrees + deltaAzimuth)
                .coerceIn(StudioLightState.MIN_AZIMUTH_DEGREES, StudioLightState.MAX_AZIMUTH_DEGREES)
            val nextElevation = (latestSlotState.elevationDegrees + deltaElevation)
                .coerceIn(StudioLightState.MIN_ELEVATION_DEGREES, StudioLightState.MAX_ELEVATION_DEGREES)
            latestOnOrbitChange(nextAzimuth, nextElevation)
        }
    }

    ThemedSurface(
        enabled = enabled,
        modifier = Modifier
            .size(164.dp)
            .linkpointDpadCapture(
                shape = look.badgeShape,
                baseStateDescription = orbitReadout,
                onCapturedKeyEvent = { event ->
                    if (event.type != KeyEventType.KeyDown) return@linkpointDpadCapture false
                    when (event.key) {
                        Key.DirectionLeft -> {
                            stepOrbit(-ORBIT_PAD_AZIMUTH_STEP_DEGREES, 0f)
                            true
                        }

                        Key.DirectionRight -> {
                            stepOrbit(ORBIT_PAD_AZIMUTH_STEP_DEGREES, 0f)
                            true
                        }

                        Key.DirectionUp -> {
                            stepOrbit(0f, ORBIT_PAD_ELEVATION_STEP_DEGREES)
                            true
                        }

                        Key.DirectionDown -> {
                            stepOrbit(0f, -ORBIT_PAD_ELEVATION_STEP_DEGREES)
                            true
                        }

                        else -> false
                    }
                },
            )
            .semantics {
                contentDescription = orbitPadCd
                stateDescription = orbitReadout
                customActions = listOf(
                    audioCustomAccessibilityAction(orbitLeftLabel, performUiAudio) {
                        stepOrbit(-ORBIT_PAD_AZIMUTH_STEP_DEGREES, 0f)
                        true
                    },
                    audioCustomAccessibilityAction(orbitRightLabel, performUiAudio) {
                        stepOrbit(ORBIT_PAD_AZIMUTH_STEP_DEGREES, 0f)
                        true
                    },
                    audioCustomAccessibilityAction(orbitUpLabel, performUiAudio) {
                        stepOrbit(0f, ORBIT_PAD_ELEVATION_STEP_DEGREES)
                        true
                    },
                    audioCustomAccessibilityAction(orbitDownLabel, performUiAudio) {
                        stepOrbit(0f, -ORBIT_PAD_ELEVATION_STEP_DEGREES)
                        true
                    },
                )
            }
            .pointerInput(selectedSlot, enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val (az, el) = orbitPadOffsetToSpherical(
                        offsetX = offset.x,
                        offsetY = offset.y,
                        widthPx = size.width.toFloat(),
                        heightPx = size.height.toFloat(),
                    )
                    latestOnOrbitChange(az, el)
                }
            }
            .pointerInput(selectedSlot, enabled) {
                if (!enabled) return@pointerInput
                detectDragGestures(
                    onDragStart = { offset ->
                        val (az, el) = orbitPadOffsetToSpherical(
                            offsetX = offset.x,
                            offsetY = offset.y,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                        )
                        latestOnOrbitChange(az, el)
                    },
                    onDrag = { change, _ ->
                        change.consume()
                        val (az, el) = orbitPadOffsetToSpherical(
                            offsetX = change.position.x,
                            offsetY = change.position.y,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                        )
                        latestOnOrbitChange(az, el)
                    },
                )
            }
            .testTag("phototools_studio_orbit_pad"),
        role = ThemedSurfaceRole.TILE,
        shape = look.badgeShape,
        containerColor = cs.surfaceContainerLowest,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val guideColor = look.wireframeInactiveBorderColor(contentCs)
        val guideStrokeWidth = resolveThemedCanvasStrokeWidth(look, 1.dp)
        val selectedNodeStrokeWidth = resolveThemedCanvasStrokeWidth(look, 2.dp)
        val suppressGlowHalo = look.usesWireframeChromePolicy || look.highContrast
        Box(
            modifier = Modifier.size(164.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = (minOf(size.width, size.height) / 2f - 14.dp.toPx()).coerceAtLeast(1f)
                val guideStrokePx = guideStrokeWidth.toPx()
                val selectedNodeStrokePx = selectedNodeStrokeWidth.toPx()

                // Concentric elevation rings
                drawCircle(color = guideColor, radius = maxR * 0.33f, center = center, style = Stroke(width = guideStrokePx))
                drawCircle(color = guideColor, radius = maxR * 0.66f, center = center, style = Stroke(width = guideStrokePx))
                drawCircle(color = guideColor, radius = maxR, center = center, style = Stroke(width = guideStrokePx))

                // Crosshairs
                drawLine(
                    color = guideColor,
                    start = Offset(0f, center.y),
                    end = Offset(size.width, center.y),
                    strokeWidth = guideStrokePx,
                )
                drawLine(
                    color = guideColor,
                    start = Offset(center.x, 0f),
                    end = Offset(center.x, size.height),
                    strokeWidth = guideStrokePx,
                )

                // Draw inactive enabled slots first, then the active slot on top
                val drawOrder = StudioLightSlot.entries.sortedBy { if (it == selectedSlot) 1 else 0 }
                for (slot in drawOrder) {
                    val cfg = studioLight.slot(slot)
                    if (!cfg.enabled) continue
                    val (fx, fy) = sphericalToOrbitPadFraction(cfg.azimuthDegrees, cfg.elevationDegrees)
                    val pos = Offset(center.x + fx * maxR, center.y + fy * maxR)
                    val nodeColor = slotIndicatorColor(cfg)
                    val isSelected = slot == selectedSlot
                    val radius = if (isSelected) 10.dp.toPx() else 6.5.dp.toPx()

                    // Soft glow halo (suppressed in wireframe / High Contrast themes)
                    if (!suppressGlowHalo) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(nodeColor.copy(alpha = if (isSelected) 0.55f else 0.35f), Color.Transparent),
                                center = pos,
                                radius = radius * 2.2f,
                            ),
                            radius = radius * 2.2f,
                            center = pos,
                        )
                    }
                    drawCircle(color = nodeColor, radius = radius, center = pos)
                    drawCircle(
                        color = if (isSelected) contentCs.onSurface else contentCs.surfaceDim,
                        radius = radius,
                        center = pos,
                        style = Stroke(width = if (isSelected) selectedNodeStrokePx else guideStrokePx),
                    )
                }
            }

            // Center avatar head marker
            ThemedSurface(
                modifier = Modifier.size(28.dp),
                role = ThemedSurfaceRole.TILE,
                shape = look.badgeShape,
                containerColor = contentCs.surfaceContainerHigh,
                enabled = enabled,
            ) {
                Box(
                    modifier = Modifier.size(28.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.Face,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

/**
 * Convert a touch offset inside the circular 2D orbit pad into `(azimuthDegrees, elevationDegrees)`.
 * Bottom of the pad is azimuth 0° (front), right is +90°, left is -90°, top is ±180° (rear).
 * Center is maximum elevation (+85°); outer rim is minimum elevation (-45°).
 */
fun orbitPadOffsetToSpherical(
    offsetX: Float,
    offsetY: Float,
    widthPx: Float,
    heightPx: Float,
): Pair<Float, Float> {
    val cx = widthPx / 2f
    val cy = heightPx / 2f
    val maxR = (minOf(widthPx, heightPx) / 2f * 0.84f).coerceAtLeast(1f)
    val dx = offsetX - cx
    val dy = offsetY - cy
    val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
    val normR = (dist / maxR).coerceIn(0f, 1f)
    val azimuth = if (dist < 1e-3f) {
        0f
    } else {
        (atan2(dx.toDouble(), dy.toDouble()) * 180.0 / PI).toFloat()
            .coerceIn(StudioLightState.MIN_AZIMUTH_DEGREES, StudioLightState.MAX_AZIMUTH_DEGREES)
    }
    val elevationSpan = StudioLightState.MAX_ELEVATION_DEGREES - StudioLightState.MIN_ELEVATION_DEGREES
    val elevation = (StudioLightState.MAX_ELEVATION_DEGREES - normR * elevationSpan)
        .coerceIn(StudioLightState.MIN_ELEVATION_DEGREES, StudioLightState.MAX_ELEVATION_DEGREES)
    return azimuth to elevation
}

/** Inverse of [orbitPadOffsetToSpherical]: returns normalized `(fx, fy)` in `-1..1` radius units. */
fun sphericalToOrbitPadFraction(
    azimuthDegrees: Float,
    elevationDegrees: Float,
): Pair<Float, Float> {
    val elevationSpan = StudioLightState.MAX_ELEVATION_DEGREES - StudioLightState.MIN_ELEVATION_DEGREES
    val normR = ((StudioLightState.MAX_ELEVATION_DEGREES - elevationDegrees) / elevationSpan).coerceIn(0f, 1f)
    val azRad = azimuthDegrees.toDouble() * PI / 180.0
    val fx = (sin(azRad) * normR).toFloat()
    val fy = (cos(azRad) * normR).toFloat()
    return fx to fy
}

private fun slotIndicatorColor(slot: StudioLightSlotState): Color {
    val (r, g, b) = StudioLight.mixKelvinAndGel(
        kelvin = slot.colorTemperatureKelvin,
        gelR = slot.gelR,
        gelG = slot.gelG,
        gelB = slot.gelB,
        gelBlend = slot.gelBlend,
    )
    return Color(r, g, b)
}

private fun isGelSwatchActive(slot: StudioLightSlotState, swatch: StudioLightGelSwatch): Boolean {
    if (swatch == StudioLightGelSwatch.NEUTRAL) {
        return slot.gelBlend < 0.05f
    }
    if (slot.gelBlend < 0.05f) return false
    return abs(slot.gelR - swatch.r) < 0.08f &&
        abs(slot.gelG - swatch.g) < 0.08f &&
        abs(slot.gelB - swatch.b) < 0.08f
}

@StringRes
private fun studioLightSlotLabelRes(slot: StudioLightSlot): Int = when (slot) {
    StudioLightSlot.KEY -> FeatureWorldToolsR.string.world_phototools_studio_light_placement_key
    StudioLightSlot.FILL -> FeatureWorldToolsR.string.world_phototools_studio_light_placement_fill
    StudioLightSlot.RIM -> FeatureWorldToolsR.string.world_phototools_studio_light_slot_rim
}

@StringRes
private fun studioLightPresetLabelRes(preset: StudioLightPreset): Int = when (preset) {
    StudioLightPreset.REMBRANDT -> FeatureWorldToolsR.string.world_phototools_studio_light_preset_rembrandt
    StudioLightPreset.BUTTERFLY -> FeatureWorldToolsR.string.world_phototools_studio_light_preset_butterfly
    StudioLightPreset.NEON_RIM -> FeatureWorldToolsR.string.world_phototools_studio_light_preset_neon_rim
    StudioLightPreset.SOFT_CLAMSHELL -> FeatureWorldToolsR.string.world_phototools_studio_light_preset_soft_clamshell
}

@StringRes
private fun studioLightGelSwatchLabelRes(swatch: StudioLightGelSwatch): Int = when (swatch) {
    StudioLightGelSwatch.NEUTRAL -> FeatureWorldToolsR.string.world_phototools_studio_light_gel_neutral
    StudioLightGelSwatch.AMBER -> FeatureWorldToolsR.string.world_phototools_studio_light_gel_amber
    StudioLightGelSwatch.ROSE -> FeatureWorldToolsR.string.world_phototools_studio_light_gel_rose
    StudioLightGelSwatch.CYAN -> FeatureWorldToolsR.string.world_phototools_studio_light_gel_cyan
    StudioLightGelSwatch.MAGENTA -> FeatureWorldToolsR.string.world_phototools_studio_light_gel_magenta
    StudioLightGelSwatch.VIOLET -> FeatureWorldToolsR.string.world_phototools_studio_light_gel_violet
}
