package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.GestureEngine
import app.linkpoint.core.tools.GestureStep
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun GestureStepEditorDialog(
    request: GestureStepEditorRequest,
    inventoryItems: List<InventoryItem>,
    animationItems: List<InventoryItem>?,
    soundItems: List<InventoryItem>?,
    isCrawling: Boolean,
    animationPickerLoadState: AssetPickerLoadState,
    soundPickerLoadState: AssetPickerLoadState,
    onReloadAnimations: (() -> Unit)?,
    onReloadSounds: (() -> Unit)?,
    textFieldModifier: () -> Modifier,
    onConfirm: (GestureStep) -> Unit,
    onDismiss: () -> Unit,
    filterDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    val isEditing = request.editIndex != null
    val confirmStepLabel = if (isEditing) {
        stringResource(FeatureInventoryR.string.world_gesture_editor_step_action_update)
    } else {
        stringResource(FeatureInventoryR.string.world_gesture_editor_step_action_add)
    }

    when (request.kind) {
        GestureStepKind.ANIMATION -> {
            val existing = request.initialStep as? GestureStep.Animation
            var stopAnim by remember(request) { mutableStateOf(existing?.stop ?: false) }
            GestureAssetStepEditorDialog(
                request = request,
                assetType = InventoryActionLogic.ASSET_ANIMATION,
                sourceItems = animationItems ?: inventoryItems,
                initialName = existing?.name.orEmpty(),
                initialAssetId = existing?.assetId,
                isCrawling = isCrawling,
                title = if (isEditing) {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_anim_dialog_edit)
                } else {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_anim_dialog_add)
                },
                dialogTestTag = "gesture_step_animation_dialog",
                confirmStepLabel = confirmStepLabel,
                searchLabel = stringResource(FeatureInventoryR.string.world_gesture_editor_anim_search_label),
                emptyMessage = stringResource(FeatureInventoryR.string.world_gesture_editor_anim_empty),
                pickerLoadState = animationPickerLoadState,
                onReload = onReloadAnimations,
                textFieldModifier = textFieldModifier,
                filterDispatcher = filterDispatcher,
                buildStep = { name, assetId ->
                    GestureStep.Animation(
                        name = name,
                        assetId = assetId,
                        stop = stopAnim,
                    )
                },
                onConfirm = onConfirm,
                onDismiss = onDismiss,
                headerContent = {
                    ThemedSwitchRow(
                        title = stringResource(FeatureInventoryR.string.world_gesture_editor_anim_stop_title),
                        summary = stringResource(FeatureInventoryR.string.world_gesture_editor_anim_stop_summary),
                        checked = stopAnim,
                        onCheckedChange = { stopAnim = it },
                        modifier = Modifier.testTag("gesture_step_anim_stop_switch"),
                    )
                },
            )
        }

        GestureStepKind.SOUND -> {
            val existing = request.initialStep as? GestureStep.Sound
            GestureAssetStepEditorDialog(
                request = request,
                assetType = InventoryActionLogic.ASSET_SOUND,
                sourceItems = soundItems ?: inventoryItems,
                initialName = existing?.name.orEmpty(),
                initialAssetId = existing?.assetId,
                isCrawling = isCrawling,
                title = if (isEditing) {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_sound_dialog_edit)
                } else {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_sound_dialog_add)
                },
                dialogTestTag = "gesture_step_sound_dialog",
                confirmStepLabel = confirmStepLabel,
                searchLabel = stringResource(FeatureInventoryR.string.world_gesture_editor_sound_search_label),
                emptyMessage = stringResource(FeatureInventoryR.string.world_gesture_editor_sound_empty),
                pickerLoadState = soundPickerLoadState,
                onReload = onReloadSounds,
                textFieldModifier = textFieldModifier,
                filterDispatcher = filterDispatcher,
                buildStep = { name, assetId ->
                    GestureStep.Sound(
                        name = name,
                        assetId = assetId,
                    )
                },
                onConfirm = onConfirm,
                onDismiss = onDismiss,
            )
        }

        GestureStepKind.CHAT -> {
            val existing = request.initialStep as? GestureStep.Chat
            var chatText by remember(request) { mutableStateOf(existing?.text.orEmpty()) }
            val sanitized = GestureEngine.sanitizeSingleLine(chatText)
            ThemedDialog(
                title = if (isEditing) {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_chat_dialog_edit)
                } else {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_chat_dialog_add)
                },
                onDismissRequest = onDismiss,
                modifier = Modifier.testTag("gesture_step_chat_dialog"),
                confirmButton = {
                    ThemedButton(
                        enabled = sanitized.isNotEmpty(),
                        onClick = { onConfirm(GestureStep.Chat(sanitized)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("gesture_step_confirm_button"),
                    ) {
                        Text(confirmStepLabel)
                    }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_cancel", "Cancel")))
                    }
                },
            ) {
                ThemedTextField(
                    value = chatText,
                    onValueChange = { chatText = it },
                    label = { Text(stringResource(FeatureInventoryR.string.world_gesture_editor_chat_message_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(textFieldModifier())
                        .testTag("gesture_step_chat_input"),
                )
            }
        }

        GestureStepKind.WAIT -> {
            val existing = request.initialStep as? GestureStep.Wait
            var waitForTime by remember(request) { mutableStateOf(existing?.waitForTime ?: true) }
            var waitForAnimations by remember(request) { mutableStateOf(existing?.waitForAnimations ?: false) }
            val activeLocale = LocalConfiguration.current.locales.get(0)
                ?: LocaleFormatters.defaultLocale()
            var secondsText by remember(request) {
                mutableStateOf(
                    if (existing != null) {
                        LocaleFormatters.formatTrimmedDecimal(
                            value = existing.waitSeconds.coerceIn(0f, GestureEditorLogic.MAX_WAIT_SECONDS).toDouble(),
                            maxDecimals = 1,
                            locale = activeLocale,
                        )
                    } else {
                        LocaleFormatters.formatDecimal(1f, decimals = 1, locale = activeLocale)
                    },
                )
            }
            val waitValidation = GestureEditorLogic.validateWaitSeconds(secondsText, locale = activeLocale)
            val canConfirm = (waitForTime || waitForAnimations) && (!waitForTime || waitValidation.isValid)
            ThemedDialog(
                title = if (isEditing) {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_wait_dialog_edit)
                } else {
                    stringResource(FeatureInventoryR.string.world_gesture_editor_wait_dialog_add)
                },
                onDismissRequest = onDismiss,
                modifier = Modifier.testTag("gesture_step_wait_dialog"),
                confirmButton = {
                    ThemedButton(
                        enabled = canConfirm,
                        onClick = {
                            val secs = if (waitForTime) {
                                waitValidation.seconds ?: return@ThemedButton
                            } else {
                                0f
                            }
                            onConfirm(
                                GestureStep.Wait(
                                    waitSeconds = secs,
                                    waitForAnimations = waitForAnimations,
                                    waitForTime = waitForTime,
                                ),
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("gesture_step_confirm_button"),
                    ) {
                        Text(confirmStepLabel)
                    }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = onDismiss,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_cancel", "Cancel")))
                    }
                },
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ThemedSwitchRow(
                        title = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_time_title),
                        summary = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_time_summary),
                        checked = waitForTime,
                        onCheckedChange = { waitForTime = it },
                        modifier = Modifier.testTag("gesture_step_wait_time_switch"),
                    )
                    if (waitForTime) {
                        ThemedTextField(
                            value = secondsText,
                            onValueChange = { secondsText = it },
                            label = { Text(stringResource(FeatureInventoryR.string.world_gesture_editor_wait_seconds_label)) },
                            errorMessage = waitValidation.error?.let {
                                pluralStringResource(
                                    it.messageRes,
                                    GestureEditorLogic.MAX_WAIT_SECONDS.toInt(),
                                    GestureEditorLogic.MAX_WAIT_SECONDS.toInt(),
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(textFieldModifier())
                                .testTag("gesture_step_wait_seconds_input"),
                        )
                    }
                    ThemedSwitchRow(
                        title = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_anim_title),
                        summary = stringResource(FeatureInventoryR.string.world_gesture_editor_wait_anim_summary),
                        checked = waitForAnimations,
                        onCheckedChange = { waitForAnimations = it },
                        modifier = Modifier.testTag("gesture_step_wait_anim_switch"),
                    )
                }
            }
        }
    }
}

