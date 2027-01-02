package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.NotecardParser
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxItem
import app.linkpoint.viewer.data.OfflineOutboxItemStatus
import app.linkpoint.viewer.data.OfflineOutboxLoadResult
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutboxSyncFailureCode
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import app.linkpoint.viewer.ui.components.resolveAdaptiveEditorLineBounds
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

fun formatOfflineOutboxSyncFailure(
    context: Context,
    code: OfflineOutboxSyncFailureCode,
    quotedUploadFeeLinden: Int? = null,
): String = when (code) {
    OfflineOutboxSyncFailureCode.INVALID_RECIPIENT ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_invalid_recipient)

    OfflineOutboxSyncFailureCode.INVALID_OUTFIT_FOLDER ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_invalid_outfit_folder)

    OfflineOutboxSyncFailureCode.NOT_CONNECTED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_not_connected)

    OfflineOutboxSyncFailureCode.INVENTORY_NOT_READY ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_inventory_not_ready)

    OfflineOutboxSyncFailureCode.IM_BLOCKED_BY_RLVA ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_im_rlva)

    OfflineOutboxSyncFailureCode.OUTFIT_BLOCKED_BY_RLVA ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_outfit_rlva)

    OfflineOutboxSyncFailureCode.OUTFIT_MANDATORY_BODY_PART ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_outfit_mandatory_body_part)

    OfflineOutboxSyncFailureCode.OUTFIT_UNSUPPORTED_ITEM ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_outfit_unsupported_item)

    OfflineOutboxSyncFailureCode.OUTFIT_NOT_WORN ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_outfit_not_worn)

    OfflineOutboxSyncFailureCode.OUTFIT_EQUIP_FAILED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_outfit_failed)

    OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_timeout)

    OfflineOutboxSyncFailureCode.NETWORK_ERROR ->
        context.getString(ViewerResourceBridge.stringResByName("offline_outbox_sync_error_network", "Network error while syncing. Check your connection and retry."))

    OfflineOutboxSyncFailureCode.BUILD_FILE_UNAVAILABLE ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_file_unavailable)

    OfflineOutboxSyncFailureCode.BUILD_PREFLIGHT_BLOCKED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_preflight_blocked)

    OfflineOutboxSyncFailureCode.BUILD_LINKSET_LIMIT_EXCEEDED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_linkset_limit_exceeded)

    OfflineOutboxSyncFailureCode.BUILD_LINKSET_DISTANCE_EXCEEDED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_linkset_distance_exceeded)

    OfflineOutboxSyncFailureCode.BUILD_IN_PLACE_UPDATE_APPROVAL_REQUIRED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_in_place_approval_required)

    OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED ->
        if (quotedUploadFeeLinden != null && quotedUploadFeeLinden > 0) {
            context.getString(
                FeatureWorldToolsR.string.offline_outbox_sync_error_build_fee_approval_required_quoted,
                quotedUploadFeeLinden,
            )
        } else {
            context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_fee_approval_required)
        }

    OfflineOutboxSyncFailureCode.BUILD_CONFLICT_DETECTED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_conflict)

    OfflineOutboxSyncFailureCode.BUILD_REGION_MISMATCH ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_region_mismatch)

    OfflineOutboxSyncFailureCode.BUILD_PARCEL_MISMATCH ->
        context.getString(ViewerResourceBridge.stringResByName("offline_outbox_sync_error_build_parcel_mismatch", "You are not on the target parcel for this queued build."))

    OfflineOutboxSyncFailureCode.BUILD_LINKSET_WARNINGS ->
        context.getString(ViewerResourceBridge.stringResByName("offline_outbox_sync_error_build_linkset_warnings", "Build rezzed with linkset warnings. Some prims could not be linked or delinked cleanly. Review in-world or retry."))

    OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_build_interrupted)

    OfflineOutboxSyncFailureCode.SYNC_FAILED ->
        context.getString(FeatureWorldToolsR.string.offline_outbox_sync_error_generic)
}

