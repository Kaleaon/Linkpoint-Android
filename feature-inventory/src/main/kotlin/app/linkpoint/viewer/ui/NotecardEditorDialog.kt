package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.NotecardDraft
import app.linkpoint.viewer.data.NotecardDraftKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.searchHighlightColors
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.NotecardFindReplaceBar
import app.linkpoint.viewer.ui.components.NotecardFindReplaceState
import app.linkpoint.viewer.ui.components.NotecardSearchHeaderButton
import app.linkpoint.viewer.ui.components.NotecardSearchHighlightVisualTransformation
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionHeaderRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.findNotecardMatchRanges
import app.linkpoint.viewer.ui.components.replaceAllNotecardMatches
import app.linkpoint.viewer.ui.components.replaceNotecardMatch
import app.linkpoint.viewer.ui.components.resolveAdaptiveEditorLineBounds
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.transcriptSearchKeyShortcuts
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
    val effectiveFontScale = currentEffectiveFontScale()
    val isCreate = mode is NotecardEditMode.Create
    val isTaskEdit = mode is NotecardEditMode.EditTask
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val defaultNewTitle = stringResource(FeatureInventoryR.string.commerce_notecard_new_title)
    val saveFailedFallback = stringResource(FeatureInventoryR.string.commerce_notecard_save_failed)
    val disconnectedNotice = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_simulator_notice"))
    val editorKey = remember(mode) { notecardSessionCacheKey(mode) }
    var title by rememberSaveable(editorKey) {
        mutableStateOf(
            when (mode) {
                is NotecardEditMode.Create -> defaultNewTitle
                is NotecardEditMode.Edit -> mode.item.name
                is NotecardEditMode.EditTask -> mode.item.name
            },
        )
    }
    var savedCacheToken by rememberSaveable(editorKey) { mutableStateOf<String?>(null) }
    var attachmentsModified by rememberSaveable(editorKey) { mutableStateOf(false) }
    var showAttachPicker by rememberSaveable(editorKey) { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var showDiscardConfirm by rememberSaveable(editorKey) { mutableStateOf(false) }

    val initialResolution = remember(editorKey) {
        val modeRestoredFromSavedState = mode is NotecardEditMode.Edit && mode.restoredFromSavedState
        val isRestoring = savedCacheToken != null || modeRestoredFromSavedState
        val lookupKey = savedCacheToken ?: editorKey
        val cached = if (isRestoring) host.notecardEditorSessions.get(lookupKey) else null
        when {
            cached != null -> NotecardInitialState(
                initialText = cached.initialText,
                body = cached.body,
                initialAttachments = cached.initialAttachments,
                attachments = cached.attachments,
                embeddedItemsBlock = cached.embeddedItemsBlock,
                embeddedItemCount = cached.embeddedItemCount,
                needsSessionReload = false,
                restoredFromSessionCache = true,
            )

            isRestoring && mode is NotecardEditMode.Edit -> NotecardInitialState(
                initialText = "",
                body = "",
                initialAttachments = emptyList(),
                attachments = emptyList(),
                embeddedItemsBlock = null,
                embeddedItemCount = mode.embeddedItemCount,
                needsSessionReload = true,
                restoredFromSessionCache = false,
            )

            else -> {
                val baseText = when (mode) {
                    is NotecardEditMode.Create -> ""
                    is NotecardEditMode.Edit -> mode.initialText
                    is NotecardEditMode.EditTask -> mode.initialText
                }
                val baseAttachments = when (mode) {
                    is NotecardEditMode.Create -> emptyList()
                    is NotecardEditMode.Edit -> mode.embeddedItems
                    is NotecardEditMode.EditTask -> mode.embeddedItems
                }
                val baseBlock = when (mode) {
                    is NotecardEditMode.Create -> null
                    is NotecardEditMode.Edit -> mode.embeddedItemsBlock
                    is NotecardEditMode.EditTask -> mode.embeddedItemsBlock
                }
                val baseCount = when (mode) {
                    is NotecardEditMode.Create -> 0
                    is NotecardEditMode.Edit -> maxOf(mode.embeddedItemCount, mode.embeddedItems.size)
                    is NotecardEditMode.EditTask -> maxOf(mode.embeddedItemCount, mode.embeddedItems.size)
                }
                val encodedBody = if (isCreate) {
                    ""
                } else {
                    NotecardParser.encodeBodyForEditing(
                        bodyText = baseText,
                        embeddedItems = baseAttachments,
                    )
                }
                NotecardInitialState(
                    initialText = baseText,
                    body = encodedBody,
                    initialAttachments = baseAttachments,
                    attachments = baseAttachments,
                    embeddedItemsBlock = baseBlock,
                    embeddedItemCount = baseCount,
                    needsSessionReload = false,
                    restoredFromSessionCache = false,
                )
            }
        }
    }

    var baselineInitialText by remember(editorKey) { mutableStateOf(initialResolution.initialText) }
    var baselineAttachments by remember(editorKey) { mutableStateOf(initialResolution.initialAttachments) }
    var baselineEmbeddedItemsBlock by remember(editorKey) { mutableStateOf(initialResolution.embeddedItemsBlock) }
    var baselineEmbeddedItemCount by remember(editorKey) { mutableIntStateOf(initialResolution.embeddedItemCount) }
    var body by remember(editorKey) { mutableStateOf(initialResolution.body) }
    var attachments by remember(editorKey) { mutableStateOf(initialResolution.attachments) }
    var userEditedSinceOpen by remember(editorKey) { mutableStateOf(false) }

    val initialBody = remember(isCreate, baselineInitialText, baselineAttachments) {
        if (isCreate) {
            ""
        } else {
            NotecardParser.encodeBodyForEditing(
                bodyText = baselineInitialText,
                embeddedItems = baselineAttachments,
            )
        }
    }
    val initialAttachments = baselineAttachments
    val effectiveMode = remember(
        mode,
        baselineInitialText,
        baselineAttachments,
        baselineEmbeddedItemsBlock,
        baselineEmbeddedItemCount,
    ) {
        when (mode) {
            is NotecardEditMode.Create -> mode

            is NotecardEditMode.Edit -> mode.copy(
                initialText = baselineInitialText,
                embeddedItemsBlock = baselineEmbeddedItemsBlock,
                embeddedItemCount = baselineEmbeddedItemCount,
                embeddedItems = baselineAttachments,
                restoredFromSavedState = false,
            )

            is NotecardEditMode.EditTask -> mode
        }
    }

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
    fun syncSessionCache(
        nextInitialText: String = baselineInitialText,
        nextBody: String = body,
        nextInitialAttachments: List<NotecardEmbeddedItem> = baselineAttachments,
        nextAttachments: List<NotecardEmbeddedItem> = attachments,
        nextEmbeddedItemsBlock: ByteArray? = baselineEmbeddedItemsBlock,
        nextEmbeddedItemCount: Int = baselineEmbeddedItemCount,
    ) {
        savedCacheToken = editorKey
        host.notecardEditorSessions.put(
            key = editorKey,
            snapshot = NotecardEditorSessionSnapshot(
                initialText = nextInitialText,
                body = nextBody,
                initialAttachments = nextInitialAttachments,
                attachments = nextAttachments,
                embeddedItemsBlock = nextEmbeddedItemsBlock,
                embeddedItemCount = maxOf(
                    nextEmbeddedItemCount,
                    nextInitialAttachments.size,
                    nextAttachments.size,
                ),
            ),
        )
    }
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
    val notecardEditorTrimEvent by host.notecardEditorTrimEvent.collectAsStateWithLifecycle()
    var lastHandledTrimSeq by remember(editorKey) { mutableLongStateOf(notecardEditorTrimEvent.sequence) }
    LaunchedEffect(notecardEditorTrimEvent.sequence) {
        if (notecardEditorTrimEvent.sequence > lastHandledTrimSeq) {
            lastHandledTrimSeq = notecardEditorTrimEvent.sequence
            host.notecardEditorSessions.trim(
                aggressive = notecardEditorTrimEvent.tier.isAggressive,
                protectedKey = editorKey,
            )
        }
    }
    LaunchedEffect(editorKey) {
        if (!initialResolution.needsSessionReload && !draftCleared) {
            syncSessionCache()
        }
        if (!initialResolution.restoredFromSessionCache && attachmentsModified) {
            attachmentsModified = false
        }
        val draft = withContext(NotecardDraftIo.dispatcher) {
            host.notecardDraftStore.load(draftAccountKey, draftKey)
        }
        if (initialResolution.needsSessionReload && mode is NotecardEditMode.Edit) {
            val reloaded = if (host.session.isConnected()) {
                try {
                    host.session.fetchNotecard(mode.item)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (reloaded != null) {
                val reloadedInitialBody = NotecardParser.encodeBodyForEditing(
                    bodyText = reloaded.bodyText,
                    embeddedItems = reloaded.embeddedItems,
                )
                val reloadedCount = maxOf(reloaded.embeddedItemCount, reloaded.embeddedItems.size)
                baselineInitialText = reloaded.bodyText
                baselineAttachments = reloaded.embeddedItems
                baselineEmbeddedItemsBlock = reloaded.embeddedItemsBlock
                baselineEmbeddedItemCount = reloadedCount
                val resolvedAttachments = if (!userEditedSinceOpen) reloaded.embeddedItems else attachments
                val resolvedBody = if (!userEditedSinceOpen) {
                    attachments = reloaded.embeddedItems
                    attachmentsModified = false
                    if (draft != null && draft.hasMeaningfulChanges(false, defaultNewTitle, reloadedInitialBody)) {
                        draft.bodyText
                    } else {
                        reloadedInitialBody
                    }
                } else {
                    body
                }
                if (!userEditedSinceOpen) {
                    body = resolvedBody
                }
                syncSessionCache(
                    nextInitialText = reloaded.bodyText,
                    nextBody = resolvedBody,
                    nextInitialAttachments = reloaded.embeddedItems,
                    nextAttachments = resolvedAttachments,
                    nextEmbeddedItemsBlock = reloaded.embeddedItemsBlock,
                    nextEmbeddedItemCount = reloadedCount,
                )
                draftRestored = true
            } else if (draft != null && draft.bodyText.isNotEmpty()) {
                val resolvedBody = if (!userEditedSinceOpen) draft.bodyText else body
                if (!userEditedSinceOpen) {
                    body = resolvedBody
                }
                syncSessionCache(nextBody = resolvedBody)
                draftRestored = true
            } else {
                draftCleared = true
                host.notecardEditorSessions.remove(editorKey)
                onDismiss()
                return@LaunchedEffect
            }
        } else {
            if (!initialResolution.restoredFromSessionCache &&
                draft != null &&
                draft.hasMeaningfulChanges(isCreate, defaultNewTitle, initialBody) &&
                !userEditedSinceOpen &&
                latestBody == initialBody
            ) {
                if (isCreate && latestTitle == initialTitle) {
                    title = draft.title
                }
                body = draft.bodyText
                syncSessionCache(nextBody = draft.bodyText)
            }
            draftRestored = true
        }
    }
    LaunchedEffect(editorKey, title, body, draftRestored, draftCleared) {
        if (!draftRestored || draftCleared) return@LaunchedEffect
        delay(NOTECARD_DRAFT_SAVE_DEBOUNCE_MS)
        withContext(NotecardDraftIo.dispatcher) { persistDraft(title, body) }
    }
    DisposableEffect(editorKey) {
        host.notecardEditorSessions.markActive(editorKey)
        onDispose {
            host.notecardEditorSessions.clearActive(editorKey)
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
    val byteCount = remember(effectiveMode, body, attachments, attachmentsChanged) {
        val payloadText = NotecardEditorLogic.resolveWireBody(
            mode = effectiveMode,
            editedBody = body,
            attachments = attachments,
            attachmentsChanged = attachmentsChanged,
        )
        NotecardParser.utf8ByteCount(payloadText)
    }
    val isOverLimit = byteCount > NotecardParser.MAX_NOTECARD_BODY_BYTES
    val findState = remember(editorKey) { NotecardFindReplaceState() }
    var replaceOverflowBytes by remember(editorKey) { mutableStateOf<Int?>(null) }
    var bodyFieldValue by remember(editorKey) {
        mutableStateOf(TextFieldValue(text = body, selection = TextRange(body.length)))
    }
    if (bodyFieldValue.text != body) {
        bodyFieldValue = TextFieldValue(
            text = body,
            selection = TextRange(
                bodyFieldValue.selection.start.coerceIn(0, body.length),
                bodyFieldValue.selection.end.coerceIn(0, body.length),
            ),
        )
    }
    val editorMatches = remember(body, findState.query, findState.matchCase, findState.isOpen) {
        if (findState.isOpen) {
            findNotecardMatchRanges(
                text = body,
                query = findState.query,
                matchCase = findState.matchCase,
                protectEmbeddedTokens = true,
            )
        } else {
            emptyList()
        }
    }
    LaunchedEffect(findState.isOpen, findState.query, findState.matchCase, editorMatches.size) {
        findState.syncMatches(editorMatches.size)
    }
    val activeEditorMatchIndex = findState.activeMatchIndex.takeIf { it in editorMatches.indices } ?: -1
    LaunchedEffect(findState.isOpen, activeEditorMatchIndex, findState.navigationRevision) {
        if (!findState.isOpen || activeEditorMatchIndex < 0) return@LaunchedEffect
        val range = editorMatches.getOrNull(activeEditorMatchIndex) ?: return@LaunchedEffect
        val targetSelection = TextRange(range.first, range.last + 1)
        if (bodyFieldValue.selection != targetSelection) {
            bodyFieldValue = bodyFieldValue.copy(selection = targetSelection)
        }
    }
    val isDirty = isCreate || body != initialBody || attachmentsChanged
    val hasUnsavedEdits = NotecardEditorLogic.hasUnsavedEdits(
        mode = effectiveMode,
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

            NotecardEditorDismissAction.DISMISS -> {
                draftCleared = true
                host.notecardEditorSessions.remove(editorKey)
                onDismiss()
            }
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
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        headerActions = {
            NotecardSearchHeaderButton(
                isOpen = findState.isOpen,
                onClick = { findState.toggle() },
                testTag = "notecard_editor_search_button",
                supportsReplace = true,
            )
        },
        modifier = Modifier
            .testTag("notecard_editor_dialog")
            .transcriptSearchKeyShortcuts(
                isOpen = findState.isOpen,
                onOpen = { findState.open() },
                onClose = { findState.close() },
            ),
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
                            when (val currentMode = effectiveMode) {
                                is NotecardEditMode.Create -> {
                                    val wireBody = NotecardEditorLogic.resolveWireBody(
                                        mode = currentMode,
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
                                        folderId = currentMode.folderId,
                                        name = title.trim(),
                                        bodyText = wireBody,
                                        embeddedItemsBlock = serializedBlock,
                                    )
                                    draftCleared = true
                                    host.notecardEditorSessions.remove(editorKey)
                                    withContext(NotecardDraftIo.dispatcher) {
                                        val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                                    }
                                    onSaved(wireBody)
                                }

                                is NotecardEditMode.Edit -> {
                                    val restoredBody = NotecardEditorLogic.resolveWireBody(
                                        mode = currentMode,
                                        editedBody = body,
                                        attachments = attachments,
                                        attachmentsChanged = attachmentsChanged,
                                    )
                                    val blockToSave = if (!attachmentsChanged && currentMode.embeddedItemsBlock != null) {
                                        currentMode.embeddedItemsBlock
                                    } else if (!attachmentsChanged && currentMode.embeddedItemCount > 0 && attachments.isEmpty()) {
                                        null
                                    } else {
                                        NotecardParser.serializeEmbeddedItems(attachments)
                                    }
                                    val preserveExisting = !attachmentsChanged &&
                                        blockToSave == null &&
                                        currentMode.embeddedItemCount > 0
                                    val _ = host.session.saveNotecardText(
                                        item = currentMode.item,
                                        plainText = restoredBody,
                                        embeddedItemsBlock = blockToSave,
                                        preserveExistingEmbeddedItems = preserveExisting,
                                    )
                                    draftCleared = true
                                    host.notecardEditorSessions.remove(editorKey)
                                    withContext(NotecardDraftIo.dispatcher) {
                                        val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                                    }
                                    onSaved(restoredBody)
                                }

                                is NotecardEditMode.EditTask -> {
                                    val restoredBody = NotecardEditorLogic.resolveWireBody(
                                        mode = currentMode,
                                        editedBody = body,
                                        attachments = attachments,
                                        attachmentsChanged = false,
                                    )
                                    val needsPreserveFetch = currentMode.embeddedItemsBlock == null &&
                                        (currentMode.embeddedItemCount > 0 || currentMode.embeddedItems.isNotEmpty())
                                    val _ = host.session.saveTaskNotecard(
                                        taskId = currentMode.taskId,
                                        itemId = currentMode.item.itemId,
                                        plainText = restoredBody,
                                        embeddedItemsBlock = currentMode.embeddedItemsBlock,
                                        preserveExistingEmbeddedItems = needsPreserveFetch,
                                        ownerId = currentMode.item.ownerId,
                                        assetId = currentMode.item.assetId,
                                    )
                                    draftCleared = true
                                    host.notecardEditorSessions.remove(editorKey)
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
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureInventoryR.string.commerce_inventory_shopping_too_saving))
                } else {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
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
        val density = LocalLinkpointLook.current.densityTokens
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val hasMetadataPane = isCreate || !isTaskEdit || attachments.isNotEmpty()
        val bodyScrollState = rememberScrollState()
        val metadataScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (!isConnected) {
                SimulatorReconnectingBanner(
                    testTag = "notecard_editor_reconnecting_banner",
                )
            }
            MovableTwoPaneContainer(
                useTwoPane = twoColumn && hasMetadataPane,
                layoutKey = Triple(twoColumn, hasMetadataPane, isUnifiedScroll),
                twoPaneModifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                stackedModifier = if (isUnifiedScroll) {
                    Modifier.fillMaxWidth()
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(singleColumnScrollState)
                },
                primaryTwoPaneModifier = {
                    Modifier
                        .weight(1.35f)
                        .verticalScroll(bodyScrollState)
                },
                secondaryTwoPaneModifier = {
                    Modifier
                        .weight(0.65f)
                        .verticalScroll(metadataScrollState)
                },
                horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                primaryContent = { paneModifier ->
                    Column(
                        modifier = paneModifier.testTag("notecard_editor_body_pane"),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        NotecardEditorBodyAndFindSection(
                            host = host,
                            effectiveMode = effectiveMode,
                            body = body,
                            bodyFieldValue = bodyFieldValue,
                            attachments = attachments,
                            attachmentsChanged = attachmentsChanged,
                            findState = findState,
                            activeEditorMatchIndex = activeEditorMatchIndex,
                            editorMatches = editorMatches,
                            saving = saving,
                            hostWindowHeightDp = hostWindowHeightDp,
                            effectiveFontScale = effectiveFontScale,
                            byteCount = byteCount,
                            isOverLimit = isOverLimit,
                            replaceOverflowBytes = replaceOverflowBytes,
                            isDirty = isDirty,
                            isCreate = isCreate,
                            error = error,
                            onReplaceOverflowBytesChange = { replaceOverflowBytes = it },
                            onApplyBodyEdit = { nextValue, nextBody ->
                                bodyFieldValue = nextValue
                                if (nextBody != body) {
                                    userEditedSinceOpen = true
                                    body = nextBody
                                    syncSessionCache(nextBody = nextBody)
                                }
                            },
                        )
                    }
                },
                secondaryContent = { paneModifier ->
                    if (hasMetadataPane) {
                        NotecardEditorMetadataPane(
                            modifier = paneModifier,
                            host = host,
                            isCreate = isCreate,
                            isTaskEdit = isTaskEdit,
                            title = title,
                            onTitleChange = {
                                userEditedSinceOpen = true
                                title = it
                            },
                            saving = saving,
                            attachments = attachments,
                            onShowAttachPicker = { showAttachPicker = true },
                            onRemoveAttachment = { index ->
                                val wireBody = NotecardEditorLogic.resolveWireBody(
                                    mode = effectiveMode,
                                    editedBody = body,
                                    attachments = attachments,
                                    attachmentsChanged = attachmentsChanged,
                                )
                                val (updatedWireBody, updatedItems) = NotecardParser.removeEmbeddedItem(
                                    bodyText = wireBody,
                                    embeddedItems = attachments,
                                    removeIndex = index,
                                )
                                val nextBody = NotecardParser.encodeBodyForEditing(updatedWireBody, updatedItems)
                                userEditedSinceOpen = true
                                body = nextBody
                                attachments = updatedItems
                                attachmentsModified = true
                                syncSessionCache(nextBody = nextBody, nextAttachments = updatedItems)
                            },
                        )
                    }
                },
            )
        }
    }

    NotecardEditorAuxiliaryDialogs(
        host = host,
        mode = mode,
        effectiveMode = effectiveMode,
        isTaskEdit = isTaskEdit,
        showAttachPicker = showAttachPicker,
        showDiscardConfirm = showDiscardConfirm,
        title = title,
        defaultNewTitle = defaultNewTitle,
        body = body,
        attachments = attachments,
        attachmentsChanged = attachmentsChanged,
        editorKey = editorKey,
        draftAccountKey = draftAccountKey,
        draftKey = draftKey,
        onAppendAttachment = { nextBody, updatedItems ->
            userEditedSinceOpen = true
            body = nextBody
            attachments = updatedItems
            attachmentsModified = true
            syncSessionCache(nextBody = nextBody, nextAttachments = updatedItems)
        },
        onDismissAttachPicker = { showAttachPicker = false },
        onConfirmDiscard = {
            showDiscardConfirm = false
            draftCleared = true
            onDismiss()
        },
        onDismissDiscard = { showDiscardConfirm = false },
    )
}

@Composable
private fun NotecardEditorMetadataPane(
    modifier: Modifier,
    host: ViewerHost,
    isCreate: Boolean,
    isTaskEdit: Boolean,
    title: String,
    onTitleChange: (String) -> Unit,
    saving: Boolean,
    attachments: List<NotecardEmbeddedItem>,
    onShowAttachPicker: () -> Unit,
    onRemoveAttachment: (Int) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = modifier.testTag("notecard_editor_metadata_pane"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        if (isCreate) {
            ThemedTextField(
                value = title,
                onValueChange = onTitleChange,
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
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                ThemedSectionHeaderRow(
                    title = stringResource(ViewerResourceBridge.stringResByName("notecard_embedded_items_header"), attachments.size),
                    titleModifier = Modifier.testTag("notecard_editor_attachments_header"),
                    trailingAction = if (!isTaskEdit) {
                        {
                            ThemedButton(
                                onClick = onShowAttachPicker,
                                enabled = !saving,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("notecard_editor_attach_button"),
                                // ui-audio-quiet: opens attach item picker sheet which emits DRAWER_OPEN
                                playInteractionSound = false,
                            ) {
                                Icon(LinkpointIcons.Action.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                                Text(stringResource(FeatureInventoryR.string.notecard_editor_attach_item))
                            }
                        }
                    } else {
                        null
                    },
                )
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
                                    vertical = LocalLinkpointDensity.current.compactSpacing,
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("notecard_editor_attachment_row_$index"),
                            ) {
                                val cardCs = MaterialTheme.colorScheme
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = NotecardReaderLogic.iconForAssetType(embedded.assetType),
                                        contentDescription = null,
                                        tint = cardCs.onSurfaceVariant,
                                        modifier = Modifier.size(20.dp),
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                                    ) {
                                        Text(
                                            text = embedded.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = cardCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(NotecardReaderLogic.typeLabelResForAssetType(embedded.assetType)),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cardCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (!isTaskEdit) {
                                        ThemedButton(
                                            onClick = { onRemoveAttachment(index) },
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
    }
}

@Composable
private fun NotecardEditorBodyAndFindSection(
    host: ViewerHost,
    effectiveMode: NotecardEditMode,
    body: String,
    bodyFieldValue: TextFieldValue,
    attachments: List<NotecardEmbeddedItem>,
    attachmentsChanged: Boolean,
    findState: NotecardFindReplaceState,
    activeEditorMatchIndex: Int,
    editorMatches: List<IntRange>,
    saving: Boolean,
    hostWindowHeightDp: androidx.compose.ui.unit.Dp,
    effectiveFontScale: Float,
    byteCount: Int,
    isOverLimit: Boolean,
    replaceOverflowBytes: Int?,
    isDirty: Boolean,
    isCreate: Boolean,
    error: String?,
    onReplaceOverflowBytesChange: (Int?) -> Unit,
    onApplyBodyEdit: (TextFieldValue, String) -> Unit,
) {
    val contentCs = MaterialTheme.colorScheme
    val wireBodyResolver: (String) -> String = { candidate ->
        NotecardEditorLogic.resolveWireBody(
            mode = effectiveMode,
            editedBody = candidate,
            attachments = attachments,
            attachmentsChanged = attachmentsChanged,
        )
    }
    NotecardFindReplaceBar(
        visible = findState.isOpen,
        query = findState.query,
        onQueryChange = {
            onReplaceOverflowBytesChange(null)
            findState.updateQuery(it)
        },
        matchCase = findState.matchCase,
        onToggleMatchCase = {
            onReplaceOverflowBytesChange(null)
            findState.toggleMatchCase()
        },
        activeMatchIndex = activeEditorMatchIndex,
        totalMatches = editorMatches.size,
        onPrevious = { findState.previousMatch(editorMatches.size) },
        onNext = { findState.nextMatch(editorMatches.size) },
        onClose = {
            onReplaceOverflowBytesChange(null)
            findState.close()
        },
        testTagPrefix = "notecard_editor",
        worldInput = host.worldInput,
        showReplace = true,
        replacement = findState.replacement,
        onReplacementChange = {
            onReplaceOverflowBytesChange(null)
            findState.updateReplacement(it)
        },
        onReplace = {
            val range = editorMatches.getOrNull(activeEditorMatchIndex) ?: return@NotecardFindReplaceBar
            val result = replaceNotecardMatch(
                text = body,
                matchRange = range,
                replacement = findState.replacement,
                protectEmbeddedTokens = true,
                maxUtf8Bytes = NotecardParser.MAX_NOTECARD_BODY_BYTES,
                wireBodyResolver = wireBodyResolver,
            )
            if (result.rejectedForByteLimit) {
                onReplaceOverflowBytesChange(result.resultingByteCount - NotecardParser.MAX_NOTECARD_BODY_BYTES)
            } else if (result.replacedCount > 0) {
                onReplaceOverflowBytesChange(null)
                val nextMatches = findNotecardMatchRanges(
                    text = result.text,
                    query = findState.query,
                    matchCase = findState.matchCase,
                    protectEmbeddedTokens = true,
                )
                val nextIndex = nextMatches.indexOfFirst { it.first >= result.selectionEnd }
                    .let { found ->
                        when {
                            found >= 0 -> found
                            nextMatches.isNotEmpty() -> 0
                            else -> -1
                        }
                    }
                val nextSelection = nextMatches.getOrNull(nextIndex)?.let { TextRange(it.first, it.last + 1) }
                    ?: TextRange(result.selectionStart, result.selectionEnd)
                onApplyBodyEdit(TextFieldValue(text = result.text, selection = nextSelection), result.text)
                findState.setActiveMatchIndex(nextIndex, nextMatches.size)
            }
        },
        onReplaceAll = {
            val result = replaceAllNotecardMatches(
                text = body,
                query = findState.query,
                replacement = findState.replacement,
                matchCase = findState.matchCase,
                protectEmbeddedTokens = true,
                maxUtf8Bytes = NotecardParser.MAX_NOTECARD_BODY_BYTES,
                wireBodyResolver = wireBodyResolver,
            )
            if (result.rejectedForByteLimit) {
                onReplaceOverflowBytesChange(result.resultingByteCount - NotecardParser.MAX_NOTECARD_BODY_BYTES)
            } else if (result.replacedCount > 0) {
                onReplaceOverflowBytesChange(null)
                onApplyBodyEdit(
                    TextFieldValue(
                        text = result.text,
                        selection = TextRange(result.selectionStart, result.selectionEnd),
                    ),
                    result.text,
                )
            }
        },
        replaceEnabled = !saving,
    )
    val highContrast = LocalHighContrastEnabled.current
    val editorSearchHighlight = remember(
        contentCs.secondary,
        contentCs.onSecondary,
        contentCs.secondaryContainer,
        contentCs.onSecondaryContainer,
        contentCs.surface,
        contentCs.surfaceContainerLow,
        contentCs.surfaceContainer,
        contentCs.surfaceContainerHigh,
        contentCs.onSurface,
        contentCs.onSurfaceVariant,
        highContrast,
    ) {
        contentCs.searchHighlightColors(highContrast = highContrast)
    }
    val bodyVisualTransformation = remember(
        findState.isOpen,
        findState.query,
        findState.matchCase,
        activeEditorMatchIndex,
        editorSearchHighlight,
        contentCs.primary,
    ) {
        if (findState.isOpen && findState.query.isNotBlank()) {
            NotecardSearchHighlightVisualTransformation(
                searchQuery = findState.query,
                matchCase = findState.matchCase,
                activeMatchIndex = activeEditorMatchIndex.takeIf { it >= 0 },
                searchHighlight = editorSearchHighlight,
                embeddedTokenTint = contentCs.primary,
            )
        } else {
            VisualTransformation.None
        }
    }
    val editorLineBounds = resolveAdaptiveEditorLineBounds(
        windowHeightDp = hostWindowHeightDp,
        isImeVisible = rememberEffectiveImeVisible(),
        effectiveFontScale = effectiveFontScale,
    )
    ThemedTextField(
        value = bodyFieldValue,
        onValueChange = { nextValue ->
            if (nextValue.text != body) {
                onReplaceOverflowBytesChange(null)
            }
            onApplyBodyEdit(nextValue, nextValue.text)
        },
        label = { Text(stringResource(ViewerResourceBridge.stringResByName("commerce_inventory_shopping_too_notecard_body_utf_8"))) },
        visualTransformation = bodyVisualTransformation,
        minLines = editorLineBounds.minLines,
        maxLines = editorLineBounds.maxLines,
        enabled = !saving,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("notecard_editor_body_input"),
    )
    ThemedFlowActionRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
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
    if (isOverLimit || replaceOverflowBytes != null) {
        val excessBytes = if (isOverLimit) {
            byteCount - NotecardParser.MAX_NOTECARD_BODY_BYTES
        } else {
            replaceOverflowBytes ?: 0
        }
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

@Composable
private fun NotecardEditorAuxiliaryDialogs(
    host: ViewerHost,
    mode: NotecardEditMode,
    effectiveMode: NotecardEditMode,
    isTaskEdit: Boolean,
    showAttachPicker: Boolean,
    showDiscardConfirm: Boolean,
    title: String,
    defaultNewTitle: String,
    body: String,
    attachments: List<NotecardEmbeddedItem>,
    attachmentsChanged: Boolean,
    editorKey: String,
    draftAccountKey: String,
    draftKey: NotecardDraftKey,
    onAppendAttachment: (nextBody: String, updatedItems: List<NotecardEmbeddedItem>) -> Unit,
    onDismissAttachPicker: () -> Unit,
    onConfirmDiscard: () -> Unit,
    onDismissDiscard: () -> Unit,
) {
    if (!isTaskEdit && showAttachPicker) {
        NotecardAttachmentPickerSheet(
            host = host,
            onSelectItem = { picked ->
                val wireBody = NotecardEditorLogic.resolveWireBody(
                    mode = effectiveMode,
                    editedBody = body,
                    attachments = attachments,
                    attachmentsChanged = attachmentsChanged,
                )
                val (updatedWireBody, updatedItems) = NotecardParser.appendEmbeddedItem(
                    bodyText = wireBody,
                    embeddedItems = attachments,
                    item = picked,
                )
                val nextBody = NotecardParser.encodeBodyForEditing(updatedWireBody, updatedItems)
                onAppendAttachment(nextBody, updatedItems)
            },
            onDismiss = onDismissAttachPicker,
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
                host.notecardEditorSessions.remove(editorKey)
                host.scope.launch(NotecardDraftIo.dispatcher) {
                    val _ = host.notecardDraftStore.clear(draftAccountKey, draftKey)
                }
                onConfirmDiscard()
            },
            onDismiss = onDismissDiscard,
            confirmTestTag = "notecard_discard_confirm",
            dismissTestTag = "notecard_discard_cancel",
        )
    }
}

private class NotecardInitialState(
    val initialText: String,
    val body: String,
    val initialAttachments: List<NotecardEmbeddedItem>,
    val attachments: List<NotecardEmbeddedItem>,
    val embeddedItemsBlock: ByteArray?,
    val embeddedItemCount: Int,
    val needsSessionReload: Boolean,
    val restoredFromSessionCache: Boolean,
)
