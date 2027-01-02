package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpSchemaParamSpec
import app.linkpoint.core.mcp.McpSchemaParamType
import app.linkpoint.core.mcp.McpSchemaValidator
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolDefinition
import app.linkpoint.core.mcp.OutboundDeliveryResult
import app.linkpoint.core.mcp.OutboundPackageTarget
import app.linkpoint.core.mcp.OutboundWebhookEndpoint
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.core.mcp.RoutineSimulationReport
import app.linkpoint.core.mcp.RoutineSimulationStepOutcome
import app.linkpoint.core.mcp.RoutineStepSimulationResult
import app.linkpoint.core.mcp.RoutineToolCatalog
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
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
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.UnsavedDraftDiscardDialog
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberUnsavedDraftDismissGuard
import app.linkpoint.viewer.world.HudTapMacro
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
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

private const val STUDIO_TAB_BUILD = "build"
private const val STUDIO_TAB_DRY_RUN = "dry_run"
private const val STUDIO_TAB_SHARE = "share"

private fun hasUnsavedRoutineDraft(
    initialRoutine: QuickRoutine?,
    name: String,
    selectedIcon: QuickRoutineIcon,
    steps: List<QuickRoutineStep>,
    editingStepIndex: Int?,
    textParam: String,
    selectedOutfitFolderUuid: String?,
    selectedHudMacroId: String?,
    isHomeTeleportSelected: Boolean,
    selectedSchemaToolName: String?,
    schemaParamValues: Map<String, String>,
): Boolean {
    val hasInProgressStepDraft =
        editingStepIndex != null ||
            textParam.isNotBlank() ||
            selectedOutfitFolderUuid != null ||
            selectedHudMacroId != null ||
            isHomeTeleportSelected ||
            (selectedSchemaToolName != null && schemaParamValues.values.any { it.isNotBlank() })
    return name != initialRoutine?.name.orEmpty() ||
        selectedIcon != (initialRoutine?.icon ?: QuickRoutineIcon.AUTO_AWESOME) ||
        steps != (initialRoutine?.steps ?: emptyList<QuickRoutineStep>()) ||
        hasInProgressStepDraft
}

@Composable
private fun rememberRoutineStudioTabs(): List<SubViewEntry> {
    val buildTabLabel = stringResource(UiComponentsR.string.routine_studio_tab_build)
    val dryRunTabLabel = stringResource(UiComponentsR.string.routine_studio_tab_dry_run)
    val shareTabLabel = stringResource(UiComponentsR.string.routine_studio_tab_share)
    return remember(buildTabLabel, dryRunTabLabel, shareTabLabel) {
        listOf(
            SubViewEntry(id = STUDIO_TAB_BUILD, label = buildTabLabel),
            SubViewEntry(id = STUDIO_TAB_DRY_RUN, label = dryRunTabLabel),
            SubViewEntry(id = STUDIO_TAB_SHARE, label = shareTabLabel),
        )
    }
}

