package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveAdaptiveEditorLineBounds
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Create or Edit an Inventory Notecard using `CreateInventoryItem` + two-step
 * `UpdateNotecardAgentInventory` capability upload.
 */
@Composable
fun NotecardEditorDialog(
    host: ViewerHost,
    mode: NotecardEditMode,
    onSaved: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostWindowHeightDp = rememberWindowHeightDp()
    val hostImeVisible = rememberImeVisible()
    val effectiveFontScale = currentEffectiveFontScale()
    val isCreate = mode is NotecardEditMode.Create
    val isTaskEdit = mode is NotecardEditMode.EditTask
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val defaultNewTitle = stringResource(FeatureInventoryR.string.commerce_notecard_new_title)
    val saveFailedFallback = stringResource(FeatureInventoryR.string.commerce_notecard_save_failed)
    val disconnectedNotice = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_simulator_notice"))
    val editorKey = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> "create:${mode.folderId}"
            is NotecardEditMode.Edit -> "edit:${mode.item.id}"
            is NotecardEditMode.EditTask -> "edit_task:${mode.taskId}:${mode.item.itemId}"
        }
    }
    val initialBody = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> ""

            is NotecardEditMode.Edit -> NotecardParser.encodeBodyForEditing(
                bodyText = mode.initialText,
                embeddedItems = mode.embeddedItems,
            )

            is NotecardEditMode.EditTask -> NotecardParser.encodeBodyForEditing(
                bodyText = mode.initialText,
                embeddedItems = mode.embeddedItems,
            )
        }
    }
    val initialAttachments = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> emptyList()
            is NotecardEditMode.Edit -> mode.embeddedItems
            is NotecardEditMode.EditTask -> mode.embeddedItems
        }
    }
    var title by rememberSaveable(editorKey) {
        mutableStateOf(
            when (mode) {
                is NotecardEditMode.Create -> defaultNewTitle
                is NotecardEditMode.Edit -> mode.item.name
                is NotecardEditMode.EditTask -> mode.item.name
            },
        )
    }
    var body by rememberSaveable(editorKey) { mutableStateOf(initialBody) }
    var attachments by rememberSaveable(editorKey, stateSaver = NotecardEmbeddedItemListSaver) {
        mutableStateOf(initialAttachments)
    }
    var attachmentsModified by rememberSaveable(editorKey) { mutableStateOf(false) }
    var showAttachPicker by rememberSaveable(editorKey) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by rememberSaveable(editorKey) { mutableStateOf(false) }

    // Persistent draft (account-scoped store; title/body only, embedded-item
    // blocks are never persisted): restore once on open, debounce-save
    // meaningful edits, flush on dispose, clear on save/discard below.
    val draftKey = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> NotecardDraftKey.Create(mode.folderId)
            is NotecardEditMode.Edit -> NotecardDraftKey.Edit(mode.item.id)
            is NotecardEditMode.EditTask -> NotecardDraftKey.EditTask(mode.taskId, mode.item.itemId)
        }
    }
    val draftAccountKey = remember(editorKey) { host.activeAccountKey() }
    val initialTitle = remember(editorKey) {
        when (mode) {
            is NotecardEditMode.Create -> defaultNewTitle
            is NotecardEditMode.Edit -> mode.item.name
            is NotecardEditMode.EditTask -> mode.item.name
        }
    }
    var draftRestored by remember(editorKey) { mutableStateOf(false) }
    var draftCleared by remember(editorKey) { mutableStateOf(false) }
    fun persistDraft(draftTitle: String, draftBody: String) {
        val draft = NotecardDraft(draftKey, draftTitle, draftBody, System.currentTimeMillis())
        if (draft.hasMeaningfulChanges(isCreate, defaultNewTitle, initialBody)) {
            val _ = host.notecardDraftStore.save(draftAccountKey, draftKey, draft)
        } else {
            val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
        }
    }
    val latestTitle by rememberUpdatedState(title)
    val latestBody by rememberUpdatedState(body)
    LaunchedEffect(editorKey) {
        val draft = withContext(NotecardDraftIo.dispatcher) {
            host.notecardDraftStore.load(draftAccountKey, draftKey)
        }
        if (draft != null &&
            draft.hasMeaningfulChanges(isCreate, defaultNewTitle, initialBody) &&
            latestTitle == initialTitle && latestBody == initialBody
        ) {
            if (isCreate) title = draft.title
            body = draft.bodyText
        }
        draftRestored = true
    }
    LaunchedEffect(editorKey, title, body, draftRestored, draftCleared) {
        if (!draftRestored || draftCleared) return@LaunchedEffect
        delay(NOTECARD_DRAFT_SAVE_DEBOUNCE_MS)
        withContext(NotecardDraftIo.dispatcher) { persistDraft(title, body) }
    }
    DisposableEffect(editorKey) {
        onDispose {
            if (draftRestored && !draftCleared) {
                val flushTitle = title
                val flushBody = body
                host.scope.launch(NotecardDraftIo.dispatcher) {
                    persistDraft(flushTitle, flushBody)
                }
            }
        }
    }

    val attachmentsChanged = remember(attachments, initialAttachments, attachmentsModified) {
        attachmentsModified || attachments != initialAttachments
    }
    val byteCount = remember(mode, body, attachments, attachmentsChanged) {
        val payloadText = NotecardEditorLogic.resolveWireBody(
            mode = mode,
            editedBody = body,
            attachments = attachments,
            attachmentsChanged = attachmentsChanged,
        )
        NotecardParser.utf8ByteCount(payloadText)
    }
    val isOverLimit = byteCount > NotecardParser.MAX_NOTECARD_BODY_BYTES
    val isDirty = isCreate || body != initialBody || attachmentsChanged
    val hasUnsavedEdits = NotecardEditorLogic.hasUnsavedEdits(
        mode = mode,
        title = title,
        body = body,
        attachmentsChanged = attachmentsChanged,
        defaultTitle = defaultNewTitle,
    )
    val canSave = InventoryActionLogic.canSaveNotecard(
        isCreate = isCreate,
        title = title,
        body = body,
        initialBody = initialBody,
        saving = saving,
        attachmentsChanged = attachmentsChanged,
        byteCount = byteCount,
        maxBytes = NotecardParser.MAX_NOTECARD_BODY_BYTES,
        isConnected = isConnected,
    )
    val dismissAction = NotecardEditorLogic.dismissAction(saving = saving, hasUnsavedEdits = hasUnsavedEdits)
    val requestDismiss = {
        when (dismissAction) {
            NotecardEditorDismissAction.BLOCK -> Unit
            NotecardEditorDismissAction.CONFIRM_DISCARD -> showDiscardConfirm = true
            NotecardEditorDismissAction.DISMISS -> onDismiss()
        }
    }

    ThemedDialog(
        title = when (mode) {
            is NotecardEditMode.Create -> defaultNewTitle
            is NotecardEditMode.Edit -> stringResource(ViewerResourceBridge.stringResByName("commerce_notecard_edit_title"), mode.item.name)
            is NotecardEditMode.EditTask -> stringResource(ViewerResourceBridge.stringResByName("commerce_notecard_edit_title"), mode.item.name)
        },
        onDismissRequest = requestDismiss,
        canDismiss = dismissAction == NotecardEditorDismissAction.DISMISS,
        onDismissBlocked = {
            if (dismissAction == NotecardEditorDismissAction.CONFIRM_DISCARD) {
                showDiscardConfirm = true
            }
        },
        modifier = Modifier.testTag("notecard_editor_dialog"),
        confirmButton = {
            ThemedButton(
                enabled = canSave,
                onClick = {
                    if (!host.session.isConnected()) {
                        error = disconnectedNotice
                        return@ThemedButton
                    }
                    if (byteCount > NotecardParser.MAX_NOTECARD_BODY_BYTES) {
                        val excessBytes = byteCount - NotecardParser.MAX_NOTECARD_BODY_BYTES
                        error = context.resources.getQuantityString(
                            FeatureInventoryR.plurals.commerce_notecard_body_too_large,
                            excessBytes,
                            NotecardParser.MAX_NOTECARD_BODY_BYTES,
                            excessBytes,
                        )
                        return@ThemedButton
                    }
                    scope.launch {
                        saving = true
                        error = null
                        try {
                            when (mode) {
                                is NotecardEditMode.Create -> {
                                    val wireBody = NotecardEditorLogic.resolveWireBody(
                                        mode = mode,
                                        editedBody = body,
                                        attachments = attachments,
                                        attachmentsChanged = attachmentsChanged,
                                    )
                                    val serializedBlock = if (attachments.isNotEmpty()) {
                                        NotecardParser.serializeEmbeddedItems(attachments)
                                    } else {
                                        null
                                    }
                                    val _ = host.session.createNotecardAsync(
                                        folderId = mode.folderId,
                                        name = title.trim(),
                                        bodyText = wireBody,
                                        embeddedItemsBlock = serializedBlock,
                                    )
                                    draftCleared = true
                                    withContext(NotecardDraftIo.dispatcher) {
                                        val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                                    }
                                    onSaved(wireBody)
                                }

                                is NotecardEditMode.Edit -> {
                                    val restoredBody = NotecardEditorLogic.resolveWireBody(
                                        mode = mode,
                                        editedBody = body,
                                        attachments = attachments,
                                        attachmentsChanged = attachmentsChanged,
                                    )
                                    val blockToSave = if (!attachmentsChanged && mode.embeddedItemsBlock != null) {
                                        mode.embeddedItemsBlock
                                    } else {
                                        NotecardParser.serializeEmbeddedItems(attachments)
                                    }
                                    val _ = host.session.saveNotecardText(
                                        item = mode.item,
                                        plainText = restoredBody,
                                        embeddedItemsBlock = blockToSave,
                                        preserveExistingEmbeddedItems = false,
                                    )
                                    draftCleared = true
                                    withContext(NotecardDraftIo.dispatcher) {
                                        val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                                    }
                                    onSaved(restoredBody)
                                }

                                is NotecardEditMode.EditTask -> {
                                    val restoredBody = NotecardEditorLogic.resolveWireBody(
                                        mode = mode,
                                        editedBody = body,
                                        attachments = attachments,
                                        attachmentsChanged = false,
                                    )
                                    val needsPreserveFetch = mode.embeddedItemsBlock == null &&
                                        (mode.embeddedItemCount > 0 || mode.embeddedItems.isNotEmpty())
                                    val _ = host.session.saveTaskNotecard(
                                        taskId = mode.taskId,
                                        itemId = mode.item.itemId,
                                        plainText = restoredBody,
                                        embeddedItemsBlock = mode.embeddedItemsBlock,
                                        preserveExistingEmbeddedItems = needsPreserveFetch,
                                        ownerId = mode.item.ownerId,
                                        assetId = mode.item.assetId,
                                    )
                                    draftCleared = true
                                    withContext(NotecardDraftIo.dispatcher) {
                                        val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                                    }
                                    onSaved(restoredBody)
                                }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = if (e is IllegalStateException && !host.session.rlva.canViewNote()) {
                                context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewnote_restricted"))
                            } else {
                                e.toUserFacingError(context, fallbackMessage = saveFailedFallback)
                            }
                        } finally {
                            saving = false
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("notecard_editor_save_button"),
            ) {
                if (saving) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        size = 16.dp,
                        label = stringResource(FeatureInventoryR.string.commerce_notecard_saving_label),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(FeatureInventoryR.string.commerce_inventory_shopping_too_saving))
                } else {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(
                            if (isCreate) FeatureInventoryR.string.commerce_notecard_create_action else ViewerResourceBridge.stringResByName("commerce_notecard_save_action"),
                        ),
                    )
                }
            }
        },
        dismissButton = {
            ThemedButton(
                enabled = !saving,
                onClick = requestDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("commerce_grid_search_cancel")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(
                    testTag = "notecard_editor_reconnecting_banner",
                )
            }
            if (isCreate) {
                ThemedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(FeatureInventoryR.string.commerce_inventory_shopping_too_notecard_title)) },
                    singleLine = true,
                    enabled = !saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("notecard_editor_title_input"),
                )
            }
            if (!isTaskEdit || attachments.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("notecard_editor_attachments_section"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedSectionTitle(
                            title = stringResource(ViewerResourceBridge.stringResByName("notecard_embedded_items_header"), attachments.size),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("notecard_editor_attachments_header"),
                        )
                        if (!isTaskEdit) {
                            ThemedButton(
                                onClick = { showAttachPicker = true },
                                enabled = !saving,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("notecard_editor_attach_button"),
                            ) {
                                Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(FeatureInventoryR.string.notecard_editor_attach_item))
                            }
                        }
                    }
                    if (attachments.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                        ) {
                            attachments.forEachIndexed { index, embedded ->
                                ThemedCard(
                                    contentPadding = PaddingValues(
                                        horizontal = resolveThemedCardHorizontalPadding(
                                            look = LocalLinkpointLook.current,
                                            defaultHorizontal = LocalLinkpointDensity.current.listSpacing,
                                        ),
                                        vertical = 6.dp,
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("notecard_editor_attachment_row_$index"),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = NotecardReaderLogic.iconForAssetType(embedded.assetType),
                                            contentDescription = null,
                                            tint = contentCs.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                        ) {
                                            Text(
                                                text = embedded.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = contentCs.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = stringResource(NotecardReaderLogic.typeLabelResForAssetType(embedded.assetType)),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = contentCs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        if (!isTaskEdit) {
                                            ThemedButton(
                                                onClick = {
                                                    val wireBody = NotecardEditorLogic.resolveWireBody(
                                                        mode = mode,
                                                        editedBody = body,
                                                        attachments = attachments,
                                                        attachmentsChanged = attachmentsChanged,
                                                    )
                                                    val (updatedWireBody, updatedItems) = NotecardParser.removeEmbeddedItem(
                                                        bodyText = wireBody,
                                                        embeddedItems = attachments,
                                                        removeIndex = index,
                                                    )
                                                    body = NotecardParser.encodeBodyForEditing(updatedWireBody, updatedItems)
                                                    attachments = updatedItems
                                                    attachmentsModified = true
                                                },
                                                enabled = !saving,
                                                variant = ThemedButtonVariant.TEXT,
                                                modifier = Modifier
                                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                    .testTag("notecard_editor_remove_attachment_$index"),
                                            ) {
                                                Text(stringResource(FeatureInventoryR.string.notecard_editor_remove_item))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val editorLineBounds = resolveAdaptiveEditorLineBounds(
                windowHeightDp = hostWindowHeightDp,
                isImeVisible = hostImeVisible || rememberImeVisible(),
                effectiveFontScale = effectiveFontScale,
            )
            ThemedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("commerce_inventory_shopping_too_notecard_body_utf_8"))) },
                minLines = editorLineBounds.minLines,
                maxLines = editorLineBounds.maxLines,
                enabled = !saving,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("notecard_editor_body_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pluralStringResource(
                        ViewerResourceBridge.pluralResByName("commerce_inventory_shopping_too_bytes_utf_8"),
                        NotecardParser.MAX_NOTECARD_BODY_BYTES,
                        byteCount,
                        NotecardParser.MAX_NOTECARD_BODY_BYTES,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOverLimit) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("notecard_editor_size_counter"),
                )
                if (isDirty) {
                    Text(
                        text = stringResource(
                            if (isCreate) {
                                FeatureInventoryR.string.commerce_notecard_ready_to_create
                            } else {
                                ViewerResourceBridge.stringResByName("commerce_notecard_unsaved_changes")
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (isOverLimit) {
                val excessBytes = byteCount - NotecardParser.MAX_NOTECARD_BODY_BYTES
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        FeatureInventoryR.plurals.commerce_notecard_body_too_large,
                        excessBytes,
                        NotecardParser.MAX_NOTECARD_BODY_BYTES,
                        excessBytes,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("notecard_editor_size_error"),
                )
            }
            error?.let { err ->
                ThemedInlineStatusBanner(
                    message = err,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                )
            }
        }
    }

    if (!isTaskEdit && showAttachPicker) {
        NotecardAttachmentPickerSheet(
            host = host,
            onSelectItem = { picked ->
                val wireBody = NotecardEditorLogic.resolveWireBody(
                    mode = mode,
                    editedBody = body,
                    attachments = attachments,
                    attachmentsChanged = attachmentsChanged,
                )
                val (updatedWireBody, updatedItems) = NotecardParser.appendEmbeddedItem(
                    bodyText = wireBody,
                    embeddedItems = attachments,
                    item = picked,
                )
                body = NotecardParser.encodeBodyForEditing(updatedWireBody, updatedItems)
                attachments = updatedItems
                attachmentsModified = true
            },
            onDismiss = { showAttachPicker = false },
        )
    }

    if (showDiscardConfirm) {
        val displayName = when (mode) {
            is NotecardEditMode.Edit -> mode.item.name
            is NotecardEditMode.EditTask -> mode.item.name
            is NotecardEditMode.Create -> title.trim().ifBlank { defaultNewTitle }
        }
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("commerce_notecard_discard_title")),
            message = stringResource(ViewerResourceBridge.stringResByName("commerce_notecard_discard_body"), displayName),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_confirm")),
            dismissLabel = stringResource(ViewerResourceBridge.stringResByName("world_lsl_script_editor_discard_keep")),
            onConfirm = {
                showDiscardConfirm = false
                draftCleared = true
                host.scope.launch(NotecardDraftIo.dispatcher) {
                    val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                }
                onDismiss()
            },
            onDismiss = { showDiscardConfirm = false },
            confirmTestTag = "notecard_discard_confirm",
            dismissTestTag = "notecard_discard_cancel",
        )
    }
}
