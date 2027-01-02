package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.audio.LocalSoundAudition
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.SoundEmitterLslGenerator
import app.linkpoint.core.scene.SoundEmitterMode
import app.linkpoint.core.scene.SoundEmitterParams
import app.linkpoint.core.scene.SoundEmitterPreset
import app.linkpoint.core.scene.SoundRadiusPreviewOverride
import app.linkpoint.core.scene.SoundTriggerCondition
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocaleFormatters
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

private const val ASSET_TYPE_SOUND: Int = 1
private const val SOUND_RADIUS_SLIDER_MAX_METERS: Float = 64f

@Composable
internal fun BuildStudioSoundTabHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectPropertiesInfo?,
    assetDisplayNameCache: BuildStudioAssetDisplayNameCache,
    rlvaAllowsEdit: Boolean,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID) -> Unit) -> Unit,
    onUpdateSoundAudition: (LocalSoundAudition?) -> Unit,
    onUpdateSoundRadiusPreview: (SoundRadiusPreviewOverride?) -> Unit,
    onStatus: (String, Boolean) -> Unit,
    host: ViewerHost? = null,
) {
    BuildStudioSoundTab(
        backend = backend,
        selectedObject = selectedObject,
        inspectInfo = inspectInfo,
        assetDisplayNames = assetDisplayNameCache.assetDisplayNames,
        rlvaAllowsEdit = rlvaAllowsEdit,
        onOpenAssetPicker = onOpenAssetPicker,
        onUpdateSoundAudition = onUpdateSoundAudition,
        onUpdateSoundRadiusPreview = onUpdateSoundRadiusPreview,
        onStatus = onStatus,
        host = host,
    )
}