private val ROUTINE_BUILDER_STEP_KINDS: List<AutomationStepKind> = listOf(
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
    onSimulateRoutine: ((QuickRoutine) -> RoutineSimulationReport)? = null,
    availableOutboundPackages: List<OutboundPackageTarget> = emptyList(),
    availableOutboundWebhooks: List<OutboundWebhookEndpoint> = emptyList(),
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)? = null,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)? = null,
) {
    var studioTab by remember(initialRoutine) { mutableStateOf(STUDIO_TAB_BUILD) }
    var dryRunNonce by remember { mutableIntStateOf(0) }
    var name by remember(initialRoutine) { mutableStateOf(initialRoutine?.name.orEmpty()) }
    var selectedIcon by remember(initialRoutine) {
        mutableStateOf(initialRoutine?.icon ?: QuickRoutineIcon.AUTO_AWESOME)
    }
    var steps by remember(initialRoutine) {
        mutableStateOf(initialRoutine?.steps ?: emptyList())
    }
    var selectedStepKind by remember { mutableStateOf(AutomationStepKind.OUTFIT) }
    var selectedSchemaToolName by remember { mutableStateOf<String?>(null) }
    var toolSearchQuery by remember { mutableStateOf("") }
    var selectedToolCategory by remember { mutableStateOf<McpToolCategory?>(null) }
    val schemaParamValues = remember { mutableStateMapOf<String, String>() }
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

    val builderKinds = ROUTINE_BUILDER_STEP_KINDS

    val selectedSchemaTool: McpToolDefinition? = remember(selectedSchemaToolName) {
        selectedSchemaToolName?.let { toolName ->
            RoutineToolCatalog.routineEligibleTools().firstOrNull { it.name == toolName }
        }
    }
    val selectedSchemaSpecs: List<McpSchemaParamSpec> = remember(selectedSchemaTool) {
        selectedSchemaTool?.let { RoutineToolCatalog.parametersFor(it) } ?: emptyList()
    }

    fun resetComposerInputs(kind: AutomationStepKind = selectedStepKind) {
        selectedSchemaToolName = null
        schemaParamValues.clear()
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

    fun selectGenericSchemaTool(tool: McpToolDefinition, existingArgs: JsonObject? = null) {
        selectedSchemaToolName = tool.name
        schemaParamValues.clear()
        val specs = RoutineToolCatalog.parametersFor(tool)
        for (spec in specs) {
            val raw = existingArgs?.get(spec.name) as? JsonPrimitive
            val initial = raw?.contentOrNull
                ?: when {
                    spec.type == McpSchemaParamType.BOOLEAN -> "false"
                    spec.required && spec.enumOptions.isNotEmpty() -> spec.enumOptions.first()
                    else -> ""
                }
            if (initial.isNotEmpty()) {
                schemaParamValues[spec.name] = initial
            }
        }
    }

    fun loadStepIntoComposer(index: Int, step: QuickRoutineStep) {
        studioTab = STUDIO_TAB_BUILD
        editingStepIndex = index
        selectedSchemaToolName = null
        schemaParamValues.clear()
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
                val eligibleTool = RoutineToolCatalog.routineEligibleTools().firstOrNull { it.name == step.toolName }
                if (eligibleTool != null) {
                    selectGenericSchemaTool(eligibleTool, step.arguments)
                } else {
                    selectedStepKind = AutomationStepKind.OUTFIT
                    resetComposerInputs(AutomationStepKind.OUTFIT)
                }
            }
        }
    }

    val builtSchemaStepArgs: JsonObject? = if (selectedSchemaTool != null) {
        buildSchemaArgumentsJson(selectedSchemaSpecs, schemaParamValues)
    } else {
        null
    }
    val schemaValidationResult = if (selectedSchemaTool != null && builtSchemaStepArgs != null) {
        McpSchemaValidator.validateStepArguments(selectedSchemaTool.name, builtSchemaStepArgs)
    } else {
        null
    }

    val effectiveWebhookId = outboundTargetId.ifBlank { availableOutboundWebhooks.firstOrNull()?.id.orEmpty() }
    val canCommitStep = if (selectedSchemaTool != null) {
        schemaValidationResult?.isValid == true
    } else {
        when (selectedStepKind) {
            AutomationStepKind.OUTFIT -> textParam.isNotBlank() || !selectedOutfitFolderUuid.isNullOrBlank()
            AutomationStepKind.AO_SET -> textParam.isNotBlank()
            AutomationStepKind.LANDMARK -> isHomeTeleportSelected || textParam.isNotBlank()
            AutomationStepKind.HUD_TAP -> textParam.isNotBlank() || !selectedHudMacroId.isNullOrBlank()
            AutomationStepKind.EXTERNAL_BROADCAST -> textParam.isNotBlank()
            AutomationStepKind.LOCAL_WEBHOOK -> textParam.isNotBlank() && effectiveWebhookId.isNotBlank()
            else -> true
        }
    }

    val stepValidationHint: String? = if (canCommitStep) {
        null
    } else if (selectedSchemaTool != null) {
        schemaValidationResult?.issues?.firstOrNull()?.message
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

    val defaultRoutineName = stringResource(UiComponentsR.string.automation_custom_routine_default_name)
    val draftRoutine = remember(initialRoutine, name, selectedIcon, steps, defaultRoutineName) {
        val routineId = initialRoutine?.id?.takeIf { !initialRoutine.isBuiltIn }
            ?: "custom_${UUID.randomUUID().toString().take(8)}"
        QuickRoutine(
            id = routineId,
            name = name.trim().ifBlank { defaultRoutineName },
            summary = AutomationStepBuilders.summarizeSteps(steps),
            icon = selectedIcon,
            steps = steps,
            isBuiltIn = false,
        )
    }

    val studioTabs = rememberRoutineStudioTabs()
    val dryRunReport: RoutineSimulationReport = remember(draftRoutine, onSimulateRoutine, dryRunNonce) {
        onSimulateRoutine?.invoke(draftRoutine) ?: buildOfflineSchemaSimulationReport(draftRoutine)
    }
    val hasUnsavedChanges = hasUnsavedRoutineDraft(
        initialRoutine = initialRoutine,
        name = name,
        selectedIcon = selectedIcon,
        steps = steps,
        editingStepIndex = editingStepIndex,
        textParam = textParam,
        selectedOutfitFolderUuid = selectedOutfitFolderUuid,
        selectedHudMacroId = selectedHudMacroId,
        isHomeTeleportSelected = isHomeTeleportSelected,
        selectedSchemaToolName = selectedSchemaToolName,
        schemaParamValues = schemaParamValues,
    )
    val dismissGuard = rememberUnsavedDraftDismissGuard(
        hasUnsavedChanges = hasUnsavedChanges,
        onConfirmDiscard = onDismiss,
        key = initialRoutine,
    )

    ThemedBottomSheet(
        onDismissRequest = dismissGuard::requestDismiss,
        canDismiss = dismissGuard.canDismiss,
        onDismissBlocked = dismissGuard::onDismissBlocked,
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
            ThemedSegmentedSubViewBar(
                entries = studioTabs,
                selectedId = studioTab,
                onSelect = { studioTab = it },
                hideOnLcars = false,
                scrollable = false,
                testTagProvider = { "routine_studio_tab_${it.id}" },
                modifier = Modifier.fillMaxWidth(),
            )

            if (studioTab == STUDIO_TAB_DRY_RUN) {
                RoutineDryRunTimelineContent(
                    report = dryRunReport,
                    onRerun = { dryRunNonce++ },
                    onEditStep = { idx ->
                        if (idx in steps.indices) {
                            loadStepIntoComposer(idx, steps[idx])
                        }
                    },
                )
            } else if (studioTab == STUDIO_TAB_SHARE) {
                RoutineRecipeShareContent(routine = draftRoutine)
            } else {
                RoutineBuilderIdentityAndToolPickers(
                    name = name,
                    onNameChange = { name = it.take(64) },
                    selectedIcon = selectedIcon,
                    onIconSelected = { selectedIcon = it },
                    builderKinds = builderKinds,
                    selectedStepKind = selectedStepKind,
                    editingStepIndex = editingStepIndex,
                    onKindSelected = { kind ->
                        selectedStepKind = kind
                        resetComposerInputs(kind)
                    },
                    toolSearchQuery = toolSearchQuery,
                    onToolSearchQueryChange = { toolSearchQuery = it },
                    selectedToolCategory = selectedToolCategory,
                    onSelectToolCategory = { selectedToolCategory = it },
                    selectedSchemaToolName = selectedSchemaToolName,
                    onSelectCatalogTool = { tool ->
                        val specialized = AutomationStepKind.fromToolName(tool.name)
                        if (specialized != null && specialized in builderKinds) {
                            selectedStepKind = specialized
                            resetComposerInputs(specialized)
                        } else {
                            selectGenericSchemaTool(tool)
                        }
                    },
                )

                // Parameter inputs for selected step kind or generic schema-driven tool
                when (val schemaTool = selectedSchemaTool) {
                    null -> {
                        RoutineSpecializedStepEditor(
                            selectedStepKind = selectedStepKind,
                            inventoryLockedByRlva = inventoryLockedByRlva,
                            availableOutfits = availableOutfits,
                            availableAoSetNames = availableAoSetNames,
                            availableLandmarks = availableLandmarks,
                            availableHudMacros = availableHudMacros,
                            availableOutboundPackages = availableOutboundPackages,
                            availableOutboundWebhooks = availableOutboundWebhooks,
                            textParam = textParam,
                            selectedOutfitFolderUuid = selectedOutfitFolderUuid,
                            presetParam = presetParam,
                            isHomeTeleportSelected = isHomeTeleportSelected,
                            drawDistanceParam = drawDistanceParam,
                            frameRateCapParam = frameRateCapParam,
                            dataSaverPresetParam = dataSaverPresetParam,
                            pocketModeParam = pocketModeParam,
                            selectedHudMacroId = selectedHudMacroId,
                            outboundTargetId = outboundTargetId,
                            effectiveWebhookId = effectiveWebhookId,
                            outboundIncludeContext = outboundIncludeContext,
                            outboundSignWithHmac = outboundSignWithHmac,
                            outboundTesting = outboundTesting,
                            outboundLastTestResult = outboundLastTestResult,
                            onTextParamChange = { textParam = it },
                            onSelectOutfit = { outfitName, folderUuid ->
                                textParam = outfitName
                                selectedOutfitFolderUuid = folderUuid
                            },
                            onPresetParamChange = { presetParam = it },
                            onSelectHome = {
                                isHomeTeleportSelected = true
                                textParam = ""
                            },
                            onSelectLandmarkDestination = { destination ->
                                isHomeTeleportSelected = false
                                textParam = destination
                            },
                            onLandmarkTextChange = { next ->
                                textParam = next.take(160)
                                if (next.isNotEmpty()) {
                                    isHomeTeleportSelected = false
                                }
                            },
                            onDrawDistanceChange = { drawDistanceParam = it },
                            onFrameRateCapChange = { frameRateCapParam = it },
                            onDataSaverPresetChange = { dataSaverPresetParam = it },
                            onPocketModeChange = { pocketModeParam = it },
                            onSelectHudMacro = { macro ->
                                textParam = macro.label
                                selectedHudMacroId = macro.id
                            },
                            onHudMacroTextChange = { next ->
                                val clean = next.take(64)
                                textParam = clean
                                selectedHudMacroId = availableHudMacros
                                    .firstOrNull { it.label.equals(clean.trim(), ignoreCase = true) }
                                    ?.id
                            },
                            onOutboundTargetIdChange = { outboundTargetId = it },
                            onOutboundIncludeContextChange = { outboundIncludeContext = it },
                            onOutboundSignWithHmacChange = { outboundSignWithHmac = it },
                            onOutboundTestingChange = { outboundTesting = it },
                            onOutboundLastTestResultChange = { outboundLastTestResult = it },
                            onTestOutboundBroadcast = onTestOutboundBroadcast,
                            onTestOutboundWebhook = onTestOutboundWebhook,
                        )
                    }

                    else -> {
                        RoutineSchemaToolEditor(
                            tool = schemaTool,
                            specs = selectedSchemaSpecs,
                            paramValues = schemaParamValues,
                            onValueChange = { key, value ->
                                if (value.isEmpty()) {
                                    val _ = schemaParamValues.remove(key)
                                } else {
                                    schemaParamValues[key] = value
                                }
                            },
                        )
                    }
                }

                RoutineBuilderCommitAndStepsSection(
                    stepValidationHint = stepValidationHint,
                    editingStepIndex = editingStepIndex,
                    canCommitStep = canCommitStep,
                    steps = steps,
                    initialRoutineId = initialRoutine?.id,
                    onCancelEdit = {
                        editingStepIndex = null
                        resetComposerInputs(selectedStepKind)
                    },
                    onCommitStep = {
                        val builtStep = if (selectedSchemaTool != null && builtSchemaStepArgs != null) {
                            AutomationStepBuilders.genericToolStep(
                                label = selectedSchemaTool.title,
                                toolName = selectedSchemaTool.name,
                                arguments = builtSchemaStepArgs,
                            )
                        } else {
                            buildQuickRoutineStep(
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
                        }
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
                    },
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

            RoutineBuilderActionFooter(
                studioTab = studioTab,
                hasSteps = steps.isNotEmpty(),
                canSaveRoutine = canSaveRoutine,
                routineSaveHint = routineSaveHint,
                onShareOrDismiss = {
                    if (studioTab == STUDIO_TAB_SHARE || steps.isEmpty()) {
                        dismissGuard.requestDismiss()
                    } else {
                        studioTab = STUDIO_TAB_SHARE
                    }
                },
                onSave = { onSave(draftRoutine) },
            )
        }
    }
    UnsavedDraftDiscardDialog(state = dismissGuard)
}

@Composable
private fun RoutineBuilderOutfitInput(
    inventoryLockedByRlva: Boolean,
    availableOutfits: List<RoutineOutfitOption>,
    textParam: String,
    selectedOutfitFolderUuid: String?,
    onSelectOutfit: (String, String?) -> Unit,
) {
    if (inventoryLockedByRlva) {
        ThemedInlineStatusBanner(
            message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_inventory_locked_message", "Inventory access is currently restricted by an active RLVa session.")),
            tone = StatusBadgeTone.WARNING,
            textStyle = MaterialTheme.typography.bodySmall,
            liveRegionMode = LiveRegionMode.Polite,
            modifier = Modifier.testTag("routine_outfit_picker_rlva_locked"),
        )
    } else if (availableOutfits.isNotEmpty()) {
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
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
        onValueChange = { next ->
            val clean = next.take(96)
            val matchedUuid = availableOutfits
                .firstOrNull { it.name.equals(clean.trim(), ignoreCase = true) }
                ?.folderUuid
            onSelectOutfit(clean, matchedUuid)
        },
        label = { Text(stringResource(UiComponentsR.string.automation_param_outfit_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineBuilderAoSetInput(
    availableAoSetNames: List<String>,
    textParam: String,
    onTextChange: (String) -> Unit,
) {
    if (availableAoSetNames.isNotEmpty()) {
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (setName in availableAoSetNames) {
                ThemedChip(
                    selected = textParam.equals(setName, ignoreCase = true),
                    onClick = { onTextChange(setName) },
                    label = { Text(setName) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }
    }
    ThemedTextField(
        value = textParam,
        onValueChange = { onTextChange(it.take(64)) },
        label = { Text(stringResource(UiComponentsR.string.automation_param_ao_set_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineBuilderIdentityAndToolPickers(
    name: String,
    onNameChange: (String) -> Unit,
    selectedIcon: QuickRoutineIcon,
    onIconSelected: (QuickRoutineIcon) -> Unit,
    builderKinds: List<AutomationStepKind>,
    selectedStepKind: AutomationStepKind,
    editingStepIndex: Int?,
    onKindSelected: (AutomationStepKind) -> Unit,
    toolSearchQuery: String,
    onToolSearchQueryChange: (String) -> Unit,
    selectedToolCategory: McpToolCategory?,
    onSelectToolCategory: (McpToolCategory?) -> Unit,
    selectedSchemaToolName: String?,
    onSelectCatalogTool: (McpToolDefinition) -> Unit,
) {
    ThemedTextField(
        value = name,
        onValueChange = onNameChange,
        label = { Text(stringResource(UiComponentsR.string.automation_routine_name_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_builder_name_input"),
    )

    RoutineIconPicker(
        selectedIcon = selectedIcon,
        onIconSelected = onIconSelected,
    )

    RoutineStepKindPicker(
        builderKinds = builderKinds,
        selectedStepKind = selectedStepKind,
        editingStepIndex = editingStepIndex,
        onKindSelected = onKindSelected,
    )

    RoutineAllToolsCatalogPicker(
        searchQuery = toolSearchQuery,
        onSearchQueryChange = onToolSearchQueryChange,
        selectedCategory = selectedToolCategory,
        onSelectCategory = onSelectToolCategory,
        selectedToolName = selectedSchemaToolName,
        onSelectTool = onSelectCatalogTool,
    )
}

@Composable
private fun RoutineBuilderCommitAndStepsSection(
    stepValidationHint: String?,
    editingStepIndex: Int?,
    canCommitStep: Boolean,
    steps: List<QuickRoutineStep>,
    initialRoutineId: String?,
    onCancelEdit: () -> Unit,
    onCommitStep: () -> Unit,
    onEditStep: (Int, QuickRoutineStep) -> Unit,
    onMoveStepUp: (Int) -> Unit,
    onMoveStepDown: (Int) -> Unit,
    onDeleteStep: (Int) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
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

    if (editingStepIndex != null) {
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = onCancelEdit,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = itemModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_builder_cancel_edit_button"),
            ) {
                Text(stringResource(UiComponentsR.string.automation_cancel_edit_button))
            }
            ThemedButton(
                onClick = onCommitStep,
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
            onClick = onCommitStep,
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

    if (steps.isNotEmpty()) {
        RoutineStepsListSection(
            steps = steps,
            editingStepIndex = editingStepIndex,
            initialRoutineId = initialRoutineId,
            onEditStep = onEditStep,
            onMoveStepUp = onMoveStepUp,
            onMoveStepDown = onMoveStepDown,
            onDeleteStep = onDeleteStep,
        )
    }
}

@Composable
private fun RoutineBuilderActionFooter(
    studioTab: String,
    hasSteps: Boolean,
    canSaveRoutine: Boolean,
    routineSaveHint: String?,
    onShareOrDismiss: () -> Unit,
    onSave: () -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Spacer(Modifier.height(density.microSpacing))
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = density.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = onShareOrDismiss,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("routine_builder_share_button"),
        ) {
            if (studioTab != STUDIO_TAB_SHARE && hasSteps) {
                Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(UiComponentsR.string.routine_studio_share_recipe_button))
            } else {
                Text(stringResource(ViewerResourceBridge.stringResByName("automation_cancel_button", "Cancel")))
            }
        }
        ThemedButton(
            onClick = onSave,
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

@Composable
private fun RoutineAllToolsCatalogPicker(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    selectedCategory: McpToolCategory?,
    onSelectCategory: (McpToolCategory?) -> Unit,
    selectedToolName: String?,
    onSelectTool: (McpToolDefinition) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val categories = remember { RoutineToolCatalog.routineEligibleCategories() }
    val matchingTools = remember(searchQuery, selectedCategory) {
        RoutineToolCatalog.searchRoutineTools(
            query = searchQuery,
            category = selectedCategory,
        )
    }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val isExpanded = expanded || searchQuery.isNotBlank() || selectedToolName != null

    ThemedAccordionSection(
        title = stringResource(UiComponentsR.string.routine_studio_tool_search_label),
        expanded = isExpanded,
        onToggle = { expanded = !isExpanded },
        modifier = Modifier.testTag("routine_studio_all_tools_accordion_header"),
        containerModifier = Modifier.testTag("routine_studio_all_tools_accordion"),
        hasActiveOverride = selectedToolName != null,
    ) {
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = { onSearchQueryChange(it.take(64)) },
            label = { Text(stringResource(UiComponentsR.string.routine_studio_tool_search_label)) },
            placeholder = { Text(stringResource(UiComponentsR.string.routine_studio_tool_search_placeholder)) },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("routine_studio_tool_search_input"),
        )

        ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            ThemedChip(
                selected = selectedCategory == null,
                onClick = { onSelectCategory(null) },
                label = { Text(stringResource(UiComponentsR.string.routine_studio_all_categories)) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("routine_studio_category_all"),
            )
            for (category in categories) {
                ThemedChip(
                    selected = selectedCategory == category,
                    onClick = { onSelectCategory(if (selectedCategory == category) null else category) },
                    label = { Text(category.label) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("routine_studio_category_${category.name.lowercase()}"),
                )
            }
        }

        if (matchingTools.isEmpty()) {
            Text(
                text = stringResource(UiComponentsR.string.routine_studio_no_tools_match),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("routine_studio_no_tools_match"),
            )
        } else {
            ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                for (tool in matchingTools) {
                    ThemedChip(
                        selected = selectedToolName == tool.name,
                        onClick = { onSelectTool(tool) },
                        label = { Text(tool.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("routine_studio_tool_${tool.name}"),
                    )
                }
            }
        }
    }
}

@Composable
private fun RoutineBuilderLandmarkInput(
    inventoryLockedByRlva: Boolean,
    availableLandmarks: List<RoutineLandmarkOption>,
    isHomeTeleportSelected: Boolean,
    textParam: String,
    onSelectHome: () -> Unit,
    onSelectDestination: (String) -> Unit,
    onTextChange: (String) -> Unit,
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
                    onClick = { onSelectDestination(landmark.destination) },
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
        onValueChange = onTextChange,
        label = { Text(stringResource(UiComponentsR.string.automation_param_landmark_label)) },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_step_param_input"),
    )
}

@Composable
private fun RoutineSchemaToolEditor(
    tool: McpToolDefinition,
    specs: List<McpSchemaParamSpec>,
    paramValues: Map<String, String>,
    onValueChange: (String, String) -> Unit,
) {
    val density = LocalLinkpointDensity.current
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("routine_schema_editor_${tool.name}"),
    ) {
        val cardCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = tool.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cardCs.onSurface,
            )
            Text(
                text = tool.description,
                style = MaterialTheme.typography.bodySmall,
                color = cardCs.onSurfaceVariant,
            )
            if (specs.isEmpty()) {
                Text(
                    text = stringResource(UiComponentsR.string.routine_studio_no_params_needed),
                    style = MaterialTheme.typography.bodySmall,
                    color = cardCs.onSurfaceVariant,
                )
            } else {
                Text(
                    text = stringResource(UiComponentsR.string.routine_studio_schema_params_header),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cardCs.onSurfaceVariant,
                )
                for (spec in specs) {
                    val labelText = if (spec.required) {
                        stringResource(UiComponentsR.string.routine_studio_required_suffix, spec.name)
                    } else {
                        spec.name
                    }
                    val currentValue = paramValues[spec.name].orEmpty()
                    when (spec.type) {
                        McpSchemaParamType.BOOLEAN -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = labelText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cardCs.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                ThemedSwitch(
                                    checked = currentValue.equals("true", ignoreCase = true),
                                    onCheckedChange = { checked -> onValueChange(spec.name, checked.toString()) },
                                    modifier = Modifier.testTag("routine_schema_bool_${spec.name}"),
                                )
                            }
                        }

                        McpSchemaParamType.INTEGER,
                        McpSchemaParamType.NUMBER,
                        McpSchemaParamType.STRING,
                        -> {
                            if (spec.enumOptions.isNotEmpty()) {
                                ThemedFlowActionRow(horizontalSpacing = 6.dp) {
                                    for (option in spec.enumOptions) {
                                        ThemedChip(
                                            selected = currentValue == option,
                                            onClick = { onValueChange(spec.name, option) },
                                            label = { Text(option, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("routine_schema_enum_${spec.name}_$option"),
                                        )
                                    }
                                }
                            }
                            ThemedTextField(
                                value = currentValue,
                                onValueChange = { next ->
                                    val filtered = when (spec.type) {
                                        McpSchemaParamType.INTEGER -> next.filter { it.isDigit() || it == '-' }.take(12)
                                        McpSchemaParamType.NUMBER -> next.filter { it.isDigit() || it == '.' || it == '-' }.take(16)
                                        else -> next.take(160)
                                    }
                                    onValueChange(spec.name, filtered)
                                },
                                label = { Text(labelText) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_schema_param_${spec.name}"),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun buildSchemaArgumentsJson(
    specs: List<McpSchemaParamSpec>,
    paramValues: Map<String, String>,
): JsonObject {
    val map = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
    for (spec in specs) {
        val raw = paramValues[spec.name]?.trim().orEmpty()
        if (raw.isEmpty()) continue
        val element = when (spec.type) {
            McpSchemaParamType.BOOLEAN -> JsonPrimitive(raw.equals("true", ignoreCase = true))
            McpSchemaParamType.INTEGER -> raw.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(raw)
            McpSchemaParamType.NUMBER -> LocaleFormatters.parseDecimalDouble(raw)?.let(::JsonPrimitive) ?: JsonPrimitive(raw)
            McpSchemaParamType.STRING -> JsonPrimitive(raw)
        }
        map[spec.name] = element
    }
    return JsonObject(map)
}

private fun buildOfflineSchemaSimulationReport(routine: QuickRoutine): RoutineSimulationReport {
    val stepResults = routine.steps.mapIndexed { idx, step ->
        val validation = McpSchemaValidator.validateStep(step)
        val def = McpCatalog.TOOLS_BY_NAME[step.toolName]
        val outcome = if (validation.isValid) {
            RoutineSimulationStepOutcome.READY
        } else {
            RoutineSimulationStepOutcome.BLOCKED
        }
        val reason = if (validation.isValid) {
            "Schema valid · Zero live actions"
        } else {
            validation.issues.joinToString("; ") { it.message }
        }
        RoutineStepSimulationResult(
            stepIndex = idx,
            step = step,
            toolCategory = def?.category,
            outcome = outcome,
            policyPermission = def?.defaultPermission,
            reason = reason,
            validationIssues = validation.issues,
        )
    }
    val overall = when {
        stepResults.any { it.outcome == RoutineSimulationStepOutcome.BLOCKED } -> RoutineSimulationStepOutcome.BLOCKED
        else -> RoutineSimulationStepOutcome.READY
    }
    return RoutineSimulationReport(
        routineId = routine.id,
        routineName = routine.name,
        killSwitchEngaged = false,
        steps = stepResults,
        overallOutcome = overall,
        summary = "${stepResults.size} steps checked · Zero live actions",
    )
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
private fun RoutineSpecializedStepEditor(
    selectedStepKind: AutomationStepKind,
    inventoryLockedByRlva: Boolean,
    availableOutfits: List<RoutineOutfitOption>,
    availableAoSetNames: List<String>,
    availableLandmarks: List<RoutineLandmarkOption>,
    availableHudMacros: List<HudTapMacro>,
    availableOutboundPackages: List<OutboundPackageTarget>,
    availableOutboundWebhooks: List<OutboundWebhookEndpoint>,
    textParam: String,
    selectedOutfitFolderUuid: String?,
    presetParam: String,
    isHomeTeleportSelected: Boolean,
    drawDistanceParam: Int,
    frameRateCapParam: String?,
    dataSaverPresetParam: String?,
    pocketModeParam: Boolean?,
    selectedHudMacroId: String?,
    outboundTargetId: String,
    effectiveWebhookId: String,
    outboundIncludeContext: Boolean,
    outboundSignWithHmac: Boolean,
    outboundTesting: Boolean,
    outboundLastTestResult: OutboundDeliveryResult?,
    onTextParamChange: (String) -> Unit,
    onSelectOutfit: (String, String?) -> Unit,
    onPresetParamChange: (String) -> Unit,
    onSelectHome: () -> Unit,
    onSelectLandmarkDestination: (String) -> Unit,
    onLandmarkTextChange: (String) -> Unit,
    onDrawDistanceChange: (Int) -> Unit,
    onFrameRateCapChange: (String?) -> Unit,
    onDataSaverPresetChange: (String?) -> Unit,
    onPocketModeChange: (Boolean?) -> Unit,
    onSelectHudMacro: (HudTapMacro) -> Unit,
    onHudMacroTextChange: (String) -> Unit,
    onOutboundTargetIdChange: (String) -> Unit,
    onOutboundIncludeContextChange: (Boolean) -> Unit,
    onOutboundSignWithHmacChange: (Boolean) -> Unit,
    onOutboundTestingChange: (Boolean) -> Unit,
    onOutboundLastTestResultChange: (OutboundDeliveryResult?) -> Unit,
    onTestOutboundBroadcast: (suspend (packageName: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)?,
    onTestOutboundWebhook: (suspend (endpointId: String, eventName: String, includeContext: Boolean, signWithHmac: Boolean) -> OutboundDeliveryResult)?,
) {
    when (selectedStepKind) {
        AutomationStepKind.OUTFIT -> RoutineBuilderOutfitInput(
            inventoryLockedByRlva = inventoryLockedByRlva,
            availableOutfits = availableOutfits,
            textParam = textParam,
            selectedOutfitFolderUuid = selectedOutfitFolderUuid,
            onSelectOutfit = onSelectOutfit,
        )

        AutomationStepKind.AO_SET -> RoutineBuilderAoSetInput(
            availableAoSetNames = availableAoSetNames,
            textParam = textParam,
            onTextChange = onTextParamChange,
        )

        AutomationStepKind.EEP_ENVIRONMENT -> RoutineEepPresetSelector(
            selectedPreset = presetParam,
            onSelectPreset = onPresetParamChange,
        )

        AutomationStepKind.LANDMARK -> RoutineBuilderLandmarkInput(
            inventoryLockedByRlva = inventoryLockedByRlva,
            availableLandmarks = availableLandmarks,
            isHomeTeleportSelected = isHomeTeleportSelected,
            textParam = textParam,
            onSelectHome = onSelectHome,
            onSelectDestination = onSelectLandmarkDestination,
            onTextChange = onLandmarkTextChange,
        )

        AutomationStepKind.PRESENCE -> ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (opt in listOf("online", "away", "busy")) {
                ThemedChip(
                    selected = presetParam == opt,
                    onClick = { onPresetParamChange(opt) },
                    label = {
                        val status = routinePresenceStatusOrNull(opt)
                        Text(status?.localizedShortLabel() ?: stringResource(routinePresenceLabelRes(opt)))
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }

        AutomationStepKind.CAMERA -> ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (opt in listOf("behind", "shoulder", "front", "overhead", "reset")) {
                ThemedChip(
                    selected = presetParam == opt,
                    onClick = { onPresetParamChange(opt) },
                    label = { Text(stringResource(routineCameraPresetLabelRes(opt))) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }

        AutomationStepKind.WEATHER -> ThemedFlowActionRow(horizontalSpacing = 6.dp) {
            for (opt in listOf("clear", "light_rain", "thunderstorm", "gentle_snow", "misty_fog", "northern_lights")) {
                ThemedChip(
                    selected = presetParam == opt,
                    onClick = { onPresetParamChange(opt) },
                    label = { Text(stringResource(routineWeatherPresetLabelRes(opt))) },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
            }
        }

        AutomationStepKind.GRAPHICS -> RoutineGraphicsStepEditor(
            presetParam = presetParam,
            drawDistanceParam = drawDistanceParam,
            frameRateCapParam = frameRateCapParam,
            dataSaverPresetParam = dataSaverPresetParam,
            pocketModeParam = pocketModeParam,
            onSelectPreset = onPresetParamChange,
            onSelectDrawDistance = onDrawDistanceChange,
            onSelectFrameRateCap = onFrameRateCapChange,
            onSelectDataSaverPreset = onDataSaverPresetChange,
            onSelectPocketMode = onPocketModeChange,
        )

        AutomationStepKind.HUD_TAP -> RoutineHudTapStepEditor(
            availableHudMacros = availableHudMacros,
            textParam = textParam,
            selectedHudMacroId = selectedHudMacroId,
            onSelectMacro = onSelectHudMacro,
            onTextParamChange = onHudMacroTextChange,
        )

        AutomationStepKind.EXTERNAL_BROADCAST,
        AutomationStepKind.LOCAL_WEBHOOK,
        -> RoutineOutboundStepEditorHost(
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
            onTargetIdChange = onOutboundTargetIdChange,
            onEventNameChange = onTextParamChange,
            onIncludeContextChange = onOutboundIncludeContextChange,
            onSignWithHmacChange = onOutboundSignWithHmacChange,
            onTestingChange = onOutboundTestingChange,
            onLastTestResultChange = onOutboundLastTestResultChange,
            onTestOutboundBroadcast = onTestOutboundBroadcast,
            onTestOutboundWebhook = onTestOutboundWebhook,
        )

        AutomationStepKind.STOP_MOVEMENT,
        AutomationStepKind.AVATAR_POSE,
        AutomationStepKind.CINEMATIC_LOOK,
        -> Unit
    }
}
