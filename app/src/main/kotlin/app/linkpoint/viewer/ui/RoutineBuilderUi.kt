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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.AutomationStepBuilders
import app.linkpoint.core.mcp.AutomationStepKind
import app.linkpoint.core.mcp.AutomationStorageCodec.intArg
import app.linkpoint.core.mcp.AutomationStorageCodec.stringArg
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.R
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.HudTapMacro
import java.util.UUID

@Composable
private fun RoutineIconPicker(
    selectedIcon: QuickRoutineIcon,
    onIconSelected: (QuickRoutineIcon) -> Unit,
) {
    ThemedSectionTitle(stringResource(R.string.automation_icon_section_title))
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

@Composable
private fun RoutineStepKindPicker(
    builderKinds: List<AutomationStepKind>,
    selectedStepKind: AutomationStepKind,
    editingStepIndex: Int?,
    onKindSelected: (AutomationStepKind) -> Unit,
) {
    ThemedSectionTitle(
        editingStepIndex?.let { idx ->
            stringResource(R.string.automation_edit_step_section_title, idx + 1)
        } ?: stringResource(R.string.automation_add_step_section_title),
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
internal fun RoutineBuilderSheet(
    initialRoutine: QuickRoutine?,
    availableAoSetNames: List<String>,
    availableOutfits: List<RoutineOutfitOption>,
    availableLandmarks: List<RoutineLandmarkOption>,
    availableHudMacros: List<HudTapMacro> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (QuickRoutine) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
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
    }

    fun loadStepIntoComposer(index: Int, step: QuickRoutineStep) {
        editingStepIndex = index
        selectedOutfitFolderUuid = null
        selectedHudMacroId = null
        isHomeTeleportSelected = false
        textParam = ""
        drawDistanceParam = 96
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

            else -> {
                selectedStepKind = AutomationStepKind.OUTFIT
                resetComposerInputs(AutomationStepKind.OUTFIT)
            }
        }
    }

    val canCommitStep = when (selectedStepKind) {
        AutomationStepKind.OUTFIT -> textParam.isNotBlank() || !selectedOutfitFolderUuid.isNullOrBlank()
        AutomationStepKind.AO_SET -> textParam.isNotBlank()
        AutomationStepKind.LANDMARK -> isHomeTeleportSelected || textParam.isNotBlank()
        AutomationStepKind.HUD_TAP -> textParam.isNotBlank() || !selectedHudMacroId.isNullOrBlank()
        else -> true
    }

    val stepValidationHint: String? = if (canCommitStep) {
        null
    } else {
        when (selectedStepKind) {
            AutomationStepKind.OUTFIT -> stringResource(R.string.automation_hint_pick_or_enter_outfit)
            AutomationStepKind.AO_SET -> stringResource(R.string.automation_hint_pick_or_enter_ao_set)
            AutomationStepKind.LANDMARK -> stringResource(R.string.automation_hint_pick_or_enter_landmark)
            AutomationStepKind.HUD_TAP -> stringResource(R.string.automation_hint_pick_or_enter_hud_macro)
            else -> null
        }
    }

    val canSaveRoutine = name.isNotBlank() && steps.isNotEmpty()
    val routineSaveHint: String? = when {
        canSaveRoutine -> null
        name.isBlank() && steps.isEmpty() -> stringResource(R.string.automation_save_hint_routine_name_and_steps)
        name.isBlank() -> stringResource(R.string.automation_save_hint_routine_name)
        else -> stringResource(R.string.automation_save_hint_routine_steps)
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(
            if (initialRoutine == null) {
                R.string.automation_builder_new_title
            } else {
                R.string.automation_builder_edit_title
            },
        ),
        scrollableBody = true,
        modifier = Modifier.testTag("routine_builder_sheet"),
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
    ) {
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        val densityTokens = LocalLinkpointLook.current.densityTokens
        MovableTwoPaneContainer(
            useTwoPane = routinesStudioUsesTwoColumnWorkspace(adaptiveSpec.twoColumn),
            modifier = Modifier
                .routinesStudioFormWidth(adaptiveSpec.maxWidth, adaptiveSpec.twoColumn)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            twoPaneModifier = Modifier.testTag("routine_builder_two_column_layout"),
            primaryTwoPaneModifier = { Modifier.weight(0.52f) },
            secondaryTwoPaneModifier = { Modifier.weight(0.48f) },
            horizontalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
            verticalAlignment = Alignment.Top,
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            primaryContent = { paneMod ->
                Column(
                    modifier = paneMod.testTag("routine_builder_composer_pane"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    ThemedTextField(
                        value = name,
                        onValueChange = { name = it.take(64) },
                        label = { Text(stringResource(R.string.automation_routine_name_label)) },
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
                            if (availableOutfits.isNotEmpty()) {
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
                                            onClick = {
                                                textParam = outfit.name
                                                selectedOutfitFolderUuid = outfit.folderUuid
                                            },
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
                                    textParam = clean
                                    selectedOutfitFolderUuid = availableOutfits
                                        .firstOrNull { it.name.equals(clean.trim(), ignoreCase = true) }
                                        ?.folderUuid
                                },
                                label = { Text(stringResource(R.string.automation_param_outfit_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_step_param_input"),
                            )
                        }

                        AutomationStepKind.AO_SET -> {
                            if (availableAoSetNames.isNotEmpty()) {
                                ThemedFlowActionRow(
                                    horizontalSpacing = 6.dp,
                                ) {
                                    for (setName in availableAoSetNames) {
                                        ThemedChip(
                                            selected = textParam.equals(setName, ignoreCase = true),
                                            onClick = { textParam = setName },
                                            label = { Text(setName) },
                                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                        )
                                    }
                                }
                            }
                            ThemedTextField(
                                value = textParam,
                                onValueChange = { textParam = it.take(64) },
                                label = { Text(stringResource(R.string.automation_param_ao_set_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_step_param_input"),
                            )
                        }

                        AutomationStepKind.EEP_ENVIRONMENT -> {
                            RoutineEepPresetSelector(
                                selectedPreset = presetParam,
                                onSelectPreset = { presetParam = it },
                            )
                        }

                        AutomationStepKind.LANDMARK -> {
                            ThemedFlowActionRow(
                                horizontalSpacing = 6.dp,
                            ) {
                                ThemedChip(
                                    selected = isHomeTeleportSelected,
                                    onClick = {
                                        isHomeTeleportSelected = true
                                        textParam = ""
                                    },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = LinkpointIcons.Nav.Home,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    label = { Text(stringResource(R.string.automation_landmark_home_chip)) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("routine_landmark_pick_home"),
                                )
                                availableLandmarks.forEachIndexed { idx, landmark ->
                                    ThemedChip(
                                        selected = !isHomeTeleportSelected &&
                                            textParam.equals(landmark.destination, ignoreCase = true),
                                        onClick = {
                                            isHomeTeleportSelected = false
                                            textParam = landmark.destination
                                        },
                                        label = { Text(landmark.label) },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("routine_landmark_pick_$idx"),
                                    )
                                }
                            }
                            ThemedTextField(
                                value = textParam,
                                onValueChange = { next ->
                                    textParam = next.take(160)
                                    if (next.isNotEmpty()) {
                                        isHomeTeleportSelected = false
                                    }
                                },
                                label = { Text(stringResource(R.string.automation_param_landmark_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_step_param_input"),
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
                            ThemedFlowActionRow(
                                horizontalSpacing = 6.dp,
                            ) {
                                for (opt in listOf("low", "medium", "high", "ultra")) {
                                    ThemedChip(
                                        selected = presetParam == opt,
                                        onClick = { presetParam = opt },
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
                                        onClick = { drawDistanceParam = dist },
                                        label = { Text("$dist m") },
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                    )
                                }
                            }
                        }

                        AutomationStepKind.HUD_TAP -> {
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
                                            onClick = {
                                                textParam = macro.label
                                                selectedHudMacroId = macro.id
                                            },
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
                                onValueChange = { next ->
                                    val clean = next.take(64)
                                    textParam = clean
                                    selectedHudMacroId = availableHudMacros
                                        .firstOrNull { it.label.equals(clean.trim(), ignoreCase = true) }
                                        ?.id
                                },
                                label = { Text(stringResource(R.string.automation_param_hud_macro_label)) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_step_param_input"),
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
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus()
                                .testTag("routine_step_validation_hint"),
                        )
                    }

                    val commitStep: () -> Unit = {
                        val builtStep: QuickRoutineStep? = when (selectedStepKind) {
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
                                Text(stringResource(R.string.automation_cancel_edit_button))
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
                                Text(stringResource(R.string.automation_update_step_button))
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
                            Text(stringResource(R.string.automation_add_step_button))
                        }
                    }
                }
            },
            secondaryContent = { paneMod ->
                Column(
                    modifier = paneMod.testTag("routine_builder_steps_pane"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    // Current steps list with edit, reorder, and delete
                    if (steps.isNotEmpty()) {
                        ThemedSectionTitle(stringResource(R.string.automation_steps_list_title))
                        steps.forEachIndexed { idx, step ->
                            val isEditingThis = editingStepIndex == idx
                            ThemedCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("routine_step_card_$idx"),
                            ) {
                                AdaptiveContentActionRow(
                                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                                    content = {
                                        Text(
                                            text = "${idx + 1}. ${step.localizedLabel(initialRoutine?.id, idx)}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isEditingThis) FontWeight.SemiBold else FontWeight.Normal,
                                            color = if (isEditingThis) cs.primary else cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    },
                                    actions = {
                                        ThemedIconButton(
                                            onClick = { loadStepIntoComposer(idx, step) },
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("routine_step_edit_$idx"),
                                        ) {
                                            Icon(
                                                LinkpointIcons.Action.Edit,
                                                contentDescription = stringResource(R.string.automation_edit_step_cd),
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = {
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
                                            enabled = idx > 0,
                                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                        ) {
                                            Icon(
                                                LinkpointIcons.Nav.ArrowUpward,
                                                contentDescription = stringResource(R.string.automation_move_up_cd),
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = {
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
                                            enabled = idx < steps.lastIndex,
                                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                        ) {
                                            Icon(
                                                LinkpointIcons.Nav.ArrowDownward,
                                                contentDescription = stringResource(R.string.automation_move_down_cd),
                                            )
                                        }
                                        ThemedIconButton(
                                            onClick = {
                                                steps = steps.filterIndexed { i, _ -> i != idx }
                                                val currentEdit = editingStepIndex
                                                if (currentEdit == idx) {
                                                    editingStepIndex = null
                                                    resetComposerInputs(selectedStepKind)
                                                } else if (currentEdit != null && currentEdit > idx) {
                                                    editingStepIndex = currentEdit - 1
                                                }
                                            },
                                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                                        ) {
                                            Icon(
                                                LinkpointIcons.Action.Trash,
                                                contentDescription = stringResource(R.string.automation_delete_button),
                                                tint = cs.error,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(4.dp))
                    val defaultRoutineName = stringResource(R.string.automation_custom_routine_default_name)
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
                            Text(stringResource(R.string.automation_cancel_button))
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
                            Text(stringResource(R.string.automation_save_button))
                        }
                    }
                    if (routineSaveHint != null) {
                        Text(
                            text = routineSaveHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .fillMaxWidth()
                                .linkpointPoliteStatus()
                                .testTag("routine_builder_save_hint"),
                        )
                    }
                }
            },
        )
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
    AutomationStepKind.OUTFIT -> stringResource(R.string.automation_step_outfit)
    AutomationStepKind.AO_SET -> stringResource(R.string.automation_step_ao_set)
    AutomationStepKind.EEP_ENVIRONMENT -> stringResource(R.string.automation_step_eep)
    AutomationStepKind.LANDMARK -> stringResource(R.string.automation_step_landmark)
    AutomationStepKind.PRESENCE -> stringResource(R.string.automation_step_presence)
    AutomationStepKind.CAMERA -> stringResource(R.string.automation_step_camera)
    AutomationStepKind.WEATHER -> stringResource(R.string.automation_step_weather)
    AutomationStepKind.GRAPHICS -> stringResource(R.string.automation_step_graphics)
    AutomationStepKind.STOP_MOVEMENT -> stringResource(R.string.automation_step_stop_movement)
    AutomationStepKind.HUD_TAP -> stringResource(R.string.automation_step_hud_tap)
    AutomationStepKind.AVATAR_POSE -> stringResource(R.string.automation_step_pose)
    AutomationStepKind.CINEMATIC_LOOK -> stringResource(R.string.automation_step_look)
}

@Composable
private fun iconLabel(icon: QuickRoutineIcon): String = when (icon) {
    QuickRoutineIcon.PHOTO_CAMERA -> stringResource(R.string.automation_step_camera)
    QuickRoutineIcon.MUSIC_NOTE -> stringResource(R.string.automation_icon_club)
    QuickRoutineIcon.BATTERY_SAVER -> stringResource(R.string.automation_trigger_battery)
    QuickRoutineIcon.DARK_MODE -> stringResource(R.string.automation_icon_stealth)
    QuickRoutineIcon.SHIELD -> stringResource(R.string.automation_icon_safety)
    QuickRoutineIcon.CHECKROOM -> stringResource(R.string.automation_step_outfit)
    QuickRoutineIcon.ACCESSIBILITY -> stringResource(R.string.automation_step_ao_set)
    QuickRoutineIcon.WB_SUNNY -> stringResource(R.string.automation_step_eep)
    QuickRoutineIcon.PLACE -> stringResource(R.string.automation_step_landmark)
    QuickRoutineIcon.TUNE -> stringResource(R.string.automation_step_graphics)
    QuickRoutineIcon.AUTO_AWESOME -> stringResource(R.string.automation_icon_custom)
}
