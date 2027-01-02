package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.scene.InteractionAccess
import app.linkpoint.core.scene.InteractionActionKind
import app.linkpoint.core.scene.InteractionBlueprint
import app.linkpoint.core.scene.InteractionLslGenerator
import app.linkpoint.core.scene.InteractionRuleSpec
import app.linkpoint.core.scene.InteractionTrigger
import app.linkpoint.core.scene.InteractionTriggerType
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Mobile-first visual trigger-and-action LSL composer sheet for Build Studio's Contents tab.
 *
 * Supports starter blueprints, composable triggers with access filtering, chainable action cards,
 * collapsible live LSL preview, clipboard copy, raw editor handoff, and one-tap deploy/update
 * via [BuildMutationBackend.deployTaskScript] / [BuildMutationBackend.updateExistingTaskScript].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildStudioInteractionComposerSheet(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    primName: String,
    primItems: List<TaskInventoryItem>,
    initialSpec: InteractionRuleSpec = InteractionBlueprint.LIGHT_SWITCH.toRuleSpec(),
    existingScriptItem: TaskInventoryItem? = null,
    canModify: Boolean = true,
    isConnected: Boolean = backend.canMutate,
    rlvaAllowsViewScript: Boolean = true,
    readOnlyMsg: String = "",
    disconnectedMsg: String = backend.disconnectedMessage,
    host: ViewerHost? = null,
    onOpenInRawEditor: (TaskInventoryItem) -> Unit = {},
    onDeployed: (TaskInventoryItem, InteractionRuleSpec) -> Unit = { _, _ -> },
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    onDismiss: () -> Unit,
) {
    val sheetTitle = stringResource(BuildStudioR.string.world_build_studio_interaction_title)
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = sheetTitle,
        archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
        modifier = Modifier.testTag("interaction_composer_sheet"),
    ) {
        val adaptiveSpec = LocalAdaptiveSheetSpec.current
        val density = LocalLinkpointLook.current.densityTokens
        BuildStudioInteractionComposerContent(
            backend = backend,
            selectedObject = selectedObject,
            primName = primName,
            primItems = primItems,
            initialSpec = initialSpec,
            existingScriptItem = existingScriptItem,
            canModify = canModify,
            isConnected = isConnected,
            rlvaAllowsViewScript = rlvaAllowsViewScript,
            readOnlyMsg = readOnlyMsg,
            disconnectedMsg = disconnectedMsg,
            host = host,
            horizontalPadding = if (adaptiveSpec.twoColumn) density.sectionSpacing else density.listSpacing,
            onOpenInRawEditor = onOpenInRawEditor,
            onDeployed = onDeployed,
            onStatus = onStatus,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun BuildStudioInteractionComposerContent(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    primName: String,
    primItems: List<TaskInventoryItem>,
    initialSpec: InteractionRuleSpec = InteractionBlueprint.LIGHT_SWITCH.toRuleSpec(),
    existingScriptItem: TaskInventoryItem? = null,
    canModify: Boolean = true,
    isConnected: Boolean = backend.canMutate,
    rlvaAllowsViewScript: Boolean = true,
    readOnlyMsg: String = "",
    disconnectedMsg: String = backend.disconnectedMessage,
    host: ViewerHost? = null,
    horizontalPadding: Dp = 16.dp,
    onOpenInRawEditor: (TaskInventoryItem) -> Unit = {},
    onDeployed: (TaskInventoryItem, InteractionRuleSpec) -> Unit = { _, _ -> },
    onStatus: (String, Boolean) -> Unit = { _, _ -> },
    onDismiss: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val context = LocalContext.current
    val resources = context.resources
    val scope = rememberCoroutineScope()

    var spec by remember(selectedObject.localId, existingScriptItem?.itemId, initialSpec) {
        mutableStateOf(initialSpec)
    }
    var activeBlueprint by remember(selectedObject.localId, existingScriptItem?.itemId) {
        mutableStateOf<InteractionBlueprint?>(
            if (existingScriptItem == null) {
                InteractionBlueprint.entries.firstOrNull { it.toRuleSpec() == initialSpec }
            } else {
                null
            },
        )
    }
    var nextActionSeq by remember(selectedObject.localId, existingScriptItem?.itemId) {
        mutableIntStateOf(initialSpec.actions.size + 1)
    }
    var lslPreviewExpanded by remember(selectedObject.localId, existingScriptItem?.itemId) {
        mutableStateOf(false)
    }
    var deploying by remember(selectedObject.localId, existingScriptItem?.itemId) {
        mutableStateOf(false)
    }
    var localFeedback by remember(selectedObject.localId, existingScriptItem?.itemId) {
        mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle)
    }
    var addActionMenuExpanded by remember { mutableStateOf(false) }

    val generatedLsl = remember(spec) { InteractionLslGenerator.generate(spec) }
    val copiedMsg = stringResource(BuildStudioR.string.world_build_studio_interaction_lsl_copied)

    fun reportFeedback(message: String, isError: Boolean) {
        localFeedback = if (isError) AsyncActionFeedback.Error(message) else AsyncActionFeedback.Success(message)
        onStatus(message, isError)
    }

    fun deployOrUpdate(openRawEditorAfter: Boolean) {
        if (deploying) return
        if (!isConnected) {
            reportFeedback(disconnectedMsg, isError = true)
            return
        }
        if (!canModify) {
            reportFeedback(readOnlyMsg.ifBlank { backend.disconnectedMessage }, isError = true)
            return
        }
        val currentSpec = InteractionLslGenerator.clamp(spec)
        val source = InteractionLslGenerator.generate(currentSpec)
        val targetExisting = existingScriptItem
        deploying = true
        val _ = scope.launch {
            try {
                val result = if (targetExisting != null) {
                    backend.updateExistingTaskScript(
                        localId = selectedObject.localId,
                        objectId = selectedObject.fullId,
                        itemId = targetExisting.itemId,
                        source = source,
                        onError = { err -> reportFeedback(err, isError = true) },
                    )
                } else {
                    backend.deployTaskScript(
                        localId = selectedObject.localId,
                        objectId = selectedObject.fullId,
                        name = currentSpec.scriptName,
                        source = source,
                        particles = null,
                        onError = { err -> reportFeedback(err, isError = true) },
                    )
                }
                val err = result.errorMessage
                if (result.success) {
                    val savedItem = result.deployedItem ?: targetExisting
                    val successMsg = if (targetExisting != null) {
                        resources.getString(
                            BuildStudioR.string.world_build_studio_interaction_update_success,
                            targetExisting.name,
                        )
                    } else {
                        resources.getString(
                            BuildStudioR.string.world_build_studio_interaction_deploy_success,
                            currentSpec.scriptName,
                        )
                    }
                    reportFeedback(successMsg, isError = false)
                    if (savedItem != null) {
                        onDeployed(savedItem, currentSpec)
                        if (openRawEditorAfter) {
                            onDismiss()
                            onOpenInRawEditor(savedItem)
                        }
                    }
                } else if (err != null) {
                    reportFeedback(err, isError = true)
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                deploying = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("interaction_composer_content"),
    ) {
        // 1. Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = density.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            ThemedSurface(
                shape = look.tileShape,
                modifier = Modifier.size(40.dp),
            ) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.Object3d,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_interaction_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_interaction_subtitle, primName),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedIconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("interaction_composer_close"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(BuildStudioR.string.world_build_studio_interaction_close_cd),
                    tint = cs.onSurfaceVariant,
                )
            }
        }

        // 2. Starter Blueprint Chips Strip
        LinkpointHorizontalScrollStrip(
            modifier = Modifier
                .fillMaxWidth()
                .background(cs.surfaceContainerLow)
                .padding(horizontal = horizontalPadding, vertical = density.listSpacing)
                .testTag("interaction_blueprint_strip"),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            for (blueprint in InteractionBlueprint.entries) {
                ThemedChip(
                    selected = activeBlueprint == blueprint,
                    onClick = {
                        val blueprintSpec = blueprint.toRuleSpec()
                        spec = if (existingScriptItem != null) {
                            blueprintSpec.copy(scriptName = existingScriptItem.name)
                        } else {
                            blueprintSpec
                        }
                        activeBlueprint = blueprint
                        nextActionSeq = blueprintSpec.actions.size + 1
                    },
                    label = interactionBlueprintLabel(blueprint),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("interaction_blueprint_${blueprint.id}"),
                )
            }
        }

        // 3. Main scrollable rule body
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = horizontalPadding, vertical = density.listSpacing),
        ) {
            if (localFeedback !is AsyncActionFeedback.Idle) {
                Box(modifier = Modifier.padding(bottom = density.listSpacing)) {
                    LinkpointInlineStatusBanner(
                        feedback = localFeedback,
                        onDismiss = { localFeedback = AsyncActionFeedback.Idle },
                        testTag = "interaction_composer_feedback",
                    )
                }
            }

            if (existingScriptItem == null) {
                ThemedTextField(
                    value = spec.scriptName,
                    onValueChange = { nextName ->
                        spec = spec.copy(scriptName = nextName)
                    },
                    label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_script_name_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = density.listSpacing)
                        .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                        .testTag("interaction_script_name_input"),
                )
            }

            // WHEN Trigger Card
            InteractionWhenCard(
                trigger = spec.trigger,
                access = spec.access,
                listSpacing = density.listSpacing,
                host = host,
                onTriggerChange = { nextTrigger ->
                    spec = spec.copy(trigger = nextTrigger)
                    activeBlueprint = null
                },
                onAccessChange = { nextAccess ->
                    spec = spec.copy(access = nextAccess)
                    activeBlueprint = null
                },
            )

            // Vertical Connector Line
            Box(
                modifier = Modifier
                    .padding(start = density.sectionSpacing)
                    .width(1.dp)
                    .height(24.dp)
                    .background(cs.outlineVariant),
            )

            // DO Actions Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = density.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_interaction_do_actions),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
                Box {
                    ThemedButton(
                        onClick = { addActionMenuExpanded = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("interaction_add_action_button"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Add,
                            contentDescription = null,
                            modifier = Modifier.padding(end = density.compactSpacing),
                        )
                        Text(stringResource(BuildStudioR.string.world_build_studio_interaction_add_action))
                    }
                    ThemedDropdownMenu(
                        expanded = addActionMenuExpanded,
                        onDismissRequest = { addActionMenuExpanded = false },
                    ) {
                        for (kind in InteractionActionKind.entries) {
                            ThemedDropdownMenuItem(
                                text = { Text(interactionActionTitle(kind)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = interactionActionIcon(kind),
                                        contentDescription = null,
                                        tint = cs.primary,
                                    )
                                },
                                onClick = {
                                    addActionMenuExpanded = false
                                    val newId = "act_${nextActionSeq++}"
                                    spec = spec.copy(actions = spec.actions + kind.defaultAction(newId))
                                    activeBlueprint = null
                                },
                                modifier = Modifier.testTag("interaction_add_action_option_${kind.id}"),
                            )
                        }
                    }
                }
            }

            // Stacked Editable Action Cards
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (spec.actions.isEmpty()) {
                    ThemedCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_interaction_empty_actions),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                } else {
                    for (action in spec.actions) {
                        InteractionActionCard(
                            action = action,
                            primItems = primItems,
                            listSpacing = density.listSpacing,
                            host = host,
                            onUpdate = { updated ->
                                spec = spec.copy(
                                    actions = spec.actions.map { if (it.id == updated.id) updated else it },
                                )
                                activeBlueprint = null
                            },
                            onRemove = {
                                spec = spec.copy(actions = spec.actions.filterNot { it.id == action.id })
                                activeBlueprint = null
                            },
                        )
                    }
                }

                // Collapsed Accordion Row: Preview Generated LSL + Open in Editor
                InteractionLslPreviewCard(
                    generatedLsl = generatedLsl,
                    expanded = lslPreviewExpanded,
                    canOpenEditor = rlvaAllowsViewScript && (!deploying),
                    onToggleExpanded = { lslPreviewExpanded = !lslPreviewExpanded },
                    onOpenInEditor = {
                        val existing = existingScriptItem
                        if (existing != null && InteractionLslGenerator.generate(initialSpec) == generatedLsl) {
                            onDismiss()
                            onOpenInRawEditor(existing)
                        } else {
                            deployOrUpdate(openRawEditorAfter = true)
                        }
                    },
                )
            }
        }

        // 4. Sticky Bottom Action Bar
        ThemedHorizontalDivider()
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(cs.surfaceContainerLow)
                .padding(horizontal = horizontalPadding, vertical = density.listSpacing),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ThemedButton(
                onClick = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText(spec.scriptName, generatedLsl))
                    reportFeedback(copiedMsg, isError = false)
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("interaction_copy_lsl_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Copy,
                    contentDescription = null,
                    modifier = Modifier.padding(end = density.compactSpacing),
                )
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_interaction_copy_lsl),
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                enabled = !deploying,
                onClick = { deployOrUpdate(openRawEditorAfter = false) },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .weight(1.35f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("interaction_deploy_script_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.TeleportTakeoff,
                    contentDescription = null,
                    modifier = Modifier.padding(end = density.compactSpacing),
                )
                Text(
                    text = stringResource(
                        when {
                            deploying && existingScriptItem != null -> BuildStudioR.string.world_build_studio_interaction_updating
                            deploying -> BuildStudioR.string.world_build_studio_interaction_deploying
                            existingScriptItem != null -> BuildStudioR.string.world_build_studio_interaction_update_button
                            else -> BuildStudioR.string.world_build_studio_interaction_deploy_button
                        },
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun InteractionWhenCard(
    trigger: InteractionTrigger,
    access: InteractionAccess,
    listSpacing: Dp,
    host: ViewerHost?,
    onTriggerChange: (InteractionTrigger) -> Unit,
    onAccessChange: (InteractionAccess) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    var triggerMenuExpanded by remember { mutableStateOf(false) }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("interaction_when_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                Icon(
                    imageVector = interactionTriggerIcon(trigger.type),
                    contentDescription = null,
                    tint = cs.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = interactionTriggerTitle(trigger.type),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Box {
                    ThemedButton(
                        onClick = { triggerMenuExpanded = true },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("interaction_change_trigger_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_studio_interaction_change_trigger))
                    }
                    ThemedDropdownMenu(
                        expanded = triggerMenuExpanded,
                        onDismissRequest = { triggerMenuExpanded = false },
                    ) {
                        for (candidate in InteractionTriggerType.entries) {
                            ThemedDropdownMenuItem(
                                text = { Text(interactionTriggerTitle(candidate)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = interactionTriggerIcon(candidate),
                                        contentDescription = null,
                                        tint = cs.primary,
                                    )
                                },
                                onClick = {
                                    triggerMenuExpanded = false
                                    onTriggerChange(trigger.copy(type = candidate))
                                },
                                modifier = Modifier.testTag("interaction_trigger_option_${candidate.id}"),
                            )
                        }
                    }
                }
            }

            // Trigger-specific parameter controls
            when (trigger.type) {
                InteractionTriggerType.PROXIMITY_SENSOR -> {
                    val metersFormat = stringResource(BuildStudioR.string.world_build_studio_interaction_meters_format, "%1\$s")
                    val secondsFormat = stringResource(BuildStudioR.string.world_build_studio_interaction_seconds_format, "%1\$s")
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_sensor_range),
                        value = trigger.sensorRangeMeters.coerceIn(
                            InteractionLslGenerator.MIN_SENSOR_RANGE_M,
                            InteractionLslGenerator.MAX_SENSOR_RANGE_M,
                        ),
                        onValueChange = { onTriggerChange(trigger.copy(sensorRangeMeters = it.roundToInt().toFloat())) },
                        valueRange = InteractionLslGenerator.MIN_SENSOR_RANGE_M..InteractionLslGenerator.MAX_SENSOR_RANGE_M,
                        valueFormatter = { v ->
                            metersFormat.replace("%1\$s", LocaleFormatters.formatDecimal(v, decimals = 1))
                        },
                        modifier = Modifier.testTag("interaction_sensor_range_slider"),
                    )
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_sensor_interval),
                        value = trigger.sensorIntervalSeconds.coerceIn(
                            InteractionLslGenerator.MIN_SENSOR_INTERVAL_S,
                            InteractionLslGenerator.MAX_SENSOR_INTERVAL_S,
                        ),
                        onValueChange = { onTriggerChange(trigger.copy(sensorIntervalSeconds = it.roundToInt().toFloat())) },
                        valueRange = InteractionLslGenerator.MIN_SENSOR_INTERVAL_S..InteractionLslGenerator.MAX_SENSOR_INTERVAL_S,
                        valueFormatter = { v ->
                            secondsFormat.replace("%1\$s", LocaleFormatters.formatDecimal(v, decimals = 1))
                        },
                        modifier = Modifier.testTag("interaction_sensor_interval_slider"),
                    )
                }

                InteractionTriggerType.CHAT_LISTEN -> {
                    var listenChannelText by remember(trigger.listenChannel) {
                        mutableStateOf(trigger.listenChannel.toString())
                    }
                    ThemedTextField(
                        value = listenChannelText,
                        onValueChange = { raw ->
                            listenChannelText = raw
                            raw.trim().toIntOrNull()?.let { parsed ->
                                onTriggerChange(trigger.copy(listenChannel = parsed))
                            }
                        },
                        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_chat_channel)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("interaction_listen_channel_input"),
                    )
                    ThemedTextField(
                        value = trigger.listenPhrase,
                        onValueChange = { onTriggerChange(trigger.copy(listenPhrase = it)) },
                        label = { Text(stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_chat_phrase)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(host?.worldInput?.let { Modifier.worldTextInputFocus(it) } ?: Modifier)
                            .testTag("interaction_listen_phrase_input"),
                    )
                }

                InteractionTriggerType.TIMER -> {
                    val secondsFormat = stringResource(BuildStudioR.string.world_build_studio_interaction_seconds_format, "%1\$s")
                    ThemedLabeledSlider(
                        label = stringResource(BuildStudioR.string.world_build_studio_interaction_trigger_timer_interval),
                        value = trigger.timerIntervalSeconds.coerceIn(
                            InteractionLslGenerator.MIN_TIMER_INTERVAL_S,
                            120f,
                        ),
                        onValueChange = { onTriggerChange(trigger.copy(timerIntervalSeconds = it.roundToInt().toFloat())) },
                        valueRange = InteractionLslGenerator.MIN_TIMER_INTERVAL_S..120f,
                        valueFormatter = { v ->
                            secondsFormat.replace("%1\$s", LocaleFormatters.formatDecimal(v, decimals = 1))
                        },
                        modifier = Modifier.testTag("interaction_timer_interval_slider"),
                    )
                }

                InteractionTriggerType.TOUCH,
                InteractionTriggerType.COLLISION,
                InteractionTriggerType.ON_REZ,
                -> Unit
            }

            if (trigger.type.supportsActorAccessFilter) {
                Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing)) {
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_interaction_access_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedSurface(
                        containerColor = cs.surfaceContainerLow,
                        shape = look.badgeShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(look.densityTokens.microSpacing)
                                .selectableGroup()
                                .testTag("interaction_access_pills"),
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                        ) {
                            for (candidate in InteractionAccess.entries) {
                                val selected = access == candidate
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(look.badgeShape)
                                        .background(if (selected) cs.primaryContainer else cs.surfaceContainerLow)
                                        .themedAudioClickable(
                                            role = Role.RadioButton,
                                            shape = look.badgeShape,
                                        ) { onAccessChange(candidate) }
                                        .testTag("interaction_access_${candidate.id}"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = interactionAccessLabel(candidate),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractionLslPreviewCard(
    generatedLsl: String,
    expanded: Boolean,
    canOpenEditor: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenInEditor: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("interaction_lsl_preview_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            role = Role.Button,
                            shape = look.cardShape,
                            onClick = onToggleExpanded,
                        )
                        .testTag("interaction_lsl_preview_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = stringResource(BuildStudioR.string.world_build_studio_interaction_preview_lsl),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    enabled = canOpenEditor,
                    onClick = onOpenInEditor,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("interaction_open_in_editor_button"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_interaction_open_in_editor))
                }
            }
            if (expanded) {
                ThemedHorizontalDivider()
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(look.tileShape)
                        .background(cs.surfaceContainerLowest)
                        .horizontalScroll(rememberScrollState())
                        .padding(look.densityTokens.listSpacing),
                ) {
                    Text(
                        text = generatedLsl,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("interaction_lsl_preview_code"),
                    )
                }
            }
        }
    }
}