@Composable
fun BuildStudioSoundTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    inspectInfo: ObjectPropertiesInfo?,
    assetDisplayNames: Map<UUID, String> = emptyMap(),
    rlvaAllowsEdit: Boolean = true,
    onOpenAssetPicker: (assetType: Int, title: String, onPicked: (UUID) -> Unit) -> Unit = { _, _, _ -> },
    onUpdateSoundAudition: (LocalSoundAudition?) -> Unit = {},
    onUpdateSoundRadiusPreview: (SoundRadiusPreviewOverride?) -> Unit = {},
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    host: ViewerHost? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalLinkpointLook.current.densityTokens

    val isConnected = backend.canMutate
    val selectedLocalId = selectedObject.localId
    val primSound = remember(selectedObject) { BuildFeaturesSnapshot.from(selectedObject).sound }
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

    val readOnlyMsg = stringResource(BuildStudioR.string.world_build_studio_sound_read_only)
    val copiedMsg = stringResource(BuildStudioR.string.world_build_studio_sound_lsl_copied)
    val deployedMsg = stringResource(BuildStudioR.string.world_build_studio_sound_deploy_success)
    val resetMsg = stringResource(BuildStudioR.string.world_build_studio_sound_reset_status)
    val stoppedMsg = stringResource(BuildStudioR.string.world_build_studio_sound_audition_stopped)
    val invalidUuidMsg = stringResource(BuildStudioR.string.world_build_studio_sound_invalid_uuid)
    val soundPickerTitle = stringResource(BuildStudioR.string.world_build_studio_sound_pick_asset)

    var params by remember(selectedLocalId) {
        mutableStateOf(
            if (primSound != null) {
                SoundEmitterParams.fromObjectSound(primSound)
            } else {
                SoundEmitterParams()
            },
        )
    }
    var activePreset by remember(selectedLocalId) { mutableStateOf<SoundEmitterPreset?>(null) }
    var auditionActive by remember(selectedLocalId) { mutableStateOf(false) }
    var deploying by remember(selectedLocalId) { mutableStateOf(false) }
    var soundUuidText by remember(selectedLocalId) {
        mutableStateOf(
            params.soundId.takeUnless { it == SoundEmitterParams.ZERO_UUID }?.toString().orEmpty(),
        )
    }
    var soundUuidError by remember(selectedLocalId) { mutableStateOf(false) }
    var localFeedback by remember(selectedLocalId) {
        mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    }

    // Push transient 3D radius preview cube while Sound tab is active
    LaunchedEffect(selectedLocalId, params.radius) {
        if (params.radius > 0f) {
            onUpdateSoundRadiusPreview(
                SoundRadiusPreviewOverride(
                    localId = selectedLocalId,
                    radiusMeters = params.radius,
                ),
            )
        } else {
            onUpdateSoundRadiusPreview(null)
        }
    }

    // Push transient local spatial audition preview while auditionActive is true
    LaunchedEffect(selectedLocalId, auditionActive, params) {
        if (auditionActive && params.soundId != SoundEmitterParams.ZERO_UUID) {
            val clean = params.sanitized()
            onUpdateSoundAudition(
                LocalSoundAudition(
                    localId = selectedLocalId,
                    objectId = selectedObject.fullId,
                    position = selectedObject.position,
                    soundId = clean.soundId,
                    gain = clean.gain,
                    radius = clean.radius,
                    flags = clean.toSoundFlags(),
                ),
            )
        } else {
            onUpdateSoundAudition(null)
        }
    }

    // Always stop local audition and clear radius preview when leaving tab, changing prim, or closing Build Studio
    DisposableEffect(selectedLocalId) {
        onDispose {
            onUpdateSoundAudition(null)
            onUpdateSoundRadiusPreview(null)
        }
    }

    fun reportFeedback(message: String, isError: Boolean = false) {
        localFeedback = if (isError) AsyncActionFeedback.Error(message) else AsyncActionFeedback.Success(message)
        onStatus(message, isError)
    }

    fun updateParams(next: SoundEmitterParams, preset: SoundEmitterPreset? = null) {
        params = next.sanitized()
        activePreset = preset
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("build_studio_sound_tab"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        LinkpointInlineStatusBanner(
            feedback = localFeedback,
            onDismiss = if (localFeedback !is AsyncActionFeedback.Idle) {
                { localFeedback = AsyncActionFeedback.Idle }
            } else {
                null
            },
            modifier = Modifier.testTag("build_studio_sound_feedback"),
        )

        // Quick Presets Strip
        BuildStudioSoundPresetsCard(
            activePreset = activePreset,
            listSpacing = density.listSpacing,
            onSelectPreset = { preset ->
                updateParams(preset.toParams(soundId = params.soundId), preset = preset)
            },
        )

        // Sound Asset Card (Inventory picker + UUID input)
        BuildStudioSoundAssetCard(
            params = params,
            assetDisplayNames = assetDisplayNames,
            soundUuidText = soundUuidText,
            soundUuidError = soundUuidError,
            invalidUuidMsg = invalidUuidMsg,
            soundPickerTitle = soundPickerTitle,
            isLiveSession = backend.isLiveSession,
            host = host,
            listSpacing = density.listSpacing,
            onSoundUuidTextChange = { text ->
                soundUuidText = text
                val trimmed = text.trim()
                if (trimmed.isEmpty()) {
                    soundUuidError = false
                    updateParams(params.copy(soundId = SoundEmitterParams.ZERO_UUID))
                } else {
                    val parsed = runCatching { UUID.fromString(trimmed) }.getOrNull()
                    if (parsed != null) {
                        soundUuidError = false
                        updateParams(params.copy(soundId = parsed))
                    } else {
                        soundUuidError = true
                    }
                }
            },
            onOpenAssetPicker = {
                onOpenAssetPicker(ASSET_TYPE_SOUND, soundPickerTitle) { pickedId ->
                    soundUuidText = pickedId.toString()
                    soundUuidError = false
                    updateParams(params.copy(soundId = pickedId))
                }
            },
        )

        // Playback Mode & Trigger Condition Card
        BuildStudioSoundModeCard(
            params = params,
            listSpacing = density.listSpacing,
            onModeSelected = { mode -> updateParams(params.copy(mode = mode)) },
            onTriggerSelected = { trigger -> updateParams(params.copy(triggerCondition = trigger)) },
        )

        // Attenuation & Live Audition Card
        BuildStudioSoundAttenuationCard(
            params = params,
            auditionActive = auditionActive,
            listSpacing = density.listSpacing,
            onGainChange = { gain -> updateParams(params.copy(gain = gain)) },
            onRadiusChange = { radius -> updateParams(params.copy(radius = radius)) },
            onToggleAudition = { enabled ->
                if (enabled && params.soundId == SoundEmitterParams.ZERO_UUID) {
                    auditionActive = false
                    reportFeedback(
                        context.getString(BuildStudioR.string.world_build_studio_sound_audition_needs_uuid),
                        isError = true,
                    )
                } else {
                    auditionActive = enabled
                }
            },
        )

        // Action Bar: Deploy Script, Copy LSL, Stop Audition, Reset to Prim
        BuildStudioSoundActionsCard(
            listSpacing = density.listSpacing,
            deploying = deploying,
            auditionActive = auditionActive,
            onDeployScript = {
                if (!isConnected) {
                    reportFeedback(backend.disconnectedMessage, isError = true)
                    return@BuildStudioSoundActionsCard
                }
                if (!canModify) {
                    reportFeedback(readOnlyMsg, isError = true)
                    return@BuildStudioSoundActionsCard
                }
                val lslSource = SoundEmitterLslGenerator.generate(params)
                val scriptName = "Linkpoint Sound Emitter"
                deploying = true
                scope.launch {
                    try {
                        val result = backend.deployTaskScript(
                            localId = selectedLocalId,
                            objectId = selectedObject.fullId,
                            name = scriptName,
                            source = lslSource,
                            onError = { err -> reportFeedback(err, isError = true) },
                        )
                        val err = result.errorMessage
                        if (result.success) {
                            auditionActive = false
                            onUpdateSoundAudition(null)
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
                val lsl = SoundEmitterLslGenerator.generate(params)
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("Sound Emitter LSL", lsl))
                reportFeedback(copiedMsg, isError = false)
            },
            onStopAudition = {
                auditionActive = false
                onUpdateSoundAudition(null)
                reportFeedback(stoppedMsg, isError = false)
            },
            onResetToPrim = {
                val restored = if (primSound != null) {
                    SoundEmitterParams.fromObjectSound(primSound)
                } else {
                    SoundEmitterParams()
                }
                params = restored
                activePreset = null
                soundUuidText = restored.soundId.takeUnless { it == SoundEmitterParams.ZERO_UUID }?.toString().orEmpty()
                soundUuidError = false
                auditionActive = false
                onUpdateSoundAudition(null)
                reportFeedback(resetMsg, isError = false)
            },
        )
    }
}

@Composable
private fun BuildStudioSoundPresetsCard(
    activePreset: SoundEmitterPreset?,
    listSpacing: androidx.compose.ui.unit.Dp,
    onSelectPreset: (SoundEmitterPreset) -> Unit,
) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sound_presets_title))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("sound_presets_row"),
                horizontalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                for (preset in SoundEmitterPreset.entries) {
                    ThemedChip(
                        label = soundPresetLabel(preset),
                        selected = activePreset == preset,
                        onClick = { onSelectPreset(preset) },
                        modifier = Modifier.testTag("sound_preset_${preset.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildStudioSoundAssetCard(
    params: SoundEmitterParams,
    assetDisplayNames: Map<UUID, String>,
    soundUuidText: String,
    soundUuidError: Boolean,
    invalidUuidMsg: String,
    soundPickerTitle: String,
    isLiveSession: Boolean,
    host: ViewerHost?,
    listSpacing: androidx.compose.ui.unit.Dp,
    onSoundUuidTextChange: (String) -> Unit,
    onOpenAssetPicker: () -> Unit,
) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sound_asset_title))
            val resolvedName = assetDisplayNames[params.soundId]
            if (!resolvedName.isNullOrBlank()) {
                Text(
                    text = resolvedName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("sound_asset_resolved_name"),
                )
            }
            ThemedTextField(
                value = soundUuidText,
                onValueChange = onSoundUuidTextChange,
                label = { Text(stringResource(BuildStudioR.string.world_build_studio_sound_uuid_label)) },
                supportingText = {
                    Text(stringResource(BuildStudioR.string.world_build_studio_sound_uuid_hint))
                },
                isError = soundUuidError,
                errorMessage = if (soundUuidError) invalidUuidMsg else null,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (host != null) Modifier.worldTextInputFocus(host.worldInput) else Modifier)
                    .testTag("sound_uuid_input"),
            )
            if (isLiveSession) {
                ThemedButton(
                    onClick = onOpenAssetPicker,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sound_pick_inventory_button"),
                ) {
                    Text(soundPickerTitle)
                }
            }
        }
    }
}