@Composable
fun OfflineOutboxTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val fallbackSnack = remember { SnackbarHostState() }
    val snack = hostSnack ?: fallbackSnack
    val revision by host.offlineOutboxStore.revision.collectAsStateWithLifecycle()

    var showComposeNotecard by rememberSaveable(account.canonicalScope) { mutableStateOf(false) }
    var editingItem by remember(account.canonicalScope) { mutableStateOf<OfflineOutboxItem?>(null) }
    var statusError by remember(account.canonicalScope) { mutableStateOf<String?>(null) }
    var undoJob by remember(account.canonicalScope) { mutableStateOf<Job?>(null) }
    val listState = key(account.canonicalScope) { rememberLazyListState() }

    LaunchedEffect(account.canonicalScope) {
        undoJob?.cancel()
        undoJob = null
        snack.currentSnackbarData?.dismiss()
    }

    val loadResult by produceState<OfflineOutboxLoadResult?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = revision,
    ) {
        value = withContext(Dispatchers.IO) {
            host.offlineOutboxStore.loadItemsResult(account.canonicalScope)
        }
    }

    val items = (loadResult as? OfflineOutboxLoadResult.Ok)?.items.orEmpty()
    val encryptionUnavailable = loadResult is OfflineOutboxLoadResult.EncryptionUnavailable

    val look = LocalLinkpointLook.current
    val headerExtraBottomSpace = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight
    PreserveScrollTopOnFold(
        folded = useUnifiedScroll,
        isAtTop = { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0 },
        requestScrollToTop = { listState.requestScrollToItem(0) },
    )

    val controlsContent: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        statusError = null
                        showComposeNotecard = true
                    },
                    enabled = !encryptionUnavailable,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_outbox_compose_notecard_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.NoteAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.offline_outbox_compose_notecard))
                }
            }

            if (encryptionUnavailable) {
                ThemedInlineStatusBanner(
                    message = stringResource(ViewerResourceBridge.stringResByName("offline_outbox_encryption_unavailable", "Secure Keystore encryption is unavailable on this device. Offline items cannot be saved in plaintext.")),
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.ErrorOutline,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag("offline_outbox_encryption_error"),
                )
            }

            statusError?.let { err ->
                ThemedInlineStatusBanner(
                    message = err,
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.ErrorOutline,
                    liveRegionMode = LiveRegionMode.Assertive,
                    trailingAction = {
                        ThemedIconButton(
                            onClick = { statusError = null },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(ViewerResourceBridge.stringResByName("offline_hub_chat_dismiss_status_cd", "Dismiss status message")),
                                tint = cs.error,
                            )
                        }
                    },
                    modifier = Modifier.testTag("offline_outbox_status_error"),
                )
            }
        }
    }

    val outboxItemsContent: androidx.compose.foundation.lazy.LazyListScope.() -> Unit = {
        items(items, key = { it.id }) { item ->
            OfflineOutboxItemCard(
                item = item,
                selectable = false,
                selected = false,
                enabled = !encryptionUnavailable,
                onToggleSelected = null,
                onEdit = { editingItem = item },
                onDiscard = {
                    val removedItem = item
                    val undoMessage = context.getString(FeatureWorldToolsR.string.offline_outbox_discarded_snackbar)
                    val undoLabel = context.getString(FeatureWorldToolsR.string.offline_outbox_action_undo)
                    undoJob?.cancel()
                    undoJob = scope.launch {
                        val removed = withContext(Dispatchers.IO) {
                            host.offlineOutboxStore.removeItem(
                                account.canonicalScope,
                                removedItem.id,
                                deleteStagedFiles = false,
                            )
                        }
                        if (removed) {
                            var undone = false
                            try {
                                undone = showUndoSnackbar(
                                    hostState = snack,
                                    message = undoMessage,
                                    undoLabel = undoLabel,
                                    onUndo = {
                                        undone = true
                                        scope.launch {
                                            val restored = withContext(Dispatchers.IO) {
                                                host.offlineOutboxStore.restoreItem(
                                                    account.canonicalScope,
                                                    removedItem,
                                                )
                                            }
                                            if (restored is OfflineOutboxResult.Error) {
                                                statusError = formatOfflineOutboxError(
                                                    context,
                                                    restored.code,
                                                    restored.detail,
                                                )
                                            }
                                        }
                                    },
                                )
                            } finally {
                                if (!undone) {
                                    val stagedPath = (
                                        removedItem.payload as? OfflineOutboxPayload.DeferredStudioBuildSync
                                        )?.pfsFilePath
                                    if (stagedPath != null) {
                                        withContext(NonCancellable + Dispatchers.IO) {
                                            val _ = host.offlineOutboxStore
                                                .deleteStagedBuildFileIfUnreferenced(
                                                    account.canonicalScope,
                                                    stagedPath,
                                                )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                onRetry = null,
            )
        }
    }

    val latestControlsContent by rememberUpdatedState(controlsContent)
    val controlsFocusController = rememberMovableFocusController(useUnifiedScroll)
    val currentControlsFocusController = rememberUpdatedState(controlsFocusController)
    val movableControlsContent = remember {
        movableContentOf {
            Box(modifier = Modifier.movableFocusPreserving(currentControlsFocusController.value)) {
                latestControlsContent()
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (useUnifiedScroll) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("offline_hub_outbox_tab"),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("offline_outbox_list"),
                    verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                    contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                ) {
                    if (hubHeaderContent != null) {
                        item(key = "offline_hub_header") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = headerExtraBottomSpace),
                            ) {
                                hubHeaderContent()
                            }
                        }
                    }
                    item(key = "offline_outbox_controls") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = headerExtraBottomSpace),
                        ) {
                            movableControlsContent()
                        }
                    }
                    when {
                        loadResult == null -> {
                            item(key = "offline_outbox_loading") {
                                SkeletonCardList(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                                )
                            }
                        }

                        items.isEmpty() -> {
                            item(key = "offline_outbox_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(
                                            vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                        )
                                        .testTag("offline_outbox_empty"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(ViewerResourceBridge.stringResByName("offline_outbox_empty", "No queued actions for this account. Draft a notecard, queue an IM reply from Chat Logs, or pick an outfit to wear on next login.")),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        else -> outboxItemsContent()
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("offline_hub_outbox_tab"),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            ) {
                movableControlsContent()

                when {
                    loadResult == null -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentAlignment = Alignment.TopStart,
                        ) {
                            SkeletonCardList(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    items.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_outbox_empty"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("offline_outbox_empty", "No queued actions for this account. Draft a notecard, queue an IM reply from Chat Logs, or pick an outfit to wear on next login.")),
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }

                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .testTag("offline_outbox_list"),
                            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
                            contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                            content = outboxItemsContent,
                        )
                    }
                }
            }
        }

        if (hostSnack == null) {
            LinkpointSnackbarHost(
                hostState = fallbackSnack,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    if (showComposeNotecard && !encryptionUnavailable) {
        OfflineOutboxNotecardDialog(
            initialTitle = "",
            initialDescription = "",
            initialBody = "",
            isEditing = false,
            onDismiss = { showComposeNotecard = false },
            onSave = { title, desc, body, onError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.enqueueNotecardDraft(
                            accountScope = account.canonicalScope,
                            title = title,
                            description = desc,
                            bodyText = body,
                        )
                    }
                    when (result) {
                        is OfflineOutboxResult.Ok -> {
                            showComposeNotecard = false
                        }

                        is OfflineOutboxResult.Error -> {
                            onError(formatOfflineOutboxError(context, result.code, result.detail))
                        }
                    }
                }
            },
        )
    }

    editingItem?.let { current ->
        OfflineOutboxEditItemHost(
            item = current,
            onDismiss = { editingItem = null },
            onSaveIm = { newBody, onError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.updateImReply(account.canonicalScope, current.id, newBody)
                    }
                    when (result) {
                        is OfflineOutboxResult.Ok -> editingItem = null
                        is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, result.code, result.detail))
                    }
                }
            },
            onSaveNotecard = { title, desc, body, onError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.updateNotecardDraft(account.canonicalScope, current.id, title, desc, body)
                    }
                    when (result) {
                        is OfflineOutboxResult.Ok -> editingItem = null
                        is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, result.code, result.detail))
                    }
                }
            },
            onSaveOutfitMode = { replace, onError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.updateOutfitEquipMode(account.canonicalScope, current.id, replace)
                    }
                    when (result) {
                        is OfflineOutboxResult.Ok -> editingItem = null
                        is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, result.code, result.detail))
                    }
                }
            },
            onSaveStudioBuild = { uploadAssets, feeCap, resolution, targetRegionName, allowInPlaceUpdates, onError ->
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.updateStudioBuildSync(
                            accountScope = account.canonicalScope,
                            itemId = current.id,
                            uploadBundledAssets = uploadAssets,
                            approvedUploadFeeLinden = feeCap,
                            conflictResolution = resolution,
                            targetRegionName = targetRegionName,
                            allowInPlaceUpdates = allowInPlaceUpdates,
                        )
                    }
                    when (result) {
                        is OfflineOutboxResult.Ok -> editingItem = null
                        is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, result.code, result.detail))
                    }
                }
            },
        )
    }
}

