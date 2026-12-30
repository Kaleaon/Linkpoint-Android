package app.linkpoint.viewer.ui

import android.content.ClipData
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.data.SafDocumentWriter
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val NOTECARD_DRAFT_SAVE_DEBOUNCE_MS = 400L

internal object NotecardEditorLogic {
    const val DEFAULT_NEW_NOTECARD_TITLE = "New Notecard"

    fun hasUnsavedEdits(
        mode: NotecardEditMode,
        title: String,
        body: String,
        attachmentsChanged: Boolean = false,
        defaultTitle: String = DEFAULT_NEW_NOTECARD_TITLE,
    ): Boolean = when (mode) {
        is NotecardEditMode.Edit -> body != NotecardParser.encodeBodyForEditing(
            bodyText = mode.initialText,
            embeddedItems = mode.embeddedItems,
        ) || attachmentsChanged

        is NotecardEditMode.Create -> body.isNotEmpty() || title.trim() != defaultTitle || attachmentsChanged
    }

    fun resolveWireBody(
        mode: NotecardEditMode,
        editedBody: String,
        attachments: List<NotecardEmbeddedItem>,
        attachmentsChanged: Boolean,
    ): String {
        val markerSource = when {
            mode is NotecardEditMode.Edit && !attachmentsChanged -> mode.initialText
            attachments.isEmpty() -> ""
            else -> attachments.joinToString(separator = "") { NotecardParser.markerForIndex(it.extCharIndex) }
        }
        return NotecardParser.restoreEmbeddedMarkers(
            editedText = editedBody,
            originalBodyText = markerSource,
            embeddedItems = attachments,
        )
    }

    fun dismissAction(
        saving: Boolean,
        hasUnsavedEdits: Boolean,
    ): NotecardEditorDismissAction = when {
        saving -> NotecardEditorDismissAction.BLOCK
        hasUnsavedEdits -> NotecardEditorDismissAction.CONFIRM_DISCARD
        else -> NotecardEditorDismissAction.DISMISS
    }
}

/**
 * Serialized single-lane I/O dispatcher shared across [NotecardEditorDialog] draft operations
 * (load, debounced autosave, save-clear, discard-clear, and dispose flush) so rapid edits,
 * closes, discards, and immediate reopens preserve strict ordering off the main thread.
 */
internal object NotecardDraftIo {
    @Volatile
    private var dispatcherOverride: CoroutineDispatcher? = null

    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    val dispatcher: CoroutineDispatcher
        get() = dispatcherOverride ?: defaultDispatcher

    internal fun withDispatcherOverrideForTest(
        dispatcher: CoroutineDispatcher,
        block: () -> Unit,
    ) {
        val previous = dispatcherOverride
        dispatcherOverride = dispatcher.limitedParallelism(1)
        try {
            block()
        } finally {
            dispatcherOverride = previous
        }
    }
}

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
    val cs = MaterialTheme.colorScheme
    val isCreate = mode is NotecardEditMode.Create
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val defaultNewTitle = stringResource(R.string.commerce_notecard_new_title)
    val saveFailedFallback = stringResource(R.string.commerce_notecard_save_failed)
    val disconnectedNotice = stringResource(R.string.shell_reconnecting_simulator_notice)
    val editorKey = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> "create:${mode.folderId}"
            is NotecardEditMode.Edit -> "edit:${mode.item.id}"
        }
    }
    val initialBody = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> ""

            is NotecardEditMode.Edit -> NotecardParser.encodeBodyForEditing(
                bodyText = mode.initialText,
                embeddedItems = mode.embeddedItems,
            )
        }
    }
    val initialAttachments = remember(mode) {
        when (mode) {
            is NotecardEditMode.Create -> emptyList()
            is NotecardEditMode.Edit -> mode.embeddedItems
        }
    }
    var title by rememberSaveable(editorKey) {
        mutableStateOf(
            when (mode) {
                is NotecardEditMode.Create -> defaultNewTitle
                is NotecardEditMode.Edit -> mode.item.name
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
        }
    }
    val draftAccountKey = remember(editorKey) { host.activeAccountKey() }
    val initialTitle = remember(editorKey) {
        when (mode) {
            is NotecardEditMode.Create -> defaultNewTitle
            is NotecardEditMode.Edit -> mode.item.name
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
        title = if (isCreate) {
            defaultNewTitle
        } else {
            stringResource(R.string.commerce_notecard_edit_title, (mode as NotecardEditMode.Edit).item.name)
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
                            R.plurals.commerce_notecard_body_too_large,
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
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = if (e is IllegalStateException && !host.session.rlva.canViewNote()) {
                                context.getString(R.string.core_notice_rlva_viewnote_restricted)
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
                        label = stringResource(R.string.commerce_notecard_saving_label),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.commerce_inventory_shopping_too_saving))
                } else {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        stringResource(
                            if (isCreate) R.string.commerce_notecard_create_action else R.string.commerce_notecard_save_action,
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
                Text(stringResource(R.string.commerce_grid_search_cancel))
            }
        },
    ) {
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
                    label = { Text(stringResource(R.string.commerce_inventory_shopping_too_notecard_title)) },
                    singleLine = true,
                    enabled = !saving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .worldTextInputFocus(host.worldInput)
                        .testTag("notecard_editor_title_input"),
                )
            }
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
                        title = stringResource(R.string.notecard_embedded_items_header, attachments.size),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("notecard_editor_attachments_header"),
                    )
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
                        Text(stringResource(R.string.notecard_editor_attach_item))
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
                                        tint = cs.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Text(
                                            text = embedded.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(NotecardReaderLogic.typeLabelResForAssetType(embedded.assetType)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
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
                                        Text(stringResource(R.string.notecard_editor_remove_item))
                                    }
                                }
                            }
                        }
                    }
                }
            }
            ThemedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text(stringResource(R.string.commerce_inventory_shopping_too_notecard_body_utf_8)) },
                minLines = 7,
                maxLines = 14,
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
                        R.plurals.commerce_inventory_shopping_too_bytes_utf_8,
                        NotecardParser.MAX_NOTECARD_BODY_BYTES,
                        byteCount,
                        NotecardParser.MAX_NOTECARD_BODY_BYTES,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isOverLimit) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.testTag("notecard_editor_size_counter"),
                )
                if (isDirty) {
                    Text(
                        text = stringResource(
                            if (isCreate) {
                                R.string.commerce_notecard_ready_to_create
                            } else {
                                R.string.commerce_notecard_unsaved_changes
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            if (isOverLimit) {
                val excessBytes = byteCount - NotecardParser.MAX_NOTECARD_BODY_BYTES
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        R.plurals.commerce_notecard_body_too_large,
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

    if (showAttachPicker) {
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
            is NotecardEditMode.Create -> title.trim().ifBlank { defaultNewTitle }
        }
        ConfirmDestructiveDialog(
            title = stringResource(R.string.commerce_notecard_discard_title),
            message = stringResource(R.string.commerce_notecard_discard_body, displayName),
            confirmLabel = stringResource(R.string.world_lsl_script_editor_discard_confirm),
            dismissLabel = stringResource(R.string.world_lsl_script_editor_discard_keep),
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