@Composable
private fun BuildStudioSoundModeCard(
    params: SoundEmitterParams,
    listSpacing: androidx.compose.ui.unit.Dp,
    onModeSelected: (SoundEmitterMode) -> Unit,
    onTriggerSelected: (SoundTriggerCondition) -> Unit,
) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sound_mode_title))
            ThemedFlowActionRow(modifier = Modifier.testTag("sound_mode_row")) {
                for (mode in SoundEmitterMode.entries) {
                    ThemedChip(
                        label = soundModeLabel(mode),
                        selected = params.mode == mode,
                        onClick = { onModeSelected(mode) },
                        modifier = Modifier.testTag("sound_mode_${mode.name.lowercase()}"),
                    )
                }
            }

            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sound_trigger_title))
            ThemedFlowActionRow(modifier = Modifier.testTag("sound_trigger_row")) {
                for (trigger in SoundTriggerCondition.entries) {
                    ThemedChip(
                        label = soundTriggerLabel(trigger),
                        selected = params.triggerCondition == trigger,
                        onClick = { onTriggerSelected(trigger) },
                        modifier = Modifier.testTag("sound_trigger_${trigger.name.lowercase()}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun BuildStudioSoundAttenuationCard(
    params: SoundEmitterParams,
    auditionActive: Boolean,
    listSpacing: androidx.compose.ui.unit.Dp,
    onGainChange: (Float) -> Unit,
    onRadiusChange: (Float) -> Unit,
    onToggleAudition: (Boolean) -> Unit,
) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_studio_sound_attenuation_title))

            ThemedLabeledSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_sound_gain_label),
                value = params.gain,
                onValueChange = onGainChange,
                valueRange = SoundEmitterParams.MIN_GAIN..SoundEmitterParams.MAX_GAIN,
                valueFormatter = { v -> "${(v * 100f).roundToInt()}%" },
                modifier = Modifier.testTag("sound_gain_slider"),
            )

            val unlimitedRadiusText = stringResource(BuildStudioR.string.world_build_studio_sound_radius_unlimited)
            ThemedLabeledSlider(
                label = stringResource(BuildStudioR.string.world_build_studio_sound_radius_label),
                value = params.radius.coerceIn(0f, SOUND_RADIUS_SLIDER_MAX_METERS),
                onValueChange = onRadiusChange,
                valueRange = 0f..SOUND_RADIUS_SLIDER_MAX_METERS,
                valueFormatter = { v ->
                    if (v <= 0f) {
                        unlimitedRadiusText
                    } else {
                        "${LocaleFormatters.formatDecimal(v, decimals = 1)} m"
                    }
                },
                modifier = Modifier.testTag("sound_radius_slider"),
            )

            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_studio_sound_live_audition_label),
                summary = stringResource(BuildStudioR.string.world_build_studio_sound_live_audition_summary),
                checked = auditionActive,
                onCheckedChange = onToggleAudition,
                modifier = Modifier.testTag("sound_live_audition_switch"),
            )
        }
    }
}