@Composable
fun OfflineOutboxItemCard(
    item: OfflineOutboxItem,
    selectable: Boolean,
    selected: Boolean,
    enabled: Boolean,
    onToggleSelected: ((Boolean) -> Unit)?,
    onEdit: () -> Unit,
    onDiscard: () -> Unit,
    onRetry: (() -> Unit)?,
) {
    val locale = Locale.getDefault()
    val tsLabel = remember(item.createdAtMs, locale) {
        LocaleFormatters.formatLocalizedDateTime(item.createdAtMs, locale = locale)
    }
    val isStale = remember(item.createdAtMs) { item.isStale() }
    val (icon, title, subtitle) = when (val payload = item.payload) {
        is OfflineOutboxPayload.QueuedImReply -> Triple(
            LinkpointIcons.Comms.ChatThread,
            stringResource(ViewerResourceBridge.stringResByName("offline_outbox_item_im_title", "IM to %1\$s"), payload.peerDisplayName),
            payload.messageBody,
        )

        is OfflineOutboxPayload.OfflineNotecardDraft -> Triple(
            LinkpointIcons.Inventory.Notecard,
            stringResource(ViewerResourceBridge.stringResByName("offline_outbox_item_notecard_title", "Notecard · %1\$s"), payload.title),
            payload.bodyText.ifBlank { payload.description },
        )

        is OfflineOutboxPayload.DeferredOutfitEquip -> Triple(
            LinkpointIcons.Avatar.Outfit,
            payload.outfitTitle,
            stringResource(
                if (payload.replace) {
                    FeatureWorldToolsR.string.offline_outbox_item_outfit_replace
                } else {
                    FeatureWorldToolsR.string.offline_outbox_item_outfit_add
                },
            ),
        )

        is OfflineOutboxPayload.DeferredStudioBuildSync -> {
            val regionLabel = payload.targetRegionName
                ?: stringResource(ViewerResourceBridge.stringResByName("offline_outbox_item_build_any_region", "Current region"))
            val feeCap = payload.approvedUploadFeeLinden
            val buildSubtitle = if (feeCap != null && feeCap > 0) {
                stringResource(FeatureWorldToolsR.string.offline_outbox_item_build_subtitle, regionLabel, feeCap)
            } else {
                stringResource(FeatureWorldToolsR.string.offline_outbox_item_build_subtitle_no_fee_cap, regionLabel)
            }
            Triple(
                LinkpointIcons.Action.BuildTools,
                stringResource(FeatureWorldToolsR.string.offline_outbox_item_build_title, payload.projectName),
                buildSubtitle,
            )
        }
    }

    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_outbox_item_${item.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (selectable && onToggleSelected != null) {
                    val checkboxContentDescription = if (title.isNotBlank()) {
                        stringResource(ViewerResourceBridge.stringResByName("offline_outbox_select_item_cd", "Select %1\$s"), title)
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("offline_outbox_select_item_fallback_cd", "Select queued item"))
                    }
                    ThemedCheckbox(
                        checked = selected,
                        onCheckedChange = onToggleSelected,
                        enabled = enabled,
                        modifier = Modifier
                            .semantics { contentDescription = checkboxContentDescription }
                            .testTag("offline_outbox_select_${item.id}"),
                    )
                }
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            AdaptiveContentActionRow(
                content = {
                    Text(
                        text = tsLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                actions = {
                    OfflineOutboxStatusBadge(status = item.status)
                },
            )

            if (isStale) {
                // guardrail-allow-unforwarded-enabled: informational stale-item status badge
                ThemedSurface(
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = contentCs.tertiaryContainer,
                    modifier = Modifier.testTag("offline_outbox_stale_${item.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.PresenceAway,
                            contentDescription = null,
                            tint = contentCs.onTertiaryContainer,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.offline_outbox_stale_badge),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onTertiaryContainer,
                        )
                    }
                }
            }

            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val context = LocalContext.current
            val lastErrorCode = item.lastErrorCode
            val localizedError = when {
                lastErrorCode != null -> formatOfflineOutboxSyncFailure(
                    context = context,
                    code = lastErrorCode,
                    quotedUploadFeeLinden = item.lastQuotedUploadFeeLinden,
                )

                item.status == OfflineOutboxItemStatus.FAILED || !item.lastError.isNullOrBlank() ->
                    formatOfflineOutboxSyncFailure(context, OfflineOutboxSyncFailureCode.SYNC_FAILED)

                else -> null
            }
            localizedError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier.testTag("offline_outbox_error_${item.id}"),
                )
            }

            ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                ThemedButton(
                    onClick = onEdit,
                    enabled = enabled && item.status != OfflineOutboxItemStatus.SYNCING,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_outbox_edit_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.offline_outbox_action_edit))
                }
                if (onRetry != null && item.status == OfflineOutboxItemStatus.FAILED) {
                    ThemedButton(
                        onClick = onRetry,
                        enabled = enabled,
                        variant = ThemedButtonVariant.TONAL,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_outbox_retry_${item.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.offline_outbox_action_retry))
                    }
                }
                ThemedButton(
                    onClick = onDiscard,
                    enabled = enabled && item.status != OfflineOutboxItemStatus.SYNCING,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_outbox_discard_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Trash,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.offline_outbox_action_discard))
                }
            }
        }
    }
}

