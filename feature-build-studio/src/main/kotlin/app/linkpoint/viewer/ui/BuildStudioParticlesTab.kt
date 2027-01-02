package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.ParticleLslGenerator
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.ParticleParamsClamping
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.core.scene.ParticlePreviewOverride
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

private val ZERO_UUID = UUID(0L, 0L)

@Composable
internal fun BuildStudioParticlesTabHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectPropertiesInfo?,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    rlvaAllowsEdit: Boolean,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID) -> Unit) -> Unit,
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost? = null,
    colorSampler: BuildStudioColorSamplerState? = null,
) {
    BuildStudioParticlesTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        rlvaAllowsEdit = rlvaAllowsEdit,
        onOpenAssetPicker = onOpenAssetPicker,
        onUpdateParticlePreview = onUpdateParticlePreview,
        onStatus = onStatus,
        host = host,
        colorSampler = colorSampler,
    )
}

@Composable
fun BuildStudioParticlesTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectPropertiesInfo?,
    assetDisplayNames: Map<UUID, String> = emptyMap(),
    rlvaAllowsEdit: Boolean = true,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID) -> Unit) -> Unit = { _, _, _ -> },
    onUpdateParticlePreview: (ParticlePreviewOverride?) -> Unit = {},
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    host: ViewerHost? = null,
    colorSampler: BuildStudioColorSamplerState? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    val isConnected = backend.canMutate
    val selectedLocalId = selectedObject.localId
    val primParticles = selectedObject.particles
    val isSelectedObjectLocked = !backend.isLiveSession && backend.isObjectLocked(selectedLocalId)
    val canModify = remember(
        inspectInfo,
        backend.selfId,
        backend.activeGroupId,
        rlvaAllowsEdit,
        backend.isLiveSession,
        selectedLocalId,
        isSelectedObjectLocked,
    ) {
        if (!backend.isLiveSession) {
            !isSelectedObjectLocked
        } else {
            rlvaAllowsEdit && ObjectPermissionsLogic.canModifyObject(
                inspectInfo = inspectInfo,
                agentId = backend.selfId,
                activeGroupId = backend.activeGroupId,
            )
        }
    }

    val readOnlyMsg = stringResource(BuildStudioR.string.world_build_studio_particles_read_only)
    val copiedMsg = stringResource(BuildStudioR.string.world_build_studio_particles_lsl_copied)
    val deployedMsg = stringResource(BuildStudioR.string.world_build_studio_particles_deploy_success)
    val resetMsg = stringResource(BuildStudioR.string.world_build_studio_particles_reset_status)
    val stoppedMsg = stringResource(BuildStudioR.string.world_build_studio_particles_preview_stopped)
    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_particles_invalid_uuid)
    val texturePickerTitle = stringResource(BuildStudioR.string.world_build_studio_particles_pick_texture)

    var lastObservedPrimParticles by remember(selectedLocalId) { mutableStateOf(primParticles) }
    var params by remember(selectedLocalId) {
        mutableStateOf(
            ParticleParamsClamping.clamp(primParticles ?: ParticlePreset.FIRE.toParticleParams()),
        )
    }
    var activePreset by remember(selectedLocalId) {
        mutableStateOf<ParticlePreset?>(if (primParticles == null) ParticlePreset.FIRE else null)
    }
    var previewActive by remember(selectedLocalId) { mutableStateOf(false) }
    var deploying by remember(selectedLocalId) { mutableStateOf(false) }
    var textureUuidText by remember(selectedLocalId) {
        mutableStateOf(
            params.textureId.takeUnless { it == ZERO_UUID }?.toString().orEmpty(),
        )
    }
    var textureUuidError by remember(selectedLocalId) { mutableStateOf(false) }
    var localFeedback by remember(selectedLocalId) {
        mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    }

    // Collapsible section states (Pattern & Rate expanded by default)
    var patternExpanded by remember(selectedLocalId) { mutableStateOf(true) }
    var colorScaleExpanded by remember(selectedLocalId) { mutableStateOf(false) }
    var glowBlendExpanded by remember(selectedLocalId) { mutableStateOf(false) }
    var motionFlagsExpanded by remember(selectedLocalId) { mutableStateOf(false) }
    var textureExpanded by remember(selectedLocalId) { mutableStateOf(false) }

    // Sync offline prim particle updates (e.g., OfflineAssetPickerSlot.PARTICLE_TEXTURE, Undo/Redo)
    LaunchedEffect(selectedLocalId, primParticles) {
        if (!backend.isLiveSession && primParticles != lastObservedPrimParticles) {
            lastObservedPrimParticles = primParticles
            val clamped = ParticleParamsClamping.clamp(
                primParticles ?: ParticlePreset.FIRE.toParticleParams(),
            )
            val changedExternally = clamped != params
            params = clamped
            if (primParticles == null) {
                activePreset = ParticlePreset.FIRE
                previewActive = false
            } else if (changedExternally) {
                activePreset = null
            }
            textureUuidText = clamped.textureId.takeUnless { it == ZERO_UUID }?.toString().orEmpty()
            textureUuidError = false
        }
    }

    // Push transient preview override whenever previewActive or params change
    LaunchedEffect(selectedLocalId, previewActive, params) {
        if (previewActive) {
            onUpdateParticlePreview(ParticlePreviewOverride(localId = selectedLocalId, params = params))
        } else {
            onUpdateParticlePreview(null)
        }
    }

    // Always clear transient preview override when leaving tab, changing prim, or closing Build Studio
    DisposableEffect(selectedLocalId) {
        onDispose {
            onUpdateParticlePreview(null)
        }
    }

    fun reportFeedback(message: String, isError: Boolean = false) {
        localFeedback = if (isError) AsyncActionFeedback.Error(message) else AsyncActionFeedback.Success(message)
        onStatus(message, isError)
    }

    fun previewParams(next: ParticleParams, preset: ParticlePreset? = null): ParticleParams {
        val clamped = ParticleParamsClamping.clamp(next)
        params = clamped
        activePreset = preset
        previewActive = true
        return clamped
    }

    fun commitOfflineParticles(next: ParticleParams) {
        if (!backend.isLiveSession) {
            val clamped = ParticleParamsClamping.clamp(next)
            val _ = backend.updateObjectParticles(selectedLocalId, clamped) { err ->
                reportFeedback(err, isError = true)
            }
        }
    }

    fun commitCurrentParams() {
        commitOfflineParticles(params)
    }

    fun updateParams(next: ParticleParams, preset: ParticlePreset? = null) {
        val clamped = previewParams(next, preset = preset)
        commitOfflineParticles(clamped)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_particles_tab"),
        verticalArrangement = Arrangement.spacedBy(look.sectionCardStackSpacing),
    ) {
        val bannerFeedback = when {
            !isConnected -> AsyncActionFeedback.Error(backend.disconnectedMessage)
            !canModify -> AsyncActionFeedback.Error(readOnlyMsg)
            else -> localFeedback
        }
        LinkpointInlineStatusBanner(
            feedback = bannerFeedback,
            onDismiss = if (isConnected && canModify && localFeedback !is AsyncActionFeedback.Idle) {
                { localFeedback = AsyncActionFeedback.Idle }
            } else {
                null
            },
            testTag = "particles_status_banner",
        )

        // Live Preview Pill + Quick Controls Header
        ThemedFlowActionRow(
            horizontalSpacing = density.listSpacing,
            verticalSpacing = density.listSpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
            fillMaxWidth = true,
        ) {
            ThemedSectionTitle(
                title = stringResource(BuildStudioR.string.world_build_studio_particles_presets_label),
            )
            ThemedChip(
                selected = previewActive,
                onClick = { previewActive = !previewActive },
                label = stringResource(
                    if (previewActive) {
                        BuildStudioR.string.world_build_studio_particles_live_preview
                    } else {
                        BuildStudioR.string.world_build_studio_particles_preview_paused
                    },
                ),
                icon = if (previewActive) LinkpointIcons.Media.Pause else LinkpointIcons.Media.Play,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("particles_live_preview_toggle"),
            )
        }

        // Preset Chip Strip
        LinkpointHorizontalScrollStrip(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("particles_preset_strip"),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            for (preset in ParticlePreset.entries) {
                val presetLabel = particlePresetLabel(preset)
                ThemedChip(
                    selected = activePreset == preset,
                    onClick = {
                        val presetParams = preset.toParticleParams()
                        textureUuidText = presetParams.textureId.takeUnless { it == ZERO_UUID }?.toString().orEmpty()
                        textureUuidError = false
                        updateParams(presetParams, preset = preset)
                    },
                    label = presetLabel,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("particles_preset_${preset.id}"),
                )
            }
        }

        // 1. Pattern & Rate
        BuildStudioParticlesPatternRateSection(
            params = params,
            expanded = patternExpanded,
            listSpacing = density.listSpacing,
            onToggle = { patternExpanded = !patternExpanded },
            onPreviewParams = { next -> val _ = previewParams(next) },
            onCommitParams = ::commitCurrentParams,
            onUpdateParams = { next -> updateParams(next) },
        )

        // 2. Color & Scale
        BuildStudioParticlesColorScaleSection(
            params = params,
            expanded = colorScaleExpanded,
            listSpacing = density.listSpacing,
            colorSampler = colorSampler,
            onToggle = { colorScaleExpanded = !colorScaleExpanded },
            onPreviewParams = { next -> val _ = previewParams(next) },
            onCommitParams = ::commitCurrentParams,
            onUpdateParams = { next -> updateParams(next) },
        )

        // 3. Glow & Blend
        BuildStudioParticlesGlowBlendSection(
            params = params,
            expanded = glowBlendExpanded,
            listSpacing = density.listSpacing,
            onToggle = { glowBlendExpanded = !glowBlendExpanded },
            onPreviewParams = { next -> val _ = previewParams(next) },
            onCommitParams = ::commitCurrentParams,
            onUpdateParams = { next -> updateParams(next) },
        )

        // 4. Motion & Flags
        BuildStudioParticlesMotionFlagsSection(
            params = params,
            expanded = motionFlagsExpanded,
            listSpacing = density.listSpacing,
            onToggle = { motionFlagsExpanded = !motionFlagsExpanded },
            onPreviewParams = { next -> val _ = previewParams(next) },
            onCommitParams = ::commitCurrentParams,
            onUpdateParams = { next -> updateParams(next) },
        )

        // 5. Texture UUID
        BuildStudioParticlesTextureSection(
            params = params,
            expanded = textureExpanded,
            listSpacing = density.listSpacing,
            assetDisplayNames = assetDisplayNames,
            textureUuidText = textureUuidText,
            textureUuidError = textureUuidError,
            invalidUuidMsg = invalidUuidMsg,
            texturePickerTitle = texturePickerTitle,
            host = host,
            onToggle = { textureExpanded = !textureExpanded },
            onTextureUuidTextChange = { textureUuidText = it },
            onTextureUuidErrorChange = { textureUuidError = it },
            onOpenAssetPicker = onOpenAssetPicker,
            onUpdateParams = { next -> updateParams(next) },
        )

        // Action Bar: Deploy Script to Prim, Copy LSL, Stop Preview, Reset to Prim
        BuildStudioParticlesActionsCard(
            listSpacing = density.listSpacing,
            deploying = deploying,
            onDeployScript = {
                if (!isConnected) {
                    reportFeedback(backend.disconnectedMessage, isError = true)
                    return@BuildStudioParticlesActionsCard
                }
                if (!canModify) {
                    reportFeedback(readOnlyMsg, isError = true)
                    return@BuildStudioParticlesActionsCard
                }
                val lslSource = ParticleLslGenerator.generate(params)
                val scriptName = "Linkpoint Particles"
                deploying = true
                scope.launch {
                    try {
                        val result = backend.deployTaskScript(
                            localId = selectedLocalId,
                            objectId = selectedObject.fullId,
                            name = scriptName,
                            source = lslSource,
                            particles = if (!backend.isLiveSession) params else null,
                            onError = { err -> reportFeedback(err, isError = true) },
                        )
                        val err = result.errorMessage
                        if (result.success) {
                            previewActive = false
                            onUpdateParticlePreview(null)
                            reportFeedback(deployedMsg, isError = false)
                        } else if (err != null) {
                            reportFeedback(err, isError = true)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } finally {
                        deploying = false
                    }
                }
            },
            onCopyLsl = {
                val lsl = ParticleLslGenerator.generate(params)
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("llParticleSystem LSL", lsl))
                reportFeedback(copiedMsg, isError = false)
            },
            onStopPreview = {
                previewActive = false
                onUpdateParticlePreview(null)
                reportFeedback(stoppedMsg, isError = false)
            },
            onResetToPrim = {
                val restored = ParticleParamsClamping.clamp(
                    selectedObject.particles ?: ParticlePreset.FIRE.toParticleParams(),
                )
                params = restored
                activePreset = if (selectedObject.particles == null) ParticlePreset.FIRE else null
                textureUuidText = restored.textureId.takeUnless { it == ZERO_UUID }?.toString().orEmpty()
                textureUuidError = false
                previewActive = false
                onUpdateParticlePreview(null)
                reportFeedback(resetMsg, isError = false)
            },
        )
    }
}

