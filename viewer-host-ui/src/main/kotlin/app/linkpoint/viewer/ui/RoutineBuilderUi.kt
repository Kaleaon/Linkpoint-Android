package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationStepKind
import app.linkpoint.core.mcp.AutomationStorageCodec.boolArg
import app.linkpoint.core.mcp.AutomationStorageCodec.intArg
import app.linkpoint.core.mcp.AutomationStorageCodec.stringArg
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.HudTapMacro
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
private fun RoutineIconPicker(
    selectedIcon: QuickRoutineIcon,
    onIconSelected: (QuickRoutineIcon) -> Unit,
) {
    var expanded by rememberSaveable {
        mutableStateOf(isRoutinesAndRulesSectionDefaultExpanded(RoutinesAndRulesSectionIds.ROUTINE_ICON_PICKER))
    }
    ThemedAccordionSection(
        title = stringResource(UiComponentsR.string.automation_icon_section_title),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = Modifier.testTag("routine_icon_picker_accordion_header"),
        containerModifier = Modifier.testTag("routine_icon_picker_accordion"),
        hasActiveOverride = selectedIcon != QuickRoutineIcon.AUTO_AWESOME,
        activeBadgeTestTag = "routine_icon_picker_accordion_override_badge",
    ) {
        ThemedFlowActionRow {
            for (icon in QuickRoutineIcon.entries) {
                ThemedChip(
                    selected = selectedIcon == icon,
                    onClick = { onIconSelected(icon) },
                    leadingIcon = {
                        Icon(
                            imageVector = icon.toMaterialIcon(),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    label = { Text(iconLabel(icon)) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }
    }
}

@Composable
private fun RoutineGraphicsStepEditor(
    presetParam: String,
    drawDistanceParam: Int,
    frameRateCapParam: String?,
    dataSaverPresetParam: String?,
    pocketModeParam: Boolean?,
    onSelectPreset: (String) -> Unit,
    onSelectDrawDistance: (Int) -> Unit,
    onSelectFrameRateCap: (String?) -> Unit,
    onSelectDataSaverPreset: (String?) -> Unit,
    onSelectPocketMode: (Boolean?) -> Unit,
) {
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (opt in listOf("low", "medium", "high", "ultra")) {
            ThemedChip(
                selected = presetParam == opt,
                onClick = { onSelectPreset(opt) },
                label = { Text(stringResource(routineGraphicsPresetLabelRes(opt))) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            )
        }
    }
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (dist in listOf(64, 96, 128, 256)) {
            ThemedChip(
                selected = drawDistanceParam == dist,
                onClick = { onSelectDrawDistance(dist) },
                label = { Text("$dist m") },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            )
        }
    }
    RoutineGraphicsAdvancedAccordion(
        frameRateCapParam = frameRateCapParam,
        dataSaverPresetParam = dataSaverPresetParam,
        pocketModeParam = pocketModeParam,
        onSelectFrameRateCap = onSelectFrameRateCap,
        onSelectDataSaverPreset = onSelectDataSaverPreset,
        onSelectPocketMode = onSelectPocketMode,
    )
}

@Composable
private fun RoutineGraphicsAdvancedAccordion(
    frameRateCapParam: String?,
    dataSaverPresetParam: String?,
    pocketModeParam: Boolean?,
    onSelectFrameRateCap: (String?) -> Unit,
    onSelectDataSaverPreset: (String?) -> Unit,
    onSelectPocketMode: (Boolean?) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    var expanded by rememberSaveable {
        mutableStateOf(isRoutinesAndRulesSectionDefaultExpanded(RoutinesAndRulesSectionIds.ROUTINE_ADVANCED_STEP_OPTIONS))
    }
    ThemedAccordionSection(
        title = stringResource(UiComponentsR.string.automation_endurance_fps_cap_label),
        expanded = expanded,
        onToggle = { expanded = !expanded },
        modifier = Modifier.testTag("routine_graphics_advanced_accordion_header"),
        containerModifier = Modifier.testTag("routine_graphics_advanced_accordion"),
        hasActiveOverride = frameRateCapParam != null || dataSaverPresetParam != null || pocketModeParam != null,
        activeBadgeTestTag = "routine_graphics_advanced_accordion_override_badge",
    ) {
        Text(
            text = stringResource(UiComponentsR.string.automation_endurance_fps_cap_label),
            style = MaterialTheme.typography.labelMedium,
            color = contentCs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (cap in listOf("auto", "24", "30", "45", "60")) {
                val selected = frameRateCapParam == cap
                val capLabel = if (cap == "auto") {
                    stringResource(UiComponentsR.string.automation_endurance_fps_auto)
                } else {
                    stringResource(UiComponentsR.string.automation_endurance_fps_value, cap)
                }
                ThemedChip(
                    selected = selected,
                    onClick = { onSelectFrameRateCap(if (selected) null else cap) },
                    label = { Text(capLabel) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_graphics_fps_$cap"),
                )
            }
        }
        Text(
            text = stringResource(UiComponentsR.string.automation_endurance_data_saver_label),
            style = MaterialTheme.typography.labelMedium,
            color = contentCs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (preset in listOf("balanced", "strict", "ultra")) {
                val selected = dataSaverPresetParam == preset
                val presetLabelRes = when (preset) {
                    "strict" -> UiComponentsR.string.automation_endurance_data_saver_strict
                    "ultra" -> UiComponentsR.string.automation_endurance_data_saver_ultra
                    else -> UiComponentsR.string.automation_endurance_data_saver_balanced
                }
                ThemedChip(
                    selected = selected,
                    onClick = { onSelectDataSaverPreset(if (selected) null else preset) },
                    label = { Text(stringResource(presetLabelRes)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_graphics_data_saver_$preset"),
                )
            }
        }
        Text(
            text = stringResource(UiComponentsR.string.automation_endurance_pocket_mode_label),
            style = MaterialTheme.typography.labelMedium,
            color = contentCs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            ThemedChip(
                selected = pocketModeParam == true,
                onClick = { onSelectPocketMode(if (pocketModeParam == true) null else true) },
                label = { Text(stringResource(UiComponentsR.string.automation_endurance_pocket_pause_3d)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_graphics_pocket_pause"),
            )
            ThemedChip(
                selected = pocketModeParam == false,
                onClick = { onSelectPocketMode(if (pocketModeParam == false) null else false) },
                label = { Text(stringResource(UiComponentsR.string.automation_endurance_pocket_resume_3d)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_graphics_pocket_resume"),
            )
        }
    }
}

@Composable
private fun RoutineHudTapStepEditor(
    availableHudMacros: List<HudTapMacro>,
    textParam: String,
    selectedHudMacroId: String?,
    onSelectMacro: (HudTapMacro) -> Unit,
    onTextParamChange: (String) -> Unit,
) {
    if (availableHudMacros.isNotEmpty()) {
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (macro in availableHudMacros) {
                val isSelected = if (selectedHudMacroId != null) {
                    selectedHudMacroId == macro.id
                } else {
                    textParam.equals(macro.label, ignoreCase = true)
                }
                ThemedChip(
                    selected = isSelected,
                    onClick = { onSelectMacro(macro) },
                    label = { Text(macro.label) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_hud_macro_pick_${macro.id}"),
                )
            }
        }
    }
    ThemedTextField(
        value = textParam,
        onValueChange = onTextParamChange,
        label = { Text(stringResource(UiComponentsR.string.automation_param_hud_macro_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineStepKindPicker(
    builderKinds: List<AutomationStepKind>,
    selectedStepKind: AutomationStepKind,
    editingStepIndex: Int?,
    onKindSelected: (AutomationStepKind) -> Unit,
) {
    ThemedSectionTitle(
        editingStepIndex?.let { idx ->
            stringResource(UiComponentsR.string.automation_edit_step_section_title, idx + 1)
        } ?: stringResource(UiComponentsR.string.automation_add_step_section_title),
    )
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (kind in builderKinds) {
            ThemedChip(
                selected = selectedStepKind == kind,
                onClick = { onKindSelected(kind) },
                label = { Text(stepKindLabel(kind)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_step_kind_${kind.name.lowercase()}"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutineBuilderSheet(
    initialRoutine: QuickRoutine?,
    availableAoSetNames: List<String>,
    availableOutfits: List<RoutineOutfitOption>,
    availableLandmarks: List<RoutineLandmarkOption>,
    availableHudMacros: List<HudTapMacro> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (QuickRoutine) -> Unit,
    inventoryLockedByRlva: Boolean = false,
    availableOutboundPackages: List<OutboundPackageTarget> = emptyList(),
    availableOutboundWebhooks: List<OutboundWebhookEndpoint> = emptyList(),
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)? = null,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)? = null,
) {
    var name by remember(initialRoutine) { mutableStateOf(initialRoutine?.name.orEmpty()) }
    var selectedIcon by remember(initialRoutine) {
        mutableStateOf(initialRoutine?.icon ?: QuickRoutineIcon.AUTO_AWESOME)
    }
    var steps by remember(initialRoutine) {
        mutableStateOf(initialRoutine?.steps ?: emptyList())
    }
    var selectedStepKind by remember { mutableStateOf(AutomationStepKind.OUTFIT) }
    var textParam by remember { mutableStateOf("") }
    var selectedOutfitFolderUuid by remember { mutableStateOf<String?>(null) }
    var selectedHudMacroId by remember { mutableStateOf<String?>(null) }
    var isHomeTeleportSelected by remember { mutableStateOf(false) }
    var presetParam by remember { mutableStateOf("online") }
    var drawDistanceParam by remember { mutableIntStateOf(96) }
    var frameRateCapParam by remember { mutableStateOf<String?>(null) }
    var dataSaverPresetParam by remember { mutableStateOf<String?>(null) }
    var pocketModeParam by remember { mutableStateOf<Boolean?>(null) }
    var outboundTargetId by remember { mutableStateOf("") }
    var outboundIncludeContext by remember { mutableStateOf(true) }
    var outboundSignWithHmac by remember { mutableStateOf(true) }
    var outboundTesting by remember { mutableStateOf(false) }
    var outboundLastTestResult by remember { mutableStateOf<OutboundDeliveryResult?>(null) }
    var editingStepIndex by remember(initialRoutine) { mutableStateOf<Int?>(null) }

    val builderKinds = remember {
        listOf(
            AutomationStepKind.OUTFIT,
            AutomationStepKind.AO_SET,
            AutomationStepKind.EEP_ENVIRONMENT,
            AutomationStepKind.LANDMARK,
            AutomationStepKind.PRESENCE,
            AutomationStepKind.CAMERA,
            AutomationStepKind.WEATHER,
            AutomationStepKind.GRAPHICS,
            AutomationStepKind.HUD_TAP,
            AutomationStepKind.STOP_MOVEMENT,
            AutomationStepKind.EXTERNAL_BROADCAST,
            AutomationStepKind.LOCAL_WEBHOOK,
        )
    }

    fun resetComposerInputs(kind: AutomationStepKind = selectedStepKind) {
        textParam = ""
        selectedOutfitFolderUuid = null
        selectedHudMacroId = null
        isHomeTeleportSelected = false
        presetParam = when (kind) {
            AutomationStepKind.PRESENCE -> "online"
            AutomationStepKind.CAMERA -> "front"
            AutomationStepKind.WEATHER -> "clear"
            AutomationStepKind.GRAPHICS -> "medium"
            AutomationStepKind.EEP_ENVIRONMENT -> "Midday"
            else -> ""
        }
        drawDistanceParam = 96
        frameRateCapParam = null
        dataSaverPresetParam = null
        pocketModeParam = null
        outboundTargetId = when (kind) {
            AutomationStepKind.LOCAL_WEBHOOK -> availableOutboundWebhooks.firstOrNull()?.id.orEmpty()
            else -> ""
        }
        outboundIncludeContext = true
        outboundSignWithHmac = true
        outboundLastTestResult = null
    }

    fun loadStepIntoComposer(index: Int, step: QuickRoutineStep) {
        editingStepIndex = index
        selectedOutfitFolderUuid = null
        selectedHudMacroId = null
        isHomeTeleportSelected = false
        textParam = ""
        drawDistanceParam = 96
        frameRateCapParam = null
        dataSaverPresetParam = null
        pocketModeParam = null
        if (AutomationStepBuilders.isTeleportHomeStep(step)) {
            selectedStepKind = AutomationStepKind.LANDMARK
            isHomeTeleportSelected = true
            return
        }
        val kind = AutomationStepKind.fromToolName(step.toolName)
        when (kind) {
            AutomationStepKind.OUTFIT -> {
                selectedStepKind = AutomationStepKind.OUTFIT
                val folderUuid = step.stringArg("folderUuid").takeIf { it.isNotBlank() }
                val query = step.stringArg("query").ifBlank {
                    folderUuid?.let { id -> availableOutfits.firstOrNull { it.folderUuid == id }?.name }.orEmpty()
                }
                textParam = query
                selectedOutfitFolderUuid = folderUuid
            }

            AutomationStepKind.AO_SET -> {
                selectedStepKind = AutomationStepKind.AO_SET
                textParam = step.stringArg("setName").ifBlank { step.stringArg("setId") }
            }

            AutomationStepKind.EEP_ENVIRONMENT -> {
                selectedStepKind = AutomationStepKind.EEP_ENVIRONMENT
                val mode = step.stringArg("mode")
                presetParam = if (mode.equals("shared", ignoreCase = true) || mode.equals("region", ignoreCase = true)) {
                    "Region"
                } else {
                    step.stringArg("preset").ifBlank { "Midday" }
                }
            }

            AutomationStepKind.LANDMARK -> {
                selectedStepKind = AutomationStepKind.LANDMARK
                textParam = step.stringArg("destination")
            }

            AutomationStepKind.PRESENCE -> {
                selectedStepKind = AutomationStepKind.PRESENCE
                presetParam = step.stringArg("presence").lowercase().ifBlank { "online" }
            }

            AutomationStepKind.CAMERA -> {
                selectedStepKind = AutomationStepKind.CAMERA
                presetParam = step.stringArg("preset").lowercase().ifBlank { "behind" }
            }

            AutomationStepKind.WEATHER -> {
                selectedStepKind = AutomationStepKind.WEATHER
                presetParam = step.stringArg("preset").lowercase().ifBlank { "clear" }
            }

            AutomationStepKind.GRAPHICS -> {
                selectedStepKind = AutomationStepKind.GRAPHICS
                presetParam = step.stringArg("graphicsPreset").lowercase().ifBlank { "medium" }
                drawDistanceParam = step.intArg("drawDistanceMeters") ?: 96
                frameRateCapParam = step.stringArg("frameRateCap").lowercase().takeIf {
                    it in AutomationStepBuilders.VALID_FRAME_RATE_CAPS
                }
                dataSaverPresetParam = step.stringArg("cellularDataSaverPreset").lowercase().takeIf {
                    it in AutomationStepBuilders.VALID_DATA_SAVER_PRESETS
                }
                pocketModeParam = (step.arguments["pocketModeEnabled"] as? JsonPrimitive)?.booleanOrNull
            }

            AutomationStepKind.STOP_MOVEMENT -> {
                selectedStepKind = AutomationStepKind.STOP_MOVEMENT
            }

            AutomationStepKind.HUD_TAP -> {
                selectedStepKind = AutomationStepKind.HUD_TAP
                val macroId = step.stringArg("macroId").takeIf { it.isNotBlank() }
                val macroName = step.stringArg("macroName").ifBlank {
                    macroId?.let { id -> availableHudMacros.firstOrNull { it.id == id }?.label }.orEmpty()
                }
                selectedHudMacroId = macroId
                textParam = macroName
            }

            AutomationStepKind.EXTERNAL_BROADCAST -> {
                selectedStepKind = AutomationStepKind.EXTERNAL_BROADCAST
                textParam = step.stringArg("eventName")
                outboundTargetId = step.stringArg("targetPackage")
                outboundIncludeContext = step.boolArg("includeContext", default = true)
                outboundSignWithHmac = step.boolArg("signWithHmac", default = true)
                outboundLastTestResult = null
            }

            AutomationStepKind.LOCAL_WEBHOOK -> {
                selectedStepKind = AutomationStepKind.LOCAL_WEBHOOK
                textParam = step.stringArg("eventName")
                outboundTargetId = step.stringArg("endpointId")
                    .ifBlank { availableOutboundWebhooks.firstOrNull()?.id.orEmpty() }
                outboundIncludeContext = step.boolArg("includeContext", default = true)
                outboundSignWithHmac = step.boolArg("signWithHmac", default = true)
                outboundLastTestResult = null
            }

            else -> {
                selectedStepKind = AutomationStepKind.OUTFIT
                resetComposerInputs(AutomationStepKind.OUTFIT)
            }
        }
    }

    val effectiveWebhookId = outboundTargetId.ifBlank { availableOutboundWebhooks.firstOrNull()?.id.orEmpty() }
    val canCommitStep = when (selectedStepKind) {
        AutomationStepKind.OUTFIT -> textParam.isNotBlank() || !selectedOutfitFolderUuid.isNullOrBlank()
        AutomationStepKind.AO_SET -> textParam.isNotBlank()
        AutomationStepKind.LANDMARK -> isHomeTeleportSelected || textParam.isNotBlank()
        AutomationStepKind.HUD_TAP -> textParam.isNotBlank() || !selectedHudMacroId.isNullOrBlank()
        AutomationStepKind.EXTERNAL_BROADCAST -> textParam.isNotBlank()
        AutomationStepKind.LOCAL_WEBHOOK -> textParam.isNotBlank() && effectiveWebhookId.isNotBlank()
        else -> true
    }

    val stepValidationHint: String? = if (canCommitStep) {
        null
    } else {
        when (selectedStepKind) {
            AutomationStepKind.OUTFIT -> stringResource(UiComponentsR.string.automation_hint_pick_or_enter_outfit)
            AutomationStepKind.AO_SET -> stringResource(UiComponentsR.string.automation_hint_pick_or_enter_ao_set)
            AutomationStepKind.LANDMARK -> stringResource(UiComponentsR.string.automation_hint_pick_or_enter_landmark)
            AutomationStepKind.HUD_TAP -> stringResource(UiComponentsR.string.automation_hint_pick_or_enter_hud_macro)
            AutomationStepKind.EXTERNAL_BROADCAST -> stringResource(UiComponentsR.string.automation_hint_pick_outbound_broadcast)
            AutomationStepKind.LOCAL_WEBHOOK -> stringResource(UiComponentsR.string.automation_hint_pick_outbound_webhook)
            else -> null
        }
    }

    val canSaveRoutine = name.isNotBlank() && steps.isNotEmpty()
    val routineSaveHint: String? = when {
        canSaveRoutine -> null
        name.isBlank() && steps.isEmpty() -> stringResource(UiComponentsR.string.automation_save_hint_routine_name_and_steps)
        name.isBlank() -> stringResource(UiComponentsR.string.automation_save_hint_routine_name)
        else -> stringResource(UiComponentsR.string.automation_save_hint_routine_steps)
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialRoutine == null) {
                UiComponentsR.string.automation_builder_new_title
            } else {
                UiComponentsR.string.automation_builder_edit_title
            },
        ),
        scrollableBody = true,
        modifier = Modifier.testTag("routine_builder_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedTextField(
                value = name,
                onValueChange = { name = it.take(64) },
                label = { Text(stringResource(UiComponentsR.string.automation_routine_name_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("routine_builder_name_input"),
            )

            RoutineIconPicker(
                selectedIcon = selectedIcon,
                onIconSelected = { selectedIcon = it },
            )

            RoutineStepKindPicker(
                builderKinds = builderKinds,
                selectedStepKind = selectedStepKind,
                editingStepIndex = editingStepIndex,
                onKindSelected = { kind ->
                    selectedStepKind = kind
                    resetComposerInputs(kind)
                },
            )

            // Parameter inputs for selected step kind
            when (selectedStepKind) {
                AutomationStepKind.OUTFIT -> {
                    RoutineOutfitStepEditor(
                        inventoryLockedByRlva = inventoryLockedByRlva,
                        availableOutfits = availableOutfits,
                        textParam = textParam,
                        selectedOutfitFolderUuid = selectedOutfitFolderUuid,
                        onSelectOutfit = { name, uuid ->
                            textParam = name
                            selectedOutfitFolderUuid = uuid
                        },
                        onTextParamChange = { next ->
                            val clean = next.take(96)
                            textParam = clean
                            selectedOutfitFolderUuid = availableOutfits
                                .firstOrNull { it.name.equals(clean.trim(), ignoreCase = true) }
                                ?.folderUuid
                        },
                    )
                }

                AutomationStepKind.AO_SET -> {
                    RoutineAoSetStepEditor(
                        availableAoSetNames = availableAoSetNames,
                        textParam = textParam,
                        onTextParamChange = { textParam = it.take(64) },
                    )
                }

                AutomationStepKind.EEP_ENVIRONMENT -> {
                    RoutineEepPresetSelector(
                        selectedPreset = presetParam,
                        onSelectPreset = { presetParam = it },
                    )
                }

                AutomationStepKind.LANDMARK -> {
                    RoutineLandmarkStepEditor(
                        inventoryLockedByRlva = inventoryLockedByRlva,
                        isHomeTeleportSelected = isHomeTeleportSelected,
                        availableLandmarks = availableLandmarks,
                        textParam = textParam,
                        onSelectHome = {
                            isHomeTeleportSelected = true
                            textParam = ""
                        },
                        onSelectLandmark = { destination ->
                            isHomeTeleportSelected = false
                            textParam = destination
                        },
                        onTextParamChange = { next ->
                            textParam = next.take(160)
                            if (next.isNotEmpty()) {
                                isHomeTeleportSelected = false
                            }
                        },
                    )
                }

                AutomationStepKind.PRESENCE -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("online", "away", "busy")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = {
                                    val status = routinePresenceStatusOrNull(opt)
                                    Text(status?.localizedShortLabel() ?: stringResource(routinePresenceLabelRes(opt)))
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.CAMERA -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("behind", "shoulder", "front", "overhead", "reset")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = { Text(stringResource(routineCameraPresetLabelRes(opt))) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.WEATHER -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        for (opt in listOf("clear", "light_rain", "thunderstorm", "gentle_snow", "misty_fog", "northern_lights")) {
                            ThemedChip(
                                selected = presetParam == opt,
                                onClick = { presetParam = opt },
                                label = { Text(stringResource(routineWeatherPresetLabelRes(opt))) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            )
                        }
                    }
                }

                AutomationStepKind.GRAPHICS -> {
                    RoutineGraphicsStepEditor(
                        presetParam = presetParam,
                        drawDistanceParam = drawDistanceParam,
                        frameRateCapParam = frameRateCapParam,
                        dataSaverPresetParam = dataSaverPresetParam,
                        pocketModeParam = pocketModeParam,
                        onSelectPreset = { presetParam = it },
                        onSelectDrawDistance = { drawDistanceParam = it },
                        onSelectFrameRateCap = { frameRateCapParam = it },
                        onSelectDataSaverPreset = { dataSaverPresetParam = it },
                        onSelectPocketMode = { pocketModeParam = it },
                    )
                }

                AutomationStepKind.HUD_TAP -> {
                    RoutineHudTapStepEditor(
                        availableHudMacros = availableHudMacros,
                        textParam = textParam,
                        selectedHudMacroId = selectedHudMacroId,
                        onSelectMacro = { macro ->
                            textParam = macro.label
                            selectedHudMacroId = macro.id
                        },
                        onTextParamChange = { next ->
                            val clean = next.take(64)
                            textParam = clean
                            selectedHudMacroId = availableHudMacros
                                .firstOrNull { it.label.equals(clean.trim(), ignoreCase = true) }
                                ?.id
                        },
                    )
                }

                AutomationStepKind.EXTERNAL_BROADCAST,
                AutomationStepKind.LOCAL_WEBHOOK,
                -> {
                    RoutineOutboundStepEditorHost(
                        selectedStepKind = selectedStepKind,
                        availableOutboundPackages = availableOutboundPackages,
                        availableOutboundWebhooks = availableOutboundWebhooks,
                        outboundTargetId = outboundTargetId,
                        effectiveWebhookId = effectiveWebhookId,
                        eventName = textParam,
                        includeContext = outboundIncludeContext,
                        signWithHmac = outboundSignWithHmac,
                        isTesting = outboundTesting,
                        lastTestResult = outboundLastTestResult,
                        onTargetIdChange = { outboundTargetId = it },
                        onEventNameChange = { textParam = it },
                        onIncludeContextChange = { outboundIncludeContext = it },
                        onSignWithHmacChange = { outboundSignWithHmac = it },
                        onTestingChange = { outboundTesting = it },
                        onLastTestResultChange = { outboundLastTestResult = it },
                        onTestOutboundBroadcast = onTestOutboundBroadcast,
                        onTestOutboundWebhook = onTestOutboundWebhook,
                    )
                }

                AutomationStepKind.STOP_MOVEMENT,
                AutomationStepKind.AVATAR_POSE,
                AutomationStepKind.CINEMATIC_LOOK,
                -> Unit
            }

            if (stepValidationHint != null) {
                Text(
                    text = stepValidationHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("routine_step_validation_hint"),
                )
            }

            val commitStep: () -> Unit = {
                val builtStep = buildQuickRoutineStep(
                    selectedStepKind = selectedStepKind,
                    textParam = textParam,
                    selectedOutfitFolderUuid = selectedOutfitFolderUuid,
                    presetParam = presetParam,
                    isHomeTeleportSelected = isHomeTeleportSelected,
                    drawDistanceParam = drawDistanceParam,
                    pocketModeParam = pocketModeParam,
                    frameRateCapParam = frameRateCapParam,
                    dataSaverPresetParam = dataSaverPresetParam,
                    selectedHudMacroId = selectedHudMacroId,
                    outboundTargetId = effectiveWebhookId.takeIf { selectedStepKind == AutomationStepKind.LOCAL_WEBHOOK }
                        ?: outboundTargetId,
                    outboundIncludeContext = outboundIncludeContext,
                    outboundSignWithHmac = outboundSignWithHmac,
                    availableOutboundWebhooks = availableOutboundWebhooks,
                )
                if (builtStep != null) {
                    val editIdx = editingStepIndex
                    steps = if (editIdx != null && editIdx in steps.indices) {
                        steps.toMutableList().also { it[editIdx] = builtStep }
                    } else {
                        steps + builtStep
                    }
                    editingStepIndex = null
                    resetComposerInputs(selectedStepKind)
                }
            }

            if (editingStepIndex != null) {
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = {
                            editingStepIndex = null
                            resetComposerInputs(selectedStepKind)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_builder_cancel_edit_button"),
                    ) {
                        Text(stringResource(UiComponentsR.string.automation_cancel_edit_button))
                    }
                    ThemedButton(
                        onClick = commitStep,
                        enabled = canCommitStep,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_builder_update_step_button"),
                    ) {
                        Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(UiComponentsR.string.automation_update_step_button))
                    }
                }
            } else {
                ThemedButton(
                    onClick = commitStep,
                    enabled = canCommitStep,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_builder_add_step_button"),
                ) {
                    Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(UiComponentsR.string.automation_add_step_button))
                }
            }

            // Current steps list with edit, reorder, and delete
            if (steps.isNotEmpty()) {
                RoutineStepsListSection(
                    steps = steps,
                    editingStepIndex = editingStepIndex,
                    initialRoutineId = initialRoutine?.id,
                    onEditStep = { idx, step -> loadStepIntoComposer(idx, step) },
                    onMoveStepUp = { idx ->
                        if (idx > 0) {
                            val mutable = steps.toMutableList()
                            val moved = mutable.removeAt(idx)
                            mutable.add(idx - 1, moved)
                            steps = mutable
                            editingStepIndex = when (editingStepIndex) {
                                idx -> idx - 1
                                idx - 1 -> idx
                                else -> editingStepIndex
                            }
                        }
                    },
                    onMoveStepDown = { idx ->
                        if (idx < steps.lastIndex) {
                            val mutable = steps.toMutableList()
                            val moved = mutable.removeAt(idx)
                            mutable.add(idx + 1, moved)
                            steps = mutable
                            editingStepIndex = when (editingStepIndex) {
                                idx -> idx + 1
                                idx + 1 -> idx
                                else -> editingStepIndex
                            }
                        }
                    },
                    onDeleteStep = { idx ->
                        steps = steps.filterIndexed { i, _ -> i != idx }
                        val currentEdit = editingStepIndex
                        if (currentEdit == idx) {
                            editingStepIndex = null
                            resetComposerInputs(selectedStepKind)
                        } else if (currentEdit != null && currentEdit > idx) {
                            editingStepIndex = currentEdit - 1
                        }
                    },
                )
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.microSpacing))
            val defaultRoutineName = stringResource(UiComponentsR.string.automation_custom_routine_default_name)
            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("automation_cancel_button", "Cancel")))
                }
                ThemedButton(
                    onClick = {
                        val routineId = initialRoutine?.id?.takeIf { !initialRoutine.isBuiltIn }
                            ?: "custom_${UUID.randomUUID().toString().take(8)}"
                        onSave(
                            QuickRoutine(
                                id = routineId,
                                name = name.trim().ifBlank { defaultRoutineName },
                                summary = AutomationStepBuilders.summarizeSteps(steps),
                                icon = selectedIcon,
                                steps = steps,
                                isBuiltIn = false,
                            ),
                        )
                    },
                    enabled = canSaveRoutine,
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_builder_save_button"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("automation_save_button", "Save")))
                }
            }
            if (routineSaveHint != null) {
                Text(
                    text = routineSaveHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus()
                        .testTag("routine_builder_save_hint"),
                )
            }
        }
    }
}

private fun buildQuickRoutineStep(
    selectedStepKind: AutomationStepKind,
    textParam: String,
    selectedOutfitFolderUuid: String?,
    presetParam: String,
    isHomeTeleportSelected: Boolean,
    drawDistanceParam: Int,
    pocketModeParam: Boolean?,
    frameRateCapParam: String?,
    dataSaverPresetParam: String?,
    selectedHudMacroId: String?,
    outboundTargetId: String = "",
    outboundIncludeContext: Boolean = true,
    outboundSignWithHmac: Boolean = true,
    availableOutboundWebhooks: List<OutboundWebhookEndpoint> = emptyList(),
): QuickRoutineStep? = when (selectedStepKind) {
    AutomationStepKind.OUTFIT -> {
        val query = textParam.trim()
        val folderUuid = selectedOutfitFolderUuid?.trim()?.takeIf { it.isNotEmpty() }
        if (query.isEmpty() && folderUuid == null) {
            null
        } else {
            AutomationStepBuilders.outfitStep(
                outfitQuery = query,
                folderUuid = folderUuid,
            )
        }
    }

    AutomationStepKind.AO_SET -> {
        val setName = textParam.trim()
        if (setName.isEmpty()) null else AutomationStepBuilders.aoSetStep(setName)
    }

    AutomationStepKind.EEP_ENVIRONMENT -> {
        val mode = if (presetParam.equals("Region", ignoreCase = true)) "shared" else "preset"
        AutomationStepBuilders.eepEnvironmentStep(mode = mode, preset = presetParam)
    }

    AutomationStepKind.LANDMARK -> {
        when {
            isHomeTeleportSelected -> AutomationStepBuilders.teleportHomeStep()
            textParam.isNotBlank() -> AutomationStepBuilders.landmarkStep(textParam.trim())
            else -> null
        }
    }

    AutomationStepKind.PRESENCE -> AutomationStepBuilders.presenceStep(presetParam)

    AutomationStepKind.CAMERA -> AutomationStepBuilders.cameraStep(presetParam)

    AutomationStepKind.WEATHER -> AutomationStepBuilders.weatherStep(presetParam)

    AutomationStepKind.GRAPHICS -> AutomationStepBuilders.graphicsStep(
        graphicsPreset = presetParam,
        drawDistanceMeters = drawDistanceParam,
        pocketModeEnabled = pocketModeParam,
        frameRateCap = frameRateCapParam,
        cellularDataSaverPreset = dataSaverPresetParam,
    )

    AutomationStepKind.STOP_MOVEMENT -> AutomationStepBuilders.stopMovementStep()

    AutomationStepKind.HUD_TAP -> {
        val macroName = textParam.trim()
        val macroId = selectedHudMacroId?.trim()?.takeIf { it.isNotEmpty() }
        if (macroName.isEmpty() && macroId == null) {
            null
        } else {
            AutomationStepBuilders.hudTapStep(
                macroName = macroName,
                macroId = macroId,
            )
        }
    }

    AutomationStepKind.AVATAR_POSE -> AutomationStepBuilders.stopMovementStep()

    AutomationStepKind.CINEMATIC_LOOK -> AutomationStepBuilders.stopMovementStep()

    AutomationStepKind.EXTERNAL_BROADCAST -> {
        val cleanEvent = textParam.trim()
        if (cleanEvent.isEmpty()) {
            null
        } else {
            AutomationStepBuilders.externalBroadcastStep(
                eventName = cleanEvent,
                targetPackage = outboundTargetId.trim(),
                includeContext = outboundIncludeContext,
                signWithHmac = outboundSignWithHmac,
            )
        }
    }

    AutomationStepKind.LOCAL_WEBHOOK -> {
        val cleanEvent = textParam.trim()
        val cleanEndpointId = outboundTargetId.trim()
        if (cleanEvent.isEmpty() || cleanEndpointId.isEmpty()) {
            null
        } else {
            val endpointLabel = availableOutboundWebhooks.firstOrNull { it.id == cleanEndpointId }?.label.orEmpty()
            AutomationStepBuilders.localWebhookStep(
                endpointId = cleanEndpointId,
                endpointLabel = endpointLabel,
                eventName = cleanEvent,
                includeContext = outboundIncludeContext,
                signWithHmac = outboundSignWithHmac,
            )
        }
    }
}

@Composable
private fun RoutineStepsListSection(
    steps: List<QuickRoutineStep>,
    editingStepIndex: Int?,
    initialRoutineId: String?,
    onEditStep: (Int, QuickRoutineStep) -> Unit,
    onMoveStepUp: (Int) -> Unit,
    onMoveStepDown: (Int) -> Unit,
    onDeleteStep: (Int) -> Unit,
) {
    ThemedSectionTitle(stringResource(UiComponentsR.string.automation_steps_list_title))
    steps.forEachIndexed { idx, step ->
        val isEditingThis = editingStepIndex == idx
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("routine_step_card_$idx"),
        ) {
            val cardCs = MaterialTheme.colorScheme
            AdaptiveContentActionRow(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                content = {
                    Text(
                        text = "${idx + 1}. ${step.localizedLabel(initialRoutineId, idx)}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isEditingThis) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isEditingThis) cardCs.primary else cardCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                actions = {
                    ThemedIconButton(
                        onClick = { onEditStep(idx, step) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("routine_step_edit_$idx"),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Edit,
                            contentDescription = stringResource(UiComponentsR.string.automation_edit_step_cd),
                        )
                    }
                    ThemedIconButton(
                        onClick = { onMoveStepUp(idx) },
                        enabled = idx > 0,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            LinkpointIcons.Nav.ArrowUpward,
                            contentDescription = stringResource(UiComponentsR.string.automation_move_up_cd),
                        )
                    }
                    ThemedIconButton(
                        onClick = { onMoveStepDown(idx) },
                        enabled = idx < steps.lastIndex,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            LinkpointIcons.Nav.ArrowDownward,
                            contentDescription = stringResource(UiComponentsR.string.automation_move_down_cd),
                        )
                    }
                    ThemedIconButton(
                        onClick = { onDeleteStep(idx) },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            LinkpointIcons.Action.Trash,
                            contentDescription = stringResource(UiComponentsR.string.automation_delete_button),
                            tint = cardCs.error,
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun RoutineEepPresetSelector(
    selectedPreset: String,
    onSelectPreset: (String) -> Unit,
) {
    val eepOptions = listOf("Region", "Sunrise", "Midday", "Sunset", "Midnight")
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (opt in eepOptions) {
            ThemedChip(
                selected = selectedPreset.equals(opt, ignoreCase = true),
                onClick = { onSelectPreset(opt) },
                label = { Text(stringResource(skyPresetLabelRes(opt))) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            )
        }
    }
}

@Composable
private fun stepKindLabel(kind: AutomationStepKind): String = when (kind) {
    AutomationStepKind.OUTFIT -> stringResource(UiComponentsR.string.automation_step_outfit)
    AutomationStepKind.AO_SET -> stringResource(UiComponentsR.string.automation_step_ao_set)
    AutomationStepKind.EEP_ENVIRONMENT -> stringResource(UiComponentsR.string.automation_step_eep)
    AutomationStepKind.LANDMARK -> stringResource(UiComponentsR.string.automation_step_landmark)
    AutomationStepKind.PRESENCE -> stringResource(ViewerResourceBridge.stringResByName("automation_step_presence", "Presence"))
    AutomationStepKind.CAMERA -> stringResource(UiComponentsR.string.automation_step_camera)
    AutomationStepKind.WEATHER -> stringResource(UiComponentsR.string.automation_step_weather)
    AutomationStepKind.GRAPHICS -> stringResource(ViewerResourceBridge.stringResByName("automation_step_graphics", "Graphics"))
    AutomationStepKind.STOP_MOVEMENT -> stringResource(UiComponentsR.string.automation_step_stop_movement)
    AutomationStepKind.HUD_TAP -> stringResource(UiComponentsR.string.automation_step_hud_tap)
    AutomationStepKind.AVATAR_POSE -> stringResource(UiComponentsR.string.automation_step_pose)
    AutomationStepKind.CINEMATIC_LOOK -> stringResource(UiComponentsR.string.automation_step_look)
    AutomationStepKind.EXTERNAL_BROADCAST -> stringResource(UiComponentsR.string.automation_step_external_broadcast)
    AutomationStepKind.LOCAL_WEBHOOK -> stringResource(UiComponentsR.string.automation_step_local_webhook)
}

@Composable
private fun iconLabel(icon: QuickRoutineIcon): String = when (icon) {
    QuickRoutineIcon.PHOTO_CAMERA -> stringResource(UiComponentsR.string.automation_step_camera)
    QuickRoutineIcon.MUSIC_NOTE -> stringResource(UiComponentsR.string.automation_icon_club)
    QuickRoutineIcon.BATTERY_SAVER -> stringResource(UiComponentsR.string.automation_trigger_battery)
    QuickRoutineIcon.DARK_MODE -> stringResource(UiComponentsR.string.automation_icon_stealth)
    QuickRoutineIcon.SHIELD -> stringResource(UiComponentsR.string.automation_icon_safety)
    QuickRoutineIcon.CHECKROOM -> stringResource(UiComponentsR.string.automation_step_outfit)
    QuickRoutineIcon.ACCESSIBILITY -> stringResource(UiComponentsR.string.automation_step_ao_set)
    QuickRoutineIcon.WB_SUNNY -> stringResource(UiComponentsR.string.automation_step_eep)
    QuickRoutineIcon.PLACE -> stringResource(UiComponentsR.string.automation_step_landmark)
    QuickRoutineIcon.TUNE -> stringResource(ViewerResourceBridge.stringResByName("automation_step_graphics", "Graphics"))
    QuickRoutineIcon.AUTO_AWESOME -> stringResource(UiComponentsR.string.automation_icon_custom)
}

@Composable
private fun RoutineAoSetStepEditor(
    availableAoSetNames: List<String>,
    textParam: String,
    onTextParamChange: (String) -> Unit,
) {
    if (availableAoSetNames.isNotEmpty()) {
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (setName in availableAoSetNames) {
                ThemedChip(
                    selected = textParam.equals(setName, ignoreCase = true),
                    onClick = { onTextParamChange(setName) },
                    label = { Text(setName) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }
    }
    ThemedTextField(
        value = textParam,
        onValueChange = onTextParamChange,
        label = { Text(stringResource(UiComponentsR.string.automation_param_ao_set_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineOutfitStepEditor(
    inventoryLockedByRlva: Boolean,
    availableOutfits: List<RoutineOutfitOption>,
    textParam: String,
    selectedOutfitFolderUuid: String?,
    onSelectOutfit: (name: String, folderUuid: String?) -> Unit,
    onTextParamChange: (String) -> Unit,
) {
    if (inventoryLockedByRlva) {
        ThemedInlineStatusBanner(
            message = stringResource(
                ViewerResourceBridge.stringResByName(
                    "world_rlva_inventory_locked_message",
                    "Inventory access is currently restricted by an active RLVa session.",
                ),
            ),
            tone = StatusBadgeTone.WARNING,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("routine_outfit_picker_rlva_locked"),
        )
    } else if (availableOutfits.isNotEmpty()) {
        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (outfit in availableOutfits) {
                val isSelected = if (selectedOutfitFolderUuid != null && outfit.folderUuid != null) {
                    selectedOutfitFolderUuid == outfit.folderUuid
                } else {
                    textParam.equals(outfit.name, ignoreCase = true)
                }
                ThemedChip(
                    selected = isSelected,
                    onClick = { onSelectOutfit(outfit.name, outfit.folderUuid) },
                    label = { Text(outfit.name) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_outfit_pick_${outfit.folderUuid ?: outfit.name}"),
                )
            }
        }
    }
    ThemedTextField(
        value = textParam,
        onValueChange = onTextParamChange,
        label = { Text(stringResource(UiComponentsR.string.automation_param_outfit_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineLandmarkStepEditor(
    inventoryLockedByRlva: Boolean,
    isHomeTeleportSelected: Boolean,
    availableLandmarks: List<RoutineLandmarkOption>,
    textParam: String,
    onSelectHome: () -> Unit,
    onSelectLandmark: (String) -> Unit,
    onTextParamChange: (String) -> Unit,
) {
    if (inventoryLockedByRlva) {
        ThemedInlineStatusBanner(
            message = stringResource(
                ViewerResourceBridge.stringResByName(
                    "world_rlva_inventory_locked_message",
                    "Inventory access is currently restricted by an active RLVa session.",
                ),
            ),
            tone = StatusBadgeTone.WARNING,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("routine_landmark_picker_rlva_locked"),
        )
    }
    ThemedFlowActionRow(horizontalSpacing = 6.dp) {
        ThemedChip(
            selected = isHomeTeleportSelected,
            onClick = onSelectHome,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Nav.Home,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            label = { Text(stringResource(ViewerResourceBridge.stringResByName("automation_landmark_home_chip", "Home"))) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("routine_landmark_pick_home"),
        )
        if (!inventoryLockedByRlva) {
            availableLandmarks.forEachIndexed { idx, landmark ->
                ThemedChip(
                    selected = !isHomeTeleportSelected &&
                        textParam.equals(landmark.destination, ignoreCase = true),
                    onClick = { onSelectLandmark(landmark.destination) },
                    label = { Text(landmark.label) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_landmark_pick_$idx"),
                )
            }
        }
    }
    ThemedTextField(
        value = textParam,
        onValueChange = onTextParamChange,
        label = { Text(stringResource(UiComponentsR.string.automation_param_landmark_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineOutboundStepEditorHost(
    selectedStepKind: AutomationStepKind,
    availableOutboundPackages: List<OutboundPackageTarget>,
    availableOutboundWebhooks: List<OutboundWebhookEndpoint>,
    outboundTargetId: String,
    effectiveWebhookId: String,
    eventName: String,
    includeContext: Boolean,
    signWithHmac: Boolean,
    isTesting: Boolean,
    lastTestResult: OutboundDeliveryResult?,
    onTargetIdChange: (String) -> Unit,
    onEventNameChange: (String) -> Unit,
    onIncludeContextChange: (Boolean) -> Unit,
    onSignWithHmacChange: (Boolean) -> Unit,
    onTestingChange: (Boolean) -> Unit,
    onLastTestResultChange: (OutboundDeliveryResult?) -> Unit,
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)?,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)?,
) {
    val coroutineScope = rememberCoroutineScope()
    when (selectedStepKind) {
        AutomationStepKind.EXTERNAL_BROADCAST -> {
            RoutineExternalBroadcastStepEditor(
                availablePackages = availableOutboundPackages,
                selectedPackageName = outboundTargetId,
                eventName = eventName,
                includeContext = includeContext,
                signWithHmac = signWithHmac,
                isTesting = isTesting,
                lastTestResult = lastTestResult,
                onSelectPackageName = onTargetIdChange,
                onEventNameChange = onEventNameChange,
                onIncludeContextChange = onIncludeContextChange,
                onSignWithHmacChange = onSignWithHmacChange,
                onSendTestEvent = onTestOutboundBroadcast?.let { testFn ->
                    {
                        if (!isTesting) {
                            onTestingChange(true)
                            val pkg = outboundTargetId.ifBlank {
                                availableOutboundPackages.firstOrNull()?.packageName.orEmpty()
                            }
                            val _ = coroutineScope.launch {
                                try {
                                    onLastTestResultChange(
                                        testFn(pkg, eventName.trim(), includeContext, signWithHmac),
                                    )
                                } finally {
                                    onTestingChange(false)
                                }
                            }
                        }
                    }
                },
            )
        }

        AutomationStepKind.LOCAL_WEBHOOK -> {
            RoutineLocalWebhookStepEditor(
                availableWebhooks = availableOutboundWebhooks,
                selectedEndpointId = effectiveWebhookId,
                eventName = eventName,
                includeContext = includeContext,
                signWithHmac = signWithHmac,
                isTesting = isTesting,
                lastTestResult = lastTestResult,
                onSelectEndpoint = { endpoint -> onTargetIdChange(endpoint.id) },
                onEventNameChange = onEventNameChange,
                onIncludeContextChange = onIncludeContextChange,
                onSignWithHmacChange = onSignWithHmacChange,
                onSendTestEvent = onTestOutboundWebhook?.let { testFn ->
                    {
                        if (!isTesting && effectiveWebhookId.isNotBlank()) {
                            onTestingChange(true)
                            val _ = coroutineScope.launch {
                                try {
                                    onLastTestResultChange(
                                        testFn(effectiveWebhookId, eventName.trim(), includeContext, signWithHmac),
                                    )
                                } finally {
                                    onTestingChange(false)
                                }
                            }
                        }
                    }
                },
            )
        }

        else -> Unit
    }
}