@Composable
private fun OfflineOutboxStatusBadge(status: OfflineOutboxItemStatus) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg, labelRes) = when (status) {
        OfflineOutboxItemStatus.PENDING -> Triple(cs.secondaryContainer, cs.onSecondaryContainer, FeatureWorldToolsR.string.offline_outbox_status_pending)
        OfflineOutboxItemStatus.SYNCING -> Triple(cs.primaryContainer, cs.onPrimaryContainer, FeatureWorldToolsR.string.offline_outbox_status_syncing)
        OfflineOutboxItemStatus.FAILED -> Triple(cs.errorContainer, cs.onErrorContainer, FeatureWorldToolsR.string.offline_outbox_status_failed)
    }
    ThemedSurface(
        shape = LocalLinkpointLook.current.badgeShape,
        containerColor = bg,
    ) {
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 3.dp),
        )
    }
}

@Composable
fun OfflineOutboxEditItemHost(
    item: OfflineOutboxItem,
    onDismiss: () -> Unit,
    onSaveIm: (newBody: String, onError: (String) -> Unit) -> Unit,
    onSaveNotecard: (title: String, desc: String, body: String, onError: (String) -> Unit) -> Unit,
    onSaveOutfitMode: (replace: Boolean, onError: (String) -> Unit) -> Unit,
    onSaveStudioBuild: (
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String?,
        allowInPlaceUpdates: Boolean,
        onError: (String) -> Unit,
    ) -> Unit = { _, _, _, _, _, _ -> },
) {
    when (val payload = item.payload) {
        is OfflineOutboxPayload.QueuedImReply -> OfflineOutboxImReplyDialog(
            recipientName = payload.peerDisplayName,
            initialBody = payload.messageBody,
            isEditing = true,
            onDismiss = onDismiss,
            onSave = onSaveIm,
        )

        is OfflineOutboxPayload.OfflineNotecardDraft -> OfflineOutboxNotecardDialog(
            initialTitle = payload.title,
            initialDescription = payload.description,
            initialBody = payload.bodyText,
            isEditing = true,
            onDismiss = onDismiss,
            onSave = onSaveNotecard,
        )

        is OfflineOutboxPayload.DeferredOutfitEquip -> OfflineOutboxOutfitEditDialog(
            outfitTitle = payload.outfitTitle,
            initialReplace = payload.replace,
            onDismiss = onDismiss,
            onSave = onSaveOutfitMode,
        )

        is OfflineOutboxPayload.DeferredStudioBuildSync -> OfflineOutboxStudioBuildEditDialog(
            payload = payload,
            quotedUploadFeeLinden = item.lastQuotedUploadFeeLinden?.takeIf {
                item.lastErrorCode == OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED && it > 0
            },
            onDismiss = onDismiss,
            onSave = onSaveStudioBuild,
        )
    }
}