@Composable
private fun BuildStudioParticlesPatternRateSection(
    params: ParticleParams,
    expanded: Boolean,
    listSpacing: Dp,
    onToggle: () -> Unit,
    onPreviewParams: (ParticleParams) -> Unit,
    onCommitParams: () -> Unit,
    onUpdateParams: (ParticleParams) -> Unit,
) {
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_particles_section_pattern_rate),
        expanded = expanded,
        onToggle = onToggle,
        containerModifier = Modifier.testTag("particles_section_pattern_rate"),
        modifier = Modifier.testTag("particles_section_pattern_rate_header"),
    ) {
        ThemedAccordionBodyContainer { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    for (pattern in ParticleParamsClamping.VALID_PATTERNS) {
                        ThemedChip(
                            selected = params.pattern == pattern,
                            onClick = { onUpdateParams(params.copy(pattern = pattern)) },
                            label = particlePatternLabel(pattern),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("particles_pattern_$pattern"),
                        )
                    }
                }
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_burst_rate),
                    value = params.burstRate.coerceIn(0.01f, 5.0f),
                    onValueChange = { onPreviewParams(params.copy(burstRate = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0.01f..5.0f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} s" },
                    modifier = Modifier.testTag("particles_burst_rate"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_burst_count),
                    value = params.burstPartCount.toFloat().coerceIn(1f, 64f),
                    onValueChange = { onPreviewParams(params.copy(burstPartCount = it.roundToInt().coerceIn(1, 255))) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 1f..64f,
                    valueFormatter = { it.roundToInt().toString() },
                    modifier = Modifier.testTag("particles_burst_count"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_part_max_age),
                    value = params.partMaxAge.coerceIn(0.1f, 30.0f),
                    onValueChange = { onPreviewParams(params.copy(partMaxAge = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0.1f..30.0f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 1)} s" },
                    modifier = Modifier.testTag("particles_part_max_age"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_burst_radius),
                    value = params.burstRadius.coerceIn(0f, 10f),
                    onValueChange = { onPreviewParams(params.copy(burstRadius = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..10f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    modifier = Modifier.testTag("particles_burst_radius"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_speed_min),
                    value = params.burstSpeedMin.coerceIn(0f, 15f),
                    onValueChange = { nextMin ->
                        onPreviewParams(
                            params.copy(
                                burstSpeedMin = nextMin,
                                burstSpeedMax = maxOf(nextMin, params.burstSpeedMax),
                            ),
                        )
                    },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..15f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m/s" },
                    modifier = Modifier.testTag("particles_speed_min"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_speed_max),
                    value = params.burstSpeedMax.coerceIn(0f, 15f),
                    onValueChange = { nextMax ->
                        onPreviewParams(
                            params.copy(
                                burstSpeedMin = minOf(params.burstSpeedMin, nextMax),
                                burstSpeedMax = nextMax,
                            ),
                        )
                    },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..15f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m/s" },
                    modifier = Modifier.testTag("particles_speed_max"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_inner_angle),
                    value = params.innerAngle.coerceIn(0f, ParticleParamsClamping.MAX_ANGLE),
                    onValueChange = { onPreviewParams(params.copy(innerAngle = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..ParticleParamsClamping.MAX_ANGLE,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} rad" },
                    modifier = Modifier.testTag("particles_inner_angle"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_outer_angle),
                    value = params.outerAngle.coerceIn(0f, ParticleParamsClamping.MAX_ANGLE),
                    onValueChange = { onPreviewParams(params.copy(outerAngle = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..ParticleParamsClamping.MAX_ANGLE,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} rad" },
                    modifier = Modifier.testTag("particles_outer_angle"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_source_max_age),
                    value = params.maxAge.coerceIn(0f, 60f),
                    onValueChange = { onPreviewParams(params.copy(maxAge = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..60f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 1)} s" },
                    modifier = Modifier.testTag("particles_source_max_age"),
                )
            }
        }
    }
}

@Composable
private fun BuildStudioParticlesColorScaleSection(
    params: ParticleParams,
    expanded: Boolean,
    listSpacing: Dp,
    colorSampler: BuildStudioColorSamplerState?,
    onToggle: () -> Unit,
    onPreviewParams: (ParticleParams) -> Unit,
    onCommitParams: () -> Unit,
    onUpdateParams: (ParticleParams) -> Unit,
) {
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_particles_section_color_scale),
        expanded = expanded,
        onToggle = onToggle,
        containerModifier = Modifier.testTag("particles_section_color_scale"),
        modifier = Modifier.testTag("particles_section_color_scale_header"),
    ) {
        ThemedAccordionBodyContainer { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                PbrColorCard(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_start_color),
                    r = params.startColor.getOrElse(0) { 1f },
                    g = params.startColor.getOrElse(1) { 1f },
                    b = params.startColor.getOrElse(2) { 1f },
                    enabled = true,
                    onRChange = { r ->
                        val next = params.startColor.copyOf().also { it[0] = r }
                        onPreviewParams(params.copy(startColor = next))
                    },
                    onGChange = { g ->
                        val next = params.startColor.copyOf().also { it[1] = g }
                        onPreviewParams(params.copy(startColor = next))
                    },
                    onBChange = { b ->
                        val next = params.startColor.copyOf().also { it[2] = b }
                        onPreviewParams(params.copy(startColor = next))
                    },
                    onCommit = onCommitParams,
                    testTagPrefix = "particles_start_color",
                    colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
                    colorSampler = colorSampler,
                    onApplySampledColor = { rgb ->
                        val next = floatArrayOf(rgb[0], rgb[1], rgb[2], params.startColor.getOrElse(3) { 1f })
                        onUpdateParams(params.copy(startColor = next))
                    },
                    embeddedInAccordion = true,
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_start_alpha),
                    value = params.startColor.getOrElse(3) { 1f },
                    onValueChange = { a ->
                        val next = params.startColor.copyOf().also { it[3] = a }
                        onPreviewParams(params.copy(startColor = next))
                    },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..1f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_start_alpha"),
                )
                PbrColorCard(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_end_color),
                    r = params.endColor.getOrElse(0) { 1f },
                    g = params.endColor.getOrElse(1) { 1f },
                    b = params.endColor.getOrElse(2) { 1f },
                    enabled = true,
                    onRChange = { r ->
                        val next = params.endColor.copyOf().also { it[0] = r }
                        onPreviewParams(params.copy(endColor = next))
                    },
                    onGChange = { g ->
                        val next = params.endColor.copyOf().also { it[1] = g }
                        onPreviewParams(params.copy(endColor = next))
                    },
                    onBChange = { b ->
                        val next = params.endColor.copyOf().also { it[2] = b }
                        onPreviewParams(params.copy(endColor = next))
                    },
                    onCommit = onCommitParams,
                    testTagPrefix = "particles_end_color",
                    colorTarget = ColorSamplingTarget.DISPLAY_SRGB,
                    colorSampler = colorSampler,
                    onApplySampledColor = { rgb ->
                        val next = floatArrayOf(rgb[0], rgb[1], rgb[2], params.endColor.getOrElse(3) { 0f })
                        onUpdateParams(params.copy(endColor = next))
                    },
                    embeddedInAccordion = true,
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_end_alpha),
                    value = params.endColor.getOrElse(3) { 0f },
                    onValueChange = { a ->
                        val next = params.endColor.copyOf().also { it[3] = a }
                        onPreviewParams(params.copy(endColor = next))
                    },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..1f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_end_alpha"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_start_scale_x),
                    value = params.startScaleX,
                    onValueChange = { onPreviewParams(params.copy(startScaleX = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = ParticleParamsClamping.MIN_SCALE..ParticleParamsClamping.MAX_SCALE,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    modifier = Modifier.testTag("particles_start_scale_x"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_start_scale_y),
                    value = params.startScaleY,
                    onValueChange = { onPreviewParams(params.copy(startScaleY = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = ParticleParamsClamping.MIN_SCALE..ParticleParamsClamping.MAX_SCALE,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    modifier = Modifier.testTag("particles_start_scale_y"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_end_scale_x),
                    value = params.endScaleX,
                    onValueChange = { onPreviewParams(params.copy(endScaleX = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = ParticleParamsClamping.MIN_SCALE..ParticleParamsClamping.MAX_SCALE,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    modifier = Modifier.testTag("particles_end_scale_x"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_end_scale_y),
                    value = params.endScaleY,
                    onValueChange = { onPreviewParams(params.copy(endScaleY = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = ParticleParamsClamping.MIN_SCALE..ParticleParamsClamping.MAX_SCALE,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} m" },
                    modifier = Modifier.testTag("particles_end_scale_y"),
                )
            }
        }
    }
}

@Composable
private fun BuildStudioParticlesGlowBlendSection(
    params: ParticleParams,
    expanded: Boolean,
    listSpacing: Dp,
    onToggle: () -> Unit,
    onPreviewParams: (ParticleParams) -> Unit,
    onCommitParams: () -> Unit,
    onUpdateParams: (ParticleParams) -> Unit,
) {
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_particles_section_glow_blend),
        expanded = expanded,
        onToggle = onToggle,
        containerModifier = Modifier.testTag("particles_section_glow_blend"),
        modifier = Modifier.testTag("particles_section_glow_blend_header"),
    ) {
        ThemedAccordionBodyContainer { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_start_glow),
                    value = params.startGlow,
                    onValueChange = { onPreviewParams(params.copy(startGlow = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..1f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_start_glow"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_end_glow),
                    value = params.endGlow,
                    onValueChange = { onPreviewParams(params.copy(endGlow = it)) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = 0f..1f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_end_glow"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_emissive),
                    checked = params.emissive,
                    onCheckedChange = { enabled ->
                        onUpdateParams(params.withFlag(ParticleParams.FLAG_EMISSIVE, enabled))
                    },
                    modifier = Modifier.testTag("particles_flag_emissive"),
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_particles_blend_source),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    for (bf in ParticleParamsClamping.VALID_BLEND_FUNCS) {
                        ThemedChip(
                            selected = params.blendFuncSource == bf,
                            onClick = { onUpdateParams(params.copy(blendFuncSource = bf)) },
                            label = particleBlendFuncLabel(bf),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("particles_blend_src_$bf"),
                        )
                    }
                }
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_particles_blend_dest),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(listSpacing),
                    verticalArrangement = Arrangement.spacedBy(listSpacing),
                ) {
                    for (bf in ParticleParamsClamping.VALID_BLEND_FUNCS) {
                        ThemedChip(
                            selected = params.blendFuncDest == bf,
                            onClick = { onUpdateParams(params.copy(blendFuncDest = bf)) },
                            label = particleBlendFuncLabel(bf),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("particles_blend_dst_$bf"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioParticlesMotionFlagsSection(
    params: ParticleParams,
    expanded: Boolean,
    listSpacing: Dp,
    onToggle: () -> Unit,
    onPreviewParams: (ParticleParams) -> Unit,
    onCommitParams: () -> Unit,
    onUpdateParams: (ParticleParams) -> Unit,
) {
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_particles_section_motion_flags),
        expanded = expanded,
        onToggle = onToggle,
        containerModifier = Modifier.testTag("particles_section_motion_flags"),
        modifier = Modifier.testTag("particles_section_motion_flags_header"),
    ) {
        ThemedAccordionBodyContainer { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_accel_x),
                    value = params.partAcceleration.x.coerceIn(-20f, 20f),
                    onValueChange = { onPreviewParams(params.copy(partAcceleration = params.partAcceleration.copy(x = it))) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = -20f..20f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_accel_x"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_accel_y),
                    value = params.partAcceleration.y.coerceIn(-20f, 20f),
                    onValueChange = { onPreviewParams(params.copy(partAcceleration = params.partAcceleration.copy(y = it))) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = -20f..20f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_accel_y"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_accel_z),
                    value = params.partAcceleration.z.coerceIn(-20f, 20f),
                    onValueChange = { onPreviewParams(params.copy(partAcceleration = params.partAcceleration.copy(z = it))) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = -20f..20f,
                    valueFormatter = { LocaleFormatters.formatDecimal(it, decimals = 2) },
                    modifier = Modifier.testTag("particles_accel_z"),
                )
                ThemedLabeledSlider(
                    label = stringResource(BuildStudioR.string.world_build_studio_particles_omega_z),
                    value = params.angularVelocity.z.coerceIn(-10f, 10f),
                    onValueChange = { onPreviewParams(params.copy(angularVelocity = Vec3(params.angularVelocity.x, params.angularVelocity.y, it))) },
                    onValueChangeFinished = onCommitParams,
                    valueRange = -10f..10f,
                    valueFormatter = { "${LocaleFormatters.formatDecimal(it, decimals = 2)} rad/s" },
                    modifier = Modifier.testTag("particles_omega_z"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_interp_color),
                    checked = params.interpColor,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_INTERP_COLOR, it)) },
                    modifier = Modifier.testTag("particles_flag_interp_color"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_interp_scale),
                    checked = params.interpScale,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_INTERP_SCALE, it)) },
                    modifier = Modifier.testTag("particles_flag_interp_scale"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_bounce),
                    checked = params.bounce,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_BOUNCE, it)) },
                    modifier = Modifier.testTag("particles_flag_bounce"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_wind),
                    checked = params.wind,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_WIND, it)) },
                    modifier = Modifier.testTag("particles_flag_wind"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_follow_src),
                    checked = params.followSrc,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_FOLLOW_SRC, it)) },
                    modifier = Modifier.testTag("particles_flag_follow_src"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_follow_vel),
                    checked = params.followVelocity,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_FOLLOW_VELOCITY, it)) },
                    modifier = Modifier.testTag("particles_flag_follow_vel"),
                )
                ThemedSwitchRow(
                    title = stringResource(BuildStudioR.string.world_build_studio_particles_flag_ribbon),
                    checked = params.ribbon,
                    onCheckedChange = { onUpdateParams(params.withFlag(ParticleParams.FLAG_RIBBON, it)) },
                    modifier = Modifier.testTag("particles_flag_ribbon"),
                )
            }
        }
    }
}