@Composable
private fun BuildStudioSoundActionsCard(
    listSpacing: androidx.compose.ui.unit.Dp,
    deploying: Boolean,
    auditionActive: Boolean,
    onDeployScript: () -> Unit,
    onCopyLsl: () -> Unit,
    onStopAudition: () -> Unit,
    onResetToPrim: () -> Unit,
) {
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedButton(
                onClick = onDeployScript,
                enabled = !deploying,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sound_deploy_script_button"),
            ) {
                Text(
                    stringResource(
                        if (deploying) {
                            BuildStudioR.string.world_build_studio_sound_deploying
                        } else {
                            BuildStudioR.string.world_build_studio_sound_deploy_script
                        },
                    ),
                )
            }
            ThemedFlowActionRow {
                ThemedButton(
                    onClick = onCopyLsl,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.testTag("sound_copy_lsl_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_sound_copy_lsl))
                }
                if (auditionActive) {
                    ThemedButton(
                        onClick = onStopAudition,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier.testTag("sound_stop_audition_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_studio_sound_stop_audition))
                    }
                }
                ThemedButton(
                    onClick = onResetToPrim,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.testTag("sound_reset_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_sound_reset_to_prim))
                }
            }
        }
    }
}

@Composable
private fun soundPresetLabel(preset: SoundEmitterPreset): String = when (preset) {
    SoundEmitterPreset.AMBIENT_RAIN -> stringResource(BuildStudioR.string.world_build_studio_sound_preset_rain)
    SoundEmitterPreset.FIREPLACE -> stringResource(BuildStudioR.string.world_build_studio_sound_preset_fireplace)
    SoundEmitterPreset.SYNC_MASTER_SPEAKER -> stringResource(BuildStudioR.string.world_build_studio_sound_preset_sync_master)
    SoundEmitterPreset.SYNC_SLAVE_SPEAKER -> stringResource(BuildStudioR.string.world_build_studio_sound_preset_sync_slave)
    SoundEmitterPreset.PROXIMITY_CHIME -> stringResource(BuildStudioR.string.world_build_studio_sound_preset_proximity_chime)
}

@Composable
private fun soundModeLabel(mode: SoundEmitterMode): String = when (mode) {
    SoundEmitterMode.LOOP -> stringResource(BuildStudioR.string.world_build_studio_sound_mode_loop)
    SoundEmitterMode.SYNC_MASTER -> stringResource(BuildStudioR.string.world_build_studio_sound_mode_sync_master)
    SoundEmitterMode.SYNC_SLAVE -> stringResource(BuildStudioR.string.world_build_studio_sound_mode_sync_slave)
    SoundEmitterMode.TRIGGER_LIMITED -> stringResource(BuildStudioR.string.world_build_studio_sound_mode_trigger_limited)
}

@Composable
private fun soundTriggerLabel(trigger: SoundTriggerCondition): String = when (trigger) {
    SoundTriggerCondition.STATE_ENTRY -> stringResource(BuildStudioR.string.world_build_studio_sound_trigger_state_entry)
    SoundTriggerCondition.TOUCH_START -> stringResource(BuildStudioR.string.world_build_studio_sound_trigger_touch)
    SoundTriggerCondition.COLLISION_START -> stringResource(BuildStudioR.string.world_build_studio_sound_trigger_collision)
    SoundTriggerCondition.ON_REZ -> stringResource(BuildStudioR.string.world_build_studio_sound_trigger_rez)
}