@Composable
private fun GestureAssetStepEditorDialog(
    request: GestureStepEditorRequest,
    assetType: Int,
    sourceItems: List<InventoryItem>,
    initialName: String,
    initialAssetId: UUID?,
    isCrawling: Boolean,
    title: String,
    dialogTestTag: String,
    confirmStepLabel: String,
    searchLabel: String,
    emptyMessage: String,
    pickerLoadState: AssetPickerLoadState,
    onReload: (() -> Unit)?,
    textFieldModifier: () -> Modifier,
    filterDispatcher: CoroutineDispatcher,
    buildStep: (name: String, assetId: UUID) -> GestureStep,
    onConfirm: (GestureStep) -> Unit,
    onDismiss: () -> Unit,
    headerContent: (@Composable () -> Unit)? = null,
) {
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    var selectedName by remember(request) { mutableStateOf(initialName) }
    var selectedAssetId by remember(request) { mutableStateOf(initialAssetId) }
    var searchQuery by remember(request) { mutableStateOf("") }
    var candidates by remember(request) { mutableStateOf<List<InventoryItem>>(emptyList()) }
    var hasFilteredCandidates by remember(request) { mutableStateOf(false) }
    var lastAsyncQuery by remember(request) { mutableStateOf(searchQuery) }

    LaunchedEffect(request, assetType, sourceItems, searchQuery, isCrawling, activeLocaleTags, activeLocale) {
        val queryChanged = searchQuery != lastAsyncQuery
        lastAsyncQuery = searchQuery
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = isCrawling,
            hasPreviousResult = hasFilteredCandidates,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        val filtered = GestureEditorLogic.filterPickerItemsOffMainThread(
            items = sourceItems,
            assetType = assetType,
            query = searchQuery,
            dispatcher = filterDispatcher,
            locale = activeLocale,
        )
        withContext(Dispatchers.Main.immediate) {
            candidates = filtered
            hasFilteredCandidates = true
        }
    }

    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(dialogTestTag),
        confirmButton = {
            ThemedButton(
                enabled = selectedAssetId != null && selectedAssetId != Messages.NULL_UUID,
                onClick = {
                    val assetId = selectedAssetId ?: return@ThemedButton
                    onConfirm(
                        buildStep(
                            selectedName.ifBlank { assetId.toString().take(8) },
                            assetId,
                        ),
                    )
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gesture_step_confirm_button"),
            ) {
                Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.microSpacing))
                Text(confirmStepLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("gesture_step_cancel_button"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_cancel", "Cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            headerContent?.invoke()
            if (selectedAssetId != null) {
                Text(
                    text = stringResource(
                        FeatureInventoryR.string.world_gesture_editor_step_selected,
                        selectedName.ifBlank { selectedAssetId.toString() },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("gesture_step_selected_asset"),
                )
            }
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(searchLabel) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("gesture_step_picker_search_clear"),
                        ) {
                            Icon(
                                LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_picker_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(textFieldModifier())
                    .testTag("gesture_step_picker_search"),
            )
            InventoryAssetPickerList(
                items = candidates,
                selectedAssetId = selectedAssetId,
                emptyMessage = emptyMessage,
                // Candidates start empty and only fill when the first off-main-thread
                // filter lands; until then this is loading, not an empty inventory.
                // Showing the empty state (with Reload) here misleads residents who
                // open the picker before inventory projection/filtering completes.
                loadState = pickerLoadState.copy(
                    loading = pickerLoadState.loading || !hasFilteredCandidates,
                ),
                hasSearchQuery = searchQuery.isNotBlank(),
                onReload = onReload,
                onSelect = { item ->
                    selectedName = item.name
                    selectedAssetId = item.assetId
                },
            )
        }
    }
}

@Composable
private fun InventoryAssetPickerList(
    items: List<InventoryItem>,
    selectedAssetId: UUID?,
    emptyMessage: String,
    loadState: AssetPickerLoadState = AssetPickerLoadState(),
    hasSearchQuery: Boolean = false,
    onReload: (() -> Unit)? = null,
    onSelect: (InventoryItem) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        loadState.error?.let { err ->
            LinkpointInlineStatusBanner(
                feedback = AsyncActionFeedback.Error(err),
                onRetry = onReload,
                retryLabel = stringResource(FeatureInventoryR.string.world_gesture_editor_action_reload),
                testTag = "gesture_step_picker_error",
            )
        }
        when {
            loadState.loading && items.isEmpty() -> {
                LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    label = stringResource(FeatureInventoryR.string.world_gesture_editor_picker_loading),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("gesture_step_picker_loading"),
                )
            }

            items.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointLook.current.densityTokens.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = if (hasSearchQuery) {
                            stringResource(FeatureInventoryR.string.world_gesture_editor_picker_no_matches)
                        } else {
                            emptyMessage
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("gesture_step_picker_empty"),
                    )
                    if (onReload != null && loadState.error == null) {
                        ThemedButton(
                            onClick = onReload,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("gesture_step_picker_reload"),
                        ) {
                            Icon(LinkpointIcons.Action.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.microSpacing))
                            Text(stringResource(FeatureInventoryR.string.world_gesture_editor_action_reload))
                        }
                    }
                }
            }

            else -> {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    items.forEach { item ->
                        val selected = item.assetId == selectedAssetId
                        ThemedSurface(
                            onClick = { onSelect(item) },
                            selected = selected,
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = if (selected) cs.primaryContainer else null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { role = Role.Button }
                                .testTag("gesture_step_picker_item_${item.id}"),
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                            ) {
                                Text(
                                    text = item.name.ifBlank { stringResource(FeatureInventoryR.string.world_gesture_editor_step_unnamed_asset) },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (selected) contentCs.onPrimaryContainer else contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (item.description.isNotBlank()) {
                                    Text(
                                        text = item.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (selected) contentCs.onPrimaryContainer else contentCs.onSurfaceVariant,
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
fun GestureEditorMetadataFields(
    isCreate: Boolean,
    name: String,
    onNameChange: (String) -> Unit,
    description: String,
    onDescriptionChange: (String) -> Unit,
    trigger: String,
    onTriggerChange: (String) -> Unit,
    replaceWith: String,
    onReplaceWithChange: (String) -> Unit,
    shortcutKey: Int,
    shortcutMask: Int,
    hotkeyConflicts: List<GestureHotkeyConflict>,
    onSelectKey: (Int) -> Unit,
    onSelectMask: (Int) -> Unit,
    onClearShortcut: () -> Unit,
    active: Boolean,
    onActiveChange: (Boolean) -> Unit,
    enabled: Boolean,
    textFieldModifier: () -> Modifier,
) {
    if (isCreate) {
        ThemedTextField(
            value = name,
            onValueChange = onNameChange,
            label = { Text(stringResource(FeatureInventoryR.string.world_gesture_editor_field_name)) },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .then(textFieldModifier())
                .testTag("gesture_editor_name_input"),
        )
    }

    ThemedTextField(
        value = description,
        onValueChange = onDescriptionChange,
        label = { Text(stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_field_description", "Description"))) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .then(textFieldModifier())
            .testTag("gesture_editor_description_input"),
    )

    ThemedTextField(
        value = trigger,
        onValueChange = onTriggerChange,
        label = { Text(stringResource(FeatureInventoryR.string.world_gesture_editor_field_trigger)) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .then(textFieldModifier())
            .testTag("gesture_editor_trigger_input"),
    )

    ThemedTextField(
        value = replaceWith,
        onValueChange = onReplaceWithChange,
        label = { Text(stringResource(FeatureInventoryR.string.world_gesture_editor_field_replace_with)) },
        singleLine = true,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .then(textFieldModifier())
            .testTag("gesture_editor_replace_input"),
    )

    GestureShortcutControls(
        shortcutKey = shortcutKey,
        shortcutMask = shortcutMask,
        enabled = enabled,
        conflicts = hotkeyConflicts,
        onSelectKey = onSelectKey,
        onSelectMask = onSelectMask,
        onClear = onClearShortcut,
    )

    ThemedSwitchRow(
        title = stringResource(FeatureInventoryR.string.world_gesture_editor_active_title),
        summary = stringResource(FeatureInventoryR.string.world_gesture_editor_active_summary),
        checked = active,
        onCheckedChange = onActiveChange,
        enabled = enabled,
        modifier = Modifier.testTag("gesture_editor_active_switch"),
    )
}

@Composable
private fun GestureShortcutControls(
    shortcutKey: Int,
    shortcutMask: Int,
    enabled: Boolean,
    conflicts: List<GestureHotkeyConflict>,
    onSelectKey: (Int) -> Unit,
    onSelectMask: (Int) -> Unit,
    onClear: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val noneLabel = stringResource(FeatureInventoryR.string.world_gesture_editor_shortcut_none)
    var keyMenuExpanded by remember { mutableStateOf(false) }
    var modMenuExpanded by remember { mutableStateOf(false) }

    val keyDisplayValue = when {
        shortcutKey == GestureEngine.KEY_NONE -> noneLabel

        else -> GestureEngine.slKeyLabel(shortcutKey)
            ?: stringResource(FeatureInventoryR.string.world_gesture_editor_shortcut_legacy_key, shortcutKey)
    }
    val modDisplayValue = GestureEditorLogic.formatModifierLabel(shortcutMask) ?: noneLabel
    val modifierEnabled = enabled && GestureEngine.isSupportedHotkeyKey(shortcutKey)
    val hotkeyLabel = GestureEngine.formatHotkeyLabel(shortcutKey, shortcutMask)

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
    ) {
        Text(
            text = stringResource(FeatureInventoryR.string.world_gesture_editor_field_shortcut),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        val hotkeySpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        ThemedFlowActionRow(
            horizontalSpacing = hotkeySpacing,
            verticalSpacing = hotkeySpacing,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                ThemedButton(
                    enabled = enabled,
                    onClick = { keyMenuExpanded = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_hotkey_key"),
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.world_gesture_editor_shortcut_key_label, keyDisplayValue),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = LinkpointIcons.Nav.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
                ThemedDropdownMenu(
                    expanded = keyMenuExpanded,
                    onDismissRequest = { keyMenuExpanded = false },
                ) {
                    ThemedDropdownMenuItem(
                        text = { Text(noneLabel) },
                        selected = shortcutKey == GestureEngine.KEY_NONE,
                        onClick = {
                            onSelectKey(GestureEngine.KEY_NONE)
                            keyMenuExpanded = false
                        },
                        modifier = Modifier.testTag("gesture_editor_hotkey_key_none"),
                    )
                    for (slKey in GestureEngine.SUPPORTED_HOTKEY_KEYS) {
                        val label = GestureEngine.slKeyLabel(slKey) ?: continue
                        ThemedDropdownMenuItem(
                            text = { Text(label) },
                            selected = shortcutKey == slKey,
                            onClick = {
                                onSelectKey(slKey)
                                keyMenuExpanded = false
                            },
                            modifier = Modifier.testTag("gesture_editor_hotkey_key_f${slKey - GestureEngine.KEY_F2 + 2}"),
                        )
                    }
                }
            }

            Box {
                ThemedButton(
                    enabled = modifierEnabled,
                    onClick = { modMenuExpanded = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("gesture_editor_hotkey_modifier"),
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.world_gesture_editor_shortcut_modifier_label, modDisplayValue),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.width(2.dp))
                    Icon(
                        imageVector = LinkpointIcons.Nav.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
                ThemedDropdownMenu(
                    expanded = modMenuExpanded,
                    onDismissRequest = { modMenuExpanded = false },
                ) {
                    val normalizedMask = GestureEngine.normalizeSlMask(shortcutMask)
                    val modifierOptions = listOf(
                        Triple(GestureEngine.MASK_NONE, noneLabel, "none"),
                        Triple(GestureEngine.MASK_CONTROL, "Ctrl", "ctrl"),
                        Triple(GestureEngine.MASK_SHIFT, "Shift", "shift"),
                        Triple(GestureEngine.MASK_ALT, "Alt", "alt"),
                    )
                    for ((maskValue, label, tagSuffix) in modifierOptions) {
                        ThemedDropdownMenuItem(
                            text = { Text(label) },
                            selected = normalizedMask == maskValue,
                            onClick = {
                                onSelectMask(maskValue)
                                modMenuExpanded = false
                            },
                            modifier = Modifier.testTag("gesture_editor_hotkey_mod_$tagSuffix"),
                        )
                    }
                }
            }

            if (shortcutKey != GestureEngine.KEY_NONE) {
                ThemedIconButton(
                    enabled = enabled,
                    onClick = onClear,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("gesture_editor_hotkey_clear"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(FeatureInventoryR.string.world_gesture_editor_shortcut_clear_cd),
                    )
                }
            }
        }

        if (conflicts.isNotEmpty() && hotkeyLabel != null) {
            val warningColors = cs.opaqueContainerColors(ContainerTone.SECONDARY)
            // guardrail-allow-unforwarded-enabled: informational hotkey conflict warning banner
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = warningColors.container,
                contentColor = warningColors.content,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
                    .testTag("gesture_editor_hotkey_conflict"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Warning,
                        contentDescription = null,
                        tint = warningColors.content,
                        modifier = Modifier.size(18.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                        for (conflict in conflicts) {
                            val message = when (conflict) {
                                is GestureHotkeyConflict.ActiveGestureConflict -> {
                                    val otherName = conflict.gesture.name
                                        .ifBlank { conflict.gesture.trigger }
                                        .ifBlank { stringResource(FeatureInventoryR.string.world_gesture_editor_gesture_fallback_title) }
                                    stringResource(
                                        FeatureInventoryR.string.world_gesture_editor_shortcut_conflict_gesture,
                                        hotkeyLabel,
                                        otherName,
                                    )
                                }

                                is GestureHotkeyConflict.WorldActionConflict -> {
                                    stringResource(
                                        FeatureInventoryR.string.world_gesture_editor_shortcut_conflict_world_action,
                                        hotkeyLabel,
                                        stringResource(conflict.action.labelRes),
                                    )
                                }
                            }
                            Text(
                                text = message,
                                style = MaterialTheme.typography.bodySmall,
                                color = warningColors.content,
                            )
                        }
                    }
                }
            }
        }
    }
}