@Composable
fun OfflineOutboxImReplyDialog(
    recipientName: String,
    initialBody: String,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onSave: (body: String, onError: (String) -> Unit) -> Unit,
) {
    var body by rememberSaveable(recipientName, initialBody) { mutableStateOf(initialBody) }
    var error by remember { mutableStateOf<String?>(null) }

    ThemedDialog(
        title = stringResource(
            if (isEditing) FeatureWorldToolsR.string.offline_outbox_im_dialog_edit_title else FeatureWorldToolsR.string.offline_outbox_im_dialog_title,
        ),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_im_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("offline_outbox_action_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    error = null
                    onSave(body) { err -> error = err }
                },
                enabled = body.isNotBlank(),
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_im_confirm"),
            ) {
                Text(
                    stringResource(
                        if (isEditing) FeatureWorldToolsR.string.offline_outbox_action_save else FeatureWorldToolsR.string.offline_outbox_action_queue,
                    ),
                )
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.offline_outbox_im_dialog_recipient, recipientName),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ThemedTextField(
                value = body,
                onValueChange = {
                    body = it
                    error = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.offline_outbox_im_dialog_body_label)) },
                placeholder = { Text(stringResource(FeatureWorldToolsR.string.offline_outbox_im_dialog_body_placeholder)) },
                isError = error != null,
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointFieldError(error)
                    .testTag("offline_outbox_im_body_input"),
            )
            error?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_outbox_im_error"),
                )
            }
        }
    }
}

@Composable
fun OfflineOutboxNotecardDialog(
    initialTitle: String,
    initialDescription: String,
    initialBody: String,
    isEditing: Boolean,
    onDismiss: () -> Unit,
    onSave: (title: String, description: String, body: String, onError: (String) -> Unit) -> Unit,
) {
    val hostWindowHeightDp = rememberWindowHeightDp()
    val effectiveFontScale = currentEffectiveFontScale()
    var title by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var description by rememberSaveable(initialDescription) { mutableStateOf(initialDescription) }
    var body by rememberSaveable(initialBody) { mutableStateOf(initialBody) }
    var error by remember { mutableStateOf<String?>(null) }

    val byteCount = remember(body) { NotecardParser.utf8ByteCount(body) }
    val isOverLimit = byteCount > NotecardParser.MAX_NOTECARD_BODY_BYTES

    ThemedDialog(
        title = stringResource(
            if (isEditing) FeatureWorldToolsR.string.offline_outbox_notecard_dialog_edit_title else FeatureWorldToolsR.string.offline_outbox_notecard_dialog_title,
        ),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_notecard_cancel"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("offline_outbox_action_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    error = null
                    onSave(title, description, body) { err -> error = err }
                },
                enabled = title.isNotBlank() && !isOverLimit,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_notecard_confirm"),
            ) {
                Text(
                    stringResource(
                        if (isEditing) FeatureWorldToolsR.string.offline_outbox_action_save else FeatureWorldToolsR.string.offline_outbox_action_queue,
                    ),
                )
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            ThemedTextField(
                value = title,
                onValueChange = {
                    title = it.take(OfflineOutboxStore.MAX_NOTECARD_TITLE_CHARS)
                    error = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.offline_outbox_notecard_title_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_outbox_notecard_title_input"),
            )
            ThemedTextField(
                value = description,
                onValueChange = {
                    description = it.take(OfflineOutboxStore.MAX_NOTECARD_DESC_CHARS)
                    error = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.offline_outbox_notecard_desc_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_outbox_notecard_desc_input"),
            )
            val limitError = if (isOverLimit) {
                stringResource(
                    ViewerResourceBridge.stringResByName("offline_outbox_notecard_too_large", "Notecard exceeds the %1\$d-byte UTF-8 limit."),
                    NotecardParser.MAX_NOTECARD_BODY_BYTES,
                )
            } else {
                null
            }
            val editorLineBounds = resolveAdaptiveEditorLineBounds(
                windowHeightDp = hostWindowHeightDp,
                isImeVisible = rememberEffectiveImeVisible(),
                effectiveFontScale = effectiveFontScale,
                standardMinLines = 5,
                standardMaxLines = 10,
                compactMinLines = 3,
                compactMaxLines = 6,
            )
            ThemedTextField(
                value = body,
                onValueChange = {
                    body = it
                    error = null
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.offline_outbox_notecard_body_label)) },
                isError = isOverLimit,
                minLines = editorLineBounds.minLines,
                maxLines = editorLineBounds.maxLines,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointFieldError(limitError)
                    .testTag("offline_outbox_notecard_body_input"),
            )
            Text(
                text = stringResource(
                    FeatureWorldToolsR.string.offline_outbox_notecard_bytes_counter,
                    byteCount,
                    NotecardParser.MAX_NOTECARD_BODY_BYTES,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = if (isOverLimit) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("offline_outbox_notecard_bytes_counter"),
            )
            if (limitError != null) {
                Text(
                    text = limitError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_outbox_notecard_limit_error"),
                )
            }
            error?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_outbox_notecard_error"),
                )
            }
        }
    }
}