@Composable
private fun BuildStudioParticlesTextureSection(
    params: ParticleParams,
    expanded: Boolean,
    listSpacing: Dp,
    assetDisplayNames: Map<UUID, String>,
    textureUuidText: String,
    textureUuidError: Boolean,
    invalidUuidMsg: String,
    texturePickerTitle: String,
    host: ViewerHost?,
    onToggle: () -> Unit,
    onTextureUuidTextChange: (String) -> Unit,
    onTextureUuidErrorChange: (Boolean) -> Unit,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID) -> Unit) -> Unit,
    onUpdateParams: (ParticleParams) -> Unit,
) {
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_studio_particles_section_texture),
        expanded = expanded,
        onToggle = onToggle,
        containerModifier = Modifier.testTag("particles_section_texture"),
        modifier = Modifier.testTag("particles_section_texture_header"),
    ) {
        ThemedAccordionBodyContainer { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                val resolvedTextureName = params.textureId
                    .takeUnless { it == ZERO_UUID }
                    ?.let { assetDisplayNames[it] }
                if (resolvedTextureName != null) {
                    Text(
                        text = resolvedTextureName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("particles_texture_display_name"),
                    )
                }
                val textureUuidLabel = stringResource(BuildStudioR.string.world_build_studio_particles_texture_uuid_label)
                ThemedTextField(
                    value = textureUuidText,
                    onValueChange = { raw: String ->
                        onTextureUuidTextChange(raw)
                        val trimmed = raw.trim()
                        if (trimmed.isEmpty()) {
                            onTextureUuidErrorChange(false)
                            onUpdateParams(params.copy(textureId = ZERO_UUID))
                        } else {
                            val parsed = BuildStudioTextureLogic.parseRequiredUuid(trimmed)
                            if (parsed != null) {
                                onTextureUuidErrorChange(false)
                                onUpdateParams(params.copy(textureId = parsed))
                            } else {
                                onTextureUuidErrorChange(true)
                            }
                        }
                    },
                    label = { Text(textureUuidLabel) },
                    isError = textureUuidError,
                    supportingText = if (textureUuidError) {
                        { Text(invalidUuidMsg) }
                    } else {
                        null
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                        .testTag("particles_texture_uuid_input"),
                )
                ThemedFlowActionRow(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ThemedButton(
                        onClick = {
                            onOpenAssetPicker(
                                InventoryActionLogic.ASSET_TEXTURE,
                                texturePickerTitle,
                            ) { pickedUuid ->
                                onTextureUuidTextChange(pickedUuid.toString())
                                onTextureUuidErrorChange(false)
                                onUpdateParams(params.copy(textureId = pickedUuid))
                            }
                        },
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("particles_pick_texture_button"),
                    ) {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_particles_pick_texture),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = {
                            onTextureUuidTextChange("")
                            onTextureUuidErrorChange(false)
                            onUpdateParams(params.copy(textureId = ZERO_UUID))
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("particles_clear_texture_button"),
                    ) {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_particles_clear_texture),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioParticlesActionsCard(
    listSpacing: Dp,
    deploying: Boolean,
    onDeployScript: () -> Unit,
    onCopyLsl: () -> Unit,
    onStopPreview: () -> Unit,
    onResetToPrim: () -> Unit,
) {
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("particles_actions_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalSpacing = listSpacing,
                verticalSpacing = listSpacing,
                fillMaxWidth = true,
            ) {
                ThemedButton(
                    enabled = !deploying,
                    onClick = onDeployScript,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("particles_deploy_script_button"),
                ) {
                    Text(
                        text = stringResource(
                            if (deploying) {
                                BuildStudioR.string.world_build_studio_particles_deploying
                            } else {
                                BuildStudioR.string.world_build_studio_particles_deploy_script
                            },
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onCopyLsl,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("particles_copy_lsl_button"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_particles_copy_lsl),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onStopPreview,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("particles_stop_preview_button"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_particles_stop_preview),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onResetToPrim,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("particles_reset_to_prim_button"),
                ) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_particles_reset_to_prim),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun ParticleParams.withFlag(flag: Long, enabled: Boolean): ParticleParams = copy(
    dataFlags = if (enabled) dataFlags or flag else dataFlags and flag.inv(),
)

@Composable
private fun particlePresetLabel(preset: ParticlePreset): String = when (preset) {
    ParticlePreset.FIRE -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_fire)
    ParticlePreset.SMOKE -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_smoke)
    ParticlePreset.SPARKLES -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_sparkles)
    ParticlePreset.RAIN -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_rain)
    ParticlePreset.FOUNTAIN -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_fountain)
    ParticlePreset.MAGIC_SWIRL -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_magic_swirl)
    ParticlePreset.RIBBON_TRAIL -> stringResource(BuildStudioR.string.world_build_studio_particles_preset_ribbon_trail)
}

@Composable
private fun particlePatternLabel(pattern: Int): String = when (pattern) {
    ParticleParams.PATTERN_DROP -> stringResource(BuildStudioR.string.world_build_studio_particles_pattern_drop)
    ParticleParams.PATTERN_EXPLODE -> stringResource(BuildStudioR.string.world_build_studio_particles_pattern_explode)
    ParticleParams.PATTERN_ANGLE -> stringResource(BuildStudioR.string.world_build_studio_particles_pattern_angle)
    ParticleParams.PATTERN_ANGLE_CONE -> stringResource(BuildStudioR.string.world_build_studio_particles_pattern_angle_cone)
    ParticleParams.PATTERN_ANGLE_CONE_EMPTY -> stringResource(BuildStudioR.string.world_build_studio_particles_pattern_angle_cone_empty)
    else -> stringResource(BuildStudioR.string.world_build_studio_particles_pattern_explode)
}

@Composable
private fun particleBlendFuncLabel(blendFunc: Int): String = when (blendFunc) {
    ParticleParams.BF_ONE -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_one)
    ParticleParams.BF_ZERO -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_zero)
    ParticleParams.BF_DEST_COLOR -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_dest_color)
    ParticleParams.BF_SOURCE_COLOR -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_source_color)
    ParticleParams.BF_ONE_MINUS_DEST_COLOR -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_inv_dest_color)
    ParticleParams.BF_ONE_MINUS_SOURCE_COLOR -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_inv_source_color)
    ParticleParams.BF_SOURCE_ALPHA -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_src_alpha)
    ParticleParams.BF_ONE_MINUS_SOURCE_ALPHA -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_inv_src_alpha)
    else -> stringResource(BuildStudioR.string.world_build_studio_particles_blend_src_alpha)
}