@Composable
fun OfflineOutboxOutfitEditDialog(
    outfitTitle: String,
    initialReplace: Boolean,
    onDismiss: () -> Unit,
    onSave: (replace: Boolean, onError: (String) -> Unit) -> Unit,
) {
    var replace by rememberSaveable(outfitTitle, initialReplace) { mutableStateOf(initialReplace) }
    var error by remember { mutableStateOf<String?>(null) }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.offline_outbox_outfit_dialog_edit_title),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("offline_outbox_action_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    error = null
                    onSave(replace) { err -> error = err }
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_outfit_confirm"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.offline_outbox_action_save))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            Text(
                text = outfitTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            val replaceLabel = stringResource(FeatureWorldToolsR.string.offline_outbox_outfit_replace_label)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = replaceLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = replace,
                    onCheckedChange = { replace = it },
                    modifier = Modifier
                        .semantics { contentDescription = replaceLabel }
                        .testTag("offline_outbox_outfit_replace_switch"),
                )
            }
            error?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_outbox_outfit_error"),
                )
            }
        }
    }
}

@Composable
fun OfflineOutboxStudioBuildEditDialog(
    payload: OfflineOutboxPayload.DeferredStudioBuildSync,
    quotedUploadFeeLinden: Int? = null,
    onDismiss: () -> Unit,
    onSave: (
        uploadBundledAssets: Boolean,
        approvedUploadFeeLinden: Int?,
        conflictResolution: StudioBuildConflictResolution,
        targetRegionName: String?,
        allowInPlaceUpdates: Boolean,
        onError: (String) -> Unit,
    ) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val activeQuote = quotedUploadFeeLinden?.takeIf { it > 0 }
    val approvedFee = payload.approvedUploadFeeLinden
    val initialFeeCap = when {
        activeQuote != null && (approvedFee == null || approvedFee < activeQuote) ->
            activeQuote.toString()

        else -> approvedFee?.toString().orEmpty()
    }
    var uploadAssets by rememberSaveable(payload.projectId, payload.uploadBundledAssets) {
        mutableStateOf(payload.uploadBundledAssets)
    }
    var allowInPlaceUpdates by rememberSaveable(payload.projectId, payload.allowInPlaceUpdates) {
        mutableStateOf(payload.allowInPlaceUpdates)
    }
    var feeCapText by rememberSaveable(payload.projectId, payload.approvedUploadFeeLinden, activeQuote) {
        mutableStateOf(initialFeeCap)
    }
    var targetRegionName by rememberSaveable(payload.projectId, payload.targetRegionName) {
        mutableStateOf(payload.targetRegionName.orEmpty())
    }
    var conflictResolution by rememberSaveable(payload.projectId, payload.conflictResolution) {
        mutableStateOf(payload.conflictResolution)
    }
    var error by remember { mutableStateOf<String?>(null) }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.offline_outbox_build_dialog_edit_title),
        onDismissRequest = onDismiss,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("offline_outbox_action_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    error = null
                    val parsedCap = feeCapText.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()?.coerceAtLeast(0)
                    val cleanRegion = targetRegionName.trim().takeIf { it.isNotEmpty() }
                    onSave(uploadAssets, parsedCap, conflictResolution, cleanRegion, allowInPlaceUpdates) { err -> error = err }
                },
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_build_confirm"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.offline_outbox_action_save))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(density.listSpacing)) {
            Text(
                text = payload.projectName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            ThemedTextField(
                value = targetRegionName,
                onValueChange = {
                    targetRegionName = it
                    error = null
                },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("offline_build_outbox_target_region_label", "Target region (optional)"))) },
                placeholder = { Text(stringResource(ViewerResourceBridge.stringResByName("offline_outbox_item_build_any_region", "Current region"))) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_outbox_build_target_region_input"),
            )
            val uploadLabel = stringResource(ViewerResourceBridge.stringResByName("offline_outbox_build_upload_assets_label", "Upload bundled textures and PBR materials"))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = uploadLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = uploadAssets,
                    onCheckedChange = { uploadAssets = it },
                    modifier = Modifier
                        .semantics { contentDescription = uploadLabel }
                        .testTag("offline_outbox_build_upload_switch"),
                )
            }
            val allowInPlaceLabel = stringResource(
                ViewerResourceBridge.stringResByName(
                    "offline_outbox_build_allow_in_place_updates_label",
                    "Allow updating existing live prims in place",
                ),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = allowInPlaceLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                ThemedSwitch(
                    checked = allowInPlaceUpdates,
                    onCheckedChange = { allowInPlaceUpdates = it },
                    modifier = Modifier
                        .semantics { contentDescription = allowInPlaceLabel }
                        .testTag("offline_outbox_build_allow_in_place_switch"),
                )
            }
            if (uploadAssets) {
                ThemedTextField(
                    value = feeCapText,
                    onValueChange = { raw ->
                        feeCapText = raw.filter { it.isDigit() }.take(6)
                        error = null
                    },
                    label = { Text(stringResource(FeatureWorldToolsR.string.offline_outbox_build_fee_cap_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("offline_outbox_build_fee_cap_input"),
                )
                if (activeQuote != null) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("offline_outbox_build_quoted_fee_hint", "Last quoted upload fee: L\$%1\$d"), activeQuote),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.primary,
                        modifier = Modifier.testTag("offline_outbox_build_quoted_fee_hint"),
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("offline_build_outbox_conflict_policy_label", "Conflict resolution on sync")),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup()
                        .testTag("offline_outbox_build_conflict_group"),
                    horizontalSpacing = density.compactSpacing,
                ) {
                    for (policy in StudioBuildConflictResolution.entries) {
                        ThemedChip(
                            selected = conflictResolution == policy,
                            onClick = { conflictResolution = policy },
                            label = { Text(policy.offlineOutboxLabel()) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("offline_outbox_build_conflict_${policy.name.lowercase()}"),
                        )
                    }
                }
            }
            error?.let { msg ->
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier
                        .linkpointAssertiveAlert()
                        .testTag("offline_outbox_build_error"),
                )
            }
        }
    }
}

@Composable
fun OfflineOutboxReadyBanner(
    pendingCount: Int,
    onReview: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = modifier
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .testTag("offline_outbox_ready_banner"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Icon(
                imageVector = LinkpointIcons.Comms.Outbox,
                contentDescription = null,
                tint = contentCs.primary,
                modifier = Modifier.size(22.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.offline_outbox_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = pluralStringResource(
                        ViewerResourceBridge.pluralResByName("offline_outbox_banner_subtitle", "%1\$d queued item ready to review", "%1\$d queued items ready to review"),
                        pendingCount,
                        pendingCount,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            ThemedButton(
                onClick = onReview,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_outbox_banner_review_button"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.offline_outbox_banner_review))
            }
            ThemedIconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("offline_outbox_banner_dismiss_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(FeatureWorldToolsR.string.offline_outbox_banner_dismiss_cd),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfflineOutboxReviewSheet(
    host: ViewerHost,
    items: List<OfflineOutboxItem>,
    syncing: Boolean,
    syncNotice: String?,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var deselectedIds by rememberSaveable(
        stateSaver = listSaver<Set<String>, String>(
            save = { it.toList() },
            restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet()) }
    var editingItem by remember { mutableStateOf<OfflineOutboxItem?>(null) }
    var pendingDiscardItem by remember { mutableStateOf<OfflineOutboxItem?>(null) }

    LaunchedEffect(items) {
        val validIds = items.mapTo(HashSet()) { it.id }
        val pruned = deselectedIds.filterTo(LinkedHashSet()) { it in validIds }
        if (pruned.size != deselectedIds.size) {
            deselectedIds = pruned
        }
        if (pendingDiscardItem?.id !in validIds) {
            pendingDiscardItem = null
        }
    }

    val selectedIds = remember(items, deselectedIds) {
        items.asSequence()
            .map { it.id }
            .filterTo(LinkedHashSet()) { it !in deselectedIds }
    }
    val approvedCount = selectedIds.size

    ThemedBottomSheet(
        onDismissRequest = { if (!syncing) onDismiss() },
        title = stringResource(FeatureWorldToolsR.string.offline_outbox_review_sheet_title),
        subtitle = stringResource(FeatureWorldToolsR.string.offline_outbox_review_sheet_subtitle),
        canDismiss = !syncing,
        closeTestTag = "offline_outbox_review_close",
        scrollableBody = false,
        modifier = Modifier.testTag("offline_outbox_review_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            val syncLabel = if (approvedCount == items.size) {
                stringResource(FeatureWorldToolsR.string.offline_outbox_review_sync_all, approvedCount)
            } else {
                stringResource(FeatureWorldToolsR.string.offline_outbox_review_sync_selected, approvedCount)
            }
            val syncingLabel = stringResource(FeatureWorldToolsR.string.offline_outbox_review_syncing)
            val footerSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = footerSpacing,
                verticalSpacing = footerSpacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(FeatureWorldToolsR.string.offline_outbox_review_later),
                        onClick = onDismiss,
                        enabled = !syncing,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "offline_outbox_review_later_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = if (syncing) syncingLabel else syncLabel,
                        onClick = { host.syncApprovedOutboxItems(selectedIds) },
                        icon = if (syncing) null else LinkpointIcons.Comms.Send,
                        enabled = !syncing && approvedCount > 0,
                        variant = ThemedButtonVariant.PRIMARY,
                        testTag = "offline_outbox_review_sync_button",
                        customContent = if (syncing) {
                            {
                                LinkpointLoadingState(
                                    layout = LinkpointLoadingLayout.Inline,
                                    size = 18.dp,
                                    label = syncingLabel,
                                    contentPadding = PaddingValues(),
                                )
                            }
                        } else {
                            null
                        },
                    ),
                ),
            )
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            syncNotice?.let { notice ->
                Text(
                    text = notice,
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.primary,
                    modifier = Modifier
                        .linkpointPoliteStatus(notice)
                        .testTag("offline_outbox_review_notice"),
                )
            }

            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            CompactChromeAdaptiveList(
                items = items,
                key = { it.id },
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false))
                    .testTag("offline_outbox_review_list"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.menuItemVerticalPadding),
            ) { item ->
                OfflineOutboxItemCard(
                    item = item,
                    selectable = true,
                    selected = item.id in selectedIds,
                    enabled = !syncing,
                    onToggleSelected = { checked ->
                        deselectedIds = if (checked) deselectedIds - item.id else deselectedIds + item.id
                    },
                    onEdit = { editingItem = item },
                    onDiscard = { pendingDiscardItem = item },
                    onRetry = { host.syncApprovedOutboxItems(setOf(item.id)) },
                )
            }
        }
    }

    editingItem?.let { current ->
        OfflineOutboxEditItemHost(
            item = current,
            onDismiss = { editingItem = null },
            onSaveIm = { newBody, onError ->
                when (val res = host.updatePendingOutboxImReply(current.id, newBody)) {
                    is OfflineOutboxResult.Ok -> editingItem = null
                    is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, res.code, res.detail))
                }
            },
            onSaveNotecard = { title, desc, body, onError ->
                when (val res = host.updatePendingOutboxNotecard(current.id, title, desc, body)) {
                    is OfflineOutboxResult.Ok -> editingItem = null
                    is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, res.code, res.detail))
                }
            },
            onSaveOutfitMode = { replace, onError ->
                when (val res = host.updatePendingOutboxOutfitMode(current.id, replace)) {
                    is OfflineOutboxResult.Ok -> editingItem = null
                    is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, res.code, res.detail))
                }
            },
            onSaveStudioBuild = { uploadAssets, feeCap, resolution, targetRegionName, allowInPlaceUpdates, onError ->
                when (
                    val res = host.updatePendingOutboxStudioBuild(
                        itemId = current.id,
                        uploadBundledAssets = uploadAssets,
                        approvedUploadFeeLinden = feeCap,
                        conflictResolution = resolution,
                        targetRegionName = targetRegionName,
                        updateTargetRegion = true,
                        allowInPlaceUpdates = allowInPlaceUpdates,
                    )
                ) {
                    is OfflineOutboxResult.Ok -> editingItem = null
                    is OfflineOutboxResult.Error -> onError(formatOfflineOutboxError(context, res.code, res.detail))
                }
            },
        )
    }

    pendingDiscardItem?.let { target ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.offline_outbox_discard_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.offline_outbox_discard_confirm_body),
            confirmLabel = stringResource(FeatureWorldToolsR.string.offline_outbox_action_discard),
            dismissLabel = stringResource(ViewerResourceBridge.stringResByName("offline_outbox_action_cancel", "Cancel")),
            onConfirm = {
                pendingDiscardItem = null
                host.discardPendingOutboxItem(target.id)
            },
            onDismiss = { pendingDiscardItem = null },
            confirmTestTag = "offline_outbox_discard_confirm_button",
            dismissTestTag = "offline_outbox_discard_cancel_button",
        )
    }
}
